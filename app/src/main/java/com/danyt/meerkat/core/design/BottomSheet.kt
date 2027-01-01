package com.danyt.meerkat.core.design

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.danyt.meerkat.R
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val SheetShape = RoundedCornerShape(topStart = Corners.Window, topEnd = Corners.Window)

/**
 * Inside a [BottomSheet], closes that sheet with its closing animation and then reports the dismissal.
 * Outside a sheet it does nothing.
 */
val LocalSheetClose = staticCompositionLocalOf { SheetClose {} }

/** Closes a sheet, with its animation. */
@Immutable
class SheetClose internal constructor(private val close: (then: () -> Unit) -> Unit) {
    /**
     * @param then called once the sheet has gone. Not when a finger has caught it on its way and opened it again, or
     *   the device was turned in that moment.
     */
    operator fun invoke(then: () -> Unit = {}) = close(then)
}

/**
 * Says when a screen may show its sheets, for those that lead to other screens. A sheet is a window of its own: it
 * would lie over the next screen until this one is taken apart, and come up during a back gesture that only shows what
 * is behind.
 */
@Stable
class SheetGate internal constructor() {
    /** Whether the screen is in front, and is not being left. */
    var isOpen by mutableStateOf(false)
        internal set

    /** Takes the sheets away, then has [open] show another screen. They come back together with this one. */
    fun leave(open: () -> Unit) {
        isOpen = false
        open()
    }
}

/** The [SheetGate] of this screen. */
@Composable
fun rememberSheetGate(): SheetGate {
    val gate = remember { SheetGate() }
    LifecycleResumeEffect(gate) {
        gate.isOpen = true
        // A window of Android's, such as a question about a permission, does not take them away.
        onPauseOrDispose {}
    }
    return gate
}

/** Whether sheets are a panel at the side, as in landscape, where one from below would have no room. */
@Composable
internal fun isSidePanel(): Boolean = LocalWindowSize.current.run { width > height }

/**
 * A modal sheet on a glass surface.
 *
 * In portrait it slides up from the bottom and is dismissed by swiping down. In landscape, where a bottom
 * sheet has no room, it becomes a panel on the right edge and is dismissed by swiping it to the right.
 * Back and tapping outside dismiss it in both. On Android 12+ it blurs the app content behind it (see
 * [GlassBackdrop]).
 *
 * A keyboard that is open for the screen below stays open behind the sheet, until one of its own fields is used.
 *
 * Content that wants to close the sheet itself, for example after a choice was made, calls
 * [LocalSheetClose]. That plays the closing animation first, which simply removing the sheet would skip.
 *
 * @param onDismiss called when the sheet is dismissed by swipe, back, tapping outside, or [LocalSheetClose].
 * @param title optional centered title at the top of the sheet.
 * @param titleStart optional small control at the left of the title line, such as a button that resets.
 * @param swipeToDismiss set false when the content handles vertical drags itself, such as a color picker.
 * @param opensHalfWay for a tall sheet whose top is all that one looks for at first. Dragging or scrolling opens the
 * rest.
 * @param name what screen readers call the sheet, where it has no [title].
 * @param about what the content is about, for a sheet that can go on to something else: that begins at its top.
 * @param which tells several apart that it can be about. For another one it glides to its top.
 * @param sideways takes swipes to the left and right, on all of the sheet. Without it they push away the panel that the
 *   sheet is in landscape.
 * @param isTyping whether something is to be typed in it now or soon, as in a form. A field that is tapped says so by
 *   itself, but then an open keyboard takes a moment longer to come over from the screen below.
 * @param pinned optional controls under the title that stay in place while [content] scrolls, such as tabs.
 * @param content sheet content, laid out in a column above the navigation bar and keyboard. It scrolls only
 * when it is taller than the available space.
 */
