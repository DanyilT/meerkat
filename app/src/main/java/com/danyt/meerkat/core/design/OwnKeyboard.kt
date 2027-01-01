package com.danyt.meerkat.core.design

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest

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
