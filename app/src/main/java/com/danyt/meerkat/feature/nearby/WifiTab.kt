package com.danyt.meerkat.feature.nearby

import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.DetailSheet
import com.danyt.meerkat.core.design.EmptyState
import com.danyt.meerkat.core.design.FactSection
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.Hairline
import com.danyt.meerkat.core.design.HeaderButton
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SheetAction
import com.danyt.meerkat.core.design.SheetNeighbors
import com.danyt.meerkat.core.design.agoText
import com.danyt.meerkat.core.design.animated
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.design.rememberNow
import com.danyt.meerkat.core.nearby.WifiBand
import com.danyt.meerkat.core.nearby.WifiConnection
import com.danyt.meerkat.core.nearby.WifiNetwork
import com.danyt.meerkat.core.nearby.approxDistance
import com.danyt.meerkat.core.nearby.band
import com.danyt.meerkat.core.nearby.networkName
import com.danyt.meerkat.core.nearby.networkSummary
import com.danyt.meerkat.core.nearby.securityShort
import com.danyt.meerkat.core.nearby.signalLevel
import com.danyt.meerkat.core.nearby.standard
import com.danyt.meerkat.core.nearby.wifiDetails
import com.danyt.meerkat.core.nearby.wifiDistanceMeters

/** The channel chart's remembered choices and how to change them. */
internal class ChartChoice(val band: WifiBand?, val onPickBand: (WifiBand) -> Unit, val fold: Fold)

/** What the Wi-Fi tab can ask the screen to do. */
internal class WifiActions(
    val onAllow: () -> Unit,
    val onScan: () -> Unit,
    val onOpenSettings: (action: String) -> Unit,
    val onSelect: (bssid: String) -> Unit,
    val onFilter: () -> Unit,
)

