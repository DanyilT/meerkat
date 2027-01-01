package com.danyt.meerkat.feature.nearby

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.DetailSheet
import com.danyt.meerkat.core.design.EmptyState
import com.danyt.meerkat.core.design.FactSection
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.GroupedSwitchRow
import com.danyt.meerkat.core.design.HeaderButton
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.RangeDiagram
import com.danyt.meerkat.core.design.RangePoint
import com.danyt.meerkat.core.design.RangeRing
import com.danyt.meerkat.core.design.RunButton
import com.danyt.meerkat.core.design.SheetNeighbors
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.design.agoText
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.design.rememberNow
import com.danyt.meerkat.core.design.stableAngle
import com.danyt.meerkat.core.nearby.BluetoothFailure
import com.danyt.meerkat.core.nearby.BluetoothSighting
import com.danyt.meerkat.core.nearby.approxDistance
import com.danyt.meerkat.core.nearby.bluetoothDetails
import com.danyt.meerkat.core.nearby.bluetoothDistanceMeters
import com.danyt.meerkat.core.nearby.deviceKind
import com.danyt.meerkat.core.nearby.deviceName
import com.danyt.meerkat.core.nearby.deviceSummary
import com.danyt.meerkat.core.nearby.signalLevel
import kotlin.math.log10

internal class BluetoothActions(
    val onAllow: () -> Unit,
    val onStart: () -> Unit,
    val onStop: () -> Unit,
    val onOpenSettings: (action: String) -> Unit,
    val onSelect: (address: String) -> Unit,
    val onHideUnnamed: (Boolean) -> Unit,
    val onFilter: () -> Unit,
)

