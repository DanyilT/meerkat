package com.danyt.meerkat.core.reports

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.LocalSheetClose
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.storage.writeChosenFile
import kotlinx.coroutines.launch

/**
 * The choices for a report: keep it in the app, or write it to a file the user picks.
 *
 * Exports go through the system file picker, so the app needs no storage permission and the user decides
 * where the file lands. Exported files are not encrypted.
 *
 * The sheet uses the report's fingerprint to spot copies: it asks before saving a report that is already in
 * the app, and says so when the report was exported before.
 *
 * @param hashes the fingerprints of saved and exported reports, from [ReportStore.hashes].
 * @param onExported called with the report's fingerprint after it was written to a file.
 * @param onSave saves the report inside the app. The sheet closes itself afterwards. Null hides that choice,
 *   for a report opened from the app.
 */
@Composable
fun ReportSheet(
    report: Report,
    hashes: ReportHashes,
    onDismiss: () -> Unit,
    onExported: (hash: String) -> Unit,
    onSave: (() -> Unit)? = null,
) = ReportSheet(report, rememberExport(report, onExported), hashes, onDismiss, onSave)

@Composable
private fun ReportSheet(
    report: Report,
    export: ReportExport,
    hashes: ReportHashes,
    onDismiss: () -> Unit,
    onSave: (() -> Unit)?,
) {
    val hash = remember(report) { report.contentHash() }
    // Kept outside of the sheet, which is replaced by one of another shape when the device is turned.
    var confirmCopy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val done = saved || export.written == true
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.report_sheet_title)) {
        // Closes the sheet with its animation. Removing it directly would make it vanish.
        val close = LocalSheetClose.current
        LaunchedEffect(done) { if (done) close() }
        val save = onSave?.let {
            {
                // The sheet takes a moment to close, and a second tap must not save a second time.
                if (!saved) it()
                saved = true
            }
        }
        val alreadySaved = hash in hashes.saved
        ReportChoices(
            alreadySaved = alreadySaved,
            note = when {
                export.written == false -> R.string.report_export_failed
                hash in hashes.exported -> R.string.report_export_duplicate
                else -> R.string.report_export_note
            },
            export = export,
            onSave = save?.let { { if (alreadySaved && !saved) confirmCopy = true else it() } },
        )
        if (confirmCopy) {
            ConfirmDialog(
                title = stringResource(R.string.report_duplicate_title),
                message = stringResource(R.string.report_duplicate_save_message),
                confirmLabel = stringResource(R.string.report_duplicate_save_confirm),
                onConfirm = {
                    confirmCopy = false
                    save?.invoke()
                },
                onDismiss = { confirmCopy = false },
            )
        }
    }
}

/**
 * The report sheet for a tool screen, together with the message that follows a save.
 *
 * After a successful save the message offers to open the saved report. After a failed one it says so.
 *
 * @param visible whether the sheet is open. Not to be kept in saved state: when Android ends the app in the background,
 *   the results are gone, and the sheet would come back without them.
 * @param report builds the report from the tool's current results. Called once when the sheet opens; exports,
 *   the copy check, and Save all use that one snapshot, even while the tool keeps scanning.
 * @param onSave stores a report and reports back the stored copy, or null when storing failed.
 * @param onOpenReport opens the saved report with the given id.
 */
@Composable
fun ToolReportSheet(
    visible: Boolean,
    report: () -> Report,
    hashes: ReportHashes,
    onDismiss: () -> Unit,
    onExported: (hash: String) -> Unit,
    onSave: (Report, onResult: (Report?) -> Unit) -> Unit,
    onOpenReport: (id: String) -> Unit,
) {
    var savedId by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }
    // Cut to what a report file may hold, so the copy saved, exported, and checked for copies is one that can be read
    // back.
    val snapshot = remember(visible) { if (visible) report().withinLimits() else null }
    // Outside of the sheet, so the answer of the file picker arrives also when Android ended the app meanwhile, and a
    // file that takes long is still written after the sheet is closed.
    val export = rememberExport(snapshot, onExported)
    if (snapshot != null) {
        ReportSheet(
            report = snapshot,
            export = export,
            hashes = hashes,
            onDismiss = onDismiss,
            onSave = {
                onSave(snapshot) { stored ->
                    savedId = stored?.id
                    failed = stored == null
                }
            },
        )
    }
    if (snapshot == null && export.written == false) {
        ConfirmDialog(
            title = stringResource(R.string.report_export_failed_title),
            message = stringResource(R.string.report_export_failed_message),
            confirmLabel = stringResource(R.string.action_ok),
            dismissLabel = null,
            onConfirm = { export.written = null },
            onDismiss = { export.written = null },
        )
    }
    savedId?.let { id ->
        ConfirmDialog(
            title = stringResource(R.string.report_saved_title),
            message = stringResource(R.string.report_saved_message),
            confirmLabel = stringResource(R.string.action_ok),
            dismissLabel = stringResource(R.string.report_open),
            onConfirm = { savedId = null },
            onSecondary = {
                savedId = null
                onOpenReport(id)
            },
            onDismiss = { savedId = null },
        )
    }
    if (failed) {
        ConfirmDialog(
            title = stringResource(R.string.report_save_failed_title),
            message = stringResource(R.string.report_save_failed_message),
            confirmLabel = stringResource(R.string.action_ok),
            dismissLabel = null,
            onConfirm = { failed = false },
            onDismiss = { failed = false },
        )
    }
}

