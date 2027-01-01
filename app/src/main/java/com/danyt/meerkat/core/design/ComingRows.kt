package com.danyt.meerkat.core.design

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import java.util.TreeMap
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The rows of a list, the way they are to be seen: a new one unfolds, and one that is gone folds away before it really
 * goes. So a list closes up over what a search leaves out, and opens up again.
 *
 * Only what is on the screen moves. Of the others nobody would see anything, and there can be thousands of them. Of
 * more than [MOST_MOVING] none moves, as looking after each of them would take too long.
 *
 * @param key tells the rows apart.
 * @param isLazy whether they are in a lazy list, of which only a part is there.
 * @param glides whether a row that changes its place among the others glides there, up or down. Not for a lazy list.
 */
@Stable
class ComingRows<T> internal constructor(
    rows: List<T>,
    private val key: (T) -> Any,
    internal val isLazy: Boolean = true,
    private val glides: Boolean = false,
) {
    /** All rows, with those on their way out where they were. */
    internal var shown: List<ComingRow<T>> by mutableStateOf(
        if (isLong(rows)) StillRows(rows, key) else idsOf(rows).zip(rows) { id, item -> ComingRow(id, item) },
    )
        private set

    /** Stands for what is around the rows, such as a heading. It comes with the first one, and goes with the last. */
    internal val frame = ComingRow("", Unit, isGone = rows.isEmpty())

    /** Whether there is nothing to be seen, not even something on its way out. */
    internal val isGone: Boolean get() = frame.isGone && frame.motion == null

    /** What has yet to start. */
    private val waiting = mutableListOf<Motion>()

    /** All rows there are to be once nothing moves any more, if some of them still wait for that. */
    private var later: List<ComingRow<T>>? = null

    /** What a list has around the rows. The last one before they went is still seen with them. */
    private var around: Any? = null

    internal fun <A : Any> around(now: A): A {
        if (frame.isGone || frame.isLeaving) @Suppress("UNCHECKED_CAST") return around as? A ?: now
        around = now
        return now
    }

    /**
     * Takes [rows] for what there is now.
     *
     * @param animates false has all of it be there, and gone, at once.
     * @param room how many rows the screen can hold at most.
     */
    internal fun show(rows: List<T>, animates: Boolean, room: Int) {
        // Of a long list there is only what was on the screen.
        val before = (shown as? StillRows<T>)?.made ?: shown
        val known = before.associateBy { it.key }
        later = null
        if (isLong(rows)) {
            frame.motion = null
            frame.isGone = false
            shown = StillRows(rows, key, known)
            return
        }
        val all = idsOf(rows).zip(rows) { id, item -> known[id]?.also { it.item = item } ?: ComingRow(id, item) }
        if (!animates) {
            all.forEach { it.motion = null }
            frame.motion = null
            frame.isGone = all.isEmpty()
            shown = all
            return
        }
        val motion = Motion()
        val seen = if (glides) placesOf(before).mapValues { (row, place) -> place + row.shift } else emptyMap()

        val isNew = all.map { it.key !in known }
        // The first of them that can be seen, as a lazy list has more above and below.
        val first = if (!isLazy || frame.isOnScreen) 0 else all.indexOfFirst { it.isOnScreen }.coerceAtLeast(0)
        val entrances = entrances(isNew, first, room)
        val now = all.filterIndexed { index, row ->
            if (entrances[index] == Entrance.Unfolds) row.motion = motion.of(row, from = 0f, to = 1f)
            if (row.isLeaving) row.motion = motion.of(row, to = 1f)
            entrances[index] != Entrance.Later
        }
        if (now.size < all.size) later = all

        val stays = now.toHashSet()
        val leaving = before.filterTo(HashSet()) { it !in stays && it.isOnScreen }
        leaving.forEach { if (!it.isLeaving) it.motion = motion.of(it, to = 0f) }
        shown = withLeaving(before, now, stays, leaving)

        if (all.isEmpty() != (frame.isGone || frame.isLeaving)) {
            frame.motion = motion.of(frame, to = if (all.isEmpty()) 0f else 1f)
            frame.isGone = false
        }
        if (glides) {
            // Those that have another place among the others now begin where they were seen last.
            placesOf(shown).forEach { (row, place) ->
                val away = (seen[row] ?: return@forEach) - place
                // One that is on its way to the same place already just goes on.
                if (away.isFinite() && abs(away - row.shift) >= 1f) row.motion = motion.of(row, away = away)
            }
        }
        if (motion.isUsed) waiting += motion
    }

    private fun isLong(rows: List<T>) = isLazy && rows.size > MOST_MOVING

    /** What tells [rows] apart, also where several have the same key. */
    private fun idsOf(rows: List<T>): List<Any> {
        val times = HashMap<Any, Int>()
        return rows.map { row ->
            val id = key(row)
            val time = (times[id] ?: 0) + 1
            times[id] = time
            if (time == 1) id else id to time
        }
    }

    /** Where the places of [rows] are at the moment, in pixels from the top of the first one. */
    private fun placesOf(rows: List<ComingRow<T>>): Map<ComingRow<T>, Float> {
        var top = 0f
        return rows.associateWith { row -> top.also { top += row.height } }
    }

    /** What has yet to start. Whoever takes it brings it to its end, and then calls [tidy]. */
    internal fun take(): List<Motion> = waiting.toList().also { waiting.clear() }

    /** Takes away what has folded away, and has the rest come that waited for it. */
    internal fun tidy() {
        if (shown is StillRows) return
        shown = shown.filterNot { it.isLeaving && it.motion?.isOver == true }
        shown.forEach { if (it.motion?.isOver == true) it.motion = null }
        if (frame.motion?.isOver == true) {
            frame.isGone = frame.isLeaving
            frame.motion = null
        }
        val all = later
        if (all != null && shown.none { it.motion != null }) {
            shown = all
            later = null
        }
    }

    internal fun start(scope: CoroutineScope, spec: AnimationSpec<Float>) = take().forEach { motion ->
        scope.launch {
            animate(0f, 1f, animationSpec = spec) { value, _ -> motion.progress = value }
            motion.progress = 1f
            tidy()
        }
    }
}

