package com.danyt.meerkat.core.design

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.danyt.meerkat.R

private val HintRadius = 18.dp
private val HintMaxWidth = 340.dp

/** On a screen that is lower than this, as that of a phone held sideways, a hint gets wider instead of higher. */
private val LowScreen = 480.dp
private val HintMaxWidthOnLow = 520.dp

/** The tip that points at what the hint is about: how far it stands out, and half its width. */
private val TipHeight = 8.dp
private val TipHalfWidth = 9.dp

/** How far the tip stays away from the middle of what it points at, which is a small icon. */
private val TipDistance = 12.dp

/** How far a hint stays away from the edges of the screen. */
private val HintMargin = 16.dp

/** How much of the height a hint may take. Below or above the element there is always this much room. */
private const val HINT_MAX_PART = 0.45f

private const val UNFOLD_MILLIS = 190
private const val FOLD_MILLIS = 110

/**
 * A few sentences about something, on a small card that unfolds right next to it, with a tip that points there: below
 * the element when there is room, and above it otherwise. Place it inside the same Box as that element. A tap anywhere
 * or back closes it.
 *
 * It keeps what it is about in sight. For more than that, or when it is about a whole screen, use [InfoDialog].
 *
 * @param about what it explains, for screen readers.
 */
@Composable
internal fun Hint(expanded: Boolean, about: String, text: String, onDismiss: () -> Unit) {
    // Kept on screen until it has folded up again.
    val state = remember { MutableTransitionState(false) }
    state.targetState = expanded
    // Before the return: one that is closed while it still unfolds would come up once more otherwise.
    val transition = rememberTransition(state, label = "hint")
    if (!state.currentState && !state.targetState) return
    val animate = AppTheme.animationsEnabled
    val part = transition.animateFloat(
        transitionSpec = {
            val millis = if (targetState) UNFOLD_MILLIS else FOLD_MILLIS
            if (animate) tween(millis, easing = FastOutSlowInEasing) else snap()
        },
        label = "hintPart",
    ) { if (it) 1f else 0f }

    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val window = LocalWindowSize.current
    val insets = WindowInsets.safeDrawing
    val margin = with(density) { HintMargin.roundToPx() }
    val free = IntRect(
        left = insets.getLeft(density, direction) + margin,
        top = insets.getTop(density),
        right = window.width - insets.getRight(density, direction) - margin,
        bottom = window.height - insets.getBottom(density),
    )
    val maxWidth = with(density) {
        val widest = if (free.height.toDp() < LowScreen) HintMaxWidthOnLow else HintMaxWidth
        free.width.toDp().coerceAtMost(widest)
    }
    val place = remember(density) { HintPlace(with(density) { TipDistance.roundToPx() }) }
    place.free = free
    Popup(place, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        HintCard(
            text = text,
            place = place,
            modifier = Modifier
                .widthIn(max = maxWidth)
                .heightIn(max = with(density) { free.height.toDp() } * HINT_MAX_PART)
                .semantics { paneTitle = about }
                // It unfolds out of what it points at.
                .graphicsLayer {
                    // Solid soon: what lies below must not shine through it.
                    alpha = (part.value * 3).coerceAtMost(1f)
                    scaleX = lerp(0.6f, 1f, part.value)
                    scaleY = scaleX
                    transformOrigin = TransformOrigin(place.tip / size.width, if (place.isAbove) 1f else 0f)
                },
            onClick = onDismiss,
        )
    }
}

@Composable
private fun HintCard(text: String, place: HintPlace, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val fill = colors.elevated
    val line = colors.outline
    Box(
        modifier = modifier
            .drawWithCache {
                val card = hintOutline(size, place.tip.toFloat(), place.isAbove, density = this)
                val stroke = Stroke(1.dp.toPx())
                onDrawBehind {
                    drawPath(card, fill)
                    drawPath(card, line, style = stroke)
                }
            }
            .clickable(
                interactionSource = null,
                indication = null,
                onClickLabel = stringResource(R.string.action_close),
                onClick = onClick,
            )
            // On both sides, so that it has the same size wherever the tip is.
            .padding(vertical = TipHeight)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(text, style = AppTheme.typography.subhead, color = colors.label)
    }
}

/** A card of this [size] with a tip, [tip] pixels from the left: at its bottom when it [isAbove], else at its top. */
private fun hintOutline(size: Size, tip: Float, isAbove: Boolean, density: Density): Path = with(density) {
    val height = TipHeight.toPx()
    val half = TipHalfWidth.toPx()
    // The line around it is drawn on its edge, so half of that would be cut off.
    val inset = 0.5.dp.toPx()
    val radius = HintRadius.toPx()
    val card = Path().apply {
        val corner = CornerRadius(radius.coerceAtMost((size.height - 2 * height) / 2))
        addRoundRect(RoundRect(inset, height, size.width - inset, size.height - height, corner))
    }
    val middle = tip.coerceIn(minOf(radius + half, size.width / 2), maxOf(size.width - radius - half, size.width / 2))
    // From the edge of the card outwards.
    val edge = if (isAbove) size.height - height else height
    val out = if (isAbove) 1 else -1
    val pointer = Path().apply {
        moveTo(middle - half, edge - out)
        lineTo(middle - half, edge)
        lineTo(middle - half / 5, edge + out * height * 0.8f)
        quadraticTo(middle, edge + out * height, middle + half / 5, edge + out * height * 0.8f)
        lineTo(middle + half, edge)
        lineTo(middle + half, edge - out)
        close()
    }
    Path.combine(PathOperation.Union, card, pointer)
}

/**
 * Puts a hint below the middle of its anchor, or above it where that does not fit, and as centered as the edges allow.
 * The tip is [distance] pixels away from that middle.
 */
private class HintPlace(private val distance: Int) : PopupPositionProvider {
    /** The part of the window that a hint can take. A state, so that the hint moves when only this changes. */
    var free by mutableStateOf(IntRect.Zero)

    /** How far the middle of the anchor is from the left edge of the hint, and whether the hint is above it. */
    var tip by mutableIntStateOf(0)
        private set
    var isAbove by mutableStateOf(false)
        private set

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val middle = anchorBounds.center
        val left = (middle.x - popupContentSize.width / 2)
            .coerceIn(free.left, maxOf(free.left, free.right - popupContentSize.width))
        val below = middle.y + distance
        val above = middle.y - distance - popupContentSize.height
        val goesAbove = below + popupContentSize.height > free.bottom && above >= free.top
        tip = middle.x - left
        isAbove = goesAbove
        return IntOffset(left, if (goesAbove) above else below)
    }
}

@Preview
@Composable
private fun HintPreview() {
    AppTheme {
        Row(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Animations", style = AppTheme.typography.body, color = AppTheme.colors.label)
            Explanation("Animations", "Movement when something opens, closes, or changes.")
        }
    }
}
