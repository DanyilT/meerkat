package com.danyt.meerkat.core.terminal

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.withTranslation
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.rememberCopyText
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What the user does with a terminal on the screen, apart from its text: scrolling, selecting, text size. */
@Stable
class TerminalViewState(initialTextSize: Float) {
    /** The size of the text, in sp. */
    var textSize by mutableFloatStateOf(initialTextSize)
        internal set

    /** The selected text, or null. */
    internal var selection by mutableStateOf<TerminalSelection?>(null)

    /** Whether text is selected, so that there is something to copy. */
    val hasSelection: Boolean get() = selection != null

    // How far the view is scrolled back from the live screen, in lines.
    internal var scrolled by mutableFloatStateOf(0f)

    /** Selects everything that is kept. */
    fun selectAll(terminal: LiveTerminal) {
        val extent = terminal.extent
        selection = TerminalSelection(extent.oldest, 0, extent.screenStart + extent.rows - 1, extent.columns - 1)
    }

    /** Selects nothing. */
    fun clearSelection() {
        selection = null
    }

    /** The selected text, with lines the narrow screen broke joined again. */
    fun selectedText(terminal: LiveTerminal): String = selection?.ordered()
        ?.let { terminal.text(it.fromLine, it.fromColumn, it.toLine, it.toColumn) }.orEmpty()

    /** Goes back to the live screen, as when something is typed. */
    internal fun follow() {
        scrolled = 0f
    }

    companion object {
        const val DEFAULT_TEXT_SIZE = 13f
        val TextSizes = 7f..28f
    }
}

/**
 * Shows [terminal] and takes typing for it.
 *
 * A tap opens the keyboard, a drag scrolls through the history (or, in a full-screen program, moves its cursor), a
 * long press selects a word and dragging on extends the selection, and two fingers change the text size. The
 * number of columns and rows follows from the space and the text size; [onResize] is told when it changes.
 *
 * @param typing gets what is typed while the terminal has the focus.
 * @param enabled whether typing makes sense, that is, whether there is a connection.
 */
