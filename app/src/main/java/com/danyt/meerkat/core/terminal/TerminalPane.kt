package com.danyt.meerkat.core.terminal

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.rememberCopyText
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A terminal with everything needed to use it on a phone: the text, and under it a row of the keys phone keyboards
 * lack. While text is selected, that row offers to copy it instead.
 *
 * @param onType gets what to send: characters and key sequences, with a carriage return for Enter.
 * @param onResize told when the number of columns or rows changes.
 * @param enabled whether there is a connection to type to. Without one the text can still be read and copied.
 * @param footer shown in place of the keys while not [enabled].
 */
@Composable
fun TerminalPane(
    terminal: LiveTerminal,
    state: TerminalViewState,
    onType: (String) -> Unit,
    onResize: (columns: Int, rows: Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    footer: @Composable () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val currentOnType by rememberUpdatedState(onType)
    // Ctrl and Alt from the key row. They wait for the next key, since a phone has no way to hold them.
    var held by remember { mutableStateOf(KeyModifiers()) }
    val typing = remember(terminal, state) {
        object : TerminalTyping {
            override fun text(text: String, modifiers: KeyModifiers) = send(typedSequence(text, withHeld(modifiers)))

            override fun key(key: TerminalKey, modifiers: KeyModifiers) =
                send(keySequence(key, withHeld(modifiers), terminal.applicationCursorKeys))

            private fun withHeld(modifiers: KeyModifiers): KeyModifiers {
                val all = modifiers.copy(
                    alt = modifiers.alt || held.alt,
                    control = modifiers.control || held.control,
                )
                held = KeyModifiers()
                return all
            }

            private fun send(text: String) {
                state.follow()
                currentOnType(text)
            }
        }
    }
    // Pasted text of several lines, until the user agreed to send it.
    var pasted by remember { mutableStateOf<String?>(null) }
    val paste = { text: String ->
        state.follow()
        onType(pasteSequence(text, terminal.bracketedPaste))
    }
    // A new connection is there to be typed to. Once it is over, the keyboard would only cover the text.
    LaunchedEffect(enabled) {
        if (enabled) {
            focus.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
            held = KeyModifiers()
            pasted = null
        }
    }

    Column(modifier) {
        TerminalView(
            terminal = terminal,
            state = state,
            typing = typing,
            onResize = onResize,
            label = stringResource(R.string.terminal_label),
            focus = focus,
            modifier = Modifier.weight(1f),
            enabled = enabled,
        )
        when {
            state.hasSelection -> SelectionRow(terminal, state)
            enabled -> KeyRow(
                held = held,
                onHold = { held = it },
                typing = typing,
                onPaste = { text ->
                    // Each line would run at once, and nobody could stop the rest. A shell that asked for pasted text
                    // to be marked waits for Enter, so there is no need to ask.
                    if (lineCount(text) > 1 && !terminal.bracketedPaste) pasted = text else paste(text)
                },
            )
            else -> footer()
        }
    }
    pasted?.let { text ->
        val lines = lineCount(text)
        ConfirmDialog(
            title = pluralStringResource(R.plurals.terminal_paste_title, lines, lines),
            message = stringResource(R.string.terminal_paste_message),
            confirmLabel = stringResource(R.string.action_paste),
            onConfirm = {
                pasted = null
                paste(text)
            },
            onDismiss = { pasted = null },
        )
    }
}

private fun lineCount(text: String) = text.trimEnd('\r', '\n').lines().size

/** What to do with selected text. */
@Composable
private fun SelectionRow(terminal: LiveTerminal, state: TerminalViewState) {
    val copy = rememberCopyText()
    Row(
        modifier = Modifier.fillMaxWidth().height(RowHeight).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillKey(
            onPress = {
                copy(state.selectedText(terminal))
                state.clearSelection()
            },
            text = stringResource(R.string.action_copy),
            active = true,
        )
        PillKey(onPress = { state.selectAll(terminal) }, text = stringResource(R.string.action_select_all))
        PillKey(onPress = state::clearSelection, text = stringResource(R.string.action_cancel))
    }
}

/** Keys that phone keyboards do not have, in a row that scrolls sideways. */
@Composable
private fun KeyRow(
    held: KeyModifiers,
    onHold: (KeyModifiers) -> Unit,
    typing: TerminalTyping,
    onPaste: (String) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight)
            // Swiping the row from the screen's edge scrolls it, instead of going back and closing the keyboard.
            .systemGestureExclusion()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillKey({ typing.key(TerminalKey.Escape) }, stringResource(R.string.terminal_key_escape))
        PillKey({ typing.key(TerminalKey.Tab) }, stringResource(R.string.terminal_key_tab))
        PillKey(
            onPress = { onHold(held.copy(control = !held.control)) },
            text = stringResource(R.string.terminal_key_control),
            active = held.control,
            toggle = true,
        )
        PillKey(
            onPress = { onHold(held.copy(alt = !held.alt)) },
            text = stringResource(R.string.terminal_key_alt),
            active = held.alt,
            toggle = true,
        )
        ArrowKeys.forEach { (key, icon, name) ->
            PillKey({ typing.key(key) }, stringResource(name), icon = icon, repeats = true)
        }
        // The signs that take several taps on most phone keyboards.
        SIGNS.forEach { sign -> PillKey({ typing.text(sign.toString()) }, sign.toString()) }
        PillKey({ typing.key(TerminalKey.Home) }, stringResource(R.string.terminal_key_home))
        PillKey({ typing.key(TerminalKey.End) }, stringResource(R.string.terminal_key_end))
        PillKey({ typing.key(TerminalKey.PageUp) }, stringResource(R.string.terminal_key_page_up), repeats = true)
        PillKey({ typing.key(TerminalKey.PageDown) }, stringResource(R.string.terminal_key_page_down), repeats = true)
        PillKey(
            onPress = {
                scope.launch {
                    val clip = clipboard.getClipEntry()?.clipData
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
                    if (!text.isNullOrEmpty()) onPaste(text.toString())
                }
            },
            text = stringResource(R.string.action_paste),
        )
    }
}

