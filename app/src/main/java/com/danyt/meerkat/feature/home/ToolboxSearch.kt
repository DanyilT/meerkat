package com.danyt.meerkat.feature.home

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.MAX_PORT
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.TargetResult
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.net.parseScopeRange
import com.danyt.meerkat.core.net.parseTarget
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.ssh.SshHost
import java.net.Inet6Address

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

/** A network or a range of addresses, as something to look for: what the LAN scanner can do with it. */
internal enum class TypedNetwork { Scannable, TooLarge, NotIpv4 }

/** What [query] is, such as "192.168.1.0/24", when it is a network. Null when it is one address or none at all. */
internal fun networkIn(query: String): TypedNetwork? {
    val range = parseScopeRange(query)
    if (range != null) {
        return when {
            range.size <= 1L -> null
            parseTarget(query) is TargetResult.Valid -> TypedNetwork.Scannable
            else -> TypedNetwork.TooLarge
        }
    }
    val address = parseNumericAddress(query.substringBefore('/').trim())
    val prefix = query.substringAfter('/', "").trim().toIntOrNull()
    return TypedNetwork.NotIpv4.takeIf { address is Inet6Address && prefix != null && prefix in 0 until IPV6_BITS }
}

private const val IPV6_BITS = 128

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
 * found, which is known by its MAC address as well. One whose address was typed in full already is not among them,
 * since there is nothing left to add to it. The name of a device still leads to its address.
 */
internal fun knownHosts(query: String, recents: List<String>, devices: List<Device>): List<KnownHost> {
    val part = query.trim()
    if (part.length < 2) return emptyList()
    fun String.fits() = contains(part, ignoreCase = true)
    fun String.isAll() = equals(part, ignoreCase = true)
    val used = recents.filter { it.fits() && !it.isAll() }.map { KnownHost(it, null, isRecent = true) }
    val mac = macIn(part)
    val found = devices.mapNotNull { device ->
        val address = device.address.toString()
        val name = device.hostname ?: address
        val isMeant = name.fits() || address.fits() || mac != null && device.mac?.let(::hexOf)?.contains(mac) == true
        // Not twice, but two devices can have the same name.
        val isUsed = used.any { it.name.equals(name, ignoreCase = true) || it.name == address }
        val isWanted = isMeant && !isUsed && !address.isAll()
        KnownHost(name, address.takeIf { it != name }, isRecent = false).takeIf { isWanted }
    }
    return used + found
}

/** The digits of [text] when it can be a MAC address or a part of one, however it is written: "00:11:22", "001122". */
private fun macIn(text: String): String? {
    val digits = hexOf(text)
    val isMac = text.all { it in ":-" || it.isHexDigit() } && (digits.length < text.length || digits.length >= MAC_PART)
    return digits.takeIf { isMac && it.length >= MIN_MAC_PART }
}

private fun hexOf(text: String) = text.lowercase().filter(Char::isHexDigit)

private fun Char.isHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

/** So many digits without a sign between them can be the beginning of a MAC address. Fewer are rather a word. */
private const val MAC_PART = 6
private const val MIN_MAC_PART = 4

/** The stored servers that [query] means: by their name, or by their host as a whole or in part. */
internal fun serversIn(query: String, servers: List<SshHost>): List<SshHost> {
    val part = query.trim()
    if (part.length < 2) return emptyList()
    return servers.filter { it.name.contains(part, ignoreCase = true) || it.host.contains(part, ignoreCase = true) }
}