/** The rows of the sheet, with [note] below them. [onSave] is null for a report that is opened from the app. */
@Composable
private fun ReportChoices(
    alreadySaved: Boolean,
    @StringRes note: Int,
    export: ReportExport,
    onSave: (() -> Unit)?,
) {
    val accent = AppTheme.colors.accent
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        if (onSave != null) {
            GroupedRow(
                title = stringResource(R.string.report_save),
                subtitle = stringResource(
                    if (alreadySaved) R.string.report_save_duplicate else R.string.report_save_description,
                ),
                titleColor = accent,
                onClick = onSave,
            )
        }
        GroupedRow(
            title = stringResource(R.string.report_export_text),
            subtitle = stringResource(R.string.report_export_text_description),
            titleColor = accent,
            onClick = export.asText,
        )
        GroupedRow(
            title = stringResource(R.string.report_export_csv),
            subtitle = stringResource(R.string.report_export_csv_description),
            titleColor = accent,
            onClick = export.asCsv,
        )
        GroupedRow(
            title = stringResource(R.string.report_export_json),
            subtitle = stringResource(R.string.report_export_json_description),
            titleColor = accent,
            onClick = export.asJson,
        )
        Note(stringResource(note), Modifier.padding(horizontal = 16.dp).padding(top = 10.dp))
    }
}

/**
 * Writes a report to a file the user picks, in one of three formats.
 *
 * @property written whether that worked the last time, or null while nothing has been written.
 */
private class ReportExport(
    written: MutableState<Boolean?>,
    val asText: () -> Unit,
    val asCsv: () -> Unit,
    val asJson: () -> Unit,
) {
    var written: Boolean? by written
}

/** Exports [report], and counts a file that was picked while there is none as one that could not be written. */
@Composable
private fun rememberExport(report: Report?, onExported: (hash: String) -> Unit): ReportExport {
    val written = remember(report) { mutableStateOf<Boolean?>(null) }
    val onWritten = {
        if (report != null) onExported(report.contentHash())
        written.value = true
    }
    val onFailed = { written.value = false }
    val toText = rememberExporter("text/plain", onWritten, onFailed) { report?.toText() }
    val toCsv = rememberExporter("text/csv", onWritten, onFailed) { report?.toCsv() }
    val toJson = rememberExporter("application/json", onWritten, onFailed) { report?.toJson() }
    val name = report?.fileName().orEmpty()
    return ReportExport(written, { toText("$name.txt") }, { toCsv("$name.csv") }, { toJson("$name.json") })
}

/**
 * Returns a function that asks the user where to save a file of [mimeType], given a suggested name, and writes
 * [content] there. Without content the file counts as failed. Backing out of the picker reports nothing.
 *
 * @param onWritten called when the file is written, as it was when that began: for the report that is in the file.
 * @param onFailed called when it is not, as it is by then: for whatever is on the screen.
 */
@Composable
private fun rememberExporter(
    mimeType: String,
    onWritten: () -> Unit,
    onFailed: () -> Unit,
    content: () -> String?,
): (String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentContent by rememberUpdatedState(content)
    val currentOnWritten by rememberUpdatedState(onWritten)
    val currentOnFailed by rememberUpdatedState(onFailed)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri ->
        if (uri != null) {
            val text = currentContent()
            val tellWritten = currentOnWritten
            scope.launch {
                if (text != null && writeChosenFile(context, uri, text)) tellWritten() else currentOnFailed()
            }
        }
    }
    return { fileName -> launcher.launch(fileName) }
}
