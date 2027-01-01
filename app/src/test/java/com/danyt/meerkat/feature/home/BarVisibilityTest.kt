package com.danyt.meerkat.feature.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarVisibilityTest {
    private val bar = BarVisibility(slack = 10f)

    @Test
    fun `scrolling down takes it away, and scrolling up brings it back`() {
        bar.moved(-30f)
        assertFalse(bar.isShown)
        bar.moved(30f)
        assertTrue(bar.isShown)
    }

    @Test
    fun `it goes by the whole way, however small the steps are`() {
        repeat(10) { bar.moved(-1f) }
        assertTrue(bar.isShown)
        bar.moved(-1f)
        assertFalse(bar.isShown)
    }

    @Test
    fun `after a long way down, a short one up is enough`() {
        repeat(100) { bar.moved(-50f) }
        bar.moved(6f)
        assertFalse(bar.isShown)
        bar.moved(6f)
        assertTrue(bar.isShown)
    }

    @Test
    fun `a finger that trembles changes nothing`() {
        repeat(50) {
            bar.moved(-4f)
            bar.moved(4f)
        }
        assertTrue(bar.isShown)
    }

    @Test
    fun `a list that does not move, as at its end, changes nothing`() {
        bar.moved(-30f)
        repeat(20) { bar.moved(0f) }
        assertFalse(bar.isShown)
    }

    @Test
    fun `once it was brought back, what was before does not count`() {
        bar.moved(-30f)
        bar.show()
        assertTrue(bar.isShown)
        bar.moved(-6f)
        assertTrue(bar.isShown)
    }
}
