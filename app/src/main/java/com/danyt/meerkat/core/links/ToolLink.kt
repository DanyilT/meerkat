package com.danyt.meerkat.core.links

import com.danyt.meerkat.core.net.DNS_PORT
import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.TargetResult
import com.danyt.meerkat.core.net.TelnetSession
import com.danyt.meerkat.core.net.isEveryone
import com.danyt.meerkat.core.net.isLocalName
import com.danyt.meerkat.core.net.isOnLocalNetwork
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.net.parseTarget
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.net.usesTls
import com.danyt.meerkat.core.net.webPageAt
import com.danyt.meerkat.core.ssh.SSH_PORT
import java.math.BigInteger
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
    /** The LAN scanner with [target], a network or a range of addresses. */
    data class Lan(val target: String) : ToolLink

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
    val isWeb = WebAddress.matches(word)
    val host = bareHost(word)
    val named = isAddress(host) || '.' in host.trimEnd('.')
    return listOfNotNull(ToolLink.Web(word).takeIf { isWeb }) + if (named) hostLinks(host) else emptyList()
}

/**
 * What can be done with a word in the text of a terminal, next to copying it.
 *
 * @property page what the browser opens for it, or null when there is no such page.
 * @property tools the tools that can go on with it. None for a web address, which is a page and not a host.
 */
data class WordUse(val page: ToolLink.Web?, val tools: List<ToolLink>)

/**
 * What can be done with [text] that was selected in a terminal, or null when there is nothing but to copy it. That is
 * anything that could name a host, a network or a range of addresses, and a web address.
 */
fun selectedUse(text: String): WordUse? {
    val whole = text.trim()
    if (WebAddress.matches(whole)) return WordUse(ToolLink.Web(whole), emptyList())
    val word = target(whole)
    val lan = ToolLink.Lan(word).takeIf { canBeScanned(word) }
    val links = if (MacAddress.matches(word)) emptyList() else textLinks(word)
    val tools = when {
        // "192.168.1.10-20"
        lan != null && '/' !in word -> emptyList()
        // The registries know whose it is. No device has the address that stands for all of it.
        isNetwork(word) -> links.filterIsInstance<ToolLink.Whois>()
        else -> links
    }
    val page = pageOf(word).takeIf { tools.any { it is ToolLink.Ping } }
    return WordUse(page, listOfNotNull(lan) + tools).takeIf { it.page != null || it.tools.isNotEmpty() }
}

/** [text] as a target of a scan is written: without blanks around the dash of a range, and with a short mask. */
private fun target(text: String): String {
    RangeOfAddresses.matchEntire(text)?.destructured?.let { (from, to) -> return "$from-$to" }
    val mask = Ipv4.parse(text.substringAfter('/', ""))?.bits ?: return text
    val prefix = mask.inv().countLeadingZeroBits()
    return if (mask.countOneBits() == prefix) text.substringBefore('/') + "/$prefix" else text
}

/** Whether [word] is a network or a range of devices. Not one of addresses that mean everyone, or nobody. */
private fun canBeScanned(word: String): Boolean {
    val range = (parseTarget(word) as? TargetResult.Valid)?.range ?: return false
    return range.size > 1 && listOf(range.first, range.last).all { it.bits shr 24 in 1u..223u }
}

/** Whether [word] is a whole network, such as "192.168.1.0/24", and not a device in one, such as "192.168.1.23/24". */
private fun isNetwork(word: String): Boolean {
    val address = parseNumericAddress(word.substringBefore('/'))?.address ?: return false
    val prefix = word.substringAfter('/', "").toIntOrNull() ?: return false
    val free = address.size * Byte.SIZE_BITS - prefix
    val lowest = BigInteger(1, address).lowestSetBit
    return free > 0 && (lowest < 0 || lowest >= free)
}

/**
 * The same for [text] that was only tapped, or null when that is not about a device, a network, or a domain.
 *
 * It looks closer than [selectedUse]: a tap is also how one begins to type, and files, packages, and settings have dots
 * in their names as well.
 */
fun tappedUse(text: String): WordUse? {
    val host = bareHost(text)
    return selectedUse(text)?.takeIf { use ->
        use.tools.isEmpty() || use.tools.first() is ToolLink.Lan || isAddress(host) || isDomain(host)
    }
}

