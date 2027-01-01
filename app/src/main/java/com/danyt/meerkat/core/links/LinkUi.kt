package com.danyt.meerkat.core.links

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HeaderButton
import com.danyt.meerkat.core.design.Menu
import com.danyt.meerkat.core.design.MenuHeading
import com.danyt.meerkat.core.design.MenuItem
import com.danyt.meerkat.core.design.SheetAction
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol

/** The name of the tool a link leads to. */
@get:StringRes
val ToolLink.title: Int
    get() = when (this) {
        is ToolLink.Lan -> R.string.feature_lan_title
        is ToolLink.Ports -> R.string.feature_ports_title
        is ToolLink.Ping -> R.string.tool_ping_title
        is ToolLink.Traceroute -> R.string.tool_traceroute_title
        is ToolLink.Dns -> R.string.tool_dns_title
        is ToolLink.Whois -> R.string.tool_whois_title
        is ToolLink.Ssh -> R.string.feature_ssh_title
        is ToolLink.Telnet -> R.string.tool_telnet_title
        is ToolLink.Netcat -> R.string.tool_netcat_title
        is ToolLink.Web -> R.string.link_browser
    }

/** The icon of the tool a link leads to. */
val ToolLink.icon: ImageVector
    get() = when (this) {
        is ToolLink.Lan -> AppIcons.Lan
        is ToolLink.Ports -> AppIcons.Ports
        is ToolLink.Ping -> AppIcons.Ping
        is ToolLink.Traceroute -> AppIcons.Route
        is ToolLink.Dns -> AppIcons.Dns
        is ToolLink.Web -> AppIcons.Outside
        is ToolLink.Whois -> AppIcons.IdCard
        is ToolLink.Ssh, is ToolLink.Telnet -> AppIcons.Terminal
        is ToolLink.Netcat -> AppIcons.Plug
    }

/** What the tool can tell or do for the host, in a few words. */
@get:StringRes
val ToolLink.hint: Int
    get() = when (this) {
        is ToolLink.Lan -> R.string.link_hint_lan
        is ToolLink.Ports -> R.string.link_hint_ports
        is ToolLink.Ping -> R.string.link_hint_ping
        is ToolLink.Traceroute -> R.string.link_hint_traceroute
        is ToolLink.Dns -> if (server == null) R.string.link_hint_dns else R.string.link_hint_dns_server
        is ToolLink.Whois -> R.string.link_hint_whois
        is ToolLink.Ssh -> R.string.link_hint_ssh
        is ToolLink.Telnet -> R.string.link_hint_telnet
        is ToolLink.Netcat -> R.string.link_hint_netcat
        is ToolLink.Web -> R.string.link_hint_web
    }

/** What a button for this link says, such as "Open SSH". */
@Composable
fun ToolLink.actionText(): String = when (this) {
    is ToolLink.Web -> stringResource(R.string.link_open_browser)
    else -> stringResource(R.string.link_open, stringResource(title))
}

/**
 * A row that names a host. A tap offers the tools that can go on with it, a long press copies [copyText]. Without
 * [links] it can only be copied.
 */
@Composable
fun HostRow(
    title: String,
    links: List<ToolLink>,
    onOpen: (ToolLink) -> Unit,
    subtitle: String? = null,
    value: String? = null,
    copyText: String = title,
) {
    var choosing by remember { mutableStateOf(false) }
    val copy = rememberCopyText()
    val linked = links.isNotEmpty()
    Box {
        GroupedRow(
            title = title,
            subtitle = subtitle,
            value = value,
            onClick = { choosing = true }.takeIf { linked },
            onLongClick = { copy(copyText) },
            clickLabel = stringResource(R.string.link_show),
            longClickLabel = stringResource(R.string.link_copy),
            trailing = if (linked) {
                {
                    Icon(
                        imageVector = AppIcons.ChevronDown,
                        contentDescription = null,
                        tint = AppTheme.colors.tertiaryLabel,
                        modifier = Modifier.size(15.dp),
                    )
                }
            } else {
                null
            },
        )
        LinkMenu(choosing, links, onOpen, onDismiss = { choosing = false }, onCopy = { copy(copyText) })
    }
}

/**
 * A DNS server that a scan has found, which can be put into the user's list.
 *
 * @property isSaved whether it is in there.
 * @property onToggle puts it in, or takes it out again.
 */
@Immutable
class FoundDnsServer(val isSaved: Boolean, val onToggle: () -> Unit) {
    val icon: ImageVector get() = if (isSaved) AppIcons.ServerSaved else AppIcons.ServerAdd

    /** What a button for that says. */
    @get:StringRes
    val action: Int get() = if (isSaved) R.string.dns_server_remove else R.string.dns_server_save
}

/** What can be done with an open port, as buttons on a sheet: the tools that [links] lead to, and to save [dns]. */
@Composable
fun linkActions(links: List<ToolLink>, dns: FoundDnsServer?, onOpen: (ToolLink) -> Unit): List<SheetAction> =
    links.map { link -> SheetAction(link.actionText(), link.icon) { onOpen(link) } } +
        listOfNotNull(dns?.let { SheetAction(stringResource(it.action), it.icon, key = "dns", onClick = it.onToggle) })

/**
 * A row for an open port, with a button for the tool that fits it best, where there is one. Holding the row offers all
 * that can be done with the port.
 *
 * @param links the tools for it, the best one first; see [portLinks].
 * @param copyText what is copied, such as "192.168.1.10:22".
 * @param onClick shows more about the port. Without it the whole row is the button for the tool.
 * @param icon shows what is usually behind the port; see [portIcon].
 * @param dns the DNS server that answers there, if it is one.
 */
