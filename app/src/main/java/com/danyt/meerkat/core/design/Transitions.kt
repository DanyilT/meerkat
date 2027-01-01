package com.danyt.meerkat.core.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

/** How long it takes something to come or go, in milliseconds. Short, because nobody is to wait for it. */
private const val UNFOLD_MILLIS = 220

/** How something comes, goes, or moves. At once for somebody who has turned animations off. */
@Composable
fun <T> unfolding(): FiniteAnimationSpec<T> = if (AppTheme.animationsEnabled) tween(UNFOLD_MILLIS) else snap()

/**
 * Goes to [target] when that changes, in its own time. It does what Compose's animateFloatAsState does, but as long as
 * nothing has changed it needs next to nothing. That is how it is for most of what is on a screen, and what is not
 * done lets the screen open faster.
 */
@Composable
internal fun glidingTo(target: Float): State<Float> {
    val gliding = remember { Gliding(target) }
    if (target != gliding.target) {
        gliding.target = target
        gliding.hasMoved = true
    }
    val spec = unfolding<Float>()
    if (gliding.hasMoved) {
        LaunchedEffect(target) {
            animate(gliding.shown.floatValue, target, animationSpec = spec) { value, _ ->
                gliding.shown.floatValue = value
            }
        }
    }
    return gliding.shown
}

private class Gliding(var target: Float) {
    val shown = mutableFloatStateOf(target)
    var hasMoved = false
}

/**
 * Something that is only there at times, such as a field that belongs to one of several choices. It unfolds, so that
 * what is below makes room for it, and folds away again. In a [FormColumn] the space next to it comes and goes, too.
 *
 * @param sideways for something in a row, which unfolds from the left to the right.
 */
@Composable
fun Unfolds(
    visible: Boolean,
    modifier: Modifier = Modifier,
    sideways: Boolean = false,
    content: @Composable () -> Unit,
) {
    val share = glidingTo(if (visible) 1f else 0f)
    // The share itself is only read where it is laid out and drawn, or all of this would be composed in every frame.
    val isGone by remember { derivedStateOf { share.value == 0f } }
    if (!visible && isGone) return
    Column(
        Modifier
            .then(GapShare(share))
            .folded({ share.value }, sideways)
            .then(if (visible) Modifier else Modifier.leaving())
            .then(modifier),
    ) { content() }
}

/** [Unfolds] what there is to say about [value], as long as there is one. What folds away is about the last one. */
@Composable
fun <T : Any> UnfoldsWith(
    value: T?,
    modifier: Modifier = Modifier,
    sideways: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    val last = remember { Last<T>() }
    if (value != null) last.value = value
    val shown = value ?: last.value
    Unfolds(value != null, modifier, sideways) {
        // Nothing keeps it any longer than it is to be seen.
        DisposableEffect(Unit) { onDispose { last.value = null } }
        if (shown != null) content(shown)
    }
}

private class Last<T>(var value: T? = null)

/**
 * As high as the [share] of it that is there, from 0 to 1. That is its lower part, as if it came out from under what is
 * above it.
 *
 * @param sideways as wide instead, and that is its left part.
 * @param onMeasured gets how high it is as a whole.
 */
internal fun Modifier.folded(
    share: () -> Float,
    sideways: Boolean = false,
    onMeasured: (Int) -> Unit = {},
): Modifier = this
    .graphicsLayer {
        val part = share()
        alpha = part
        // Not at rest: some things are drawn a little over their edge.
        clip = part < 1f
    }
    .layout { measurable, constraints ->
        val whole = measurable.measure(constraints)
        onMeasured(whole.height)
        val part = share()
        if (sideways) {
            layout((whole.width * part).roundToInt(), whole.height) { whole.place(0, 0) }
        } else {
            val height = (whole.height * part).roundToInt()
            layout(whole.width, height) { whole.place(0, height - whole.height) }
        }
    }

/**
 * For what is on its way out: a screen reader does not find it any more, and a tap does nothing. That could be the
 * second tap on the button that has removed it.
 */
internal fun Modifier.leaving(): Modifier = onlyForTheEye().pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

