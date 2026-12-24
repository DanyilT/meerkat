package com.danyt.meerkat.feature.tools

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.DnsRecord
import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.NetcatData
import com.danyt.meerkat.core.net.NetcatEntry
import com.danyt.meerkat.core.net.NetcatEvent
import com.danyt.meerkat.core.net.NetcatNote
import com.danyt.meerkat.core.net.PingFailure
import com.danyt.meerkat.core.net.PingMode
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.lastRowsWithinLimits
import com.danyt.meerkat.core.reports.reportPieces
import com.danyt.meerkat.core.speed.SpeedPhase
import com.danyt.meerkat.core.text.isPlainText
import com.danyt.meerkat.core.text.toHex
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Each tool's result as a report, with labels in the user's language. The time is when the run started (or the
 * answer came), so building a report twice from the same result gives the same report.
 */

private fun Resources.tool(name: Int) = getString(R.string.report_tool) to getString(name)

private fun Resources.ms(value: Double?): String = value?.let { "%.2f".format(it) } ?: ""

/** True when a ping run has finished with at least one ping to report. */
internal fun PingUiState.hasReport(): Boolean = !running && replies.isNotEmpty()

internal fun pingReport(resources: Resources, state: PingUiState): Report = with(resources) {
    val stats = state.stats
    // What the run used, not what the form says now.
    val mode = when (state.ranMode) {
        PingMode.Icmp -> getString(R.string.tool_ping_icmp)
        PingMode.Tcp -> getString(R.string.report_ping_tcp_port, state.ranPort?.toString().orEmpty())
    }
    Report(
        kind = ReportKind.Ping,
        title = state.target.orEmpty(),
        createdAt = state.startedAt ?: System.currentTimeMillis(),
        details = listOfNotNull(
            tool(R.string.tool_ping_title),
            state.address?.let { getString(R.string.report_address) to it },
            getString(R.string.report_mode) to mode,
            getString(R.string.tool_ping_sent) to stats.sent.toString(),
            getString(R.string.tool_ping_received) to stats.received.toString(),
            getString(R.string.tool_ping_loss) to getString(R.string.tool_percent, "%.0f".format(stats.lossPercent)),
            stats.min?.let { getString(R.string.tool_ping_min) to millis(it) },
            stats.average?.let { getString(R.string.tool_ping_avg) to millis(it) },
            stats.max?.let { getString(R.string.tool_ping_max) to millis(it) },
            stats.jitter?.let { getString(R.string.tool_ping_jitter) to millis(it) },
            // A long run keeps only its latest replies; the totals above still count every one.
            (getString(R.string.report_ping_table) to getString(R.string.report_ping_latest, state.replies.size))
                .takeIf { state.replies.size < stats.sent },
        ),
        columns = listOf(
            getString(R.string.report_ping_sequence),
            getString(R.string.report_time_ms),
            getString(R.string.report_result),
        ),
        rows = state.replies.map { reply ->
            val result = when {
                reply.millis != null && reply.refused -> getString(R.string.report_ping_refused)
                reply.millis != null -> getString(R.string.report_ping_reply)
                reply.failure == PingFailure.Unreachable -> getString(R.string.tool_ping_unreachable)
                else -> getString(R.string.tool_ping_timeout)
            }
            listOf(reply.sequence.toString(), ms(reply.millis), result)
        },
    )
}

/** True when a trace has ended with at least one hop. */
internal fun TraceUiState.hasReport(): Boolean = !running && hops.isNotEmpty()

internal fun traceReport(resources: Resources, state: TraceUiState): Report = with(resources) {
    val last = state.hops.lastOrNull()
    val outcome = when {
        last?.reached == true -> getQuantityString(R.plurals.tool_traceroute_reached, last.ttl, last.ttl)
        last?.unreachable == true -> getString(R.string.tool_traceroute_unreachable)
        state.finished -> getQuantityString(R.plurals.tool_traceroute_gave_up, state.hops.size, state.hops.size)
        else -> getString(R.string.tool_traceroute_stopped)
    }
    val probes = state.hops.maxOfOrNull { it.millis.size } ?: 0
    Report(
        kind = ReportKind.Traceroute,
        title = state.target.orEmpty(),
        createdAt = state.startedAt ?: System.currentTimeMillis(),
        details = listOfNotNull(
            tool(R.string.tool_traceroute_title),
            state.address?.let { getString(R.string.report_address) to it },
            getString(R.string.report_result) to outcome,
        ),
        columns = listOf(
            getString(R.string.report_hop),
            getString(R.string.report_address),
            getString(R.string.report_name),
        ) + (1..probes).map { getString(R.string.report_probe_ms, it) },
        rows = state.hops.map { hop ->
            val address = hop.address?.hostAddress
            listOf(hop.ttl.toString(), address.orEmpty(), address?.let { state.names[it] }.orEmpty()) +
                (0 until probes).map { ms(hop.millis.getOrNull(it)) }
        },
    )
}

