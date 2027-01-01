package com.danyt.meerkat.core.reports

import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.runtime.snapshotFlow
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
import com.danyt.meerkat.core.storage.CreateFile
import com.danyt.meerkat.core.storage.NewFile
import com.danyt.meerkat.core.storage.writeChosenFile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The choices for reports: write them to a file the user picks, or keep one in the app that a tool has just made.
 *
 * Exports go through the system file picker, so the app needs no storage permission and the user decides
 * where the file lands. Exported files are not encrypted.
 *
 * The fingerprint of a single report helps to spot copies: the sheet asks before saving one that is already in
 * the app, and says so when it was exported before.
 *
 * This has to be there while the sheet is closed, too. So the answer of the file picker arrives also when Android has
 * ended the app meanwhile, and the user hears about a file that could not be written after they have closed the sheet.
 *
 * @param visible whether the sheet is open.
 * @param reports what to export. Several go into one ZIP file. Without any there is no sheet. Null while the app is
 *   still finding out, as it has to when it was ended meanwhile.
 * @param hashes the fingerprints of saved and exported reports, from [ReportStore.hashes].
 * @param onExported called with the fingerprints of the reports after they were written to a file. An open sheet closes
 *   then.
 * @param onSave saves the report inside the app. The sheet closes itself afterwards. Null hides that choice,
 *   for reports that are saved already.
 */
@Composable
fun ReportSheet(
    visible: Boolean,
    reports: List<Exportable>?,
    hashes: ReportHashes,
    onDismiss: () -> Unit,
    onExported: (hashes: List<String>) -> Unit,
    onSave: (() -> Unit)? = null,
) {
    val isOpen = visible && !reports.isNullOrEmpty()
    val export = rememberExport(isOpen, reports, onExported)
    if (isOpen) {
        OpenReportSheet(reports.orEmpty(), export, hashes, onDismiss, onSave)
    } else if (export.written == false) {
        ConfirmDialog(
            title = stringResource(R.string.report_export_failed_title),
            message = stringResource(R.string.report_export_failed_message),
            confirmLabel = stringResource(R.string.action_ok),
            dismissLabel = null,
            onConfirm = { export.written = null },
            onDismiss = { export.written = null },
        )
    }
}

@Composable
private fun OpenReportSheet(
    reports: List<Exportable>,
    export: ReportExport,
    hashes: ReportHashes,
    onDismiss: () -> Unit,
    onSave: (() -> Unit)?,
) {
    val hash = reports.singleOrNull()?.hash
    // Kept outside of the sheet, which is replaced by one of another shape when the device is turned.
    var confirmCopy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val done = saved || export.written == true
    val title = if (hash != null) {
        stringResource(R.string.report_sheet_title)
    } else {
        stringResource(R.string.reports_export_several, reports.size)
    }
    BottomSheet(onDismiss = onDismiss, title = title) {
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
            comesBack = remember(reports) { canComeBack(reports) },
            note = when {
                export.written == false -> R.string.report_export_failed
                hash == null -> R.string.reports_export_zip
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
    onExported: (hashes: List<String>) -> Unit,
    onSave: (Report, onResult: (SavedReport?) -> Unit) -> Unit,
    onOpenReport: (id: String) -> Unit,
) {
    var savedId by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }
    // Cut to what a report file may hold, so the copy saved, exported, and checked for copies is one that can be read
    // back.
    val snapshot = remember(visible) { if (visible) report().withinLimits() else null }
    ReportSheet(
        visible = visible,
        reports = remember(snapshot) { listOfNotNull(snapshot?.exportable()) },
        hashes = hashes,
        onDismiss = onDismiss,
        onExported = onExported,
        onSave = {
            if (snapshot != null) {
                onSave(snapshot) { stored ->
                    savedId = stored?.id
                    failed = stored == null
                }
            }
        },
    )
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

/**
 * The rows of the sheet, with [note] below them.
 *
 * @param comesBack whether what is exported as JSON can be imported again as a whole.
 */
@Composable
private fun ReportChoices(
    alreadySaved: Boolean,
    comesBack: Boolean,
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
            onClick = { export.start(ReportFormat.Text) },
        )
        GroupedRow(
            title = stringResource(R.string.report_export_csv),
            subtitle = stringResource(R.string.report_export_csv_description),
            titleColor = accent,
            onClick = { export.start(ReportFormat.Csv) },
        )
        GroupedRow(
            title = stringResource(R.string.report_export_json),
            subtitle = stringResource(
                if (comesBack) R.string.report_export_json_description else R.string.reports_export_json_large,
            ),
            titleColor = accent,
            onClick = { export.start(ReportFormat.Json) },
        )
        Note(stringResource(note), Modifier.padding(horizontal = 16.dp).padding(top = 10.dp))
    }
}

/**
 * Writes reports to a file the user picks, in the format that it is [started][start] with.
 *
 * @property written whether that worked the last time, or null while nothing has been written.
 */
private class ReportExport(written: MutableState<Boolean?>, val start: (ReportFormat) -> Unit) {
    var written: Boolean? by written
}

/**
 * Exports [reports], and counts a file that was picked while there are none as one that could not be written. While
 * they are null, it waits for them. Backing out of the picker changes nothing.
 *
 * @param isOpen whether the sheet is open. What it has shown is forgotten with it.
 */
@Composable
private fun rememberExport(
    isOpen: Boolean,
    reports: List<Exportable>?,
    onExported: (hashes: List<String>) -> Unit,
): ReportExport {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hashes = remember(reports) { reports?.map { it.hash } }
    val written = remember(isOpen, hashes) { mutableStateOf<Boolean?>(null) }
    val currentWritten by rememberUpdatedState(written)
    val currentReports by rememberUpdatedState(reports)
    val currentOnExported by rememberUpdatedState(onExported)
    // Android can end the app while the user is choosing a place.
    var format by rememberSaveable { mutableStateOf(ReportFormat.Text) }
    var isPicking by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(CreateFile()) { uri ->
        isPicking = false
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // What goes into the file is what there is now, also when that is something else by the end.
            val chosen = snapshotFlow { currentReports }.filterNotNull().first()
            val own = currentWritten
            val tell = currentOnExported
            if (chosen.isNotEmpty() && writeChosenFile(context, uri, reportFile(chosen, format).write)) {
                tell(chosen.map { it.hash })
                own.value = true
            } else {
                currentWritten.value = false
            }
        }
    }
    return ReportExport(written) { chosen ->
        // A second tap before the picker comes up would have both files written in the same format.
        if (isPicking) return@ReportExport
        isPicking = true
        format = chosen
        val file = reportFile(reports.orEmpty(), chosen)
        picker.launch(NewFile(file.name, file.type))
    }
}