/** The Wi-Fi tab: access points in range, strongest first. Tap one for details, hold it to copy its address. */
internal fun LazyListScope.wifiItems(
    state: WifiTabState,
    animate: Boolean,
    actions: WifiActions,
    chart: ChartChoice,
) {
    if (!state.supported) {
        item(key = "wifi-none") {
            EmptyState(
                title = stringResource(R.string.nearby_wifi_unsupported),
                modifier = Modifier.animated(this, animate),
            )
        }
        return
    }
    if (!state.permitted) {
        item(key = "wifi-permission") {
            PermissionPrompt(
                text = stringResource(R.string.nearby_wifi_permission),
                onAllow = actions.onAllow,
                modifier = Modifier.animated(this, animate),
            )
        }
        return
    }
    if (!state.canScan) {
        item(key = "wifi-off") {
            SettingsPrompt(
                text = stringResource(R.string.nearby_wifi_off),
                button = stringResource(R.string.nearby_open_wifi_settings),
                onClick = { actions.onOpenSettings(Settings.ACTION_WIFI_SETTINGS) },
                modifier = Modifier.padding(bottom = 16.dp).animated(this, animate),
            )
        }
    }
    if (state.locationNeeded) {
        item(key = "wifi-location") {
            SettingsPrompt(
                text = stringResource(R.string.nearby_wifi_location),
                button = stringResource(R.string.nearby_open_location_settings),
                onClick = { actions.onOpenSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
                modifier = Modifier.padding(bottom = 16.dp).animated(this, animate),
            )
        }
    }
    item(key = "wifi-scan") {
        PrimaryButton(
            text = stringResource(if (state.scanning) R.string.nearby_scanning else R.string.nearby_scan),
            onClick = actions.onScan,
            enabled = !state.scanning && state.canScan,
            modifier = NearbyInset.fillMaxWidth().padding(bottom = 16.dp).animated(this, animate),
        )
    }
    if (!state.scanPermitted) {
        item(key = "wifi-scan-permission") {
            Note(
                text = stringResource(R.string.nearby_wifi_scan_location),
                modifier = NearbyInset.padding(bottom = 16.dp).animated(this, animate),
            )
        }
    }
    if (state.refused) {
        item(key = "wifi-refused") {
            Note(
                text = stringResource(R.string.nearby_wifi_refused),
                modifier = NearbyInset.padding(bottom = 16.dp).animated(this, animate),
            )
        }
    }
    if ((if (state.filter.applyToChart) state.shown else state.networks).isNotEmpty()) {
        item(key = "wifi-channels") {
            ChannelsSection(
                networks = if (state.filter.applyToChart) state.shown else state.networks,
                filtered = state.filter.applyToChart && state.filter.isActive,
                pickedBand = chart.band,
                onPickBand = chart.onPickBand,
                fold = chart.fold,
                onSelect = actions.onSelect,
                modifier = Modifier.animated(this, animate),
            )
        }
    }
    item(key = "wifi-list") {
        val resources = LocalResources.current
        val copy = rememberCopyText()
        val rows = remember(state) { state.rows() }
        val count = rows.size
        val total = remember(state.networks) { groupByNetwork(state.networks).size }
        // The clock is read here, not for the whole screen, so only this section redraws every second.
        val now = rememberNow()
        val points = state.shown.size
        GroupedSection(
            modifier = Modifier.animated(this, animate),
            header = listOfNotNull(
                if (state.filter.isActive) {
                    resources.getQuantityString(R.plurals.nearby_wifi_count_filtered, total, count, total)
                } else {
                    resources.getQuantityString(R.plurals.nearby_wifi_count, count, count)
                },
                resources.getQuantityString(R.plurals.nearby_wifi_access_points, points, points)
                    .takeIf { points > count },
            ).joinToString(" · "),
            headerAction = {
                val label = if (state.filter.isActive) {
                    stringResource(R.string.nearby_filter_count, state.filter.count)
                } else {
                    stringResource(R.string.nearby_filter)
                }
                HeaderButton(label, actions.onFilter)
            },
            footer = state.updatedAt?.let { stringResource(R.string.nearby_updated, agoText(it, now)) },
        ) {
            if (state.shown.isEmpty()) {
                val empty = if (state.networks.isEmpty()) R.string.nearby_wifi_empty else R.string.nearby_filter_none
                GroupedRow(stringResource(empty), titleColor = AppTheme.colors.secondaryLabel)
            }
            // Set apart like this device in the LAN scanner.
            val connected = state.connection
            val (mine, others) = rows.partition { it.isConnected }
            mine.forEach { (network) ->
                GroupedRow(
                    title = resources.networkName(network),
                    titleNote = stringResource(R.string.nearby_wifi_connected),
                    subtitle = listOfNotNull(
                        resources.networkSummary(network),
                        listOfNotNull(
                            connected?.ipAddress,
                            connected?.linkSpeed?.let { stringResource(R.string.nearby_mbps, it) },
                        ).joinToString(" · ").ifEmpty { null },
                    ).joinToString("\n"),
                    trailing = { SignalValue(network.dbm, signalLevel(network.dbm)) },
                    onClick = { actions.onSelect(network.bssid) },
                    onLongClick = { copy(network.bssid) },
                )
            }
            if (mine.isNotEmpty() && others.isNotEmpty()) {
                Hairline(Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            others.forEach { (network, points) ->
                val more = resources.getQuantityString(R.plurals.nearby_wifi_access_points, points, points)
                GroupedRow(
                    title = resources.networkName(network),
                    titleColor = if (network.ssid == null) AppTheme.colors.secondaryLabel else AppTheme.colors.label,
                    subtitle = listOfNotNull(resources.networkSummary(network), more.takeIf { points > 1 })
                        .joinToString("\n"),
                    trailing = { SignalValue(network.dbm, signalLevel(network.dbm)) },
                    onClick = { actions.onSelect(network.bssid) },
                    onLongClick = { copy(network.bssid) },
                )
            }
        }
    }
}

/**
 * Everything known about one access point. The device part (brand, model) appears only when the access point
 * announces it, which many do in their Wi-Fi Protected Setup information.
 */
@Composable
internal fun WifiDetails(
    network: WifiNetwork,
    accessPoints: List<WifiNetwork>,
    connection: WifiConnection?,
    onSelect: (bssid: String) -> Unit,
    onDismiss: () -> Unit,
    neighbors: SheetNeighbors? = null,
    maker: String? = null,
    onScanNetwork: (() -> Unit)? = null,
) {
    val resources = LocalResources.current
    val own = connection?.takeIf { it.isOn(network) }
    val speed = own?.linkSpeed
    val meters = wifiDistanceMeters(network.dbm, network.frequency)
    DetailSheet(
        about = network.bssid,
        title = resources.networkName(network),
        icon = AppIcons.Wifi,
        onDismiss = onDismiss,
        neighbors = neighbors,
        subtitle = listOfNotNull(
            stringResource(R.string.nearby_wifi_connected).takeIf { own != null },
            resources.standard(network).ifEmpty { null },
            resources.securityShort(network.security),
        ).joinToString(" · "),
        figures = listOfNotNull(
            stringResource(R.string.nearby_signal) to stringResource(R.string.nearby_dbm, network.dbm),
            // How fast it is where this device is on it, and how far away the others are.
            when {
                speed != null ->
                    stringResource(R.string.nearby_wifi_link_speed) to stringResource(R.string.nearby_mbps, speed)
                meters > 0f -> stringResource(R.string.nearby_distance) to resources.approxDistance(meters)
                else -> null
            },
            network.channel?.let { stringResource(R.string.nearby_channel) to it.toString() },
        ),
        // On the network this device is on, a shortcut to scanning it for devices.
        actions = listOfNotNull(
            onScanNetwork?.takeIf { own != null }?.let { scan ->
                SheetAction(stringResource(R.string.nearby_wifi_scan_network), AppIcons.Lan, onClick = scan)
            },
        ),
    ) {
        resources.wifiDetails(network, connection, maker).forEach { FactSection(stringResource(it.title), it.facts) }

        // Other access points of the same network. Tapping one shows its details here instead.
        if (accessPoints.size > 1) {
            GroupedSection(header = stringResource(R.string.nearby_wifi_access_points_heading)) {
                accessPoints.forEach { point ->
                    val current = point.bssid == network.bssid
                    GroupedRow(
                        title = point.bssid,
                        titleColor = if (current) AppTheme.colors.accent else AppTheme.colors.label,
                        subtitle = listOfNotNull(
                            point.channel?.let { stringResource(R.string.nearby_channel_short, it) },
                            resources.band(point.band).ifEmpty { null },
                        ).joinToString(" · "),
                        trailing = { SignalValue(point.dbm, signalLevel(point.dbm)) },
                        onClick = { onSelect(point.bssid) }.takeIf { !current },
                    )
                }
            }
        }
    }
}

/**
 * A row of the list. Access points with the same name are one network (a mesh, or a router's 2.4 and 5 GHz radios).
 *
 * @property network the access point that the row is about: the one this device is on, or else the strongest one.
 * @property points how many access points there are.
 */
internal data class WifiRow(val network: WifiNetwork, val points: Int, val isConnected: Boolean) {
    /** Stays the same, whichever of its access points is the strongest at the moment. */
    val key: String get() = network.rowKey
}

/** What access points have in common that are one network: the name, or nothing for one that hides it. */
internal val WifiNetwork.rowKey: String get() = ssid ?: "\u0000$bssid"

/** What the list shows, from top to bottom: the network this device is on first, and then the strongest ones. */
internal fun WifiTabState.rows(): List<WifiRow> {
    fun isMine(point: WifiNetwork) = connection?.isOn(point) == true
    return groupByNetwork(shown)
        .map { group -> WifiRow(group.firstOrNull(::isMine) ?: group.first(), group.size, group.any(::isMine)) }
        .sortedByDescending { it.isConnected }
}

/** Access points grouped into networks by name, keeping the list's order. Hidden networks stay single. */
internal fun groupByNetwork(points: List<WifiNetwork>): List<List<WifiNetwork>> =
    points.groupBy { it.rowKey }.values.toList()