/** True when the last lookup got an answer. */
internal fun DnsUiState.hasReport(): Boolean = answer != null && !running

internal fun dnsReport(resources: Resources, state: DnsUiState): Report = with(resources) {
    val answer = requireNotNull(state.answer)
    val section = { name: Int -> getString(name) }
    Report(
        kind = ReportKind.Dns,
        title = getString(R.string.report_dns_title, state.question.orEmpty(), state.questionType.name),
        createdAt = state.answeredAt ?: System.currentTimeMillis(),
        details = listOfNotNull(
            tool(R.string.tool_dns_title),
            getString(R.string.tool_dns_server) to answer.server.hostAddress.orEmpty(),
            getString(R.string.report_dns_code) to dnsCodeName(answer.code),
            getString(R.string.report_time_ms) to answer.millis.toString(),
            (getString(R.string.report_dns_transport) to getString(R.string.report_dns_tcp)).takeIf { answer.overTcp },
        ),
        columns = listOf(
            getString(R.string.report_dns_section),
            getString(R.string.report_name),
            getString(R.string.tool_dns_type),
            getString(R.string.report_ttl),
            getString(R.string.report_value),
        ),
        rows = answer.answers.map { dnsRow(section(R.string.report_dns_answer), it) } +
            answer.authority.map { dnsRow(section(R.string.tool_dns_authority), it) },
    )
}

private fun dnsRow(section: String, record: DnsRecord): List<String> =
    listOf(section, record.name, typeName(record.type), record.ttl.toString(), record.value)

private fun typeName(code: Int): String = DnsType.of(code)?.name ?: code.toString()

/** The usual name of a DNS response code. */
internal fun dnsCodeName(code: Int): String = when (code) {
    0 -> "NOERROR"
    1 -> "FORMERR"
    2 -> "SERVFAIL"
    3 -> "NXDOMAIN"
    4 -> "NOTIMP"
    5 -> "REFUSED"
    else -> code.toString()
}

/** True when the last lookup got an answer. */
internal fun WhoisUiState.hasReport(): Boolean = result != null && !running

internal fun whoisReport(resources: Resources, state: WhoisUiState): Report = with(resources) {
    val result = requireNotNull(state.result)
    Report(
        kind = ReportKind.Whois,
        title = result.query,
        createdAt = state.answeredAt ?: System.currentTimeMillis(),
        details = listOf(
            tool(R.string.tool_whois_title),
            getString(R.string.report_whois_servers) to result.servers.joinToString(" › "),
        ),
        columns = listOf(getString(R.string.report_field), getString(R.string.report_value)),
        // The summary, then the full answer one line to a row (a single text could not hold a long answer).
        rows = result.fields.flatMap { (field, values) -> values.map { listOf(getString(field.label), it) } } +
            result.raw.lineSequence().map { it.trimEnd() }.filter { it.isNotEmpty() }.take(MAX_RAW_LINES)
                .mapIndexed { index, line -> listOf(if (index == 0) getString(R.string.tool_whois_raw) else "", line) }
                .toList(),
    )
}

/** True when a speed test has finished. */
internal fun SpeedUiState.hasReport(): Boolean = !running && progress?.phase == SpeedPhase.Done

