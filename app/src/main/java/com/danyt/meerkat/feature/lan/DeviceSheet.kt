package com.danyt.meerkat.feature.lan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.DetailSheet
import com.danyt.meerkat.core.design.FactSection
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.SheetAction
import com.danyt.meerkat.core.design.SheetNeighbors
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.links.FoundDnsServer
import com.danyt.meerkat.core.links.LinkRows
import com.danyt.meerkat.core.links.PortRow
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.guess
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.links.icon
import com.danyt.meerkat.core.links.linkActions
import com.danyt.meerkat.core.links.portLinks
import com.danyt.meerkat.core.net.DNS_PORT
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
 * @param neighbors the ways to those next to it in the list.
 * @param isMe whether it is the device the app runs on, and [isGateway] whether it leads out of the network.
 * @param maker who registered its MAC address, from the downloaded list.
 * @param portScan the port scan of this device that runs or ran last, or null.
 * @param onWake sends it a Wake-on-LAN packet, or null where that is not possible.
 * @param woken whether that packet went out, or null when none was sent.
 * @param dns whether the user has saved its DNS server, or null when it has none.
 * @param onOpen opens another tool with this device filled in.
 * @param questions windows that belong to the sheet. They have to be in it to lie above it, also when it is another one
 *   because the device was turned.
 */
@Composable
internal fun DeviceSheet(
    device: Device,
    neighbors: SheetNeighbors?,
    kind: DeviceKind,
    isMe: Boolean,
    isGateway: Boolean,
    maker: String?,
    portScan: PortScanState?,
    onScanPorts: () -> Unit,
    onCancelScan: () -> Unit,
    onWake: (() -> Unit)?,
    woken: Boolean?,
    dns: FoundDnsServer?,
    onOpen: (ToolLink) -> Unit,
    onDismiss: () -> Unit,
    questions: @Composable () -> Unit,
) {
    val address = device.address.toString()
    val name = if (isMe) stringResource(R.string.lan_this_device) else device.hostname
    val ports = remember(device.ports, portScan?.open) { portsOf(device, portScan) }
    val links = remember(device.address, ports) {
        ports.associateWith { portLinks(device.address, it.port, it.protocol) }
    }
    val progress = portScan?.takeIf { it.status == ScanStatus.Running }?.let { it.scanned.toFloat() / it.total }
    DetailSheet(
        about = device.address,
        title = name ?: address,
        icon = kind.icon,
        onDismiss = onDismiss,
        neighbors = neighbors,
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
        actions = listOf(
            if (progress != null) {
                SheetAction(stringResource(R.string.action_stop), AppIcons.Stop, progress, SCAN, onCancelScan)
            } else {
                SheetAction(stringResource(R.string.device_scan_ports), AppIcons.Ports, null, SCAN, onScanPorts)
            },
        ) + linkActions(if (isMe) emptyList() else mainLinks(links.values.flatten()), dns, onOpen),
    ) {
        questions()
        GroupedSection(
            header = stringResource(R.string.device_open_ports),
            footer = portScan?.let { scanText(it) } ?: stringResource(R.string.device_open_ports_footer),
        ) {
            MovingRows(
                rows = ports.take(MAX_ROWS),
                rowKey = { it.port to it.protocol },
                empty = { GroupedRow(stringResource(R.string.device_no_open_ports)) },
            ) { port ->
                PortRow(
                    title = portLabel(port.port, port.protocol),
                    service = serviceName(port.port, port.protocol),
                    links = links[port].orEmpty(),
                    copyText = "$address:${port.port}",
                    onOpen = onOpen,
                    dns = dns.takeIf { port.port == DNS_PORT },
                )
            }
            UnfoldsWith((ports.size - MAX_ROWS).takeIf { it > 0 }) { more ->
                GroupedRow(
                    title = stringResource(R.string.device_more_ports, more),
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
            val hasSsh = links.values.flatten().any { it is ToolLink.Ssh }
            val ssh = ToolLink.Ssh(address, SSH_PORT).takeIf { !isMe && !hasSsh }
            LinkRows(hostLinks(address) + listOfNotNull(ssh), onOpen, dns)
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

/**
 * What one most likely wants from a device with these [links], for the buttons of its sheet: its page, and its command
 * line. Telnet only where there is no SSH.
 */
internal fun mainLinks(links: List<ToolLink>): List<ToolLink> = listOfNotNull(
    links.firstOrNull { it is ToolLink.Web },
    links.firstOrNull { it is ToolLink.Ssh } ?: links.firstOrNull { it is ToolLink.Telnet },
)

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

/** The button that scans the ports, and stops that. */
private const val SCAN = "scan"
