package com.danyt.meerkat.core.speed

import com.danyt.meerkat.core.net.NetworkChoice
import com.danyt.meerkat.core.net.closingOnCancel
import com.danyt.meerkat.core.net.isOnLocalNetwork
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Random
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

/** What the waiting side of a LAN speed test reports. */
sealed interface LanServerEvent {
    /** Waiting for a test on [port]. */
    data class Listening(val port: Int) : LanServerEvent

    /** [client] ran a test against this device: its download (our send) and upload (our receive) speeds. */
    data class Tested(val client: String, val download: Double?, val upload: Double?) : LanServerEvent
}

/**
 * The waiting side of a LAN speed test between two devices running this app. It listens on [LAN_SPEED_PORT] while the
 * user keeps the screen open, takes one test at a time, and accepts only devices on the local network that
 * open with the test's greeting.
 *
 * @param accepts whether a device may run a test. It gets the device's address and the one of this device it came to;
 *   see [com.danyt.meerkat.core.net.NearNetworks.admit].
 */
class LanSpeedServer(
    private val port: Int = LAN_SPEED_PORT,
    private val durationMillis: Long = DURATION_MILLIS,
    private val accepts: (peer: InetAddress, at: InetAddress) -> Boolean = { peer, _ -> peer.isOnLocalNetwork() },
) {

    /**
     * Listens until collection stops, reporting each finished test. Stopping closes the port and any test in
     * progress at once.
     */
    fun serve(): Flow<LanServerEvent> = flow {
        val server = ServerSocket()
        val current = AtomicReference<Socket?>()
        try {
            serveOn(server, current)
        } finally {
            closeAll(server, current.get())
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun FlowCollector<LanServerEvent>.serveOn(server: ServerSocket, current: AtomicReference<Socket?>) {
        closingOnCancel(onCancel = { closeAll(server, current.get()) }) {
            server.reuseAddress = true
            server.bind(InetSocketAddress(port))
            server.soTimeout = ACCEPT_POLL_MILLIS
            emit(LanServerEvent.Listening(server.localPort))
            var download: Double? = null
            var upload: Double? = null
            var client: String? = null
            while (currentCoroutineContext().isActive) {
                val socket = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
                current.set(socket)
                socket.use {
                    val from = socket.inetAddress
                    // Only devices on this network, never the internet.
                    if (!accepts(from, socket.localAddress)) return@use
                    socket.soTimeout = IO_TIMEOUT_MILLIS
                    val request = try {
                        readLine(socket.getInputStream())
                    } catch (_: IOException) {
                        null
                    } ?: return@use
                    val parts = request.split(' ')
                    if (parts.size < 3 || parts[0] != GREETING || parts[1] != VERSION) return@use
                    val address = from.hostAddress.orEmpty()
                    if (address != client) {
                        client = address
                        download = null
                        upload = null
                    }
                    try {
                        when (parts[2]) {
                            PING -> echo(socket)
                            DOWN -> download = send(socket.getOutputStream())
                            UP -> upload = receive(socket)
                        }
                    } catch (_: IOException) {
                        return@use
                    }
                    if (parts[2] == UP) emit(LanServerEvent.Tested(address, download, upload))
                }
                current.set(null)
            }
        }
    }

    /** Echoes single bytes back, so the other device can time round trips. Gives up after [ECHO_LIMIT_MILLIS]. */
    private fun echo(socket: Socket) {
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val started = System.nanoTime()
        repeat(PING_COUNT) {
            val left = ECHO_LIMIT_MILLIS - (System.nanoTime() - started) / NANOS_PER_MILLI
            if (left <= 0) return
            socket.soTimeout = left.toInt()
            val byte = input.read()
            if (byte < 0) return
            output.write(byte)
            output.flush()
        }
    }

    /** Sends data for the test's duration; returns the speed as measured here. */
    private fun send(output: OutputStream): Double {
        val started = System.nanoTime()
        var sent = 0L
        while (System.nanoTime() - started < durationMillis * NANOS_PER_MILLI) {
            output.write(PAYLOAD)
            sent += PAYLOAD.size
        }
        output.flush()
        return megabitsPerSecond(sent, (System.nanoTime() - started) / NANOS_PER_MILLI)
    }

    /**
     * Counts what arrives until the other device stops (or twice the test's duration has passed, so a device that
     * keeps sending cannot hold this one), then tells it how much arrived and in how long.
     */
    private fun receive(socket: Socket): Double {
        val input = socket.getInputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var received = 0L
        val started = System.nanoTime()
        val limit = started + durationMillis * RECEIVE_LIMIT_FACTOR * NANOS_PER_MILLI
        while (System.nanoTime() < limit) {
            val read = input.read(buffer)
            if (read < 0) break
            received += read
        }
        val millis = (System.nanoTime() - started) / NANOS_PER_MILLI
        socket.getOutputStream().apply {
            write("$received $millis\n".toByteArray(Charsets.US_ASCII))
            flush()
        }
        return megabitsPerSecond(received, millis)
    }
}

/**
 * The testing side of a LAN speed test: measures latency, download, and upload against a [LanSpeedServer].
 *
 * @param network picks the network the connections leave through.
 */
class LanSpeedClient(
    private val port: Int = LAN_SPEED_PORT,
    private val durationMillis: Long = DURATION_MILLIS,
    private val network: NetworkChoice = NetworkChoice.SystemDefault,
) {

    /**
     * Tests against the device at [server], reporting progress as it goes. Stopping closes the connection in
     * progress at once.
     */
    fun test(server: InetAddress): Flow<SpeedProgress> = flow {
        val current = AtomicReference<Socket?>()
        closingOnCancel(onCancel = { current.get()?.closeQuietly() }) { runTest(server, current) }
    }.flowOn(Dispatchers.IO)

    private suspend fun FlowCollector<SpeedProgress>.runTest(server: InetAddress, current: AtomicReference<Socket?>) {
        val label = server.hostAddress
        emit(SpeedProgress(SpeedPhase.Latency, server = label))
        val rtts = connect(server, PING, current).use { socket ->
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            (1..PING_COUNT).mapNotNull {
                val started = System.nanoTime()
                output.write(it and 0x7F)
                output.flush()
                if (input.read() < 0) null else (System.nanoTime() - started) / NANOS_PER_MILLI.toDouble()
            }
        }
        var progress = SpeedProgress(
            phase = SpeedPhase.Download,
            latency = median(rtts.drop(1)),
            jitter = jitter(rtts.drop(1)),
            server = label,
        )
        emit(progress)

        // Download: the other device sends, this one counts.
        var used = 0L
        val download = connect(server, DOWN, current).use { socket ->
            val input = socket.getInputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            val started = System.nanoTime()
            val samples = mutableListOf(0L to 0L)
            var received = 0L
            var lastEmit = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                received += read
                val now = (System.nanoTime() - started) / NANOS_PER_MILLI
                if (now - lastEmit >= SAMPLE_MILLIS) {
                    samples += now to received
                    lastEmit = now
                    emit(progress.copy(current = megabitsPerSecond(received, now), bytes = received))
                }
            }
            used += received
            samples += (System.nanoTime() - started) / NANOS_PER_MILLI to received
            steadySpeed(samples, WARMUP_MILLIS)
        }
        progress = progress.copy(phase = SpeedPhase.Upload, download = download, current = null, bytes = used)
        emit(progress)

        // Upload: this device sends; the other one says how much arrived, which is the true figure.
        val upload = connect(server, UP, current).use { socket ->
            val output = socket.getOutputStream()
            val started = System.nanoTime()
            var sent = 0L
            var lastEmit = 0L
            while (System.nanoTime() - started < durationMillis * NANOS_PER_MILLI) {
                output.write(PAYLOAD)
                sent += PAYLOAD.size
                val now = (System.nanoTime() - started) / NANOS_PER_MILLI
                if (now - lastEmit >= SAMPLE_MILLIS) {
                    lastEmit = now
                    emit(progress.copy(current = megabitsPerSecond(sent, now), bytes = used + sent))
                }
            }
            output.flush()
            socket.shutdownOutput()
            used += sent
            val answer = readLine(socket.getInputStream())?.split(' ')
            val bytes = answer?.getOrNull(0)?.toLongOrNull()
            val millis = answer?.getOrNull(1)?.toLongOrNull()
            if (bytes != null && millis != null) megabitsPerSecond(bytes, millis) else null
        }
        emit(progress.copy(phase = SpeedPhase.Done, upload = upload, current = null, bytes = used))
    }

    private fun connect(server: InetAddress, command: String, current: AtomicReference<Socket?>): Socket {
        val socket = Socket()
        current.set(socket)
        network.useNetworkOf(server, socket)
        socket.connect(InetSocketAddress(server, port), CONNECT_TIMEOUT_MILLIS)
        socket.soTimeout = IO_TIMEOUT_MILLIS
        socket.getOutputStream().apply {
            write("$GREETING $VERSION $command\n".toByteArray(Charsets.US_ASCII))
            flush()
        }
        return socket
    }
}

/** Closes the listening socket and the connection in progress, ignoring failures. */
private fun closeAll(server: ServerSocket, socket: Socket?) {
    socket?.closeQuietly()
    try {
        server.close()
    } catch (_: IOException) {
        // Already closed.
    }
}

private fun Socket.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // Already closed.
    }
}

