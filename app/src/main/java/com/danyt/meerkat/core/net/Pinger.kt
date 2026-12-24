package com.danyt.meerkat.core.net

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileDescriptor
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** How a ping asks: an ICMP echo request, or a TCP connection to a port (for hosts that block ICMP). */
enum class PingMode { Icmp, Tcp }

/** Why a ping got no reply. */
enum class PingFailure {
    /** No answer in time. */
    Timeout,

    /** The network said the host cannot be reached. */
    Unreachable,
}

/**
 * One ping and its answer.
 *
 * @property sequence the ping's number, from 1.
 * @property millis the round-trip time, or null when there was no reply.
 * @property refused for a TCP ping: the host answered by refusing the connection (it is up, the port is closed).
 * @property failure why there was no reply, when [millis] is null.
 */
data class PingReply(
    val sequence: Int,
    val millis: Double?,
    val refused: Boolean = false,
    val failure: PingFailure? = null,
)

/**
 * Statistics over a run of pings.
 *
 * @property jitter the average difference between consecutive round-trip times, in milliseconds.
 */
data class PingStats(
    val sent: Int,
    val received: Int,
    val min: Double?,
    val average: Double?,
    val max: Double?,
    val jitter: Double?,
) {
    /** Share of pings without a reply, from 0 to 100. */
    val lossPercent: Double get() = if (sent == 0) 0.0 else (sent - received) * 100.0 / sent

    companion object {
        /** Works out the statistics of [replies]. */
        fun of(replies: List<PingReply>): PingStats = replies.fold(PingTally()) { tally, reply -> tally + reply }.stats
    }
}

/**
 * Running totals of a ping run, so the statistics cover every ping even when only the latest replies are kept.
 * Jitter is the mean change between consecutive replies' times, as in [PingStats.of].
 */
data class PingTally(
    val sent: Int = 0,
    val received: Int = 0,
    val min: Double? = null,
    val max: Double? = null,
    val sum: Double = 0.0,
    val jitterSum: Double = 0.0,
    val jitterSteps: Int = 0,
    val last: Double? = null,
) {
    /** These totals with [reply] counted too. */
    operator fun plus(reply: PingReply): PingTally {
        val millis = reply.millis ?: return copy(sent = sent + 1)
        return copy(
            sent = sent + 1,
            received = received + 1,
            min = min?.coerceAtMost(millis) ?: millis,
            max = max?.coerceAtLeast(millis) ?: millis,
            sum = sum + millis,
            jitterSum = jitterSum + (last?.let { abs(millis - it) } ?: 0.0),
            jitterSteps = jitterSteps + if (last != null) 1 else 0,
            last = millis,
        )
    }

    /** The statistics so far. */
    val stats: PingStats
        get() = PingStats(
            sent = sent,
            received = received,
            min = min,
            average = if (received > 0) sum / received else null,
            max = max,
            jitter = if (jitterSteps > 0) jitterSum / jitterSteps else null,
        )
}

/** No route to the address from this network, such as an IPv6 address on a network with IPv4 only. */
class NoRouteException(cause: Throwable) : IOException("No route to host", cause)

/**
 * Pings a host repeatedly. ICMP pings use the ICMP datagram sockets Android gives every app (no root needed),
 * for IPv4 and IPv6. TCP pings time a connection to a port instead.
 *
 * @param network picks the network the pings leave through.
 */
class Pinger(private val network: NetworkChoice = NetworkChoice.SystemDefault) {

    /**
     * Looks up [host] (a name or an address) with the system resolver, IPv4 addresses first. Throws
     * [java.net.UnknownHostException] when the name does not exist.
     */
    suspend fun resolve(host: String): List<InetAddress> = resolveHost(host, network)

    /**
     * Pings [address] every [intervalMillis], [count] times, or until collection stops when [count] is null.
     * Each reply is emitted as it arrives.
     */
    fun ping(
        address: InetAddress,
        mode: PingMode,
        port: Int = DEFAULT_TCP_PORT,
        count: Int? = null,
        intervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
        timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
    ): Flow<PingReply> = flow {
        val icmp = if (mode == PingMode.Icmp) IcmpSocket.open(address, network) else null
        try {
            var sequence = 1
            while (count == null || sequence <= count) {
                val started = System.nanoTime()
                val reply = if (icmp != null) {
                    icmp.echo(sequence, timeoutMillis)
                } else {
                    tcpPing(address, port, sequence, timeoutMillis)
                }
                emit(reply)
                if (count != null && sequence >= count) break
                sequence++
                val spent = (System.nanoTime() - started) / NANOS_PER_MILLI
                delay((intervalMillis - spent).coerceAtLeast(0))
            }
        } finally {
            icmp?.close()
        }
    }.flowOn(Dispatchers.IO)

    private fun tcpPing(address: InetAddress, port: Int, sequence: Int, timeoutMillis: Int): PingReply {
        val socket = Socket()
        // Takes a moment that is not part of the way there.
        network.useNetworkOf(address, socket)
        val started = System.nanoTime()
        return try {
            socket.connect(InetSocketAddress(address, port), timeoutMillis)
            PingReply(sequence, millisSince(started))
        } catch (_: SocketTimeoutException) {
            PingReply(sequence, null, failure = PingFailure.Timeout)
        } catch (error: IOException) {
            // A refusal comes back from the host itself, so it still measures the round trip.
            if (error.message.orEmpty().contains("refused", ignoreCase = true)) {
                PingReply(sequence, millisSince(started), refused = true)
            } else {
                PingReply(sequence, null, failure = PingFailure.Unreachable)
            }
        } finally {
            socket.closeQuietly()
        }
    }

