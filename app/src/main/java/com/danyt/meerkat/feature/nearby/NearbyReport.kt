package com.danyt.meerkat.feature.nearby

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.nearby.CellReading
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.results.bluetoothReport
import com.danyt.meerkat.core.results.cellReport
import com.danyt.meerkat.core.results.nfcReport
import com.danyt.meerkat.core.results.wifiReport

/** True when [tab] has something to put in a report. */
internal fun hasReport(
    tab: NearbyTab,
    wifi: WifiTabState,
    bluetooth: BluetoothTabState,
    cell: CellTabState,
    nfc: NfcTabState,
): Boolean = when (tab) {
    NearbyTab.Wifi -> wifi.shown.isNotEmpty()
    NearbyTab.Bluetooth -> bluetooth.shown.isNotEmpty()
    NearbyTab.Cell -> (cell.reading as? CellReading.Cells)?.cells?.isNotEmpty() == true
    NearbyTab.Nfc -> nfc.tags.isNotEmpty()
}

/**
 * Turns what [tab] shows into a report, with labels in the user's language. The time is when the data arrived,
 * so building it twice from the same data gives the same report.
 */
internal fun nearbyReport(
    resources: Resources,
    tab: NearbyTab,
    wifi: WifiTabState,
    bluetooth: BluetoothTabState,
    cell: CellTabState,
    nfc: NfcTabState,
): Report = with(resources) {
    val now = System.currentTimeMillis()
    when (tab) {
        // The access points the list shows. With a filter set, the report says so and lists its criteria.
        NearbyTab.Wifi -> wifiReport(
            networks = wifi.shown,
            at = wifi.updatedAt ?: now,
            total = wifi.networks.size,
            filter = filterLines(wifi.filter)
                .map { (label, value) -> getString(R.string.nearby_report_filter, label) to value }
                .takeIf { wifi.filter.isActive }.orEmpty(),
        )
        NearbyTab.Bluetooth -> bluetoothReport(bluetooth.shown, bluetooth.startedAt ?: now)
        NearbyTab.Cell -> {
            val reading = cell.reading as? CellReading.Cells
            cellReport(reading?.cells.orEmpty(), reading?.operatorName, cell.updatedAt ?: now)
        }
        NearbyTab.Nfc -> nfcReport(nfc.tags)
    }
}
