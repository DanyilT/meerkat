package com.danyt.meerkat.core.net

import com.danyt.meerkat.core.settings.DnsServer
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.text.isHiddenControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The port that DNS servers answer on, over UDP and TCP alike. */
const val DNS_PORT = 53

/** Well-known servers that everyone may ask. They are offered next to the user's own ones. */
val PublicDnsServers = listOf(
    DnsServer("1.1.1.1", "Cloudflare"),
    DnsServer("8.8.8.8", "Google"),
    DnsServer("9.9.9.9", "Quad9"),
)

/**
 * The DNS servers that the user has saved, such as one at home that keeps out ads. They can be picked wherever a server
 * is asked for. Every screen has the same list.
 */
class DnsServers(private val settings: SettingsRepository, private val scope: CoroutineScope) {
    /** The saved ones, in the order in which they were added. */
    val saved: StateFlow<List<DnsServer>> = settings.state(scope) { it.dnsServers }

    /** Saves [server]. It takes the place of the one at [before], or of one that is there with the same address. */
    fun save(server: DnsServer, before: String? = null) = change { it.with(server, before) }

    fun remove(address: String) = change { it.without(address) }

    /** Saves [server], or takes it out of the list when it is in there. */
    fun toggle(server: DnsServer) =
        change { list -> if (list.holds(server.address)) list.without(server.address) else list.with(server) }

    private fun change(how: (List<DnsServer>) -> List<DnsServer>) {
        scope.launch { settings.changeDnsServers(how) }
    }
}

/** Whether one of them is at [address], also when that is written in another way. */
fun List<DnsServer>.holds(address: String): Boolean = any { it.isAt(address) }

/** These servers and the [PublicDnsServers], each of them once. The user's name for a public one counts. */
fun List<DnsServer>.withPublic(): List<DnsServer> = this + PublicDnsServers.filterNot { holds(it.address) }

/** This list with [server] in it; see [DnsServers.save]. */
fun List<DnsServer>.with(server: DnsServer, before: String? = null): List<DnsServer> {
    fun DnsServer.goes() = isAt(server.address) || before != null && isAt(before)
    val place = indexOfFirst { it.goes() }
    if (place < 0) return (this + server).takeLast(MAX_DNS_SERVERS)
    // Whoever adds an address that is there, and says nothing about a name, does not want to lose the one it has.
    val name = if (before == null) server.name.ifEmpty { this[place].name } else server.name
    val others = filterNot { it.goes() }
    return others.take(place) + server.copy(name = name) + others.drop(place)
}

fun List<DnsServer>.without(address: String): List<DnsServer> = filterNot { it.isAt(address) }

private fun DnsServer.isAt(other: String): Boolean {
    if (address.equals(other.trim(), ignoreCase = true)) return true
    return parseNumericAddress(address)?.let { it == parseNumericAddress(other) } ?: false
}

/**
 * The server at the typed [address], with a [name] or without one. Null when that is no address, or one that no server
 * can have. A host name does not do: it would take a DNS server to look that up.
 */
fun dnsServerAt(address: String, name: String = ""): DnsServer? {
    val text = address.trim()
    val parsed = parseNumericAddress(text)?.takeUnless { it.isAnyLocalAddress || it.isEveryone() } ?: return null
    // A name can come from another device. One that looks like an address could pass for another server.
    val clean = name.filterNot { it.isHiddenControl() }.trim().take(MAX_NAME_LENGTH)
    return DnsServer(text, clean.takeIf { parseNumericAddress(it) == null }.orEmpty())
}

/** The address of the server that is called [word], for a command line. Anything else is meant as an address. */
fun List<DnsServer>.addressOf(word: String): String {
    if (word.isBlank() || parseNumericAddress(word) != null) return word
    return firstOrNull { it.name.equals(word, ignoreCase = true) }?.address ?: word
}

private const val MAX_DNS_SERVERS = 50
private const val MAX_NAME_LENGTH = 60
