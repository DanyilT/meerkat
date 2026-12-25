package com.danyt.meerkat.core.speed

import kotlin.math.abs

/** Which part of a speed test is running. */
enum class SpeedPhase { Latency, Download, Upload, Done }

/**
 * Where a speed test is, as it runs. Speeds are in megabits per second, times in milliseconds.
 *
 * @property current the speed of the transfer running now, for a live gauge; null between transfers.
 * @property download the finished download result, once known.
 * @property upload the finished upload result, once known.
 * @property latency the typical round-trip time (median), once known.
 * @property jitter the average change between consecutive round-trip times.
 * @property bytes data moved so far in both directions, for the user's data allowance.
 * @property server where the test ran, such as a Cloudflare data centre code or the other device's address.
 */
data class SpeedProgress(
    val phase: SpeedPhase,
    val current: Double? = null,
    val download: Double? = null,
    val upload: Double? = null,
    val latency: Double? = null,
    val jitter: Double? = null,
    val bytes: Long = 0,
    val server: String? = null,
)

/** A speed in megabits per second, from [bytes] moved in [millis]. Zero for no time. */
fun megabitsPerSecond(bytes: Long, millis: Long): Double = if (millis <= 0) 0.0 else bytes * BITS / 1_000.0 / millis

/**
 * The speed of a transfer from samples of (time in milliseconds since start, total bytes so far). The first
 * [warmupMillis] are left out, since TCP starts slowly and would pull the result down. Where little is left after
 * them, as on a fast connection that is through early, the whole run counts: one piece of data more or less would
 * decide otherwise.
 */
fun steadySpeed(samples: List<Pair<Long, Long>>, warmupMillis: Long): Double? {
    if (samples.size < 2) return null
    val end = samples.last()
    val start = samples.firstOrNull { it.first >= warmupMillis && end.first - it.first >= MIN_STEADY_MILLIS }
        ?: samples.first()
    return megabitsPerSecond(end.second - start.second, end.first - start.first)
}

/** The median of [values], or null when there are none. */
fun median(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
}

/** The average change between consecutive [values], or null for fewer than two. */
fun jitter(values: List<Double>): Double? =
    values.zipWithNext { a, b -> abs(b - a) }.takeIf { it.isNotEmpty() }?.average()

private const val BITS = 8.0
private const val MIN_STEADY_MILLIS = 1_000L