/** More rows than this do not move any more, such as the ports of a host where all of them seem to be open. */
internal const val MOST_MOVING = 2_000

/**
 * All of a long list of [rows], none of which moves. What stands for a row is only made where that is asked for, which
 * a lazy list does for those on the screen and some around it.
 *
 * @param known those that were there before, by their keys.
 */
private class StillRows<T>(
    private val rows: List<T>,
    private val key: (T) -> Any,
    private val known: Map<Any, ComingRow<T>> = emptyMap(),
) : AbstractList<ComingRow<T>>() {
    private val byIndex = TreeMap<Int, ComingRow<T>>()

    /** What was asked for so far, in its order. */
    val made: List<ComingRow<T>> get() = byIndex.values.toList()

    override val size: Int get() = rows.size

    override fun get(index: Int): ComingRow<T> = byIndex.getOrPut(index) {
        val item = rows[index]
        val id = key(item)
        known[id]?.takeIf { it.item == item && it.motion == null } ?: ComingRow(id, item)
    }

    /** Or each new list would be compared with the one before it, row by row. */
    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = System.identityHashCode(this)
}

/** One of the [ComingRows], for as long as it is to be seen. */
@Stable
internal class ComingRow<T>(val key: Any, item: T, isGone: Boolean = false) {
    var item by mutableStateOf(item)

    /** What it does at the moment, which for nearly all of them is nothing. */
    var motion by mutableStateOf<RowMotion?>(null)

    /** Whether nothing of it is there, once it does not move any more. */
    var isGone by mutableStateOf(isGone)

    /** How much of it is there, from 0 to 1. */
    val share: Float get() = motion?.share ?: if (isGone) 0f else 1f

    /** How far it still is from its place, in pixels. */
    val shift: Float get() = motion?.shift ?: 0f

    /** Whether it folds away. */
    val isLeaving: Boolean get() = motion?.to == 0f

    /** How high all of it is, in pixels, or null before it was laid out. */
    var whole: Int? = null

    /** How high it is at the moment. */
    val height: Float get() = if (share == 0f) 0f else (whole?.toFloat() ?: Float.POSITIVE_INFINITY) * share

    /** Whether it is there to be seen, or nearly. */
    var isOnScreen = false
}

/** What some rows do at the same time, from the start at 0 to the end at 1. */
internal class Motion {
    var progress by mutableFloatStateOf(0f)
    var isUsed = false
        private set

