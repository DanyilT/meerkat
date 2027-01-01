package com.danyt.meerkat.core.design

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class AttachedPositionTest {
    /** Where a menu of 200 x 400 stands that belongs to [anchor], on a screen of 500 pixels in width. */
    private fun place(anchor: IntRect, height: Int = 1_000, atStart: Boolean = true) =
        AttachedPosition(gap = 4, top = 50, atStart, side = 8)
            .calculatePosition(anchor, IntSize(500, height), LayoutDirection.Ltr, IntSize(200, 400))

    @Test
    fun `below the anchor, or else above it`() {
        assertEquals(IntOffset(100, 324), place(IntRect(100, 300, 180, 320)))
        assertEquals(IntOffset(100, 296), place(IntRect(100, 700, 180, 720)))
        assertEquals("right edges aligned", IntOffset(280, 324), place(IntRect(400, 300, 480, 320), atStart = false))
        assertEquals("it stays on the screen", IntOffset(292, 324), place(IntRect(400, 300, 480, 320)))
    }

    @Test
    fun `next to a word when there is no room above and below`() {
        assertEquals(IntOffset(184, 110), place(IntRect(100, 300, 180, 320), height = 600))
        assertEquals("on its left", IntOffset(196, 200), place(IntRect(400, 400, 480, 420), height = 600))
        assertEquals("over a long one", IntOffset(100, 50), place(IntRect(100, 300, 480, 320), height = 600))
        // Other menus belong to a whole row, which has no room next to it.
        assertEquals(IntOffset(8, 50), place(IntRect(100, 300, 180, 320), height = 600, atStart = false))
    }
}
