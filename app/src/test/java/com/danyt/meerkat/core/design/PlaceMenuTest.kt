package com.danyt.meerkat.core.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceMenuTest {
    /** In a sheet from 100 to 1000, with the number that opens the list at 150. A row is 30 high, with 5 around all. */
    private fun at(current: Int, count: Int = 40, center: Int = 150, top: Int = 100, bottom: Int = 1_000) =
        layoutPlaces(count, current, center, top, bottom, row = 30, inset = 5)

    /** Where the current number begins, when the list is not scrolled. */
    private fun PlacesLayout.yOf(place: Int) = top + 5 + (place - first) * 30 - hidden

    /** How far the list can be scrolled at most, with [count] numbers in it. */
    private fun PlacesLayout.mostScrolled(count: Int) = (5 + count * 30 + after - height).coerceAtLeast(0)

    @Test
    fun `the current number is where the list was opened, also at the end`() {
        listOf(1, 2, 3, 5, 14, 40).forEach { count ->
            (0 until count).forEach { current ->
                val list = at(current, count)
                assertEquals("$current of $count", 135, list.yOf(current))
                assertTrue("$current of $count", list.first * 30 + list.hidden <= list.mostScrolled(count))
            }
        }
    }

    @Test
    fun `it never stands out of the sheet`() {
        for (current in 0..39) {
            for (center in 90..850 step 25) {
                val list = at(current, center = center)
                assertTrue("$current at $center", list.top >= 100 && list.top + list.height <= 1_000)
                assertTrue(list.first >= 0 && list.hidden in 0..29)
                assertTrue("$current at $center", list.height >= 115)
            }
        }
    }

    @Test
    fun `those before it are seen as far as there is room`() {
        // There are 30 between the edge and the number, which is one of them.
        assertEquals(PlacesLayout(top = 100, height = 205, first = 6, hidden = 0, after = 5), at(7))
        // With only 20 the first of them is cut off, which says that there are others.
        assertEquals(PlacesLayout(top = 100, height = 205, first = 6, hidden = 10, after = 5), at(7, center = 140))
        // With much room there are about as many above it as below.
        assertEquals(PlacesLayout(top = 340, height = 205, first = 4, hidden = 0, after = 5), at(7, center = 450))
    }

    @Test
    fun `the first one has nothing above it, and the last one something to scroll in`() {
        assertEquals(PlacesLayout(top = 130, height = 205, first = 0, hidden = 0, after = 5), at(0))
        assertEquals(PlacesLayout(top = 130, height = 100, first = 0, hidden = 0, after = 5), at(0, count = 3))
        assertEquals(PlacesLayout(top = 100, height = 145, first = 38, hidden = 0, after = 80), at(39))
    }

    @Test
    fun `a low sheet has a lower list`() {
        assertEquals(140, at(7, bottom = 240).height)
    }
}
