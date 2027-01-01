package com.danyt.meerkat.core.design

import android.graphics.Color
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.WeakHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** While [active], keeps the screen's content out of screenshots, recordings, and the recent apps view. */
@Composable
fun HideFromScreenshots(active: Boolean) = WindowFlag(WindowManager.LayoutParams.FLAG_SECURE, active)

/** While [active], keeps the display from switching off by itself. */
@Composable
fun KeepScreenOn(active: Boolean) = WindowFlag(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, active)

/**
 * While [active], gives the status bar's room to the app. A swipe from the top edge shows the bar for a moment.
 *
 * It waits for a keyboard that is on its way. While both move, Android does not say where the keyboard really is, and
 * it covers what stands right above it.
 *
 * Not before Android 9: Android 7 shows the bar as long as the keyboard is open, on top of what the app has there.
 */
@Composable
fun HideStatusBar(active: Boolean) {
    val window = LocalActivity.current?.window?.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P }
    val isKeyboardMoving = isKeyboardMoving()
    var hides by remember { mutableStateOf(false) }
    LaunchedEffect(active, isKeyboardMoving) {
        withTimeoutOrNull(KEYBOARD_MILLIS) { snapshotFlow(isKeyboardMoving).first { !it } }
        hides = active
    }
    if (window == null) return
    DisposableEffect(hides) {
        if (!hides) return@DisposableEffect onDispose {}
        HiddenStatusBar.holders++
        onDispose { HiddenStatusBar.holders-- }
    }
    val isHidden = HiddenStatusBar.isHidden
    SideEffect {
        if (isHidden == HiddenStatusBar.isApplied) return@SideEffect
        HiddenStatusBar.isApplied = isHidden
        window.setStatusBarHidden(isHidden)
    }
}

/** Whether the status bar is to be hidden at the moment. Windows that open over a screen have to do the same. */
internal object HiddenStatusBar {
    /** How many want that. While one screen takes the place of another, it can be two. */
    var holders by mutableIntStateOf(0)
    val isHidden: Boolean get() = holders > 0

    /** Whether the window of the app has done it. */
    var isApplied = false
}

internal fun Window.setStatusBarHidden(isHidden: Boolean) {
    val bars = WindowCompat.getInsetsController(this, decorView)
    bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    val bar = WindowInsetsCompat.Type.statusBars()
    if (isHidden) bars.hide(bar) else bars.show(bar)
}

/**
 * Keeps what the system draws in its bars readable, in the window it is used in: the app's own or a sheet's. The icons
 * are dark in the light theme and light in the dark one, going by the app's theme instead of the system's, also when
 * it changes while the window is there. What is behind the app's own window goes by it too.
 *
 * Android 7 only has white navigation buttons, which cannot be seen on a light background. There the light theme puts
 * a [NAVIGATION_SHADE] behind them. In a sheet that takes a [NavigationShade].
 */
@Composable
fun MatchSystemBars() {
    val sheet = (LocalView.current.parent as? DialogWindowProvider)?.window
    val window = sheet ?: LocalActivity.current?.window ?: return
    val light = !AppTheme.colors.isDark
    val background = AppTheme.colors.background.toArgb()
    SideEffect {
        if (sheet == null) window.setBackgroundDrawable(background.toDrawable())
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = light
        bars.isAppearanceLightNavigationBars = light
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION") // For Android 15 and newer.
            window.navigationBarColor = if (light) NAVIGATION_SHADE else Color.TRANSPARENT
        }
    }
}

/** How long a keyboard takes at most, in milliseconds. */
private const val KEYBOARD_MILLIS = 1_000L

/** See [MatchSystemBars]: Android does not color the bars for a window that it takes for a dialog. */
@Composable
internal fun BoxScope.NavigationShade() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || AppTheme.colors.isDark) return
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .windowInsetsBottomHeight(WindowInsets.navigationBars)
            .background(androidx.compose.ui.graphics.Color(NAVIGATION_SHADE)),
    )
}

/** White icons in the system bars, for a window that darkens the screen behind it. */
@Composable
internal fun WhiteSystemBars() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    SideEffect {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
    }
}

/** Dark enough for white buttons, and still lets the content through. */
private const val NAVIGATION_SHADE = 0x801B1B1B.toInt()

@Composable
private fun WindowFlag(flag: Int, active: Boolean) {
    val window = LocalActivity.current?.window?.takeIf { active }
    DisposableEffect(window) {
        if (window == null) return@DisposableEffect onDispose {}
        window.hold(flag)
        window.addFlags(flag)
        onDispose { if (window.release(flag)) window.clearFlags(flag) }
    }
}

/**
 * How many parts of the screen want each flag of a window, or have its status bar hidden. While one screen replaces
 * another both are there for a moment, and the one that leaves must not take away what the new one needs.
 */
private val flagHolders = WeakHashMap<Window, MutableMap<Int, Int>>()

private fun Window.hold(flag: Int) {
    val holders = flagHolders.getOrPut(this) { mutableMapOf() }
    holders[flag] = (holders[flag] ?: 0) + 1
}

/** True when nobody holds it any more. */
private fun Window.release(flag: Int): Boolean {
    val holders = flagHolders[this] ?: return true
    val left = (holders[flag] ?: 1) - 1
    holders[flag] = left
    return left <= 0
}

/**
 * Calls [onLeave] once this screen is no longer in use: another screen covers it, the app went to the background, or
 * the display is off. Use it for what must not go on unseen, such as a port open to the network.
 *
 * It does not wait for Android to stop the app: after the Home button that can take more than ten seconds. The app is
 * paused right away, though, so being paused for a moment counts as leaving. Next to another app in split screen it
 * does not, nor does turning the device.
 */
@Composable
fun LeaveEffect(onLeave: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalActivity.current
    val leave by rememberUpdatedState(onLeave)
    LaunchedEffect(lifecycle) {
        var used = false
        lifecycle.currentStateFlow.collectLatest { state ->
            if (state == Lifecycle.State.RESUMED) {
                used = true
                return@collectLatest
            }
            if (state == Lifecycle.State.STARTED) {
                // Before Android 10 only one of two apps side by side is resumed. The other can still be seen.
                if (activity?.isInMultiWindowMode == true) return@collectLatest
                delay(PAUSED_MILLIS)
            }
            if (used && activity?.isChangingConfigurations != true) {
                used = false
                leave()
            }
        }
    }
}

/** Longer than a glance at the recent apps or a short dialog of the system. */
private const val PAUSED_MILLIS = 1_500L

/**
 * For the root of a window. Up to Android 8.1 the first thing in it that can have the focus gets it by itself: when the
 * window is new, and whenever something else is to lose it. Without this that would be the first field, and the
 * keyboard would open for it, or not go away.
 */
internal val TakesFirstFocus = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) Modifier.focusTarget() else Modifier
