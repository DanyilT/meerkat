package com.danyt.meerkat.core.design

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The place of what a [DetailSheet] is about in its list, and the ways to those next to it. A swipe sideways goes
 * there.
 *
 * @property key what the sheet is about.
 * @property index its place, from 0, among [count] of them.
 * @property open shows the one at another place.
 */
class SheetNeighbors(val key: Any, val index: Int, val count: Int, val open: (place: Int) -> Unit) {
    /** Shows the one before it, and [next] the one after it. Null at the ends of the list. */
    val previous: (() -> Unit)? = if (index > 0) ({ open(index - 1) }) else null
    val next: (() -> Unit)? = if (index < count - 1) ({ open(index + 1) }) else null
}

/**
 * The [SheetNeighbors] of [current] among [keys], or null when it is not one of them, or the only one.
 *
 * @param isSteady whether the list keeps its order. For one that is sorted by something that changes all the time, such
 *   as a signal, it is the order in which the sheet was opened, or nobody would ever get to its end.
 * @param onOpen shows another one.
 */
@Composable
fun <K : Any> rememberNeighbors(
    keys: List<K>,
    current: K?,
    isSteady: Boolean = true,
    onOpen: (K) -> Unit,
): SheetNeighbors? {
    val atFirst = remember(current != null) { keys }
    val order = if (isSteady) keys else remember(atFirst, keys) { atFirst.filter(keys.toSet()::contains) }
    val index = order.indexOf(current)
    if (current == null || index < 0 || order.size < 2) return null
    return SheetNeighbors(current, index, order.size) { place -> order.getOrNull(place)?.let(onOpen) }
}

/**
 * Moves what is on a sheet sideways: along with a finger, and then to the next entry of the list. Only one of them is
 * to be seen at a time, as with the screens of the app: the old one glides out, and the new one comes in after it.
 */
@Stable
internal class SideSlide(private val scope: CoroutineScope, private val animates: Boolean, private val fling: Float) {
    /** The ways there are at the moment. */
    var neighbors: SheetNeighbors? = null

    /** How wide the sheet is, in pixels. */
    var width = 0f

    /** How far everything is away from its place, in pixels, and how much it has faded, from 0 to 1. */
    var offset by mutableFloatStateOf(0f)
        private set
    var faded by mutableFloatStateOf(0f)
        private set

    private var job: Job? = null

    /** A finger has moved by [delta] pixels. Where there is nothing to go to, the sheet gives way only a little. */
    fun drag(delta: Float) {
        job?.cancel()
        val target = if (offset + delta < 0) neighbors?.next else neighbors?.previous
        offset += if (target != null) delta else delta * RESISTANCE
        faded = (abs(offset) / width.coerceAtLeast(1f) * FADES_BY).coerceIn(0f, 1f)
    }

    /** The finger is gone, and was [velocity] pixels a second fast. */
    fun drop(velocity: Float) {
        val open = if (offset < 0) neighbors?.next else neighbors?.previous
        val isFlung = abs(velocity) > fling
        // Back again counts as well, also after a long way.
        val goes = if (isFlung) velocity.sign == offset.sign else abs(offset) > width * GOES_FROM
        if (open != null && goes) go(open, side = offset.sign) else glide { settle() }
    }

    /** What the sheet shows is another one now, in the same place. Nothing of it is to be seen before [comeIn]. */
    fun hide() {
        job?.cancel()
        if (animates) faded = 1f
    }

    /** Fades in what is there after [hide]. */
    fun comeIn() = glide { settle() }

    /** Goes to the entry at [place], as if one had swiped there. */
    fun jump(place: Int) {
        val now = neighbors ?: return
        if (place != now.index) go({ now.open(place) }, side = (now.index - place).sign.toFloat())
    }

    /** Goes to another entry with [open]. The old one leaves to that [side]: -1 is the left one. */
    private fun go(open: () -> Unit, side: Float) = glide {
        if (animates) move(to = side * width * GLIDE, fade = 1f, tween(OUT_MILLIS, easing = FastOutLinearInEasing))
        offset = -side * width * GLIDE
        faded = 1f
        open()
        settle()
    }

    private suspend fun settle() {
        if (animates) move(to = 0f, fade = 0f, tween(IN_MILLIS, easing = LinearOutSlowInEasing))
        offset = 0f
        faded = 0f
    }

    private suspend fun move(to: Float, fade: Float, spec: AnimationSpec<Float>) {
        val (offsetBefore, fadedBefore) = offset to faded
        // The way out begins where the finger was, which can be further away than that.
        val end = if (abs(offsetBefore) > abs(to) && to != 0f) offsetBefore * 1.2f else to
        animate(0f, 1f, animationSpec = spec) { part, _ ->
            offset = offsetBefore + (end - offsetBefore) * part
            faded = fadedBefore + (fade - fadedBefore) * part
        }
    }

    private fun glide(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    private companion object {
        const val RESISTANCE = 0.25f
        const val FADES_BY = 0.8f

        /** From which part of the width on a slow movement leads to the next one. */
        const val GOES_FROM = 0.3f

        /** Which part of the width the old one moves out by, and the new one in. */
        const val GLIDE = 0.25f
        const val OUT_MILLIS = 90
        const val IN_MILLIS = 200
    }
}

@Composable
internal fun rememberSideSlide(neighbors: SheetNeighbors?): SideSlide {
    val scope = rememberCoroutineScope()
    val animates = AppTheme.animationsEnabled
    val fling = with(LocalDensity.current) { SlideFling.toPx() }
    val slide = remember(scope, animates, fling) { SideSlide(scope, animates, fling) }
    slide.neighbors = neighbors
    return slide
}

/** Lets a finger move [slide], anywhere on the sheet that this is given to. */
@Composable
internal fun Modifier.swipes(slide: SideSlide): Modifier = this
    .onSizeChanged { slide.width = it.width.toFloat() }
    .draggable(
        state = rememberDraggableState(slide::drag),
        orientation = Orientation.Horizontal,
        onDragStopped = { velocity -> slide.drop(velocity) },
    )

/** Moves with [slide]. All parts of a sheet that are about the entry of the list do. */
internal fun Modifier.movesWith(slide: SideSlide): Modifier = graphicsLayer {
    translationX = slide.offset
    alpha = 1f - slide.faded
}

private val SlideFling = 400.dp
