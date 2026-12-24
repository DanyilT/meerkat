package com.danyt.meerkat.core.terminal

/**
 * The lines of a terminal: the screen programs write on, and above it the lines that scrolled off.
 *
 * It also holds the cursor and the scrolling region, because a terminal has two of these (the normal screen and
 * the one full-screen programs switch to), each with its own.
 *
 * @param maxHistory how many scrolled-off lines are kept. With 0, as for full-screen programs, a resize cuts
 *   lines instead of laying them out anew, since the program draws everything again anyway.
 */
internal class ScreenBuffer(columns: Int, rows: Int, private val maxHistory: Int) {
    var columns = columns
        private set
    var rows = rows
        private set
    private var screen = Array(rows) { Row(columns) }
    private val history = ArrayDeque<TerminalLine>()

    /** The cursor's column. It equals [columns] after the last cell was filled: the next character wraps. */
    var x = 0

    /** The cursor's row on the screen. */
    var y = 0

    /** First and last row of the region that scrolls. */
    var top = 0
    var bottom = rows - 1

    /** The cursor a program saved, to return to later. */
    var saved = SavedCursor()

    /**
     * The lines that no longer fit when the screen got shorter, right below the last row. They come back when it gets
     * taller, unless the text above them has moved or was cleared by then.
     */
    var below: List<TerminalLine> = emptyList()
        private set

    /** How many lines ever scrolled off. Gives every line a number that stays the same while it exists. */
    var scrolledOff = 0L
        private set

    val historySize: Int get() = history.size
    val row: Row get() = screen[y]

    fun row(index: Int): Row = screen[index]

    /** Line [index], counted from the oldest one kept: first the history, then the screen. */
    fun line(index: Int): TerminalLine =
        if (index < history.size) history[index] else screen[index - history.size].snapshot()

    /**
     * Moves the lines of the scrolling region up by one, leaving an empty one in [style] at the bottom. The line
     * at the very top of the screen goes into the history.
     */
    fun scrollUp(style: CellStyle, continues: Boolean = false) {
        if (top == 0 && maxHistory > 0) {
            if (history.size == maxHistory) history.removeFirst()
            history.addLast(screen[0].snapshot())
            scrolledOff++
            shiftUp(0, style)
        } else {
            removeLine(top, style)
        }
        screen[bottom].continues = continues
    }

    /** Takes out line [at] of the scrolling region: the ones below it move up, and an empty one comes last. */
    fun removeLine(at: Int, style: CellStyle) {
        shiftUp(at, style)
        part(at)
    }

    private fun shiftUp(at: Int, style: CellStyle) {
        forgetBelow()
        val line = screen[at]
        screen.copyInto(screen, at, at + 1, bottom + 1)
        line.fill(TerminalLine.BLANK, style)
        screen[bottom] = line
        part(bottom + 1)
    }

    /** Puts an empty line at [at] in the scrolling region: the ones below it move down, and the last is lost. */
    fun insertLine(at: Int, style: CellStyle) {
        forgetBelow()
        val line = screen[bottom]
        screen.copyInto(screen, at + 1, at, bottom)
        line.fill(TerminalLine.BLANK, style)
        screen[at] = line
        part(at + 1)
        part(bottom + 1)
    }

    /** Line [at] now stands below another line than before, and does not go on from that one. */
    private fun part(at: Int) {
        if (at < rows) screen[at].continues = false
    }

    fun clearHistory() = history.clear()

    /** What was [below] has no place any more, as after the end of the screen was cleared. */
    fun forgetBelow() {
        below = emptyList()
    }

    /** Keeps the cursor on the screen. [maxX] is one more than the last column where a wrap may be pending. */
    fun clampCursor(maxX: Int = columns - 1) {
        x = x.coerceIn(0, maxX)
        y = y.coerceIn(0, rows - 1)
    }

    /**
     * Changes the size. Lines that ran past the right edge are laid out anew for the new width.
     *
     * Vertically the text stays where it is while there is room. When the screen gets shorter (the keyboard
     * opens), the lines below the cursor go out of sight first, then the top lines move into the history, as many as
     * the cursor needs to stay on the screen. When it gets taller again they all come back.
     *
     * @param redrawn whether the program on the other side learns of the new size; see [Terminal.resize].
     */
    fun resize(newColumns: Int, newRows: Int, redrawn: Boolean) {
        if (newColumns == columns && newRows == rows) return
        val lastUsed = when {
            below.isNotEmpty() -> rows - 1
            else -> maxOf(y, screen.indexOfLast { it.snapshot().length > 0 })
        }
        val reachedBottom = lastUsed == rows - 1
        var lines: List<TerminalLine> = ArrayList<TerminalLine>(history.size + rows + below.size).apply {
            addAll(history)
            for (index in 0..lastUsed) add(screen[index].snapshot())
            addAll(below)
        }
        // The cursor and the saved cursor stay on the character they were on.
        val cursor = Position(history.size + y, x)
        val kept = Position(history.size + saved.y, saved.x)
        val firstShown = Position(history.size, 0)
        when {
            newColumns == columns -> Unit
            maxHistory > 0 -> {
                val untouched = if (redrawn) cursor.line else -1
                lines = rewrap(lines, newColumns, listOf(cursor, kept, firstShown), untouched)
            }
            else -> cursor.column = cursor.column.coerceAtMost(newColumns - 1)
        }

        var first = firstShown.line
        // Room left under the text is filled from the history.
        if (reachedBottom) first = minOf(first, (lines.lastIndex - newRows + 1).coerceAtLeast(0))
        first = maxOf(first, cursor.line - newRows + 1)

        history.clear()
        for (index in (first - maxHistory).coerceAtLeast(0) until first) history.addLast(lines[index])
        screen = Array(newRows) { index ->
            Row(newColumns).also { row -> lines.getOrNull(first + index)?.let { row.load(it) } }
        }
        below = lines.drop(first + newRows)
        columns = newColumns
        rows = newRows
        top = 0
        bottom = newRows - 1
        x = cursor.column
        y = cursor.line - first
        clampCursor(maxX = newColumns)
        saved = saved.copy(
            x = kept.column.coerceIn(0, newColumns - 1),
            y = (kept.line - first).coerceIn(0, newRows - 1),
        )
    }

