package com.danyt.meerkat.feature.reports

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.FactRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.LoadingIndicator
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.dataTableItems
import com.danyt.meerkat.core.design.rememberColumnWidths
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.reports.MAX_REPORT_NAME
import com.danyt.meerkat.core.reports.MAX_REPORT_TEXT
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.ReportSheet
import com.danyt.meerkat.core.reports.SavedReport
import com.danyt.meerkat.core.reports.exportable
import com.danyt.meerkat.core.reports.formatReportDate

/**
 * One saved report: its details and its table, with edit, export, and delete.
 *
 * @param startsEditing whether its title and notes can be changed right away.
 */
@Composable
fun ReportScreen(viewModel: ReportViewModel, startsEditing: Boolean, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val saved = state.saved
    var showExport by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(startsEditing) }
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(saved?.description.orEmpty()) }
    var isSaving by remember { mutableStateOf(false) }
    var isNotSaved by rememberSaveable { mutableStateOf(false) }
    // The title of an imported report can be longer already.
    val nameLimit = maxOf(MAX_REPORT_NAME, saved?.name.orEmpty().length)

    // Back while editing leaves edit mode and drops the changes.
    BackHandler(enabled = editing) { editing = false }

    ReportContent(
        state = state,
        edit = if (editing && saved != null) {
            ReportEdit(
                name = name,
                notes = notes,
                nameLimit = nameLimit,
                onName = { name = it },
                onNotes = { notes = it },
            )
        } else {
            null
        },
        actions = ReportActions(
            onBack = onBack,
            onEdit = {
                name = saved?.name.orEmpty()
                notes = saved?.description.orEmpty()
                editing = true
            },
            onCancelEdit = { editing = false },
            onSaveEdit = {
                if (!isSaving) {
                    isSaving = true
                    viewModel.rename(name, notes) { isSaved ->
                        isSaving = false
                        // What was typed stays in the form otherwise.
                        if (isSaved) editing = false else isNotSaved = true
                    }
                }
            },
            onExport = { showExport = true },
            onDelete = { confirmDelete = true },
        ),
    )

    ReportSheet(
        visible = showExport,
        reports = remember(saved, state.isRead) {
            if (saved == null && !state.isRead) null else listOfNotNull(saved?.let(viewModel::exportable))
        },
        hashes = state.hashes,
        onDismiss = { showExport = false },
        onExported = viewModel::markExported,
    )
    if (isNotSaved) {
        ConfirmDialog(
            title = stringResource(R.string.report_save_failed_title),
            message = stringResource(R.string.report_save_failed_message),
            confirmLabel = stringResource(R.string.action_ok),
            dismissLabel = null,
            onConfirm = { isNotSaved = false },
            onDismiss = { isNotSaved = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.report_delete_title),
            message = stringResource(R.string.report_delete_message),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = {
                confirmDelete = false
                viewModel.delete(onDeleted = onBack)
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** The title and notes while they are being edited. The title may have up to [nameLimit] characters. */
private class ReportEdit(
    val name: String,
    val notes: String,
    val nameLimit: Int,
    val onName: (String) -> Unit,
    val onNotes: (String) -> Unit,
) {
    val fits: Boolean get() = name.trim().length <= nameLimit && notes.trim().length <= MAX_REPORT_TEXT
}

private class ReportActions(
    val onBack: () -> Unit = {},
    val onEdit: () -> Unit = {},
    val onCancelEdit: () -> Unit = {},
    val onSaveEdit: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onDelete: () -> Unit = {},
)

@Composable
private fun ReportContent(state: ReportUiState, edit: ReportEdit?, actions: ReportActions) {
    val saved = state.saved
    val report = state.report
    val copy = rememberCopyText()
    val widths = rememberColumnWidths(report?.columns.orEmpty(), report?.rows.orEmpty())
    // While editing, the large title follows what is typed.
    val title = when {
        saved == null -> stringResource(R.string.report_title)
        edit != null -> edit.name.ifBlank { saved.title }
        else -> saved.displayTitle
    }
    AppScaffold(
        title = title,
        onTitleClick = actions.onBack,
        actions = {
            ReportBarButtons(editing = edit != null, enabled = saved != null, canSave = edit?.fits == true, actions)
        },
    ) {
        if (saved == null) {
            if (state.isRead) item { Note(stringResource(R.string.report_missing), NoteInset) }
            return@AppScaffold
        }
        // The notes under the title, which turn into the title and notes fields in edit mode.
        item(key = "head") {
            Swap(edit, key = { it != null }) { edit ->
                if (edit != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TextField(
                            value = edit.name,
                            onValueChange = edit.onName,
                            label = stringResource(R.string.report_edit_title),
                            placeholder = saved.title,
                            error = tooLong(edit.name, edit.nameLimit),
                            clearable = true,
                        )
                        TextField(
                            value = edit.notes,
                            onValueChange = edit.onNotes,
                            label = stringResource(R.string.report_edit_notes),
                            placeholder = stringResource(R.string.report_edit_notes_placeholder),
                            error = tooLong(edit.notes, MAX_REPORT_TEXT),
                            singleLine = false,
                        )
                    }
                } else if (saved.description.isNotBlank()) {
                    Text(
                        text = saved.description,
                        style = AppTheme.typography.subhead,
                        color = AppTheme.colors.secondaryLabel,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 18.dp),
                    )
                }
            }
        }
        if (report == null) {
            item(key = "reading") {
                if (state.isRead) Note(stringResource(R.string.report_unreadable), NoteInset) else {
                    LoadingIndicator(Modifier.fillMaxWidth().padding(top = 24.dp))
                }
            }
            return@AppScaffold
        }
        item(key = "details") {
            GroupedSection(
                header = stringResource(R.string.device_details),
                footer = stringResource(R.string.report_copy_hint),
            ) {
                FactRow(stringResource(R.string.report_saved_on), formatReportDate(saved.createdAt))
                report.details.forEach { (label, value) -> FactRow(label, value) }
                // The start of the fingerprint is enough to compare two reports by eye. Copying gives all of it.
                val hash = saved.hash
                FactRow(stringResource(R.string.report_fingerprint), hash.take(FINGERPRINT_SHOWN), copied = hash)
            }
        }
        if (report.rows.isNotEmpty()) {
            dataTableItems(
                key = "table",
                columns = report.columns,
                rows = report.rows,
                widths = widths,
                modifier = Modifier.padding(horizontal = 16.dp),
                rawOutput = report.kind.rawOutput,
                onRowLongClick = { index -> copy(report.rows[index].joinToString("\t")) },
            )
        }
    }
}

private val NoteInset = Modifier.padding(horizontal = 16.dp)

/** The top-right buttons. The normal set and the edit-mode set cross-fade when edit mode starts or ends. */
@Composable
private fun ReportBarButtons(editing: Boolean, enabled: Boolean, canSave: Boolean, actions: ReportActions) {
    Swap(editing, alignment = Alignment.CenterEnd, resizes = false) { inEditMode ->
        Row {
            if (inEditMode) {
                IconButton(AppIcons.Close, stringResource(R.string.report_edit_cancel), actions.onCancelEdit)
                IconButton(
                    icon = AppIcons.Check,
                    contentDescription = stringResource(R.string.report_edit_done),
                    onClick = actions.onSaveEdit,
                    enabled = canSave,
                )
            } else {
                IconButton(AppIcons.Edit, stringResource(R.string.report_edit), actions.onEdit, enabled = enabled)
                IconButton(AppIcons.Export, stringResource(R.string.report_export), actions.onExport, enabled = enabled)
                IconButton(AppIcons.Trash, stringResource(R.string.action_delete), actions.onDelete, enabled = enabled)
            }
        }
    }
}

/** What to say about [text] in its field when it has more than [limit] characters, or null when it fits. */
@Composable
private fun tooLong(text: String, limit: Int): String? =
    if (text.trim().length > limit) stringResource(R.string.report_edit_too_long, text.trim().length, limit) else null

private const val FINGERPRINT_SHOWN = 16

private val PreviewReport = Report(
    id = "a",
    kind = ReportKind.Ports,
    title = "192.168.1.20",
    createdAt = 1_780_000_000_000,
    details = listOf("Protocol" to "TCP", "Ports checked" to "100 / 100"),
    columns = listOf("Port", "Service"),
    rows = listOf(listOf("22", "SSH"), listOf("443", "HTTPS")),
)

private val PreviewState = PreviewReport.run {
    val notes = "Baseline scan. Compare after updating."
    val saved = SavedReport(id, kind, title, createdAt, "NAS before the firmware update", notes, "0123456789abcdef", 0)
    ReportUiState(saved, this, isRead = true)
}

@Preview
@Composable
private fun ReportScreenPreview() {
    AppTheme { ReportContent(PreviewState, edit = null, ReportActions()) }
}

@Preview
@Composable
private fun ReportScreenEditingPreview() {
    AppTheme {
        val edit = ReportEdit("My NAS", "Baseline scan.", MAX_REPORT_NAME, onName = {}, onNotes = {})
        ReportContent(PreviewState, edit, ReportActions())
    }
}
