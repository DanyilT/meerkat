package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.core.design.AppTheme
import kotlin.math.roundToInt

/**
 * A vertical slider with a stop for each of [labels], top to bottom. Its [value] runs from 0 (the first stop) to
 * the last stop's index, and moves smoothly while the thumb is dragged ([onDrag]); [onRelease] lets the caller
 * settle it on a stop. Tapping a label or a stop calls [onPick] with its index.
 */
@Composable
fun LayerSlider(
    labels: List<String>,
    value: () -> Float,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 380.dp,
) {
    val colors = AppTheme.colors
    val density = LocalDensity.current
    val last = labels.lastIndex.coerceAtLeast(1)
    val current by remember { derivedStateOf { value().roundToInt() } }
    val style = AppTheme.typography.subhead
    val measurer = rememberTextMeasurer(labels.size)
    // With large text or a wide font they need more room.
    val labelWidth = remember(labels, style, measurer, density) {
        val chosen = style.copy(fontWeight = FontWeight.SemiBold)
        with(density) { labels.maxOf { measurer.measure(it, chosen).size.width }.toDp() } + LabelGap + LabelEnd
    }
    BoxWithConstraints(modifier.width(maxOf(SliderWidth, LabelStart + labelWidth)).height(height)) {
        val heightPx = with(density) { maxHeight.toPx() }
        val insetPx = with(density) { StopInset.toPx() }
        val step = (heightPx - insetPx * 2) / last
        fun valueAt(y: Float) = ((y - insetPx) / step).coerceIn(0f, last.toFloat())
        // The track and thumb, at the left of the slider, next to the phone; drawn from the value, so a drag only
        // redraws.
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(step) {
                    detectVerticalDragGestures(
                        onDragStart = { start -> onDrag(valueAt(start.y)) },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            onDrag(valueAt(change.position.y))
                        },
                        onDragEnd = onRelease,
                        onDragCancel = onRelease,
                    )
                }
                .pointerInput(step) {
                    detectTapGestures { tap -> onPick(valueAt(tap.y).roundToInt()) }
                },
        ) {
            val x = TrackInset.toPx()
            drawLine(colors.outline, Offset(x, insetPx), Offset(x, size.height - insetPx), 3.dp.toPx(), StrokeCap.Round)
            labels.indices.forEach { index ->
                drawCircle(colors.outline, 4.dp.toPx(), Offset(x, insetPx + step * index))
            }
            val thumb = Offset(x, insetPx + step * value().coerceIn(0f, last.toFloat()))
            drawCircle(colors.card, 12.dp.toPx(), thumb)
            drawCircle(colors.accent, 12.dp.toPx(), thumb, style = Stroke(3.dp.toPx()))
            drawCircle(colors.accent, 5.dp.toPx(), thumb)
        }
        // The labels, each beside its stop.
        labels.forEachIndexed { index, label ->
            val chosen = index == current
            val top = insetPx + step * index - with(density) { LabelHeight.toPx() } / 2
            Box(
                Modifier
                    .offset { IntOffset(LabelStart.roundToPx(), top.roundToInt()) }
                    .width(this@BoxWithConstraints.maxWidth - LabelStart)
                    .height(LabelHeight)
                    .semantics {
                        role = Role.Tab
                        selected = chosen
                    }
                    .pointerInput(index) { detectTapGestures { onPick(index) } },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = label,
                    style = style,
                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (chosen) colors.accent else colors.secondaryLabel,
                    maxLines = 1,
                    modifier = Modifier.padding(start = LabelGap),
                )
            }
        }
    }
}

private val SliderWidth = 96.dp
private val TrackInset = 14.dp
private val LabelStart = TrackInset + 16.dp
private val LabelGap = 4.dp
private val LabelEnd = 8.dp
private val StopInset = 28.dp
private val LabelHeight = 32.dp
