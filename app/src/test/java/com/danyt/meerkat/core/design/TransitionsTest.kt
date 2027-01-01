package com.danyt.meerkat.core.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitionsTest {
    @Test
    fun `parts stand below each other with the same space between them`() {
        assertEquals(listOf(0, 60, 120, 170), stacked(listOf(50, 50, 50), listOf(1f, 1f, 1f), gap = 10f))
    }

    @Test
    fun `without parts there is nothing`() {
        assertEquals(listOf(0), stacked(emptyList(), emptyList(), gap = 10f))
    }

    @Test
    fun `a part that is not there takes no space`() {
        assertEquals(listOf(0, 50, 60, 110), stacked(listOf(50, 0, 50), listOf(1f, 0f, 1f), gap = 10f))
        assertEquals(listOf(0, 0, 50), stacked(listOf(0, 50), listOf(0f, 1f), gap = 10f))
        assertEquals(listOf(0, 50, 50), stacked(listOf(50, 0), listOf(1f, 0f), gap = 10f))
    }

    @Test
    fun `nothing jumps while a part unfolds`() {
        // Wherever it stands among the others, and also when two of them come at once.
        listOf(listOf(0), listOf(1), listOf(2), listOf(0, 1), listOf(1, 2), listOf(0, 1, 2)).forEach { unfolding ->
            var before = -1
            for (step in 0..100) {
                val shares = List(3) { if (it in unfolding) step / 100f else 1f }
                val end = stacked(shares.map { (it * 100).toInt() }, shares, gap = 12f).last()
                if (before >= 0) assertTrue("$unfolding at $step: $before to $end", end - before in 0..8)
                before = end
            }
            assertEquals(324, before)
        }
    }

    private fun widths(weights: List<Float>, shares: List<Float>) =
        spread(width = 430, weights, shares, gap = 10f).map { it.last - it.first }

    @Test
    fun `buttons share the width`() {
        assertEquals(listOf(0..430), spread(430, listOf(1f), listOf(1f), gap = 10f))
        assertEquals(listOf(0..210, 220..430), spread(430, listOf(1f, 1f), listOf(1f, 1f), gap = 10f))
        // The first of three is as wide as the other two, but for the space between them.
        assertEquals(listOf(205, 103, 102), widths(listOf(2f, 1f, 1f), listOf(1f, 1f, 1f)))
        assertEquals(listOf(100, 100, 100, 100), widths(List(4) { 1f }, List(4) { 1f }))
    }

    @Test
    fun `a button that comes in takes its room little by little`() {
        assertEquals(listOf(430, 0), widths(listOf(1f, 1f), listOf(1f, 0f)))
        var before = 0
        for (step in 1..20) {
            val places = spread(430, listOf(1f, 1f), listOf(1f, step / 20f), gap = 10f)
            assertEquals(430, places.last().last)
            val width = places.last().run { last - first }
            assertTrue(width > before)
            before = width
        }
        assertEquals(210, before)
    }

    @Test
    fun `a first button that is not there leaves no gap`() {
        assertEquals(listOf(0..0, 0..430), spread(430, listOf(1f, 1f), listOf(0f, 1f), gap = 10f))
    }

    @Test
    fun `of more than two buttons one at most says its text`() {
        assertEquals(setOf("a"), speakers(listOf("a"), asked = null))
        assertEquals(setOf("a", "b"), speakers(listOf("a", "b"), asked = null))
        assertEquals(setOf("a"), speakers(listOf("a", "b", "c"), asked = null))
        assertEquals(emptySet<Any>(), speakers(listOf("a", "b", "c", "d"), asked = null))
    }

    @Test
    fun `the one that is held says its text instead`() {
        assertEquals(setOf("c"), speakers(listOf("a", "b", "c"), asked = "c"))
        assertEquals(setOf("c"), speakers(listOf("a", "b", "c", "d"), asked = "c"))
        // It has gone meanwhile.
        assertEquals(setOf("a"), speakers(listOf("a", "b", "d"), asked = "c"))
        assertEquals(setOf("a", "b"), speakers(listOf("a", "b"), asked = "c"))
    }

    @Test
    fun `no button is ever narrower than nothing`() {
        for (width in 0..60 step 5) {
            val places = spread(width, listOf(1f, 3f, 1f, 1f), listOf(1f, 1f, 0.5f, 1f), gap = 20f)
            assertTrue("$width: $places", places.all { it.last >= it.first && it.first >= 0 })
        }
    }

    @Test
    fun `it takes two of the four spaces`() {
        assertEquals(listOf(103, 205, 102), widths(listOf(1f, 2f, 1f), listOf(1f, 1f, 1f)))
        assertEquals(listOf(67, 66, 200, 67), widths(listOf(1f, 1f, 3f, 1f), List(4) { 1f }))
    }
}
