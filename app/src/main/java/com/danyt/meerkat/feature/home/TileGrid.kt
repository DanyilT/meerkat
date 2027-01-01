package com.danyt.meerkat.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.Corners
import com.danyt.meerkat.core.design.HoldMenu
import com.danyt.meerkat.core.design.HoldMenuOption
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.SegmentedControlHeight
import com.danyt.meerkat.core.design.Tile
import com.danyt.meerkat.core.design.TileSize
import com.danyt.meerkat.core.design.holdMenuSource
import com.danyt.meerkat.core.design.rememberHoldMenuState
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val MinTileWidth = 170.dp
private val TileGap = 12.dp
private val TileBacking = RoundedCornerShape(Corners.Tile)
private val RemoveTouchTarget = 48.dp

/** How visible tiles are in edit mode: slightly dimmed at rest, and dimmed further while another is held. */
private const val EDIT_DIM = 0.72f
private const val UNFOCUSED_DIM = 0.4f
private const val TILE_SETTLE_MILLIS = 150

/** How long a tile is held before it can be moved. Shorter than Android's long press. Sliding at once scrolls. */
private const val HOLD_MILLIS = 200L

/** How far the list scrolls in a second at most for a tile held over its edge, and how far over it is then. */
private val ScrollSpeed = 1_000.dp
private val FullSpeedAt = 80.dp

/** How far up or down a tile is moved before that begins. A finger that goes sideways is not quite level. */
private val ScrollAfter = 16.dp

/** How much the way after that counts. Where a tile was cut off by the edge, there is little left for the finger. */
private const val PULL_WEIGHT = 3f

/** How far a held tile goes over the edge itself. The finger can go on, but the tile is to be seen as a whole. */
private val EdgeOverlap = 12.dp
private const val NANOS_PER_SECOND = 1e9f

/** What the sizes need above a tile. They are as far from it as tiles are from each other. */
private val SizesRoom = SegmentedControlHeight + TileGap

/** A tool with more tabs than this lists them beside its tile, not over it. */
private const val MAX_COVER_TABS = 4

/**
 * Lays tiles out on a grid as wide as fits two or more large tiles; smaller tiles fill the space beside larger
 * ones. While [editing], a tile can be moved after holding it for a moment, removed with its corner button, and tapped
 * to select it ([onSelect]), which shows its sizes right above it ([onResize]). [onReorder] is called once, when a tile
 * was moved. Outside of that, [onHold] is called for a long press on a tile that has no menu to show for it.
 * Accessibility services start the edit mode from any tile with [onEdit].
 *
 * Where tiles go is decided by [TileGridMath]. This composable only handles touch, animation, and drawing.
 *
 * @param window what can be seen of the grid. It scrolls to a tile that was selected, and with one that is held over
 *   its edge.
 */
