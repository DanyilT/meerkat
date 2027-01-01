package com.danyt.meerkat.core.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.SearchField
import com.danyt.meerkat.core.design.SearchFieldPadding
import com.danyt.meerkat.core.design.SearchIconSize
import com.danyt.meerkat.core.design.rememberAnnouncer
import com.danyt.meerkat.core.design.towards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/** A search in the text of a terminal: what for, and what it has found. */
@Stable
internal class TerminalSearch {
    val text = TextFieldState()
    var isOpen by mutableStateOf(false)
        private set

    /** Whether the user types into its field. */
    var hasFocus = false

    /** Everything that was found, from the oldest to the newest, and which of them is looked at. */
    var matches by mutableStateOf(emptyList<TerminalSelection>())
        private set

    /** Whether there are more, which are older. */
    var isCut by mutableStateOf(false)
        private set
    var current by mutableIntStateOf(0)
        private set

    /** Goes up when another match is to be looked at: after a step, and for other words. */
    var visit by mutableIntStateOf(0)
        private set

    /** What [matches] are for. */
    var query by mutableStateOf("")
        private set
    private var byLine by mutableStateOf(emptyMap<Long, List<Int>>())

    /** Whether the rows were broken in other places since, so that no place is right any more. */
    private var isOutdated = false

    /** The one that is looked at, or null. */
    val shown: TerminalSelection? get() = matches.getOrNull(current)

    fun open() {
        clear()
        isOpen = true
    }

    /** What is in the field stays until that has gone, see [clear]. */
    fun close() {
        isOpen = false
    }

    /** Forgets what was searched for, and what was found. */
    fun clear() {
        text.clearText()
        found("", Findings(emptyList(), size = 0 to 0, isCut = false))
    }

    /**
     * Takes what was found for [query]. That begins with the newest one. When only the text in the terminal has
     * changed, it stays with the one that is looked at.
     */
    fun found(query: String, found: Findings) {
        val before = shown.takeIf { query == this.query }
        val fromEnd = matches.size - current
        if (query != this.query || before == null && found.places.isNotEmpty()) visit++
        this.query = query
        isCut = found.isCut
        put(found.places)
        // Or as far from the end as it was, where its place says nothing any more.
        val same = before?.takeUnless { isOutdated }?.let(matches::indexOf)?.takeIf { it >= 0 }
        current = when {
            before == null -> matches.lastIndex
            else -> same ?: (matches.size - fromEnd)
        }.coerceIn(0, maxOf(0, matches.lastIndex))
        isOutdated = false
    }

    /**
     * The terminal was laid out anew: the same line has a number that is [shift] higher now. Null when rows were broken
     * in other places, which only the next search can find again.
     */
    fun laidOut(shift: Long?) {
        if (shift == null || isOutdated) {
            isOutdated = true
            byLine = emptyMap()
        } else if (shift != 0L) {
            put(matches.map { it.copy(fromLine = it.fromLine + shift, toLine = it.toLine + shift) })
        }
    }

    private fun put(places: List<TerminalSelection>) {
        matches = places
        byLine = buildMap<Long, MutableList<Int>> {
            places.forEachIndexed { index, match ->
                for (line in match.fromLine..match.toLine) getOrPut(line) { mutableListOf() } += index
            }
        }
    }

    /** Goes to the next match, or the one before. After the last one comes the first. */
    fun step(by: Int) {
        if (matches.isEmpty()) return
        current = (current + by).mod(matches.size)
        visit++
    }

    /** What of the matches is in [line]. */
    fun marksIn(line: Long): List<SearchMark> = byLine[line].orEmpty().takeIf { isOpen }.orEmpty().map { index ->
        val match = matches[index]
        val from = if (match.fromLine == line) match.fromColumn else 0
        val to = if (match.toLine == line) match.toColumn else Int.MAX_VALUE
        SearchMark(from..to, isShown = index == current)
    }
}

/**
 * What [find] has found.
 *
 * @property size that of the terminal at that moment, in columns and rows. With another one each line has another
 *   number.
 * @property isCut whether there are more, which are older.
 */
internal class Findings(val places: List<TerminalSelection>, val size: Pair<Int, Int>, val isCut: Boolean)

/** The [columns] of something that was found, and whether it is the one that is looked at. */
internal class SearchMark(val columns: IntRange, val isShown: Boolean)

/**
 * Everything in the terminal that reads like [query], whether in capitals or not, from the oldest to the newest. Of
 * very many only the newest ones.
 */
