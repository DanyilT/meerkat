package com.danyt.meerkat.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test

class TileWindowTest {

    // The tiles are 2000 px high, and those from 500 to 1500 are in sight.
    private val inSight = Reach(500, 1500)
    private val end = 2000

    @Test
    fun `what is in sight needs no scrolling`() {
        assertEquals(0, inSight.distanceTo(Reach(500, 1500)))
        assertEquals(0, inSight.distanceTo(Reach(700, 900)))
    }

    @Test
    fun `it scrolls as little as it takes`() {
        assertEquals("up", -100, inSight.distanceTo(Reach(400, 600)))
        assertEquals("down", 200, inSight.distanceTo(Reach(1400, 1700)))
        assertEquals("from far below", 800, inSight.distanceTo(Reach(2000, 2300)))
    }

    @Test
    fun `of something higher than the screen the upper part is shown`() {
        assertEquals(700, inSight.distanceTo(Reach(1200, 2900)))
        assertEquals(-200, inSight.distanceTo(Reach(300, 1900)))
    }

    @Test
    fun `a tile within what is in sight is not over the edge`() {
        assertEquals(0f, inSight.overshoot(Reach(600, 800), pulled = -300f, end), 0f)
        assertEquals(0f, inSight.overshoot(Reach(1300, 1500), pulled = 300f, end), 0f)
    }

    @Test
    fun `over the edge it counts how far, up or down`() {
        assertEquals(-40f, inSight.overshoot(Reach(460, 660), pulled = -300f, end), 0f)
        assertEquals(60f, inSight.overshoot(Reach(1360, 1560), pulled = 300f, end), 0f)
    }

    @Test
    fun `only as far as the finger has taken it there`() {
        val cutOff = Reach(1400, 1600)
        assertEquals("picked up like that", 0f, inSight.overshoot(cutOff, pulled = 0f, end), 0f)
        assertEquals("moved a little", 10f, inSight.overshoot(cutOff, pulled = 10f, end), 0f)
        assertEquals("moved the other way", 0f, inSight.overshoot(cutOff, pulled = -30f, end), 0f)
    }

    @Test
    fun `there is nothing to scroll to before the first tile and after the last one`() {
        assertEquals(0f, Reach(0, 1000).overshoot(Reach(-80, 120), pulled = -300f, end), 0f)
        assertEquals(0f, Reach(1000, 2000).overshoot(Reach(1900, 2100), pulled = 300f, end), 0f)
    }
}