@Composable
internal fun TerminalView(
    terminal: LiveTerminal,
    state: TerminalViewState,
    typing: TerminalTyping,
    onResize: (columns: Int, rows: Int) -> Unit,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val density = LocalDensity.current
    val palette = rememberTerminalPalette()
    val textPixels = with(density) { state.textSize.sp.toPx() }
    val scale = density.density
    val painter = remember(textPixels, palette, scale) { TerminalPainter(textPixels, palette, scale) }
    val padding = with(density) { 8.dp.toPx() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val currentTyping by rememberUpdatedState(typing)
    val currentResize by rememberUpdatedState(onResize)
    val typeLabel = stringResource(R.string.terminal_type)
    val copyLabel = stringResource(R.string.terminal_copy_all)
    val copy = rememberCopyText()
    var size by remember { mutableStateOf(IntSize.Zero) }
    var focused by remember { mutableStateOf(false) }

    // Changes with every new piece of output. Read only while drawing, so new text redraws and does nothing else.
    var version by remember { mutableIntStateOf(0) }
    var alternate by remember { mutableStateOf(false) }
    LaunchedEffect(terminal) {
        var start = terminal.extent.screenStart
        terminal.changes.collect { change ->
            val extent = terminal.extent
            if (extent.alternate != alternate) {
                // The other screen has lines of its own.
                alternate = extent.alternate
                state.clearSelection()
            }
            // While the user reads the history, new lines must not push it away.
            if (state.scrolled > 0) {
                val moved = extent.screenStart - start
                state.scrolled = (state.scrolled + moved).coerceIn(0f, extent.history.toFloat())
            }
            start = extent.screenStart
            version = change
        }
    }

    // The number of cells follows the space. While the keyboard slides in or out, only its final place counts.
    LaunchedEffect(size, painter, terminal) {
        if (size == IntSize.Zero) return@LaunchedEffect
        val columns = ((size.width - 2 * padding) / painter.cellWidth).toInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        val rows = (size.height / painter.cellHeight).toInt().coerceIn(MIN_ROWS, MAX_ROWS)
        if (terminal.size == columns to rows) return@LaunchedEffect
        delay(RESIZE_DELAY_MILLIS)
        if (terminal.resize(columns, rows)) {
            // Lines were laid out anew, so what was selected is somewhere else now.
            state.clearSelection()
            currentResize(columns, rows)
        }
    }

    /** The line under [position], and the place on it in cells: 0 at its start, 1.5 in the middle of the second. */
    fun placeAt(position: Offset): Pair<Long, Float> {
        val extent = terminal.extent
        val top = topOf(extent.cursorRow, state, painter, size.height)
        val line = extent.screenStart + floor((position.y - top) / painter.cellHeight).toLong()
        val across = (position.x - padding) / painter.cellWidth
        return line.coerceIn(extent.oldest, extent.screenStart + extent.rows - 1) to
            across.coerceIn(0f, extent.columns.toFloat())
    }

    /** The cell under [position]: a line number and a column. */
    fun cellAt(position: Offset): Pair<Long, Int> {
        val (line, across) = placeAt(position)
        return line to across.toInt().coerceAtMost(terminal.size.first - 1)
    }

    var pendingKeys by remember { mutableFloatStateOf(0f) }
    val scroll = rememberScrollableState { delta ->
        if (alternate) {
            // A full-screen program has no history to scroll. Its own text moves with the arrow keys.
            pendingKeys += delta
            while (abs(pendingKeys) >= painter.cellHeight) {
                currentTyping.key(if (pendingKeys > 0) TerminalKey.Up else TerminalKey.Down)
                pendingKeys -= if (pendingKeys > 0) painter.cellHeight else -painter.cellHeight
            }
            delta
        } else {
            val before = state.scrolled
            val history = terminal.extent.history.toFloat()
            state.scrolled = (before + delta / painter.cellHeight).coerceIn(0f, history)
            (state.scrolled - before) * painter.cellHeight
        }
    }

    Spacer(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { size = it }
            .focusRequester(focus)
            .onFocusChanged { focused = it.isFocused }
            .then(if (enabled) Modifier.terminalTyping(typing) else Modifier)
            .focusTarget()
            .semantics {
                // What can be seen at the moment. Reading the version makes a screen reader hear about new text. It
                // would not read any of it if this had a description as well.
                val seen = terminal.frame(back = state.scrolled.toInt()).takeIf { version >= 0 }
                text = AnnotatedString(seen?.lines.orEmpty().readable())
                if (enabled) {
                    onClick(typeLabel) {
                        focus.requestFocus()
                        keyboard?.show()
                        true
                    }
                }
                customActions = listOf(
                    CustomAccessibilityAction(copyLabel) {
                        copy(terminal.transcript().joinToString("\n"))
                        true
                    },
                )
            }
            // Two fingers change the text size. Seen first, so the scrolling below does not take them.
            .pointerInput(state) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val fingers = event.changes.count { it.pressed }
                        if (fingers > 1) {
                            val zoomed = state.textSize * event.calculateZoom()
                            state.textSize = zoomed.coerceIn(TerminalViewState.TextSizes)
                            event.changes.forEach { it.consume() }
                        }
                    } while (fingers > 0)
                }
            }
            .scrollable(
                state = scroll,
                orientation = Orientation.Vertical,
                enabled = !state.hasSelection || !alternate,
                flingBehavior = if (alternate) NoFling else ScrollableDefaults.flingBehavior(),
            )
            .pointerInput(terminal, painter, enabled) {
                detectTapGestures(
                    onTap = {
                        if (state.hasSelection) {
                            state.clearSelection()
                        } else if (enabled) {
                            focus.requestFocus()
                            keyboard?.show()
                        }
                    },
                )
            }
            .pointerInput(terminal, painter) {
                var anchor: TerminalSelection? = null
                detectDragGesturesAfterLongPress(
                    onDragStart = { position ->
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        val (line, column) = cellAt(position)
                        anchor = wordAt(terminal, line, column).also { state.selection = it }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val (line, column) = cellAt(change.position)
                        state.selection = anchor?.extendedTo(line, column)
                    },
                )
            }
            // The two ends of a selection can be dragged on.
            .pointerInput(terminal, painter) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val selection = state.selection?.ordered() ?: return@awaitEachGesture
                    val extent = terminal.extent
                    val top = topOf(extent.cursorRow, state, painter, size.height)
                    val from = extent.screenStart
                    val start = handleAt(selection.fromLine, selection.fromColumn, from, top, padding, painter)
                    val end = handleAt(selection.toLine, selection.toColumn + 1, from, top, padding, painter)
                    val reach = HandleReach.toPx()
                    val toStart = (down.position - start).getDistance()
                    val toEnd = (down.position - end).getDistance()
                    if (minOf(toStart, toEnd) > reach) return@awaitEachGesture
                    down.consume()
                    val movesStart = toStart < toEnd
                    // The finger covers the text, so the end follows a little above it.
                    val shift = (if (movesStart) start else end) - down.position - Offset(0f, painter.cellHeight / 2)
                    drag(down.id) { change ->
                        change.consume()
                        // The handles stand between cells, the last one behind the last cell.
                        val (line, across) = placeAt(change.position + shift)
                        val edge = across.roundToInt()
                        state.selection = if (movesStart) {
                            selection.copy(fromLine = line, fromColumn = edge.coerceAtMost(extent.columns - 1))
                        } else {
                            selection.copy(toLine = line, toColumn = (edge - 1).coerceAtLeast(0))
                        }
                    }
                }
            }
            .drawBehind {
                version
                drawTerminal(terminal, state, painter, palette, padding, focused, showCursor = enabled)
            },
    )
}

