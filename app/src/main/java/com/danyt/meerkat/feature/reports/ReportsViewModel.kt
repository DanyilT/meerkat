package com.danyt.meerkat.feature.reports

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.reports.Exportable
import com.danyt.meerkat.core.reports.ImportState
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportHashes
import com.danyt.meerkat.core.reports.ReportImport
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.SavedReport
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * @property reports the saved reports, newest first, or null while they are being read.
 * @property hashes fingerprints of saved and exported reports, for the export sheet.
 * @property import whether the app is importing reports, and what came of it.
 */
@Immutable
data class ReportsUiState(
    val reports: List<SavedReport>? = null,
    val hashes: ReportHashes = ReportHashes(),
    val import: ImportState = ImportState(),
)

class ReportsViewModel(private val store: ReportStore, private val import: ReportImport) : ViewModel() {
    val uiState: StateFlow<ReportsUiState> =
        combine(store.reports, store.hashes, import.state, ::ReportsUiState).stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ReportsUiState(store.reports.value, store.hashes.value, import.state.value),
        )

    init {
        viewModelScope.launch { store.load() }
    }

    /** Saves what was exported as JSON to the file at [uri]: one report, or several in a ZIP file. */
    fun import(uri: Uri) = import.start(uri)

    /** Saves the imported report that is there already once more. */
    fun keepCopy() = import.keepCopy()

    /** What came of the import has been shown. */
    fun onImportShown() = import.seen()

    /** [report] as something to export. */
    fun exportable(report: SavedReport): Exportable = store.exportable(report)

    /** Remembers that the reports with these fingerprints were exported to a file. */
    fun markExported(hashes: List<String>) {
        viewModelScope.launch { store.markExported(hashes) }
    }

    fun delete(ids: List<String>) {
        viewModelScope.launch { store.delete(ids) }
    }
}

/**
 * Shows one saved report.
 *
 * @property saved what is known about the report at once, or null while that is being read and after it was deleted.
 * @property report all of it, as soon as its file was read.
 * @property isRead whether that is over, so that "not found" does not flash.
 * @property hashes fingerprints of saved and exported reports, for the export sheet.
 */
@Immutable
data class ReportUiState(
    val saved: SavedReport? = null,
    val report: Report? = null,
    val isRead: Boolean = false,
    val hashes: ReportHashes = ReportHashes(),
)

class ReportViewModel(private val store: ReportStore, private val id: String) : ViewModel() {
    /** What its file holds, once it was read. */
    private class Content(val report: Report?)

    private val content = MutableStateFlow<Content?>(null)
    private val deleted = MutableStateFlow(false)

    val uiState: StateFlow<ReportUiState> = combine(store.reports, content, deleted, store.hashes, ::state).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        state(store.reports.value, null, false, store.hashes.value),
    )

    private fun state(reports: List<SavedReport>?, content: Content?, deleted: Boolean, hashes: ReportHashes) =
        ReportUiState(
            saved = reports?.firstOrNull { it.id == id }.takeIf { !deleted },
            report = content?.report.takeIf { !deleted },
            isRead = reports != null && content != null,
            hashes = hashes,
        )

    init {
        viewModelScope.launch {
            store.load()
            content.value = Content(store.read(id))
        }
    }

    /** [report] as something to export. */
    fun exportable(report: SavedReport): Exportable = store.exportable(report)

    /** Remembers that the reports with these fingerprints were exported to a file. */
    fun markExported(hashes: List<String>) {
        viewModelScope.launch { store.markExported(hashes) }
    }

    /**
     * Stores the user's own title and notes for this report, then tells [onResult] whether that worked. An empty [name]
     * goes back to the scanned target. How long they may be is up to the form, where the user sees it.
     */
    fun rename(name: String, description: String, onResult: (isSaved: Boolean) -> Unit) {
        viewModelScope.launch {
            onResult(
                try {
                    store.describe(id, name.trim(), description.trim())
                    true
                } catch (_: IOException) {
                    false
                },
            )
        }
    }

    /** Deletes this report, then calls [onDeleted]. */
    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            store.delete(listOf(id))
            deleted.value = true
            onDeleted()
        }
    }
}
