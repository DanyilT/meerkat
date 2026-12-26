package com.danyt.meerkat.feature.home

import com.danyt.meerkat.core.design.TileSize.Large
import com.danyt.meerkat.core.design.TileSize.Small
import com.danyt.meerkat.core.design.TileSize.Wide
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TileGridMathTest {

    // Four units of 50 px with a 10 px gap: units start at 0, 60, 120, and 180; a large tile is 110 px.
    private val grid = TileGridMath(columns = 4, unitPx = 50, gapPx = 10)

    @Test
    fun `large tiles run two across, then down`() {
        val cells = grid.place(listOf(Large, Large, Large))
        assertEquals(GridCell(0, 0, 2, 2), cells[0])
        assertEquals(GridCell(2, 0, 2, 2), cells[1])
        assertEquals(GridCell(0, 2, 2, 2), cells[2])
        assertEquals(110, grid.spanPx(2))
        assertEquals(230, grid.heightPx(cells))
    }

    @Test
    fun `smaller tiles fill the space beside a large one`() {
        val cells = grid.place(listOf(Large, Small, Small, Wide, Large))
        assertEquals(GridCell(0, 0, 2, 2), cells[0])
        assertEquals(GridCell(2, 0, 1, 1), cells[1])
        assertEquals(GridCell(3, 0, 1, 1), cells[2])
        assertEquals(GridCell(2, 1, 2, 1), cells[3])
        assertEquals(GridCell(0, 2, 2, 2), cells[4])
    }

    @Test
    fun `a small tile can fill a gap left earlier`() {
        // A small tile, a large one beside it, then a wide one that only fits below both.
        val cells = grid.place(listOf(Small, Large, Wide, Small))
        assertEquals(GridCell(0, 0, 1, 1), cells[0])
        assertEquals(GridCell(1, 0, 2, 2), cells[1])
        assertEquals(GridCell(0, 2, 2, 1), cells[2])
        // The unit at column 3, row 0 is free, so the last small tile goes there.
        assertEquals(GridCell(3, 0, 1, 1), cells[3])
    }

    @Test
    fun `something above a tile is centered over it, but stays within the grid`() {
        val (first, second, third, last) = grid.place(listOf(Small, Small, Small, Small))
        assertEquals("the middle of 60 to 110 is that of 30 to 140", 30, grid.xOver(second, 2))
        assertEquals(90, grid.xOver(third, 2))
        assertEquals("not past the left edge", 0, grid.xOver(first, 2))
        assertEquals("nor past the right one", 120, grid.xOver(last, 2))
        val (left, right) = grid.place(listOf(Large, Wide))
        assertEquals("in line with a tile of the same width", 0, grid.xOver(left, 2))
        assertEquals(120, grid.xOver(right, 2))
        assertEquals("wider than the grid", 0, grid.xOver(right, 6))
    }

    @Test
    fun `height is zero for an empty grid`() {
        assertEquals(0, grid.heightPx(emptyList()))
        assertEquals(50, grid.heightPx(grid.place(listOf(Wide))))
    }

    @Test
    fun `a tile that has not moved stays where it is`() {
        val sizes = listOf(Large, Large, Small, Small)
        for (index in sizes.indices) assertEquals(index, grid.targetIndex(sizes, index, 0, 0))
    }

    @Test
    fun `the target is the place that would hold the dragged tile's center`() {
        val sizes = listOf(Large, Large, Small, Small)
        // The first large tile's center is at 55; dragged 120 right it is over the second one's place.
        assertEquals(1, grid.targetIndex(sizes, from = 0, dragX = 120, dragY = 0))
        // The small tile at the start of the third row, dragged up into the top left corner.
        assertEquals(0, grid.targetIndex(sizes, from = 2, dragX = 20, dragY = -100))
    }

    @Test
    fun `a swap with a tile of another size does not flip back`() {
        // A small tile right of a large one, dragged left so its center is at x = 25.
        assertEquals(0, grid.targetIndex(listOf(Large, Small), from = 1, dragX = -120, dragY = 0))
        // Now first, with the large tile beside it; the center is still at 25, over its own new place.
        assertEquals(0, grid.targetIndex(listOf(Small, Large), from = 0, dragX = 0, dragY = 0))
        // Over the large tile's left edge (x = 65) it would not fit there, so nothing moves.
        assertEquals(1, grid.targetIndex(listOf(Large, Small), from = 1, dragX = -80, dragY = 0))
    }

    @Test
    fun `the empty end of the last row means last`() {
        // Five large tiles leave the bottom right empty; the first one dropped there goes last.
        val sizes = listOf(Large, Large, Large, Large, Large)
        assertEquals(4, grid.targetIndex(sizes, from = 0, dragX = 120, dragY = 240))
    }

    @Test
    fun `dropping below every tile means last, above means first`() {
        val sizes = listOf(Large, Large, Small)
        assertEquals(2, grid.targetIndex(sizes, from = 0, dragX = 0, dragY = 1_000))
        assertEquals(0, grid.targetIndex(sizes, from = 2, dragX = 0, dragY = -1_000))
    }

    @Test
    fun `fit gives two units for every large tile that fits`() {
        assertEquals(4, TileGridMath.fit(widthPx = 300, minLargeTilePx = 170, gapPx = 12).columns)
        assertEquals(4, TileGridMath.fit(widthPx = 100, minLargeTilePx = 170, gapPx = 12).columns)
        assertEquals(8, TileGridMath.fit(widthPx = 800, minLargeTilePx = 170, gapPx = 12).columns)
        assertEquals(12, TileGridMath.fit(widthPx = 5_000, minLargeTilePx = 170, gapPx = 12).columns)
    }

    @Test
    fun `fit sizes units to fill the width`() {
        val fitted = TileGridMath.fit(widthPx = 352, minLargeTilePx = 170, gapPx = 12)
        assertEquals(4, fitted.columns)
        assertEquals(79, fitted.unitPx)
        assertEquals(170, fitted.spanPx(2))
    }

    @Test
    fun `moved shifts the items in between`() {
        val list = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), list.moved(0, 2))
        assertEquals(listOf("d", "a", "b", "c"), list.moved(3, 0))
    }

    @Test
    fun `moved ignores no-op and out-of-range moves`() {
        val list = listOf("a", "b", "c")
        assertSame(list, list.moved(1, 1))
        assertSame(list, list.moved(-1, 2))
        assertSame(list, list.moved(0, 3))
    }

    @Test
    fun `a small tile that has come far finds a place among large ones, wherever it is`() {
        // Three rows of large tiles, 120 px each, and below them four small ones.
        val sizes = List(6) { Large } + List(4) { Small }
        for (from in 6..9) for (dragY in -360..-60 step 7) for (dragX in listOf(-40, 0, 25)) {
            val cell = grid.place(sizes)[from]
            val to = grid.targetIndex(sizes, from, dragX, dragY)
            val place = grid.place(sizes.moved(from, to))[to]
            val away = abs(grid.y(place) - (grid.y(cell) + dragY))
            assertTrue("$from by $dragX, $dragY goes to $to, $away px away", away <= 110)
        }
    }

    @Test
    fun `and stays there until it is taken further`() {
        val sizes = List(6) { Large } + List(4) { Small }
        // The second small one, straight up: over the right half of a large tile, where no place would hold it.
        val to = grid.targetIndex(sizes, 7, 0, -360)
        val now = sizes.moved(7, to)
        val (before, after) = grid.place(sizes)[7] to grid.place(now)[to]
        val dragX = grid.x(before) - grid.x(after)
        val dragY = grid.y(before) - 360 - grid.y(after)
        assertEquals(to, grid.targetIndex(now, to, dragX, dragY))
        assertEquals("not far from where it was, it goes back there", 7, grid.targetIndex(sizes, 7, 20, -40))
    }
}
