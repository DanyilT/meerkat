package com.danyt.meerkat.core.links

import com.danyt.meerkat.core.net.DNS_PORT
import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.TelnetSession
import com.danyt.meerkat.core.net.isEveryone
import com.danyt.meerkat.core.net.isLocalName
import com.danyt.meerkat.core.net.isOnLocalNetwork
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.net.usesTls
import com.danyt.meerkat.core.net.webPageAt
import com.danyt.meerkat.core.ssh.SSH_PORT
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * A way from a result to a tool that can go on with it, with that tool's fields filled in. Following a link starts
 * nothing: that is up to the user, in the tool.
 *
 * Tools do not know each other. A screen offers links from here, and the app opens the tool they lead to.
 */
sealed interface ToolLink {
    /** The port scanner, which only takes IPv4 addresses. */
    data class Ports(val host: Ipv4) : ToolLink
    data class Ping(val host: String) : ToolLink
    data class Traceroute(val host: String) : ToolLink

    /** A DNS lookup of [name], which can be an address too, or a question for the DNS server at [server]. */
    data class Dns(val name: String = "", val server: String? = null) : ToolLink
    data class Whois(val query: String) : ToolLink
    data class Ssh(val host: String, val port: Int) : ToolLink
    data class Telnet(val host: String, val port: Int) : ToolLink
    data class Netcat(val host: String, val port: Int, val protocol: Protocol) : ToolLink

    /** A page for the device's browser. The only link that leaves the app, and that loads something at once. */
    data class Web(val url: String) : ToolLink
}

/**
 * The tools that can go on with [host], a name or an address, in the order they are offered. What cannot be done with
 * a name is offered for its [address], where that is known.
 *
 * Names come from other devices and servers. What is not a proper one gets no links.
 */
fun hostLinks(host: String, address: String? = null): List<ToolLink> {
    val links = linksOf(host) + address?.let(::linksOf).orEmpty()
    return listOfNotNull(
        links.firstOf<ToolLink.Ports>(),
        links.firstOf<ToolLink.Ping>(),
        links.firstOf<ToolLink.Traceroute>(),
        links.firstOf<ToolLink.Dns>(),
        links.firstOf<ToolLink.Whois>(),
    )
}

/**
 * The tools that can go on with [text] as it stands in a terminal: an address, a name with a dot in it, either of them
 * with a port or a prefix behind it, or a web address. None for anything else, as most words name no host.
 */
fun textLinks(text: String): List<ToolLink> {
    val word = text.trim()
    if (word.isEmpty() || word.any { it.isWhitespace() }) return emptyList()
    val web = WebAddress.matchEntire(word)
    val host = web?.groupValues?.get(1) ?: word.substringBefore('/')
    val bare = when {
        // An IPv6 address with a port behind it.
        host.startsWith("[") -> host.substring(1).substringBefore(']')
        else -> BeforePort.find(host)?.value ?: host
    }
    val named = parseNumericAddress(bare.substringBefore('%')) != null || '.' in bare.trimEnd('.')
    return listOfNotNull(web?.let { ToolLink.Web(word) }) + if (named) hostLinks(bare) else emptyList()
}

/**
 * The tools that can go on with [text] that was typed or pasted into a search field: all that [textLinks] knows, and
 * the number of a network, such as "AS64500", which only the registries can tell something about.
 */
fun typedLinks(text: String): List<ToolLink> {
    val word = text.trim()
    return if (NetworkNumber.matches(word)) listOf(ToolLink.Whois(word)) else textLinks(word)
}

private val NetworkNumber = Regex("AS\\d{1,10}", RegexOption.IGNORE_CASE)

private val WebAddress = Regex("https?://([^/?#\\s]+)[^\\s]*", RegexOption.IGNORE_CASE)

/** Everything before a port, when there is only one colon. */
private val BeforePort = Regex("^[^:]+(?=:\\d+$)")

private inline fun <reified T : ToolLink> List<ToolLink>.firstOf(): T? = filterIsInstance<T>().firstOrNull()

private fun linksOf(text: String): List<ToolLink> {
    val host = text.trim().removeSuffix(".")
    val address = parseNumericAddress(host.substringBefore('%'))
    return when {
        address != null -> addressLinks(host, address)
        isHostName(host) -> nameLinks(host)
        else -> emptyList()
    }
}

