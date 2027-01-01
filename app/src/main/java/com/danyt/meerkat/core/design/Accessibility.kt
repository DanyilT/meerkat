package com.danyt.meerkat.core.design

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import com.danyt.meerkat.R

/**
 * Keeps taps on a surface that lies above something else from getting there. A clickable without an action would do so
 * as well, but for a screen reader it makes one single button of all that is written on the surface.
 */
internal fun Modifier.keepsTaps(): Modifier = pointerInput(Unit) { detectTapGestures {} }

/** Makes a screen reader read all that is in here as one thing, such as a value together with its name. */
fun Modifier.readAsOne(): Modifier = semantics(mergeDescendants = true) {}

/** Keeps a screen reader away from what is only of use to the eye, such as a sample of a font. */
fun Modifier.onlyForTheEye(): Modifier = clearAndSetSemantics {}

/** Tells a screen reader that a tap here shows and hides something, and whether that [isOpen]. */
fun Modifier.unfolds(isOpen: Boolean, onToggle: () -> Unit): Modifier = semantics {
    val toggle = {
        onToggle()
        true
    }
    if (isOpen) collapse(action = toggle) else expand(action = toggle)
}

/**
 * Does [action] when it is held, which usually is copying. A tap does nothing. But a screen reader offers one for
 * everything that can be held, so there it does the same.
 *
 * @param label what is done, for a screen reader: "copy".
 */
@Composable
fun Modifier.onHold(label: String = stringResource(R.string.link_copy), action: () -> Unit): Modifier = this
    .semantics {
        onClick(label) {
            action()
            true
        }
    }
    .combinedClickable(onLongClickLabel = label, onLongClick = action, onClick = {})

/**
 * Has a screen reader say something, for what happens by itself. Without one it does nothing.
 *
 * There is a newer way, for which a text on the screen has to change. That would be one more stop on the way through
 * the screen, with nothing to be seen there.
 */
@Composable
@Suppress("DEPRECATION")
internal fun rememberAnnouncer(): (String) -> Unit {
    val view = LocalView.current
    return remember(view) { { text -> view.announceForAccessibility(text) } }
}

/** How a run of a tool has ended by itself. One that the user has stopped has no outcome: they know about it. */
enum class RunOutcome { Found, FoundNothing }

/** Tells those about the end of a run who do not see its results come in below the form. */
@Composable
internal fun SaysOutcome(outcome: RunOutcome?) {
    val say = rememberAnnouncer()
    val text = when (outcome) {
        null -> ""
        RunOutcome.Found -> stringResource(R.string.results_done)
        RunOutcome.FoundNothing -> stringResource(R.string.results_none)
    }
    // Not for what was there when the screen was opened.
    var last by remember { mutableStateOf(outcome) }
    LaunchedEffect(outcome) {
        if (outcome != null && last == null) say(text)
        last = outcome
    }
}

/**
 * What lies around the card of a window. A tap there closes the window. It goes behind the card and is not around it,
 * or a screen reader would take the card for a part of this button. It comes to it last.
 */
@Composable
internal fun Outside(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.sheet_close)
    Box(
        modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClose,
            )
            .semantics {
                contentDescription = label
                traversalIndex = 1f
            },
    )
}

/**
 * Whether the user finds their way around the screen by touch, with a screen reader such as TalkBack. What they have
 * found once has to stay where it is, and must not hide until it is wanted.
 */
@Composable
fun isExploredByTouch(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) } ?: return false
    var isOn by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { isOn = it }
        manager.addTouchExplorationStateChangeListener(listener)
        // It can have been switched on in the meantime.
        isOn = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return isOn
}
