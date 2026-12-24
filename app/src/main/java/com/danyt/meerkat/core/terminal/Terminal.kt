package com.danyt.meerkat.core.terminal

/** How the cursor is drawn. Programs can ask for another shape, such as a bar while typing in an editor. */
enum class CursorShape { Block, Underline, Bar }

/**
 * A terminal: it reads what a program on another machine prints and keeps the screen that text makes.
 *
 * It understands the xterm sequences programs use today (colours, cursor movement, scrolling regions, the second
 * screen of editors, wide characters), so what is connected here can be told it talks to "xterm-256color". It has
 * no connection and draws nothing itself; [LiveTerminal] shares it between a connection and the screen.
 *
 * Everything it reads is untrusted. Sequences that would let the other side read or change something outside the
 * screen (clipboard, window title, colour and size questions) are not carried out and not answered, and counts
 * are limited to what fits the screen.
 *
 * Not safe to use from several threads at once.
 *
 * @param maxHistory how many lines that scrolled off the top are kept.
 * @param answer gets what the terminal itself has to send back: where the cursor is, and what kind of terminal
 *   this is. Programs ask for both.
 */
class Terminal(
    columns: Int = 80,
    rows: Int = 24,
    maxHistory: Int = MAX_HISTORY,
    private val answer: (String) -> Unit = {},
) {
    private val actions = Actions()
    private val parser = TerminalParser(actions)

    // Text made on this side is read on its own: it may come while a sequence of the other side is half there.
    private val ownParser = TerminalParser(actions)
    private val normal = ScreenBuffer(atLeast(columns), rows.coerceAtLeast(1), maxHistory)
    private val alternate = ScreenBuffer(atLeast(columns), rows.coerceAtLeast(1), maxHistory = 0)
    private var screen = normal

    private var style = CellStyle.Plain
    private val charsets = Charsets()
    private var tabs = defaultTabs(screen.columns)

    // The last character printed, for "repeat", or 0 when something else came after it.
    private var lastPrinted = 0

    private var autoWrap = true
    private var originMode = false
    private var insertMode = false
    private var newLineMode = false
    private var reverseWrap = false

    val columns: Int get() = screen.columns
    val rows: Int get() = screen.rows

    /** The cursor's column, 0 to [columns] - 1, and row on the screen. */
    val cursorColumn: Int get() = screen.x.coerceAtMost(columns - 1)
    val cursorRow: Int get() = screen.y

    var cursorVisible = true
        private set
    var cursorShape = CursorShape.Block
        private set

    /** Whether a program asked for dark and light to be swapped, usually for a moment instead of a beep. */
    var inverseScreen = false
        private set

    /** Whether a full-screen program, such as an editor, shows its own screen. It has no history. */
    val isAlternate: Boolean get() = screen === alternate

    /** Whether arrow keys should be sent in the form programs that read them ask for. */
    var applicationCursorKeys = false
        private set

    /** Whether pasted text should be marked as pasted, so a shell does not run it line by line. */
    var bracketedPaste = false
        private set

    /**
     * Whether a line feed always goes back to the start of the line too. The other side can ask for that, but this is
     * the choice of this side, and stays whatever the other one does.
     */
    var newLinesReturn = false

    /** How many lines are kept above the screen, and how many ever left it at the top. */
    val historySize: Int get() = screen.historySize
    val scrolledOff: Long get() = screen.scrolledOff

    /** Line [index], counted from the oldest one kept: [historySize] lines of history, then the screen. */
    fun line(index: Int): TerminalLine = screen.line(index)

    /** Shows [length] bytes the other side sent. They may end in the middle of a character or a sequence. */
    fun receive(bytes: ByteArray, length: Int = bytes.size) = parser.read(bytes, length)

    /** Shows [text] made on this side, such as typed text the other side does not repeat. */
    fun show(text: String) = ownParser.read(text.encodeToByteArray())

    /**
     * Fits the screen to a new size. The program on the other side has to be told separately.
     *
     * Text that ran past the right edge is laid out anew for the new width. When the other side learns of the size
     * ([redrawn]), that does not include the line with the cursor. Shells draw the line being typed again, prompt
     * and all, and count on every row of it being where they put it: moved rows would leave pieces of it behind.
     */
    fun resize(columns: Int, rows: Int, redrawn: Boolean = true) {
        val newColumns = atLeast(columns)
        val newRows = rows.coerceAtLeast(1)
        val old = tabs
        tabs = defaultTabs(newColumns).also { new ->
            for (column in 0 until minOf(old.size, newColumns)) new[column] = old[column]
        }
        normal.resize(newColumns, newRows, redrawn)
        alternate.resize(newColumns, newRows, redrawn)
    }

    /**
     * Everything on the normal screen and in its history as text, oldest first. Lines that only continue because
     * the screen was too narrow are joined, and empty lines at the end are left out.
     */
    fun transcript(): List<String> {
        val all = List(normal.historySize + normal.rows) { normal.line(it) } + normal.below
        val lines = ArrayList<StringBuilder>()
        all.forEachIndexed { index, line ->
            val goesOn = all.getOrNull(index + 1)?.continues == true
            // Spaces at the end are kept for now: if the line goes on, they are part of the text.
            val text = line.text(to = if (goesOn) line.fullLength else line.length, trim = false)
            if (line.continues && lines.isNotEmpty()) lines.last().append(text) else lines += StringBuilder(text)
        }
        return lines.map { it.toString().trimEnd(' ') }.dropLastWhile { it.isEmpty() }
    }

    private fun reset() {
        parser.reset()
        listOf(normal, alternate).forEach { buffer ->
            buffer.clearHistory()
            buffer.forgetBelow()
            for (index in 0 until buffer.rows) buffer.row(index).fill(TerminalLine.BLANK, CellStyle.Plain)
            buffer.x = 0
            buffer.y = 0
            buffer.top = 0
            buffer.bottom = buffer.rows - 1
            buffer.saved = SavedCursor()
        }
        screen = normal
        tabs = defaultTabs(columns)
        inverseScreen = false
        bracketedPaste = false
        cursorShape = CursorShape.Block
        softReset()
    }

    /** Puts the modes a program may have left behind back to normal, without touching the text. */
    private fun softReset() {
        style = CellStyle.Plain
        charsets.reset()
        cursorVisible = true
        autoWrap = true
        originMode = false
        insertMode = false
        newLineMode = false
        reverseWrap = false
        applicationCursorKeys = false
        screen.top = 0
        screen.bottom = rows - 1
        screen.saved = SavedCursor()
    }

    private inner class Actions : TerminalActions {

        override fun print(code: Int) {
            val shown = charsets.map(code)
            when (cellWidth(shown)) {
                // Marks join the character before the cursor. Other invisible characters (joiners, reading
                // direction) are left out: they could make text read as something else.
                0 -> if (isMark(shown) && screen.x > 0) screen.row.addMark(screen.x - 1, shown)
                1 -> show(shown, wide = false)
                else -> show(shown, wide = true)
            }
        }

        private fun show(code: Int, wide: Boolean) {
            val width = if (wide) 2 else 1
            if (screen.x + width > columns) {
                if (autoWrap) {
                    // A wide character that does not fit leaves the last cell free.
                    if (screen.x < columns) screen.row.erase(screen.x, columns, style)
                    screen.row.goOnBelow(screen.x)
                    wrap()
                } else {
                    screen.x = columns - 1
                    if (wide) return
                }
            }
            if (insertMode) screen.row.insert(screen.x, width, style)
            screen.row.put(screen.x, code, style, wide)
            screen.x += width
            lastPrinted = code
        }

        private fun wrap() {
            screen.x = 0
            when {
                screen.y == screen.bottom -> screen.scrollUp(style.erased(), continues = true)
                else -> {
                    if (screen.y < rows - 1) screen.y++
                    screen.row.continues = true
                }
            }
        }

        override fun control(code: Int) {
            lastPrinted = 0
            when (code) {
                BACKSPACE -> backspace()
                TAB -> if (screen.x < columns) screen.x = nextTab(screen.x)
                LINE_FEED, VERTICAL_TAB, FORM_FEED -> {
                    if (newLineMode || newLinesReturn) screen.x = 0
                    // An explicit new line: the next line is not a continuation, whatever it was before.
                    if (lineDown()) screen.row.continues = false
                }
                CARRIAGE_RETURN -> screen.x = 0
                SHIFT_OUT -> charsets.use(1)
                SHIFT_IN -> charsets.use(0)
            }
        }

        private fun backspace() {
            // With reverse wrap on, the cursor can step back from past the edge and to the line above.
            screen.clampCursor(maxX = if (reverseWrap) columns else columns - 1)
            when {
                screen.x > 0 -> screen.x--
                reverseWrap && screen.y in screen.top + 1..screen.bottom && screen.row.continues -> {
                    screen.row.continues = false
                    screen.y--
                    screen.x = columns - 1
                    // The cell a wide character left free when it did not fit is skipped.
                    if (columns > 1 && screen.row.code(screen.x) == TerminalLine.BLANK) screen.x--
                }
            }
        }

        /** Moves down a line, or scrolls at the end of the region. True when the cursor reached another line. */
        private fun lineDown(): Boolean {
            screen.clampCursor()
            when (screen.y) {
                screen.bottom -> screen.scrollUp(style.erased())
                rows - 1 -> Unit
                else -> {
                    screen.y++
                    return true
                }
            }
            return false
        }

        private fun lineUp() {
            screen.clampCursor()
            if (screen.y == screen.top) screen.insertLine(screen.top, style.erased()) else if (screen.y > 0) screen.y--
        }

        override fun escape(intermediate: Char, final: Char) {
            lastPrinted = 0
            when (intermediate) {
                ControlSequence.NONE -> when (final) {
                    '7' -> saveCursor()
                    '8' -> restoreCursor()
                    'D' -> lineDown()
                    'E' -> {
                        screen.x = 0
                        lineDown()
                    }
                    'H' -> if (screen.x < columns) tabs[screen.x] = true
                    'M' -> lineUp()
                    'Z' -> answer(DEVICE)
                    'c' -> reset()
                    'n' -> charsets.use(2)
                    'o' -> charsets.use(3)
                }
                '#' -> if (final == '8') alignmentPattern()
                in Charsets.DESIGNATORS -> charsets.designate(Charsets.DESIGNATORS.indexOf(intermediate), final)
            }
        }

        /** Fills the screen with "E", a test picture from the days of adjusting picture tubes. Tests still use it. */
        private fun alignmentPattern() {
            screen.forgetBelow()
            for (index in 0 until rows) screen.row(index).fill('E'.code, CellStyle.Plain)
            screen.top = 0
            screen.bottom = rows - 1
            moveTo(0, 0)
        }

        override fun sequence(sequence: ControlSequence) {
            val repeated = lastPrinted
            lastPrinted = 0
            when (sequence.prefix) {
                ControlSequence.NONE -> when (sequence.intermediate) {
                    ControlSequence.NONE -> plain(sequence, repeated)
                    '!' -> if (sequence.final == 'p') softReset()
                    ' ' -> if (sequence.final == 'q') cursorShape = shapeOf(sequence[0])
                }
                '?' -> if (sequence.intermediate == ControlSequence.NONE) private(sequence)
                '>' -> if (sequence.final == 'c' && sequence[0] == 0) answer(DEVICE_VERSION)
            }
        }

        private fun plain(s: ControlSequence, repeated: Int) {
            val count = s.orDefault(0, 1)
            when (s.final) {
                '@' -> atCursor { insert(screen.x, count, style.erased()) }
                'A' -> up(count)
                'B' -> down(count)
                'C', 'a' -> across(count)
                'D' -> across(-count)
                'E' -> {
                    down(count)
                    screen.x = 0
                }
                'F' -> {
                    up(count)
                    screen.x = 0
                }
                'G', '`' -> {
                    screen.x = count - 1
                    screen.clampCursor()
                }
                'H', 'f' -> moveTo(s.orDefault(1, 1) - 1, count - 1)
                'I' -> repeat(count.coerceAtMost(columns)) { if (screen.x < columns) screen.x = nextTab(screen.x) }
                'J' -> eraseScreen(s[0])
                'K' -> eraseLine(s[0])
                'L' -> changeLines(count) { screen.insertLine(screen.y, style.erased()) }
                'M' -> changeLines(count) { screen.removeLine(screen.y, style.erased()) }
                'P' -> {
                    atCursor { delete(screen.x, count, style.erased()) }
                    endHere()
                }
                'S' -> repeat(count.coerceAtMost(rows)) { screen.removeLine(screen.top, style.erased()) }
                'T' -> repeat(count.coerceAtMost(rows)) { screen.insertLine(screen.top, style.erased()) }
                'X' -> {
                    atCursor { erase(screen.x, screen.x + count, style.erased()) }
                    if (count >= columns - screen.x) endHere()
                }
                'Z' -> {
                    screen.clampCursor()
                    repeat(count.coerceAtMost(columns)) { screen.x = previousTab(screen.x) }
                }
                'b' -> if (repeated != 0) {
                    repeat(count.coerceAtMost(columns * rows)) { show(repeated, wide = cellWidth(repeated) == 2) }
                    lastPrinted = 0
                }
                'c' -> if (s[0] == 0) answer(DEVICE)
                'd' -> moveTo(screen.x, count - 1)
                // Down as well, but like the one above to any row, not only up to the end of the scrolling region.
                'e' -> {
                    screen.y = (screen.y + count).coerceAtMost(if (originMode) screen.bottom else rows - 1)
                    screen.clampCursor()
                }
                'g' -> when (s[0]) {
                    0 -> if (screen.x < columns) tabs[screen.x] = false
                    3 -> tabs.fill(false)
                }
                'h', 'l' -> for (index in 0 until s.count) {
                    when (s[index]) {
                        4 -> insertMode = s.final == 'h'
                        20 -> newLineMode = s.final == 'h'
                    }
                }
                'm' -> style = restyle(style, s)
                'n' -> when (s[0]) {
                    5 -> answer("\u001B[0n")
                    6 -> answer("\u001B[${reportedRow()};${cursorColumn + 1}R")
                }
                'r' -> setRegion(s.orDefault(0, 1), s.orDefault(1, rows))
                's' -> saveCursor()
                'u' -> restoreCursor()
            }
        }

        /** Sequences with a question mark: modes xterm and the DEC terminals before it have. */
        private fun private(s: ControlSequence) {
            when (s.final) {
                'h', 'l' -> for (index in 0 until s.count) mode(s[index], on = s.final == 'h')
                'n' -> if (s[0] == 6) answer("\u001B[?${reportedRow()};${cursorColumn + 1}R")
                // "Selective" erasing spares protected cells. There are none here.
                'J' -> eraseScreen(s[0])
                'K' -> eraseLine(s[0])
            }
        }

        private fun mode(number: Int, on: Boolean) {
            when (number) {
                1 -> applicationCursorKeys = on
                5 -> inverseScreen = on
                6 -> {
                    originMode = on
                    moveTo(0, 0)
                }
                7 -> autoWrap = on
                25 -> cursorVisible = on
                45 -> reverseWrap = on
                47, 1047 -> showAlternate(on)
                1048 -> if (on) saveCursor() else restoreCursor()
                1049 -> if (on) {
                    saveCursor()
                    showAlternate(true)
                } else {
                    showAlternate(false)
                    restoreCursor()
                }
                2004 -> bracketedPaste = on
            }
        }

        private fun showAlternate(on: Boolean) {
            val target = if (on) alternate else normal
            if (target === screen) return
            target.x = screen.x
            target.y = screen.y
            if (on) {
                for (index in 0 until rows) alternate.row(index).fill(TerminalLine.BLANK, style.erased())
                alternate.top = 0
                alternate.bottom = rows - 1
                alternate.forgetBelow()
            }
            screen = target
        }

        private fun saveCursor() {
            screen.saved = SavedCursor(screen.x, screen.y, style, charsets.state(), originMode)
        }

        private fun restoreCursor() {
            val saved = screen.saved
            screen.x = saved.x
            screen.y = saved.y
            style = saved.style
            charsets.restore(saved.charsets)
            originMode = saved.originMode
            screen.clampCursor()
        }

        /** The row programs are told: counted from the top of the region while they work inside it. */
        private fun reportedRow() = screen.y + 1 - if (originMode) screen.top else 0

        private fun moveTo(column: Int, row: Int) {
            screen.x = column
            screen.y = if (originMode) (screen.top + row).coerceAtMost(screen.bottom) else row
            screen.clampCursor()
        }

        // Up and down stop at the edge of the scrolling region when they start inside it.
        private fun up(count: Int) {
            screen.y = (screen.y - count).coerceAtLeast(if (screen.y >= screen.top) screen.top else 0)
            screen.clampCursor()
        }

        private fun down(count: Int) {
            screen.y = (screen.y + count).coerceAtMost(if (screen.y <= screen.bottom) screen.bottom else rows - 1)
            screen.clampCursor()
        }

        private fun across(count: Int) {
            screen.clampCursor()
            screen.x += count
            screen.clampCursor()
        }

        private inline fun atCursor(change: Row.() -> Unit) {
            screen.clampCursor()
            screen.row.change()
        }

        private fun changeLines(count: Int, change: () -> Unit) {
            screen.clampCursor()
            if (screen.y !in screen.top..screen.bottom) return
            repeat(count.coerceAtMost(rows)) { change() }
            screen.x = 0
        }

        private fun setRegion(first: Int, last: Int) {
            val bottom = last.coerceAtMost(rows)
            if (first >= bottom) return
            screen.top = first - 1
            screen.bottom = bottom - 1
            moveTo(0, 0)
        }

        // After the last cell was filled the cursor is past the edge, so erasing to the right spares that cell.
        private fun eraseLine(which: Int) {
            screen.clampCursor(maxX = columns)
            when (which) {
                0 -> {
                    screen.row.erase(screen.x, columns, style.erased())
                    if (screen.x == 0) screen.row.continues = false
                    if (screen.x < columns) endHere()
                }
                1 -> screen.row.erase(0, screen.x + 1, style.erased())
                2 -> {
                    screen.row.fill(TerminalLine.BLANK, style.erased())
                    endHere()
                }
            }
        }

        /** The end of the cursor's line was emptied. The next line has nothing left to continue. */
        private fun endHere() {
            if (screen.y + 1 < rows) screen.row(screen.y + 1).continues = false
        }

        private fun eraseScreen(which: Int) {
            screen.clampCursor(maxX = columns)
            // What is out of sight below the last row belongs to what is cleared.
            if (which == 0 || which == 2) screen.forgetBelow()
            when (which) {
                0 -> {
                    eraseLine(0)
                    for (index in screen.y + 1 until rows) screen.row(index).fill(TerminalLine.BLANK, style.erased())
                }
                1 -> {
                    for (index in 0 until screen.y) screen.row(index).fill(TerminalLine.BLANK, style.erased())
                    eraseLine(1)
                    screen.row.continues = false
                    if (screen.x + 1 >= columns) endHere()
                }
                2 -> for (index in 0 until rows) screen.row(index).fill(TerminalLine.BLANK, style.erased())
                3 -> screen.clearHistory()
            }
        }
    }

    private fun nextTab(from: Int): Int {
        var column = from + 1
        while (column < columns - 1 && !tabs[column]) column++
        return column.coerceAtMost(columns - 1)
    }

    private fun previousTab(from: Int): Int {
        var column = from - 1
        while (column > 0 && !tabs[column]) column--
        return column.coerceAtLeast(0)
    }

    companion object {
        /** Lines kept above the screen. At a phone's width a full history takes about 3 MB. */
        const val MAX_HISTORY = 5_000

        /** The kind of terminal programs are told this is, by the name they know it under. */
        const val NAME = "xterm-256color"

        private const val BACKSPACE = 0x08
        private const val TAB = 0x09
        private const val LINE_FEED = 0x0A
        private const val VERTICAL_TAB = 0x0B
        private const val FORM_FEED = 0x0C
        private const val CARRIAGE_RETURN = 0x0D
        private const val SHIFT_OUT = 0x0E
        private const val SHIFT_IN = 0x0F
        private const val TAB_WIDTH = 8

        /** "A VT100 with bold and underline", the answer every program understands. */
        private const val DEVICE = "\u001B[?1;2c"

        /** The kind and version, in the form asked for with ">". No version, so programs assume nothing. */
        private const val DEVICE_VERSION = "\u001B[>0;0;0c"

        private fun defaultTabs(columns: Int) = BooleanArray(columns) { it % TAB_WIDTH == 0 }

        /** Two columns at least, or a wide character would never fit. */
        private fun atLeast(columns: Int) = columns.coerceAtLeast(2)

        private fun shapeOf(number: Int) = when (number) {
            3, 4 -> CursorShape.Underline
            5, 6 -> CursorShape.Bar
            else -> CursorShape.Block
        }
    }
}