/** The Bluetooth tab: devices heard during the last scan, strongest first. */
internal fun LazyListScope.bluetoothItems(
    state: BluetoothTabState,
    animate: Boolean,
    actions: BluetoothActions,
    mapFold: Fold,
) {
    if (!state.supported) {
        part("bt-none", animate) { EmptyState(stringResource(R.string.nearby_bt_unsupported)) }
        return
    }
    if (!state.permitted) {
        part("bt-permission", animate) {
            PermissionPrompt(text = stringResource(R.string.nearby_bt_permission), onAllow = actions.onAllow)
        }
        return
    }
    part("bt-off", animate, visible = !state.enabled) {
        SettingsPrompt(
            text = stringResource(R.string.nearby_bt_off),
            button = stringResource(R.string.nearby_open_bt_settings),
            onClick = { actions.onOpenSettings(Settings.ACTION_BLUETOOTH_SETTINGS) },
            modifier = Modifier.padding(bottom = 16.dp),
        )
    }
    part("bt-location", animate, visible = state.locationNeeded) {
        SettingsPrompt(
            text = stringResource(R.string.nearby_bt_location),
            button = stringResource(R.string.nearby_open_location_settings),
            onClick = { actions.onOpenSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
            modifier = Modifier.padding(bottom = 16.dp),
        )
    }
    part("bt-scan", animate) {
        // Scanning keeps going while the tab is open, so the button stops it rather than showing progress.
        RunButton(
            text = stringResource(R.string.nearby_scan),
            isRunning = state.scanning,
            onStart = actions.onStart,
            onStop = actions.onStop,
            modifier = NearbyInset.padding(bottom = 16.dp),
            enabled = state.enabled,
            isQuiet = true,
        )
    }
    val failure = when (state.failure) {
        BluetoothFailure.Off, null -> null
        BluetoothFailure.NoPermission -> R.string.nearby_bt_permission
        else -> R.string.nearby_bt_failed
    }
    part("bt-failure", animate) {
        UnfoldsWith(failure) { Note(stringResource(it), NearbyInset.padding(bottom = 16.dp)) }
    }
    val hasStarted = state.startedAt != null || state.devices.isNotEmpty()
    part("bt-diagram", animate) {
        val filtered = state.filterOnMap && state.hideUnnamed
        UnfoldsWith(state.onMap.takeIf { hasStarted && it.isNotEmpty() }) { devices ->
            BluetoothDiagram(devices, filtered, mapFold, actions.onSelect)
        }
    }
    part("bt-list", animate, visible = hasStarted) { BluetoothList(state, actions) }
}

@Composable
private fun BluetoothList(state: BluetoothTabState, actions: BluetoothActions) {
    val resources = LocalResources.current
    val copy = rememberCopyText()
    val count = state.shown.size
    val total = state.devices.size
    GroupedSection(
        header = if (count < total) {
            resources.getQuantityString(R.plurals.nearby_bt_count_filtered, total, count, total)
        } else {
            resources.getQuantityString(R.plurals.nearby_bt_count, count, count)
        },
        // Android 12 and newer leave out beacons for apps that promise not to locate the user.
        footer = stringResource(R.string.nearby_bt_beacons).takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
        // For now hiding unnamed devices is the only filter, so the button is named after it.
        headerAction = {
            val label = if (state.hideUnnamed) {
                R.string.nearby_bt_hide_unnamed_on
            } else {
                R.string.nearby_bt_hide_unnamed_short
            }
            HeaderButton(stringResource(label), actions.onFilter)
        },
    ) {
        MovingRows(
            rows = state.shown,
            rowKey = { it.address },
            empty = {
                val empty = if (state.scanning) R.string.nearby_bt_listening else R.string.nearby_bt_empty
                GroupedRow(
                    title = stringResource(empty),
                    titleColor = AppTheme.colors.secondaryLabel,
                    subtitle = stringResource(R.string.nearby_bt_empty_hint),
                )
            },
        ) { device ->
            GroupedRow(
                title = resources.deviceName(device),
                titleColor = if (device.name == null) AppTheme.colors.secondaryLabel else AppTheme.colors.label,
                subtitle = resources.deviceSummary(device),
                trailing = { SignalValue(device.dbm, signalLevel(device.dbm)) },
                onClick = { actions.onSelect(device.address) },
                onLongClick = { copy(device.address) },
            )
        }
    }
}

/** Everything heard from one device, with its signal over the last two minutes. */
@Composable
internal fun BluetoothDetails(
    device: BluetoothSighting,
    onDismiss: () -> Unit,
    neighbors: SheetNeighbors? = null,
    maker: String? = null,
) {
    val now = rememberNow()
    val resources = LocalResources.current
    val battery = device.battery?.let { stringResource(R.string.nearby_percent, it) }
    DetailSheet(
        about = device.address,
        title = resources.deviceName(device),
        icon = AppIcons.Bluetooth,
        onDismiss = onDismiss,
        neighbors = neighbors,
        subtitle = resources.deviceSummary(device),
        figures = listOfNotNull(
            stringResource(R.string.nearby_signal) to stringResource(R.string.nearby_dbm, device.dbm),
            stringResource(R.string.nearby_distance) to
                resources.approxDistance(bluetoothDistanceMeters(device.dbm, device.txPower)),
            battery?.let { stringResource(R.string.nearby_bt_battery) to it },
        ),
    ) {
        GroupedSection(header = stringResource(R.string.nearby_bt_signal_history)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { SignalHistory(device.history, now) }
        }
        FactSection(
            header = stringResource(R.string.device_details),
            facts = resources.bluetoothDetails(device, maker, lastSeen = agoText(device.seenAt, now)),
            footer = stringResource(R.string.nearby_bt_apple_hint)
                .takeUnless { device.apple?.messages.isNullOrEmpty() },
        )
    }
}

/**
 * The devices around this device by estimated distance, on a log scale so near ones do not crowd the centre.
 * The estimate comes from signal strength, so it is rough; directions are not known and only spread points out.
 */
@Composable
private fun BluetoothDiagram(
    devices: List<BluetoothSighting>,
    filtered: Boolean,
    fold: Fold,
    onSelect: (String) -> Unit,
) {
    val resources = LocalResources.current
    // The nearest ones only, so the diagram stays readable in a crowded place.
    val points = devices.take(MAX_DIAGRAM_POINTS).map { device ->
        RangePoint(
            key = device.address,
            label = device.name ?: resources.deviceKind(device) ?: device.address.takeLast(5),
            distance = meterDistance(bluetoothDistanceMeters(device.dbm, device.txPower)),
            angle = stableAngle(device.address),
        )
    }
    GroupedSection(
        header = stringResource(if (filtered) R.string.nearby_bt_map_filtered else R.string.nearby_bt_map),
        footer = stringResource(R.string.nearby_bt_map_hint),
        expanded = !fold.folded,
        headerAction = { FoldButton(fold, stringResource(R.string.nearby_bt_map)) },
    ) {
        RangeDiagram(
            points = points,
            rings = MeterRings.map { RangeRing(meterDistance(it), stringResource(R.string.nearby_meters, it.toInt())) },
            centerLabel = stringResource(R.string.nearby_this_device),
            modifier = Modifier.padding(8.dp),
            onSelect = onSelect,
        )
    }
}

/** 30 cm at the centre to 30 m at the edge, on a log scale. */
private fun meterDistance(meters: Float): Float =
    (log10(meters / 0.3f) / log10(100f)).coerceIn(0.08f, 1f)

private val MeterRings = listOf(1f, 3f, 10f, 30f)
private const val MAX_DIAGRAM_POINTS = 30

/** Filter options for the Bluetooth list. For now one: leaving out devices that announce no name. */
@Composable
internal fun BluetoothFilterSheet(
    state: BluetoothTabState,
    onHideUnnamed: (Boolean) -> Unit,
    onFilterOnMap: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.nearby_filter)) {
        val unnamed = state.devices.count { it.name == null }
        val resources = LocalResources.current
        GroupedSection {
            GroupedSwitchRow(
                title = stringResource(R.string.nearby_bt_hide_unnamed),
                subtitle = resources.getQuantityString(R.plurals.nearby_bt_unnamed_count, unnamed, unnamed),
                checked = state.hideUnnamed,
                onCheckedChange = onHideUnnamed,
            )
        }
        GroupedSection {
            GroupedSwitchRow(
                title = stringResource(R.string.nearby_bt_filter_map),
                checked = state.filterOnMap,
                onCheckedChange = onFilterOnMap,
            )
        }
    }
}
