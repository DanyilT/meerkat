package com.danyt.meerkat.feature.terminal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WholeCharactersTest {
    @Test
    fun `text that arrives in pieces keeps its characters, wherever it is cut`() {
        val text = "plain, é, 漢字, 🙂\r\nand more\r\n"
        val bytes = text.encodeToByteArray()
        for (first in 0..bytes.size) {
            for (second in first..bytes.size) {
                val whole = WholeCharacters()
                val pieces = listOf(0 to first, first to second, second to bytes.size)
                val out = pieces.joinToString("") { (from, to) ->
                    whole.add(bytes.copyOfRange(from, to)).decodeToString()
                }
                assertEquals("cut at $first and $second", text, out)
            }
        }
    }

    @Test
    fun `other bytes are not held back`() {
        val bytes = listOf(0x80, 0xFF, 0x00, 0xBF, 0xBF, 0xBF, 0xBF).map(Int::toByte).toByteArray()
        assertArrayEquals(bytes, WholeCharacters().add(bytes))
    }
}
