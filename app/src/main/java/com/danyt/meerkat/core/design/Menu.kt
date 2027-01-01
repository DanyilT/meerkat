package com.danyt.meerkat.core.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider

private val MenuShape = RoundedCornerShape(Corners.Menu)
private val MenuGap = 4.dp
private val MenuMaxHeight = 380.dp
private val MenuMargin = 8.dp

/**
 * A small list of choices that opens next to the element it belongs to. Place it inside the same Box as that
 * element. It opens below when there is room and above otherwise, a few dp away, lined up with the element's
 * right edge. Back or a tap outside closes it. A keyboard that is open stays open.
 *
 * @param maxHeight how tall it may get before it scrolls.
 * @param atStart lines it up with the element's left edge instead, as for a word in a text.
 */
@Composable
fun Menu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    maxHeight: Dp = MenuMaxHeight,
    atStart: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = AppTheme.colors
    DropDown(expanded, onDismiss, atStart = atStart) {
        Column(
            modifier = Modifier
                .width(IntrinsicSize.Max)
                .widthIn(min = 200.dp)
                .clip(MenuShape)
                .background(colors.elevated)
                .border(1.dp, colors.outline, MenuShape)
                // A long list scrolls instead of running off the screen.
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
            content = content,
        )
    }
}

/**
 * The window of a [Menu], for anything that opens and closes like one.
 *
 * @param position where it stands, or null for the place of a menu.
 * @param origin the part of it that stays where it is while it opens.
 * @param atStart see [Menu].
 */
@Composable
internal fun DropDown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    position: PopupPositionProvider? = null,
    origin: TransformOrigin = TransformOrigin.Center,
    atStart: Boolean = false,
    content: @Composable () -> Unit,
) {
    val animate = AppTheme.animationsEnabled
    // Kept on screen until the closing fade has finished.
    val state = remember { MutableTransitionState(false) }
    state.targetState = expanded
    // Before the return: one that is closed while it still opens would come up once more otherwise.
    val transition = rememberTransition(state, label = "menu")
    if (!state.currentState && !state.targetState) return
    val density = LocalDensity.current
    val gap = with(density) { MenuGap.roundToPx() }
    val side = if (atStart) with(density) { MenuMargin.roundToPx() } else 0
    val top = WindowInsets.safeDrawing.getTop(density)
    Popup(
        popupPositionProvider = position ?: remember(gap, top, side) { AttachedPosition(gap, top, atStart, side) },
        onDismissRequest = onDismiss,
        properties = PopupOverKeyboard,
    ) {
        transition.AnimatedVisibility(
            visible = { it },
            enter = if (animate) {
                fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.94f, transformOrigin = origin)
            } else {
                EnterTransition.None
            },
            exit = if (animate) fadeOut(tween(110)) else ExitTransition.None,
        ) {
            Box {
                content()
                // The second of two quick taps would do the same thing twice.
                if (!expanded) TakesTaps()
            }
        }
    }
}

/** A few words above the choices in a [Menu] that belong together. */
@Composable
fun MenuHeading(text: String) {
    Text(
        text = text,
        style = AppTheme.typography.caption,
        color = AppTheme.colors.secondaryLabel,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp).semantics { heading() },
    )
}

/**
 * One choice in a [Menu]: a label, and optionally an icon on the left and a detail or a mark on the right.
 *
 * @param highlighted shows the item as the one under the finger, for menus picked by sliding to an item.
 */
@Composable
fun MenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    highlighted: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = AppTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (highlighted) colors.fill else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(text, style = AppTheme.typography.body, color = colors.label)
        if (trailing != null) {
            Spacer(Modifier.weight(1f).widthIn(min = 16.dp))
            trailing()
        }
    }
}

/**
 * Below the anchor when the menu fits there, otherwise above it, [gap] pixels away; right edges aligned, or the left
 * ones with [atStart]. Where it fits neither way it starts [top] pixels from the top, below the status bar, and covers
 * the anchor. With [atStart] it then stands next to it, where there is room. It stays [side] pixels away from the sides
 * of the screen.
 */
internal class AttachedPosition(
    private val gap: Int,
    private val top: Int,
    private val atStart: Boolean,
    private val side: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val (width, height) = popupContentSize
        val last = windowSize.width - width - side
        val x = (if (atStart) anchorBounds.left else anchorBounds.right - width).coerceIn(side, maxOf(side, last))
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - height
        val after = anchorBounds.right + gap
        val before = anchorBounds.left - gap - width
        val middle = (anchorBounds.center.y - height / 2).coerceIn(top, maxOf(top, windowSize.height - height))
        return when {
            below + height <= windowSize.height -> IntOffset(x, below)
            above >= top || !atStart -> IntOffset(x, above.coerceAtLeast(top))
            after <= last -> IntOffset(after, middle)
            before >= side -> IntOffset(before, middle)
            else -> IntOffset(x, top)
        }
    }
}

@Preview
@Composable
private fun MenuPreview() {
    AppTheme {
        Box(Modifier.background(AppTheme.colors.background).padding(16.dp)) {
            Column(
                Modifier
                    .width(220.dp)
                    .clip(MenuShape)
                    .background(AppTheme.colors.elevated)
                    .border(1.dp, AppTheme.colors.outline, MenuShape)
                    .padding(vertical = 6.dp),
            ) {
                MenuItem("Network", onClick = {}) {
                    Icon(AppIcons.Check, contentDescription = null, tint = AppTheme.colors.accent)
                }
                MenuItem("Cloudflare", onClick = {}) {
                    Text("1.1.1.1", style = AppTheme.typography.subhead, color = AppTheme.colors.secondaryLabel)
                }
            }
        }
    }
}
