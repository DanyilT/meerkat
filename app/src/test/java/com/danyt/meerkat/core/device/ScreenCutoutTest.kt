package com.danyt.meerkat.core.device

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenCutoutTest {

    /** A punch hole near the top left of the upright screen. */
    private val upright = ScreenCutout(left = 0.1f, top = 0.02f, right = 0.2f, bottom = 0.06f)

    @Test
    fun uprightScreenIsKept() {
        assertEquals(upright, upright(0.1f, 0.02f, 0.2f, 0.06f, Surface.ROTATION_0))
    }

    @Test
    fun turnedScreensAreTurnedBack() {
        // Turned a quarter anticlockwise, the upright top edge is on the left and its left edge at the bottom.
        assertCutout(upright(0.02f, 0.8f, 0.06f, 0.9f, Surface.ROTATION_90))
        // Turned a quarter clockwise, the upright top edge is on the right and its left edge at the top.
        assertCutout(upright(0.94f, 0.1f, 0.98f, 0.2f, Surface.ROTATION_270))
        // Upside down, the hole is near the bottom right.
        assertCutout(upright(0.8f, 0.94f, 0.9f, 0.98f, Surface.ROTATION_180))
    }

    private fun assertCutout(actual: ScreenCutout) {
        assertEquals(upright.left, actual.left, DELTA)
        assertEquals(upright.top, actual.top, DELTA)
        assertEquals(upright.right, actual.right, DELTA)
        assertEquals(upright.bottom, actual.bottom, DELTA)
    }

    private companion object {
        const val DELTA = 0.0001f
    }
}
