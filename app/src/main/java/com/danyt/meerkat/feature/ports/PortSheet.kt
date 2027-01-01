package com.danyt.meerkat.feature.ports

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.DetailSheet
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.SheetNeighbors
import com.danyt.meerkat.core.help.portNote
import com.danyt.meerkat.core.links.FoundDnsServer
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.icon
import com.danyt.meerkat.core.links.linkActions
import com.danyt.meerkat.core.links.portLinks
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.serviceGroup
import com.danyt.meerkat.core.net.serviceName

/** One open port of [host]: what is usually behind it, what to look out for, and the tools that can go on with it. */
@Composable
internal fun PortSheet(
    host: Ipv4,
    result: PortResult,
    neighbors: SheetNeighbors?,
    dns: FoundDnsServer?,
    onOpen: (ToolLink) -> Unit,
    onDismiss: () -> Unit,
) {
    val port = result.port
    val links = remember(host, result) { portLinks(host, port, result.protocol) }
    DetailSheet(
        about = port,
        title = serviceName(port, result.protocol) ?: stringResource(R.string.ports_unknown_service),
        icon = serviceGroup(port, result.protocol)?.icon ?: AppIcons.Ports,
        onDismiss = onDismiss,
        neighbors = neighbors,
        subtitle = host.toString(),
        figures = listOfNotNull(
            stringResource(R.string.ports_column_port) to port.toString(),
            stringResource(R.string.ports_protocol) to stringResource(result.protocol.label),
            result.latencyMillis?.let { stringResource(R.string.device_latency) to latencyText(it) },
        ),
        actions = linkActions(links, dns, onOpen),
    ) {
        GroupedSection(
            header = stringResource(R.string.ports_usual),
            footer = stringResource(R.string.ports_usual_footer),
        ) {
            Text(
                text = stringResource(portNote(port, result.protocol)),
                style = AppTheme.typography.body,
                color = AppTheme.colors.label,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/** The name shown for each protocol. */
internal val Protocol.label: Int
    get() = when (this) {
        Protocol.Tcp -> R.string.ports_tcp
        Protocol.Udp -> R.string.ports_udp
    }

@Composable
private fun latencyText(millis: Long): String =
    if (millis < 1) stringResource(R.string.lan_latency_under_one) else stringResource(R.string.lan_latency, millis)
