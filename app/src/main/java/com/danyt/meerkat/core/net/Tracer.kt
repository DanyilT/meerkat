package com.danyt.meerkat.core.net

import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructCmsghdr
import android.system.StructMsghdr
import android.system.StructPollfd
import androidx.annotation.RequiresApi
import java.io.FileDescriptor
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * One step on the way to a host.
 *
 * @property ttl the hop number: how many routers the probes were allowed to pass.
 * @property address the router (or the host) that answered, or null when none did.
 * @property millis the round-trip time of each probe, null for one without an answer.
 * @property reached true when the answer came from the host itself, so the trace is complete.
 * @property unreachable true when a router said the host cannot be reached.
 */
data class TraceHop(
    val ttl: Int,
    val address: InetAddress?,
    val millis: List<Double?>,
    val reached: Boolean = false,
    val unreachable: Boolean = false,
)

/**
 * Traces the routers between this device and a host, by sending pings that may pass only one router, then two,
 * and so on. Each router that drops a ping on its last hop says so, which names it.
 *
 * Needs no root: on Android 13 and newer the routers' answers are read from an ICMP datagram socket's error
 * queue. Older versions, and devices where that fails, use the system's ping program instead, which gives the
 * routers but less precise times.
 *
 * @param network picks the network the probes leave through. The system's ping program cannot be told, so there the
 *   way to a device on a Wi-Fi without internet is not found.
 */
class Tracer(private val network: NetworkChoice = NetworkChoice.SystemDefault) {

    /** Traces the way to [target], one hop at a time, until it answers or [maxHops] is reached. */
    fun trace(
        target: InetAddress,
        maxHops: Int = DEFAULT_MAX_HOPS,
        probes: Int = DEFAULT_PROBES,
        timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
    ): Flow<TraceHop> = flow {
        val socket = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ErrorQueueProbe.open(target, network)
        } else {
            null
        }
        try {
            for (ttl in 1..maxHops) {
                val answers = (1..probes).map { probe ->
                    val sequence = ttl * SEQUENCE_STEP + probe
                    val precise = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        socket?.probe(ttl, sequence, timeoutMillis)
                    } else {
                        null
                    }
                    precise ?: systemPing(target, ttl, timeoutMillis)
                }
                val hop = TraceHop(
                    ttl = ttl,
                    address = answers.firstNotNullOfOrNull { it.from },
                    millis = answers.map { it.millis },
                    reached = answers.any { it.reached },
                    unreachable = answers.any { it.unreachable },
                )
                emit(hop)
                if (hop.reached || hop.unreachable) break
            }
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) socket?.close()
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        const val DEFAULT_MAX_HOPS = 30
        const val DEFAULT_PROBES = 3
        const val DEFAULT_TIMEOUT_MILLIS = 1_500
        private const val SEQUENCE_STEP = 10
    }
}

/** What one probe found. */
internal data class ProbeAnswer(
    val from: InetAddress?,
    val millis: Double?,
    val reached: Boolean = false,
    val unreachable: Boolean = false,
)