    /** A place in the text that is followed through a new layout. */
    private class Position(var line: Int, var column: Int)

    /**
     * Lays [lines] out for a width of [to], and updates [followed]. The text that line [untouched] is part of keeps
     * its rows.
     */
    private fun rewrap(
        lines: List<TerminalLine>,
        to: Int,
        followed: List<Position>,
        untouched: Int,
    ): List<TerminalLine> {
        val out = ArrayList<TerminalLine>(lines.size)
        // Places below the last line in use keep their distance from it.
        val beyond = followed.map { (it.line - lines.lastIndex).coerceAtLeast(0) }
        val found = arrayOfNulls<Position>(followed.size)
        var start = 0
        while (start < lines.size) {
            var end = start + 1
            while (end < lines.size && lines[end].continues) end++
            if (untouched in start until end) {
                for (index in start until end) {
                    followed.forEachIndexed { which, place ->
                        if (place.line == index) found[which] = Position(out.size, place.column.coerceAtMost(to - 1))
                    }
                    out += lines[index]
                }
                start = end
                continue
            }
            val writer = LineWriter(to, out, lines[start].continues)
            for (index in start until end) {
                val line = lines[index]
                val length = if (index == end - 1) line.length else line.fullLength
                val here = followed.indices.filter { followed[it].line == index }
                for (column in 0 until length) {
                    writer.add(line, column)
                    for (which in here) if (followed[which].column == column) found[which] = writer.lastCell()
                }
                // Right of the text there is nothing to stay on: keep the distance as far as it fits.
                for (which in here) {
                    val gap = followed[which].column - length
                    if (gap >= 0) found[which] = writer.end(gap)
                }
            }
            writer.finish()
            start = end
        }
        followed.forEachIndexed { which, place ->
            val target = found[which]
            place.line = target?.line ?: (out.lastIndex + beyond[which])
            if (target != null) place.column = target.column
        }
        return out
    }

    /** Builds lines of [width] cells from a run of text, breaking it where it is full. */
    private class LineWriter(
        private val width: Int,
        private val out: MutableList<TerminalLine>,
        private var continues: Boolean,
    ) {
        private var row = Row(width)
        private var column = 0

        /** Where the cell added last went. */
        fun lastCell() = Position(out.size, column - 1 - if (halfRead) 1 else 0)

        /** The end of the text so far, or [gap] cells right of it if that is still on the line. */
        fun end(gap: Int) = Position(out.size, (column + gap).coerceAtMost(maxOf(column, width - 1)))

        // Only the first half of the last wide character was asked for so far.
        private var halfRead = false

        fun add(line: TerminalLine, from: Int) {
            val code = line.code(from)
            halfRead = false
            // Written together with its first half.
            if (code == TerminalLine.WIDE_REST) return
            val wide = line.isWide(from) && width > 1
            halfRead = wide
            if (column + (if (wide) 2 else 1) > width) {
                row.goOnBelow(column)
                wrap()
            }
            row.put(column, code, line.style(from), wide)
            line.marks(from)?.let { marks -> marks.codePoints().forEach { row.addMark(column, it) } }
            column += if (wide) 2 else 1
        }

        private fun wrap() {
            finish()
            row = Row(width)
            column = 0
            continues = true
        }

        fun finish() {
            row.continues = continues
            out += row.snapshot()
        }
    }
}

/** What a program can save and return to: the cursor, how text looks, and the character sets. */
internal data class SavedCursor(
    val x: Int = 0,
    val y: Int = 0,
    val style: CellStyle = CellStyle.Plain,
    val charsets: String = Charsets.INITIAL,
    val originMode: Boolean = false,
)

/** Whether the character in cell [column] is a wide one. */
internal fun TerminalLine.isWide(column: Int): Boolean =
    column + 1 < length && code(column + 1) == TerminalLine.WIDE_REST