@Composable
internal fun TileGrid(
    tiles: List<HomeItem>,
    editing: Boolean,
    onOpenFeature: (String) -> Unit,
    onRemove: (String) -> Unit,
    onReorder: (List<String>) -> Unit,
    selected: String? = null,
    onSelect: (String?) -> Unit = {},
    onResize: (String, TileSize) -> Unit = { _, _ -> },
    window: TileWindow? = null,
    onHold: () -> Unit = {},
    onEdit: () -> Unit = {},
) {
    // Working copy so tiles can move while a drag is in progress, before the new order is saved.
    var order by remember { mutableStateOf(tiles) }
    // The tile that is lifted: held by a finger, or on its way back into its place.
    var liftedRoute by remember { mutableStateOf<String?>(null) }
    var isHeld by remember { mutableStateOf(false) }
    // Where it was when it was picked up, seen from the upper left corner of what is in sight, and how far the finger
    // has gone since. A held tile is where the finger is, whatever happens to its place and to the list.
    var pickedUpAt by remember { mutableStateOf(Offset.Zero) }
    var pulled by remember { mutableStateOf(Offset.Zero) }
    var inSight by remember { mutableStateOf<Reach?>(null) }
    var moved by remember { mutableStateOf(false) }
    // After that, how far it still is from its place.
    var toSettle by remember { mutableStateOf(Offset.Zero) }
    var settling by remember { mutableStateOf<Job?>(null) }
    // Set when the user selects a tile or picks a size: the selected one is to be seen as soon as it has this size. It
    // also gets another place when others change, but the user is busy with those then.
    var toShow by remember { mutableStateOf<TileSize?>(null) }
    // Take saved changes (add, remove, revert) only while no tile is held or settling. A save from the last
    // drop can arrive after the next drag has begun, and must not rearrange tiles under the finger.
    if (liftedRoute == null && order != tiles) order = tiles

    val haptics = LocalHapticFeedback.current
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnEdit by rememberUpdatedState(onEdit)
    val editLabel = stringResource(R.string.edit_dashboard)
    val before = stringResource(R.string.edit_move_before)
    val after = stringResource(R.string.edit_move_after)
    val editAction = remember(editLabel) {
        listOf(
            CustomAccessibilityAction(editLabel) {
                currentOnEdit()
                true
            },
        )
    }

    val backing = AppTheme.colors.background
    val animate = AppTheme.animationsEnabled
    val scope = rememberCoroutineScope()

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val density = LocalDensity.current
        val grid = remember(constraints.maxWidth, density) {
            with(density) { TileGridMath.fit(constraints.maxWidth, MinTileWidth.roundToPx(), TileGap.roundToPx()) }
        }
        // Turning the device changes the grid, and that ends the handling of a touch without a word to it. So does
        // leaving the edit mode with another finger. The tile must not stay lifted then: it goes back to its place.
        DisposableEffect(grid, editing) {
            onDispose {
                if (isHeld) liftedRoute = null
                isHeld = false
            }
        }
        val cells = remember(grid, order) { grid.place(order.map { it.size }) }
        fun slot(index: Int) = cells.getOrNull(index)?.let { IntOffset(grid.x(it), grid.y(it)) } ?: IntOffset.Zero

        val chosen = order.indexOfFirst { it.route == selected }.takeIf { editing && liftedRoute == null && it >= 0 }
        // Above the first row there is no room for the sizes, so the tiles make some. Not while one of them is moved,
        // or it would slip away from under the finger.
        var hasRoom by remember { mutableStateOf(false) }
        if (liftedRoute == null) hasRoom = chosen != null && cells[chosen].row == 0
        val room = animateDpAsState(
            targetValue = if (hasRoom) SizesRoom else 0.dp,
            animationSpec = if (animate) spring(stiffness = Spring.StiffnessMediumLow) else snap(),
            label = "sizesRoom",
        )
        val sizesRoomPx = with(density) { SizesRoom.roundToPx() }
        // With another size it can go to a free place anywhere above, or to one below that is large enough.
        val chosenCell = chosen?.let { cells[it] }
        LaunchedEffect(toShow, chosenCell) {
            if (chosenCell == null || order[chosen].size != toShow) return@LaunchedEffect
            toShow = null
            val top = (grid.y(chosenCell) - sizesRoomPx).coerceAtLeast(0)
            val both = Reach(top, top + sizesRoomPx + grid.spanPx(chosenCell.rows))
            // Not in here, as this ends with every change.
            scope.launch { window?.show(both, animate) }
        }

        // How far the first tile is below the top of what is in sight.
        fun gridTop() = inSight?.let { with(density) { room.value.roundToPx() } - it.top } ?: 0

        // Where the held tile is: at the finger, but not out of sight, unless it was picked up like that.
        fun heldAt(cell: GridCell): IntOffset {
            val wanted = pickedUpAt + pulled
            val visible = inSight ?: return wanted.round()
            val overlap = with(density) { EdgeOverlap.toPx() }
            val highest = minOf(-overlap, pickedUpAt.y)
            val lowest = maxOf(visible.bottom - visible.top - grid.spanPx(cell.rows) + overlap, pickedUpAt.y, highest)
            val rightmost = grid.spanPx(grid.columns) - grid.spanPx(cell.columns) + overlap
            val x = wanted.x.coerceIn(-overlap, rightmost)
            return Offset(x, wanted.y.coerceIn(highest, lowest) - gridTop()).round()
        }

        // Where the lifted tile is in the order, and its place in the grid.
        fun lifted(): IndexedValue<GridCell>? {
            val index = order.indexOfFirst { it.route == liftedRoute }
            return grid.place(order.map { it.size }).getOrNull(index)?.let { IndexedValue(index, it) }
        }

        // Gives the held tile the place that it is over now, and others move out of its way.
        fun reorder() {
            val (from, cell) = lifted() ?: return
            val way = heldAt(cell) - IntOffset(grid.x(cell), grid.y(cell))
            val to = grid.targetIndex(order.map { it.size }, from, way.x, way.y)
            if (to != from) order = order.moved(from, to)
        }

        fun pickUp(item: HomeItem) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            settling?.cancel()
            // The same tile picked up again on its way goes on from where it is, with no jump.
            val offset = if (liftedRoute == item.route) toSettle else Offset.Zero
            liftedRoute = item.route
            isHeld = true
            moved = false
            pulled = Offset.Zero
            inSight = window?.inSight
            lifted()?.let { (_, cell) ->
                pickedUpAt = offset + Offset(grid.x(cell).toFloat(), (grid.y(cell) + gridTop()).toFloat())
            }
        }

        // Saves the new order, then quickly eases the tile from where it was dropped into its place.
        fun release() {
            // One that was only held may have been removed by that same touch, and must not come back.
            if (moved) onReorder(order.map { it.route })
            toSettle = lifted()?.let { (_, cell) ->
                (heldAt(cell) - IntOffset(grid.x(cell), grid.y(cell))).toOffset()
            } ?: Offset.Zero
            isHeld = false
            settling = scope.launch {
                if (animate && toSettle != Offset.Zero) {
                    val settle = tween<Offset>(TILE_SETTLE_MILLIS, easing = FastOutSlowInEasing)
                    animate(Offset.VectorConverter, toSettle, Offset.Zero, animationSpec = settle) { value, _ ->
                        toSettle = value
                    }
                }
                toSettle = Offset.Zero
                liftedRoute = null
            }
        }

        // Over the edge, the finger takes the list along: the farther it is, the faster.
        if (isHeld && window != null) {
            LaunchedEffect(grid, window) {
                val speed = with(density) { ScrollSpeed.toPx() } / NANOS_PER_SECOND
                val farthest = with(density) { FullSpeedAt.toPx() }
                val atLeast = with(density) { ScrollAfter.toPx() }
                var last = withFrameNanos { it }
                // What is left of a pixel, for the next frame.
                var rest = 0f
                while (true) {
                    val now = withFrameNanos { it }
                    // The finger can lift in the middle of a frame, and the order is saved then.
                    if (!isHeld) break
                    val visible = window.inSight
                    val cell = lifted()?.value
                    var over = 0f
                    if (moved && visible != null && cell != null) {
                        val top = visible.top + (pickedUpAt.y + pulled.y).roundToInt()
                        val end = visible.top + gridTop() + grid.heightPx(grid.place(order.map { it.size }))
                        val far = (abs(pulled.y) - atLeast).coerceAtLeast(0f) * PULL_WEIGHT * sign(pulled.y)
                        over = visible.overshoot(Reach(top, top + grid.spanPx(cell.rows)), far, end)
                    }
                    val part = (over / farthest).coerceIn(-1f, 1f)
                    rest = if (over == 0f) 0f else rest + part * abs(part) * speed * (now - last)
                    last = now
                    val pixels = rest.toInt()
                    if (pixels != 0) window.scrollBy(pixels)
                    if (!isHeld) break
                    rest -= pixels
                    // Also when another finger scrolls it.
                    if (window.inSight != inSight) {
                        inSight = window.inSight
                        if (moved) reorder()
                    }
                }
            }
        }

        // For those who cannot drag a tile, as with a screen reader.
        fun moves(index: Int) = listOf(before to index - 1, after to index + 1)
            .filter { (_, to) -> to in order.indices }
            .map { (label, to) ->
                CustomAccessibilityAction(label) {
                    onReorder(order.moved(index, to).map { it.route })
                    true
                }
            }

        val gridHeight = with(density) { grid.heightPx(cells).toDp() }
        Box(Modifier.fillMaxWidth().roomAbove { room.value }.height(gridHeight)) {
            order.forEachIndexed { index, item ->
                key(item.route) {
                    val dragged = liftedRoute == item.route
                    val focused = editing && dragged
                    val target = slot(index)
                    val settled by animateIntOffsetAsState(
                        targetValue = target,
                        animationSpec = if (animate && !dragged) {
                            spring(stiffness = Spring.StiffnessMediumLow)
                        } else {
                            snap()
                        },
                        label = "tile",
                    )
                    val emphasis by animateFloatAsState(
                        targetValue = when {
                            !editing || focused || chosen == index -> 1f
                            liftedRoute != null -> UNFOCUSED_DIM
                            else -> EDIT_DIM
                        },
                        animationSpec = if (animate) tween(220) else snap(),
                        label = "tileEmphasis",
                    )
                    val lift by animateFloatAsState(
                        targetValue = if (focused) 1.05f else 1f,
                        animationSpec = if (animate) spring(stiffness = Spring.StiffnessMedium) else snap(),
                        label = "tileLift",
                    )
                    val drag = if (editing) {
                        // Keyed only on what the handler needs: a key that changes with every reorder (such as the
                        // cells) would restart it, and with it the drag in progress.
                        Modifier.pointerInput(item.route, grid) {
                            detectHeldDrag(
                                onHeld = {
                                    // One at a time, also with two fingers.
                                    val isFree = !isHeld
                                    if (isFree) pickUp(item)
                                    isFree
                                },
                                onDrag = { amount, isMove ->
                                    pulled += amount
                                    if (isMove) {
                                        if (!moved) currentOnSelect(null)
                                        moved = true
                                        reorder()
                                    }
                                },
                                onEnd = { release() },
                            )
                        }
                    } else {
                        Modifier
                    }
                    val title = stringResource(item.title)
                    // A tool with tabs offers them on a long press, outside edit mode.
                    val tabs = item.tabs.takeIf { !editing && item.built }.orEmpty()
                    val tabMenu = rememberHoldMenuState()
                    val cell = cells.getOrNull(index)
                    Box(
                        Modifier
                            .zIndex(if (focused) 1f else 0f)
                            .offset {
                                when {
                                    dragged && isHeld && cell != null -> heldAt(cell)
                                    dragged -> target + toSettle.round()
                                    else -> settled
                                }
                            }
                            .size(
                                width = with(density) { grid.spanPx(cell?.columns ?: 2).toDp() },
                                height = with(density) { grid.spanPx(cell?.rows ?: 2).toDp() },
                            )
                            // Before the tile is made larger, or it would not go as far as the finger.
                            .then(drag)
                            .graphicsLayer {
                                scaleX = lift
                                scaleY = lift
                                alpha = emphasis
                                // Dimmed without an offscreen copy, which would cut off a small tile's remove
                                // button where it hangs over the tile's corner.
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            }
                            // Tiles are translucent. A solid backing keeps the lifted tile from showing the
                            // ones beneath it.
                            .then(if (focused) Modifier.background(backing, TileBacking) else Modifier),
                    ) {
                        val openTab = { index: Int -> onOpenFeature(tabs[index].route) }
                        val select = {
                            toShow = item.size
                            onSelect(item.route)
                        }
                        Tile(
                            title = title,
                            icon = item.icon,
                            // While editing, a tap selects the tile, to change its size.
                            onClick = if (editing) select else ({ onOpenFeature(item.route) }),
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (tabs.isNotEmpty()) Modifier.holdMenuSource(tabMenu, openTab) else Modifier),
                            subtitle = stringResource(item.subtitle),
                            badge = when {
                                !item.built -> stringResource(R.string.soon)
                                item.isNew -> stringResource(R.string.badge_new)
                                else -> null
                            },
                            badgeEmphasized = item.isNew,
                            action = if (editing) ({ RemoveButton(title) { onRemove(item.route) } }) else null,
                            onClickLabel = if (editing) stringResource(R.string.edit_add_size) else null,
                            onLongClick = when {
                                tabs.isNotEmpty() -> tabMenu::open
                                editing -> null
                                else -> onHold
                            },
                            onLongClickLabel = stringResource(
                                if (tabs.isNotEmpty()) R.string.tool_tabs_open else R.string.edit_button_show,
                            ),
                            actions = if (editing) moves(index) else editAction,
                            size = item.size,
                            selected = editing && selected == item.route,
                            cornerIcon = item.parent?.icon,
                        )
                        if (tabs.isNotEmpty()) {
                            // A few tabs appear on a large tile itself, under the finger. More of them, or a
                            // smaller tile, list them beside the tile instead.
                            HoldMenu(
                                state = tabMenu,
                                options = tabs.map { tab ->
                                    HoldMenuOption(stringResource(tab.title), tab.icon)
                                },
                                onSelect = openTab,
                                cover = item.size == TileSize.Large && tabs.size <= MAX_COVER_TABS,
                            )
                        }
                    }
                }
            }

            // Kept for the moment in which they fade out.
            var lastChosen by remember { mutableStateOf<String?>(null) }
            if (chosen != null) lastChosen = selected
            val at = order.indexOfFirst { it.route == lastChosen }
            if (at >= 0) {
                key(lastChosen) {
                    val cell = cells[at]
                    val columns = TileSize.Wide.columns
                    val place by animateIntOffsetAsState(
                        targetValue = IntOffset(grid.xOver(cell, columns), grid.y(cell) - sizesRoomPx),
                        animationSpec = if (animate) spring(stiffness = Spring.StiffnessMediumLow) else snap(),
                        label = "sizes",
                    )
                    TileSizes(
                        tile = order[at],
                        visible = chosen != null,
                        onResize = { size ->
                            toShow = size
                            onResize(order[at].route, size)
                        },
                        modifier = Modifier
                            .zIndex(2f)
                            .offset { place }
                            .width(with(density) { grid.spanPx(columns).toDp() }),
                    )
                }
            }
        }
    }
}

