package com.danyt.meerkat.core.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.danyt.meerkat.R
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val BarHeight = 60.dp

/** Less than this above the keyboard is little: the bars would take most of it. */
private val TightHeight = 280.dp
private val CollapseDistance = 24.dp

/** How far below the top row a list begins, and what floats there. */
private val ListGap = 8.dp

/** The room at the end of a list for the button that clears the results. */
private val ClearRoom = 40.dp

/** How far a list may be scrolled and still counts as being at its top. */
private val EndSlack = 12.dp
private const val CLEAR_MILLIS = 160

/** How long a title must be held before it shows what a tap does. Shared with [InfoDialog]. */
internal const val HOLD_REVEAL_MILLIS = 180L
private const val CollapsedTitleScale = 0.72f
internal const val BACK_REVEAL_MILLIS = 190
private const val TITLE_SWAP_MILLIS = 340

/** How small a title may get before it is cut. */
private const val SMALLEST_TITLE = 20

/**
 * Screen container with a single top row: the title on the left and action buttons on the right.
 *
 * The content is a lazy list drawn edge to edge. As it scrolls under the top row, the title shrinks and the row
 * turns into a glass bar that blurs the content on Android 12+. System bar and keyboard insets are applied as
 * content padding.
 *
 * @param title shown large on the left. Shrinks to fit when it would collide with [actions].
 * @param onTitleClick when not null, tapping the title slides a back chevron in from the left and calls
 * this. Screens use it to go back, alongside the system back gesture.
 * @param titleHint what a tap on the title does, where that is not going back: its icon slides in instead of the
 * chevron, and screen readers say its label.
 * @param opening what the title says first, or null.
 * @param actions buttons on the right of the title, for example [IconButton]s.
 * @param listState scroll state, hoist it to control or observe scrolling.
 * @param hazeState what the top row blurs: the list. Hoist it for something else that floats above the list.
 * @param below something that floats right below the top row, such as a search bar. The list goes on behind it, and has
 *   to keep room for it at its top.
 * @param givesWay whether the keyboard is open for something that floats over this. As with a field in the list, the
 *   top row and the status bar go away then where it leaves little of the height, as on a phone held sideways.
 * @param onClear clears the results that the list shows, or null while there are none. The small button for it floats
 *   at the lower edge, but only at both ends of the list, and where all of it is on the screen.
 * @param outcome how the last run of the tool has ended, for those who cannot see it, or null while one is running.
 * @param content list items placed below the top row.
 */