    fun of(
        row: ComingRow<*>,
        from: Float = row.share,
        to: Float = row.motion?.to ?: 1f,
        away: Float = row.shift,
    ): RowMotion {
        isUsed = true
        return RowMotion(this, from, to, away)
    }
}

/**
 * What one row does in a [motion].
 *
 * @property from how much of it is there at first, and [to] how much at the end.
 * @property away how far from its place it begins, in pixels.
 */
internal class RowMotion(private val motion: Motion, private val from: Float, val to: Float, private val away: Float) {
    val share: Float get() = lerp(from, to, motion.progress)
    val shift: Float get() = away * (1f - motion.progress)
    val glides: Boolean = away != 0f
    val isOver: Boolean get() = motion.progress >= 1f
}

/** How a new row comes in. */
internal enum class Entrance { AtOnce, Unfolds, Later }

/**
 * How those of the rows come in that are new.
 *
 * What comes above the [first] one on the screen, or below as many others as there is [room] for, is out of sight. What
 * would only be seen until those before it have unfolded waits for that.
 */
internal fun entrances(isNew: List<Boolean>, first: Int, room: Int): List<Entrance> {
    var others = 0
    return isNew.mapIndexed { index, new ->
        when {
            index < first -> Entrance.AtOnce
            !new -> Entrance.AtOnce.also { others++ }
            index < first + room -> Entrance.Unfolds
            others < room -> Entrance.Later
            else -> Entrance.AtOnce
        }
    }
}

/** The rows there are [now], and those [leaving] in between: each behind the one that it was behind [before]. */
internal fun <R> withLeaving(before: List<R>, now: List<R>, stays: Set<R>, leaving: Set<R>): List<R> {
    if (leaving.isEmpty()) return now
    val behind = HashMap<R?, MutableList<R>>()
    var last: R? = null
    before.forEach { row ->
        if (row in leaving) behind.getOrPut(last) { mutableListOf() } += row else if (row in stays) last = row
    }
    return buildList(now.size + leaving.size) {
        behind[null]?.let(::addAll)
        now.forEach { row ->
            add(row)
            behind[row]?.let(::addAll)
        }
    }
}

/** The [ComingRows] for [rows], which [key] tells apart, for a lazy list. */
@Composable
fun <T> rememberComingRows(rows: List<T>, key: (T) -> Any): ComingRows<T> = rememberRows(rows, key, isLazy = true)

/** The [ComingRows] for [rows] that are not in a lazy list, or so few that all of them can move there. */
@Composable
internal fun <T> rememberRows(
    rows: List<T>,
    key: (T) -> Any,
    isLazy: Boolean = false,
    glides: Boolean = false,
): ComingRows<T> {
    val coming = remember { ComingRows(rows, key, isLazy, glides) }
    val animates = AppTheme.animationsEnabled
    val window = LocalWindowSize.current
    val room = with(LocalDensity.current) { (window.height / LeastHeight.toPx()).toInt() + 1 }
    // Right now and not after this pass, so that what comes in is not seen in full for a moment.
    remember(rows) { coming.apply { Snapshot.withoutReadObservation { show(rows, animates, room) } } }
    val scope = rememberCoroutineScope()
    val spec = unfolding<Float>()
    SideEffect { coming.start(scope, spec) }
    return coming
}

/** Lower rows than this there are hardly any. */
private val LeastHeight = 44.dp

/**
 * Adds [rows] to a lazy list that has nothing around them. For the rows of a card there is [groupedItems].
 *
 * @param key names them among the list's items.
 * @param modifier for all of them, such as one that [fades].
 * @param settles false for rows with things in them that unfold by themselves, see [ComingItem].
 */
fun <T> LazyListScope.comingItems(
    key: String,
    rows: ComingRows<T>,
    modifier: LazyItemScope.() -> Modifier = { Modifier },
    settles: Boolean = true,
    row: @Composable (T) -> Unit,
) {
    // Tells whether one can see what comes in above the others.
    if (rows.isLazy) item(key = "$key-top") { ComingItem(rows.frame) {} }
    items(rows.shown, key = { "$key-${it.key}" }, contentType = { key }) { shown ->
        ComingItem(shown, modifier(), settles = settles) { row(shown.item) }
    }
}

