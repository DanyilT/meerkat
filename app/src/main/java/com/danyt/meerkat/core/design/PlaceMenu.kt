package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.roundToInt

/**
 * The numbers from 1 to [count], as they were when the list of them was opened. It stays like that until it is gone.
 *
 * @property anchor where the number is that opens it, and [view] what the list must not stand out of, both in pixels of
 *   the window.
 * @property current the place of the entry that is shown, from 0.
 */
@Immutable
internal class Places(val anchor: Rect, val view: IntRect, val count: Int, val current: Int)

/**
 * The numbers of all entries of a list, to go to any of them with one tap. The list of them comes up right where the
 * number stands that opens it, with the current one in the same place. Others are above and below it, as far as there
 * is room. What lies behind shines through, as this only covers it for a moment.
 */
@Composable
internal fun PlaceMenu(expanded: Boolean, places: Places, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val anchor = places.anchor
    val view = places.view
    val layout = remember(places, density) {
        with(density) {
            layoutPlaces(
                count = places.count,
                current = places.current,
                center = anchor.center.y.roundToInt(),
                top = view.top + ViewMargin.roundToPx(),
                bottom = view.bottom - ViewMargin.roundToPx(),
                row = RowHeight.roundToPx(),
                inset = ListInset.roundToPx(),
            )
        }
    }
    val position = remember(places, layout) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val wanted = anchor.center.x.roundToInt() - popupContentSize.width / 2
                return IntOffset(wanted.coerceAtMost(view.right - popupContentSize.width), layout.top)
            }
        }
    }
    DropDown(expanded, onDismiss, position) {
        PlaceList(places.count, places.current, layout) { place ->
            onDismiss()
            onPick(place)
        }
    }
}

/**
 * How the list of numbers stands in a sheet, in pixels.
 *
 * @property top where it begins, and [height] how high it is.
 * @property first the number that is at its top, from 0, and [hidden] how much of that has been scrolled out of it.
 * @property after the room below the last number. It lets the last ones come up to where the current one has to be.
 */
internal data class PlacesLayout(val top: Int, val height: Int, val first: Int, val hidden: Int, val after: Int)

/**
 * Puts the number [current] of [count] at [center], and those before it above that, as far as there is room below
 * [top]. The others can be scrolled to.
 *
 * @param bottom what the list must not go below.
 * @param row how high a number is, and [inset] the room above the first one and below the last one.
 */
internal fun layoutPlaces(
    count: Int,
    current: Int,
    center: Int,
    top: Int,
    bottom: Int,
    row: Int,
    inset: Int,
): PlacesLayout {
    val begin = (center - row / 2 - inset).coerceAtLeast(top)
    val above = minOf(begin - top, current * row, (MOST_ROWS / 2).toInt() * row)
    val rowsAbove = (above + row - 1) / row
    // From the current one on. A few rows even for the last one, or there would be nothing to scroll in.
    val least = minOf(LEAST_ROWS, count.toFloat())
    val rows = (count - current).toFloat().coerceIn(least, maxOf(least, MOST_ROWS - above.toFloat() / row))
    val height = ((rows * row).roundToInt() + above + inset * 2).coerceAtMost(bottom - (begin - above))
    return PlacesLayout(
        top = begin - above,
        height = height,
        first = current - rowsAbove,
        hidden = rowsAbove * row - above,
        after = (height - above - inset - (count - current) * row).coerceAtLeast(inset),
    )
}

@Composable
private fun PlaceList(count: Int, current: Int, layout: PlacesLayout, onPick: (Int) -> Unit) {
    val colors = AppTheme.colors
    val shape = RoundedCornerShape(Corners.Menu)
    LazyColumn(
        modifier = Modifier
            .width(ListWidth)
            .height(with(LocalDensity.current) { layout.height.toDp() })
            .clip(shape)
            .background(colors.elevated.copy(alpha = SEE_THROUGH))
            .border(1.dp, colors.outline, shape),
        state = rememberLazyListState(layout.first, layout.hidden),
        contentPadding = PaddingValues(
            start = ListInset,
            top = ListInset,
            end = ListInset,
            bottom = with(LocalDensity.current) { layout.after.toDp() },
        ),
    ) {
        items(count) { place ->
            val isCurrent = place == current
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(RowHeight)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = if (isCurrent) MARKED else 0f))
                    .semantics { selected = isCurrent }
                    .clickable(role = Role.Button) { onPick(place) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = (place + 1).toString(),
                    style = AppTheme.typography.subhead,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isCurrent) colors.accent else colors.label,
                    maxLines = 1,
                )
            }
        }
    }
}

private val ListWidth = 60.dp
private val ListInset = 5.dp
private val RowHeight = 34.dp

/** How far the list stays away from the edge of what it is in. */
private val ViewMargin = 5.dp

/** How many numbers can be seen at a time. Half a number more says that there are others. */
private const val MOST_ROWS = 6.5f
private const val LEAST_ROWS = 3.5f
private const val SEE_THROUGH = 0.84f
private const val MARKED = 0.16f

@Preview
@Composable
private fun PlaceListPreview() {
    AppTheme {
        Box(Modifier.background(AppTheme.colors.background).padding(16.dp)) {
            val layout = with(LocalDensity.current) {
                val row = RowHeight.roundToPx()
                layoutPlaces(count = 40, current = 9, row * 2, top = 0, bottom = row * 20, row, ListInset.roundToPx())
            }
            PlaceList(count = 40, current = 9, layout, onPick = {})
        }
    }
}
