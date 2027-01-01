package com.danyt.meerkat.core.design

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Where a [BottomSheet] comes to rest. A sheet that is not higher than half of the screen is open at [Half], too. */
internal enum class SheetStop { Hidden, Half, Open }

/**
 * Where a sheet goes when the finger lets go of it.
 *
 * It only goes away for somebody who has pulled it down. Who touches it while it is still coming in, to scroll right
 * away, moves it up, and wants to see more of it.
 *
 * @param shown how much of the sheet can be seen, in pixels.
 * @param velocity how fast the finger was, in pixels a second. Downwards is positive, as in all of Compose.
 * @param moved how far the finger has moved the sheet since it touched it, downwards positive as well.
 * @param half how much of it can be seen at [SheetStop.Half], or null when it has no such stop.
 * @param height the height of the whole sheet.
 * @param fling the velocity from which on a movement is a fling, whose direction counts more than its length.
 */
internal fun restingStop(
    shown: Float,
    velocity: Float,
    moved: Float,
    half: Float?,
    height: Float,
    fling: Float,
): SheetStop {
    if (velocity < -fling) return SheetStop.Open
    val end = shown - velocity * REACH_SECONDS
    val lowest = half ?: height
    val higher = if (half != null && abs(end - half) < abs(end - height)) SheetStop.Half else SheetStop.Open
    val goesDown = velocity > fling || moved > 0
    return when {
        !goesDown -> higher
        // From all the way up a fling leads to the half, and a hard one past it.
        velocity > fling && half != null && shown > half ->
            if (end < half * CLOSES_BELOW) SheetStop.Hidden else SheetStop.Half
        velocity > fling || end < lowest * CLOSES_BELOW -> SheetStop.Hidden
        else -> higher
    }
}

/** How much of a second a movement goes on for, when the finger is gone. */
private const val REACH_SECONDS = 0.15f

/** Which part of its lowest stop has to be left for a sheet that is pulled down slowly to stay. */
private const val CLOSES_BELOW = 0.6f

/**
 * How far a [BottomSheet] is open, and what moves it: a finger on it, its content that is scrolled beyond its top, and
 * animations between its stops. A finger can take over from an animation at any moment.
 *
 * @param hasHalf whether it opens half way at first.
 * @param fling see [restingStop].
 * @param onHidden called when it has gone away.
 */
