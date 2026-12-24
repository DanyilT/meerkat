package com.danyt.meerkat.core.terminal

/** Applies a "select graphic rendition" sequence (`ESC [ … m`), such as bold or a colour, to [style]. */
internal fun restyle(style: CellStyle, s: ControlSequence): CellStyle {
    if (s.count == 0) return CellStyle.Plain
    var result = style
    var index = 0
    while (index < s.count) {
        when (val number = s[index]) {
            0 -> result = CellStyle.Plain
            1 -> result = result.with(CellStyle.BOLD, true)
            2 -> result = result.with(CellStyle.FAINT, true)
            3 -> result = result.with(CellStyle.ITALIC, true)
            // 4:0 is "no underline", 4:3 a curly one. Every kind is drawn as a plain line.
            4 -> result = result.with(CellStyle.UNDERLINE, !s.isJoined(index + 1) || s[index + 1] != 0)
            5, 6 -> result = result.with(CellStyle.BLINK, true)
            7 -> result = result.with(CellStyle.INVERSE, true)
            8 -> result = result.with(CellStyle.HIDDEN, true)
            9 -> result = result.with(CellStyle.STRIKE, true)
            21 -> result = result.with(CellStyle.UNDERLINE, true)
            22 -> result = result.with(CellStyle.BOLD or CellStyle.FAINT, false)
            23 -> result = result.with(CellStyle.ITALIC, false)
            24 -> result = result.with(CellStyle.UNDERLINE, false)
            25 -> result = result.with(CellStyle.BLINK, false)
            27 -> result = result.with(CellStyle.INVERSE, false)
            28 -> result = result.with(CellStyle.HIDDEN, false)
            29 -> result = result.with(CellStyle.STRIKE, false)
            in 30..37 -> result = result.withForeground(TerminalColor.palette(number - 30))
            in 40..47 -> result = result.withBackground(TerminalColor.palette(number - 40))
            in 90..97 -> result = result.withForeground(TerminalColor.palette(number - 90 + BRIGHT))
            in 100..107 -> result = result.withBackground(TerminalColor.palette(number - 100 + BRIGHT))
            39 -> result = result.withForeground(TerminalColor.DEFAULT)
            49 -> result = result.withBackground(TerminalColor.DEFAULT)
            // A colour in full. 58 sets the colour of the underline, which is read past and not used.
            38, 48, 58 -> {
                val color = colorAfter(s, index)
                if (color != null && number == 38) result = result.withForeground(color)
                if (color != null && number == 48) result = result.withBackground(color)
                index += lengthOfColor(s, index)
            }
        }
        index++
        while (s.isJoined(index)) index++
    }
    return result
}

/**
 * The colour given after parameter [index] (38 or 48): `5;n` for the palette or `2;r;g;b`. It may also be written
 * with colons, `2::r:g:b`, where an extra number for the colour space comes before the values.
 */
private fun colorAfter(s: ControlSequence, index: Int): Int? {
    val joined = s.isJoined(index + 1)
    val values = index + 2
    return when (s[index + 1]) {
        5 -> if (values < s.count) TerminalColor.palette(s[values].coerceAtMost(255)) else null
        2 -> {
            val first = if (joined && s.isJoined(values + 3)) values + 1 else values
            if (first + 2 < s.count) {
                TerminalColor.exact(
                    s[first].coerceAtMost(255),
                    s[first + 1].coerceAtMost(255),
                    s[first + 2].coerceAtMost(255),
                )
            } else {
                null
            }
        }
        else -> null
    }
}

/** How many parameters after [index] belong to the colour, when they are written with semicolons. */
private fun lengthOfColor(s: ControlSequence, index: Int): Int = when {
    s.isJoined(index + 1) -> 0
    s[index + 1] == 5 -> 2
    s[index + 1] == 2 -> 4
    else -> 1
}

private const val BRIGHT = 8

/**
 * The character sets a program can switch between. Two matter today: ASCII, and the old set of line-drawing
 * characters, which programs still use for boxes and tables.
 */
internal class Charsets {
    // Four slots, of which one is in use.
    private val slots = CharArray(SLOTS) { ASCII }
    private var used = 0

    /** Puts the set named [name] into [slot]. */
    fun designate(slot: Int, name: Char) {
        slots[slot] = name
    }

    fun use(slot: Int) {
        used = slot
    }

    /** The character [code] stands for in the set in use. */
    fun map(code: Int): Int = when (slots[used]) {
        LINES -> LineDrawing.getOrNull(code - FIRST_LINE)?.code ?: code
        BRITISH -> if (code == '#'.code) '£'.code else code
        else -> code
    }

    fun reset() {
        slots.fill(ASCII)
        used = 0
    }

    /** The current choice, to save with the cursor and [restore] later. */
    fun state(): String = slots.concatToString() + used

    fun restore(state: String) {
        for (slot in 0 until SLOTS) slots[slot] = state[slot]
        used = state[SLOTS].digitToInt()
    }

    companion object {
        /** The [state] a terminal starts with. */
        const val INITIAL = "BBBB0"

        /** The characters after ESC that choose a set for slot 0, 1, 2, and 3. */
        const val DESIGNATORS = "()*+"
        private const val SLOTS = 4
        private const val ASCII = 'B'
        private const val BRITISH = 'A'
        private const val LINES = '0'

        /** What "`" to "~" stand for in the line-drawing set. */
        private const val FIRST_LINE = 0x60
        private const val LineDrawing = "◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
    }
}
