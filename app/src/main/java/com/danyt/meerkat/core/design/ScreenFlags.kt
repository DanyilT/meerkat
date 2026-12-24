package com.danyt.meerkat.core.design

import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.WeakHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** While [active], keeps the screen's content out of screenshots, recordings, and the recent apps view. */
@Composable
fun HideFromScreenshots(active: Boolean) = WindowFlag(WindowManager.LayoutParams.FLAG_SECURE, active)

/** While [active], keeps the display from switching off by itself. */
@Composable
fun KeepScreenOn(active: Boolean) = WindowFlag(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, active)

/** While [active], gives the status bar's room to the app. A swipe from the top edge shows the bar for a moment. */
@Composable
fun HideStatusBar(active: Boolean) {
    val window = LocalActivity.current?.window
    DisposableEffect(window, active) {
        val bars = window?.takeIf { active }?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.statusBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.statusBars()) }
    }
}

/**
 * What is behind the navigation buttons of Android 7 in the light theme, as an ARGB integer. That version only has
 * white buttons, which cannot be seen on a light background. This is dark enough, and still lets the content through.
 */
const val NAVIGATION_SHADE: Int = 0x801B1B1B.toInt()

/**
 * Puts the [NAVIGATION_SHADE] into the window of the sheet it is used in, where it is needed. Dialogs do not need it:
 * their windows end above the buttons, and dim what is there.
 */
@Composable
internal fun ShadeNavigationButtons() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || AppTheme.colors.isDark) return
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    @Suppress("DEPRECATION") // Only from Android 15 on, where nobody needs it.
    SideEffect { window.navigationBarColor = NAVIGATION_SHADE }
}

@Composable
private fun WindowFlag(flag: Int, active: Boolean) {
    val window = LocalActivity.current?.window?.takeIf { active }
    DisposableEffect(window) {
        val holders = window?.let { flagHolders.getOrPut(it) { mutableMapOf() } }
        if (holders != null) {
            holders[flag] = (holders[flag] ?: 0) + 1
            window.addFlags(flag)
        }
        onDispose {
            if (holders != null) {
                val left = (holders[flag] ?: 1) - 1
                holders[flag] = left
                if (left == 0) window.clearFlags(flag)
            }
        }
    }
}

/**
 * How many parts of the screen want each flag of a window. While one screen replaces another both are there for a
 * moment, and the one that leaves must not take away what the new one needs.
 */
private val flagHolders = WeakHashMap<Window, MutableMap<Int, Int>>()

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