/**
 * Rows of a [GroupedSection] that can come, go, and change their places.
 *
 * @param rowKey tells them apart.
 * @param empty is there while there are none.
 */
@Composable
fun <T> MovingRows(
    rows: List<T>,
    rowKey: (T) -> Any,
    empty: (@Composable () -> Unit)? = null,
    row: @Composable (T) -> Unit,
) {
    val coming = rememberRows(rows, rowKey, glides = true)
    if (empty != null) Unfolds(rows.isEmpty()) { empty() }
    val backing = AppTheme.colors.run { card.compositeOver(background) }
    coming.shown.forEach { shown ->
        key(shown.key) { ComingItem(shown, backing = backing) { row(shown.item) } }
    }
}

/**
 * [MovingRows] of a list that somebody adds to with a form below it. They get no higher than a part of the window, and
 * scroll by themselves then, or the form would be out of reach one day. One that is added at the end comes into sight.
 */
@Composable
fun <T> ScrollingRows(
    rows: List<T>,
    rowKey: (T) -> Any,
    empty: (@Composable () -> Unit)? = null,
    row: @Composable (T) -> Unit,
) {
    val scroll = rememberScrollState()
    val window = LocalWindowSize.current
    val most = with(LocalDensity.current) { (window.height * MOST_OF_WINDOW).toDp() }.coerceAtLeast(LeastHeight * 2)
    val count = remember { intArrayOf(rows.size) }
    LaunchedEffect(rows.size) {
        val isAdded = rows.size > count[0]
        count[0] = rows.size
        if (!isAdded) return@LaunchedEffect
        // The list still grows while the row unfolds.
        withTimeoutOrNull(COMES_MILLIS) { snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) } }
    }
    Column(Modifier.heightIn(max = most).fadingEdges(scroll, isUpright = true).verticalScroll(scroll)) {
        MovingRows(rows, rowKey, empty, row)
    }
}

/** How much of the window's height [ScrollingRows] take. */
private const val MOST_OF_WINDOW = 0.36f

/** Somewhat longer than a row takes to unfold. */
private const val COMES_MILLIS = 400L

/**
 * The place of a [row], which is as high as the row is at the moment, or as wide when it unfolds [sideways].
 *
 * @param resizes false for one that only fades in and out, as what it is in sees to its size.
 * @param settles whether it takes another height little by little, as when its text gets one more line. Not where its
 *   content does that by itself: every step of it would be a new height, and it would only follow after the last one.
 * @param backing what is behind one that glides to its place, so that those it passes do not shine through.
 */
@Composable
internal fun ComingItem(
    row: ComingRow<*>,
    modifier: Modifier = Modifier,
    sideways: Boolean = false,
    resizes: Boolean = true,
    settles: Boolean = true,
    backing: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    DisposableEffect(row) {
        row.isOnScreen = true
        onDispose { row.isOnScreen = false }
    }
    val glides = row.motion?.glides == true
    val size = if (resizes) {
        Modifier.folded({ row.share }, sideways) { row.whole = it }
    } else {
        Modifier.graphicsLayer { alpha = row.share }
    }
    val settling = when {
        !resizes || !settles -> Modifier
        sideways -> Modifier.animateContentSize(unfolding())
        // Only the height: when the device is turned, its new width is there at once.
        else -> Modifier.fillMaxWidth().animateContentSize(unfolding())
    }
    Column(
        modifier
            .then(if (glides) Modifier.zIndex(1f).graphicsLayer { translationY = row.shift } else Modifier)
            .then(if (glides) Modifier.background(backing) else Modifier)
            .then(size)
            .then(settling)
            .then(if (row.isLeaving) Modifier.leaving() else Modifier),
    ) { content() }
}

@Preview(widthDp = 320)
@Composable
private fun MovingRowsPreview() {
    AppTheme {
        var hosts by remember { mutableStateOf(listOf("router.lan", "nas.lan", "printer.lan")) }
        Box(Modifier.background(AppTheme.colors.background).padding(vertical = 16.dp)) {
            GroupedSection(header = "Hosts") {
                MovingRows(hosts, rowKey = { it }, empty = { GroupedRow("No hosts yet", enabled = false) }) { host ->
                    GroupedRow(host, onClick = { hosts = hosts - host })
                }
            }
        }
    }
}