@Composable
fun PortRow(
    title: String,
    service: String?,
    links: List<ToolLink>,
    copyText: String,
    onOpen: (ToolLink) -> Unit,
    onClick: (() -> Unit)? = null,
    dns: FoundDnsServer? = null,
    icon: ImageVector? = null,
) {
    val best = links.firstOrNull()
    val action = best?.actionText()
    var choosing by remember { mutableStateOf(false) }
    val copy = rememberCopyText()
    Box {
        GroupedRow(
            title = title,
            titleNote = service,
            icon = icon,
            softIcon = true,
            onClick = onClick ?: best?.let { { onOpen(it) } },
            onLongClick = { choosing = true },
            clickLabel = action.takeIf { onClick == null },
            longClickLabel = stringResource(R.string.link_show),
            chevron = onClick != null,
            // Only the tool's name: there can be many of these below each other.
            trailing = best?.let {
                {
                    val tool = stringResource(it.title)
                    if (onClick != null) {
                        HeaderButton(tool, clickLabel = action) { onOpen(it) }
                    } else {
                        Text(tool, style = AppTheme.typography.subhead, color = AppTheme.colors.accent, maxLines = 1)
                    }
                }
            },
        )
        LinkMenu(choosing, links, onOpen, onDismiss = { choosing = false }, onCopy = { copy(copyText) }, dns)
    }
}

/** Rows for the tools that [links] lead to, each with a word on what it is good for, and one that saves [dns]. */
@Composable
fun LinkRows(links: List<ToolLink>, onOpen: (ToolLink) -> Unit, dns: FoundDnsServer? = null) {
    links.forEach { link ->
        GroupedRow(
            title = stringResource(link.title),
            subtitle = stringResource(link.hint),
            icon = link.icon,
            chevron = true,
            onClick = { onOpen(link) },
        )
    }
    if (dns != null) {
        GroupedRow(
            title = stringResource(dns.action),
            subtitle = stringResource(
                if (dns.isSaved) R.string.dns_server_saved_hint else R.string.dns_server_save_hint,
            ),
            icon = dns.icon,
            onClick = dns.onToggle,
        )
    }
}

/**
 * A small button for the header of a result, offering the tools that can go on with its host, and to save [dns], when
 * it is one. Gone when there is nothing to offer.
 */
@Composable
fun OpenInButton(links: List<ToolLink>, onOpen: (ToolLink) -> Unit, dns: FoundDnsServer? = null) {
    if (links.isEmpty() && dns == null) return
    var choosing by remember { mutableStateOf(false) }
    Box {
        HeaderButton(stringResource(R.string.link_open_in), onClick = { choosing = true })
        LinkMenu(choosing, links, onOpen, onDismiss = { choosing = false }, dns = dns)
    }
}

/**
 * The menu for something that was found: to copy it with [onCopy], where that makes sense, then the tools that [links]
 * lead to, and at last to save [dns], when it is a DNS server.
 *
 * @param onOpenPage opens the page of a host in the browser, where it can have one.
 * @param heading what it says above the tools.
 * @param atStart see [Menu].
 */
@Composable
internal fun LinkMenu(
    expanded: Boolean,
    links: List<ToolLink>,
    onOpen: (ToolLink) -> Unit,
    onDismiss: () -> Unit,
    onCopy: (() -> Unit)? = null,
    dns: FoundDnsServer? = null,
    onOpenPage: (() -> Unit)? = null,
    @StringRes heading: Int = R.string.link_open_in_section,
    atStart: Boolean = false,
) {
    @Composable
    fun item(text: String, icon: ImageVector, action: () -> Unit) = MenuItem(
        text = text,
        icon = icon,
        onClick = {
            onDismiss()
            action()
        },
    )
    Menu(expanded, onDismiss, atStart = atStart) {
        if (onCopy != null) item(stringResource(R.string.action_copy), AppIcons.Copy, onCopy)
        if (onOpenPage != null) item(stringResource(R.string.link_open_browser), AppIcons.Outside, onOpenPage)
        if ((onCopy != null || onOpenPage != null) && links.isNotEmpty()) MenuHeading(stringResource(heading))
        links.forEach { link -> item(stringResource(link.title), link.icon) { onOpen(link) } }
        if (dns != null) item(stringResource(dns.action), dns.icon, dns.onToggle)
    }
}

@Preview
@Composable
private fun LinkRowsPreview() {
    val host = Ipv4.parse("192.168.1.20")!!
    AppTheme {
        Column(Modifier.background(AppTheme.colors.background).padding(vertical = 16.dp)) {
            GroupedSection(header = "nas.lan", headerAction = { OpenInButton(hostLinks("nas.lan"), onOpen = {}) }) {
                HostRow("Address", hostLinks("192.168.1.20"), onOpen = {}, value = "192.168.1.20")
                HostRow("v=spf1 -all", links = emptyList(), onOpen = {}, subtitle = "TXT")
            }
            GroupedSection(header = "Open ports") {
                PortRow("22", "SSH", portLinks(host, 22, Protocol.Tcp), "192.168.1.20:22", onOpen = {})
                PortRow("993", "IMAPS", portLinks(host, 993, Protocol.Tcp), "192.168.1.20:993", onOpen = {})
                PortRow("8080", "HTTP", portLinks(host, 8080, Protocol.Tcp), "192.168.1.20:8080", {}, onClick = {})
            }
            GroupedSection(header = "Open in") {
                LinkRows(hostLinks("192.168.1.20"), onOpen = {}, FoundDnsServer(isSaved = false, onToggle = {}))
            }
        }
    }
}
