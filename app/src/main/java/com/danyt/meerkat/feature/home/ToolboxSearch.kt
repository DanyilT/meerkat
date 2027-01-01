package com.danyt.meerkat.feature.home

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.IpRange
import com.danyt.meerkat.core.net.MAX_PORT
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.TargetResult
import com.danyt.meerkat.core.net.parseTarget
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.ssh.SshHost

/**
 * A place in the app that can be found by a word: a tool, a part of one, or a setting.
 *
 * @property route opens it.
 * @property about what it is for, or where it is, on the line below the title.
 * @property words other words that people may look for it with.
 */
@Immutable
data class SearchPlace(
    val route: String,
    @param:StringRes val title: Int,
    @param:StringRes val about: Int,
    @param:StringRes val words: Int,
    val icon: ImageVector,
    val isSetting: Boolean = false,
)

/** The texts of a [SearchPlace], made ready for [fit]. */
internal class SearchText(title: String, about: String, words: String) {
    private val title = wordsOf(title)
    private val words = wordsOf(words)
    private val about = wordsOf(about)

    /** The title in one piece, so that "wifi" finds "Wi-Fi", and "wakeonlan" finds "Wake-on-LAN". */
    private val joined = this.title.joinToString("")

    /**
     * How well this fits what was typed: the lower the better, or null when it does not. Each word that was typed has
     * to be the beginning of a word here. Those of the title count more than the others.
     */
    fun fit(query: String): Int? {
        val typed = wordsOf(query)
        if (typed.isEmpty()) return null
        if (joined.startsWith(typed.joinToString(""))) return 0
        return typed.sumOf { word ->
            when {
                title.any { it.startsWith(word) } -> 1
                words.any { it.startsWith(word) } -> 3
                about.any { it.startsWith(word) } -> 6
                else -> return null
            }
        }
    }

    private fun wordsOf(text: String) = text.lowercase().split(NotWord).filter { it.isNotEmpty() }

    private companion object {
        val NotWord = Regex("[^\\p{L}\\p{N}]+")
    }
}

/** Those of [places] that fit [query], the best ones first, and otherwise in the order they are in. */
internal fun <T> search(query: String, places: List<Pair<T, SearchText>>): List<T> = places
    .mapNotNull { (place, text) -> text.fit(query)?.let { place to it } }
    .sortedBy { (_, fit) -> fit }
    .map { (place, _) -> place }

/** The network that [query] stands for, such as "192.168.1.0/24", or null when it is one address or none at all. */
internal fun networkIn(query: String): IpRange? =
    (parseTarget(query) as? TargetResult.Valid)?.range?.takeIf { it.size > 1L }

/**
 * The port that [query] asks about, such as "443", "port 443", or "53/udp", with the protocols it is known for. A
 * number alone only counts when it is a known one, as it can be the beginning of an address.
 */
internal fun portIn(query: String): Pair<Int, List<Protocol>>? {
    val (word, number, protocol) = PortQuestion.matchEntire(query.trim())?.destructured ?: return null
    val port = number.toIntOrNull()?.takeIf { it in 1..MAX_PORT } ?: return null
    val asked = Protocol.entries.filter { protocol.isEmpty() || it.name.equals(protocol, ignoreCase = true) }
    val known = asked.filter { serviceName(port, it) != null }
    return when {
        known.isNotEmpty() -> port to known
        word.isNotEmpty() || protocol.isNotEmpty() -> port to asked.take(1)
        else -> null
    }
}

private val PortQuestion = Regex("(port\\s+)?(\\d{1,5})(?:/(tcp|udp))?", RegexOption.IGNORE_CASE)

/** A host that was used or found before, with the [address] it has, where that is not its [name]. */
internal data class KnownHost(val name: String, val address: String?, val isRecent: Boolean)

/**
 * The hosts that have [query] in their name or address: those of [recents], and what the last scan of a network has
 * found. One that was typed in full already is not among them, since there is nothing left to add to it.
 */
internal fun knownHosts(query: String, recents: List<String>, devices: List<Device>): List<KnownHost> {
    val part = query.trim()
    if (part.length < 2) return emptyList()
    val found = devices.map { device ->
        val address = device.address.toString()
        KnownHost(device.hostname ?: address, address.takeIf { device.hostname != null }, isRecent = false)
    }
    return (recents.map { KnownHost(it, null, isRecent = true) } + found)
        .filter { it.name.contains(part, ignoreCase = true) || it.address?.contains(part) == true }
        .filterNot { it.name.equals(part, ignoreCase = true) || it.address == part }
        .distinctBy { it.name.lowercase() }
}

/** The stored servers that [query] means: by their name, or by their host as a whole or in part. */
internal fun serversIn(query: String, servers: List<SshHost>): List<SshHost> {
    val part = query.trim()
    if (part.length < 2) return emptyList()
    return servers.filter { it.name.contains(part, ignoreCase = true) || it.host.contains(part, ignoreCase = true) }
}
