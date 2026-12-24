package com.danyt.meerkat.feature.ssh

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.terminalReport
import com.danyt.meerkat.core.ssh.SshPhase
import com.danyt.meerkat.core.ssh.SshState
import com.danyt.meerkat.core.ssh.fingerprintOf

/** True when a session has ended, so that its text is complete. */
internal fun SshState.hasReport(): Boolean = phase == SshPhase.Ended && openedAt != null

/** The report of a session: everything its terminal still holds, one line to a row. */
internal fun sshReport(resources: Resources, state: SshState): Report = with(resources) {
    terminalReport(
        resources = resources,
        kind = ReportKind.Ssh,
        title = state.host.address,
        createdAt = state.openedAt ?: 0,
        details = listOfNotNull(
            getString(R.string.report_tool) to getString(R.string.feature_ssh_title),
            state.address?.takeIf { it != state.host.host }?.let { getString(R.string.report_address) to it },
            state.details?.let { getString(R.string.ssh_details_server) to it.server },
            state.details?.let { getString(R.string.ssh_report_fingerprint) to fingerprintOf(it.serverKey) },
        ),
        lines = state.terminal.transcript(),
    )
}