@Composable
fun AppScaffold(
    title: String,
    modifier: Modifier = Modifier,
    onTitleClick: (() -> Unit)? = null,
    titleHint: TitleHint? = null,
    opening: TitleOpening? = null,
    actions: @Composable RowScope.() -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    hazeState: HazeState = rememberHazeState(),
    givesWay: Boolean = false,
    below: (@Composable () -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    outcome: RunOutcome? = null,
    content: LazyListScope.() -> Unit,
) {
    val colors = AppTheme.colors
    val keyboard = rememberOwnKeyboard()
    val tight = (givesWay || keyboard.isOpen) && isTight()
    HideStatusBar(active = tight)
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val covered = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val topInset = insets.calculateTopPadding()
    val collapsePx = with(LocalDensity.current) { CollapseDistance.toPx() }
    val collapsed by remember(listState, collapsePx) {
        derivedStateOf { listState.scrolled?.let { (it / collapsePx).coerceIn(0f, 1f) } ?: 1f }
    }
    val sideInsets = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    // A list keeps the item it begins with where it is, so what comes in above it, such as entries that were read a
    // moment later, would be out of sight. One that stands at its top is to stay there.
    SideEffect {
        val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        // Not under a finger: it would end the scrolling.
        if (atTop && !listState.isScrollInProgress) listState.requestScrollToItem(0)
    }

    val barEnd = topInset + if (tight) 0.dp else BarHeight

    // Capturing the list for blur has a cost, so it is skipped entirely while blur is off or unsupported.
    val blurSource = if (isBlurSupported()) Modifier.hazeSource(hazeState) else Modifier
    Box(modifier.fillMaxSize().background(colors.background).onFocusChanged { keyboard.hasFocus = it.hasFocus }) {
        LazyColumn(
            // It ends at the keyboard, and does not go on behind it like behind the navigation bar. Or it would take a
            // field back there for one that can be seen.
            modifier = Modifier.fillMaxSize().padding(bottom = covered).then(blurSource).then(sideInsets),
            state = listState,
            contentPadding = PaddingValues(
                top = barEnd + ListGap,
                bottom = (insets.calculateBottomPadding() - covered).coerceAtLeast(0.dp) + 32.dp +
                    if (onClear != null) ClearRoom else 0.dp,
            ),
            content = content,
        )

        // The list reaches to the top of the screen as well, but a screen reader is to begin with what lies over it.
        Box(Modifier.semantics { isTraversalGroup = true; traversalIndex = -1f }) {
            if (!tight) TopRow(title, onTitleClick, titleHint, opening, actions, collapsed = { collapsed }, hazeState)
            if (below != null) {
                val edges = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                // Cut off at the top row, so that it looks as if it went behind that when it goes away.
                val room = Modifier.padding(top = barEnd).clipToBounds().padding(top = ListGap)
                Box(Modifier.windowInsetsPadding(edges).then(room)) { below() }
            }
        }
        SaysOutcome(outcome)
        // Not above a keyboard, which leaves little room as it is.
        val isTyping = keyboard.isOpen && covered > 0.dp
        ClearButton(onClear.takeIf { !isTyping }, listState, hazeState, Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * How far a list was scrolled from its top, in pixels, or null where its first item is out of reach.
 *
 * The first visible item is not enough to know that. One that has no height at the moment, as it only unfolds at times,
 * is passed with the first pixel. But behind the top row the list still knows where it is.
 */
private val LazyListState.scrolled: Int?
    get() {
        if (firstVisibleItemIndex == 0) return firstVisibleItemScrollOffset
        val first = layoutInfo.visibleItemsInfo.firstOrNull() ?: return null
        return if (first.index == 0) -first.offset else null
    }

/** The button for the onClear of an [AppScaffold], which comes and goes as [list] is scrolled. */
@Composable
private fun ClearButton(onClear: (() -> Unit)?, list: LazyListState, hazeState: HazeState, modifier: Modifier) {
    val slack = with(LocalDensity.current) { EndSlack.toPx() }
    val isAtEnd by remember(list, slack) {
        derivedStateOf {
            val scrolled = list.scrolled
            scrolled != null && scrolled <= slack || !list.canScrollForward
        }
    }
    val animate = AppTheme.animationsEnabled
    val edges = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    AnimatedVisibility(
        visible = onClear != null && isAtEnd,
        modifier = modifier.windowInsetsPadding(edges).padding(bottom = 12.dp),
        enter = if (animate) slideInVertically { it / 2 } + fadeIn(tween(CLEAR_MILLIS)) else EnterTransition.None,
        exit = if (animate) slideOutVertically { it / 2 } + fadeOut(tween(CLEAR_MILLIS)) else ExitTransition.None,
    ) {
        FloatingButton(
            text = stringResource(R.string.clear_results),
            icon = AppIcons.Close,
            onClick = { onClear?.invoke() },
            // A finger that begins here scrolls the list as well.
            modifier = Modifier.scrollable(list, Orientation.Vertical, reverseDirection = true),
            hazeState = hazeState,
            isSmall = true,
        )
    }
}

/**
 * Screen container for content that manages its own space instead of scrolling as a list, such as a terminal. It
 * has the same top row as [AppScaffold], always in its small form, and gives [content] the space between that row
 * and the keyboard or the bottom of the screen. Where the keyboard leaves little of the height, as on a phone held
 * sideways, the row and the status bar go away until it is closed.
 *
 * @param title shown on the left.
 * @param onTitleClick called when the title is tapped; screens use it to go back.
 * @param titleHint what a tap on the title does, where that is not going back.
 * @param opening what the title says first, or null.
 * @param actions buttons on the right of the title.
 */
@Composable
fun AppPane(
    title: String,
    modifier: Modifier = Modifier,
    onTitleClick: (() -> Unit)? = null,
    titleHint: TitleHint? = null,
    opening: TitleOpening? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val tight = isTight()
    HideStatusBar(active = tight)
    Box(modifier.fillMaxSize().background(AppTheme.colors.background)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = if (tight) 0.dp else BarHeight),
            content = content,
        )
        if (!tight) TopRow(title, onTitleClick, titleHint, opening, actions, collapsed = null, hazeState = null)
    }
}

/** Whether the keyboard is open and leaves little of the height, as on a phone held sideways. */
@Composable
private fun isTight(): Boolean {
    val density = LocalDensity.current
    val window = LocalWindowSize.current
    val keyboard = WindowInsets.ime
    val tight by remember(density, window, keyboard) {
        derivedStateOf {
            val covered = keyboard.getBottom(density)
            covered > 0 && window.height - covered < with(density) { TightHeight.roundToPx() }
        }
    }
    return tight
}

/**
 * What tapping a title does, where that is not going back; see [AppScaffold].
 *
 * @property icon shows it, and [label] says it to screen readers, which read it after "double-tap to".
 * @property leaves whether the screen goes away with it.
 */
@Immutable
data class TitleHint(val icon: ImageVector, val label: String, val leaves: Boolean = true)

/**
 * The top row of a screen: the title on the left, [actions] on the right.
 *
 * @param collapsed how far the row has shrunk, from 0 (large title, no bar) to 1 (small title on a glass bar). Null for
 *   a row that always has its small form.
 * @param hazeState the content to blur behind the bar, or null when nothing scrolls under it.
 */
@Composable
private fun TopRow(
    title: String,
    onTitleClick: (() -> Unit)?,
    titleHint: TitleHint?,
    opening: TitleOpening?,
    actions: @Composable RowScope.() -> Unit,
    collapsed: (() -> Float)?,
    hazeState: HazeState?,
) {
    val colors = AppTheme.colors
    val smallness = collapsed ?: { 1f }
    val titleSizes = sizesThatFit(AppTheme.typography.largeTitle, SMALLEST_TITLE, step = 1.sp)
    val topInset = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    // Tapping the title goes back, and slides a back chevron in from the left, pushing the title aside.
    val animate = AppTheme.animationsEnabled
    var leaving by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(leaving) {
        if (leaving) {
            // The screen is normally gone well before this. If it stayed, hide the chevron again.
            delay(900)
            leaving = false
            revealed = false
        }
    }
    val clickLabel = titleHint?.label ?: stringResource(R.string.label_back)
    // Holding the title shows the chevron too, as a hint of what a tap does.
    val titlePresses = remember { MutableInteractionSource() }
    val held by titlePresses.collectIsPressedAsState()
    // A quick tap just goes back. Only a press held a moment reveals the chevron, which then stays while the
    // screen leaves if the press ends in a tap.
    LaunchedEffect(held) {
        if (held) {
            delay(HOLD_REVEAL_MILLIS)
            revealed = true
        } else if (!leaving) {
            revealed = false
        }
    }
    val showChevron = onTitleClick != null && animate && revealed
    // While it folds away it stays what it was, although the title may do something else already.
    val icon = remember { arrayOf(AppIcons.ChevronLeft) }
    if (showChevron) icon[0] = titleHint?.icon ?: AppIcons.ChevronLeft
    val titleClick = if (onTitleClick != null) {
        Modifier.clickable(
            interactionSource = titlePresses,
            indication = LocalIndication.current,
            enabled = !leaving,
            role = Role.Button,
            onClickLabel = clickLabel,
        ) {
            // Go back at once. The chevron slides in while the screen is already sliding away.
            val leaves = titleHint?.leaves != false
            leaving = animate && leaves
            if (!leaves) revealed = false
            onTitleClick()
        }
    } else {
        Modifier
    }
    val sideInsets = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    Box(Modifier.fillMaxWidth().height(topInset + BarHeight)) {
        GlassSurface(Modifier.matchParentSize().graphicsLayer { alpha = smallness() }, hazeState = hazeState)
        Hairline(Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = smallness() })
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topInset)
                .height(BarHeight)
                .then(sideInsets)
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        // A title that is never large has the room that a large one would need.
                        .then(if (collapsed == null) Modifier.roomAt(CollapsedTitleScale) else Modifier)
                        .graphicsLayer {
                            val scale = 1f - (1f - CollapsedTitleScale) * smallness()
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                        .clip(RoundedCornerShape(Corners.Touch))
                        .then(titleClick)
                        .semantics(mergeDescendants = true) { heading() }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedVisibility(
                        visible = showChevron,
                        enter = expandHorizontally(tween(BACK_REVEAL_MILLIS), expandFrom = Alignment.Start) +
                            slideInHorizontally(tween(BACK_REVEAL_MILLIS)) { -it } +
                            fadeIn(tween(BACK_REVEAL_MILLIS)),
                        // Let go without tapping (the finger slid away): the chevron folds back in.
                        exit = if (leaving) {
                            ExitTransition.None
                        } else {
                            shrinkHorizontally(tween(BACK_REVEAL_MILLIS), shrinkTowards = Alignment.Start) +
                                fadeOut(tween(BACK_REVEAL_MILLIS))
                        },
                    ) {
                        Icon(
                            imageVector = icon[0],
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.padding(end = 14.dp).size(28.dp),
                        )
                    }
                    // When the title changes on the same screen, the old one lifts away and the new one rises in.
                    AnimatedContent(
                        targetState = title,
                        modifier = Modifier.weight(1f, fill = false),
                        transitionSpec = {
                            if (animate) {
                                // Both titles move the same short distance on the same curve while they
                                // cross-fade, and
                                // the width switches at once instead of animating, so nothing re-measures mid-way.
                                val move = tween<IntOffset>(TITLE_SWAP_MILLIS, easing = FastOutSlowInEasing)
                                val enter = fadeIn(tween(TITLE_SWAP_MILLIS, delayMillis = 60)) +
                                    slideInVertically(move) { it / 4 }
                                val exit = fadeOut(tween(TITLE_SWAP_MILLIS - 100)) +
                                    slideOutVertically(move) { -it / 4 }
                                (enter togetherWith exit).using(SizeTransform(clip = false) { _, _ -> snap() })
                            } else {
                                EnterTransition.None togetherWith ExitTransition.None
                            }
                        },
                        label = "title",
                    ) { text ->
                        val wipe = rememberTitleWipe(opening, colors.label)
                        Text(
                            text = text,
                            style = AppTheme.typography.largeTitle,
                            color = colors.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            autoSize = titleSizes,
                            onTextLayout = wipe?.let { { layout -> it.title = layout } },
                            modifier = wipe?.modifier ?: Modifier,
                        )
                    }
                }
            }
            actions()
        }
    }
}

