package com.danyt.meerkat.feature.tools

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.DnsRecord
import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.PingFailure
import com.danyt.meerkat.core.net.PingMode
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.speed.SpeedPhase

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