@Composable
fun BottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    swipeToDismiss: Boolean = true,
    titleStart: (@Composable () -> Unit)? = null,
    opensHalfWay: Boolean = false,
    name: String? = title,
    about: Any? = null,
    which: Any? = null,
    sideways: Modifier? = null,
    isTyping: Boolean = false,
    pinned: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberSheetScroll(about, which)
    val keyboard = rememberSheetKeyboard()
    if (isSidePanel()) {
        SideSheet(onDismiss, title, titleStart, scroll, keyboard, isTyping, name, sideways, pinned, content)
        return
    }
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val animates = AppTheme.animationsEnabled
    val fling = with(LocalDensity.current) { FlingSpeed.toPx() }
    val motion = remember { SheetMotion(scope, opensHalfWay, animates, fling, onHidden = { currentOnDismiss() }) }
    val sheetClose = remember(motion) { SheetClose(motion::close) }
    val close = { sheetClose() }
    // It moves and darkens by itself. What Android does for windows would come on top of that.
    FullWindow(onBack = close, leavesKeyboard = keyboard.isLeft, isBare = true) {
        MatchSystemBars()
        BackPushesDown(motion, close)
        keyboard.Takes(isTyping, isLeaving = { motion.isLeaving })
        // A tall sheet ends below the status bar and the camera, and scrolls. With the keyboard open most of them do.
        val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val top = edges.calculateTopPadding() + 8.dp
        Box(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
            Scrim(motion, close)
            Box(if (keyboard.isUsed) Modifier.fillMaxSize().imePadding() else Modifier.fillMaxSize()) {
                GlassSurface(
                    modifier = modifier
                        .align(Alignment.TopCenter)
                        .widthIn(max = SheetMaxWidth)
                        .fillMaxWidth()
                        .risen(motion, top)
                        .then(if (swipeToDismiss) Modifier.movedByFinger(motion) else Modifier)
                        .then(sideways ?: Modifier)
                        .onFocusChanged {
                            // Something in it, and not the sheet itself. It can be in the part that is not seen yet.
                            if (!it.hasFocus || it.isFocused) return@onFocusChanged
                            if (motion.stop == SheetStop.Half) motion.goTo(SheetStop.Open)
                        }
                        .then(TakesFirstFocus)
                        // What has the focus is in here then, and not the sheet itself.
                        .focusGroup()
                        // Taps on the sheet do not count as "outside".
                        .keepsTaps()
                        .semantics {
                            if (name != null) paneTitle = name
                            traversalIndex = 0f
                        },
                    shape = SheetShape,
                    hazeState = LocalBackdropHazeState.current,
                ) {
                    CompositionLocalProvider(
                        LocalSheetClose provides sheetClose,
                        LocalSheetKeyboard provides keyboard,
                    ) {
                        val isHalf = opensHalfWay && motion.stop == SheetStop.Half
                        val expand = { motion.goTo(SheetStop.Open) }.takeIf { isHalf }
                        SheetContent(title, swipeToDismiss, titleStart, scroll, pinned, expand, content)
                    }
                }
            }
            NavigationShade()
        }
    }
}

/** What is darkened behind the sheet, the more the further it is open. A tap there closes it. */
@Composable
private fun Scrim(motion: SheetMotion, onClose: () -> Unit) =
    Outside(onClose, Modifier.drawBehind { drawRect(Color.Black, alpha = DIMMED * motion.dimming) })

/** Lets a sheet stand at the lower edge, as high as [motion] says, and never higher than [top] below the upper one. */
private fun Modifier.risen(motion: SheetMotion, top: Dp) = layout { measurable, constraints ->
    val room = constraints.maxHeight
    val most = (room - top.roundToPx()).coerceAtLeast(0)
    val sheet = measurable.measure(constraints.copy(minHeight = 0, maxHeight = most))
    motion.measured(sheet.height.toFloat(), room.toFloat())
    layout(sheet.width, room) { sheet.place(0, (room - motion.shown).roundToInt()) }
}

/** Lets a finger move the sheet: on what does not scroll, and where its content has come to its top. */
@Composable
private fun Modifier.movedByFinger(motion: SheetMotion) = this
    .pointerInput(motion) {
        awaitPointerEventScope {
            while (true) {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                motion.touched(changes.any { it.pressed && it.type != PointerType.Mouse })
            }
        }
    }
    .nestedScroll(motion.scrolling)
    .draggable(
        state = rememberDraggableState { motion.drag(it) },
        orientation = Orientation.Vertical,
        onDragStopped = { velocity -> motion.drop(velocity) },
    )

/** The back gesture pushes the sheet down a little before it closes it, so one sees what it is about to do. */
@Composable
private fun BackPushesDown(motion: SheetMotion, onClose: () -> Unit) {
    val distance = with(LocalDensity.current) { PushedByBack.toPx() }
    PredictiveBackHandler { events ->
        try {
            events.collect { motion.pushed = it.progress * distance }
            onClose()
        } catch (cancelled: CancellationException) {
            motion.goTo(motion.stop)
            throw cancelled
        }
    }
}

/**
 * What a sheet has to do with the keyboard. One that is open for the screen below when the sheet comes stays open
 * behind it, until something is to be typed in the sheet. Then it closes there first, which the sheet covers, and comes
 * up again for the sheet: handed over at once, it would be in front of the sheet from one moment to the next.
 */
@Stable
internal class SheetKeyboard(private val isOpenBelow: () -> Boolean, private val closeBelow: () -> Unit) {
    /** Whether it belongs to the screen below. Nothing can be typed in the sheet then. */
    var isLeft by mutableStateOf(isOpenBelow())
        private set

    /** Whether one of the fields in the sheet has had the focus. */
    var isUsed by mutableStateOf(false)

    /**
     * @param isNeeded whether something is to be typed soon.
     * @param isLeaving tells whether the sheet is on its way out, and has no use for a keyboard any more.
     */
    @Composable
    fun Takes(isNeeded: Boolean, isLeaving: () -> Boolean) {
        val own = LocalSoftwareKeyboardController.current
        val view = LocalView.current
        LaunchedEffect(isNeeded || isUsed) {
            if (!isLeft || !isNeeded && !isUsed) return@LaunchedEffect
            // Without a keyboard below the status bar would come back for a moment, or for good.
            val holdsBar = HiddenStatusBar.isHidden
            if (holdsBar) HiddenStatusBar.holders++
            try {
                closeBelow()
                withTimeoutOrNull(CLOSING_MILLIS) { snapshotFlow(isOpenBelow).first { !it } }
                isLeft = false
                // Android only now takes the field for one that is typed in.
                repeat(2) { withFrameNanos { } }
                if (isUsed && !isLeaving() && view.onCheckIsTextEditor()) own?.show()
                if (holdsBar) awaitCancellation()
            } finally {
                if (holdsBar) HiddenStatusBar.holders--
            }
        }
    }
}

