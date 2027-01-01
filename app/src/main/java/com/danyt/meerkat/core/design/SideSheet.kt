package com.danyt.meerkat.core.design

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/**
 * The landscape form of [BottomSheet]: a full-height panel on the right edge. The keyboard leaves little of the height,
 * so the title is small while it is open.
 */
@Composable
@Suppress("ModifierParameter") // It is for the swipes only.
internal fun SideSheet(
    onDismiss: () -> Unit,
    title: String?,
    titleStart: (@Composable () -> Unit)?,
    scroll: ScrollState,
    name: String?,
    sideways: Modifier?,
    pinned: (@Composable ColumnScope.() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = AppTheme.colors
    val animate = AppTheme.animationsEnabled
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    // How far the panel is pushed off the right edge: 0 is fully open, 1 is fully off screen.
    // A plain state, so a drag can set it directly and nothing can cancel the closing animation half way.
    var hidden by remember { mutableFloatStateOf(1f) }
    var widthPx by remember { mutableIntStateOf(0) }

    suspend fun slideTo(target: Float) {
        if (animate) animate(hidden, target, animationSpec = tween(SIDE_SHEET_MILLIS)) { value, _ -> hidden = value }
        hidden = target
    }

    // Also when the animation is cut short, as by turning the device: it is closed then all the same.
    var isClosing by remember { mutableStateOf(false) }
    val sheetClose = SheetClose { then ->
        if (isClosing) return@SheetClose
        isClosing = true
        scope.launch { slideTo(1f) }.invokeOnCompletion { cut ->
            if (cut == null) then()
            currentOnDismiss()
        }
    }
    val close = { sheetClose() }
    LaunchedEffect(Unit) { slideTo(0f) }

    Dialog(
        onDismissRequest = close,
        // The panel keeps clear of the system bars, the camera, and the keyboard by itself. Otherwise Android would
        // push the whole window up for the keyboard, on top of that.
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val density = LocalDensity.current
        val keyboard = rememberSheetKeyboard()
        val open = WindowInsets.ime
        val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val typing by remember(density, open, keyboard) {
            derivedStateOf { keyboard.isUsed && open.getBottom(density) > 0 }
        }
        // A camera on this side: the panel still reaches the edge, only what is in it makes room.
        val camera = WindowInsets.displayCutout.exclude(WindowInsets.systemBars).only(WindowInsetsSides.Right)
        val cameraWidth = with(density) { camera.getRight(this, LayoutDirection.Ltr).toDp() }
        Outside(close)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .semantics { isTraversalGroup = true }
                .windowInsetsPadding((if (keyboard.isUsed) edges.union(open) else edges).exclude(camera)),
            contentAlignment = Alignment.CenterEnd,
        ) {
            GlassSurface(
                modifier = Modifier
                    .width(minOf(SideSheetMaxWidth, (maxWidth - cameraWidth) * 0.62f) + cameraWidth)
                    .fillMaxHeight()
                    .onSizeChanged { widthPx = it.width }
                    .graphicsLayer {
                        translationX = hidden * widthPx
                        // Stay invisible until the width is known, so the panel never flashes in place before sliding.
                        alpha = if (widthPx == 0) 0f else 1f
                    }
                    .then(
                        sideways ?: Modifier.draggable(
                            state = rememberDraggableState { delta ->
                                if (widthPx > 0) hidden = (hidden + delta / widthPx).coerceIn(0f, 1f)
                            },
                            orientation = Orientation.Horizontal,
                            onDragStopped = { velocity ->
                                if (hidden > 0.3f || velocity > 1200f) close() else slideTo(0f)
                            },
                        ),
                    )
                    .onFocusChanged { if (it.hasFocus && !it.isFocused) keyboard.isUsed = true }
                    .then(TakesFirstFocus)
                    .focusGroup()
                    // Taps on the panel do not count as "outside".
                    .keepsTaps()
                    .semantics { if (name != null) paneTitle = name },
                shape = SideSheetShape,
                hazeState = LocalBackdropHazeState.current,
            ) {
                CompositionLocalProvider(LocalSheetClose provides sheetClose) {
                    Column(Modifier.fillMaxSize().padding(top = if (typing) 6.dp else 18.dp, end = cameraWidth)) {
                        if (title != null) SheetTitle(title, titleStart, small = typing)
                        pinned?.invoke(this)
                        ScrollingPart(hasTop = title != null || pinned != null, scroll, Modifier.weight(1f), content)
                    }
                }
            }
        }
    }
}

private val SideSheetShape = RoundedCornerShape(topStart = Corners.Window, bottomStart = Corners.Window)
private val SideSheetMaxWidth = 420.dp
private const val SIDE_SHEET_MILLIS = 240