    companion object {
        const val DEFAULT_TCP_PORT = 443
        const val DEFAULT_INTERVAL_MILLIS = 1_000L
        const val DEFAULT_TIMEOUT_MILLIS = 2_000
    }
}

/** An ICMP (or ICMPv6) datagram socket connected to one host. */
internal class IcmpSocket private constructor(private val fd: FileDescriptor, private val v6: Boolean) {

    /** Sends echo request [sequence] and waits for its reply. */
    fun echo(sequence: Int, timeoutMillis: Int): PingReply {
        val request = if (v6) icmpv6EchoRequest(sequence) else icmpEchoRequest(sequence)
        val started = System.nanoTime()
        try {
            Os.write(fd, request, 0, request.size)
            val buffer = ByteArray(REPLY_BUFFER)
            while (true) {
                val left = timeoutMillis - ((System.nanoTime() - started) / NANOS_PER_MILLI).toInt()
                if (left <= 0 || !waitReadable(fd, left)) {
                    return PingReply(sequence, null, failure = PingFailure.Timeout)
                }
                val read = Os.read(fd, buffer, 0, buffer.size)
                // Replies to earlier, late pings are skipped. The packet holds the number's last 16 bits only.
                if (echoReplySequence(buffer, read, v6) == sequence and SEQUENCE_MASK) {
                    return PingReply(sequence, millisSince(started))
                }
            }
        } catch (error: ErrnoException) {
            val unreachable = error.errno == OsConstants.EHOSTUNREACH || error.errno == OsConstants.ENETUNREACH
            val failure = if (unreachable) PingFailure.Unreachable else PingFailure.Timeout
            return PingReply(sequence, null, failure = failure)
        } catch (_: IOException) {
            return PingReply(sequence, null, failure = PingFailure.Timeout)
        }
    }

    fun close() {
        try {
            Os.close(fd)
        } catch (_: ErrnoException) {
            // Nothing useful to do if closing fails.
        }
    }

    companion object {
        /**
         * Opens a socket to [address], through the network that [network] picks. Throws [ErrnoException] on the rare
         * device that forbids ICMP sockets, [NoRouteException] when the network has no route to the address, and
         * another [IOException] when this address may not be pinged.
         */
        fun open(address: InetAddress, network: NetworkChoice): IcmpSocket {
            val v6 = address is Inet6Address
            val fd = if (v6) {
                Os.socket(OsConstants.AF_INET6, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMPV6)
            } else {
                Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP)
            }
            try {
                network.useNetworkOf(address, fd)
                // Connecting makes the kernel hand us only replies from this address.
                Os.connect(fd, address, 0)
            } catch (error: ErrnoException) {
                closeQuietly(fd)
                val noRoute = error.errno == OsConstants.ENETUNREACH || error.errno == OsConstants.EHOSTUNREACH
                throw if (noRoute) NoRouteException(error) else IOException("Not allowed", error)
            } catch (error: IOException) {
                closeQuietly(fd)
                throw error
            }
            return IcmpSocket(fd, v6)
        }
    }
}

/** Closes [fd], ignoring a failure (there is nothing useful to do about one). */
internal fun closeQuietly(fd: FileDescriptor) {
    try {
        Os.close(fd)
    } catch (_: ErrnoException) {
        // Already closed or never valid.
    }
}

/** Waits until [fd] has something to read, or [timeoutMillis] passes. True when there is something. */
internal fun waitReadable(fd: FileDescriptor, timeoutMillis: Int): Boolean {
    val poll = StructPollfd().apply {
        this.fd = fd
        events = OsConstants.POLLIN.toShort()
    }
    return Os.poll(arrayOf(poll), timeoutMillis) > 0
}

/** Builds an ICMPv6 echo request. The kernel fills in the identifier and checksum. */
internal fun icmpv6EchoRequest(sequence: Int): ByteArray {
    val packet = ByteArray(ICMP_PACKET_SIZE)
    packet[0] = ICMPV6_ECHO_REQUEST.toByte()
    packet[6] = (sequence shr 8).toByte()
    packet[7] = sequence.toByte()
    return packet
}

/** The sequence number of an echo reply in the first [length] bytes of [packet], or null for anything else. */
internal fun echoReplySequence(packet: ByteArray, length: Int, v6: Boolean): Int? {
    if (length < ICMP_PACKET_HEADER) return null
    val type = packet[0].toInt() and 0xFF
    if (type != (if (v6) ICMPV6_ECHO_REPLY else ICMP_V4_ECHO_REPLY)) return null
    return packet.u16(6)
}

private fun millisSince(startNanos: Long): Double = (System.nanoTime() - startNanos) / NANOS_PER_MILLI.toDouble()

private const val NANOS_PER_MILLI = 1_000_000L
private const val ICMP_V4_ECHO_REPLY = 0
private const val ICMPV6_ECHO_REQUEST = 128
private const val ICMPV6_ECHO_REPLY = 129
private const val ICMP_PACKET_HEADER = 8
private const val ICMP_PACKET_SIZE = 16
private const val REPLY_BUFFER = 1_500

/** An echo packet holds the last 16 bits of the ping's number. */
private const val SEQUENCE_MASK = 0xFFFF
