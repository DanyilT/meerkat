package com.danyt.meerkat.feature.reports

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.Corners
import com.danyt.meerkat.core.design.EmptyState
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.HeaderButton
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.LoadingIndicator
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.TitleHint
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.glidingTo
import com.danyt.meerkat.core.design.groupedItems
import com.danyt.meerkat.core.design.rememberComingRows
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.reports.Imported
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.ReportSheet
import com.danyt.meerkat.core.reports.SavedReport
import com.danyt.meerkat.core.reports.ZIP_TYPE
import com.danyt.meerkat.core.reports.exportable
import com.danyt.meerkat.core.reports.formatReportDate
import kotlinx.coroutines.delay

/**
 * The saved reports, newest first, with a way to bring in those that were exported as JSON. Holding one selects it, to
 * export or delete it together with others.
 */
@Composable
fun ReportsScreen(
    viewModel: ReportsViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenReport: (id: String) -> Unit,
    onEditReport: (id: String) -> Unit,
) {
    val intro = rememberIntro(intros, IntroKeys.REPORTS)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.import(uri)
    }
    val selection = rememberReportSelection(state.reports)
    val chosen = selection.reports
    var showExport by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = chosen.isNotEmpty(), onBack = selection::clear)

    ReportsContent(
        reports = state.reports,
        import = importing(state.import.isBusy),
        selection = selection,
        actions = ReportsActions(
            onBack = onBack,
            onInfo = intro.open.takeIf { intro.enabled },
            onImport = { picker.launch(ImportTypes) },
            onOpen = onOpenReport,
            onEdit = {
                chosen.singleOrNull()?.let { onEditReport(it.id) }
                selection.clear()
            },
            onExport = { showExport = true },
            onDelete = { confirmDelete = true },
        ),
    )

    IntroDialog(intro, stringResource(R.string.feature_reports_title)) {
        InfoText(stringResource(R.string.intro_reports_what))
        InfoHeading(stringResource(R.string.intro_features))
        InfoText(stringResource(R.string.intro_reports_features))
        InfoText(stringResource(R.string.intro_reports_encrypted))
    }

    // Whether what the open sheet shows is in a file by now. The selection has served its purpose then.
    var isExported by remember { mutableStateOf(false) }
    ReportSheet(
        visible = showExport,
        reports = remember(chosen, state.reports == null) {
            if (state.reports == null) null else chosen.map(viewModel::exportable)
        },
        hashes = state.hashes,
        onDismiss = {
            showExport = false
            if (isExported) selection.clear()
            isExported = false
        },
        onExported = { hashes ->
            viewModel.markExported(hashes)
            isExported = showExport
        },
    )
    if (confirmDelete && chosen.isNotEmpty()) {
        ConfirmDialog(
            title = if (chosen.size == 1) {
                stringResource(R.string.report_delete_title)
            } else {
                stringResource(R.string.reports_delete_several, chosen.size)
            },
            message = stringResource(R.string.report_delete_message),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = {
                confirmDelete = false
                viewModel.delete(chosen.map { it.id })
            },
            onDismiss = { confirmDelete = false },
        )
    }

    when (val result = state.import.result) {
        is Imported.Copy -> ConfirmDialog(
            title = stringResource(R.string.report_duplicate_title),
            message = stringResource(R.string.report_duplicate_import_message, result.report.title),
            confirmLabel = stringResource(R.string.report_duplicate_import_confirm),
            onConfirm = viewModel::keepCopy,
            onDismiss = viewModel::onImportShown,
        )
        is Imported.Several -> ImportOutcome(
            title = stringResource(R.string.reports_import_done),
            message = result.lines(LocalResources.current).joinToString("\n"),
            onSeen = viewModel::onImportShown,
        )
        is Imported.Failure -> ImportOutcome(
            title = stringResource(R.string.reports_import_failed),
            message = stringResource(result.text),
            onSeen = viewModel::onImportShown,
        )
        is Imported.One, null -> Unit
    }
}

@Composable
private fun ImportOutcome(title: String, message: String, onSeen: () -> Unit) = ConfirmDialog(
    title = title,
    message = message,
    confirmLabel = stringResource(R.string.action_ok),
    dismissLabel = null,
    onConfirm = onSeen,
    onDismiss = onSeen,
)

/** What can be imported. Some file managers label .json files as plain text or as unknown data. */
private val ImportTypes =
    arrayOf("application/json", "text/plain", "application/octet-stream", ZIP_TYPE, "application/x-zip-compressed")

/**
 * Those of [all] reports that were picked to do something with them. It is a list of their [ids], which outlasts the
 * screen, and the reports as well.
 */
private class ReportSelection(all: List<SavedReport>, private val ids: MutableState<List<String>>) {
    private val chosen = ids.value.toHashSet()

    /** Those that are still there, in the order of the list. */
    val reports = all.filter { it.id in chosen }

