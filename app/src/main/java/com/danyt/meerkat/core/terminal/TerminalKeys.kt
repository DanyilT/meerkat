package com.danyt.meerkat.core.terminal

/** Keys that send a sequence rather than a character. */
enum class TerminalKey {
    Up, Down, Right, Left, Home, End, Insert, Delete, PageUp, PageDown,
    Escape, Tab, Enter, Backspace,
    F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12,
}

/** The keys held together with another one. */
data class KeyModifiers(val shift: Boolean = false, val alt: Boolean = false, val control: Boolean = false) {
    val none: Boolean get() = !shift && !alt && !control

    /** The number xterm puts into a sequence for these: 1 for none, plus 1, 2, and 4. */
    internal val number: Int get() = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (control) 4 else 0)
}

/**
 * What a terminal sends for [key], the way xterm does.
 *
 * @param application whether the program asked for the other form of the arrow keys; see
 *   [Terminal.applicationCursorKeys].
 */
fun keySequence(key: TerminalKey, modifiers: KeyModifiers = KeyModifiers(), application: Boolean = false): String {
    val alt = if (modifiers.alt) ESC else ""
    return when (key) {
        TerminalKey.Enter -> "$alt\r"
        TerminalKey.Escape -> "$alt$ESC"
        // What Linux and most devices expect. Those that want the other code, 8, get it with Ctrl.
        TerminalKey.Backspace -> alt + if (modifiers.control) "\b" else "\u007F"
        TerminalKey.Tab -> if (modifiers.shift) "$ESC[Z" else "$alt\t"
        TerminalKey.Up -> letter('A', modifiers, application)
        TerminalKey.Down -> letter('B', modifiers, application)
        TerminalKey.Right -> letter('C', modifiers, application)
        TerminalKey.Left -> letter('D', modifiers, application)
        TerminalKey.Home -> letter('H', modifiers, application)
        TerminalKey.End -> letter('F', modifiers, application)
        TerminalKey.F1 -> letter('P', modifiers, application = true)
        TerminalKey.F2 -> letter('Q', modifiers, application = true)
        TerminalKey.F3 -> letter('R', modifiers, application = true)
        TerminalKey.F4 -> letter('S', modifiers, application = true)
        TerminalKey.Insert -> number(2, modifiers)
        TerminalKey.Delete -> number(3, modifiers)
        TerminalKey.PageUp -> number(5, modifiers)
        TerminalKey.PageDown -> number(6, modifiers)
        TerminalKey.F5 -> number(15, modifiers)
        TerminalKey.F6 -> number(17, modifiers)
        TerminalKey.F7 -> number(18, modifiers)
        TerminalKey.F8 -> number(19, modifiers)
        TerminalKey.F9 -> number(20, modifiers)
        TerminalKey.F10 -> number(21, modifiers)
        TerminalKey.F11 -> number(23, modifiers)
        TerminalKey.F12 -> number(24, modifiers)
    }
}

/** What a terminal sends for typed [text] while Ctrl or Alt is held. Each character counts on its own. */
fun typedSequence(text: String, modifiers: KeyModifiers): String {
    if (!modifiers.control && !modifiers.alt) return text
    return buildString {
        text.codePoints().forEach { code ->
            if (modifiers.alt) append(ESC)
            appendCodePoint(if (modifiers.control) controlCode(code) ?: code else code)
        }
    }
}

/** The control character Ctrl makes of a key: Ctrl+C is 3. Null for keys that have none. */
private fun controlCode(code: Int): Int? = when (code) {
    in 'a'.code..'z'.code -> code - 'a'.code + 1
    in '@'.code..'_'.code -> code - '@'.code
    // On a keyboard without the last few characters, the number keys above the letters stand in for them.
    ' '.code, '2'.code -> 0
    '3'.code -> 0x1B
    '4'.code -> 0x1C
    '5'.code -> 0x1D
    '6'.code -> 0x1E
    '7'.code, '/'.code, '-'.code -> 0x1F
    '8'.code, '?'.code -> 0x7F
    else -> null
}

/**
 * What to send for pasted [text]: new lines become Enter, and control characters are taken out, so text copied
 * from a web page cannot carry hidden keys. New lines at the very end are left off: the last line runs only when
 * the user presses Enter. With [marked] the text is wrapped in the marks that tell a shell it was pasted; see
 * [Terminal.bracketedPaste].
 */
fun pasteSequence(text: String, marked: Boolean): String {
    val clean = text.trimEnd('\r', '\n').replace("\r\n", "\r").replace('\n', '\r')
        .filter { it == '\r' || it == '\t' || !it.isISOControl() }
    return if (marked) "$ESC[200~$clean$ESC[201~" else clean
}

private const val ESC = "\u001B"

private fun letter(final: Char, modifiers: KeyModifiers, application: Boolean) = when {
    !modifiers.none -> "$ESC[1;${modifiers.number}$final"
    application -> "${ESC}O$final"
    else -> "$ESC[$final"
}

private fun number(number: Int, modifiers: KeyModifiers) =
    if (modifiers.none) "$ESC[$number~" else "$ESC[$number;${modifiers.number}~"
