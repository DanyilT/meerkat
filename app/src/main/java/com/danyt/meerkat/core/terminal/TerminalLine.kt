package com.danyt.meerkat.core.terminal

/**
 * One line of a terminal at one moment. It never changes, so the screen can draw it while more text arrives.
 *
 * Cells beyond [length] are blank. A wide character takes two cells: the second holds [WIDE_REST]. After the screen
 * got narrower a line can be longer than the screen; see [lengthOn].
 *
 * @property continues whether this line goes on from the one above it: text that ran past the right edge, not
 *   a new line. Copied text joins such lines again, and a resize lays them out anew.
 */
class TerminalLine internal constructor(
    private val codes: IntArray,
    private val styles: LongArray,
    private val marks: Map<Int, String>?,
    val continues: Boolean,
) {
    /** How many cells hold something. */
    val length: Int get() = codes.size

    /**
     * How many cells of it are text, for a line that goes on below. A line that ran past the edge is full, so blank
     * cells at its end are not: one that a wide character left free, or ones that were emptied since.
     */
    val fullLength: Int get() = codes.indexOfLast { it != BLANK } + 1

    /** How many cells of it a screen [columns] wide shows. Half of a wide character at the edge is not one of them. */
    fun lengthOn(columns: Int): Int = when {
        codes.size <= columns -> codes.size
        codes[columns] == WIDE_REST -> columns - 1
        else -> columns
    }

    /** The character in cell [column] as a code point: [BLANK] for an empty cell. */
    fun code(column: Int): Int = if (column < codes.size) codes[column] else BLANK

    /** How cell [column] looks. */
    fun style(column: Int): CellStyle = if (column < styles.size) CellStyle(styles[column]) else CellStyle.Plain

    /** Accents and other marks that sit on the character in cell [column], or null. */
    fun marks(column: Int): String? = marks?.get(column)

    /**
     * The text from cell [from] up to (not including) [to], with blanks as spaces. Spaces at the end are left out
     * unless [trim] is false, as for a line that goes on below.
     */
    fun text(from: Int = 0, to: Int = length, trim: Boolean = true): String = buildString {
        for (column in from.coerceAtLeast(0) until to.coerceAtMost(codes.size)) {
            when (val code = codes[column]) {
                WIDE_REST -> Unit
                BLANK -> append(' ')
                else -> {
                    appendCodePoint(code)
                    marks?.get(column)?.let(::append)
                }
            }
        }
    }.let { if (trim) it.trimEnd(' ') else it }

    companion object {
        /** A cell nothing was written to. */
        const val BLANK = 0

        /** The second cell of a wide character. */
        const val WIDE_REST = -1

        /** A line with nothing on it. */
        val Empty = TerminalLine(IntArray(0), LongArray(0), null, continues = false)
    }
}

/**
 * A line of the live screen, which changes as text arrives. [snapshot] gives an unchanging copy, made again only
 * when the line changed since the last one.
 *
 * @param columns how many cells it has.
 */
internal class Row(columns: Int) {
    private val codes = IntArray(columns)
    private val styles = LongArray(columns)
    private var marks: HashMap<Int, String>? = null
    private var copy: TerminalLine? = null

    var continues = false
        set(value) {
            if (field != value) copy = null
            field = value
        }

    val columns: Int get() = codes.size

    fun code(column: Int): Int = codes[column]

    /** Writes [code] into [column]. [wide] also takes the next cell. Halves of wide characters it cuts are blanked. */
    fun put(column: Int, code: Int, style: CellStyle, wide: Boolean = false) {
        copy = null
        val last = if (wide) column + 1 else column
        // The first half of a wide character left of this cell, or the second half right of it, would be orphaned.
        if (codes[column] == TerminalLine.WIDE_REST) blank(column - 1)
        if (last + 1 < codes.size && codes[last + 1] == TerminalLine.WIDE_REST) blank(last + 1)
        codes[column] = code
        styles[column] = style.bits
        marks?.remove(column)
        if (wide) {
            codes[last] = TerminalLine.WIDE_REST
            styles[last] = style.bits
            marks?.remove(last)
        }
    }