private fun addressLinks(host: String, address: InetAddress): List<ToolLink> {
    if (address.isAnyLocalAddress || address.isEveryone()) return emptyList()
    // Only such an address needs the name of the network it is on, as in "fe80::1%wlan0", and is no use without it.
    val needsZone = address is Inet6Address && address.isLinkLocalAddress
    if (needsZone != ('%' in host)) return emptyList()
    return listOfNotNull(
        (address as? Inet4Address)?.let { ToolLink.Ports(Ipv4.of(it.address)) },
        ToolLink.Ping(host),
        ToolLink.Traceroute(host),
        ToolLink.Dns(host).takeIf { !address.isLinkLocalAddress && !address.isLoopbackAddress },
        ToolLink.Whois(host).takeIf { !address.isOnLocalNetwork() && !address.isLoopbackAddress },
    )
}

private fun nameLinks(name: String): List<ToolLink> {
    // Names such as "_sip._tcp.example.com" stand for a service or a setting. They have no address.
    val hasAddress = name.split('.').none { it.startsWith('_') }
    return listOfNotNull(
        ToolLink.Ping(name).takeIf { hasAddress },
        ToolLink.Traceroute(name).takeIf { hasAddress },
        // The devices themselves answer for names with this ending, not a DNS server.
        ToolLink.Dns(name).takeIf { !name.endsWith(".local", ignoreCase = true) },
        // The registries only know what was registered, "example.com", and not what is below it.
        ToolLink.Whois(name).takeIf { name.count { it == '.' } == 1 && !isLocalName(name) },
    )
}

/** Whether [text] can be a host name, in any script. */
private fun isHostName(text: String): Boolean {
    val labels = text.split('.')
    return text.length <= MAX_NAME && labels.all(::isLabel) &&
        // Android would read something like "1.2.3" as an address.
        !labels.last().all(Char::isDigit)
}

private fun isLabel(text: String) = text.length in 1..MAX_LABEL && !text.startsWith('-') && !text.endsWith('-') &&
    text.all { it.isLetterOrDigit() || it == '-' || it == '_' }

/** The tools that can go on with the [value] of a DNS record of this [type]. None when it names no host. */
fun recordLinks(type: DnsType?, value: String): List<ToolLink> = when (type) {
    DnsType.A, DnsType.AAAA, DnsType.CNAME, DnsType.NS, DnsType.PTR -> hostLinks(value)
    // "10 mail.example.com": a priority comes first.
    DnsType.MX -> hostLinks(value.split(' ', limit = 2).last())
    // "0 5 5060 sip.example.com": a priority, a weight, and a port.
    DnsType.SRV -> hostLinks(value.split(' ', limit = 4).last())
    DnsType.TXT, DnsType.SOA, DnsType.CAA, null -> emptyList()
}

/**
 * The tool that fits an open [port] of [host], or null when none does. Like the names of services, it goes by the
 * port's number alone.
 */
fun portLink(host: Ipv4, port: Int, protocol: Protocol): ToolLink? {
    val address = host.toString()
    return when {
        port == DNS_PORT -> ToolLink.Dns(server = address)
        protocol == Protocol.Udp -> ToolLink.Netcat(address, port, protocol)
        port in SshPorts -> ToolLink.Ssh(address, port)
        port == TelnetSession.DEFAULT_PORT -> ToolLink.Telnet(address, port)
        else -> webPageAt(address, port)?.let(ToolLink::Web)
            // Typed text means nothing to a port that expects encryption.
            ?: ToolLink.Netcat(address, port, protocol).takeIf { !usesTls(port) }
    }
}

/**
 * All the tools that can go on with an open [port] of [host], the one that fits best first; see [portLink]. Netcat
 * shows what a service says by itself, and what it answers to typed text.
 */
fun portLinks(host: Ipv4, port: Int, protocol: Protocol): List<ToolLink> {
    val best = portLink(host, port, protocol) ?: return emptyList()
    val talksText = best is ToolLink.Web || best is ToolLink.Ssh || best is ToolLink.Telnet
    val raw = ToolLink.Netcat(host.toString(), port, protocol).takeIf { talksText && !usesTls(port) }
    return listOfNotNull(best, raw)
}

private val SshPorts = setOf(SSH_PORT, 2222)

private const val MAX_NAME = 253
private const val MAX_LABEL = 63
