package com.danyt.meerkat.core.design

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalWithComputedDefaultOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize

/**
 * The size of the app's own window in pixels, which is also right in split screen and on foldables.
 *
 * Use it instead of the size in [LocalWindowInfo]. On Android 9 that one is always a turn of the device behind: Compose
 * asks for it before the activity knows of the turn, and not again afterwards.
 */
val LocalWindowSize = compositionLocalWithComputedDefaultOf { LocalWindowInfo.currentValue.containerSize }

/** Fills the window with [content], and gives it the [LocalWindowSize]. Wrap the app's root content in this once. */
@Composable
fun MeasuredWindow(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val size = IntSize(constraints.maxWidth, constraints.maxHeight)
        CompositionLocalProvider(LocalWindowSize provides size, content = content)
    }
}
