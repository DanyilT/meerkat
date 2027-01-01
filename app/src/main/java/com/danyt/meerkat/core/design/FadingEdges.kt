package com.danyt.meerkat.core.design

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Lets what scrolls with [scroll] fade out at an edge behind which there is more of it.
 *
 * @param isUpright whether it scrolls up and down, and not sideways.
 */
internal fun Modifier.fadingEdges(scroll: ScrollState, isUpright: Boolean = false): Modifier = this
    // A layer of its own, or the gradient would take away what is behind it, too.
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        // About a row, or it would not be noticed where the list happens to end right behind one.
        val fade = (if (isUpright) FadeHeight else FadeWidth).toPx()
        fun brush(colors: List<Color>, from: Float) = if (isUpright) {
            Brush.verticalGradient(colors, startY = from, endY = from + fade)
        } else {
            Brush.horizontalGradient(colors, startX = from, endX = from + fade)
        }
        fun cover(colors: List<Color>, from: Float) = drawRect(
            brush = brush(colors, from),
            topLeft = if (isUpright) Offset(0f, from) else Offset(from, 0f),
            size = if (isUpright) Size(size.width, fade) else Size(fade, size.height),
            blendMode = BlendMode.DstIn,
        )
        if (scroll.canScrollBackward) cover(listOf(Color.Transparent, Color.Black), from = 0f)
        if (scroll.canScrollForward) {
            cover(listOf(Color.Black, Color.Transparent), from = (if (isUpright) size.height else size.width) - fade)
        }
    }

/** How wide the edge is that fades, and how high where it is the upper or the lower one. */
internal val FadeWidth: Dp = 28.dp
private val FadeHeight = 48.dp