@Stable
internal class SheetMotion(
    private val scope: CoroutineScope,
    private val hasHalf: Boolean,
    private val animates: Boolean,
    private val fling: Float,
    private val onHidden: () -> Unit,
) {
    /** The height of the sheet and of the room for it, as they were measured last. */
    private var height by mutableFloatStateOf(0f)
    private var room by mutableFloatStateOf(0f)

    /** Where it rests, or is on its way to. */
    var stop by mutableStateOf(SheetStop.Hidden)
        private set

    /** Whether a finger or an animation moves it. Then [place] says where it is, and otherwise [stop]. */
    private var isMoving by mutableStateOf(false)
    private var place by mutableFloatStateOf(0f)

    /** How far a back gesture has pushed it down so far, in pixels. */
    var pushed by mutableFloatStateOf(0f)

    private var isDragged = false
    private var moved = 0f

    /** Whether a finger is on the sheet, and when the last one was lifted. */
    private var isTouched = false
    private var liftedAt = Long.MIN_VALUE

    /** What a finger has scrolled can be heard of a little later than that the finger is gone. */
    private val isByFinger: Boolean
        get() = isTouched || liftedAt != Long.MIN_VALUE && System.nanoTime() - liftedAt < LATE_NANOS

    /** Tells whether a finger is on the sheet. */
    fun touched(isTouched: Boolean) {
        if (this.isTouched && !isTouched) liftedAt = System.nanoTime()
        this.isTouched = isTouched
    }
    private var job: Job? = null

    /** What is to happen once it has gone away this time. */
    private var then: (() -> Unit)? = null

    /** How much of the sheet can be seen, in pixels from the lower edge. */
    val shown: Float get() = ((if (isMoving) place else heightAt(stop)) - pushed).coerceIn(0f, height)

    /** How dark the screen behind it is, from 0 to 1. */
    val dimming: Float get() = if (height == 0f) 0f else (shown / heightAt(SheetStop.Half)).coerceIn(0f, 1f)

    private fun heightAt(stop: SheetStop): Float = when (stop) {
        SheetStop.Hidden -> 0f
        SheetStop.Half -> if (hasHalf) minOf(room / 2, height) else height
        SheetStop.Open -> height
    }

    /** Called when the sheet was measured, with the [room] there is on the screen. The first time it opens. */
    fun measured(height: Float, room: Float) {
        val isNew = this.height == 0f && height > 0f
        this.height = height
        this.room = room
        if (isNew) goTo(if (hasHalf) SheetStop.Half else SheetStop.Open)
    }

    /** Whether it is on its way out. A finger can still catch it there. */
    val isLeaving: Boolean get() = stop == SheetStop.Hidden && job != null

    /** Closes it, and calls [then] when that is done. On its way out nothing changes that any more but a finger. */
    fun close(then: () -> Unit = {}) {
        if (isLeaving) return
        goTo(SheetStop.Hidden, then = then)
    }

    /** Moves to [stop], from wherever it is. */
    fun goTo(stop: SheetStop, velocity: Float = 0f, then: (() -> Unit)? = null) {
        val start = shown
        release()
        this.then = then
        val before = this.stop
        this.stop = stop
        val distance = heightAt(stop) - start
        if (!animates || abs(distance) < 1f) {
            isMoving = false
            if (stop == SheetStop.Hidden) {
                then?.invoke()
                onHidden()
            }
            return
        }
        place = start
        isMoving = true
        // It comes in calmly, and follows a finger with the speed that it had.
        val spec: AnimationSpec<Float> = if (before == SheetStop.Hidden || velocity == 0f) {
            tween(OPEN_MILLIS, easing = Decelerate)
        } else {
            spring(Spring.DampingRatioNoBouncy, stiffness = SETTLE_STIFFNESS, visibilityThreshold = 0.002f)
        }
        val moving = scope.launch {
            animate(0f, 1f, initialVelocity = -velocity / distance, animationSpec = spec) { part, _ ->
                // Where it goes can change on the way, when the content grows. And it never swings beyond that.
                place = start + (heightAt(stop) - start) * part.coerceAtMost(1f)
            }
            isMoving = false
        }
        job = moving
        // Also when it is cut short, as by turning the device, but not when a finger has caught it on its way out.
        if (stop == SheetStop.Hidden) {
            moving.invokeOnCompletion { cut ->
                if (job !== moving) return@invokeOnCompletion
                if (cut == null) this.then?.invoke()
                onHidden()
            }
        }
    }

    private fun release() {
        isDragged = false
        moved = 0f
        pushed = 0f
        val running = job
        job = null
        then = null
        running?.cancel()
    }

    /** Moves it with a finger, by [delta] pixels downwards, and returns how much of that was possible. */
    fun drag(delta: Float): Float {
        val before = shown
        if (!isDragged) {
            // It can still go away with this finger.
            val kept = then
            release()
            then = kept
            isDragged = true
            isMoving = true
        }
        place = (before - delta).coerceIn(0f, height)
        moved += delta
        return before - place
    }

    /** The finger is gone, and was [velocity] pixels a second fast. Returns whether the sheet has taken that over. */
    fun drop(velocity: Float): Boolean {
        if (!isDragged) return false
        if (shown >= height) {
            // All of it is there again, so the content can go on scrolling.
            release()
            stop = SheetStop.Open
            isMoving = false
            return false
        }
        val half = heightAt(SheetStop.Half).takeIf { hasHalf && it < height }
        val next = restingStop(shown, velocity, moved, half, height, fling)
        goTo(next, velocity, then.takeIf { next == SheetStop.Hidden })
        return true
    }

    /**
     * What the content does with the sheet: scrolling up opens all of it first, and at the top of the content the sheet
     * goes down with the finger. Beyond the end of the content nothing moves.
     *
     * A key, a mouse wheel, or a screen reader can scroll as well, but never lets go. With them the sheet opens by
     * itself and does not go down, or it would be left wherever it came to.
     */
    val scrolling = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y >= 0 || shown >= height) return Offset.Zero
            if (isByFinger) return Offset(0f, drag(available.y))
            if (stop != SheetStop.Open) goTo(SheetStop.Open)
            return Offset(0f, available.y)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (source == NestedScrollSource.UserInput && available.y > 0 && isByFinger) {
                Offset(0f, drag(available.y))
            } else {
                Offset.Zero
            }

        override suspend fun onPreFling(available: Velocity): Velocity =
            if (drop(available.y)) available else Velocity.Zero
    }

    private companion object {
        const val OPEN_MILLIS = 280
        val Decelerate = CubicBezierEasing(0.2f, 0f, 0f, 1f)
        const val SETTLE_STIFFNESS = 500f
        const val LATE_NANOS = 200_000_000L
    }
}
