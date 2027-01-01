package com.danyt.meerkat.core.terminal

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.graphics.withTranslation
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.isExploredByTouch
import com.danyt.meerkat.core.design.isKeyboardMoving
import com.danyt.meerkat.core.design.keyboardGivesBack
import com.danyt.meerkat.core.design.rememberCopyText
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the user does with a terminal on the screen, apart from its text: scrolling, selecting, text size. */
@Stable
class TerminalViewState(initialTextSize: Float) {
    /** The size of the text, in sp. */
    var textSize by mutableFloatStateOf(initialTextSize)
        internal set

    /** The selected text, or null. */
    internal var selection by mutableStateOf<TerminalSelection?>(null)

    /** The search in the text, which marks what it finds there. */
    internal val search = TerminalSearch()

    /** What a menu that lies over the terminal is about, or null. It looks selected as well. */
    internal var marked by mutableStateOf<TerminalSelection?>(null)

    /** Whether text is selected, so that there is something to copy. */
    val hasSelection: Boolean get() = selection != null

    // How far the view is scrolled back from the live screen, in lines.
    internal var scrolled by mutableFloatStateOf(0f)

    /** Selects everything that is kept. */
    fun selectAll(terminal: LiveTerminal) {
        val extent = terminal.extent
        selection = TerminalSelection(extent.oldest, 0, extent.screenStart + extent.rows - 1, extent.columns - 1)
    }

    /** Selects and marks nothing. */
    fun clearSelection() {
        selection = null
        marked = null
    }

    /** The selected text, with lines the narrow screen broke joined again. */
    fun selectedText(terminal: LiveTerminal): String = selection?.ordered()
        ?.let { terminal.text(it.fromLine, it.fromColumn, it.toLine, it.toColumn) }.orEmpty()

