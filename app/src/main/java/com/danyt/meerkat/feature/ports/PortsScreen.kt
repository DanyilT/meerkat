package com.danyt.meerkat.feature.ports

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.EmptyState
import com.danyt.meerkat.core.design.FieldButton
import com.danyt.meerkat.core.design.FoldingForm
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoItem
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.InfoTextWithIcon
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.RunOutcome
import com.danyt.meerkat.core.design.RunSummary
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.fades
import com.danyt.meerkat.core.design.groupedItems
import com.danyt.meerkat.core.design.rememberComingRows
import com.danyt.meerkat.core.design.rememberNeighbors
import com.danyt.meerkat.core.design.rememberSheetGate
import com.danyt.meerkat.core.design.roughAgoText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.PortsHelpDialog
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.FoundDnsServer
import com.danyt.meerkat.core.links.HostMemory
import com.danyt.meerkat.core.links.OpenInButton
import com.danyt.meerkat.core.links.PortRow
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WithHostsUsedLast
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.links.portIcon
import com.danyt.meerkat.core.links.portLinks
import com.danyt.meerkat.core.links.title
import com.danyt.meerkat.core.net.DNS_PORT
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.PortPreset
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.PortScanState
import com.danyt.meerkat.core.net.PortState
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.ScanStatus
import com.danyt.meerkat.core.net.formatAddressInput
import com.danyt.meerkat.core.net.holds
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.permission.openAppSettings
import com.danyt.meerkat.core.permission.rememberLocalNetworkRequest
import com.danyt.meerkat.core.privacy.MacPrivacyDialog
import com.danyt.meerkat.core.reports.ToolReportSheet

/**
 * The port scanner: pick a host and a set of ports, run the scan, and list what is open. The form folds away for the
 * results, and a tap on one of them opens a sheet about that port.
 */
