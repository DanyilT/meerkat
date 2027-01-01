package com.danyt.meerkat.core.design

import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.ui.Modifier

/** Animates a lazy list item appearing, disappearing, and moving, unless animations are turned off. */
fun Modifier.animated(scope: LazyItemScope, enabled: Boolean): Modifier =
    if (enabled) with(scope) { animateItem() } else this

/**
 * Lets a lazy list item fade in and out where it stands. For a part of a screen that takes the place of another one,
 * and wherever what is above it unfolds by itself: with [animated] it would run after that.
 */
fun Modifier.fades(scope: LazyItemScope, enabled: Boolean): Modifier =
    if (enabled) with(scope) { animateItem(FadeIn, null, FadeOut) } else this

// What comes waits a little, or for a moment one would see both.
private val FadeIn = tween<Float>(durationMillis = 180, delayMillis = 60)
private val FadeOut = tween<Float>(durationMillis = 120)
