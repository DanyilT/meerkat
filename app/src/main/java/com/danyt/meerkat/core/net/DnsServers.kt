package com.danyt.meerkat.core.net

import com.danyt.meerkat.core.settings.DnsServer
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.text.isHiddenControl
import java.net.Inet6Address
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
 * is asked for. Every screen has the same list, which takes up to [MAX_DNS_SERVERS] of them.
 *
 * @param onFull tells the user that one more was not taken.
 */
class DnsServers(
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val onFull: () -> Unit = {},
) {
    /** The saved ones, in the order in which they were added. */
    val saved: StateFlow<List<DnsServer>> = settings.state(scope) { it.dnsServers }

    /**
     * Saves [server]. It takes the place of the one at [before], or of one that is there with the same address. False
     * when the list is full, which the user is told.
     */
    fun save(server: DnsServer, before: String? = null): Boolean {
        if (!saved.value.hasRoomFor(server, before)) {
            onFull()
            return false
        }
        change { it.with(server, before) }
        return true
    }

    fun remove(address: String) = change { it.without(address) }

    /** Saves [server], or takes it out of the list when it is in there. */
    fun toggle(server: DnsServer) {
        if (saved.value.holds(server.address)) remove(server.address) else save(server)
    }

    private fun change(how: (List<DnsServer>) -> List<DnsServer>) {
        scope.launch { settings.changeDnsServers(how) }
    }
}

/** Whether one of them is at [address], also when that is written in another way. */
fun List<DnsServer>.holds(address: String): Boolean = any { it.isAt(address) }

/** These servers and the [PublicDnsServers], each of them once. The user's name for a public one counts. */
fun List<DnsServer>.withPublic(): List<DnsServer> = this + PublicDnsServers.filterNot { holds(it.address) }

/** Whether [with] would take [server] in: a full list only lets go of one for another. */
fun List<DnsServer>.hasRoomFor(server: DnsServer, before: String? = null): Boolean =
    size < MAX_DNS_SERVERS || holds(server.address) || before != null && holds(before)

/** This list with [server] in it; see [DnsServers.save]. One that is full stays as it is. */
fun List<DnsServer>.with(server: DnsServer, before: String? = null): List<DnsServer> {
    fun DnsServer.goes() = isAt(server.address) || before != null && isAt(before)
    val place = indexOfFirst { it.goes() }
    if (place < 0) return if (hasRoomFor(server)) this + server else this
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
 * can have. A host name does not do: it would take a DNS server to look that up. Nor does one that [isOnLinkOnly].
 */
fun dnsServerAt(address: String, name: String = ""): DnsServer? {
    val text = address.trim()
    val parsed = parseNumericAddress(text) ?: return null
    if (parsed.isAnyLocalAddress || parsed.isEveryone() || isOnLinkOnly(text)) return null
    // A name can come from another device. One that looks like an address could pass for another server.
    val clean = name.filterNot { it.isHiddenControl() }.trim().take(MAX_NAME_LENGTH)
    return DnsServer(text, clean.takeIf { parseNumericAddress(it) == null }.orEmpty())
}

/**
 * Whether [address] is an IPv6 address that only counts on one link, such as "fe80::1", which many routers give for
 * their DNS server. Without the name of the interface nothing can be sent there.
 */
fun isOnLinkOnly(address: String): Boolean =
    parseNumericAddress(address.trim()).let { it is Inet6Address && it.isLinkLocalAddress }

/** The address of the server that is called [word], for a command line. Anything else is meant as an address. */
fun List<DnsServer>.addressOf(word: String): String {
    if (word.isBlank() || parseNumericAddress(word) != null) return word
    return firstOrNull { it.name.equals(word, ignoreCase = true) }?.address ?: word
}

/** How many DNS servers the user can save. Menus offer all of them, and nobody asks more than a few. */
const val MAX_DNS_SERVERS = 20
private const val MAX_NAME_LENGTH = 60
