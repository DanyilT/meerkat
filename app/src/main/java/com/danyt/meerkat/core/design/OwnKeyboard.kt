package com.danyt.meerkat.core.design

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The keyboard, as far as it is open for one part of the app: from the moment on that something in there [hasFocus],
 * until it has gone. That takes it a little longer than the focus.
 *
 * It can also be on its way out from another screen when this one comes up. That is none of its business, and must not
 * move anything here.
 */
@Stable
class OwnKeyboard internal constructor() {
    /** Whether something in there has the focus, which its owner tells. */
    var hasFocus by mutableStateOf(false)

    var isOpen by mutableStateOf(false)
        private set

    /** Keeps [isOpen] up to date. For an owner that is remembered in another way than with [rememberOwnKeyboard]. */
    @Composable
    internal fun Watch() {
        val density = LocalDensity.current
        val keyboard = WindowInsets.ime
        LaunchedEffect(this, density, keyboard) {
            snapshotFlow { hasFocus || isOpen && keyboard.getBottom(density) > 0 }.collect { isOpen = it }
        }
    }
}

@Composable
fun rememberOwnKeyboard(): OwnKeyboard = remember { OwnKeyboard() }.also { it.Watch() }

/**
 * Keeps all of a field in sight while it has the focus, also when the keyboard comes up. By itself a field only takes
 * care of the line with the cursor, so its lower half could be behind the keyboard.
 */
@Composable
internal fun Modifier.staysInSight(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var isFocused by remember { mutableStateOf(false) }
    val size = remember { arrayOf(IntSize.Zero) }
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    LaunchedEffect(isFocused, density, keyboard) {
        if (!isFocused) return@LaunchedEffect
        val margin = with(density) { FieldMargin.toPx() }
        snapshotFlow { keyboard.getBottom(density) }.collectLatest {
            // The room that is left is only known after the next layout.
            withFrameNanos { }
            val (width, height) = size[0]
            requester.bringIntoView(Rect(0f, -margin, width.toFloat(), height + margin))
        }
    }
    return this
        .bringIntoViewRequester(requester)
        .onSizeChanged { size[0] = it }
        .onFocusChanged { isFocused = it.hasFocus }
}

private val FieldMargin = 12.dp

/**
 * Has a field let go of the focus when its keyboard is closed: nothing can be typed then, and a cursor that goes on
 * blinking says otherwise. Whoever types on a keyboard with keys keeps it, as they would be locked out. The same goes
 * for a pen: Android closes the keyboard while somebody writes with one.
 */
@OptIn(ExperimentalLayoutApi::class) // For isImeVisible.
@Composable
internal fun Modifier.goesWithKeyboard(): Modifier {
    val focus = LocalFocusManager.current
    val window = LocalWindowInfo.current
    val context = LocalContext.current
    val isOpen by rememberUpdatedState(WindowInsets.isImeVisible)
    val hasKeys by rememberUpdatedState(LocalConfiguration.current.hasKeys)
    val pen = remember { Pen() }
    var isFocused by remember { mutableStateOf(false) }
    LaunchedEffect(isFocused, focus, window, context) {
        if (!isFocused) return@LaunchedEffect
        // The one that was open. It takes a moment to come up at first, and may never do.
        var keyboard: String? = null
        var wasAway = false
        snapshotFlow { isOpen to window.isWindowFocused }.collectLatest { (open, inFront) ->
            when {
                open -> keyboard = context.chosenKeyboard()
                // Something else lies over it, or another app is in front. That has closed it, and not the user.
                !inFront -> wasAway = true
                keyboard != null -> {
                    // It can also come back, which ends the waiting.
                    delay(
                        when {
                            context.chosenKeyboard() != keyboard -> OTHER_MILLIS
                            wasAway -> BACK_MILLIS
                            else -> CLOSING_MILLIS
                        },
                    )
                    if (!hasKeys && !pen.isInUse) focus.clearFocus()
                }
            }
        }
    }
    return onFocusChanged { isFocused = it.hasFocus }.pointerInput(pen) { pen.watch(this) }
}