/** This color when it has gone the [share] of the way to [other], from 0 to 1. At both ends it is exactly that one. */
internal fun Color.towards(other: Color, share: Float): Color = when (share) {
    0f -> this
    1f -> other
    else -> lerp(this, other, share)
}

/** Fades what cannot be used at the moment. */
@Composable
internal fun Modifier.dimmedUnless(enabled: Boolean): Modifier {
    val shade by glidingTo(if (enabled) 1f else DIMMED)
    return graphicsLayer { alpha = shade }
}

private const val DIMMED = 0.4f

/** Tells a [FormColumn] how much of a part is there. */
private data class GapShare(val share: State<Float>) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = parentData ?: this@GapShare
}

/**
 * The parts of a form, one below the other and [gap] apart. When one of them [Unfolds], the space next to it grows
 * along with it. A plain column has all of that space at once, and what is below would jump.
 */
@Composable
fun FormColumn(modifier: Modifier = Modifier, gap: Dp = 12.dp, content: @Composable () -> Unit) =
    Layout(content, modifier) { measurables, constraints ->
        val parts = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val shares = measurables.map { (it.parentData as? GapShare)?.share?.value ?: 1f }
        val tops = stacked(parts.map { it.height }, shares, gap.toPx())
        val width = parts.maxOfOrNull { it.width } ?: 0
        layout(constraints.constrainWidth(width), constraints.constrainHeight(tops.last())) {
            parts.forEachIndexed { index, part -> part.place(0, tops[index]) }
        }
    }

/**
 * Where parts that are [heights] high begin when they stand below each other, [gap] apart, and at last where they end.
 *
 * @param shares how much of each part is there, from 0 to 1. The space next to one that is not is no larger.
 */
internal fun stacked(heights: List<Int>, shares: List<Float>, gap: Float): List<Int> {
    var y = 0f
    var above = 0f
    val tops = heights.mapIndexed { index, height ->
        // None above the first one, whichever that is.
        y += gap * shares[index] * above.coerceAtMost(1f)
        above += shares[index]
        y.roundToInt().also { y += height }
    }
    return tops + y.roundToInt()
}

/**
 * Lets what is shown for one [state] fade into what is shown for the next one, in the same place. Where the two are not
 * of the same size, the room for them changes along with that.
 *
 * @param key what makes the difference between two states. Whatever else changes shows at once.
 * @param grows for something small, such as an icon: it also shrinks when it goes, and grows when it comes.
 * @param resizes false for what takes its new size at once, because nothing next to it would move.
 */
@Composable
fun <T> Swap(
    state: T,
    modifier: Modifier = Modifier,
    key: (T) -> Any? = { it },
    alignment: Alignment = Alignment.TopStart,
    grows: Boolean = false,
    resizes: Boolean = !grows,
    content: @Composable (T) -> Unit,
) {
    val id = key(state)
    val swap = remember { SwapState<T>(id) }
    val change = swap.changeTo(id, state, animates = AppTheme.animationsEnabled, resizes)
    Box(modifier.sizedBy(swap, alignment), alignment, propagateMinConstraints = true) {
        if (change == null) {
            content(state)
            return@Box
        }
        val spec = unfolding<Float>()
        LaunchedEffect(swap.changes) { swap.resize(spec) }
        rememberTransition(change, label = "swap").AnimatedContent(
            transitionSpec = {
                val comes = fadeIn(tween(SWAP_IN_MILLIS, delayMillis = SWAP_OUT_MILLIS / 2)) +
                    if (grows) scaleIn(tween(SWAP_IN_MILLIS), SMALL) else EnterTransition.None
                val goes = fadeOut(tween(SWAP_OUT_MILLIS)) +
                    if (grows) scaleOut(tween(SWAP_OUT_MILLIS), SMALL) else ExitTransition.None
                // It has its new size at once, and what is around it takes that little by little.
                comes togetherWith goes using SizeTransform(clip = false) { _, _ -> snap() }
            },
            contentAlignment = alignment,
        ) { shown ->
            val stays = transition.targetState == EnterExitState.Visible
            Box(if (stays) Modifier else Modifier.onlyForTheEye(), propagateMinConstraints = true) {
                content(if (shown == id) state else swap.lastOf(shown, state))
                if (!stays) TakesTaps()
            }
        }
    }
}

