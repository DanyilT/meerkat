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
import androidx.compose.runtime.staticCompositionLocalOf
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.danyt.meerkat.R
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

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
 * A keyboard that is open for the screen below closes first, and the sheet comes up behind it.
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
    pinned: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberSheetScroll(about, which)
    if (!isKeyboardAway()) return
    if (isSidePanel()) {
        SideSheet(onDismiss, title, titleStart, scroll, name, sideways, pinned, content)
        return
    }
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val animates = AppTheme.animationsEnabled
    val fling = with(LocalDensity.current) { FlingSpeed.toPx() }
    val motion = remember { SheetMotion(scope, opensHalfWay, animates, fling, onHidden = { currentOnDismiss() }) }
    val sheetClose = remember(motion) { SheetClose(motion::close) }
    val close = { sheetClose() }
    Dialog(
        onDismissRequest = close,
        // It takes the whole screen, and keeps clear of the system bars and the keyboard by itself.
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BareWindow()
        MatchSystemBars()
        BackPushesDown(motion, close)
        val keyboard = rememberSheetKeyboard()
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
                            // One of its fields, and not the sheet itself.
                            if (!it.hasFocus || it.isFocused) return@onFocusChanged
                            keyboard.isUsed = true
                            // The field can be in the part that cannot be seen yet.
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
                    CompositionLocalProvider(LocalSheetClose provides sheetClose) {
                        val isHalf = opensHalfWay && motion.stop == SheetStop.Half
                        val expand = { motion.goTo(SheetStop.Open) }.takeIf { isHalf }
                        SheetContent(title, swipeToDismiss, titleStart, scroll, pinned, expand, content)
                    }
                }
            }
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

/** The sheet moves and darkens by itself. What Android does for windows would come on top of that. */
@Composable
private fun BareWindow() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    // At once and not after the first frame, which would be seen.
    remember(window) {
        window.setDimAmount(0f)
        window.setWindowAnimations(0)
        window
    }
}

/**
 * Whether the keyboard has anything to do with a sheet: from the moment on that one of its fields was used. Before that
 * it can be open for the screen below. It closes when the sheet comes, and must not move that on its way out.
 */
@Stable
internal class SheetKeyboard {
    var isUsed by mutableStateOf(false)
}

@Composable
internal fun rememberSheetKeyboard(): SheetKeyboard = remember { SheetKeyboard() }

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