internal fun LiveTerminal.find(query: String): Findings {
    val wanted = query.inCells()
    val frame = frame(extra = Int.MAX_VALUE)
    val size = frame.columns to frame.rows
    if (wanted.isEmpty()) return Findings(emptyList(), size, isCut = false)
    // Many signs are the same there, such as all emoji.
    val isVague = cellAsChar(TerminalLine.WIDE_REST) in wanted
    val lines = frame.lines
    val found = ArrayDeque<TerminalSelection>()
    var to = lines.size
    while (to > 0 && found.size < MAX_MATCHES) {
        var from = to - 1
        while (from > 0 && lines[from].continues) from--
        val text = TerminalText(frame.first + from, lines.subList(from, to))
        var at = text.cells.lastIndexOf(wanted, ignoreCase = true)
        while (at >= 0 && found.size < MAX_MATCHES) {
            val range = at until at + wanted.length
            val isIt = !text.isHidden(at) && (!isVague || text.textIn(range).sameSigns(query))
            if (isIt) found.addFirst(text.selectionOf(range))
            // None of them begins in the one that was just found.
            at = if (at == 0) -1 else text.cells.lastIndexOf(wanted, at - (if (isIt) wanted.length else 1), true)
        }
        to = from
    }
    return Findings(found, size, isCut = found.size == MAX_MATCHES)
}

/** Whether both look the same, apart from the signs that take no cell. A terminal leaves out some of them. */
private fun String.sameSigns(other: String): Boolean {
    fun String.signs() = codePoints().filter { cellWidth(it) > 0 }.toArray().let { String(it, 0, it.size) }
    return signs().equals(other.signs(), ignoreCase = true)
}

/** This text the way it stands in the cells of a [TerminalText]. */
private fun String.inCells(): String = buildString {
    this@inCells.codePoints().forEach { code ->
        val width = cellWidth(code)
        if (width > 0) append(cellAsChar(code))
        if (width > 1) append(cellAsChar(TerminalLine.WIDE_REST))
    }
}

/** Keeps [search] up to date while it is open and text comes in to [terminal]. Not while the app is out of sight. */
@Composable
internal fun Searches(search: TerminalSearch, terminal: LiveTerminal) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(search.isOpen, terminal, lifecycle) {
        if (!search.isOpen) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Much text can come in at once. Each time all of it is read, so there is a pause in between.
            snapshotFlow { search.text.text.toString() }.combine(terminal.changes) { query, _ -> query }.conflate()
                .collect { query ->
                    val found = withContext(Dispatchers.Default) { terminal.find(query) }
                    // It can be closed by now, or have another size, and then the next look is on its way.
                    if (search.isOpen && found.size == terminal.size) search.found(query, found)
                    delay(SEARCH_PAUSE_MILLIS)
                }
        }
    }
}

/** Says what is looked at, for those who do not see it: the line that it stands in. */
@Composable
private fun SaysMatch(search: TerminalSearch, terminal: LiveTerminal) {
    val say = rememberAnnouncer()
    val resources = LocalResources.current
    LaunchedEffect(search.visit) {
        if (search.query.isEmpty()) return@LaunchedEffect
        delay(SAY_AFTER_MILLIS)
        val match = search.shown ?: return@LaunchedEffect say(resources.getString(R.string.terminal_search_none))
        val line = TerminalText.around(terminal, match.fromLine).run { textIn(cells.indices) }.trim()
        say(resources.getString(R.string.terminal_search_match, search.current + 1, search.matches.size) + ". " + line)
    }
}

/**
 * The field of a search, with the keys that go from one match to the next and the one that closes it.
 *
 * @param growth how it comes out of the key that has opened it.
 */