@Composable
fun PortsScreen(
    viewModel: PortsViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenScope: () -> Unit,
    onOpenReport: (id: String) -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // The device may be on another network when the screen comes back, so the fill-in button is checked again.
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshOwnAddress()
        onPauseOrDispose {}
    }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var accessDenied by rememberSaveable { mutableStateOf(false) }
    var confirmScope by rememberSaveable { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var showPortsHelp by rememberSaveable { mutableStateOf(false) }
    val intro = rememberIntro(intros, IntroKeys.PORTS)
    val resources = LocalResources.current
    var showMacTip by rememberSaveable { mutableStateOf(false) }
    var formOpen by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<Int?>(null) }
    val gate = rememberSheetGate()
    val start = {
        viewModel.startScan()
        // Room for what it finds.
        formOpen = false
    }
    val requestAccess = rememberLocalNetworkRequest { granted -> if (granted) start() else accessDenied = true }

    // Only local addresses are behind the permission. Hosts on the internet need none.
    val proceed = { if (viewModel.hostIsLocal()) requestAccess() else start() }
    // The order before a scan: the MAC address tip (local hosts only), then the scope guard, then the permission.
    val afterTip = { if (viewModel.hostIsOutsideScope()) confirmScope = true else proceed() }
    val scan = {
        focusManager.clearFocus()
        if (viewModel.validate()) {
            if (viewModel.shouldShowMacTip()) showMacTip = true else afterTip()
        }
    }

    val saved by viewModel.dnsServers.collectAsStateWithLifecycle()
    val dns = state.scan.host?.takeIf { state.scan.open.any { it.port == DNS_PORT } }?.let { host ->
        FoundDnsServer(saved.holds(host.toString())) { viewModel.toggleDnsServer(host) }
    }
    PortsContent(
        state = state,
        memory = viewModel.memory,
        dns = dns,
        formOpen = formOpen,
        actions = PortsActions(
            onBack = onBack,
            onToggleForm = {
                focusManager.clearFocus()
                formOpen = !formOpen
            },
            onHost = viewModel::setHost,
            onPreset = viewModel::setPreset,
            onCustomPorts = viewModel::setCustomPorts,
            onProtocol = viewModel::setProtocol,
            onScan = scan,
            onScanAgain = {
                viewModel.repeatLast()
                scan()
            },
            onCancel = viewModel::cancelScan,
            onOpenPort = {
                focusManager.clearFocus()
                opened = it.port
            },
            onUseOwnAddress = viewModel::useOwnAddress,
            onReport = { showReport = true },
            onClear = viewModel::clearResults,
            onOpenScope = onOpenScope,
            onInfo = intro.open.takeIf { intro.enabled },
            onPortsHelp = { showPortsHelp = true },
            onOpenLink = onOpenLink,
        ),
    )

    val result = state.scan.open.firstOrNull { it.port == opened }
    LaunchedEffect(opened, result == null) { if (result == null) opened = null }
    val neighbors = rememberNeighbors(state.scan.open.map { it.port }, result?.port) { opened = it }
    state.scan.host?.let { host ->
        if (result == null || !gate.isOpen) return@let
        PortSheet(
            host = host,
            result = result,
            neighbors = neighbors,
            dns = dns.takeIf { result.port == DNS_PORT },
            // The browser covers the whole app, so the sheet can stay as it is.
            onOpen = { link -> if (link is ToolLink.Web) onOpenLink(link) else gate.leave { onOpenLink(link) } },
            onDismiss = { opened = null },
        )
    }

    IntroDialog(intro, stringResource(R.string.feature_ports_title)) {
        InfoTextWithIcon(
            text = stringResource(R.string.intro_ports_what),
            icon = AppIcons.Pin,
            name = stringResource(R.string.ports_use_own),
        )
        InfoHeading(stringResource(R.string.intro_modes))
        InfoItem(stringResource(R.string.ports_preset_common), stringResource(R.string.intro_ports_common))
        InfoItem(stringResource(R.string.ports_preset_well_known), stringResource(R.string.intro_ports_well_known))
        InfoItem(stringResource(R.string.ports_preset_custom), stringResource(R.string.intro_ports_custom))
        InfoHeading(stringResource(R.string.intro_features))
        InfoText(stringResource(R.string.intro_ports_features))
        InfoText(stringResource(R.string.intro_report))
        InfoText(stringResource(R.string.intro_scope))
    }
    if (showPortsHelp) PortsHelpDialog(state.protocol, onDismiss = { showPortsHelp = false })

    ToolReportSheet(
        visible = showReport,
        report = { portsReport(resources, state) },
        hashes = state.reportHashes,
        onDismiss = { showReport = false },
        onExported = viewModel::markExported,
        onSave = viewModel::saveReport,
        onOpenReport = onOpenReport,
    )

    if (showMacTip) {
        // Closing the tip carries on with the scan. Leaving for Wi-Fi settings does not.
        val close = { forever: Boolean, scan: Boolean ->
            showMacTip = false
            viewModel.closeMacTip(forever)
            if (scan) afterTip()
        }
        MacPrivacyDialog(
            onDismiss = { close(false, true) },
            onDontShowAgain = { close(true, true) },
            onOpenedSettings = { close(false, false) },
        )
    }

    if (confirmScope) {
        ConfirmDialog(
            title = stringResource(R.string.scope_warning_title),
            message = stringResource(R.string.scope_warning_message, state.host.trim()),
            confirmLabel = stringResource(R.string.scope_warning_confirm),
            destructive = true,
            onConfirm = {
                confirmScope = false
                proceed()
            },
            onDismiss = { confirmScope = false },
        )
    }
    if (accessDenied) {
        ConfirmDialog(
            title = stringResource(R.string.lan_access_title),
            message = stringResource(R.string.lan_access_message),
            confirmLabel = stringResource(R.string.lan_access_open_settings),
            onConfirm = {
                accessDenied = false
                openAppSettings(context)
            },
            onDismiss = { accessDenied = false },
        )
    }
}

