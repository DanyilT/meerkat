package com.danyt.meerkat.core.design

import org.junit.Assert.assertEquals
import org.junit.Test

class FitColumnsTest {
    @Test
    fun `columns that fit keep their width`() {
        assertEquals(listOf(50f, 20f, 30f), fitColumns(listOf(50f, 20f, 30f), available = 300f))
    }

    @Test
    fun `short columns get what they need and the long one the rest`() {
        assertEquals(listOf(80f, 60f, 160f), fitColumns(listOf(80f, 60f, 2_000f), available = 300f))
        // 110 is more than a third, but not more than half of what the narrow one leaves.
        assertEquals(listOf(40f, 110f, 150f), fitColumns(listOf(40f, 110f, 900f), available = 300f))
    }

    @Test
    fun `several long columns share alike`() {
        assertEquals(listOf(100f, 100f, 100f), fitColumns(listOf(500f, 400f, 900f), available = 300f))
        assertEquals(listOf(140f, 20f, 140f), fitColumns(listOf(500f, 20f, 900f), available = 300f))
    }

    @Test
    fun `empty columns and no room at all still give usable widths`() {
        assertEquals(listOf(1f, 30f), fitColumns(listOf(0f, 30f), available = 300f))
        assertEquals(listOf(1f, 1f), fitColumns(listOf(20f, 30f), available = -10f))
        assertEquals(emptyList<Float>(), fitColumns(emptyList(), available = 300f))
    }
}
