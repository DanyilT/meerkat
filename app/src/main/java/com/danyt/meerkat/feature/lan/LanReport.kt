package com.danyt.meerkat.feature.lan

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.ScanStatus
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.results.ScanSummary
import com.danyt.meerkat.core.results.devicesReport

/** True when the scan has results worth keeping: it has ended, one way or the other. */
internal val LanUiState.hasReport: Boolean
    get() = scan.status == ScanStatus.Finished || scan.status == ScanStatus.Cancelled

/** Turns the current scan results into a report. */
internal fun lanReport(resources: Resources, state: LanUiState): Report = with(state.scan) {
    resources.devicesReport(
        target = target.orEmpty(),
        mode = modeName(resources, mode),
        scan = ScanSummary(
            startedAt = startedAt ?: System.currentTimeMillis(),
            isCancelled = status == ScanStatus.Cancelled,
            checked = scanned,
            total = total,
        ),
        devices = devices,
    )
}

private fun modeName(resources: Resources, mode: String?): String = when (mode) {
    ScanProfile.Quick.name -> resources.getString(R.string.lan_profile_quick)
    ScanProfile.Full.name -> resources.getString(R.string.lan_profile_full)
    ScanProfile.Custom.name -> resources.getString(R.string.lan_profile_custom)
    else -> ""
}
