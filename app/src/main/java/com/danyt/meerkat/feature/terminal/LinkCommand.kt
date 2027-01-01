package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.shell.plainWord

/** The line that does in the terminal what [link] leads to in the rest of the app, or null where no command can. */
internal fun commandFor(link: ToolLink): String? = when (link) {
    is ToolLink.Lan -> listOf("scan", link.target)
    is ToolLink.Ports -> listOf("scan", "${link.host}")
    is ToolLink.Ping -> listOf("ping", link.host)
    is ToolLink.Traceroute -> listOf("traceroute", link.host)
    is ToolLink.Dns ->
        if (link.name.isEmpty()) null else listOfNotNull("dig", link.server?.let { "@$it" }, link.name)
    is ToolLink.Whois -> listOf("whois", link.query)
    is ToolLink.Ssh -> listOf("ssh", "-p", "${link.port}", link.host)
    is ToolLink.Telnet -> listOf("telnet", link.host, "${link.port}")
    is ToolLink.Netcat -> listOfNotNull("nc", "-u".takeIf { link.protocol == Protocol.Udp }, link.host, "${link.port}")
    is ToolLink.Web -> null
}?.joinToString(" ", transform = ::plainWord)
