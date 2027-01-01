package com.danyt.meerkat.core.net

import java.net.InetAddress

/** An IPv4 address held as its 32 bits, so addresses sort and compare in numeric order. */
@JvmInline
value class Ipv4(val bits: UInt) : Comparable<Ipv4> {
    override fun compareTo(other: Ipv4): Int = bits.compareTo(other.bits)

    /** The four bytes of the address, most significant first. */
    fun toBytes(): ByteArray = ByteArray(4) { (bits shr (24 - 8 * it)).toByte() }

    /** Converts to a platform address. Never performs a name lookup. */
    fun toInetAddress(): InetAddress = InetAddress.getByAddress(toBytes())

    override fun toString(): String = toBytes().joinToString(".") { (it.toInt() and 0xFF).toString() }

    companion object {
        /** The address made of four [bytes], most significant first. */
        fun of(bytes: ByteArray): Ipv4 = Ipv4(bytes.fold(0u) { all, byte -> (all shl 8) or (byte.toUInt() and 0xFFu) })

        /**
         * Parses dotted notation such as "192.168.1.10". Returns null for anything else.
         *
         * Host names are rejected rather than resolved, so parsing never touches the network.
         */
        fun parse(text: String): Ipv4? {
            val parts = text.split('.')
            if (parts.size != 4) return null
            var bits = 0u
            for (part in parts) {
                if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
                val octet = part.toInt()
                if (octet > 255) return null
                bits = (bits shl 8) or octet.toUInt()
            }
            return Ipv4(bits)
        }
    }
}

/**
 * Parses a numeric IPv4 address ("192.168.1.10") or IPv6 address ("fe80::1", "::ffff:10.0.0.1"). Anything
 * else, including host names and incomplete addresses such as "192.168.1", gives null.
 *
 * The address is built from its bytes, so this never asks DNS: InetAddress.getByName would send any text that
 * is not a valid address to the system resolver as a host name.
 */
fun parseNumericAddress(text: String): InetAddress? {
    val trimmed = text.trim()
    Ipv4.parse(trimmed)?.let { return it.toInetAddress() }
    if (':' !in trimmed) return null
    return parseIpv6(trimmed)?.let(InetAddress::getByAddress)
}

/** The 16 bytes of an IPv6 address in text form, or null when it is not one. Zone ids ("%wlan0") are refused. */
internal fun parseIpv6(text: String): ByteArray? {
    val halves = text.split("::")
    if (halves.size > 2) return null
    fun words(part: String, last: Boolean): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val pieces = part.split(':')
        val words = mutableListOf<Int>()
        pieces.forEachIndexed { index, piece ->
            if (last && index == pieces.lastIndex && '.' in piece) {
                // An IPv4 address may end an IPv6 one, as its last two words.
                val v4 = Ipv4.parse(piece) ?: return null
                words += (v4.bits shr IPV6_WORD_BITS).toInt()
                words += (v4.bits and IPV6_WORD_MASK).toInt()
            } else {
                if (piece.isEmpty() || piece.length > IPV6_WORD_DIGITS || !piece.all(::isHexDigit)) return null
                words += piece.toInt(HEX)
            }
        }
        return words
    }
    val head = words(halves[0], last = halves.size == 1) ?: return null
    val tail = if (halves.size == 2) words(halves[1], last = true) ?: return null else emptyList()
    val count = head.size + tail.size
    val all = when {
        halves.size == 1 && count == IPV6_WORDS -> head
        // "::" stands for one or more zero words.
        halves.size == 2 && count < IPV6_WORDS -> head + List(IPV6_WORDS - count) { 0 } + tail
        else -> return null
    }
    return ByteArray(IPV6_WORDS * 2) { index ->
        (all[index / 2] shr if (index % 2 == 0) BYTE_BITS else 0).toByte()
    }
}

internal fun isHexDigit(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

internal const val IPV6_WORDS = 8
internal const val IPV6_WORD_DIGITS = 4
private const val IPV6_WORD_BITS = 16
private val IPV6_WORD_MASK = 0xFFFFu
private const val BYTE_BITS = 8
private const val HEX = 16

/** An inclusive range of addresses. [first] is never above [last]. */
data class IpRange(val first: Ipv4, val last: Ipv4) {
    init {
        require(first <= last) { "Range start is above its end" }
    }

    /** How many addresses the range holds. */
    val size: Long get() = (last.bits - first.bits).toLong() + 1

    /** True when [address] lies inside this range. */
    operator fun contains(address: Ipv4): Boolean = address >= first && address <= last

    /** True when every address of [other] lies inside this range. */
    fun containsAll(other: IpRange): Boolean = other.first >= first && other.last <= last

    /** Every address in the range, lowest first. */
    fun addresses(): Sequence<Ipv4> = (first.bits..last.bits).asSequence().map(::Ipv4)
}

/**
 * The range covered by the block that [address] belongs to with the given [prefixLength] (0 to 32).
 *
 * With [hostsOnly], the network and broadcast addresses are left out, as they are not devices. Blocks of one or
 * two addresses (/32 and /31) have neither, so they are returned whole.
 */
fun cidrRange(address: Ipv4, prefixLength: Int, hostsOnly: Boolean): IpRange {
    require(prefixLength in 0..32) { "Prefix length out of range" }
    val mask = if (prefixLength == 0) 0u else UInt.MAX_VALUE shl (32 - prefixLength)
    val network = address.bits and mask
    val broadcast = network or mask.inv()
    return if (hostsOnly && prefixLength < 31) {
        IpRange(Ipv4(network + 1u), Ipv4(broadcast - 1u))
    } else {
        IpRange(Ipv4(network), Ipv4(broadcast))
    }
}
