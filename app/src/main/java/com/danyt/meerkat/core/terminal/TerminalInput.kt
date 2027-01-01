package com.danyt.meerkat.core.terminal

import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import androidx.core.view.inputmethod.EditorInfoCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Gets what is typed on the on-screen keyboard or a connected one. */
internal interface TerminalTyping {
    /** Characters, as the keyboard gives them. Keys held at the same time are in [modifiers]. */
    fun text(text: String, modifiers: KeyModifiers = KeyModifiers())

    /** A key that is not a character. */
    fun key(key: TerminalKey, modifiers: KeyModifiers = KeyModifiers())
}

/**
 * Sends typing to [typing] while this element has the focus.
 *
 * Unlike a text field nothing is kept or shown here: every character goes out as it is typed, and the terminal
 * shows whatever comes back. The keyboard is asked not to suggest, correct, or learn from what is typed.
 */
internal fun Modifier.terminalTyping(typing: TerminalTyping): Modifier = this then TerminalTypingElement(typing)

private data class TerminalTypingElement(val typing: TerminalTyping) : ModifierNodeElement<TerminalTypingNode>() {
    override fun create() = TerminalTypingNode(typing)

    override fun update(node: TerminalTypingNode) {
        node.typing = typing
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "terminalTyping"
    }
}

private class TerminalTypingNode(var typing: TerminalTyping) :
    Modifier.Node(), FocusEventModifierNode, KeyInputModifierNode, PlatformTextInputModifierNode {
    private var session: Job? = null

    // An accent typed on its own on a connected keyboard, waiting for the letter it belongs to.
    private var accent = 0

    override fun onFocusEvent(focusState: FocusState) {
        if (!focusState.isFocused) {
            session?.cancel()
            session = null
        } else if (session == null) {
            session = coroutineScope.launch {
                establishTextInputSession {
                    startInputMethod(
                        object : PlatformTextInputMethodRequest {
                            override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                                outAttributes.describe()
                                return TypingConnection(view) { typing }
                            }
                        },
                    )
                }
            }
        }
    }

    private fun EditorInfo.describe() {
        inputType = TERMINAL_INPUT
        imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING
    }

    override fun onPreKeyEvent(event: KeyEvent): Boolean = false

    // Keys of a connected keyboard, and those the on-screen keyboard sends as keys, such as Enter and Backspace.
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        val key = keyOf(native.keyCode)
        if (key == null && !native.isPrintingKey && native.keyCode != AndroidKeyEvent.KEYCODE_SPACE) return false
        if (event.type != KeyEventType.KeyDown) return true
        // The right Alt key picks a third character on many keyboards, so only the left one counts as Alt.
        val modifiers = KeyModifiers(
            shift = native.isShiftPressed,
            alt = native.metaState and AndroidKeyEvent.META_ALT_LEFT_ON != 0,
            control = native.isCtrlPressed,
        )
        if (key != null) {
            typing.key(key, modifiers)
            return true
        }
        val ignored = AndroidKeyEvent.META_CTRL_MASK or AndroidKeyEvent.META_ALT_LEFT_ON or AndroidKeyEvent.META_ALT_ON
        val right = if (native.metaState and AndroidKeyEvent.META_ALT_RIGHT_ON != 0) RIGHT_ALT else 0
        val code = native.getUnicodeChar(native.metaState and ignored.inv() or right)
        when {
            code == 0 -> return false
            code and KeyCharacterMap.COMBINING_ACCENT != 0 -> accent = code and KeyCharacterMap.COMBINING_ACCENT_MASK
            else -> {
                val composed = if (accent != 0) KeyCharacterMap.getDeadChar(accent, code) else 0
                accent = 0
                typing.text(String(Character.toChars(if (composed != 0) composed else code)), modifiers)
            }
        }
        return true
    }

    private companion object {
        const val RIGHT_ALT = AndroidKeyEvent.META_ALT_RIGHT_ON or AndroidKeyEvent.META_ALT_ON
    }
}

/**
 * The on-screen keyboard's end of the line. It keeps only the word some keyboards put together before giving it
 * out (as for Chinese), and passes everything finished straight on.
 */
private class TypingConnection(view: View, private val typing: () -> TerminalTyping) : BaseInputConnection(view, true) {

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        super.commitText(text, newCursorPosition)
        passOn()
        return true
    }

    override fun finishComposingText(): Boolean {
        super.finishComposingText()
        passOn()
        return true
    }

    private fun passOn() {
        val content = editable ?: return
        val text = content.toString()
        content.clear()
        // Enter may come as text.
        text.split('\n').forEachIndexed { index, line ->
            if (index > 0) typing().key(TerminalKey.Enter)
            if (line.isNotEmpty()) typing().text(line)
        }
    }

    // There is no text here to delete from, so this is the keyboard's Backspace. While a word is being put
    // together, it shortens that instead.
    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (editable?.isNotEmpty() == true) return super.deleteSurroundingText(beforeLength, afterLength)
        repeat(beforeLength.coerceAtMost(MAX_DELETE)) { typing().key(TerminalKey.Backspace) }
        repeat(afterLength.coerceAtMost(MAX_DELETE)) { typing().key(TerminalKey.Delete) }
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
        deleteSurroundingText(beforeLength, afterLength)

    private companion object {
        const val MAX_DELETE = 100
    }
}

private fun keyOf(code: Int): TerminalKey? = when (code) {
    AndroidKeyEvent.KEYCODE_DPAD_UP -> TerminalKey.Up
    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> TerminalKey.Down
    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> TerminalKey.Right
    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> TerminalKey.Left
    AndroidKeyEvent.KEYCODE_MOVE_HOME -> TerminalKey.Home
    AndroidKeyEvent.KEYCODE_MOVE_END -> TerminalKey.End
    AndroidKeyEvent.KEYCODE_INSERT -> TerminalKey.Insert
    AndroidKeyEvent.KEYCODE_FORWARD_DEL -> TerminalKey.Delete
    AndroidKeyEvent.KEYCODE_PAGE_UP -> TerminalKey.PageUp
    AndroidKeyEvent.KEYCODE_PAGE_DOWN -> TerminalKey.PageDown
    AndroidKeyEvent.KEYCODE_ESCAPE -> TerminalKey.Escape
    AndroidKeyEvent.KEYCODE_TAB -> TerminalKey.Tab
    AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> TerminalKey.Enter
    AndroidKeyEvent.KEYCODE_DEL -> TerminalKey.Backspace
    in AndroidKeyEvent.KEYCODE_F1..AndroidKeyEvent.KEYCODE_F12 ->
        TerminalKey.entries[TerminalKey.F1.ordinal + code - AndroidKeyEvent.KEYCODE_F1]
    else -> null
}

/**
 * Shown as plain text and typed letter by letter, without suggestions. A terminal cannot take back a word the keyboard
 * wants to correct.
 */
private const val TERMINAL_INPUT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

/**
 * Has a field in [content] ask for the keyboard that the terminal has. Another kind is higher or lower, and everything
 * above it would jump when the focus goes from one to the other.
 */
@OptIn(ExperimentalComposeUiApi::class) // For changing what the field asks for.
@Composable
internal fun WithTerminalKeyboard(content: @Composable () -> Unit) {
    val interceptor = remember {
        PlatformTextInputInterceptor { request, next ->
            next.startInputMethod { info ->
                request.createInputConnection(info).also { info.inputType = TERMINAL_INPUT }
            }
        }
    }
    InterceptPlatformTextInput(interceptor, content)
}
