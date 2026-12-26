package com.danyt.meerkat.core.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** How long the opening stays, and how long it then takes to give way. */
private const val OPENING_MILLIS = 1_100L
private const val WIPE_MILLIS = 700

/** How wide the edge between the two is. In its first half the old one fades out, and in the other the new one in. */
private val SoftEdge = 72.dp

/**
 * What a title says first, such as the name of the app when that opens. After a moment it gives way to the actual
 * title, fading from left to right.
 *
 * @property text what it says. The words at its beginning that the title has too stay as they are.
 * @property isReady whether it can begin. It waits as long as something else lies over it.
 * @property onEnd called when it is over, also because the title has gone before that. It is not to come again then.
 */
@Immutable
data class TitleOpening(val text: String, val isReady: Boolean, val onEnd: () -> Unit)

/**
 * The [opening] of a title that is about to be shown in this [color], or null when it has none. That is decided once: a
 * title that is on its way out, because there is another one by now, stays as it is.
 */
@Composable
internal fun rememberTitleWipe(opening: TitleOpening?, color: Color): TitleWipe? {
    val first = remember { opening } ?: return null
    val current by rememberUpdatedState(opening)
    // Apart from the rest, which is made anew when the size of the text changes.
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val isReady = snapshotFlow { current?.isReady != false }
        // A title that has only waited has not been seen. Another one can still begin like this.
        isReady.first { it }
        try {
            do {
                isReady.first { it }
                // The time begins when there is something to see, and anew when something lies over it again.
                withFrameNanos { }
                val isCovered = withTimeoutOrNull(OPENING_MILLIS) { isReady.first { !it } } != null
            } while (isCovered)
            progress.animateTo(1f, tween(WIPE_MILLIS, easing = FastOutSlowInEasing))
        } finally {
            first.onEnd()
        }
    }
    val currentColor = rememberUpdatedState(color)
    val measurer = rememberTextMeasurer(cacheSize = 1)
    return remember(measurer) { TitleWipe(first.text, measurer, currentColor::value, progress::value) }
}

/** Draws [before] in the place of a title, and the title itself as far as [progress] has come, from 0 to 1. */
internal class TitleWipe(
    private val before: String,
    private val measurer: TextMeasurer,
    private val color: () -> Color,
    private val progress: () -> Float,
) {
    /** The title as it is laid out, for [before] to have the same size of the letters. */
    var title by mutableStateOf<TextLayoutResult?>(null)

    val modifier = Modifier.drawWithCache {
        val title = title ?: return@drawWithCache onDrawWithContent { }
        val style = title.layoutInput.style
        val old = measurer.measure(before, style, softWrap = false, maxLines = 1, density = this)
        val sameWords = title.layoutInput.text.commonPrefixWith(before).lastIndexOf(' ') + 1
        val from = title.getHorizontalPosition(sameWords, usePrimaryDirection = true)
        val to = maxOf(size.width, old.size.width.toFloat())
        val soft = SoftEdge.toPx()
        val area = Rect(from, 0f, to, size.height)
        onDrawWithContent {
            val progress = progress()
            // Its own color is that of the time when it was laid out.
            val color = color()
            if (progress == 0f) return@onDrawWithContent drawText(old, color)
            if (progress == 1f) return@onDrawWithContent drawContent()
            clipRect(right = from) { this@onDrawWithContent.drawContent() }
            val edge = lerp(from, to + soft, progress)
            val middle = edge - soft / 2
            // One after the other: letters on top of each other are a mess.
            val oldFades = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), middle, edge)
            val newFades = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), edge - soft, middle)
            masked(area, oldFades) { drawText(old, color) }
            masked(area, newFades) { this@onDrawWithContent.drawContent() }
        }
    }

    /** What [draw] draws in the [area], as visible as the [mask] is there. */
    private fun DrawScope.masked(area: Rect, mask: Brush, draw: () -> Unit) {
        drawContext.canvas.withSaveLayer(area, Paint()) {
            clipRect(area.left, area.top, area.right, area.bottom) { draw() }
            drawRect(mask, area.topLeft, area.size, blendMode = BlendMode.DstIn)
        }
    }
}
