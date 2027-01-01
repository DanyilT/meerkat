package com.danyt.meerkat.core.design

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.ui.text.TextRange
import com.danyt.meerkat.core.net.formatAddressInput
import com.danyt.meerkat.core.net.formatIpInput
import com.danyt.meerkat.core.net.formatMacInput
import com.danyt.meerkat.core.text.formatHexInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldSyncTest {
    @Test
    fun `what the owner gives back does not undo what was typed since`() {
        val sync = FieldSync("")
        assertTrue(sync.tell("1"))
        assertTrue(sync.tell("19"))
        assertFalse(sync.take("1"))
        assertTrue(sync.tell("192."))
        assertFalse(sync.take("19"))
        assertFalse(sync.take("192."))
        assertFalse("Nothing new", sync.tell("192."))
    }

    @Test
    fun `an owner may leave out steps`() {
        val sync = FieldSync("")
        for (text in listOf("1", "19", "192.")) sync.tell(text)
        assertFalse(sync.take("192."))
        assertTrue("This one comes from a button", sync.take("19"))
    }

    @Test
    fun `a text set by the owner goes into the field, and is not told back`() {
        val sync = FieldSync("10.0.0.1")
        assertFalse(sync.take("10.0.0.1"))
        assertTrue(sync.take("192.168.1.0/24"))
        assertFalse(sync.tell("192.168.1.0/24"))
        sync.tell("192.168.1.0/2")
        assertTrue("Set before the owner took the last key", sync.take(""))
        assertFalse(sync.tell(""))
    }

    @Test
    fun `typing and deleting quickly ends the same on both sides`() {
        val sync = FieldSync("")
        var owner = ""
        val onTheWay = ArrayDeque<String>()
        var field = ""
        for (text in listOf("1", "", "1", "12", "1", "")) {
            field = text
            if (sync.tell(text)) onTheWay.addLast(text)
        }
        while (onTheWay.isNotEmpty()) {
            owner = onTheWay.removeFirst()
            if (sync.take(owner)) field = owner
        }
        assertEquals("", field)
        assertEquals(field, owner)
    }

    @Test
    fun `in the end the field has what the owner has`() {
        val sync = FieldSync("")
        sync.tell("x")
        assertTrue("Sent and emptied before the owner's text was ever seen", sync.settle(""))
        assertFalse(sync.settle(""))
        assertTrue("The same text again", sync.tell("x"))
        assertFalse(sync.take("x"))
        assertFalse(sync.settle("x"))
        sync.tell("xy")
        sync.settle("x")
        assertTrue("An answer that comes late is taken over", sync.take("xy"))
    }

    private val address = transformation { old, new -> formatAddressInput(old, new, allowRange = true) }

    /** Does [edit] the way the keyboard does: the transformation has the last word. */
    private fun TextFieldState.asUser(
        rules: InputTransformation = address,
        edit: TextFieldBuffer.() -> Unit,
    ) = edit {
        edit()
        with(rules) { transformInput() }
    }

    private fun TextFieldState.type(text: String, rules: InputTransformation = address) = asUser(rules) {
        val end = selection.min + text.length
        replace(selection.min, selection.max, text)
        selection = TextRange(end)
    }

    @Test
    fun `adds, refuses, and leaves alone`() {
        val field = TextFieldState("")
        for (digit in "192168") field.type(digit.toString())
        assertEquals("192.168.", field.text.toString())
        assertEquals("Behind the added dot", TextRange(8), field.selection)
        for (key in listOf(".", "x")) field.type(key)
        assertEquals("192.168.", field.text.toString())
        assertEquals(TextRange(8), field.selection)
    }

    @Test
    fun `the cursor goes where the user puts it, and stays there when a key is refused`() {
        val field = TextFieldState("192.168.88.1")
        field.asUser { selection = TextRange(9) }
        assertEquals(TextRange(9), field.selection)
        field.asUser { selection = TextRange(4, 7) }
        assertEquals("Selected text", TextRange(4, 7), field.selection)
        field.asUser { selection = TextRange(9) }
        field.type("9")
        assertEquals("192.168.88.1", field.text.toString())
        assertEquals(TextRange(9), field.selection)
        field.asUser { delete(8, 9) }
        assertEquals("192.168.8.1", field.text.toString())
        assertEquals(TextRange(8), field.selection)
        field.type("1")
        assertEquals("192.168.18.1", field.text.toString())
        assertEquals(TextRange(9), field.selection)
    }

    private fun TextFieldState.backspace(rules: InputTransformation) = asUser(rules) {
        delete(selection.min - 1, selection.min)
    }

    @Test
    fun `a digit in the middle can be corrected, separators or not`() {
        val mac = transformation(::formatMacInput)
        val field = TextFieldState("AA:BB:CC:DD:EE:FF", TextRange(6))
        field.backspace(mac)
        // Only over the colon.
        assertEquals("AA:BB:CC:DD:EE:FF" to TextRange(5), field.text.toString() to field.selection)
        field.backspace(mac)
        assertEquals("AA:BC:CD:DE:EF:F" to TextRange(4), field.text.toString() to field.selection)
        field.type("1", mac)
        assertEquals("AA:B1:CC:DD:EE:FF" to TextRange(5), field.text.toString() to field.selection)
        field.type("2", mac)
        assertEquals("Full", "AA:B1:CC:DD:EE:FF" to TextRange(5), field.text.toString() to field.selection)

        val hex = transformation(::formatHexInput)
        val bytes = TextFieldState("48 2A 1F", TextRange(3))
        bytes.backspace(hex)
        bytes.backspace(hex)
        bytes.type("9", hex)
        assertEquals("49 2A 1F" to TextRange(2), bytes.text.toString() to bytes.selection)
    }

    @Test
    fun `a number of an address can be replaced by another one`() {
        val field = TextFieldState("192.168.1.5", TextRange(9))
        field.backspace(address)
        assertEquals("192.168..5" to TextRange(8), field.text.toString() to field.selection)
        field.type("2")
        assertEquals("192.168.2.5" to TextRange(9), field.text.toString() to field.selection)

        val either = transformation { old, new -> formatIpInput(old, new, isV6 = true) }
        val long = TextFieldState("2606:4700:4::1111", TextRange(11))
        long.backspace(either)
        assertEquals("2606:4700:::1111" to TextRange(10), long.text.toString() to long.selection)
        for (key in "4700") long.type(key.toString(), either)
        assertEquals("2606:4700:4700::1111" to TextRange(14), long.text.toString() to long.selection)
    }

    @Test
    fun `at the end the cursor goes behind what was added`() {
        val field = TextFieldState("")
        val mac = transformation(::formatMacInput)
        for (key in "aab") field.type(key.toString(), mac)
        assertEquals("AA:B" to TextRange(4), field.text.toString() to field.selection)
        field.type("bccddeeff", mac)
        assertEquals("AA:BB:CC:DD:EE:FF" to TextRange(17), field.text.toString() to field.selection)
    }
}