    /** Adds [mark] to the character in [column]. Only a few are kept, as text can carry hundreds of them. */
    fun addMark(column: Int, mark: Int) {
        val target = if (codes[column] == TerminalLine.WIDE_REST) column - 1 else column
        if (target < 0 || codes[target] == TerminalLine.BLANK) return
        val marks = marks ?: HashMap<Int, String>().also { marks = it }
        val current = marks[target].orEmpty()
        if (current.length >= MAX_MARKS) return
        copy = null
        marks[target] = buildString { append(current).appendCodePoint(mark) }
    }

    /** Empties the cells from [from] up to (not including) [to], leaving them in [style]. */
    fun erase(from: Int, to: Int, style: CellStyle) {
        val end = to.coerceAtMost(codes.size)
        if (from >= end) return
        split(from)
        split(end)
        wipe(from, end, style)
    }

    /** Moves the cells from [column] on [count] to the right and leaves blanks in [style]; the end falls off. */
    fun insert(column: Int, count: Int, style: CellStyle) {
        val gap = count.coerceAtMost(codes.size - column)
        split(column)
        split(codes.size - gap)
        move(from = column, to = column + gap, codes.size - column - gap)
        wipe(column, column + gap, style)
    }

    /** Takes out [count] cells at [column]; the rest moves left and blanks in [style] fill the end. */
    fun delete(column: Int, count: Int, style: CellStyle) {
        val gap = count.coerceAtMost(codes.size - column)
        split(column)
        split(column + gap)
        move(from = column + gap, to = column, codes.size - column - gap)
        wipe(codes.size - gap, codes.size, style)
    }

    /** Gets ready to part the line before [column]: a wide character standing across that edge is blanked. */
    private fun split(column: Int) {
        if (column !in 1 until codes.size || codes[column] != TerminalLine.WIDE_REST) return
        copy = null
        blank(column - 1)
        blank(column)
    }

    private fun wipe(from: Int, to: Int, style: CellStyle) {
        copy = null
        codes.fill(TerminalLine.BLANK, from, to)
        styles.fill(style.bits, from, to)
        marks?.keys?.removeAll { it in from until to }
    }

    /** Copies [count] cells, with their styles and marks, from [from] to [to]. */
    private fun move(from: Int, to: Int, count: Int) {
        copy = null
        codes.copyInto(codes, to, from, from + count)
        styles.copyInto(styles, to, from, from + count)
        val old = marks ?: return
        val shifted = old.filterKeys { it in from until from + count }.mapKeys { it.key - from + to }
        old.keys.removeAll { it in from until from + count || it in to until to + count }
        old.putAll(shifted)
    }

    /**
     * The text goes on in the next line. Turns blank cells before [end], such as a tab left, into spaces: they are
     * part of the text, unlike the cell after them that a wide character did not fit into.
     */
    fun goOnBelow(end: Int) {
        var column = end - 1
        while (column >= 0 && codes[column] == TerminalLine.BLANK) codes[column--] = ' '.code
        copy = null
    }

    /** Fills the whole line with [code]. */
    fun fill(code: Int, style: CellStyle) {
        copy = null
        codes.fill(code)
        styles.fill(style.bits)
        marks = null
        continues = false
    }

    private fun blank(column: Int) {
        codes[column] = TerminalLine.BLANK
        marks?.remove(column)
    }

    /** This line as it is now. */
    fun snapshot(): TerminalLine = copy ?: run {
        var length = codes.size
        while (length > 0 && codes[length - 1] == TerminalLine.BLANK && styles[length - 1] == 0L) length--
        TerminalLine(
            codes = codes.copyOf(length),
            styles = styles.copyOf(length),
            marks = marks?.takeIf { it.isNotEmpty() }?.toMap(),
            continues = continues,
        ).also { copy = it }
    }

    /**
     * Replaces everything with [line], which may be longer than this row. What does not fit is only out of sight: it
     * is still part of the line, and back when the screen gets wider, unless something is written here before that.
     */
    fun load(line: TerminalLine) {
        val shown = line.lengthOn(columns)
        for (column in codes.indices) {
            codes[column] = if (column < shown) line.code(column) else TerminalLine.BLANK
            styles[column] = line.style(column).bits
        }
        marks = null
        for (column in 0 until shown) {
            val mark = line.marks(column) ?: continue
            (marks ?: HashMap<Int, String>().also { marks = it })[column] = mark
        }
        continues = line.continues
        copy = line
    }

    private companion object {
        const val MAX_MARKS = 8
    }
}