/** For what is drawn at a smaller [scale]: lets it be as much larger, so that it can fill the room there is. */
private fun Modifier.roomAt(scale: Float) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(maxWidth = (constraints.maxWidth / scale).toInt()))
    layout((placeable.width * scale).roundToInt(), placeable.height) { placeable.place(0, 0) }
}

/** A one-pixel divider in the separator color. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    val thickness = with(LocalDensity.current) { 1f.toDp() }
    Box(modifier.fillMaxWidth().height(thickness).background(AppTheme.colors.separator))
}

@Preview
@Composable
private fun AppScaffoldPreview() {
    AppTheme {
        AppScaffold(
            title = "Meerkat Toolbox",
            onTitleClick = {},
            actions = { IconButton(AppIcons.Settings, contentDescription = "Settings", onClick = {}) },
        ) {
            item {
                GroupedSection(header = "Network") {
                    GroupedRow(title = "LAN Scanner", icon = AppIcons.Lan, chevron = true, onClick = {})
                    GroupedRow(title = "Port Scanner", icon = AppIcons.Ports, chevron = true, onClick = {})
                }
            }
        }
    }
}

@Preview(widthDp = 360, heightDp = 240)
@Composable
private fun AppPanePreview() {
    AppTheme {
        AppPane(
            title = "192.168.1.1",
            onTitleClick = {},
            actions = { IconButton(AppIcons.Close, contentDescription = "Disconnect", onClick = {}) },
        ) {
            Text("The space between the bar and the keyboard", color = AppTheme.colors.label)
        }
    }
}