/**
 * Lies over what fades out, so that a tap does not reach that any more: it could be the second one on the button that
 * has made it go. What all of this is in, such as a button around its text, still gets the tap.
 */
@Composable
internal fun BoxScope.TakesTaps() = Box(Modifier.matchParentSize().pointerInput(Unit) {})

/**
 * What a [Swap] shows. Most of what could change never does, so all that it takes to fade is only made for the first
 * change.
 *
 * That only knows the keys of the states. A state that is replaced by another one with the same key while it still
 * comes in would end what fades out otherwise.
 */
private class SwapState<T>(private var id: Any?) {
    private var fade: MutableTransitionState<Any?>? = null

    /** The last state with each key, as long as it can be seen. */
    private val last = HashMap<Any?, T>()

    /** How often it has changed. */
    var changes = 0
        private set

    /** Its size as it is seen, and what that was when the last change began. */
    private var size = IntSize.Zero
    private var before = IntSize.Zero

    /** How much of the way to its new size it has gone, from 0 to 1. */
    var progress by mutableFloatStateOf(1f)
        private set

    /** Takes [state], which [now] stands for. Returns what fades, or null when that is not needed. */
    fun changeTo(now: Any?, state: T, animates: Boolean, resizes: Boolean): MutableTransitionState<Any?>? {
        if (!animates) {
            // Even with fades that take no time, both would be there for a moment.
            id = now
            fade = null
            last.clear()
            progress = 1f
            return null
        }
        if (now != id) {
            fade = fade ?: MutableTransitionState(id)
            changes++
            before = size
            if (resizes) progress = 0f
        } else if (fade?.isIdle == true) {
            last.keys.retainAll { it == now }
        }
        id = now
        last[now] = state
        return fade?.also { it.targetState = now }
    }

    /** What was shown last for [id], or [other] where nobody knows that any more. */
    fun lastOf(id: Any?, other: T): T = if (id in last) last.getValue(id) else other

    /** The size to be seen when it is as large as [whole] in the end, which can still change on the way. */
    fun sizeFor(whole: IntSize): IntSize {
        size = IntSize(lerp(before.width, whole.width, progress), lerp(before.height, whole.height, progress))
        return size
    }

    suspend fun resize(spec: AnimationSpec<Float>) =
        animate(progress, 1f, animationSpec = spec) { value, _ -> progress = value }
}

/**
 * As large as [swap] is at the moment. Above and below that it is cut off, as there are other things. At its sides what
 * fades out may still be as wide as it was: half a word would look odd.
 */
private fun Modifier.sizedBy(swap: SwapState<*>, alignment: Alignment): Modifier = this
    .drawWithContent {
        if (swap.progress == 1f) return@drawWithContent drawContent()
        clipRect(left = -FAR_OFF, right = size.width + FAR_OFF) { this@drawWithContent.drawContent() }
    }
    .layout { measurable, constraints ->
        val content = measurable.measure(constraints)
        val whole = IntSize(content.width, content.height)
        val size = swap.sizeFor(whole)
        layout(size.width, size.height) { content.place(alignment.align(whole, size, layoutDirection)) }
    }

private const val SWAP_IN_MILLIS = 180
private const val SWAP_OUT_MILLIS = 110
private const val SMALL = 0.6f

/** Farther than anything reaches, in pixels. */
private const val FAR_OFF = 10_000f

@Preview(widthDp = 320)
@Composable
private fun FormColumnPreview() {
    AppTheme {
        var isOpen by remember { mutableStateOf(true) }
        FormColumn(Modifier.background(AppTheme.colors.background).padding(16.dp)) {
            SegmentedControl(listOf("ICMP", "TCP"), if (isOpen) 1 else 0, onSelected = { isOpen = it == 1 })
            Unfolds(isOpen) { TextField(value = "443", onValueChange = {}, label = "Port") }
            PrimaryButton("Ping", onClick = {}, modifier = Modifier.fillMaxWidth())
            Swap(isOpen) { Text(if (it) "Opens a connection" else "Sends requests", color = AppTheme.colors.label) }
        }
    }
}
