package com.danyt.meerkat.core.results

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind

/*
 * What the tools find, as reports with labels in the user's language. The screens and the terminal both make them here,
 * so the same result gives the same table wherever it was asked for.
 *
 * Every report has the time its run started or its answer came, so making it twice from the same result gives the same
 * report.
 */

/**
 * How a scan went.
 *
 * @property isCancelled whether the user ended it before it had [checked] all of the [total].
 */
class ScanSummary(val startedAt: Long, val isCancelled: Boolean, val checked: Int, val total: Int)

/** The devices found on a network. [mode] is the name of the profile that was used. */
internal fun Resources.devicesReport(target: String, mode: String, scan: ScanSummary, devices: List<Device>) = Report(
    kind = ReportKind.Lan,
    title = target,
    createdAt = scan.startedAt,
    details = listOf(
        tool(R.string.feature_lan_title),
        getString(R.string.lan_target) to target,
        getString(R.string.report_mode) to mode,
        status(scan),
        getString(R.string.report_addresses_checked) to "${scan.checked} / ${scan.total}",
        getString(R.string.report_devices_found) to devices.size.toString(),
    ),
    columns = listOf(
        R.string.device_address,
        R.string.device_name,
        R.string.device_mac,
        R.string.report_response_ms,
        R.string.device_open_ports,
    ).map(::getString),
    rows = devices.map { device ->
        listOf(
            device.address.toString(),
            device.hostname.orEmpty(),
            device.mac.orEmpty(),
            device.latencyMillis?.toString().orEmpty(),
            device.ports.joinToString(", ") { if (it.protocol == Protocol.Udp) "${it.port}/udp" else "${it.port}" },
        )
    },
)

/**
 * The open ports of a host.
 *
 * @param portSet which ports were asked, in words.
 * @param closed how many said no, and [silent] how many said nothing.
 */
internal fun Resources.portsReport(
    host: String,
    protocol: Protocol,
    portSet: String,
    scan: ScanSummary,
    open: List<PortResult>,
    closed: Int,
    silent: Int,
): Report {
    val name = if (protocol == Protocol.Udp) "UDP" else "TCP"
    return Report(
        kind = ReportKind.Ports,
        title = host,
        createdAt = scan.startedAt,
        details = listOf(
            tool(R.string.feature_ports_title),
            getString(R.string.ports_host) to host,
            getString(R.string.report_protocol) to name,
            getString(R.string.report_ports_set) to portSet,
            status(scan),
            getString(R.string.report_ports_checked) to "${scan.checked} / ${scan.total}",
            getString(R.string.report_ports_result) to getString(R.string.ports_summary, open.size, closed, silent),
        ),
        columns = listOf(
            R.string.ports_column_port,
            R.string.report_protocol,
            R.string.ports_column_service,
            R.string.report_response_ms,
        ).map(::getString),
        rows = open.map { result ->
            listOf(
                result.port.toString(),
                name,
                serviceName(result.port, result.protocol).orEmpty(),
                result.latencyMillis?.toString().orEmpty(),
            )
        },
    )
}

private fun Resources.status(scan: ScanSummary) = getString(R.string.report_status) to
    getString(if (scan.isCancelled) R.string.report_status_cancelled else R.string.report_status_finished)

/** Says which tool a report is from. */
internal fun Resources.tool(name: Int): Pair<String, String> = getString(R.string.report_tool) to getString(name)
