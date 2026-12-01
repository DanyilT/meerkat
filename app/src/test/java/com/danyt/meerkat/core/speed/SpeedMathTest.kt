package com.danyt.meerkat.core.speed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedMathTest {

    @Test
    fun megabits() {
        // 12.5 MB in one second is 100 Mbit/s.
        assertEquals(100.0, megabitsPerSecond(12_500_000, 1_000), 0.001)
        assertEquals(0.0, megabitsPerSecond(1_000, 0), 0.0)
    }

    @Test
    fun steadySpeedLeavesOutTheWarmup() {
        // A slow first second, then 10 MB per second.
        val samples = listOf(0L to 0L, 1_000L to 1_000_000L, 2_000L to 11_000_000L, 3_000L to 21_000_000L)
        assertEquals(80.0, steadySpeed(samples, warmupMillis = 1_000)!!, 0.001)
        assertNull(steadySpeed(listOf(0L to 0L), warmupMillis = 1_000))
    }

    @Test
    fun steadySpeedWithAShortRun() {
        // Shorter than the warmup: the whole run counts.
        val samples = listOf(0L to 0L, 500L to 6_250_000L)
        assertEquals(100.0, steadySpeed(samples, warmupMillis = 1_000)!!, 0.001)
    }

    @Test
    fun medianAndJitter() {
        assertEquals(12.0, median(listOf(30.0, 12.0, 10.0))!!, 0.0)
        assertEquals(11.0, median(listOf(10.0, 12.0))!!, 0.0)
        assertNull(median(emptyList()))
        assertEquals(3.0, jitter(listOf(10.0, 14.0, 12.0))!!, 0.0)
        assertNull(jitter(listOf(10.0)))
    }
}
