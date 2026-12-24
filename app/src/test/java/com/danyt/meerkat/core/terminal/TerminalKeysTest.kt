package com.danyt.meerkat.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalKeysTest {
    private val control = KeyModifiers(control = true)
    private val alt = KeyModifiers(alt = true)

    @Test
    fun `keys send what xterm sends`() {
        assertEquals("\u001B[A", keySequence(TerminalKey.Up))
        assertEquals("\u001BOA", keySequence(TerminalKey.Up, application = true))
        assertEquals("\u001B[1;5C", keySequence(TerminalKey.Right, control, application = true))
        assertEquals("\u001B[1;2H", keySequence(TerminalKey.Home, KeyModifiers(shift = true)))
        assertEquals("\u001B[3~", keySequence(TerminalKey.Delete))
        assertEquals("\u001B[6;3~", keySequence(TerminalKey.PageDown, alt))
        assertEquals("\u001BOP", keySequence(TerminalKey.F1))
        assertEquals("\u001B[15~", keySequence(TerminalKey.F5))
        val all = KeyModifiers(shift = true, alt = true, control = true)
        assertEquals("\u001B[24;8~", keySequence(TerminalKey.F12, all))
        assertEquals("\u007F", keySequence(TerminalKey.Backspace))
        assertEquals("\u001B[Z", keySequence(TerminalKey.Tab, KeyModifiers(shift = true)))
        assertEquals("\r", keySequence(TerminalKey.Enter))
    }

    @Test
    fun `Ctrl and Alt change typed characters`() {
        assertEquals("\u0003", typedSequence("c", control))
        assertEquals("\u0003", typedSequence("C", control))
        assertEquals("\u001B", typedSequence("[", control))
        assertEquals("\u0000", typedSequence(" ", control))
        assertEquals("\u001Bx", typedSequence("x", alt))
        assertEquals("\u001B\u0018", typedSequence("x", KeyModifiers(alt = true, control = true)))
        assertEquals("é", typedSequence("é", control))
        assertEquals("plain", typedSequence("plain", KeyModifiers()))
    }

    @Test
    fun `pasted text carries no hidden keys and does not run by itself`() {
        assertEquals("a\rb", pasteSequence("a\r\nb\n", marked = false))
        assertEquals("ls [201~\trm", pasteSequence("ls \u001B[201~\trm\u0003\u0000\n\n", marked = false))
        assertEquals("\u001B[200~a\rb\u001B[201~", pasteSequence("a\nb", marked = true))
    }
}
