package com.danyt.meerkat.feature.hotspot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.LoadingIndicator
import com.danyt.meerkat.core.design.LocalWindowSize
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.QrImage
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.net.HotspotState
import com.danyt.meerkat.core.net.LocalHotspot
import com.danyt.meerkat.core.permission.AndroidPage
import com.danyt.meerkat.core.permission.openAndroidPage
import com.danyt.meerkat.core.permission.openAppSettings
import com.danyt.meerkat.core.permission.rememberPermissionRequest
import com.danyt.meerkat.core.qr.wifiQrText
import com.danyt.meerkat.core.text.message
import kotlinx.coroutines.delay

/**
 * The hotspot tool, within what Android allows without root: see whether a hotspot is on, start a
 * local-only one, open the system hotspot settings, and scan the devices that joined.
 */
@Composable
fun HotspotScreen(
    viewModel: HotspotViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onScan: (network: String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val intro = rememberIntro(intros, IntroKeys.HOTSPOT)
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    var showQr by rememberSaveable { mutableStateOf(false) }
    val requestNearby = rememberPermissionRequest(LocalHotspot.NEARBY_WIFI_DEVICES) { granted ->
        if (granted) viewModel.startLocal() else permissionDenied = true
    }

    // The hotspot can be switched on or off from the quick settings at any time, so look again every few
    // seconds while the screen is in front. This only reads the phone's own network interfaces.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.refresh()
                delay(REFRESH_MILLIS)
            }
        }
    }

    HotspotContent(
        state = state,
        onBack = onBack,
        onInfo = intro.open.takeIf { intro.enabled },
        onScan = onScan,
        onOpenSettings = { openAndroidPage(context, AndroidPage.Hotspot) },
        onStartLocal = requestNearby,
        onStopLocal = viewModel::stopLocal,
        onShowQr = { showQr = true },
    )

    val local = state.local
    // The code goes with the hotspot, and does not come up again with the next one.
    LaunchedEffect(local is HotspotState.On) { if (local !is HotspotState.On) showQr = false }
    if (showQr && local is HotspotState.On && local.ssid != null) {
        QrSheet(local.ssid, local.passphrase, local.security, onDismiss = { showQr = false })
    }

    IntroDialog(intro, stringResource(R.string.feature_hotspot_title)) {
        InfoText(stringResource(R.string.intro_hotspot_what))
        InfoHeading(stringResource(R.string.intro_features))
        InfoText(stringResource(R.string.intro_hotspot_features))
        InfoHeading(stringResource(R.string.intro_hotspot_limits_heading))
        InfoText(stringResource(R.string.hotspot_limits))
    }
    if (permissionDenied) {
        ConfirmDialog(
            title = stringResource(R.string.hotspot_permission_title),
            message = stringResource(R.string.hotspot_permission_message),
            confirmLabel = stringResource(R.string.lan_access_open_settings),
            onConfirm = {
                permissionDenied = false
                openAppSettings(context)
            },
            onDismiss = { permissionDenied = false },
        )
    }
}

/** The code that another device scans to join the hotspot called [ssid]. All of it can be seen at once. */
@Composable
private fun QrSheet(ssid: String, passphrase: String?, security: String?, onDismiss: () -> Unit) =
    BottomSheet(onDismiss, title = stringResource(R.string.hotspot_qr_title)) {
        val window = LocalWindowSize.current
        // Sideways it is the height that it has to fit in, below the title.
        val side = with(LocalDensity.current) { minOf(window.width * 0.72f, window.height * 0.56f).toDp() }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            QrImage(
                text = wifiQrText(ssid, passphrase, security),
                description = stringResource(R.string.hotspot_qr_description, ssid),
                modifier = Modifier.width(side.coerceAtMost(QrWidth)),
            )
            Text(
                text = stringResource(R.string.hotspot_qr_hint),
                style = AppTheme.typography.subhead,
                color = AppTheme.colors.secondaryLabel,
                textAlign = TextAlign.Center,
            )
        }
    }

private val QrWidth = 340.dp