/** Reads one short line of ASCII without buffering past it. Null at the end of the stream. */
private fun readLine(input: InputStream): String? {
    val line = StringBuilder()
    while (line.length < MAX_LINE) {
        val byte = input.read()
        if (byte < 0) return if (line.isEmpty()) null else line.toString()
        if (byte == '\n'.code) return line.toString()
        line.append(byte.toChar())
    }
    return null
}

/** The TCP port the waiting device listens on. */
const val LAN_SPEED_PORT = 50505

private const val GREETING = "MEERKAT-SPEED"
private const val VERSION = "1"
private const val PING = "PING"
private const val DOWN = "DOWN"
private const val UP = "UP"
private const val PING_COUNT = 11
private const val DURATION_MILLIS = 6_000L
private const val SAMPLE_MILLIS = 200L
private const val WARMUP_MILLIS = 1_000L
private const val ACCEPT_POLL_MILLIS = 500
private const val CONNECT_TIMEOUT_MILLIS = 3_000
private const val IO_TIMEOUT_MILLIS = 15_000
private const val ECHO_LIMIT_MILLIS = 10_000L
private const val RECEIVE_LIMIT_FACTOR = 2
private const val BUFFER_BYTES = 64 * 1024
private const val MAX_LINE = 64
private const val NANOS_PER_MILLI = 1_000_000L
private val PAYLOAD = ByteArray(BUFFER_BYTES).also { Random(2).nextBytes(it) }