/** The sizes to choose from for [tile], and nothing else. */
@Composable
private fun TileSizes(tile: HomeItem, visible: Boolean, onResize: (TileSize) -> Unit, modifier: Modifier) {
    val animate = AppTheme.animationsEnabled
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = visible
    val label = stringResource(R.string.edit_size_of, stringResource(tile.title))
    AnimatedVisibility(
        visibleState = shown,
        modifier = modifier,
        enter = if (animate) fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.94f) else EnterTransition.None,
        exit = if (animate) fadeOut(tween(110)) else ExitTransition.None,
    ) {
        SegmentedControl(
            options = SizeChoices.map { stringResource(it.label) },
            selectedIndex = SizeChoices.indexOf(tile.size),
            onSelected = { onResize(SizeChoices[it]) },
            // They lie over other tiles, which must not shine through, nor get the touches beside an option.
            modifier = Modifier
                .clip(CircleShape)
                .background(AppTheme.colors.elevated)
                .pointerInput(Unit) { detectTapGestures {} }
                .semantics { contentDescription = label },
        )
    }
}

/** The sizes a tile can have, smallest first. */
internal val SizeChoices = listOf(TileSize.Small, TileSize.Wide, TileSize.Large)

internal val TileSize.label: Int
    get() = when (this) {
        TileSize.Large -> R.string.edit_size_large
        TileSize.Wide -> R.string.edit_size_wide
        TileSize.Small -> R.string.edit_size_small
    }