@Composable
private fun HotspotContent(
    state: HotspotUiState,
    onBack: () -> Unit,
    onInfo: (() -> Unit)?,
    onScan: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onStartLocal: () -> Unit,
    onStopLocal: () -> Unit,
    onShowQr: () -> Unit = {},
) {
    val colors = AppTheme.colors
    val copy = rememberCopyText()
    AppScaffold(
        title = stringResource(R.string.feature_hotspot_title),
        onTitleClick = onBack,
        actions = { onInfo?.let { IconButton(AppIcons.Info, stringResource(R.string.intro_button), it) } },
    ) {
        item(key = "status") {
            GroupedSection(
                header = stringResource(R.string.hotspot_status),
                footer = stringResource(R.string.hotspot_status_footer),
            ) {
                val network = state.network
                GroupedRow(
                    title = stringResource(R.string.feature_hotspot_title),
                    trailing = {
                        Swap(network != null, alignment = Alignment.CenterEnd) { on ->
                            Text(
                                text = stringResource(if (on) R.string.hotspot_on else R.string.hotspot_off),
                                style = AppTheme.typography.body,
                                color = colors.secondaryLabel,
                            )
                        }
                    },
                )
                UnfoldsWith(network) { value ->
                    GroupedRow(
                        title = stringResource(R.string.hotspot_network),
                        value = value,
                        onLongClick = { copy(value) },
                    )
                }
                UnfoldsWith(state.ownAddress.takeIf { network != null }) { own ->
                    GroupedRow(
                        title = stringResource(R.string.hotspot_own_address),
                        value = own,
                        onLongClick = { copy(own) },
                    )
                }
            }
        }
        item(key = "actions") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PrimaryButton(
                    text = stringResource(R.string.hotspot_scan),
                    onClick = { state.network?.let(onScan) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.network != null,
                )
                SecondaryButton(stringResource(R.string.hotspot_open_settings), onOpenSettings, Modifier.fillMaxWidth())
            }
        }
        item(key = "local") {
            GroupedSection(
                header = stringResource(R.string.hotspot_local),
                footer = stringResource(
                    if (state.localSupported) R.string.hotspot_local_footer else R.string.hotspot_local_unsupported,
                ),
            ) {
                // Starting, running, and stopped each have their own rows.
                Swap(state.local, key = { it::class }) { local ->
                    Column { LocalHotspotRows(local, state.localSupported, onStartLocal, onStopLocal, onShowQr) }
                }
            }
        }
        item(key = "failed") {
            UnfoldsWith(state.local as? HotspotState.Failed) { failed ->
                Note(
                    text = stringResource(failed.reason.message),
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 22.dp),
                )
            }
        }
        item(key = "limits") {
            Note(stringResource(R.string.hotspot_limits), Modifier.padding(horizontal = 16.dp))
        }
    }
}

/** The rows of the local-only hotspot card for one [local] state. */
@Composable
private fun LocalHotspotRows(
    local: HotspotState,
    supported: Boolean,
    onStartLocal: () -> Unit,
    onStopLocal: () -> Unit,
    onShowQr: () -> Unit,
) {
    val colors = AppTheme.colors
    val copy = rememberCopyText()
    val copySecret = rememberCopyText(sensitive = true)
    when (local) {
        HotspotState.Starting -> GroupedRow(
            title = stringResource(R.string.hotspot_local_starting),
            trailing = { LoadingIndicator() },
        )
        is HotspotState.On -> {
            local.ssid?.let { ssid ->
                val label = stringResource(R.string.hotspot_ssid)
                GroupedRow(label, value = ssid, onLongClick = { copy(ssid) })
            }
            local.passphrase?.let { pass ->
                val label = stringResource(R.string.hotspot_password)
                GroupedRow(label, value = pass, onLongClick = { copySecret(pass) })
            }
            if (local.ssid != null) {
                GroupedRow(
                    title = stringResource(R.string.hotspot_qr_show),
                    titleColor = colors.accent,
                    chevron = true,
                    onClick = onShowQr,
                )
            }
            GroupedRow(
                title = stringResource(R.string.hotspot_local_stop),
                titleColor = colors.destructive,
                onClick = onStopLocal,
            )
        }
        else -> GroupedRow(
            title = stringResource(R.string.hotspot_local_start),
            titleColor = colors.accent,
            enabled = supported,
            onClick = onStartLocal,
        )
    }
}

private const val REFRESH_MILLIS = 3_000L

@Preview
@Composable
private fun HotspotScreenPreview() {
    AppTheme {
        HotspotContent(
            state = HotspotUiState(
                network = "192.168.49.0/24",
                ownAddress = "192.168.49.1",
                local = HotspotState.On("DIRECT-meerkat", "k3v9x2pq"),
                localSupported = true,
            ),
            onBack = {},
            onInfo = {},
            onScan = {},
            onOpenSettings = {},
            onStartLocal = {},
            onStopLocal = {},
        )
    }
}
