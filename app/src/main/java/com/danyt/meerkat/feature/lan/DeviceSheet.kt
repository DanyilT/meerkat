package com.danyt.meerkat.feature.lan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.DetailSheet
import com.danyt.meerkat.core.design.FactSection
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.links.LinkRows
import com.danyt.meerkat.core.links.PortRow
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.actionText
import com.danyt.meerkat.core.links.guess
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.links.icon
import com.danyt.meerkat.core.links.portLink
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.DeviceKind
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.PortScanState
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.ScanStatus
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.ssh.SSH_PORT

/**
 * One device from the scan: what is known about it, its open ports, and the tools that can go on with it. Its ports can
 * be scanned right here.
 *
 * @param isMe whether it is the device the app runs on, and [isGateway] whether it leads out of the network.
 * @param maker who registered its MAC address, from the downloaded list.
 * @param portScan the port scan of this device that runs or ran last, or null.
 * @param onWake sends it a Wake-on-LAN packet, or null where that is not possible.
 * @param woken whether that packet went out, or null when none was sent.
 * @param onOpen opens another tool with this device filled in.
 */
@Composable
internal fun DeviceSheet(
    device: Device,
    kind: DeviceKind,
    isMe: Boolean,
    isGateway: Boolean,
    maker: String?,
    portScan: PortScanState?,
    onScanPorts: () -> Unit,
    onCancelScan: () -> Unit,
    onWake: (() -> Unit)?,
    woken: Boolean?,
    onOpen: (ToolLink) -> Unit,
    onDismiss: () -> Unit,
) {
    val address = device.address.toString()
    val name = if (isMe) stringResource(R.string.lan_this_device) else device.hostname
    val ports = remember(device.ports, portScan?.open) { portsOf(device, portScan) }
    val links = remember(device.address, ports) {
        ports.associateWith { portLink(device.address, it.port, it.protocol) }
    }
    val progress = portScan?.takeIf { it.status == ScanStatus.Running }?.let { it.scanned.toFloat() / it.total }
    DetailSheet(
        title = name ?: address,
        icon = kind.icon,
        onDismiss = onDismiss,
        subtitle = listOfNotNull(
            address.takeIf { name != null },
            when {
                isMe -> null
                isGateway -> stringResource(R.string.lan_gateway)
                else -> kind.guess?.let { stringResource(it) }
            },
        ).joinToString(" · ").ifEmpty { null },
        figures = listOfNotNull(
            device.latencyMillis?.let { stringResource(R.string.device_latency) to latencyText(it) },
            stringResource(R.string.device_open_ports) to ports.size.toString(),
        ),
        actions = {
            if (progress != null) {
                val label = stringResource(R.string.action_stop)
                SecondaryButton(label, onCancelScan, Modifier.weight(1f), progress = progress)
            } else {
                PrimaryButton(stringResource(R.string.device_scan_ports), onScanPorts, Modifier.weight(1f))
            }
            // Its page or its command line, whichever it has.
            val main = links.values.run { firstOrNull { it is ToolLink.Web } ?: firstOrNull { it is ToolLink.Ssh } }
            if (main != null && !isMe) SecondaryButton(main.actionText(), { onOpen(main) }, Modifier.weight(1f))
        },
    ) {
        GroupedSection(
            header = stringResource(R.string.device_open_ports),
            footer = portScan?.let { scanText(it) } ?: stringResource(R.string.device_open_ports_footer),
        ) {
            if (ports.isEmpty()) GroupedRow(stringResource(R.string.device_no_open_ports))
            ports.take(MAX_ROWS).forEach { port ->
                PortRow(portLabel(port.port, port.protocol), serviceName(port.port, port.protocol), links[port], onOpen)
            }
            if (ports.size > MAX_ROWS) {
                GroupedRow(
                    title = stringResource(R.string.device_more_ports, ports.size - MAX_ROWS),
                    titleColor = AppTheme.colors.accent,
                    onClick = { onOpen(ToolLink.Ports(device.address)) },
                )
            }
        }
        FactSection(
            header = stringResource(R.string.device_details),
            facts = listOfNotNull(
                stringResource(R.string.device_address) to address,
                device.hostname?.let { stringResource(R.string.device_name) to it },
                device.mac?.let { stringResource(R.string.device_mac) to it },
                maker?.let { stringResource(R.string.maker_registered_to) to it },
            ),
        )
        GroupedSection(header = stringResource(R.string.link_open_in_section)) {
            // The scan does not look at every port, so this is offered where it has found none, too.
            val ssh = ToolLink.Ssh(address, SSH_PORT).takeIf { !isMe && links.values.none { it is ToolLink.Ssh } }
            LinkRows(hostLinks(address) + listOfNotNull(ssh), onOpen)
            if (onWake != null) {
                GroupedRow(
                    title = stringResource(R.string.device_wake),
                    subtitle = when (woken) {
                        null -> stringResource(R.string.device_wake_hint)
                        true -> stringResource(R.string.device_wake_sent)
                        false -> stringResource(R.string.device_wake_failed)
                    },
                    icon = AppIcons.Power,
                    onClick = onWake,
                )
            }
        }
    }
}

/** The open ports that the network scan has found, and those that a port scan of the device has added, lowest first. */
internal fun portsOf(device: Device, portScan: PortScanState?): List<PortResult> =
    (device.ports + portScan?.open.orEmpty())
        .distinctBy { it.port to it.protocol }
        .sortedWith(compareBy({ it.protocol }, { it.port }))

/** How far a port scan is, or how it went. */
@Composable
private fun scanText(scan: PortScanState): String {
    val status = when (scan.status) {
        ScanStatus.Cancelled -> R.plurals.ports_status_cancelled
        ScanStatus.Finished -> R.plurals.ports_status_finished
        else -> R.plurals.ports_status_running
    }
    return pluralStringResource(status, scan.total, scan.scanned, scan.total) + " " +
        stringResource(R.string.ports_summary, scan.open.size, scan.closed, scan.silent)
}

/** A port number for display, marked when it is a UDP port: "53" or "53/udp". */
@Composable
private fun portLabel(port: Int, protocol: Protocol): String =
    if (protocol == Protocol.Udp) stringResource(R.string.lan_port_udp, port) else port.toString()

/** A device that has every port open is a trap, or broken. The port scanner can list them all. */
private const val MAX_ROWS = 50