/** Like a padding at the top, but only read for the layout, so that nothing is composed anew while it changes. */
private fun Modifier.roomAbove(room: () -> Dp) = layout { measurable, constraints ->
    val above = room().roundToPx()
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height + above) { placeable.place(0, above) }
}

/**
 * Lets the element be moved once a finger has stayed on it for a moment, until it lifts ([onEnd]). A finger that slides
 * before that is left to others, such as the list, which scrolls. One that lifts without having slid at all is a tap.
 *
 * @param onHeld called after that moment. Returns whether the element can be moved now.
 * @param onDrag called with how far the finger has gone since the last time, and whether that is a move by now. No
 *   finger is quite still, so before that it may still become a tap.
 */
private suspend fun PointerInputScope.detectHeldDrag(
    onHeld: () -> Boolean,
    onDrag: (amount: Offset, isMove: Boolean) -> Unit,
    onEnd: () -> Unit,
) = awaitEachGesture {
    // On the touch's way in, where a list that is still moving has taken the one that stops it.
    val down = awaitFirstDown(pass = PointerEventPass.Initial)
    val slop = viewConfiguration.touchSlop
    var way = Offset.Zero
    val slidOrLifted = withTimeoutOrNull(HOLD_MILLIS) {
        do {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
            if (change != null) way += change.positionChangeIgnoreConsumed()
        } while (change?.pressed == true && way.getDistance() < slop)
    }
    if (slidOrLifted != null || !onHeld()) return@awaitEachGesture
    var isMove = false
    drag(down.id) { change ->
        val amount = change.positionChange()
        way += amount
        isMove = isMove || way.getDistance() >= slop
        onDrag(amount, isMove)
        if (isMove) change.consume()
    }
    onEnd()
}

/** The round remove button on a tile in edit mode. It looks small but has a full-size touch target. */
@Composable
private fun RemoveButton(title: String, onClick: () -> Unit) {
    val colors = AppTheme.colors
    // Pops in when edit mode starts.
    val animate = AppTheme.animationsEnabled
    val appear = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium)) }
    Box(
        modifier = Modifier
            // Extend the touch area up and to the right, into the tile's padding, without moving the circle.
            .offset(x = (RemoveTouchTarget - 32.dp) / 2, y = -(RemoveTouchTarget - 32.dp) / 2)
            .size(RemoveTouchTarget)
            .graphicsLayer {
                scaleX = appear.value
                scaleY = appear.value
                alpha = appear.value.coerceIn(0f, 1f)
            }
            .clip(CircleShape)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.edit_remove_tile, title),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(32.dp).background(colors.fill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.action_remove),
                tint = colors.label,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
