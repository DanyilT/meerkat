package com.danyt.meerkat.core.results

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.nearby.BluetoothSighting
import com.danyt.meerkat.core.nearby.CellTower
import com.danyt.meerkat.core.nearby.NfcTag
import com.danyt.meerkat.core.nearby.WifiNetwork
import com.danyt.meerkat.core.nearby.band
import com.danyt.meerkat.core.nearby.bluetoothKind
import com.danyt.meerkat.core.nearby.cellTech
import com.danyt.meerkat.core.nearby.companyName
import com.danyt.meerkat.core.nearby.deviceKind
import com.danyt.meerkat.core.nearby.ndefRecord
import com.danyt.meerkat.core.nearby.nfcFact
import com.danyt.meerkat.core.nearby.plmn
import com.danyt.meerkat.core.nearby.securityFull
import com.danyt.meerkat.core.nearby.serviceName
import com.danyt.meerkat.core.nearby.standard
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import java.text.DateFormat
import java.util.Date

// Reports of what the radios hear; see ScanReports.kt.

private fun Resources.nearbyTool(tab: Int) =
    getString(R.string.report_tool) to getString(R.string.nearby_report_tool, getString(tab))

/**
 * Access points in range, heard [at] that time.
 *
 * @param total how many there were before a filter left only [networks], and [filter] what it asks for, in words.
 */
internal fun Resources.wifiReport(
    networks: List<WifiNetwork>,
    at: Long,
    total: Int = networks.size,
    filter: List<Pair<String, String>> = emptyList(),
): Report {
    val count = networks.size
    return Report(
        kind = ReportKind.Wifi,
        title = if (filter.isNotEmpty()) {
            getQuantityString(R.plurals.nearby_wifi_count_filtered, total, count, total)
        } else {
            getQuantityString(R.plurals.nearby_wifi_count, count, count)
        },
        createdAt = at,
        details = listOf(nearbyTool(R.string.nearby_tab_wifi)) + filter,
        columns = listOf(
            R.string.nearby_name,
            R.string.nearby_bssid,
            R.string.nearby_signal_dbm,
            R.string.nearby_channel,
            R.string.nearby_band,
            R.string.nearby_security,
            R.string.nearby_standard,
        ).map(::getString),
        rows = networks.map {
            listOf(
                it.ssid.orEmpty(),
                it.bssid,
                it.dbm.toString(),
                it.channel?.toString().orEmpty(),
                band(it.band),
                securityFull(it.security),
                standard(it),
            )
        },
    )
}

/** Bluetooth devices in range. */
internal fun Resources.bluetoothReport(devices: List<BluetoothSighting>, at: Long) = Report(
    kind = ReportKind.Bluetooth,
    title = getQuantityString(R.plurals.nearby_bt_count, devices.size, devices.size),
    createdAt = at,
    details = listOf(nearbyTool(R.string.nearby_tab_bluetooth)),
    columns = listOf(
        R.string.nearby_name,
        R.string.nearby_address,
        R.string.nearby_signal_dbm,
        R.string.nearby_bt_type,
        R.string.nearby_bt_maker,
        R.string.nearby_bt_device_class,
        R.string.nearby_bt_services,
    ).map(::getString),
    rows = devices.map { device ->
        listOf(
            device.name.orEmpty(),
            device.address,
            device.dbm.toString(),
            bluetoothKind(device.kind),
            device.manufacturers.joinToString(", ") { companyName(it) },
            deviceKind(device).orEmpty(),
            device.services.joinToString(", ") { serviceName(it) },
        )
    },
)

/** Mobile cells in range. [operator] is the network the device is in, when it says so. */
internal fun Resources.cellReport(cells: List<CellTower>, operator: String?, at: Long) = Report(
    kind = ReportKind.Cell,
    title = operator ?: getString(R.string.nearby_tab_cell),
    createdAt = at,
    details = listOfNotNull(
        nearbyTool(R.string.nearby_tab_cell),
        operator?.let { getString(R.string.nearby_cell_operator) to it },
    ),
    columns = listOf(
        R.string.nearby_cell_role,
        R.string.nearby_cell_tech,
        R.string.nearby_cell_operator,
        R.string.nearby_cell_plmn,
        R.string.nearby_cell_area,
        R.string.nearby_cell_id,
        R.string.nearby_cell_code,
        R.string.nearby_channel,
        R.string.nearby_signal_dbm,
    ).map(::getString),
    rows = cells.map { cell ->
        val role = if (cell.registered) R.string.nearby_cell_serving_one else R.string.nearby_cell_neighbour_one
        listOf(
            getString(role),
            cellTech(cell.tech),
            cell.operator.orEmpty(),
            cell.plmn().orEmpty(),
            cell.area?.toString().orEmpty(),
            cell.cellId?.toString().orEmpty(),
            cell.code?.toString().orEmpty(),
            cell.channel?.toString().orEmpty(),
            cell.dbm?.toString().orEmpty(),
        )
    },
)

/** NFC tags, the latest first. A bank card's number is never in it. */
internal fun Resources.nfcReport(tags: List<NfcTag>) = Report(
    kind = ReportKind.Nfc,
    title = getQuantityString(R.plurals.nearby_nfc_count, tags.size, tags.size),
    createdAt = tags.lastOrNull()?.readAt ?: System.currentTimeMillis(),
    details = listOf(nearbyTool(R.string.nearby_tab_nfc)),
    columns = listOf(
        R.string.nearby_nfc_read,
        R.string.nearby_nfc_id,
        R.string.nearby_nfc_techs,
        R.string.nearby_nfc_details,
        R.string.nearby_nfc_ndef,
    ).map(::getString),
    rows = tags.map { tag ->
        listOf(
            DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(tag.readAt)),
            tag.id,
            tag.techs.joinToString(", "),
            tag.facts.joinToString("; ") { (fact, value) -> "${nfcFact(fact)}: $value" },
            tag.ndef?.records.orEmpty().joinToString("\n") { record ->
                ndefRecord(record).let { "${it.first}: ${it.second}" }
            },
        )
    },
)
