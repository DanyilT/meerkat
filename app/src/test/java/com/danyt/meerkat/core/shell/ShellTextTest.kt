package com.danyt.meerkat.core.shell

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellTextTest {
    @Test
    fun `of very much to read the end is kept, from the start of a line on`() = runBlocking {
        val pieces = (1..5_000).map { "line $it é\n".encodeToByteArray() }.toMutableList()
        val input = object : ShellInput {
            override suspend fun read() = pieces.removeFirstOrNull()
        }
        val (kept, isShort) = input.readText(limit = 1_000)
        assertTrue("${kept.length}", kept.length in 900..2_100)
        assertTrue(isShort && kept.first() == 'l' && kept.endsWith("line 5000 é\n"))
        assertEquals(KeptText(""), TextInput("").readText())
        assertEquals("one piece\nof it", TextInput("one piece\nof it").readText(limit = 3).text)
    }

    @Test
    fun `text of others may have colours, and nothing else that does something`() {
        assertEquals("plain\ttext\n", harmless("plain\ttext\n"))
        assertEquals("\u001B[1;31mred\u001B[0m", harmless("\u001B[1;31mred\u001B[0m"))
        assertEquals("[2J[H]0;titleover", harmless("\u001B[2J\u001B[H\u001B]0;title\u0007\rover\u009B\u202E"))
    }

    @Test
    fun `text is broken between words`() {
        assertEquals(listOf("the quick", "brown fox"), wrap("the quick brown fox", 10))
        assertEquals("a long word is cut", listOf("abcdef", "gh ij"), wrap("abcdefgh ij", 6))
        assertEquals(listOf("a", "", "b"), wrap("a\n\nb", 10))
        assertEquals(listOf(""), wrap("", 10))
        wrap("some words and averyveryverylongone 漢字漢字漢字漢字漢字", 9).forEach {
            assertTrue(it, widthOf(it) <= 9)
        }
    }

    @Test
    fun `columns line up whatever their colours`() {
        val rows = listOf(listOf("\u001B[32m22\u001B[0m", "SSH", "2 ms"), listOf("8080", "HTTP proxy", "13 ms"))
        assertEquals(
            listOf("  22  SSH         2 ms", "8080  HTTP proxy  13 ms"),
            aligned(rows, 50, right = setOf(0)).map(::plain),
        )
    }

    @Test
    fun `what the last column has too much goes on below it`() {
        val rows = listOf(listOf("-c count", "stop after so many answers"), listOf("-i", "wait"))
        assertEquals(
            listOf("-c count  stop after so", "          many answers", "-i        wait"),
            aligned(rows, 24),
        )
    }

    @Test
    fun `without room it gets a line of its own`() {
        val rows = listOf(listOf("example.com", "3600", "MX", "10 mail1.example.com"))
        assertEquals(listOf("example.com  3600  MX", "    10 mail1.example.com"), aligned(rows, 28))
    }

    @Test
    fun `rows can be shorter than others`() {
        assertEquals(listOf("a  b", "c"), aligned(listOf(listOf("a", "b"), listOf("c")), 20))
        assertEquals(emptyList<String>(), aligned(emptyList(), 20))
        assertEquals(listOf("one"), aligned(listOf(listOf("one")), 20))
    }

    @Test
    fun `names stand in columns, down and then across`() {
        assertEquals("a  c  e\nb  d\n", inColumns(listOf("a", "b", "c", "d", "e"), 9))
        assertEquals("long\nnames\n", inColumns(listOf("long", "names"), 5))
        assertEquals("", inColumns(emptyList(), 5))
    }
}