/** Whether the last thing that touched a field was a pen. */
private class Pen {
    var isInUse = false
        private set

    suspend fun watch(scope: PointerInputScope) = scope.awaitPointerEventScope {
        while (true) {
            val touch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed } ?: continue
            isInUse = touch.type == PointerType.Stylus || touch.type == PointerType.Eraser
        }
    }
}

/** The name of the keyboard that the user has chosen for the screen, or nothing where Android does not say it. */
private fun Context.chosenKeyboard(): String =
    Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()

/** Whether there is a keyboard with keys to press, built in or connected, and not folded away. */
private val Configuration.hasKeys: Boolean
    get() = keyboard != Configuration.KEYBOARD_NOKEYS &&
        hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES

/**
 * Tells how many pixels the keyboard is about to give back: as soon as it starts to close, and less and less until it
 * is gone. 0 at any other time. So what fills the room above it can prepare for its new size, and go down with it.
 */
@OptIn(ExperimentalLayoutApi::class) // For where the keyboard is going.
@Composable
fun keyboardGivesBack(): () -> Int {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val edge = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    return remember(density, keyboard, target, edge) {
        {
            // Below the edge of what can be used it gives nothing back.
            val bottom = edge.getBottom(density)
            val now = maxOf(keyboard.getBottom(density), bottom)
            (now - maxOf(target.getBottom(density), bottom)).coerceAtLeast(0)
        }
    }
}

/** Tells whether the keyboard is on its way in or out, or to another height. */
@OptIn(ExperimentalLayoutApi::class) // For where the keyboard is going.
@Composable
internal fun isKeyboardMoving(): () -> Boolean {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    return remember(density, keyboard, target) { { keyboard.getBottom(density) != target.getBottom(density) } }
}

/**
 * Closes the keyboard of the window this is in, when it is open, and tells when it is out of the way. From then on that
 * stays true. For a window that is about to open: one that opens at once takes the keyboard away in the middle of its
 * movement, and everything above it jumps.
 */
@Composable
internal fun isKeyboardAway(): Boolean {
    val density = LocalDensity.current
    val controller = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val keyboard = WindowInsets.ime
    val edge = WindowInsets.systemBars
    val few = with(density) { AlmostAway.roundToPx() }
    val hasKeys = LocalConfiguration.current.hasKeys
    val covers = { keyboard.getBottom(density) > edge.getBottom(density) + few }
    var isAway by remember { mutableStateOf(!covers()) }
    LaunchedEffect(Unit) {
        if (isAway) return@LaunchedEffect
        controller?.hide()
        // Or it would come back as soon as the window is gone. Who types on keys would be locked out without a focus.
        if (!hasKeys) focus.clearFocus()
        withTimeoutOrNull(AWAY_MILLIS) { snapshotFlow { covers() }.first { !it } }
        isAway = true
    }
    return isAway
}

/**
 * For a small window that takes the keys, for Back and for those who do without touching, but leaves the keyboard on
 * the screen to the field below it. That would close otherwise, and what the window belongs to would move away from it.
 */
internal val PopupOverKeyboard = PopupProperties(
    flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
        WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
)

/** The same for the dialog this is in: the keyboard stays open behind it. Not for one with a field of its own. */
@Composable
internal fun LeavesKeyboard() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    remember(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        window
    }
}

/** How much of a keyboard can be left without anybody seeing that it goes at once. */
private val AlmostAway = 12.dp

/** How long to wait for it at most, in milliseconds. */
private const val AWAY_MILLIS = 600L

/** About as long as it takes a keyboard to slide out of the screen, in milliseconds. */
private const val CLOSING_MILLIS = 250L

/** How long Android may take to show it again, and how long another one that was chosen may take to come up. */
private const val BACK_MILLIS = 600L
private const val OTHER_MILLIS = 2_500L
