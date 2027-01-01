package com.danyt.meerkat.feature.lan

import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.Alignment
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ButtonPair
import com.danyt.meerkat.core.design.CompactButton
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.EmptyState
import com.danyt.meerkat.core.design.FieldButton
import com.danyt.meerkat.core.design.FoldingForm
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HelpButton
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.RunOutcome
import com.danyt.meerkat.core.design.RunSummary
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.SheetNeighbors
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.design.fades
import com.danyt.meerkat.core.design.groupedItems
import com.danyt.meerkat.core.design.rememberComingRows
import com.danyt.meerkat.core.design.rememberNeighbors
import com.danyt.meerkat.core.design.rememberSheetGate
import com.danyt.meerkat.core.design.roughAgoText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.FoundDnsServer
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.makers.MakerLookup
import com.danyt.meerkat.core.net.DNS_PORT
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.DeviceKind
import com.danyt.meerkat.core.net.IpRange
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.LanScanState
import com.danyt.meerkat.core.net.LocalSubnet
import com.danyt.meerkat.core.net.MAX_TARGET_SIZE
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.PortState
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.ScanConfig
import com.danyt.meerkat.core.net.ScanStatus
import com.danyt.meerkat.core.net.TargetError
import com.danyt.meerkat.core.net.formatAddressInput
import com.danyt.meerkat.core.net.guessKind
import com.danyt.meerkat.core.net.holds
import com.danyt.meerkat.core.net.touchesLocalNetwork
import com.danyt.meerkat.core.permission.openAppSettings
import com.danyt.meerkat.core.permission.rememberLocalAccessRequest
import com.danyt.meerkat.core.permission.rememberLocalNetworkRequest
import com.danyt.meerkat.core.privacy.MacPrivacyDialog
import com.danyt.meerkat.core.reports.ToolReportSheet
import kotlinx.coroutines.delay

/**
 * The LAN scanner: choose a target and a profile, run the scan, and watch devices appear. Once there is something to
 * see the form folds away, and a tap on a device opens all about it on a sheet.
 */