/** The one of the sheet that something is in, for its fields to say that they are used. */
internal val LocalSheetKeyboard = staticCompositionLocalOf<SheetKeyboard?> { null }

/** For the window that the sheet lies over. */
@Composable
private fun rememberSheetKeyboard(): SheetKeyboard {
    val density by rememberUpdatedState(LocalDensity.current)
    val keyboard = WindowInsets.ime
    val controller = LocalSoftwareKeyboardController.current
    return remember { SheetKeyboard({ keyboard.getBottom(density) > 0 }, { controller?.hide() }) }
}

/** How long a keyboard takes to close at most, in milliseconds. */
private const val CLOSING_MILLIS = 600L

private val FlingSpeed = 125.dp
private val PushedByBack = 48.dp
private val SheetMaxWidth = 640.dp
private const val DIMMED = 0.36f

/** The sheet's centered title, with an optional control at the left of the same line. [small] where room is short. */
@Composable
internal fun SheetTitle(title: String, start: (@Composable () -> Unit)?, small: Boolean = false) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = if (small) 4.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Swap(title, alignment = Alignment.Center, resizes = false) {
            Text(
                text = it,
                style = if (small) AppTheme.typography.subhead else AppTheme.typography.headline,
                color = AppTheme.colors.label,
                textAlign = TextAlign.Center,
                maxLines = if (small) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        }
        Swap(start, Modifier.align(Alignment.CenterStart), key = { it != null }, resizes = false) { it?.invoke() }
    }
}

@Composable
private fun SheetContent(
    title: String?,
    showGrabber: Boolean,
    titleStart: (@Composable () -> Unit)? = null,
    scroll: ScrollState = rememberScrollState(),
    pinned: (@Composable ColumnScope.() -> Unit)? = null,
    onExpand: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = AppTheme.colors
    // While the sheet is only half open, a tap opens the rest: not everyone can drag, and a screen reader cannot.
    val label = stringResource(R.string.sheet_expand)
    val expand = if (onExpand != null) {
        Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onExpand,
            )
            .semantics { contentDescription = label }
    } else {
        Modifier
    }
    Column(Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier.fillMaxWidth().then(expand).padding(top = 6.dp, bottom = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (showGrabber) {
                Box(Modifier.size(width = 36.dp, height = 5.dp).background(colors.tertiaryLabel, CircleShape))
            }
        }
        if (title != null) SheetTitle(title, titleStart)
        pinned?.invoke(this)
        // The bar with Android's buttons lies over the end of the content, which can be scrolled away from under it.
        ScrollingPart(hasTop = title != null || pinned != null, scroll, Modifier.weight(1f, fill = false)) {
            content()
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

/** How far a sheet is scrolled; see [BottomSheet] for [about] and [which]. It stays when the device is turned. */
@Composable
private fun rememberSheetScroll(about: Any?, which: Any?): ScrollState {
    val scroll = key(about) { rememberScrollState() }
    val animates = AppTheme.animationsEnabled
    val before = remember(scroll) { arrayOf(which) }
    LaunchedEffect(scroll, which) {
        if (before[0] == which) return@LaunchedEffect
        before[0] = which
        if (animates) scroll.animateScrollTo(0, tween(GLIDE_MILLIS)) else scroll.scrollTo(0)
    }
    return scroll
}

/** How long a sheet takes to its top, in milliseconds: long enough to see where one is taken. */
private const val GLIDE_MILLIS = 420

/**
 * The part of a sheet that scrolls, when it is taller than the room there is, as on a small screen or with the keyboard
 * open. What stays above it ([hasTop]) is then set off by a line.
 */
@Composable
internal fun ScrollingPart(
    hasTop: Boolean,
    scroll: ScrollState,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier) {
        // Without the stretching at the end, which looks as if the sheet were pulled up.
        Column(Modifier.verticalScroll(scroll, overscrollEffect = null), content = content)
        if (hasTop) {
            val distance = with(LocalDensity.current) { LineDistance.toPx() }
            Hairline(Modifier.graphicsLayer { alpha = (scroll.value / distance).coerceIn(0f, 1f) })
        }
    }
}

/** How far a sheet is scrolled when the line below its title can be seen fully. */
private val LineDistance = 16.dp

@Preview
@Composable
private fun BottomSheetPreview() {
    AppTheme {
        GlassSurface(shape = SheetShape) {
            SheetContent(title = "Accent Color", showGrabber = true) {
                PrimaryButton("Done", onClick = {}, modifier = Modifier.fillMaxWidth().padding(16.dp))
            }
        }
    }
}
