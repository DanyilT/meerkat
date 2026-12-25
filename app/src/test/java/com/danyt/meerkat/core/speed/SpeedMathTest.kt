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
    fun steadySpeedWithLittleLeftAfterTheWarmup() {
        // A gigabit that reached the data limit at 1.7 s: the last 0.1 s alone say nothing.
        val samples = listOf(0L to 0L, 800L to 100_000_000L, 1_600L to 200_000_000L, 1_700L to 209_700_000L)
        assertEquals(986.8, steadySpeed(samples, warmupMillis = 1_500)!!, 0.1)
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