/** Lifting the finger ends the movement: a fling would send a burst of arrow keys. */
private object NoFling : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float = 0f
}

/** Where the top of the live screen is drawn. Above the view's edge while the view is scrolled up from it. */
private fun topOf(cursorRow: Int, state: TerminalViewState, painter: TerminalPainter, height: Int): Float {
    // While the keyboard slides in the view is shorter than the screen for a moment. Keep the cursor in view.
    val cursorEnd = (cursorRow + 1) * painter.cellHeight
    val squeezed = (height - cursorEnd).coerceAtMost(0f)
    return squeezed + state.scrolled * painter.cellHeight
}

private fun DrawScope.drawTerminal(
    terminal: LiveTerminal,
    state: TerminalViewState,
    painter: TerminalPainter,
    palette: TerminalPalette,
    padding: Float,
    focused: Boolean,
    showCursor: Boolean,
) {
    val lineHeight = painter.cellHeight
    val frame = terminal.frame(back = state.scrolled.toInt(), extra = 1)
    val top = topOf(frame.cursor?.row ?: 0, state, painter, size.height.toInt())
    val selection = state.selection?.ordered()
    val inverseBackground = if (frame.inverse) palette.text else palette.background
    if (frame.inverse) drawRect(Color(inverseBackground))
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        native.withTranslation(padding, 0f) {
            frame.lines.forEachIndexed { index, line ->
                val number = frame.first + index
                val y = top + (number - frame.screenStart) * lineHeight
                if (y + lineHeight < 0 || y > size.height) return@forEachIndexed
                val cursor = frame.cursor?.takeIf { showCursor && frame.screenStart + it.row == number }
                painter.draw(this, line, number, y, frame.inverse, selection, cursor, focused, frame.columns)
            }
        }
    }
    if (selection != null) {
        val radius = HandleRadius.toPx()
        listOf(
            handleAt(selection.fromLine, selection.fromColumn, frame.screenStart, top, padding, painter),
            handleAt(selection.toLine, selection.toColumn + 1, frame.screenStart, top, padding, painter),
        ).forEach { drawCircle(Color(palette.cursor), radius, it) }
    }
}

