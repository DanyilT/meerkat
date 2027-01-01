package com.danyt.meerkat.core.design

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceMenuTest {
    /** On a screen from 100 to 1000, with the number that opens the list at 500. A row is 30 high, with 5 around. */
    private fun at(current: Int, count: Int = 40, center: Int = 500, top: Int = 100, bottom: Int = 1_000) =
        layoutPlaces(count, current, center, top, bottom, row = 30, inset = 5)

    /** Where a number begins, when the list is not scrolled. */
    private fun PlacesLayout.yOf(place: Int) = top + 5 + (place - first) * 30 - hidden

    private val PlacesLayout.bottom get() = top + height

    @Test
    fun `there is as much above the current number as below it`() {
        for (current in 3..36) {
            val list = at(current)
            assertEquals("$current", 485, list.yOf(current))
            assertEquals("$current", 500 - list.top, list.bottom - 500, 1)
            assertEquals(205, list.height)
        }
    }

    private fun assertEquals(message: String, expected: Int, actual: Int, delta: Int) =
        assertTrue("$message: $expected and $actual", abs(expected - actual) <= delta)

    @Test
    fun `the numbers are cut off at both ends, which says that there are others`() {
        assertEquals(PlacesLayout(top = 398, height = 205, first = 4, hidden = 8), at(7))
    }

    @Test
    fun `at the ends there are more on the other side`() {
        assertEquals(PlacesLayout(top = 480, height = 205, first = 0, hidden = 0), at(0))
        assertEquals(PlacesLayout(top = 450, height = 205, first = 0, hidden = 0), at(1))
        assertEquals(PlacesLayout(top = 315, height = 205, first = 33, hidden = 15), at(39))
        // A few of them are there as a whole.
        assertEquals(PlacesLayout(top = 480, height = 100, first = 0, hidden = 0), at(0, count = 3))
        assertEquals(PlacesLayout(top = 420, height = 100, first = 0, hidden = 0), at(2, count = 3))
    }

    @Test
    fun `the current number is where the list was opened, where there is room for that`() {
        listOf(1, 2, 3, 5, 14, 40).forEach { count ->
            (0 until count).forEach { current ->
                assertEquals("$current of $count", 485, at(current, count).yOf(current))
            }
        }
        // Near the upper edge, too, as long as there are enough below it.
        (0..36).forEach { current -> assertEquals("$current", 135, at(current, center = 150).yOf(current)) }
    }

    @Test
    fun `near the upper edge the last ones stand as little lower as they have to`() {
        // There is one row above the number, and three and a half are the least.
        assertEquals(listOf(135, 150, 180), (37..39).map { at(it, center = 150).yOf(it) })
        assertEquals(listOf(135, 135, 165), (0..2).map { at(it, count = 3, center = 150).yOf(it) })
    }

    @Test
    fun `there is never anything empty above the first number or below the last one`() {
        listOf(1, 2, 3, 4, 5, 14, 40).forEach { count ->
            (0 until count).forEach { current ->
                for (center in 90..990 step 25) {
                    val list = at(current, count, center)
                    val about = "$current of $count at $center"
                    assertTrue(about, list.yOf(0) <= list.top + 5)
                    assertTrue(about, list.yOf(count - 1) + 30 >= list.bottom - 5)
                    assertTrue(about, list.first >= 0 && list.hidden in 0..29)
                }
            }
        }
    }

    @Test
    fun `it stays on the screen with the current number in sight`() {
        for (current in 0..39) {
            for (center in 90..850 step 25) {
                val list = at(current, center = center)
                val about = "$current at $center"
                assertTrue(about, list.top >= 100 && list.bottom <= 1_000)
                assertTrue(about, list.height >= 115)
                assertTrue(about, list.yOf(current) >= list.top && list.yOf(current) + 30 <= list.bottom)
            }
        }
    }

    @Test
    fun `a low screen has a lower list`() {
        assertEquals(140, at(7, center = 150, bottom = 240).height)
    }

    @Test
    fun `there is always one number to be seen, however little room there is`() {
        for (bottom in 0..200 step 10) assertTrue("$bottom", at(7, center = 150, bottom = bottom).height >= 40)
    }
}