    fun toggle(report: SavedReport) {
        ids.value = if (report in this) ids.value - report.id else ids.value + report.id
    }

    fun add(others: List<SavedReport>) {
        ids.value = (ids.value + others.map { it.id }).distinct()
    }

    fun clear() {
        ids.value = emptyList()
    }

    operator fun contains(report: SavedReport) = report.id in chosen
}

@Composable
private fun rememberReportSelection(reports: List<SavedReport>?): ReportSelection {
    val ids = rememberSaveable { mutableStateOf(emptyList<String>()) }
    return remember(reports, ids.value) { ReportSelection(reports.orEmpty(), ids) }
}

private class ReportsActions(
    val onBack: () -> Unit = {},
    val onInfo: (() -> Unit)? = null,
    val onImport: () -> Unit = {},
    val onOpen: (id: String) -> Unit = {},
    val onEdit: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onDelete: () -> Unit = {},
)

@Composable
private fun ReportsContent(
    reports: List<SavedReport>?,
    import: Importing,
    selection: ReportSelection,
    actions: ReportsActions,
) {
    val count = selection.reports.size
    val isSelecting = count > 0
    val end = TitleHint(AppIcons.Close, stringResource(R.string.reports_select_end), leaves = false)
    // A section for each tool, in the order in which the tools are listed. In each the newest ones are at the top.
    val groups = remember(reports) { reports.orEmpty().groupBy { it.kind } }
    val sections = ReportKind.entries.map { kind -> kind to rememberComingRows(groups[kind].orEmpty()) { it.id } }
    val last = groups.keys.maxByOrNull { it.ordinal }
    AppScaffold(
        title = if (isSelecting) {
            stringResource(R.string.reports_selected, count)
        } else {
            stringResource(R.string.feature_reports_title)
        },
        onTitleClick = if (isSelecting) selection::clear else actions.onBack,
        titleHint = end.takeIf { isSelecting },
        actions = { ReportsButtons(count, canImport = import == Importing.No, actions) },
    ) {
        item(key = "importing") { Unfolds(import == Importing.Long) { ImportRow() } }
        sections.forEach { (kind, rows) ->
            groupedItems(
                key = kind.code,
                rows = rows,
                header = { stringResource(kind.label) },
                headerAction = { SelectAll(kind, groups[kind].orEmpty(), selection) },
                footer = if (kind == last) { { stringResource(R.string.reports_footer) } } else null,
            ) { report ->
                ReportRow(report, isSelecting, report in selection, actions.onOpen, selection::toggle)
            }
        }
        when {
            reports == null -> item(key = "reading") {
                Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                    LoadingIndicator()
                }
            }
            // Otherwise the first ones are about to come.
            reports.isEmpty() && import != Importing.Long -> item(key = "empty") {
                EmptyState(
                    title = stringResource(R.string.reports_empty_title),
                    icon = AppIcons.Reports,
                    message = stringResource(R.string.reports_empty_message),
                    action = {
                        PrimaryButton(
                            text = stringResource(R.string.reports_import),
                            onClick = actions.onImport,
                            enabled = import == Importing.No,
                        )
                    },
                    fills = true,
                )
            }
        }
    }
}

/** The button that selects all [reports] of one tool. It is there while some are selected, and not all of these. */
@Composable
private fun SelectAll(kind: ReportKind, reports: List<SavedReport>, selection: ReportSelection) =
    Unfolds(selection.reports.isNotEmpty() && !reports.all(selection::contains), sideways = true) {
        HeaderButton(
            text = stringResource(R.string.reports_select_all),
            clickLabel = stringResource(R.string.reports_select_section, stringResource(kind.label)),
            onClick = { selection.add(reports) },
        )
    }

/** Whether the app is taking in reports from a file, and whether that lasts long enough to say so. */
private enum class Importing { No, Short, Long }

@Composable
private fun importing(isBusy: Boolean): Importing {
    var isLong by remember { mutableStateOf(false) }
    LaunchedEffect(isBusy) {
        if (isBusy) delay(LONG_MILLIS)
        isLong = isBusy
    }
    return if (!isBusy) Importing.No else if (isLong) Importing.Long else Importing.Short
}

/** One report is usually there by then, and would only have something flash up. */
private const val LONG_MILLIS = 250L

/** Stands above the list while reports come in from a file with many of them. */
@Composable
private fun ImportRow() = Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(bottom = 18.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    LoadingIndicator()
    Text(
        text = stringResource(R.string.reports_importing),
        style = AppTheme.typography.subhead,
        color = AppTheme.colors.secondaryLabel,
    )
}