/** The dot under one end of a selection. */
private fun handleAt(
    line: Long,
    column: Int,
    screenStart: Long,
    top: Float,
    padding: Float,
    painter: TerminalPainter,
) = Offset(
    x = padding + column * painter.cellWidth,
    y = top + (line - screenStart + 1) * painter.cellHeight + painter.cellHeight * HANDLE_DROP,
)

/** The word at a place, with what of it stands in other rows, or the single cell when there is none. */
private fun wordAt(terminal: LiveTerminal, line: Long, column: Int): TerminalSelection {
    val columns = terminal.size.first
    var first = line
    while (line - first < MAX_ROWS_OF_WORD && terminal.line(first).continues) first--
    var last = line
    while (last - line < MAX_ROWS_OF_WORD && terminal.line(last + 1).continues) last++
    // One character for each cell, so that places in the text are places on the screen.
    val text = StringBuilder()
    val starts = (first..last).map { number ->
        val row = terminal.line(number)
        val length = row.lengthOn(columns).let { if (number < last) minOf(it, row.fullLength) else it }
        text.length.also { for (at in 0 until length) text.append(cellAsChar(row.code(at))) }
    }

    fun rowOf(at: Int) = starts.indexOfLast { it <= at }
    val at = starts[(line - first).toInt()] + column
    val word = at.takeIf { it < text.length && rowOf(it) == (line - first).toInt() }?.let { wordIn(text, it) }
        ?: return TerminalSelection(line, column, line, column)
    val (fromRow, toRow) = rowOf(word.first) to rowOf(word.last)
    return TerminalSelection(
        fromLine = first + fromRow,
        fromColumn = word.first - starts[fromRow],
        toLine = first + toRow,
        toColumn = word.last - starts[toRow],
    )
}

private fun cellAsChar(code: Int): Char = when (code) {
    TerminalLine.BLANK -> ' '
    in 1..0xFFFF -> code.toChar()
    // The second half of a wide character, or one that takes two chars. All that counts is that it is part of a word.
    else -> '\uFFFD'
}

/** Where the word at [at] in [text] begins and ends, or null when there is none. A web address is one word. */
internal fun wordIn(text: CharSequence, at: Int): IntRange? {
    WebAddress.findAll(text).firstOrNull { at in it.range }?.let { return it.range }
    if (isWordEnd(text[at])) return null
    var from = at
    var to = at
    while (from > 0 && !isWordEnd(text[from - 1])) from--
    while (to + 1 < text.length && !isWordEnd(text[to + 1])) to++
    return from..to
}

// Addresses, paths, and names of files and interfaces are what people copy, so their punctuation is part of them.
private fun isWordEnd(char: Char) = char.isWhitespace() || char in "\"'`()[]{}<>|;,="

/** The signs at its end belong to the sentence around it. */
private val WebAddress = Regex("https?://[^\\s\"'`<>|]*[^\\s\"'`<>|.,;:!?()\\[\\]\\{\\}]", RegexOption.IGNORE_CASE)

/** This word and everything up to another cell. */
private fun TerminalSelection.extendedTo(line: Long, column: Int): TerminalSelection {
    val before = line < fromLine || (line == fromLine && column < fromColumn)
    return if (before) TerminalSelection(line, column, toLine, toColumn) else {
        val further = line > toLine || column > toColumn
        if (further) TerminalSelection(fromLine, fromColumn, line, column) else this
    }
}

private fun List<TerminalLine>.readable(): String = joinToString("\n") { it.text() }.trimEnd()

private val HandleReach = 28.dp
private val HandleRadius = 7.dp
private const val HANDLE_DROP = 0.2f
private const val RESIZE_DELAY_MILLIS = 90L

/** How far a word is followed in each direction. */
private const val MAX_ROWS_OF_WORD = 40
private const val MIN_COLUMNS = 10
private const val MAX_COLUMNS = 500
private const val MIN_ROWS = 2
private const val MAX_ROWS = 300