/** The page to expect for [word], a host that can have a port or a path behind it. Null for a whole network. */
private fun pageOf(word: String): ToolLink.Web? {
    val host = bareHost(word).removeSuffix(".")
    val path = word.substringAfter('/', "")
    val isNumeric = isAddress(host)
    // "10.0.0.0/24" and "10.0.0.0/255.255.255.0".
    val isNetwork = isNumeric && path.isNotEmpty() && (path.all(Char::isDigit) || isAddress(path))
    // A browser cannot be told which network an address counts on.
    if (isNetwork || '%' in host) return null
    val isIpv6 = ':' in host
    val name = if (isIpv6) "[$host]" else host
    // The last part of an IPv6 address looks like a port, unless there are brackets.
    val behind = if (isIpv6 && !word.startsWith("[")) null else PortBehind.find(word.substringBefore('/'))
    val port = behind?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
    // A port of something else than a page says nothing about the page that may be there.
    val onPort = port?.let { at ->
        webPageAt(name, at) ?: "http://$name:$at/".takeIf { serviceName(at, Protocol.Tcp) == null && !usesTls(at) }
    }
    // Routers and printers mostly have no certificate, and every other site has one.
    val scheme = if (isNumeric || isLocalName(host)) "http" else "https"
    return ToolLink.Web((onPort ?: "$scheme://$name/") + path)
}

/** The host in [word], without a port, a prefix, or the rest of a web address around it. */
private fun bareHost(word: String): String {
    val host = WebAddress.matchEntire(word)?.groupValues?.get(1) ?: word.substringBefore('/')
    return when {
        // An IPv6 address with a port behind it.
        host.startsWith("[") -> host.substring(1).substringBefore(']')
        else -> BeforePort.find(host)?.value ?: host
    }
}

private fun isAddress(host: String) = parseNumericAddress(host.substringBefore('%')) != null

/** Whether [name] can be that of a host in a network or on the internet, and is not likely to be something else. */
private fun isDomain(name: String): Boolean {
    val labels = name.removeSuffix(".").lowercase().split('.')
    val ending = labels.last()
    return when {
        labels.size < 2 -> false
        ending in FileEndings && !(labels.size > 2 && labels.first() == "www") -> false
        // "build.sh" is a file, and "get.example.sh" is a host.
        labels.size == 2 && ending in ShortFileEndings -> false
        // The other way round, as in "com.example.app" and "ro.build.id".
        labels.size > 2 && ending !in OwnerEndings && labels.first() in OwnerEndings + SettingStarts -> false
        ending in TopLevelDomains || isLocalName(name) -> true
        // An ending in another script, or the way that is written for DNS.
        else -> ending.startsWith("xn--") || ending.any { it > '\u007F' }
    }
}

/** Endings of files that are also those of domains, but of few. */
private val FileEndings = setOf("java", "md", "mov", "pub", "py", "so", "target", "zip")

/** Those that many domains have, too. */
private val ShortFileEndings = setOf("app", "cc", "ps", "rs", "sh")

/** What the names of packages begin with, as they are a domain the other way round. */
private val OwnerEndings = setOf("com", "org", "net", "io")

/** What other packages and the settings of Android begin with. */
private val SettingStarts = setOf("android", "androidx", "java", "ro", "sys", "persist")

/** A MAC address the way Cisco writes it, which could be the name of a host otherwise. */
private val MacAddress = Regex("[0-9a-f]{4}(\\.[0-9a-f]{4}){2}", RegexOption.IGNORE_CASE)

/**
 * The tools that can go on with [text] that was typed or pasted into a search field: all that [textLinks] knows, and
 * the number of a network, such as "AS64500", which only the registries can tell something about.
 */
fun typedLinks(text: String): List<ToolLink> {
    val word = text.trim()
    return if (NetworkNumber.matches(word)) listOf(ToolLink.Whois(word)) else textLinks(word)
}

private val NetworkNumber = Regex("AS\\d{1,10}", RegexOption.IGNORE_CASE)

/** With blanks, as the registries print it, or without. */
private val RangeOfAddresses = Regex("(\\d{1,3}(?:\\.\\d{1,3}){3})\\s*-\\s*(\\d{1,3}(?:\\.\\d{1,3}){3})")

private val WebAddress = Regex("https?://([^/?#\\s]+)[^\\s]*", RegexOption.IGNORE_CASE)

/** Everything before a port, when there is only one colon. */
private val BeforePort = Regex("^[^:]+(?=:\\d+$)")

/** The port at the end of "nas.lan:8080" and "[2001:db8::1]:443". */
private val PortBehind = Regex(":(\\d{1,5})$")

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
private const val MAX_PORT = 65_535