@Composable
fun LanScreen(
    viewModel: LanViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenScope: () -> Unit,
    onOpenDnsServers: () -> Unit,
    onOpenReport: (id: String) -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val makers by viewModel.makers.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val view = rememberDeviceView()
    val gate = rememberSheetGate()
    var formOpen by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var accessDenied by rememberSaveable { mutableStateOf(false) }
    var confirmScope by rememberSaveable { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var showModeHelp by rememberSaveable { mutableStateOf(false) }
    val intro = rememberIntro(intros, IntroKeys.LAN)
    val resources = LocalResources.current
    val start = {
        viewModel.startScan()
        // Room for what it finds.
        formOpen = false
        view.reset()
    }
    val requestAccess = rememberLocalNetworkRequest { granted -> if (granted) start() else accessDenied = true }

    // Only local addresses are behind the permission. Targets on the internet need none.
    val proceed = { if (viewModel.targetIsLocal()) requestAccess() else start() }
    val scan = {
        focusManager.clearFocus()
        when (viewModel.validate()) {
            ScanCheck.Ready -> if (viewModel.targetIsOutsideScope()) confirmScope = true else proceed()
            // The field says what is wrong with it.
            ScanCheck.BadTarget -> formOpen = true
            ScanCheck.BadOptions -> showOptions = true
        }
    }

    // The phone may have changed network while the app was in the background.
    // Wi-Fi and the hotspot can be switched from the quick settings without leaving the app, so look again
    // every few seconds while the screen is in front. This only reads the device's own network settings.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.refreshNetwork()
                delay(NETWORK_REFRESH_MILLIS)
            }
        }
    }

    val choices = remember(state.scan.devices, state.scan.known) { choicesOf(state.scan) }
    val shown = view.shownOf(choices, state.ownAddresses, makers)
    LanContent(
        state = state,
        choices = choices,
        shown = shown,
        view = view,
        makers = makers,
        formOpen = formOpen,
        actions = LanActions(
            onBack = onBack,
            onToggleForm = {
                focusManager.clearFocus()
                formOpen = !formOpen
            },
            onTarget = viewModel::setTarget,
            onUseCurrentNetwork = viewModel::useCurrentNetwork,
            onUseHotspot = viewModel::useHotspotNetwork,
            onProfile = viewModel::setProfile,
            onEditOptions = { showOptions = true },
            onScan = scan,
            onScanAgain = {
                viewModel.repeatLast()
                scan()
            },
            onScanCurrentNetwork = {
                viewModel.useCurrentNetwork()
                scan()
            },
            onCancel = viewModel::cancelScan,
            onOpenDevice = {
                // The keyboard of the search is not to come back when the sheet is closed.
                focusManager.clearFocus()
                opened = it.address.toString()
            },
            onReport = { showReport = true },
            onClear = {
                viewModel.clearResults()
                view.reset()
            },
            onOpenScope = onOpenScope,
            onInfo = intro.open.takeIf { intro.enabled },
            onModeHelp = { showModeHelp = true },
        ),
    )

    // It goes away for good when a new scan no longer has the device.
    val device = opened?.let(Ipv4::parse)?.let { address -> state.scan.devices.firstOrNull { it.address == address } }
    LaunchedEffect(opened, device == null) { if (device == null) opened = null }
    val neighbors = rememberNeighbors(shown.map { it.address.toString() }, device?.address?.toString()) { opened = it }
    OpenedDevice(viewModel, device, neighbors, state, makers, onOpenLink, onDismiss = { opened = null })

    IntroDialog(intro, stringResource(R.string.feature_lan_title)) { LanIntro() }
    if (showModeHelp) {
        val config = when (state.profile) {
            ScanProfile.Quick -> ScanConfig.Quick
            ScanProfile.Full -> ScanConfig.Full
            ScanProfile.Custom -> state.custom.config
        }
        ScanHelpDialog(stringResource(state.profile.label), config, onDismiss = { showModeHelp = false })
    }

    ToolReportSheet(
        visible = showReport,
        report = { lanReport(resources, state) },
        hashes = state.reportHashes,
        onDismiss = { showReport = false },
        onExported = viewModel::markExported,
        onSave = viewModel::saveReport,
        onOpenReport = onOpenReport,
    )

    if (showOptions) {
        val saved by viewModel.dnsServers.collectAsStateWithLifecycle()
        if (gate.isOpen) {
            ScanOptionsSheet(
                options = state.custom,
                servers = saved,
                onChange = viewModel::setCustom,
                onEditServers = { gate.leave(onOpenDnsServers) },
                onDismiss = { showOptions = false },
            )
        }
    }
    if (confirmScope) {
        ScopeWarning(
            target = state.target.trim(),
            onConfirm = {
                confirmScope = false
                proceed()
            },
            onDismiss = { confirmScope = false },
        )
    } else if (state.showMacTip && !intro.visible) {
        MacPrivacyDialog(
            onDismiss = { viewModel.closeMacTip(forever = false) },
            onDontShowAgain = { viewModel.closeMacTip(forever = true) },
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

/** The sheet for the [device] that was tapped, and what it takes to scan its ports and to wake it. */
@Composable
private fun OpenedDevice(
    viewModel: LanViewModel,
    device: Device?,
    neighbors: SheetNeighbors?,
    state: LanUiState,
    makers: MakerLookup?,
    onOpenLink: (ToolLink) -> Unit,
    onDismiss: () -> Unit,
) {
    val portScan by viewModel.portScan.collectAsStateWithLifecycle()
    val woken by viewModel.woken.collectAsStateWithLifecycle()
    val dnsServers by viewModel.dnsServers.collectAsStateWithLifecycle()
    val gate = rememberSheetGate()
    // Whose ports are waiting for an answer to the scope guard's question.
    var asksFor by rememberSaveable { mutableStateOf<String?>(null) }
    var allowed by remember { mutableStateOf<(() -> Unit)?>(null) }
    val access = rememberLocalAccessRequest {
        allowed?.invoke()
        allowed = null
    }
    if (device == null || !gate.isOpen) return
    val address = device.address
    val scanPorts = {
        if (IpRange(address, address).touchesLocalNetwork()) {
            allowed = { viewModel.scanPorts(address) }
            access.ask()
        } else {
            viewModel.scanPorts(address)
        }
    }
    val canWake = remember(address, device.mac) { viewModel.canWake(device) }
    // An older one can be of a device that had this address on another network.
    val scan = portScan.takeIf { it.host == address && (it.startedAt ?: 0) >= (state.scan.startedAt ?: 0) }
    val answersNames = remember(device, scan?.open) { portsOf(device, scan).any { it.port == DNS_PORT } }
    val isMe = address in state.ownAddresses
    val isGateway = address == state.gateway
    DeviceSheet(
        device = device,
        neighbors = neighbors,
        kind = remember(device, isMe, isGateway) { if (isMe) DeviceKind.Phone else guessKind(device, isGateway) },
        isMe = isMe,
        isGateway = isGateway,
        maker = device.mac?.let { makers?.of(it) },
        portScan = scan,
        onScanPorts = { if (viewModel.isOutsideScope(address)) asksFor = address.toString() else scanPorts() },
        onCancelScan = viewModel::cancelPortScan,
        onWake = if (canWake) {
            {
                allowed = { viewModel.wake(device) }
                access.ask()
            }
        } else {
            null
        },
        woken = woken?.takeIf { it.first == address }?.second,
        dns = if (answersNames) {
            FoundDnsServer(dnsServers.holds(address.toString())) { viewModel.toggleDnsServer(device) }
        } else {
            null
        },
        // The browser covers the whole app, so the sheet can stay as it is.
        onOpen = { link -> if (link is ToolLink.Web) onOpenLink(link) else gate.leave { onOpenLink(link) } },
        onDismiss = {
            asksFor = null
            onDismiss()
        },
    ) {
        access.Refusal()
        if (asksFor == address.toString()) {
            ScopeWarning(
                target = address.toString(),
                onConfirm = {
                    asksFor = null
                    scanPorts()
                },
                onDismiss = { asksFor = null },
            )
        }
    }
}

/** The scope guard's question before something is scanned that is not known to be the user's. */
@Composable
private fun ScopeWarning(target: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = stringResource(R.string.scope_warning_title),
    message = stringResource(R.string.scope_warning_message, target),
    confirmLabel = stringResource(R.string.scope_warning_confirm),
    destructive = true,
    onConfirm = onConfirm,
    onDismiss = onDismiss,
)

private class LanActions(
    val onBack: () -> Unit = {},
    val onToggleForm: () -> Unit = {},
    val onTarget: (String) -> Unit = {},
    val onUseCurrentNetwork: () -> Unit = {},
    val onUseHotspot: () -> Unit = {},
    val onProfile: (ScanProfile) -> Unit = {},
    val onEditOptions: () -> Unit = {},
    val onScan: () -> Unit = {},
    val onScanAgain: () -> Unit = {},
    val onScanCurrentNetwork: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onOpenDevice: (Device) -> Unit = {},
    val onReport: () -> Unit = {},
    val onClear: () -> Unit = {},
    val onOpenScope: () -> Unit = {},
    val onInfo: (() -> Unit)? = null,
    val onModeHelp: () -> Unit = {},
)

@Composable
private fun LanContent(
    state: LanUiState,
    choices: List<DeviceChoice>,
    shown: List<Device>,
    view: DeviceView,
    makers: MakerLookup?,
    formOpen: Boolean,
    actions: LanActions,
) {
    val scan = state.scan
    val running = scan.status == ScanStatus.Running
    val rows = rememberComingRows(shown) { it.address.toString() }
    val animate = AppTheme.animationsEnabled
    AppScaffold(
        title = stringResource(R.string.feature_lan_title),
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
            scan.devices.isEmpty() -> RunOutcome.FoundNothing
            else -> RunOutcome.Found
        },
    ) {
        item(key = "setup") {
            FoldingForm(
                summary = if (scan.status == ScanStatus.Idle) null else summaryOf(scan, running, actions),
                isOpen = formOpen,
                onToggle = actions.onToggleForm.takeIf { !running },
            ) { ScanSetup(state, running, actions) }
        }
        item(key = "moved") {
            UnfoldsWith(state.movedTo.takeIf { !formOpen }) { network ->
                GroupedSection {
                    GroupedRow(
                        title = stringResource(R.string.lan_moved),
                        subtitle = network,
                        trailing = { CompactButton(stringResource(R.string.lan_scan), actions.onScanCurrentNetwork) },
                    )
                }
            }
        }
        item(key = "filter") {
            UnfoldsWith(choices.takeIf { scan.devices.isNotEmpty() }, Modifier.padding(bottom = 10.dp)) {
                DeviceFilterBar(it, view)
            }
        }
        groupedItems(
            key = "devices",
            rows = rows,
            footer = { stringResource(R.string.lan_devices_footer) },
        ) { device ->
            DeviceRow(
                device = device,
                isMe = device.address in state.ownAddresses,
                isNew = scan.isNew(device),
                isGateway = device.address == state.gateway,
                maker = device.mac?.let { makers?.of(it) },
                onOpen = { actions.onOpenDevice(device) },
            )
        }
        when {
            scan.devices.isNotEmpty() -> if (shown.isEmpty()) {
                item(key = "no-match") {
                    EmptyState(
                        title = stringResource(R.string.lan_no_match),
                        modifier = Modifier.fades(this, animate),
                        icon = AppIcons.Search,
                    )
                }
            }
            scan.status != ScanStatus.Idle && !running -> item(key = "none") {
                EmptyState(
                    title = stringResource(R.string.lan_none_title),
                    modifier = Modifier.fades(this, animate),
                    icon = AppIcons.Lan,
                    message = stringResource(R.string.lan_none_message),
                )
            }
        }
    }
}

/** What the results belong to, which may differ from what is in the form now, and how the scan went. */
@Composable
private fun summaryOf(scan: LanScanState, running: Boolean, actions: LanActions): RunSummary {
    val mode = ScanProfile.entries.firstOrNull { it.name == scan.mode }?.let { stringResource(it.label) }
    val found = pluralStringResource(R.plurals.lan_devices, scan.devices.size, scan.devices.size)
    return RunSummary(
        title = scan.target.orEmpty(),
        detail = {
            val rest = when (scan.status) {
                ScanStatus.Running -> pluralStringResource(R.plurals.lan_progress, scan.total, scan.scanned, scan.total)
                ScanStatus.Cancelled -> stringResource(R.string.lan_stopped, found, scan.scanned, scan.total)
                else -> found + " · " + roughAgoText(scan.startedAt ?: 0)
            }
            listOfNotNull(mode, rest).joinToString(" · ")
        },
        progress = if (running) scan.scanned.toFloat() / scan.total.coerceAtLeast(1) else null,
        action = stringResource(if (running) R.string.action_stop else R.string.lan_scan_again),
        onAction = if (running) actions.onCancel else actions.onScanAgain,
    )
}

@Composable
private fun ScanSetup(state: LanUiState, running: Boolean, actions: LanActions) {
    val colors = AppTheme.colors
    // Only when there is nothing to fill in: with the hotspot on, its button offers a target.
    Unfolds(state.currentNetwork == null && state.hotspotNetwork == null) {
        Note(stringResource(R.string.lan_no_network))
    }
    TextField(
        value = state.target,
        onValueChange = actions.onTarget,
        label = stringResource(R.string.lan_target),
        placeholder = stringResource(R.string.lan_target_placeholder),
        error = state.targetError?.let { stringResource(it.message, MAX_TARGET_SIZE) },
        enabled = !running,
        keyboardOptions = KeyboardOptions(
            // The phone keypad is the number pad that also has the dot, slash, and dash keys.
            keyboardType = KeyboardType.Phone,
            imeAction = ImeAction.Go,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(onGo = { actions.onScan() }),
        transformInput = { old, new -> formatAddressInput(old, new, allowRange = true) },
        clearable = true,
        // Fill-in buttons: the network the phone is on, and its own hotspot when that is switched on.
        trailing = {
            fun String?.unlessThere() = takeIf { !running && state.target.trim() != it }
            UnfoldsWith(state.currentNetwork.unlessThere(), sideways = true) { network ->
                FieldButton(
                    icon = if (state.current?.wired == true) AppIcons.Ethernet else AppIcons.Wifi,
                    contentDescription = stringResource(R.string.lan_use_network, network),
                    onClick = actions.onUseCurrentNetwork,
                )
            }
            UnfoldsWith(state.hotspotNetwork.unlessThere(), sideways = true) { network ->
                FieldButton(
                    icon = AppIcons.Hotspot,
                    contentDescription = stringResource(R.string.lan_use_hotspot, network),
                    onClick = actions.onUseHotspot,
                )
            }
        },
    )

    SegmentedControl(
        options = ScanProfile.entries.map { stringResource(it.label) },
        selectedIndex = state.profile.ordinal,
        onSelected = { if (!running) actions.onProfile(ScanProfile.entries[it]) },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Swap(state.profile, Modifier.weight(1f).padding(horizontal = 4.dp)) { profile ->
            Text(
                text = stringResource(profile.description),
                style = AppTheme.typography.subhead,
                color = colors.secondaryLabel,
            )
        }
        HelpButton(actions.onModeHelp)
    }
    ButtonPair(
        showsFirst = state.profile == ScanProfile.Custom,
        first = { SecondaryButton(stringResource(R.string.lan_options), actions.onEditOptions, enabled = !running) },
        second = { PrimaryButton(stringResource(R.string.lan_scan), actions.onScan, enabled = !running) },
    )
}

private val ScanProfile.label: Int
    get() = when (this) {
        ScanProfile.Quick -> R.string.lan_profile_quick
        ScanProfile.Full -> R.string.lan_profile_full
        ScanProfile.Custom -> R.string.lan_profile_custom
    }

private val ScanProfile.description: Int
    get() = when (this) {
        ScanProfile.Quick -> R.string.lan_profile_quick_description
        ScanProfile.Full -> R.string.lan_profile_full_description
        ScanProfile.Custom -> R.string.lan_profile_custom_description
    }

private val TargetError.message: Int
    get() = when (this) {
        TargetError.Empty -> R.string.lan_target_error_empty
        TargetError.Malformed -> R.string.lan_target_error_malformed
        TargetError.Reversed -> R.string.lan_target_error_reversed
        TargetError.TooLarge -> R.string.lan_target_error_too_large
    }

@Preview
@Composable
private fun LanScreenPreview() {
    val devices = listOf(
        Device(
            address = Ipv4.parse("192.168.1.1")!!,
            hostname = "router.lan",
            latencyMillis = 2,
            ports = listOf(PortResult(80, Protocol.Tcp, PortState.Open)),
        ),
        Device(Ipv4.parse("192.168.1.24")!!, latencyMillis = 14),
    )
    AppTheme {
        val scan = LanScanState("192.168.1.0/24", ScanStatus.Running, 90, 254, devices)
        LanContent(
            state = LanUiState(
                target = "192.168.1.0/24",
                current = LocalSubnet(Ipv4.parse("192.168.1.23")!!, prefixLength = 24),
                hotspotNetwork = "192.168.43.0/24",
                ownAddresses = listOf(Ipv4.parse("192.168.1.24")!!),
                scan = scan,
            ),
            choices = choicesOf(scan),
            shown = devices,
            view = remember { DeviceView() },
            makers = null,
            formOpen = false,
            actions = LanActions(),
        )
    }
}

private const val NETWORK_REFRESH_MILLIS = 3_000L