    /** Brings [line] of [terminal] into sight, near the middle, unless it can be seen already. */
    internal suspend fun reveal(terminal: LiveTerminal, line: Long, spec: AnimationSpec<Float>) {
        val extent = terminal.extent
        val top = extent.screenStart - scrolled
        if (line >= top + 1 && line <= top + extent.rows - 2) return
        // By the line at the top, as more of them can come in on the way.
        val goal = line - extent.rows / 2f
        animate(0f, 1f, animationSpec = spec) { part, _ ->
            val now = terminal.extent
            scrolled = (now.screenStart - lerp(top, goal, part)).coerceIn(0f, now.history.toFloat())
        }
    }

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
 * A device or a domain that was tapped in the text of a terminal.
 *
 * @property cells where it stands in the text.
 * @property place where it is in the view, in pixels.
 */
internal data class TappedHost(val host: HostInText, val cells: TerminalSelection, val place: IntRect)

/**
 * Shows [terminal] and takes typing for it.
 *
 * A tap opens the keyboard, a drag scrolls through the history (or, in a full-screen program, moves its cursor), a
 * long press selects a word and dragging on extends the selection, and two fingers change the text size. The
 * number of columns and rows follows from the space and the text size; [onResize] is told when it changes.
 *
 * @param typing gets what is typed while the terminal has the focus.
 * @param onTapHost called in place of opening the keyboard when the tap was on a device or a domain. Not on the line
 *   with the cursor, where one types.
 * @param enabled whether typing makes sense, that is, whether there is a connection.
 */
@Composable
internal fun TerminalView(
    terminal: LiveTerminal,
    state: TerminalViewState,
    typing: TerminalTyping,
    onResize: (columns: Int, rows: Int) -> Unit,
    focus: FocusRequester,
    onTapHost: (TappedHost) -> Unit,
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
    val resources = LocalResources.current
    val isExplored = isExploredByTouch()
    val copy = rememberCopyText()
    val currentOnTapHost by rememberUpdatedState(onTapHost)
    val finder = remember { HostFinder() }
    val animates = AppTheme.animationsEnabled
    val scope = rememberCoroutineScope()
    // The size of the view, and the one that it is about to have once the keyboard has gone.
    var size by remember { mutableStateOf(IntSize.Zero) }
    var nextSize by remember { mutableStateOf(IntSize.Zero) }
    val givesBack = keyboardGivesBack()
    val isKeyboardMoving = isKeyboardMoving()
    // The size of the terminal in cells, and the one that the other side was told.
    var newSize by remember(terminal) { mutableStateOf<Pair<Int, Int>?>(null) }
    var toldSize by remember(terminal) { mutableStateOf<Pair<Int, Int>?>(null) }
    // How far below its place the text is drawn, in pixels. Away from 0 only while it glides there.
    val glide = remember { Animatable(0f) }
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

    fun topNow(extent: TerminalExtent) = topOf(extent.cursorRow, state, painter, size.height) + glide.value

    // The number of cells follows the space. While the keyboard slides in, only its final place counts. One that slides
    // out says so at once: the terminal takes its new size then, and its text goes down with the keyboard. That of a
    // full-screen program stays where it is until the program draws it anew.
    LaunchedEffect(nextSize, painter, terminal) {
        if (nextSize == IntSize.Zero) return@LaunchedEffect
        val columns = ((nextSize.width - 2 * padding) / painter.cellWidth).toInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        val rows = (nextSize.height / painter.cellHeight).toInt().coerceIn(MIN_ROWS, MAX_ROWS)
        val before = terminal.size
        if (before == columns to rows) return@LaunchedEffect
        if (terminal.extent.alternate) withTimeoutOrNull(MOVING_MILLIS) { snapshotFlow(isKeyboardMoving).first { !it } }
        if (nextSize == size || rows < before.second) delay(RESIZE_DELAY_MILLIS)
        val old = terminal.extent
        val from = topNow(old) + old.cursorRow * painter.cellHeight
        val layout = terminal.resize(columns, rows) ?: return@LaunchedEffect
        state.search.laidOut(layout.shift)
        // Lines were laid out anew, so what was selected is somewhere else now.
        state.clearSelection()
        val new = terminal.extent
        val to = topNow(new) + new.cursorRow * painter.cellHeight
        // What is left of the way, so that it does not jump. A full-screen program draws everything again by itself.
        if (animates && before.first == columns && !new.alternate) {
            val rest = glide.value + from - to
            scope.launch {
                glide.snapTo(rest)
                glide.animateTo(0f, tween(GLIDE_MILLIS))
            }
        }
        newSize = columns to rows
    }

    // The other side hears of a new size once nothing moves any more: there can be several of them on the way, and a
    // gesture that only looks at what is behind the keyboard ends with the old one.
    LaunchedEffect(newSize, terminal) {
        val size = newSize ?: return@LaunchedEffect
        if (toldSize != null) {
            withTimeoutOrNull(MOVING_MILLIS) { snapshotFlow(isKeyboardMoving).first { !it } }
            delay(RESIZE_DELAY_MILLIS)
        }
        if (size != toldSize) currentResize(size.first, size.second)
        toldSize = size
    }

    /** The line under [position], and the place on it in cells: 0 at its start, 1.5 in the middle of the second. */
    fun placeAt(position: Offset): Pair<Long, Float> {
        val extent = terminal.extent
        val line = extent.screenStart + floor((position.y - topNow(extent)) / painter.cellHeight).toLong()
        val across = (position.x - padding) / painter.cellWidth
        return line.coerceIn(extent.oldest, extent.screenStart + extent.rows - 1) to
            across.coerceIn(0f, extent.columns.toFloat())
    }

    /** The cell under [position]: a line number and a column. */
    fun cellAt(position: Offset): Pair<Long, Int> {
        val (line, across) = placeAt(position)
        return line to across.toInt().coerceAtMost(terminal.size.first - 1)
    }

    /** [host], which row [line] of [text] has a part of. */
    fun tapped(text: TerminalText, host: HostInText, line: Long): TappedHost {
        val extent = terminal.extent
        val cells = text.selectionOf(host.cells)
        // Only the one row, when it stands in several of them.
        val from = if (cells.fromLine == line) cells.fromColumn else 0
        val to = if (cells.toLine == line) (cells.toColumn + 1).coerceAtMost(extent.columns) else extent.columns
        val top = topNow(extent) + (line - extent.screenStart) * painter.cellHeight
        val place = Rect(
            left = padding + from * painter.cellWidth,
            top = top,
            right = padding + to * painter.cellWidth,
            bottom = top + painter.cellHeight,
        )
        return TappedHost(host, cells, place.roundToIntRect())
    }

    /** The device or the domain under [position], or null. */
    fun hostAt(position: Offset): TappedHost? {
        val (line, column) = cellAt(position)
        if (enabled && line in terminal.typedRows()) return null
        val text = TerminalText.around(terminal, line)
        val at = text.cellAt(line, column) ?: return null
        val host = finder.find(text).firstOrNull { at in it.cells } ?: return null
        // The finger can also have been below the last line, or in the margin.
        val found = tapped(text, host, line)
        return found.takeIf { position.y.toInt() in it.place.top..it.place.bottom && position.x >= padding }
    }

    /** All of those that can be seen, the last one first: what they are, and how to get the rest. */
    fun hostsInSight(): List<Pair<String, () -> TappedHost>> {
        val frame = terminal.frame(back = state.scrolled.toInt())
        val seen = frame.first until frame.first + frame.lines.size
        val typed = if (enabled) terminal.typedRows() else LongRange.EMPTY
        val found = mutableListOf<Pair<String, () -> TappedHost>>()
        var line = seen.first
        while (line in seen) {
            val text = TerminalText.around(terminal, line)
            line = text.numbers.last + 1
            if (text.numbers.first in typed || text.numbers.last in typed) continue
            finder.find(text).forEach { host ->
                val rows = text.selectionOf(host.cells).run { fromLine..toLine }
                if (rows.last < seen.first || rows.first > seen.last) return@forEach
                found += host.text to { tapped(text, host, line = minOf(rows.last, seen.last)) }
            }
        }
        return found.asReversed().distinctBy { it.first }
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
            .onSizeChanged {
                size = it
                nextSize = IntSize(it.width, it.height + givesBack())
            }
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
                val copyAll = CustomAccessibilityAction(copyLabel) {
                    copy(terminal.transcript().joinToString("\n"))
                    true
                }
                // With a screen reader nobody can tap a single word. Without one this would be looked up for nothing.
                val hosts = if (isExplored) hostsInSight().take(MAX_SPOKEN_HOSTS) else emptyList()
                customActions = listOf(copyAll) + hosts.map { (name, host) ->
                    CustomAccessibilityAction(resources.getString(R.string.terminal_host, name)) {
                        currentOnTapHost(host())
                        true
                    }
                }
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
                    onTap = { position ->
                        val host = if (state.hasSelection) null else hostAt(position)
                        when {
                            state.hasSelection -> state.clearSelection()
                            host != null -> currentOnTapHost(host)
                            enabled -> {
                                focus.requestFocus()
                                keyboard?.show()
                            }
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
                        // Or the single cell, when there is no word.
                        val word = wordAt(terminal, line, column) ?: TerminalSelection(line, column, line, column)
                        anchor = word
                        state.selection = word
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
                    val top = topNow(extent)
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
                val look = TerminalLook(painter, palette, finder, padding, focused, showCursor = enabled)
                drawTerminal(terminal, state, look, glide.value)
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

/** What a terminal is drawn with, apart from its text. */
private class TerminalLook(
    val painter: TerminalPainter,
    val palette: TerminalPalette,
    val finder: HostFinder,
    val padding: Float,
    val focused: Boolean,
    val showCursor: Boolean,
)

private fun DrawScope.drawTerminal(
    terminal: LiveTerminal,
    state: TerminalViewState,
    look: TerminalLook,
    glide: Float,
) = with(look) {
    val lineHeight = painter.cellHeight
    // Text that comes up to its place leaves room for more lines above it.
    val extra = 1 + ceil(glide.coerceAtLeast(0f) / lineHeight).toInt()
    val frame = terminal.frame(back = state.scrolled.toInt(), extra = extra)
    val top = topOf(frame.cursor?.row ?: 0, state, painter, size.height.toInt()) + glide
    val selection = state.selection?.ordered()
    val marked = selection ?: state.marked
    val inverseBackground = if (frame.inverse) palette.text else palette.background
    if (frame.inverse) drawRect(Color(inverseBackground))
    // Not on the line with the cursor: nothing opens from there.
    val cursorLine = frame.cursor?.takeIf { showCursor }?.let { frame.screenStart + it.row }
    val typed = cursorLine?.let { typedRows(it, terminal::line) } ?: LongRange.EMPTY
    val hosts = finder.columnsIn(frame, except = typed, terminal::line)
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        native.withTranslation(padding, 0f) {
            frame.lines.forEachIndexed { index, line ->
                val number = frame.first + index
                val y = top + (number - frame.screenStart) * lineHeight
                if (y + lineHeight < 0 || y > size.height) return@forEachIndexed
                val cursor = frame.cursor?.takeIf { showCursor && frame.screenStart + it.row == number }
                val marks = RowMarks(marked, hosts[index], state.search.marksIn(number))
                painter.draw(this, line, number, y, frame.inverse, marks, cursor, focused, frame.columns)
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

/** The rows where one types, or none while a program hides the cursor; see the other one. */
private fun LiveTerminal.typedRows(): LongRange =
    frame().run { cursor?.let { screenStart + it.row } }?.let { typedRows(it, ::line) } ?: LongRange.EMPTY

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
private const val GLIDE_MILLIS = 200

/** How long to wait for a keyboard at most. */
private const val MOVING_MILLIS = 3_000L

/** More would bury the other actions of a screen reader. */
private const val MAX_SPOKEN_HOSTS = 8

private const val MIN_COLUMNS = 10
private const val MAX_COLUMNS = 500
private const val MIN_ROWS = 2
private const val MAX_ROWS = 300
