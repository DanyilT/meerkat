package com.danyt.meerkat.feature.home

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** From where to where something reaches, in pixels from the top of the tiles. */
internal data class Reach(val top: Int, val bottom: Int) {
    /** How far to scroll to have [other] within this, or its upper part if it is too high for that. Up is negative. */
    fun distanceTo(other: Reach): Int =
        if (other.top < top) other.top - top else (other.bottom - bottom).coerceIn(0, other.top - top)

    /**
     * How far a [tile] sticks out of this at the end it is pulled to, which is up when it is negative.
     *
     * @param pulled how far it was moved. It counts for no more than that: a tile that was not all in sight to begin
     *   with is not over the edge for having been picked up.
     * @param end where the tiles end. What comes after them is no place for a tile.
     */
    fun overshoot(tile: Reach, pulled: Float, end: Int): Float = when {
        pulled < 0 && top > 0 -> -min(top - tile.top, -pulled.toInt()).coerceAtLeast(0).toFloat()
        pulled > 0 && bottom < end -> min(tile.bottom - bottom, pulled.toInt()).coerceAtLeast(0).toFloat()
        else -> 0f
    }
}

/** What can be seen of the tiles in a list, where they are the item with this [key], and the way to other ones. */
@Stable
internal class TileWindow(private val list: LazyListState, private val key: Any) {
    /** What is in sight, below the title row and above the navigation bar, or null when none of the tiles are. */
    val inSight: Reach?
        get() {
            val layout = list.layoutInfo
            val tiles = layout.visibleItemsInfo.firstOrNull { it.key == key } ?: return null
            return Reach(-tiles.offset, layout.viewportEndOffset - layout.afterContentPadding - tiles.offset)
        }

    /** Scrolls as little as it takes to have the [tile] in sight. */
    suspend fun show(tile: Reach, animate: Boolean) {
        val distance = inSight?.distanceTo(tile)?.toFloat() ?: return
        if (distance != 0f) if (animate) list.animateScrollBy(distance) else list.scrollBy(distance)
    }

    /** Scrolls down by [pixels], or up when they are negative, as far as that is possible. */
    suspend fun scrollBy(pixels: Int) {
        try {
            list.scrollBy(pixels.toFloat())
        } catch (_: CancellationException) {
            // Another finger scrolls it just now, and that comes first.
            currentCoroutineContext().ensureActive()
        }
    }
}
