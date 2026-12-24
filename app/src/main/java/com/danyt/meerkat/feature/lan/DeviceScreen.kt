package com.danyt.meerkat.feature.lan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.links.HostRow
import com.danyt.meerkat.core.links.PortRow
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.actionText
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.links.portLink
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.PortState
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalNetworkRequest
import com.danyt.meerkat.core.ssh.SSH_PORT

/** One device from the scan: what is known about it, and what can be done with it. */
@Composable
fun DeviceScreen(
    viewModel: DeviceViewModel,
    onBack: () -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val device by viewModel.device.collectAsStateWithLifecycle()
    val makers by viewModel.makers.collectAsStateWithLifecycle()
    val maker = device?.mac?.let { makers?.of(it) }
    val woken by viewModel.woken.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingMac by remember { mutableStateOf<String?>(null) }
    val askLocalAccess = rememberLocalNetworkRequest { granted ->
        pendingMac?.let { if (granted) viewModel.wake(it) }
        pendingMac = null
    }
    // Wake-on-LAN needs the MAC address, which the scan learns only now and then (from NetBIOS).
    val wake = device?.mac?.takeIf { !viewModel.isOwnDevice && viewModel.canWake }?.let { mac ->
        {
            if (hasLocalNetworkAccess(context)) {
                viewModel.wake(mac)
            } else {
                pendingMac = mac
                askLocalAccess()
            }
        }
    }
    DeviceContent(viewModel.address, device, viewModel.isOwnDevice, onBack, onOpenLink, maker, wake, woken)
}

@Composable
private fun DeviceContent(
    address: String,
    device: Device?,
    isOwnDevice: Boolean,
    onBack: () -> Unit,
    onOpenLink: (ToolLink) -> Unit,
    maker: String? = null,
    onWake: (() -> Unit)? = null,
    woken: Boolean? = null,
) {
    val copy = rememberCopyText()
    val portLinks = device?.let { found ->
        found.ports.associateWith { portLink(found.address, it.port, it.protocol) }
    }.orEmpty()
    AppScaffold(
        title = address,
        onTitleClick = onBack,
        actions = {
            if (!isOwnDevice) {
                // Where the scan found it, or else where it usually is: the scan does not look at every port.
                val ssh = portLinks.values.firstOrNull { it is ToolLink.Ssh } ?: ToolLink.Ssh(address, SSH_PORT)
                IconButton(AppIcons.Terminal, ssh.actionText(), { onOpenLink(ssh) })
            }
        },
    ) {
        if (device == null) {
            item {
                Note(stringResource(R.string.device_gone), Modifier.padding(horizontal = 16.dp).padding(bottom = 22.dp))
            }
        } else {
            item {
                GroupedSection(header = stringResource(R.string.device_details)) {
                    val ip = device.address.toString()
                    // A port scan has its own button below.
                    val links = hostLinks(ip).filterNot { it is ToolLink.Ports }
                    HostRow(stringResource(R.string.device_address), links, onOpenLink, value = ip, copyText = ip)
                    device.hostname?.let {
                        GroupedRow(stringResource(R.string.device_name), value = it, onLongClick = { copy(it) })
                    }
                    device.mac?.let {
                        GroupedRow(stringResource(R.string.device_mac), value = it, onLongClick = { copy(it) })
                    }
                    maker?.let { GroupedRow(stringResource(R.string.maker_registered_to), subtitle = it) }
                    device.latencyMillis?.let {
                        GroupedRow(stringResource(R.string.device_latency), value = latencyText(it))
                    }
                }
            }
            item {
                GroupedSection(
                    header = stringResource(R.string.device_open_ports),
                    footer = stringResource(R.string.device_open_ports_footer),
                ) {
                    if (device.ports.isEmpty()) {
                        GroupedRow(stringResource(R.string.device_no_open_ports))
                    }
                    device.ports.forEach { port ->
                        PortRow(
                            title = portLabel(port.port, port.protocol),
                            service = serviceName(port.port, port.protocol),
                            link = portLinks[port],
                            onOpen = onOpenLink,
                        )
                    }
                }
            }
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Ipv4.parse(address)?.let { host ->
                    PrimaryButton(
                        text = stringResource(R.string.device_port_scan),
                        onClick = { onOpenLink(ToolLink.Ports(host)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (onWake != null) {
                    SecondaryButton(stringResource(R.string.device_wake), onWake, Modifier.fillMaxWidth())
                    woken?.let { sent ->
                        Note(stringResource(if (sent) R.string.device_wake_sent else R.string.device_wake_failed))
                    }
                }
            }
        }
    }
}

/** A round-trip time for display. Anything under a millisecond is shown as "<1 ms". */
@Composable
internal fun latencyText(millis: Long): String =
    if (millis < 1) stringResource(R.string.lan_latency_under_one) else stringResource(R.string.lan_latency, millis)

/** A port number for display, marked when it is a UDP port: "53" or "53/udp". */
@Composable
internal fun portLabel(port: Int, protocol: Protocol): String =
    if (protocol == Protocol.Udp) stringResource(R.string.lan_port_udp, port) else port.toString()

@Preview
@Composable
private fun DeviceScreenPreview() {
    val device = Device(
        address = Ipv4.parse("192.168.1.20")!!,
        hostname = "nas.local",
        mac = "00:11:32:AA:BB:CC",
        latencyMillis = 3,
        ports = listOf(PortResult(22, Protocol.Tcp, PortState.Open), PortResult(5353, Protocol.Udp, PortState.Open)),
    )
    AppTheme { DeviceContent("192.168.1.20", device, isOwnDevice = false, onBack = {}, onOpenLink = {}) }
}
