package com.danyt.meerkat.feature.ports

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.PortPreset
import com.danyt.meerkat.core.net.ScanStatus
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.results.ScanSummary
import com.danyt.meerkat.core.results.portsReport

/** True when the scan has results worth keeping: it has ended, one way or the other. */
internal val PortsUiState.hasReport: Boolean
    get() = scan.status == ScanStatus.Finished || scan.status == ScanStatus.Cancelled

/** Turns the current scan results into a report. */
internal fun portsReport(resources: Resources, state: PortsUiState): Report = with(state.scan) {
    resources.portsReport(
        host = host?.toString().orEmpty(),
        protocol = protocol,
        portSet = when (preset) {
            PortPreset.Common.name -> resources.getString(R.string.ports_preset_common)
            PortPreset.WellKnown.name -> resources.getString(R.string.ports_preset_well_known)
            PortPreset.Custom.name -> resources.getString(R.string.ports_preset_custom)
            else -> ""
        },
        scan = ScanSummary(
            startedAt = startedAt ?: System.currentTimeMillis(),
            isCancelled = status == ScanStatus.Cancelled,
            checked = scanned,
            total = total,
        ),
        open = open,
        closed = closed,
        silent = silent,
    )
}