internal fun speedReport(resources: Resources, state: SpeedUiState): Report = with(resources) {
    val progress = requireNotNull(state.progress)
    val lan = state.mode == SpeedMode.Lan
    fun mbps(value: Double?) = value?.let { "%.1f".format(it) }.orEmpty()
    Report(
        kind = ReportKind.Speed,
        title = if (lan) {
            getString(R.string.report_speed_lan_title, progress.server.orEmpty())
        } else {
            getString(R.string.report_speed_internet_title)
        },
        createdAt = state.startedAt ?: System.currentTimeMillis(),
        details = listOfNotNull(
            tool(R.string.tool_speed_title),
            getString(R.string.report_mode) to
                getString(if (lan) R.string.tool_speed_lan else R.string.tool_speed_internet),
            progress.server?.let { getString(R.string.report_server) to it },
            getString(R.string.report_data_used_mb) to (progress.bytes / BYTES_PER_MB).toString(),
        ),
        columns = listOf(R.string.report_measure, R.string.report_value, R.string.report_unit).map(::getString),
        rows = listOf(
            listOf(getString(R.string.tool_speed_download), mbps(progress.download), getString(R.string.report_mbps)),
            listOf(getString(R.string.tool_speed_upload), mbps(progress.upload), getString(R.string.report_mbps)),
            listOf(getString(R.string.tool_speed_latency), ms(progress.latency), getString(R.string.report_ms)),
            listOf(getString(R.string.tool_ping_jitter), ms(progress.jitter), getString(R.string.report_ms)),
        ),
    )
}

/** True when a telnet connection has ended, so that its text is complete. */
internal fun TelnetUiState.hasReport(): Boolean = phase == TelnetPhase.Ended && terminal != null && run != null

/** A telnet report: everything the terminal still holds, one line to a row. */
internal fun telnetReport(resources: Resources, state: TelnetUiState): Report = with(resources) {
    val run = requireNotNull(state.run)
    val lines = state.terminal?.transcript().orEmpty().flatMap(::reportPieces).map { listOf(it) }
    val kept = lastRowsWithinLimits(lines)
    Report(
        kind = ReportKind.Telnet,
        title = getString(R.string.report_host_port, run.host, run.port),
        createdAt = run.startedAt,
        details = listOfNotNull(
            tool(R.string.tool_telnet_title),
            run.address?.takeIf { it != run.host }?.let { getString(R.string.report_address) to it },
            getString(R.string.tool_port) to run.port.toString(),
            shortened().takeIf { kept.size < lines.size },
        ),
        columns = listOf(getString(R.string.report_output)),
        rows = kept,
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
            shortened().takeIf { state.record.shortened || kept.size < lines.size },
        ),
        columns = listOf(R.string.report_time, R.string.report_netcat_who, R.string.report_netcat_data)
            .map(::getString),
        rows = kept,
    )
}

/** Says that a long log lost its beginning. */
private fun Resources.shortened() = getString(R.string.report_ping_table) to getString(R.string.report_newest_only)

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

/** A note of the netcat log in words. */
internal fun Resources.describe(note: NetcatNote): String {
    val text = when (note.event) {
        NetcatEvent.Connected -> R.string.netcat_connected
        NetcatEvent.Listening -> R.string.netcat_listening
        NetcatEvent.Joined -> R.string.netcat_joined
        NetcatEvent.Left -> R.string.netcat_left
        NetcatEvent.TheyFinished -> R.string.netcat_they_finished
        NetcatEvent.WeFinished -> R.string.netcat_we_finished
        NetcatEvent.NobodyThere -> R.string.netcat_nobody_there
        NetcatEvent.Busy -> R.string.netcat_busy
        NetcatEvent.NotLocal -> R.string.netcat_not_local
        NetcatEvent.NotSent -> R.string.netcat_not_sent
        NetcatEvent.Lost -> R.string.netcat_lost
        NetcatEvent.Hidden -> R.string.netcat_hidden
    }
    return getString(text, note.peer.orEmpty())
}

/** A device info report: every detail as section, label, and value, dated [readAt] (when they were read). */
internal fun deviceReport(
    resources: Resources,
    title: String,
    readAt: Long,
    rows: List<List<String>>,
): Report = with(resources) {
    Report(
        kind = ReportKind.Device,
        title = title,
        createdAt = readAt,
        details = listOf(tool(R.string.tool_device_title)),
        columns = listOf(R.string.report_section, R.string.report_field, R.string.report_value).map(::getString),
        rows = rows,
    )
}

private const val MAX_RAW_LINES = 2_000
private const val BYTES_PER_MB = 1_000_000
private const val HEX_PER_ROW = 32