/** An ICMP datagram socket with router errors switched on, read through its error queue (Android 13 and newer). */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ErrorQueueProbe(private val fd: FileDescriptor, private val target: InetAddress) {
    private val v6 = target is Inet6Address

    /** Sends one ping that may pass [ttl] routers. Null when the error queue cannot be read here. */
    fun probe(ttl: Int, sequence: Int, timeoutMillis: Int): ProbeAnswer? = try {
        if (v6) {
            Os.setsockoptInt(fd, OsConstants.IPPROTO_IPV6, OsConstants.IPV6_UNICAST_HOPS, ttl)
        } else {
            Os.setsockoptInt(fd, OsConstants.IPPROTO_IP, OsConstants.IP_TTL, ttl)
        }
        val request = if (v6) icmpv6EchoRequest(sequence) else icmpEchoRequest(sequence)
        val started = System.nanoTime()
        Os.write(fd, request, 0, request.size)
        awaitAnswer(sequence, started, timeoutMillis)
    } catch (_: ErrnoException) {
        null
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // An Android version whose recvmsg does not hand back control messages: use the fallback.
        null
    }

    private fun awaitAnswer(sequence: Int, started: Long, timeoutMillis: Int): ProbeAnswer? {
        val buffer = ByteArray(REPLY_BUFFER)
        while (true) {
            val left = timeoutMillis - ((System.nanoTime() - started) / NANOS_PER_MILLI).toInt()
            if (left <= 0) return ProbeAnswer(null, null)
            val poll = StructPollfd().apply {
                this.fd = this@ErrorQueueProbe.fd
                events = OsConstants.POLLIN.toShort()
            }
            if (Os.poll(arrayOf(poll), left) <= 0) return ProbeAnswer(null, null)
            val millis = (System.nanoTime() - started) / NANOS_PER_MILLI.toDouble()
            if (poll.revents.toInt() and OsConstants.POLLERR != 0) {
                val error = readError() ?: return null
                if (error.sequence == sequence) {
                    return ProbeAnswer(
                        from = error.offender,
                        millis = millis,
                        unreachable = error.unreachable,
                    )
                }
                continue
            }
            val read = Os.read(fd, buffer, 0, buffer.size)
            if (echoReplySequence(buffer, read, v6) == sequence) return ProbeAnswer(target, millis, reached = true)
        }
    }

    /** Reads one router error from the error queue, or null when the queue gives no usable control message. */
    private fun readError(): RouterError? {
        val packet = ByteBuffer.allocate(REPLY_BUFFER)
        val level = if (v6) OsConstants.IPPROTO_IPV6 else OsConstants.IPPROTO_IP
        val type = if (v6) IPV6_RECVERR else IP_RECVERR
        // The placeholder reserves room for the control message the kernel writes back.
        val room = arrayOf(StructCmsghdr(level, type, ByteArray(CONTROL_ROOM)))
        val message = StructMsghdr(null, arrayOf(packet), room, 0)
        val read = Os.recvmsg(fd, message, MSG_ERRQUEUE)
        val control = message.msg_control?.firstOrNull { it.cmsg_level == level && it.cmsg_type == type } ?: return null
        // The packet that came back is our own echo request; its sequence number says which probe it was.
        val sequence = if (read >= ICMP_HEADER) {
            ((packet.get(6).toInt() and 0xFF) shl 8) or (packet.get(7).toInt() and 0xFF)
        } else {
            -1
        }
        return parseExtendedError(control.cmsg_data, v6)?.copy(sequence = sequence)
    }

    fun close() {
        try {
            Os.close(fd)
        } catch (_: ErrnoException) {
            // Nothing useful to do if closing fails.
        }
    }

    companion object {
        /** Opens the socket, or returns null where ICMP sockets or router errors are not allowed. */
        fun open(target: InetAddress, network: NetworkChoice): ErrorQueueProbe? {
            val v6 = target is Inet6Address
            val fd = try {
                if (v6) {
                    Os.socket(OsConstants.AF_INET6, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMPV6)
                } else {
                    Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP)
                }
            } catch (_: ErrnoException) {
                return null
            }
            return try {
                if (v6) {
                    Os.setsockoptInt(fd, OsConstants.IPPROTO_IPV6, IPV6_RECVERR, 1)
                } else {
                    Os.setsockoptInt(fd, OsConstants.IPPROTO_IP, IP_RECVERR, 1)
                }
                network.useNetworkOf(target, fd)
                Os.connect(fd, target, 0)
                ErrorQueueProbe(fd, target)
            } catch (_: ErrnoException) {
                closeQuietly(fd)
                null
            } catch (_: IOException) {
                closeQuietly(fd)
                null
            }
        }
    }
}

/**
 * A router's answer as the kernel reports it in an IP_RECVERR control message.
 *
 * @property offender the router that sent it.
 * @property unreachable true for "destination unreachable" rather than "time exceeded".
 * @property sequence the probe it answers, filled in from the returned packet.
 */
internal data class RouterError(val offender: InetAddress?, val unreachable: Boolean, val sequence: Int = -1)

/**
 * Reads a `sock_extended_err` followed by the offender's socket address (sockaddr_in, or sockaddr_in6 for
 * [v6]). Returns null when it is too short or not from ICMP.
 */