/**
 * One key: a pill with [text] or [icon] on it.
 *
 * @param active filled with the accent colour, as for a key that is held.
 * @param toggle whether it stays [active] until pressed again, which a screen reader then says.
 * @param repeats whether holding it presses it again and again.
 */
@Composable
private fun PillKey(
    onPress: () -> Unit,
    text: String,
    icon: ImageVector? = null,
    active: Boolean = false,
    toggle: Boolean = false,
    repeats: Boolean = false,
) {
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()
    val press by rememberUpdatedState(onPress)
    var down by remember { mutableStateOf(false) }
    val content = if (active) colors.onAccent else colors.label
    Box(
        modifier = Modifier
            .height(34.dp)
            .defaultMinSize(minWidth = 40.dp)
            .clip(CircleShape)
            .background(if (active) colors.accent else if (down) colors.outline else colors.fill)
            .border(1.dp, if (active) colors.accent else colors.outline, CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = text
                if (toggle) selected = active
                onClick {
                    press()
                    true
                }
            }
            // A click handler of its own, because holding an arrow key repeats it.
            .pointerInput(repeats) {
                awaitEachGesture {
                    awaitFirstDown()
                    down = true
                    var repeating: Job? = null
                    var repeated = false
                    if (repeats) {
                        repeating = scope.launch {
                            delay(REPEAT_AFTER_MILLIS)
                            while (true) {
                                repeated = true
                                press()
                                delay(REPEAT_EVERY_MILLIS)
                            }
                        }
                    }
                    try {
                        // Null when the finger moved on, to scroll the row.
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            up.consume()
                            if (!repeated) press()
                        }
                    } finally {
                        repeating?.cancel()
                        down = false
                    }
                }
            }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
        } else {
            Text(
                text = text,
                style = AppTheme.typography.subhead,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = content,
                maxLines = 1,
            )
        }
    }
}

private data class ArrowKey(val key: TerminalKey, val icon: ImageVector, @param:StringRes val name: Int)

private val ArrowKeys = listOf(
    ArrowKey(TerminalKey.Left, AppIcons.ChevronLeft, R.string.terminal_key_left),
    ArrowKey(TerminalKey.Down, AppIcons.ChevronDown, R.string.terminal_key_down),
    ArrowKey(TerminalKey.Up, AppIcons.ChevronUp, R.string.terminal_key_up),
    ArrowKey(TerminalKey.Right, AppIcons.ChevronRight, R.string.terminal_key_right),
)

private const val SIGNS = "/-|~"
private val RowHeight = 48.dp
private const val REPEAT_AFTER_MILLIS = 400L
private const val REPEAT_EVERY_MILLIS = 60L

@Preview(widthDp = 360, heightDp = 420)
@Composable
private fun TerminalPanePreview() {
    AppTheme {
        val terminal = remember {
            LiveTerminal(40, 12).apply {
                show("switch> show vlan\r\n\r\n\u001B[1mVLAN Name       Status\u001B[0m\r\n")
                show("1    default    \u001B[32mactive\u001B[0m\r\n20   guests     \u001B[31msuspended\u001B[0m\r\n")
                show("\r\nswitch> ")
            }
        }
        TerminalPane(
            terminal = terminal,
            state = remember { TerminalViewState(TerminalViewState.DEFAULT_TEXT_SIZE) },
            onType = {},
            onResize = { _, _ -> },
            modifier = Modifier.background(AppTheme.colors.background),
        )
    }
}
