package com.danyt.meerkat.core.speed

import com.danyt.meerkat.core.net.closingOnCancel
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Measures the internet connection against Cloudflare's public speed test servers (speed.cloudflare.com), which
 * answer from the nearest of their data centres: latency first, then download, then upload.
 *
 * Runs only when the user starts it, after they agreed to it in the app. Cloudflare sees the device's IP
 * address, as with any website. The results stay in the app: Cloudflare's own result-logging endpoint is never
 * called. Each direction is capped in time and data, so a fast or metered connection is not drained.
 */
class InternetSpeedTest(
    private val base: String = CLOUDFLARE,
    private val durationMillis: Long = DURATION_MILLIS,
    private val warmupMillis: Long = WARMUP_MILLIS,
) {

    /** Runs the whole test, reporting progress as it goes. Cancelling collection stops it. */
    fun run(): Flow<SpeedProgress> = channelFlow {
        val used = AtomicLong()
        val colo = AtomicReference<String?>(null)
        send(SpeedProgress(SpeedPhase.Latency))

        val rtts = roundTrips(colo)
        // The first request also set up the encrypted connection, which is not latency.
        val latencies = rtts.drop(1).ifEmpty { rtts }
        if (latencies.isEmpty()) throw IOException("Cloudflare did not answer")
        var progress = SpeedProgress(
            phase = SpeedPhase.Download,
            latency = median(latencies),
            jitter = jitter(latencies),
            server = colo.get(),
        )
        send(progress)

        val download = transfer(
            upload = false,
            used = used,
            limit = DOWNLOAD_LIMIT_BYTES,
        ) { mbps -> send(progress.copy(current = mbps, bytes = used.get())) }
        progress = progress.copy(phase = SpeedPhase.Upload, download = download, current = null, bytes = used.get())
        send(progress)

        val upload = transfer(
            upload = true,
            used = used,
            limit = UPLOAD_LIMIT_BYTES,
        ) { mbps -> send(progress.copy(current = mbps, bytes = used.get())) }
        send(progress.copy(phase = SpeedPhase.Done, upload = upload, current = null, bytes = used.get()))
    }.flowOn(Dispatchers.IO)

    /** The times of a few small requests. Gives up when the first ones all fail. Cancelling ends it at once. */
    private suspend fun roundTrips(colo: AtomicReference<String?>): List<Double> {
        val current = AtomicReference<HttpURLConnection?>()
        return closingOnCancel(onCancel = { current.get()?.disconnect() }) {
            val rtts = mutableListOf<Double>()
            for (sample in 1..LATENCY_SAMPLES) {
                ensureActive()
                latencySample(colo, current)?.let(rtts::add)
                if (sample == LATENCY_TRIES && rtts.isEmpty()) break
            }
            rtts
        }
    }

    /**
     * One small request; its time to the first answer is the round trip. Notes the data centre that answered, and its
     * connection in [current], so it can be ended.
     */
    private fun latencySample(
        colo: AtomicReference<String?>,
        current: AtomicReference<HttpURLConnection?>,
    ): Double? = try {
        val started = System.nanoTime()
        val connection = open("$base/__down?bytes=0")
        current.set(connection)
        try {
            connection.responseCode
            val millis = (System.nanoTime() - started) / NANOS_PER_MILLI.toDouble()
            // The data centre's code, such as "DUB": in its own header, or at the end of the request id.
            val code = connection.getHeaderField(COLO_HEADER)
                ?: connection.getHeaderField(RAY_HEADER)?.substringAfterLast('-', "")
            code?.take(MAX_COLO)?.filter(Char::isLetterOrDigit)?.ifEmpty { null }?.let(colo::set)
            connection.inputStream.use { it.readBytes() }
            millis
        } finally {
            connection.disconnect()
        }
    } catch (_: IOException) {
        null
    }

    /**
     * Moves data in one direction over several connections at once for [durationMillis], or until [limit]
     * bytes, sampling the total every [SAMPLE_MILLIS] for [onSpeed]. Returns the steady speed, or null when
     * nothing got through in time.
     *
     * Only data that really crossed the network counts: downloads as they arrive, uploads once the server has
     * confirmed the whole request. Counting uploads as they are written would count data that is only sitting in
     * the phone's send buffers, which on mobile networks can hold seconds' worth, and the speed would read as
     * nothing once those buffers are full. At the time limit, transfers still in progress are cut off.
     */
    private suspend fun transfer(
        upload: Boolean,
        used: AtomicLong,
        limit: Long,
        onSpeed: suspend (Double) -> Unit,
    ): Double? = coroutineScope {
        val counted = AtomicLong()
        val started = System.nanoTime()
        val deadline = started + durationMillis * NANOS_PER_MILLI
        val open: MutableSet<HttpURLConnection> = ConcurrentHashMap.newKeySet()
        // Bytes promised to uploads already under way, so together they never pass the limit.
        val reserved = AtomicLong()
        fun reserve(wanted: Int): Int {
            while (true) {
                val now = reserved.get()
                val size = minOf(wanted.toLong(), limit - now).toInt()
                if (size <= 0) return 0
                if (reserved.compareAndSet(now, now + size)) return size
            }
        }
        fun more() = System.nanoTime() < deadline && counted.get() < limit
        // Stopping the test disconnects every transfer at once; blocking reads and writes would not notice.
        closingOnCancel(onCancel = { open.forEach { it.disconnect() } }) {
            val workers = (1..STREAMS).map {
                launch(Dispatchers.IO) {
                    var chunk = UPLOAD_FIRST_CHUNK_BYTES
                    val going = { isActive && more() }
                    while (going()) {
                        try {
                            if (upload) {
                                val size = reserve(chunk)
                                if (size == 0) break
                                val begun = System.nanoTime()
                                uploadOnce(size, open, used, going)
                                if (System.nanoTime() <= deadline) counted.addAndGet(size.toLong())
                                // Requests that finish quickly grow, so fast links are not slowed by request overhead
                                // and slow ones still finish requests within the time.
                                if (System.nanoTime() - begun < FAST_REQUEST_NANOS) {
                                    chunk = (chunk * 2).coerceAtMost(UPLOAD_MAX_CHUNK_BYTES)
                                }
                            } else {
                                downloadOnce(counted, used, open, going)
                            }
                        } catch (_: IOException) {
                            if (going()) delay(RETRY_MILLIS)
                        }
                    }
                }
            }
            // At the time limit, whatever is still in progress is cut off rather than waited for.
            val cutoff = launch {
                delay(durationMillis)
                open.forEach { it.disconnect() }
            }
            val samples = mutableListOf(0L to 0L)
            while (workers.any { it.isActive }) {
                // Until the next sample, or the end: waiting on when all is through would count as time without data.
                withTimeoutOrNull(SAMPLE_MILLIS) { workers.joinAll() }
                val now = ((System.nanoTime() - started) / NANOS_PER_MILLI).coerceAtMost(durationMillis)
                samples += now to counted.get()
                onSpeed(megabitsPerSecond(counted.get(), now))
            }
            cutoff.cancel()
            if (counted.get() == 0L) null else steadySpeed(samples, warmupMillis)
        }
    }

    private fun downloadOnce(
        counted: AtomicLong,
        used: AtomicLong,
        open: MutableSet<HttpURLConnection>,
        more: () -> Boolean,
    ) {
        val connection = open("$base/__down?bytes=$DOWNLOAD_CHUNK_BYTES")
        open += connection
        try {
            connection.inputStream.use { input ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (more()) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    counted.addAndGet(read.toLong())
                    used.addAndGet(read.toLong())
                }
            }
        } finally {
            open -= connection
            connection.disconnect()
        }
    }

    /**
     * Uploads [size] bytes in one request and returns once the server has answered for all of them. Stops
     * writing (with an [IOException]) as soon as [going] turns false.
     */
    private fun uploadOnce(size: Int, open: MutableSet<HttpURLConnection>, used: AtomicLong, going: () -> Boolean) {
        val connection = open("$base/__up")
        open += connection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(size)
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.outputStream.use { output ->
                var left = size
                while (left > 0) {
                    if (!going()) throw IOException("Stopped")
                    val part = minOf(left, UPLOAD_PAYLOAD.size)
                    output.write(UPLOAD_PAYLOAD, 0, part)
                    left -= part
                    used.addAndGet(part.toLong())
                }
            }
            val code = connection.responseCode
            if (code !in HTTP_OK_RANGE) throw IOException("Upload answered $code")
            connection.inputStream.use { it.readBytes() }
        } finally {
            open -= connection
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MILLIS
        readTimeout = TIMEOUT_MILLIS
        useCaches = false
        // A plain name; nothing about the user or device is sent.
        setRequestProperty("User-Agent", "MeerkatToolbox")
    }

    companion object {
        const val CLOUDFLARE = "https://speed.cloudflare.com"

        /** At most this much data in each direction, so a fast or metered connection is not drained. */
        const val DOWNLOAD_LIMIT_BYTES = 200L * 1024 * 1024
        const val UPLOAD_LIMIT_BYTES = 60L * 1024 * 1024

        private const val COLO_HEADER = "colo"
        private const val RAY_HEADER = "cf-ray"
        private const val MAX_COLO = 8
        private const val LATENCY_SAMPLES = 11

        /** After so many without any answer there is no use in asking on. */
        private const val LATENCY_TRIES = 2
        private const val STREAMS = 4
        private const val DURATION_MILLIS = 8_000L
        private const val SAMPLE_MILLIS = 200L
        private const val WARMUP_MILLIS = 1_500L
        private const val RETRY_MILLIS = 300L
        private const val TIMEOUT_MILLIS = 10_000
        private const val DOWNLOAD_CHUNK_BYTES = 25_000_000
        private const val UPLOAD_FIRST_CHUNK_BYTES = 256 * 1024
        private const val UPLOAD_MAX_CHUNK_BYTES = 8 * 1024 * 1024
        private const val FAST_REQUEST_NANOS = 1_000_000_000L
        private val HTTP_OK_RANGE = 200..299
        private const val BUFFER_BYTES = 64 * 1024
        private const val NANOS_PER_MILLI = 1_000_000L

        // Random bytes, so nothing on the way can compress them and make the upload look faster.
        private val UPLOAD_PAYLOAD = ByteArray(BUFFER_BYTES).also { Random(1).nextBytes(it) }
    }
}