/** One report of the list. While some are selected, a tap selects it too, or takes it out again. */
@Composable
private fun ReportRow(
    report: SavedReport,
    isSelecting: Boolean,
    isSelected: Boolean,
    onOpen: (id: String) -> Unit,
    onToggle: (SavedReport) -> Unit,
) {
    val tint by glidingTo(if (isSelected) SELECTED_TINT else 0f)
    val accent = AppTheme.colors.accent
    val state = if (isSelecting) Modifier.semantics { selected = isSelected } else Modifier
    val toggle = stringResource(if (isSelected) R.string.reports_unselect else R.string.reports_select)
    GroupedRow(
        title = report.displayTitle,
        modifier = Modifier.drawBehind { drawMark(accent, tint) }.then(state),
        subtitle = formatReportDate(report.createdAt),
        icon = if (isSelected) AppIcons.Check else report.kind.icon,
        softIcon = isSelecting && !isSelected,
        chevron = !isSelecting,
        onClick = { if (isSelecting) onToggle(report) else onOpen(report.id) },
        onLongClick = { onToggle(report) },
        clickLabel = toggle.takeIf { isSelecting },
        longClickLabel = toggle,
    )
}

/** What marks a selected row: a tinted field that keeps the same distance from its card on all sides. */
private fun DrawScope.drawMark(color: Color, alpha: Float) {
    val side = MarkInset.toPx()
    val gap = 1.dp.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(side, gap),
        size = Size(size.width - side * 2, size.height - gap * 2),
        cornerRadius = CornerRadius((Corners.Card - MarkInset).toPx()),
        alpha = alpha,
    )
}

/** The buttons at the top right: those of the list, or those for the [count] reports that are selected. */
@Composable
private fun ReportsButtons(count: Int, canImport: Boolean, actions: ReportsActions) {
    Swap(count, key = { it > 0 }, alignment = Alignment.CenterEnd, resizes = false) { shown ->
        Row {
            if (shown > 0) {
                Unfolds(shown == 1, sideways = true) {
                    IconButton(AppIcons.Edit, stringResource(R.string.report_edit), actions.onEdit)
                }
                IconButton(AppIcons.Export, stringResource(R.string.report_export), actions.onExport)
                IconButton(AppIcons.Trash, stringResource(R.string.action_delete), actions.onDelete)
            } else {
                actions.onInfo?.let { IconButton(AppIcons.Info, stringResource(R.string.intro_button), it) }
                IconButton(
                    icon = AppIcons.Plus,
                    contentDescription = stringResource(R.string.reports_import),
                    onClick = actions.onImport,
                    enabled = canImport,
                )
            }
        }
    }
}

private const val SELECTED_TINT = 0.1f
private val MarkInset = 5.dp

internal val ReportKind.label: Int
    get() = when (this) {
        ReportKind.Lan -> R.string.feature_lan_title
        ReportKind.Ports -> R.string.feature_ports_title
        ReportKind.Wifi -> R.string.report_kind_wifi
        ReportKind.Bluetooth -> R.string.report_kind_bluetooth
        ReportKind.Cell -> R.string.report_kind_cell
        ReportKind.Nfc -> R.string.report_kind_nfc
        ReportKind.Ping -> R.string.tool_ping_title
        ReportKind.Traceroute -> R.string.tool_traceroute_title
        ReportKind.Dns -> R.string.tool_dns_title
        ReportKind.Whois -> R.string.tool_whois_title
        ReportKind.Speed -> R.string.tool_speed_title
        ReportKind.Device -> R.string.tool_device_title
        ReportKind.Telnet -> R.string.tool_telnet_title
        ReportKind.Ssh -> R.string.feature_ssh_title
        ReportKind.Terminal -> R.string.feature_terminal_title
        ReportKind.Netcat -> R.string.tool_netcat_title
    }

private val ReportKind.icon
    get() = when (this) {
        ReportKind.Lan -> AppIcons.Lan
        ReportKind.Ports -> AppIcons.Ports
        ReportKind.Wifi -> AppIcons.Wifi
        ReportKind.Bluetooth -> AppIcons.Bluetooth
        ReportKind.Cell -> AppIcons.Cell
        ReportKind.Nfc -> AppIcons.Nfc
        ReportKind.Ping -> AppIcons.Ping
        ReportKind.Traceroute -> AppIcons.Route
        ReportKind.Dns -> AppIcons.Dns
        ReportKind.Whois -> AppIcons.IdCard
        ReportKind.Speed -> AppIcons.Speed
        ReportKind.Device -> AppIcons.Phone
        ReportKind.Telnet, ReportKind.Ssh -> AppIcons.Terminal
        ReportKind.Terminal -> AppIcons.Prompt
        ReportKind.Netcat -> AppIcons.Plug
    }

@Preview
@Composable
private fun ReportsScreenPreview() {
    val reports = listOf(
        SavedReport("a", ReportKind.Lan, "192.168.1.0/24", 1_780_000_000_000, "Home", "", hash = "a", size = 0),
        SavedReport("b", ReportKind.Ports, "192.168.1.20", 1_779_000_000_000, "", "", hash = "b", size = 0),
    )
    AppTheme {
        val ids = remember { mutableStateOf(listOf("b")) }
        ReportsContent(reports, Importing.Long, ReportSelection(reports, ids), ReportsActions())
    }
}