internal fun parseExtendedError(data: ByteArray, v6: Boolean): RouterError? {
    if (data.size < EXTENDED_ERROR_SIZE) return null
    val origin = data[4].toInt() and 0xFF
    val type = data[5].toInt() and 0xFF
    val fromIcmp = origin == if (v6) SO_EE_ORIGIN_ICMP6 else SO_EE_ORIGIN_ICMP
    if (!fromIcmp) return null
    val unreachable = type == if (v6) ICMPV6_UNREACHABLE else ICMP_UNREACHABLE
    val offender = try {
        if (v6) {
            if (data.size >= EXTENDED_ERROR_SIZE + 24) {
                InetAddress.getByAddress(data.copyOfRange(EXTENDED_ERROR_SIZE + 8, EXTENDED_ERROR_SIZE + 24))
            } else {
                null
            }
        } else if (data.size >= EXTENDED_ERROR_SIZE + 8) {
            InetAddress.getByAddress(data.copyOfRange(EXTENDED_ERROR_SIZE + 4, EXTENDED_ERROR_SIZE + 8))
        } else {
            null
        }
    } catch (_: IOException) {
        null
    }
    return RouterError(offender, unreachable)
}

/** One probe with the system's ping program, for versions without the error queue. */
private fun systemPing(target: InetAddress, ttl: Int, timeoutMillis: Int): ProbeAnswer {
    val seconds = ((timeoutMillis + 999) / 1_000).coerceAtLeast(1).toString()
    val program = if (target is Inet6Address) "/system/bin/ping6" else "/system/bin/ping"
    val started = System.nanoTime()
    return try {
        val process = ProcessBuilder(program, "-n", "-c", "1", "-W", seconds, "-t", ttl.toString(), target.hostAddress)
            .redirectErrorStream(true)
            .start()
        // ping's own -W limit ends it; a time limit here as well, where Android has one (8 and newer).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val finished = process.waitFor(timeoutMillis + PROCESS_GRACE_MILLIS, TimeUnit.MILLISECONDS)
            if (!finished) process.destroy()
        } else {
            process.waitFor()
        }
        val output = process.inputStream.bufferedReader().readText()
        val millis = (System.nanoTime() - started) / NANOS_PER_MILLI.toDouble()
        parseSystemPing(output, target)?.let { it.copy(millis = it.millis ?: millis) } ?: ProbeAnswer(null, null)
    } catch (_: IOException) {
        ProbeAnswer(null, null)
    } catch (_: InterruptedException) {
        ProbeAnswer(null, null)
    }
}

/**
 * Reads what the system ping program printed for one probe: "64 bytes from <host>: ... time=12.3 ms" when the
 * host answered, or "From <router> icmp_seq=1 Time to live exceeded" when a router did.
 */
internal fun parseSystemPing(output: String, target: InetAddress): ProbeAnswer? {
    output.lineSequence().forEach { line ->
        val reply = Regex("""bytes from ([0-9a-fA-F.:]+).*time[=<]([0-9.]+)""").find(line)
        if (reply != null) {
            return ProbeAnswer(target, reply.groupValues[2].toDoubleOrNull(), reached = true)
        }
        val router = Regex("""^From ([0-9a-fA-F.:]+)""").find(line.trim())
        if (router != null) {
            val address = parseNumericAddress(router.groupValues[1].trimEnd(':'))
            return ProbeAnswer(address, null, unreachable = line.contains("unreachable", ignoreCase = true))
        }
    }
    return null
}

private const val NANOS_PER_MILLI = 1_000_000L
private const val REPLY_BUFFER = 1_500
private const val ICMP_HEADER = 8
private const val CONTROL_ROOM = 256
private const val PROCESS_GRACE_MILLIS = 1_000L

// Linux values that android.system.OsConstants does not name.
private const val IP_RECVERR = 11
private const val IPV6_RECVERR = 25
private const val MSG_ERRQUEUE = 0x2000
private const val EXTENDED_ERROR_SIZE = 16
private const val SO_EE_ORIGIN_ICMP = 2
private const val SO_EE_ORIGIN_ICMP6 = 3
private const val ICMP_UNREACHABLE = 3
private const val ICMPV6_UNREACHABLE = 1