@Composable
internal fun SearchRow(
    search: TerminalSearch,
    terminal: LiveTerminal,
    growth: SearchGrowth,
    onClose: () -> Unit,
) {
    val colors = AppTheme.colors
    val field = remember { FocusRequester() }
    // Also when it is opened again while it is still on its way out.
    LaunchedEffect(search.isOpen) { if (search.isOpen) field.requestFocus() }
    DisposableEffect(search) { onDispose { if (!search.isOpen) search.clear() } }
    SaysMatch(search, terminal)
    Row(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WithTerminalKeyboard {
            SearchField(
                state = search.text,
                modifier = Modifier
                    .weight(1f)
                    .grows(growth)
                    .onFocusChanged { search.hasFocus = it.hasFocus }
                    .focusRequester(field),
                hasFrame = false,
                // The line before is where one looks next, as it begins with the newest one.
                onSearch = { search.step(-1) },
                trailing = { MatchCount(search) },
                iconTint = colors.label.towards(colors.secondaryLabel, growth.share),
            )
        }
        Row(
            // Only once the other keys have made room.
            modifier = Modifier.graphicsLayer { alpha = (growth.share * 2 - 1).coerceAtLeast(0f) },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PillKey(
                onPress = { search.step(-1) },
                text = stringResource(R.string.terminal_search_up),
                icon = AppIcons.ChevronUp,
                repeats = true,
            )
            PillKey(
                onPress = { search.step(1) },
                text = stringResource(R.string.terminal_search_down),
                icon = AppIcons.ChevronDown,
                repeats = true,
            )
            PillKey(onClose, stringResource(R.string.terminal_search_close), icon = AppIcons.Close)
        }
    }
}

@Composable
private fun MatchCount(search: TerminalSearch) {
    if (search.query.isEmpty()) return
    val count = search.matches.size
    val none = stringResource(R.string.terminal_search_none)
    val said = if (count == 0) none else stringResource(R.string.terminal_search_match, search.current + 1, count)
    Text(
        text = if (count == 0) none else "${search.current + 1}/$count" + if (search.isCut) "+" else "",
        style = AppTheme.typography.caption,
        color = AppTheme.colors.secondaryLabel,
        maxLines = 1,
        modifier = Modifier.padding(start = 6.dp).semantics { contentDescription = said },
    )
}

/**
 * How the key with the magnifier becomes the field of the search, and the other way round. There is only one thing to
 * be seen at any moment: from the first one on the field stands exactly where the key was and looks like it, and the
 * key itself is hidden. The other keys make room for it.
 */
@Stable
internal class SearchGrowth(private val shown: State<Float>) {
    /** How much of the way is done, from 0 for the key to 1 for the field. */
    val share: Float get() = shown.value

    /** The row that the field is in, the one of the keys, which is pushed aside in it, and the key in that. */
    var row: LayoutCoordinates? = null
    var keys: LayoutCoordinates? = null
    var key: LayoutCoordinates? = null

    /** The bounds of the field in the row, once it is there. */
    var field by mutableStateOf(Rect.Zero)
    private var start = Rect.Zero

    /** The bounds of the key where nothing pushes it aside. While there are no keys, those it had last. */
    fun start(): Rect {
        val (from, to) = keys to key
        if (from?.isAttached == true && to?.isAttached == true) {
            start = from.localBoundingBoxOf(to, clipBounds = false)
        }
        return start
    }

    /** The pill at the moment, in the row. */
    fun pill(): Rect = lerp(start(), field, share)
}

/** Draws what this is on as the pill of [growth], with the magnifier on its way from the middle of the key. */
@Composable
private fun Modifier.grows(growth: SearchGrowth): Modifier {
    val colors = AppTheme.colors
    val background = colors.background
    val path = remember { Path() }
    return onPlaced { field -> growth.row?.let { growth.field = it.localBoundingBoxOf(field, clipBounds = false) } }
        .drawWithContent {
            val part = growth.share
            val pill = growth.pill().translate(-growth.field.topLeft)
            path.rewind()
            path.addRoundRect(RoundRect(pill, CornerRadius(pill.height / 2)))
            // Both colors let something through, and nothing is to be seen behind it on its way.
            val from = colors.fill.compositeOver(background)
            drawPath(path, lerp(from, colors.card.compositeOver(background), part))
            val icon = Offset((SearchFieldPadding + SearchIconSize / 2).toPx(), size.height / 2)
            val fromKey = growth.start().center.x - growth.field.left - icon.x
            clipPath(path) {
                withTransform({
                    translate(left = fromKey * (1 - part))
                    val size = lerp(KeyIconSize / SearchIconSize, 1f, part)
                    scale(size, size, icon)
                }) { this@drawWithContent.drawContent() }
            }
            drawPath(path, colors.outline, style = Stroke(1.dp.toPx()))
        }
}

/** How large the icon on a key is. */
internal val KeyIconSize = 16.dp

private const val SEARCH_PAUSE_MILLIS = 150L

/** Long enough for the next letter, or the next match. */
private const val SAY_AFTER_MILLIS = 500L

/** Nobody goes through more, and each of them takes some memory. */
private const val MAX_MATCHES = 5_000
