package com.danyt.meerkat.feature.tools

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.NetcatData
import com.danyt.meerkat.core.net.NetcatEntry
import com.danyt.meerkat.core.net.NetcatNote
import com.danyt.meerkat.core.net.PingMode
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.lastRowsWithinLimits
import com.danyt.meerkat.core.reports.reportPieces
import com.danyt.meerkat.core.reports.shortenedReport
import com.danyt.meerkat.core.reports.terminalReport
import com.danyt.meerkat.core.results.dnsReport
import com.danyt.meerkat.core.results.pingReport
import com.danyt.meerkat.core.results.speedReport
import com.danyt.meerkat.core.results.tool
import com.danyt.meerkat.core.results.traceReport
import com.danyt.meerkat.core.results.whoisReport
import com.danyt.meerkat.core.speed.SpeedPhase
import com.danyt.meerkat.core.text.bytes
import com.danyt.meerkat.core.text.describe
import com.danyt.meerkat.core.text.isPlainText
import com.danyt.meerkat.core.text.label
import com.danyt.meerkat.core.text.toHex
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Each tool's result as a report, with labels in the user's language. The time is when the run started (or the
 * answer came), so building a report twice from the same result gives the same report.
 */

/** True when a ping run has finished with at least one ping to report. */
internal fun PingUiState.hasReport(): Boolean = !running && replies.isNotEmpty()

internal fun pingReport(resources: Resources, state: PingUiState): Report = resources.pingReport(
    target = state.target.orEmpty(),
    address = state.address,
    // What the run used, not what the form says now.
    tcpPort = state.ranPort.takeIf { state.ranMode == PingMode.Tcp },
    startedAt = state.startedAt ?: System.currentTimeMillis(),
    stats = state.stats,
    replies = state.replies,
)

/** True when a trace has ended with at least one hop. */
internal fun TraceUiState.hasReport(): Boolean = !running && hops.isNotEmpty()

internal fun traceReport(resources: Resources, state: TraceUiState): Report = resources.traceReport(
    target = state.target.orEmpty(),
    address = state.address,
    startedAt = state.startedAt ?: System.currentTimeMillis(),
    hops = state.hops,
    isFinished = state.finished,
    names = state.names,
)

/** True when the last lookup got an answer. */
internal fun DnsUiState.hasReport(): Boolean = answer != null && !running

internal fun dnsReport(resources: Resources, state: DnsUiState): Report = resources.dnsReport(
    name = state.question.orEmpty(),
    type = state.questionType,
    answer = requireNotNull(state.answer),
    answeredAt = state.answeredAt ?: System.currentTimeMillis(),
)

/** True when the last lookup got an answer. */
internal fun WhoisUiState.hasReport(): Boolean = result != null && !running

internal fun whoisReport(resources: Resources, state: WhoisUiState): Report =
    resources.whoisReport(requireNotNull(state.result), state.answeredAt ?: System.currentTimeMillis())

/** True when a speed test has finished. */
internal fun SpeedUiState.hasReport(): Boolean = !running && progress?.phase == SpeedPhase.Done

internal fun speedReport(resources: Resources, state: SpeedUiState): Report = resources.speedReport(
    result = requireNotNull(state.progress),
    isLan = state.mode == SpeedMode.Lan,
    startedAt = state.startedAt ?: System.currentTimeMillis(),
)

/** True when a telnet connection has ended, so that its text is complete. */
internal fun TelnetUiState.hasReport(): Boolean = phase == TelnetPhase.Ended && terminal != null && run != null

/** A telnet report: everything the terminal still holds, one line to a row. */
internal fun telnetReport(resources: Resources, state: TelnetUiState): Report = with(resources) {
    val run = requireNotNull(state.run)
    terminalReport(
        resources = resources,
        kind = ReportKind.Telnet,
        title = getString(R.string.report_host_port, run.host, run.port),
        createdAt = run.startedAt,
        details = listOfNotNull(
            tool(R.string.tool_telnet_title),
            run.address?.takeIf { it != run.host }?.let { getString(R.string.report_address) to it },
            getString(R.string.tool_port) to run.port.toString(),
        ),
        lines = state.terminal?.transcript().orEmpty(),
    )
}

/** True when a netcat session has ended with something in its log. */
internal fun NetcatUiState.hasReport(): Boolean = !running && run != null && record.entries.isNotEmpty()

/** What a netcat session was, such as "TCP, 192.168.1.1:80" or "TCP, listening on port 5000". */
internal fun Resources.netcatTitle(run: NetcatRun): String = getString(
    R.string.report_netcat_title,
    getString(run.protocol.label),
    run.host?.let { getString(R.string.report_host_port, it, run.port) }
        ?: getString(R.string.report_netcat_listening, run.port),
)

/** A netcat report: the log with one line of data to a row, as text where it is text and as hex where it is not. */
internal fun netcatReport(resources: Resources, state: NetcatUiState): Report = with(resources) {
    val run = requireNotNull(state.run)
    val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    val lines = state.record.entries.flatMap { entry -> netcatRows(run, entry, clock.format(Date(entry.time))) }
    val kept = lastRowsWithinLimits(lines)
    Report(
        kind = ReportKind.Netcat,
        title = netcatTitle(run),
        createdAt = run.startedAt,
        details = listOfNotNull(
            tool(R.string.tool_netcat_title),
            getString(R.string.tool_ping_sent) to bytes(state.record.sent),
            getString(R.string.tool_ping_received) to bytes(state.record.received),
            shortenedReport().takeIf { state.record.shortened || kept.size < lines.size },
        ),
        columns = listOf(R.string.report_time, R.string.report_netcat_who, R.string.report_netcat_data)
            .map(::getString),
        rows = kept,
    )
}

private fun Resources.netcatRows(run: NetcatRun, entry: NetcatEntry, time: String): List<List<String>> = when (entry) {
    is NetcatNote -> listOf(listOf(time, "", describe(entry)))
    is NetcatData -> {
        val direction = getString(if (entry.sent) R.string.tool_ping_sent else R.string.tool_ping_received)
        // Who it was matters only where several devices can write.
        val who = if (run.role == NetcatRole.Listen) "$direction ${entry.peer.orEmpty()}" else direction
        dataLines(entry.bytes).flatMap(::reportPieces).map { listOf(time, who, it) }
    }
}

private fun Resources.dataLines(data: ByteArray): List<String> = when {
    data.isEmpty() -> listOf(getString(R.string.report_netcat_empty))
    isPlainText(data) -> data.decodeToString().removeSuffix("\n").removeSuffix("\r").split("\r\n", "\n", "\r")
    else -> data.indices.step(HEX_PER_ROW).map { start ->
        getString(R.string.report_netcat_hex, toHex(data, start, (start + HEX_PER_ROW).coerceAtMost(data.size)))
    }
}

private const val HEX_PER_ROW = 32
