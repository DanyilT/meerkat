package com.danyt.meerkat.core.results

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.DnsAnswer
import com.danyt.meerkat.core.net.DnsRecord
import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.PingFailure
import com.danyt.meerkat.core.net.PingReply
import com.danyt.meerkat.core.net.PingStats
import com.danyt.meerkat.core.net.TraceHop
import com.danyt.meerkat.core.net.WhoisResult
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.speed.SpeedProgress
import com.danyt.meerkat.core.text.dnsCodeName
import com.danyt.meerkat.core.text.label
import com.danyt.meerkat.core.text.millis

// Reports of the network tools and of this device; see ScanReports.kt.

private fun ms(value: Double?): String = value?.let { "%.2f".format(it) } ?: ""

/**
 * A ping run.
 *
 * @param target the host as it was typed, and [address] what it led to.
 * @param tcpPort the port that was connected to, or null for a normal ping.
 * @param replies the latest replies, of which [stats] can have counted more.
 */
internal fun Resources.pingReport(
    target: String,
    address: String?,
    tcpPort: Int?,
    startedAt: Long,
    stats: PingStats,
    replies: List<PingReply>,
): Report {
    val mode = if (tcpPort == null) {
        getString(R.string.tool_ping_icmp)
    } else {
        getString(R.string.report_ping_tcp_port, tcpPort.toString())
    }
    return Report(
        kind = ReportKind.Ping,
        title = target,
        createdAt = startedAt,
        details = listOfNotNull(
            tool(R.string.tool_ping_title),
            address?.let { getString(R.string.report_address) to it },
            getString(R.string.report_mode) to mode,
            getString(R.string.tool_ping_sent) to stats.sent.toString(),
            getString(R.string.tool_ping_received) to stats.received.toString(),
            getString(R.string.tool_ping_loss) to getString(R.string.tool_percent, "%.0f".format(stats.lossPercent)),
            stats.min?.let { getString(R.string.tool_ping_min) to millis(it) },
            stats.average?.let { getString(R.string.tool_ping_avg) to millis(it) },
            stats.max?.let { getString(R.string.tool_ping_max) to millis(it) },
            stats.jitter?.let { getString(R.string.tool_ping_jitter) to millis(it) },
            // A long run keeps only its latest replies; the totals above still count every one.
            (getString(R.string.report_ping_table) to getString(R.string.report_ping_latest, replies.size))
                .takeIf { replies.size < stats.sent },
        ),
        columns = listOf(R.string.report_ping_sequence, R.string.report_time_ms, R.string.report_result)
            .map(::getString),
        rows = replies.map { reply ->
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

/**
 * The routers on the way to a host.
 *
 * @param isFinished whether the trace went to its end, which can also be that it gave up.
 * @param names the names of routers, by address.
 */
internal fun Resources.traceReport(
    target: String,
    address: String?,
    startedAt: Long,
    hops: List<TraceHop>,
    isFinished: Boolean,
    names: Map<String, String>,
): Report {
    val last = hops.lastOrNull()
    val outcome = when {
        last?.reached == true -> getQuantityString(R.plurals.tool_traceroute_reached, last.ttl, last.ttl)
        last?.unreachable == true -> getString(R.string.tool_traceroute_unreachable)
        isFinished -> getQuantityString(R.plurals.tool_traceroute_gave_up, hops.size, hops.size)
        else -> getString(R.string.tool_traceroute_stopped)
    }
    val probes = hops.maxOfOrNull { it.millis.size } ?: 0
    return Report(
        kind = ReportKind.Traceroute,
        title = target,
        createdAt = startedAt,
        details = listOfNotNull(
            tool(R.string.tool_traceroute_title),
            address?.let { getString(R.string.report_address) to it },
            getString(R.string.report_result) to outcome,
        ),
        columns = listOf(R.string.report_hop, R.string.report_address, R.string.report_name).map(::getString) +
            (1..probes).map { getString(R.string.report_probe_ms, it) },
        rows = hops.map { hop ->
            val router = hop.address?.hostAddress
            listOf(hop.ttl.toString(), router.orEmpty(), router?.let { names[it] }.orEmpty()) +
                (0 until probes).map { ms(hop.millis.getOrNull(it)) }
        },
    )
}

/** What a DNS server said about [name]. */
internal fun Resources.dnsReport(name: String, type: DnsType, answer: DnsAnswer, answeredAt: Long): Report {
    fun row(section: Int, record: DnsRecord) = listOf(
        getString(section),
        record.name,
        DnsType.of(record.type)?.name ?: record.type.toString(),
        record.ttl.toString(),
        record.value,
    )
    return Report(
        kind = ReportKind.Dns,
        title = getString(R.string.report_dns_title, name, type.name),
        createdAt = answeredAt,
        details = listOfNotNull(
            tool(R.string.tool_dns_title),
            getString(R.string.tool_dns_server) to answer.server.hostAddress.orEmpty(),
            getString(R.string.report_dns_code) to dnsCodeName(answer.code),
            getString(R.string.report_time_ms) to answer.millis.toString(),
            (getString(R.string.report_dns_transport) to getString(R.string.report_dns_tcp)).takeIf { answer.overTcp },
        ),
        columns = listOf(
            R.string.report_dns_section,
            R.string.report_name,
            R.string.tool_dns_type,
            R.string.report_ttl,
            R.string.report_value,
        ).map(::getString),
        rows = answer.answers.map { row(R.string.report_dns_answer, it) } +
            answer.authority.map { row(R.string.tool_dns_authority, it) },
    )
}

/** Who registered something, as a summary and then the full answer. */
internal fun Resources.whoisReport(result: WhoisResult, answeredAt: Long) = Report(
    kind = ReportKind.Whois,
    title = result.query,
    createdAt = answeredAt,
    details = listOf(
        tool(R.string.tool_whois_title),
        getString(R.string.report_whois_servers) to result.servers.joinToString(" › "),
    ),
    columns = listOf(R.string.report_field, R.string.report_value).map(::getString),
    // One line to a row, as a single text could not hold a long answer.
    rows = result.fields.flatMap { (field, values) -> values.map { listOf(getString(field.label), it) } } +
        result.raw.lineSequence().map { it.trimEnd() }.filter { it.isNotEmpty() }.take(MAX_RAW_LINES)
            .mapIndexed { index, line -> listOf(if (index == 0) getString(R.string.tool_whois_raw) else "", line) }
            .toList(),
)

/** A speed test that has come to its end. [isLan] says that it was with another device, and not over the internet. */
internal fun Resources.speedReport(result: SpeedProgress, isLan: Boolean, startedAt: Long): Report {
    fun mbps(value: Double?) = value?.let { "%.1f".format(it) }.orEmpty()
    return Report(
        kind = ReportKind.Speed,
        title = if (isLan) {
            getString(R.string.report_speed_lan_title, result.server.orEmpty())
        } else {
            getString(R.string.report_speed_internet_title)
        },
        createdAt = startedAt,
        details = listOfNotNull(
            tool(R.string.tool_speed_title),
            getString(R.string.report_mode) to
                getString(if (isLan) R.string.tool_speed_lan else R.string.tool_speed_internet),
            result.server?.let { getString(R.string.report_server) to it },
            getString(R.string.report_data_used_mb) to (result.bytes / BYTES_PER_MB).toString(),
        ),
        columns = listOf(R.string.report_measure, R.string.report_value, R.string.report_unit).map(::getString),
        rows = listOf(
            listOf(getString(R.string.tool_speed_download), mbps(result.download), getString(R.string.report_mbps)),
            listOf(getString(R.string.tool_speed_upload), mbps(result.upload), getString(R.string.report_mbps)),
            listOf(getString(R.string.tool_speed_latency), ms(result.latency), getString(R.string.report_ms)),
            listOf(getString(R.string.tool_ping_jitter), ms(result.jitter), getString(R.string.report_ms)),
        ),
    )
}

/** What Android tells about this device, read [readAt]. The [rows] are section, label, and value. */
internal fun Resources.deviceReport(title: String, readAt: Long, rows: List<List<String>>) = Report(
    kind = ReportKind.Device,
    title = title,
    createdAt = readAt,
    details = listOf(tool(R.string.tool_device_title)),
    columns = listOf(R.string.report_section, R.string.report_field, R.string.report_value).map(::getString),
    rows = rows,
)

private const val MAX_RAW_LINES = 2_000
private const val BYTES_PER_MB = 1_000_000
