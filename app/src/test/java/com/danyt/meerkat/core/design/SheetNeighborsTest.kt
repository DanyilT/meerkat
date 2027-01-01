package com.danyt.meerkat.core.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SheetNeighborsTest {
    private val opened = mutableListOf<Int>()

    private fun at(index: Int, count: Int = 3) = SheetNeighbors(key = "it", index, count) { opened += it }

    @Test
    fun `there is a way to both sides, except at the ends`() {
        at(1).run {
            previous?.invoke()
            next?.invoke()
        }
        assertEquals(listOf(0, 2), opened)
        assertNull(at(0).previous)
        assertNull(at(2).next)
    }
}
