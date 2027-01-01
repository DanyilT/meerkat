package com.danyt.meerkat.core.terminal

import androidx.compose.runtime.Stable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Where the cursor is on the screen, and how it is drawn. */
data class TerminalCursor(val column: Int, val row: Int, val shape: CursorShape)

/**
 * What a terminal shows at one moment. It never changes.
 *
 * Every line has a number that stays the same while the line exists, so a selection or a scroll position can
 * refer to lines while new ones arrive.
 *
 * @property lines the lines asked for, from line number [first] on.
 * @property screenStart the number of the screen's top line; the lines before it are history.
 * @property oldest the number of the oldest line kept.
 * @property cursor null while a program hides it.
 * @property inverse whether dark and light are swapped.
 * @property alternate whether a full-screen program shows its own screen.
 */
class TerminalFrame(
    val columns: Int,
    val rows: Int,
    val lines: List<TerminalLine>,
    val first: Long,
    val screenStart: Long,
    val oldest: Long,
    val cursor: TerminalCursor?,
    val inverse: Boolean,
    val alternate: Boolean,
)

/**
 * How much there is to show at one moment, by line number; see [TerminalFrame]. Cheaper than a frame.
 *
 * @property cursorRow the cursor's row on the screen, or 0 while a program hides it.
 */
class TerminalExtent(
    val columns: Int,
    val rows: Int,
    val screenStart: Long,
    val oldest: Long,
    val cursorRow: Int,
    val alternate: Boolean,
) {
    /** How many lines there are above the live screen. */
    val history: Int get() = (screenStart - oldest).toInt()
}

/**
 * What another size has done to the text of a terminal.
 *
 * @property shift how much higher the number of each line is now. Null when rows were broken in other places.
 */
class NewLayout(val shift: Long?)

/**
 * A [Terminal] shared by a connection, which feeds it from its own thread, and the screen, which draws it.
 *
 * Every call is safe from any thread. [changes] tells the screen when there is something new; it then takes a
 * [frame] and draws that, so drawing never waits for the network or the other way round.
 */
@Stable
class LiveTerminal(columns: Int = 80, rows: Int = 24, maxHistory: Int = Terminal.MAX_HISTORY) {
    private val answers = StringBuilder()
    private val terminal = Terminal(columns, rows, maxHistory) { answers.append(it) }

    private val _changes = MutableStateFlow(0)

    /** Goes up with every change. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Whether keys go to the other side as they are typed, so that the program there handles them. Not while lines are
     * put together on this side first.
     */
    @Volatile
    var keyByKey = true
        set(value) {
            field = value
            // Services without a terminal in mind often end lines with a line feed alone.
            synchronized(terminal) { terminal.newLinesReturn = !value }
        }

    /** Whether the other side learns of a new size. */
    @Volatile
    var tellsSize = true

    /** How arrow keys are to be sent, and whether pasted text is marked for the program there; see [Terminal]. */
    val applicationCursorKeys: Boolean get() = synchronized(terminal) { terminal.applicationCursorKeys }
    val bracketedPaste: Boolean get() = keyByKey && synchronized(terminal) { terminal.bracketedPaste }

    /** Shows [length] bytes from the other side. Returns what the terminal answers, to be sent back, or null. */
    fun receive(bytes: ByteArray, length: Int = bytes.size): String? {
        val answer = synchronized(terminal) {
            terminal.receive(bytes, length)
            answers.toString().also { answers.clear() }
        }
        _changes.update { it + 1 }
        return answer.ifEmpty { null }
    }

    /** Shows [text] made on this side, such as typed text the other side does not repeat. */
    fun show(text: String) {
        synchronized(terminal) { terminal.show(text) }
        _changes.update { it + 1 }
    }

    /** Fits the screen to a new size. Null when it has that already. Otherwise the other side has to be told. */
    fun resize(columns: Int, rows: Int): NewLayout? {
        val layout = synchronized(terminal) {
            val before = terminal.columns to terminal.rows
            // The cursor stays where it is in the text.
            val cursor = terminal.scrolledOff + terminal.cursorRow
            terminal.resize(columns, rows, redrawn = keyByKey && tellsSize)
            if (before == terminal.columns to terminal.rows) return null
            val shift = terminal.scrolledOff + terminal.cursorRow - cursor
            NewLayout(shift.takeIf { before.first == terminal.columns })
        }
        _changes.update { it + 1 }
        return layout
    }

    /** The line with number [number] as it is now, or an empty one when it is not kept. */
    fun line(number: Long): TerminalLine = synchronized(terminal) {
        val index = number - (terminal.scrolledOff - terminal.historySize)
        if (index in 0 until terminal.historySize + terminal.rows) terminal.line(index.toInt()) else TerminalLine.Empty
    }

    /** How much there is to show. */
    val extent: TerminalExtent
        get() = synchronized(terminal) {
            TerminalExtent(
                columns = terminal.columns,
                rows = terminal.rows,
                screenStart = terminal.scrolledOff,
                oldest = terminal.scrolledOff - terminal.historySize,
                cursorRow = if (terminal.cursorVisible) terminal.cursorRow else 0,
                alternate = terminal.isAlternate,
            )
        }

    /** Whether the cursor stands at the start of a row, so that something new can begin there. */
    val atRowStart: Boolean get() = synchronized(terminal) { terminal.cursorColumn == 0 }

    /** The size, as columns and rows. */
    val size: Pair<Int, Int> get() = synchronized(terminal) { terminal.columns to terminal.rows }

    /**
     * What to draw when the view is scrolled [back] lines into the history (0 is the live screen), with [extra]
     * lines more above it.
     */
    fun frame(back: Int = 0, extra: Int = 0): TerminalFrame = synchronized(terminal) {
        val history = terminal.historySize
        val shown = (history - back).coerceIn(0, history)
        val from = (shown - extra).coerceAtLeast(0)
        val start = terminal.scrolledOff
        TerminalFrame(
            columns = terminal.columns,
            rows = terminal.rows,
            lines = List(shown + terminal.rows - from) { terminal.line(from + it) },
            first = start - history + from,
            screenStart = start,
            oldest = start - history,
            cursor = TerminalCursor(terminal.cursorColumn, terminal.cursorRow, terminal.cursorShape)
                .takeIf { terminal.cursorVisible },
            inverse = terminal.inverseScreen,
            alternate = terminal.isAlternate,
        )
    }

    /**
     * The text from cell [fromColumn] of line [fromLine] to cell [toColumn] (included) of line [toLine], by line
     * number. Lines that only continue because the screen is narrow are joined again.
     */
    fun text(fromLine: Long, fromColumn: Int, toLine: Long, toColumn: Int): String = synchronized(terminal) {
        val oldest = terminal.scrolledOff - terminal.historySize
        val last = terminal.scrolledOff + terminal.rows - 1
        val first = fromLine.coerceAtLeast(oldest)
        buildString {
            for (number in first..toLine.coerceAtMost(last)) {
                val line = terminal.line((number - oldest).toInt())
                val goesOn = number < last && terminal.line((number - oldest).toInt() + 1).continues
                if (number > first && !line.continues) append('\n')
                append(
                    line.text(
                        from = if (number == fromLine) fromColumn else 0,
                        to = if (number == toLine) toColumn + 1 else if (goesOn) line.fullLength else line.length,
                        trim = number == toLine || !goesOn,
                    ),
                )
            }
        }
    }

    /** Everything shown so far that is still kept, as lines of text. */
    fun transcript(): List<String> = synchronized(terminal) { terminal.transcript() }
}
