package com.danyt.meerkat.core.net

import com.danyt.meerkat.core.text.isHiddenControl
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The record types the DNS lookup can ask for, with their numbers in the protocol. */
enum class DnsType(val code: Int) {
    A(1), AAAA(28), CNAME(5), MX(15), TXT(16), NS(2), SOA(6), PTR(12), SRV(33), CAA(257);

    companion object {
        /** The type with [code], or null for one this app does not name. */
        fun of(code: Int): DnsType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * One record of an answer.
 *
 * @property type the record's type number; [DnsType.of] names it.
 * @property ttl how long it may be cached, in seconds.
 * @property value the record's data as text: an address, a name, "10 mail.example.com", and so on.
 */
data class DnsRecord(val name: String, val type: Int, val ttl: Long, val value: String)

/**
 * A DNS server's answer.
 *
 * @property code the response code: 0 for success, 3 for a name that does not exist (NXDOMAIN), and so on.
 * @property answers the records that answer the question.
 * @property authority records about who is in charge of the name, often given when there is no answer.
 * @property millis how long the server took to answer.
 * @property overTcp true when the answer was too long for UDP and was asked for again over TCP.
 */
data class DnsAnswer(
    val code: Int,
    val answers: List<DnsRecord>,
    val authority: List<DnsRecord>,
    val millis: Long,
    val server: InetAddress,
    val overTcp: Boolean = false,
)

/**
 * Asks a DNS server directly over UDP (and TCP for long answers), so the user sees exactly what it says.
 *
 * @param network picks the network the question leaves through.
 */
class DnsLookup(private val network: NetworkChoice = NetworkChoice.SystemDefault) {
    private val random = SecureRandom()

    /**
     * Asks [server] for the [type] records of [name]. A PTR question for an address is turned into its reverse
     * name ("4.3.2.1.in-addr.arpa"). Throws [IOException] when the server does not answer.
     */
    suspend fun lookup(name: String, type: DnsType, server: InetAddress, timeoutMillis: Int = TIMEOUT_MILLIS) =
        withContext(Dispatchers.IO) {
            val reverse = if (type == DnsType.PTR) reverseLookupName(name.trim()) else null
            val question = reverse ?: asciiName(name.trim())
            val id = random.nextInt(ID_RANGE)
            val query = dnsQuery(question, type.code).also {
                it[0] = (id shr 8).toByte()
                it[1] = id.toByte()
            }
            // Before the clock starts, as asking the system takes a moment.
            val network = network.asOfNow()
            val started = System.nanoTime()
            val udp = askUdp(query, id, server, network, timeoutMillis)
            // Bit 9 of the flags (TC): the answer was cut short, so ask again over TCP.
            val truncated = udp.size >= 4 && udp[2].toInt() and 0x02 != 0
            val packet = if (truncated) askTcp(query, server, network, timeoutMillis) else udp
            val millis = (System.nanoTime() - started) / NANOS_PER_MILLI
            parseDnsAnswer(packet)?.copy(millis = millis, server = server, overTcp = truncated)
                ?: throw IOException("Unreadable answer")
        }

    private fun askUdp(
        query: ByteArray,
        id: Int,
        server: InetAddress,
        network: NetworkChoice,
        timeoutMillis: Int,
    ): ByteArray {
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMillis
            network.useNetworkOf(server, socket)
            repeat(TRIES) {
                socket.send(DatagramPacket(query, query.size, server, PORT))
                val buffer = ByteArray(UDP_BUFFER)
                try {
                    while (true) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        // Only the answer to this question, from this server, counts.
                        if (packet.address == server && packet.length >= 2 && buffer.u16(0) == id) {
                            return buffer.copyOf(packet.length)
                        }
                    }
                } catch (_: SocketTimeoutException) {
                    // Ask once more.
                }
            }
        }
        throw SocketTimeoutException("No answer from $server")
    }

    private fun askTcp(query: ByteArray, server: InetAddress, network: NetworkChoice, timeoutMillis: Int): ByteArray =
        Socket().use { socket ->
            network.useNetworkOf(server, socket)
            socket.connect(InetSocketAddress(server, PORT), timeoutMillis)
            socket.soTimeout = timeoutMillis
            val out = socket.getOutputStream()
            out.write(byteArrayOf((query.size shr 8).toByte(), query.size.toByte()) + query)
            out.flush()
            val input = DataInputStream(socket.getInputStream())
            val length = input.readUnsignedShort()
            ByteArray(length).also(input::readFully)
        }