private class PortsActions(
    val onBack: () -> Unit = {},
    val onToggleForm: () -> Unit = {},
    val onHost: (String) -> Unit = {},
    val onPreset: (PortPreset) -> Unit = {},
    val onCustomPorts: (String) -> Unit = {},
    val onProtocol: (Protocol) -> Unit = {},
    val onScan: () -> Unit = {},
    val onScanAgain: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onOpenPort: (PortResult) -> Unit = {},
    val onUseOwnAddress: () -> Unit = {},
    val onReport: () -> Unit = {},
    val onClear: () -> Unit = {},
    val onOpenScope: () -> Unit = {},
    val onInfo: (() -> Unit)? = null,
    val onPortsHelp: () -> Unit = {},
    val onOpenLink: (ToolLink) -> Unit = {},
)

@Composable
private fun PortsContent(
    state: PortsUiState,
    memory: HostMemory,
    dns: FoundDnsServer?,
    formOpen: Boolean,
    actions: PortsActions,
) {
    val scan = state.scan
    val running = scan.status == ScanStatus.Running
    // The tools for the host that was scanned, which may differ from what is in the form now.
    val links = remember(scan.host) {
        scan.host?.let { hostLinks(it.toString()) }.orEmpty().filterNot { it is ToolLink.Ports }
    }
    val rows = rememberComingRows(scan.open) { it.port }
    val animate = AppTheme.animationsEnabled
    AppScaffold(
        title = stringResource(R.string.feature_ports_title),
        onTitleClick = actions.onBack,
        actions = {
            actions.onInfo?.let { IconButton(AppIcons.Info, stringResource(R.string.intro_button), it) }
            IconButton(AppIcons.Shield, stringResource(R.string.scope_title), actions.onOpenScope)
            IconButton(
                icon = AppIcons.Reports,
                contentDescription = stringResource(R.string.report_button),
                onClick = actions.onReport,
                enabled = state.hasReport,
            )
        },
        onClear = actions.onClear.takeIf { state.hasReport },
        outcome = when {
            scan.status != ScanStatus.Finished -> null
            scan.open.isEmpty() -> RunOutcome.FoundNothing
            else -> RunOutcome.Found
        },
    ) {
        item(key = "setup") {
            FoldingForm(
                summary = if (scan.status == ScanStatus.Idle) null else summaryOf(scan, running, actions),
                isOpen = formOpen,
                onToggle = actions.onToggleForm.takeIf { !running },
            ) { PortsSetup(state, memory, running, actions) }
        }
        groupedItems(
            key = "ports",
            rows = rows,
            header = { pluralStringResource(R.plurals.ports_open, scan.open.size, scan.open.size) },
            headerAction = { OpenInButton(links, actions.onOpenLink, dns) },
            footer = { countsOf(scan) },
        ) { result ->
            PortRow(
                title = result.port.toString(),
                service = serviceName(result.port, result.protocol),
                links = scan.host?.let { portLinks(it, result.port, result.protocol) }.orEmpty(),
                copyText = "${scan.host}:${result.port}",
                onOpen = actions.onOpenLink,
                onClick = { actions.onOpenPort(result) },
                dns = dns.takeIf { result.port == DNS_PORT },
                icon = portIcon(result.port, result.protocol),
            )
        }
        if (scan.open.isEmpty() && scan.status != ScanStatus.Idle && !running) {
            item(key = "none") {
                EmptyState(
                    title = stringResource(R.string.ports_none_title),
                    modifier = Modifier.fades(this, animate),
                    icon = AppIcons.Ports,
                    message = countsOf(scan),
                    action = { OpenInButton(links, actions.onOpenLink) },
                )
            }
        }
    }
}

/** What the results belong to, which may differ from what is in the form now, and how the scan went. */
@Composable
private fun summaryOf(scan: PortScanState, running: Boolean, actions: PortsActions): RunSummary {
    val preset = PortPreset.entries.firstOrNull { it.name == scan.preset }?.let { stringResource(it.label) }
    val protocol = stringResource(scan.protocol.label)
    return RunSummary(
        title = scan.host?.toString().orEmpty(),
        detail = {
            val rest = when (scan.status) {
                ScanStatus.Running ->
                    pluralStringResource(R.plurals.ports_progress, scan.total, scan.scanned, scan.total)
                ScanStatus.Cancelled -> stringResource(R.string.ports_stopped, scan.scanned, scan.total)
                else -> roughAgoText(scan.startedAt ?: 0)
            }
            listOfNotNull(protocol, preset, rest).joinToString(" · ")
        },
        progress = if (running) scan.scanned.toFloat() / scan.total.coerceAtLeast(1) else null,
        action = stringResource(if (running) R.string.action_stop else R.string.lan_scan_again),
        onAction = if (running) actions.onCancel else actions.onScanAgain,
    )
}

