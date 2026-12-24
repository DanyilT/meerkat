package com.danyt.meerkat.core.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BytesTest {

    @Test
    fun `text keeps its lines and shows that something else was there`() {
        assertEquals("a\nb\tc", readableText("a\r\nb\tc".toByteArray()))
        assertEquals("a·b·c", readableText("a\u0000b‮c".toByteArray()))
        assertEquals("�a", readableText(byteArrayOf(0xE9.toByte(), 'a'.code.toByte())))
        assertEquals("漢 🙂", readableText("漢 🙂".toByteArray()))
    }

    @Test
    fun `plain text is told from other data`() {
        assertTrue(isPlainText("GET / HTTP/1.1\r\n\té".toByteArray()))
        assertTrue(isPlainText(ByteArray(0)))
        assertFalse(isPlainText(byteArrayOf(0x16, 0x03, 0x01)))
        assertFalse(isPlainText(byteArrayOf('a'.code.toByte(), 0xFF.toByte())))
    }

    @Test
    fun `a hex listing lines up`() {
        val lines = hexListing("Hello, world\r\n".toByteArray()).lines()
        assertEquals("0000  48 65 6C 6C 6F 2C 20 77  Hello, w", lines[0])
        assertEquals("0008  6F 72 6C 64 0D 0A        orld..", lines[1])
        assertEquals("", hexListing(ByteArray(0)))
    }

    @Test
    fun `hex is read in every common form`() {
        val expected = byteArrayOf(0x48, 0x65, 0xFF.toByte())
        for (text in listOf("48 65 ff", "4865FF", "0x48, 0x65, 0xFF", "\\x48\\x65\\xff", "48:65:ff", " 48-65-ff ")) {
            assertArrayEquals(text, expected, parseHex(text))
        }
        assertArrayEquals(ByteArray(0), parseHex(" "))
        assertNull(parseHex("4"))
        assertNull(parseHex("4g"))
    }

    @Test
    fun `hex forms pairs while it is typed`() {
        var text = ""
        for (char in "4865ff") text = formatHexInput(text, text + char)
        assertEquals("48 65 FF ", text)
        // Backspace takes the space and then the digits, and is not undone by a new space.
        text = formatHexInput(text, text.dropLast(1))
        assertEquals("48 65 FF", text)
        assertEquals("48 65 F", formatHexInput(text, text.dropLast(1)))
        // A space typed by hand after the one that was added, and letters that are no digits, change nothing.
        assertEquals("48", formatHexInput("48 ", "48  ").trim())
        assertEquals("48", formatHexInput("48 ", "48 x").trim())
        assertEquals("48 65 6C", formatHexInput("", "0x48,0x65,0x6c"))
    }
}
