package com.danyt.meerkat.feature.home

import com.danyt.meerkat.core.design.TileSize
import kotlin.math.abs
import kotlin.math.hypot

/** Where a tile sits in the grid, in units: its top-left unit and how many units it spans. */
internal data class GridCell(val column: Int, val row: Int, val columns: Int, val rows: Int)

/**
 * The geometry of the dashboard grid, in pixels. Pure arithmetic with no UI, so it can be unit tested.
 *
 * The grid is [columns] units wide; a unit is [unitPx] square, with [gapPx] between units. A large tile spans
 * 2x2 units, a wide one 2x1, and a small one 1x1. Tiles are placed in their order, each at the first free spot
 * scanning rows from the top and units from the left, so smaller tiles fill the gaps beside larger ones.
 */
internal class TileGridMath(val columns: Int, val unitPx: Int, val gapPx: Int) {

    /** Distance from one unit's left or top edge to the next one's. */
    val stepPx: Int = unitPx + gapPx

    /** Width or height of something spanning [units] units, gaps included. */
    fun spanPx(units: Int): Int = (units * unitPx + (units - 1) * gapPx).coerceAtLeast(0)

    /** Left edge of [cell]. */
    fun x(cell: GridCell): Int = cell.column * stepPx

    /** Top edge of [cell]. */
    fun y(cell: GridCell): Int = cell.row * stepPx

    /** Left edge of something [columns] units wide that is centered over [cell], as far as the grid's edges let it. */
    fun xOver(cell: GridCell, columns: Int): Int {
        val room = spanPx(this.columns) - spanPx(columns)
        return (x(cell) + (spanPx(cell.columns) - spanPx(columns)) / 2).coerceIn(0, room.coerceAtLeast(0))
    }

    /** Places tiles of [sizes], in order. A tile wider than the grid is narrowed to fit. */
    fun place(sizes: List<TileSize>): List<GridCell> {
        val taken = mutableListOf<BooleanArray>()
        fun free(column: Int, row: Int, width: Int, height: Int): Boolean {
            for (r in row until row + height) {
                val line = taken.getOrNull(r) ?: continue
                for (c in column until column + width) if (line[c]) return false
            }
            return true
        }
        return sizes.map { size ->
            val width = size.columns.coerceAtMost(columns)
            val height = size.rows
            var row = 0
            var column = 0
            while (true) {
                column = (0..columns - width).firstOrNull { free(it, row, width, height) } ?: -1
                if (column >= 0) break
                row++
            }
            while (taken.size < row + height) taken += BooleanArray(columns)
            for (r in row until row + height) for (c in column until column + width) taken[r][c] = true
            GridCell(column, row, width, height)
        }
    }

    /** Height of a grid holding [cells]. Zero when empty. */
    fun heightPx(cells: List<GridCell>): Int {
        val rows = cells.maxOfOrNull { it.row + it.rows } ?: 0
        return (rows * stepPx - gapPx).coerceAtLeast(0)
    }

    /**
     * Where a dragged tile should move to: the position in the order whose place in the grid would hold the
     * dragged tile's center, nearer positions first.
     *
     * The tile stays while its center is still over its own place, so after a swap with a tile of another size
     * (which moves that tile under the finger) it does not swap straight back. A center in the empty space after
     * every other tile (such as the end of the last row) means the last position.
     *
     * @param sizes every tile's size, in the current order.
     * @param from the dragged tile's position in the order.
     * @param dragX how far the tile has been dragged right of its place.
     * @param dragY how far it has been dragged below its place.
     * @return the new position; when no place holds the center, the last one if the center is below the grid,
     *   the first if above it, the one with the nearest place if the tile has come far, and otherwise [from].
     */
    fun targetIndex(sizes: List<TileSize>, from: Int, dragX: Int, dragY: Int): Int {
        val cells = place(sizes)
        val cell = cells.getOrNull(from) ?: return from.coerceAtLeast(0)
        val centerX = x(cell) + dragX + spanPx(cell.columns) / 2
        val centerY = y(cell) + dragY + spanPx(cell.rows) / 2
        fun holdsCenter(place: GridCell) = centerX in x(place) until x(place) + spanPx(place.columns) &&
            centerY in y(place) until y(place) + spanPx(place.rows)
        if (holdsCenter(cell)) return from
        val to = sizes.indices.filter { it != from }.sortedBy { abs(it - from) }
            .firstOrNull { to -> holdsCenter(place(sizes.moved(from, to))[to]) }
        // In reading order (rows, then units), where the center is and where the last other tile starts.
        val point = centerY / stepPx to centerX / stepPx
        val lastStart = cells.filterIndexed { index, _ -> index != from }.maxOfOrNull { it.row * columns + it.column }
        val afterEveryTile = lastStart != null && point.first * columns + point.second > lastStart &&
            centerX in 0 until columns * stepPx
        return when {
            to != null -> to
            centerY >= heightPx(cells) || afterEveryTile -> sizes.size - 1
            centerY < 0 -> 0
            // Between large tiles there are few places for a small one. It does not have to go back to where it was,
            // which can be out of sight by now.
            abs(dragY) > spanPx(cell.rows) -> sizes.indices.minBy { to ->
                val place = place(sizes.moved(from, to))[to]
                hypot(
                    (x(place) + spanPx(place.columns) / 2 - centerX).toFloat(),
                    (y(place) + spanPx(place.rows) / 2 - centerY).toFloat(),
                )
            }
            else -> from
        }
    }

    companion object {
        private const val MIN_LARGE_COLUMNS = 2
        private const val MAX_LARGE_COLUMNS = 6

        /**
         * Builds the grid for a container [widthPx] wide: as many large tiles across as [minLargeTilePx] allows
         * (two to six), each two units wide.
         */
        fun fit(widthPx: Int, minLargeTilePx: Int, gapPx: Int): TileGridMath {
            val large = ((widthPx + gapPx) / (minLargeTilePx + gapPx).coerceAtLeast(1))
                .coerceIn(MIN_LARGE_COLUMNS, MAX_LARGE_COLUMNS)
            val columns = large * 2
            val unitPx = ((widthPx - gapPx * (columns - 1)) / columns).coerceAtLeast(0)
            return TileGridMath(columns, unitPx, gapPx)
        }
    }
}

/** Returns a copy of the list with the item at [from] moved to position [to]. Out-of-range moves change nothing. */
internal fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from == to || from !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}
