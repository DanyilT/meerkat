package com.danyt.meerkat.core.reports

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import androidx.annotation.StringRes
import com.danyt.meerkat.R
import com.danyt.meerkat.core.storage.readChosenFile
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What became of a file that reports were to be taken from. */
sealed interface Imported {
    /** It had one report, which was saved as [report]. */
    data class One(val report: SavedReport) : Imported

    /** It had one that is there already, going by its fingerprint. Whether to save it again is up to the user. */
    data class Copy(val report: Report) : Imported

    /**
     * It had several, in a ZIP file.
     *
     * @property saved how many of them were saved, and [known] how many were there already.
     * @property rest what else was in the file.
     * @property isFull whether it ended because nothing more could be saved.
     */
    data class Several(val saved: Int, val known: Int, val rest: ZipRest, val isFull: Boolean = false) : Imported {
        /** What there is to say about it, a sentence for each. */
        fun lines(resources: Resources): List<String> = listOfNotNull(
            resources.getQuantityString(R.plurals.reports_imported, saved, saved),
            resources.getQuantityString(R.plurals.reports_import_known, known, known).takeIf { known > 0 },
            resources.getQuantityString(R.plurals.reports_import_others, rest.others, rest.others)
                .takeIf { rest.others > 0 },
            resources.getString(if (isFull) R.string.reports_import_full else R.string.reports_import_cut)
                .takeIf { rest.isCut },
        )
    }

    /** Nothing, and [text] says why. */
    enum class Failure(@param:StringRes val text: Int) : Imported {
        Unreadable(R.string.reports_import_unreadable),
        NotAReport(R.string.reports_import_not_report),
        NotSaved(R.string.report_save_failed_message),
    }
}

/**
 * Saves what was exported as JSON: the report in [file], or those in it when it is a ZIP file. Of those the ones that
 * are there already are left out. When one cannot be saved, the ones before it are kept.
 */
suspend fun ReportStore.import(file: InputStream): Imported = withContext(Dispatchers.IO) {
    load()
    val content = if (file.markSupported()) file else file.buffered()
    val json = try {
        if (content.isZip()) return@withContext importAll(content)
        content.readAtMost(MAX_REPORT_BYTES)
    } catch (_: IOException) {
        null
    } ?: return@withContext Imported.Failure.Unreadable
    val found = reportIn(json) ?: return@withContext Imported.Failure.NotAReport
    // The same fingerprint almost certainly means the same report.
    if (found.hash in hashes.value.saved) Imported.Copy(found.report) else keep(found.report)
}

/** Saves one report that was imported. */
suspend fun ReportStore.keep(report: Report): Imported = try {
    Imported.One(save(report))
} catch (_: IOException) {
    Imported.Failure.NotSaved
}

private suspend fun ReportStore.importAll(zip: InputStream): Imported {
    var saved = 0
    var known = 0
    var tooLarge = 0
    var isFull = false
    val rest = readZippedReports(zip) { found ->
        try {
            if (found.hash in hashes.value.saved) known++ else {
                save(found.report)
                saved++
            }
        } catch (_: TooLargeException) {
            tooLarge++ // The others can be smaller.
        } catch (_: IOException) {
            isFull = true
        }
        !isFull
    }.let { it.copy(others = it.others + tooLarge) }
    return when {
        saved + known > 0 -> Imported.Several(saved, known, rest, isFull)
        isFull -> Imported.Failure.NotSaved
        rest.isCut -> Imported.Several(saved, known, rest)
        else -> Imported.Failure.NotAReport
    }
}

/**
 * How far an import is.
 *
 * @property isBusy whether the app is at a file. One with a single report takes no time, as a rule.
 * @property result what became of the last one, as long as there is something to say about it.
 */
data class ImportState(val isBusy: Boolean = false, val result: Imported? = null)

/**
 * Imports reports from a file that the user has picked. That goes on when they leave the screen, which shows what came
 * of it when it is there again. So no file is left half read without a word.
 */
class ReportImport(
    private val context: Context,
    private val store: ReportStore,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(ImportState())
    val state: StateFlow<ImportState> = _state.asStateFlow()

    /** Takes what is in the file at [uri]. Nothing happens while the app is at another one. */
    fun start(uri: Uri) = work {
        readChosenFile(context, uri) { file -> store.import(file) } ?: Imported.Failure.Unreadable
    }

    /** Saves the copy that the user was asked about. */
    fun keepCopy() {
        val copy = state.value.result as? Imported.Copy ?: return
        work { store.keep(copy.report) }
    }

    /** What there was to say has been seen. */
    fun seen() = _state.update { it.copy(result = null) }

    private fun work(block: suspend () -> Imported) {
        if (_state.value.isBusy) return
        _state.value = ImportState(isBusy = true)
        scope.launch {
            val result = block()
            // That one is there can be seen in the list.
            _state.value = ImportState(result = result.takeUnless { it is Imported.One })
        }
    }
}