    private companion object {
        const val PORT = 53
        const val TIMEOUT_MILLIS = 3_000
        const val TRIES = 2
        const val UDP_BUFFER = 4_096
        const val ID_RANGE = 0x10000
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

/**
 * The reverse-lookup name of [address] when it is an IPv4 or IPv6 address ("4.3.2.1.in-addr.arpa" or the nibble
 * form under ip6.arpa), or null when it is not an address.
 */
fun reverseLookupName(address: String): String? {
    // Only literal addresses: a name must not be sent to the system resolver here.
    val parsed = parseNumericAddress(address) ?: return null
    return when (parsed) {
        is Inet4Address ->
            parsed.address.reversed().joinToString(".") { (it.toInt() and 0xFF).toString() } + ".in-addr.arpa"
        is Inet6Address -> parsed.address.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            .reversed().toList().joinToString(".") + ".ip6.arpa"
        else -> null
    }
}

/** Reads a whole DNS answer packet. Returns null when it is too damaged to read. */
internal fun parseDnsAnswer(packet: ByteArray): DnsAnswer? {
    try {
        if (packet.size < HEADER_SIZE) return null
        val code = packet[3].toInt() and 0x0F
        var position = HEADER_SIZE
        repeat(packet.u16(4)) { position = skipName(packet, position) + 4 }
        fun section(count: Int): List<DnsRecord> = (0 until count).map {
            val name = readName(packet, position)
            position = skipName(packet, position)
            val type = packet.u16(position)
            val ttl = ((packet.u16(position + 4).toLong() shl 16) or packet.u16(position + 6).toLong())
            val length = packet.u16(position + 8)
            val start = position + 10
            if (start + length > packet.size) throw IndexOutOfBoundsException("Record past the end")
            position = start + length
            DnsRecord(cleanDnsText(name), type, ttl, recordValue(packet, type, start, length))
        }
        val answers = section(packet.u16(6))
        val authority = section(packet.u16(8))
        return DnsAnswer(code, answers, authority, millis = 0, server = InetAddress.getLoopbackAddress())
    } catch (_: IndexOutOfBoundsException) {
        return null
    }
}

/** A record's data as text, by its type. Types this app does not know are shown as hex. */
private fun recordValue(packet: ByteArray, type: Int, start: Int, length: Int): String = when (DnsType.of(type)) {
    DnsType.A -> InetAddress.getByAddress(packet.copyOfRange(start, start + 4)).hostAddress.orEmpty()
    DnsType.AAAA -> InetAddress.getByAddress(packet.copyOfRange(start, start + 16)).hostAddress.orEmpty()
    DnsType.CNAME, DnsType.NS, DnsType.PTR -> cleanDnsText(readName(packet, start))
    DnsType.MX -> "${packet.u16(start)} ${cleanDnsText(readName(packet, start + 2))}"
    DnsType.SRV -> "${packet.u16(start)} ${packet.u16(start + 2)} ${packet.u16(start + 4)} " +
        cleanDnsText(readName(packet, start + 6))
    DnsType.SOA -> {
        val primary = readName(packet, start)
        val mailboxAt = skipName(packet, start)
        val mailbox = readName(packet, mailboxAt)
        val serialAt = skipName(packet, mailboxAt)
        val serial = (packet.u16(serialAt).toLong() shl 16) or packet.u16(serialAt + 2).toLong()
        cleanDnsText("$primary $mailbox $serial")
    }
    DnsType.TXT -> {
        // One or more strings, each with a length byte in front.
        val parts = mutableListOf<String>()
        var at = start
        while (at < start + length) {
            val size = packet[at].toInt() and 0xFF
            parts += String(packet, at + 1, size.coerceAtMost(start + length - at - 1), Charsets.UTF_8)
            at += size + 1
        }
        cleanDnsText(parts.joinToString(""))
    }
    DnsType.CAA -> {
        val flags = packet[start].toInt() and 0xFF
        val tagLength = packet[start + 1].toInt() and 0xFF
        val tag = String(packet, start + 2, tagLength, Charsets.US_ASCII)
        val value = String(packet, start + 2 + tagLength, length - 2 - tagLength, Charsets.UTF_8)
        cleanDnsText("$flags $tag \"$value\"")
    }
    null -> packet.copyOfRange(start, start + length).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}

/** Text from a DNS server is shown, never trusted: no control characters or direction marks, limited length. */
private fun cleanDnsText(text: String): String = text.filterNot { it.isHiddenControl() }.take(MAX_TEXT)

private const val HEADER_SIZE = 12
private const val MAX_TEXT = 1_000