/** How many ports were open, refused, and silent. */
@Composable
private fun countsOf(scan: PortScanState): String =
    stringResource(R.string.ports_summary, scan.open.size, scan.closed, scan.silent)

@Composable
private fun PortsSetup(state: PortsUiState, memory: HostMemory, running: Boolean, actions: PortsActions) {
    WithHostsUsedLast(memory, state.host, actions.onHost, fits = { it is ToolLink.Ports }) {
        TextField(
            value = state.host,
            onValueChange = actions.onHost,
            label = stringResource(R.string.ports_host),
            placeholder = stringResource(R.string.ports_host_placeholder),
            error = stringResource(R.string.ports_host_error).takeIf { state.hostError },
            enabled = !running,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Phone,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { actions.onScan() }),
            transformInput = { old, new -> formatAddressInput(old, new, allowRange = false) },
            clearable = true,
            // Hidden while scanning, and once the field already holds this device's address.
            trailing = {
                Unfolds(!running && !state.hostIsOwn, sideways = true) {
                    FieldButton(
                        icon = AppIcons.Pin,
                        contentDescription = stringResource(R.string.ports_use_own),
                        onClick = actions.onUseOwnAddress,
                    )
                }
            },
        )
    }
    SegmentedControl(
        options = listOf(stringResource(R.string.ports_tcp), stringResource(R.string.ports_udp)),
        selectedIndex = state.protocol.ordinal,
        onSelected = { if (!running) actions.onProtocol(Protocol.entries[it]) },
    )
    SegmentedControl(
        options = PortPreset.entries.map { stringResource(it.label) },
        selectedIndex = state.preset.ordinal,
        onSelected = { if (!running) actions.onPreset(PortPreset.entries[it]) },
    )
    Unfolds(state.preset == PortPreset.Custom) {
        TextField(
            value = state.customPorts,
            onValueChange = actions.onCustomPorts,
            label = stringResource(R.string.ports_custom),
            placeholder = stringResource(R.string.lan_options_ports_placeholder),
            error = stringResource(R.string.ports_custom_error).takeIf { state.customPortsError },
            enabled = !running,
            onHelp = actions.onPortsHelp,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { actions.onScan() }),
        )
    }
    Unfolds(state.protocol == Protocol.Udp) {
        Text(
            text = stringResource(R.string.ports_udp_hint),
            style = AppTheme.typography.subhead,
            color = AppTheme.colors.secondaryLabel,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    PrimaryButton(stringResource(R.string.lan_scan), actions.onScan, Modifier.fillMaxWidth(), enabled = !running)
}

/** The name shown for each set of ports. */
internal val PortPreset.label: Int
    get() = when (this) {
        PortPreset.Common -> R.string.ports_preset_common
        PortPreset.WellKnown -> R.string.ports_preset_well_known
        PortPreset.Custom -> R.string.ports_preset_custom
    }

@Preview
@Composable
private fun PortsScreenPreview() {
    val open = listOf(PortResult(22, Protocol.Tcp, PortState.Open, 3), PortResult(443, Protocol.Tcp, PortState.Open, 4))
    val host = Ipv4.parse("192.168.1.20")
    AppTheme {
        PortsContent(
            state = PortsUiState(
                host = "192.168.1.20",
                scan = PortScanState(host, Protocol.Tcp, ScanStatus.Finished, 100, open, closed = 98),
            ),
            memory = HostMemory.None,
            dns = null,
            formOpen = false,
            actions = PortsActions(),
        )
    }
}
