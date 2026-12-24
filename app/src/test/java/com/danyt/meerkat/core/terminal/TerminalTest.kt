package com.danyt.meerkat.core.terminal

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalTest {
    private val answers = StringBuilder()

    private fun terminal(columns: Int = 10, rows: Int = 4, history: Int = 100) =
        Terminal(columns, rows, history) { answers.append(it) }

    private fun Terminal.feed(text: String) = apply { receive(text.encodeToByteArray()) }

    /** The screen's lines, without the history. */
    private fun Terminal.screen(): List<String> = List(rows) { line(historySize + it).text() }

    private fun Terminal.history(): List<String> = List(historySize) { line(it).text() }

    private fun Terminal.cursor() = cursorColumn to cursorRow

    // Text and lines.

    @Test
    fun `text, new lines, and the cursor`() {
        val terminal = terminal().feed("one\r\ntwo\r\n  3")
        assertEquals(listOf("one", "two", "  3", ""), terminal.screen())
        assertEquals(3 to 2, terminal.cursor())
        // A line feed alone goes down without going back; a carriage return alone goes back without going down.
        terminal.feed("\nx\ry")
        assertEquals("y  x", terminal.screen()[3])
    }

    @Test
    fun `long text wraps, and the wrap waits for the next character`() {
        val terminal = terminal(columns = 5).feed("abcde")
        assertEquals(4 to 0, terminal.cursor())
        // A new line right after a full line does not leave an empty one.
        assertEquals(listOf("abcde", "f"), terminal.feed("\r\nf").screen().take(2))
        assertFalse(terminal.line(1).continues)
        terminal.feed("ghijk")
        assertEquals(listOf("abcde", "fghij", "k"), terminal.screen().take(3))
        assertTrue(terminal.line(2).continues)
    }

    @Test
    fun `without auto wrap the last cell is overwritten`() {
        assertEquals(listOf("abcdz", ""), terminal(columns = 5).feed("\u001B[?7labcdefz").screen().take(2))
    }

    @Test
    fun `lines that scroll off are kept, up to the limit`() {
        val terminal = terminal(rows = 2, history = 3).feed((1..7).joinToString("\r\n"))
        assertEquals(listOf("6", "7"), terminal.screen())
        assertEquals(listOf("3", "4", "5"), terminal.history())
        assertEquals(5L, terminal.scrolledOff)
        // The way "clear" empties everything.
        terminal.feed("\u001B[H\u001B[2J\u001B[3J")
        assertEquals(0, terminal.historySize)
        assertEquals(listOf("", ""), terminal.screen())
    }

    @Test
    fun `text split anywhere arrives whole`() {
        val text = "é漢🙂\u001B[1;31mx\u001B[0m\u001B(0q\u001B(Bend"
        val whole = terminal(columns = 20).feed(text)
        val split = terminal(columns = 20)
        text.encodeToByteArray().forEach { split.receive(byteArrayOf(it)) }
        assertEquals("é漢🙂x─end", whole.screen()[0])
        assertEquals(whole.screen(), split.screen())
        assertEquals(TerminalColor.palette(1), split.line(0).style(5).foreground)
        assertTrue(split.line(0).style(5).bold)
    }

    @Test
    fun `bytes that are not UTF-8 become replacement characters and nothing is lost`() {
        val terminal = terminal(columns = 20)
        // Latin-1 "é" before a letter, a stray continuation byte, an overlong slash, half a character, and an end.
        terminal.receive(byteArrayOf(0xE9.toByte(), 'a'.code.toByte(), 0x80.toByte(), 'b'.code.toByte()))
        terminal.receive(byteArrayOf(0xC0.toByte(), 0xAF.toByte(), 0xE6.toByte(), 0xBC.toByte(), 'c'.code.toByte()))
        assertEquals("�a�b���c", terminal.screen()[0])
    }

    // Wide characters and marks.

    @Test
    fun `wide characters take two cells and wrap whole`() {
        val terminal = terminal(columns = 5).feed("ab漢字")
        assertEquals(listOf("ab漢", "字"), terminal.screen().take(2))
        assertEquals(TerminalLine.WIDE_REST, terminal.line(0).code(3))
        // Joined again when copied or saved, without the cell that was left free.
        assertEquals(listOf("ab漢字"), terminal.feed("").transcript())
    }

    @Test
    fun `writing over half of a wide character blanks the other half`() {
        assertEquals("a x", terminal().feed("a漢\u001B[3Gx").screen()[0])
        assertEquals("ax", terminal().feed("a漢\u001B[2Gx").screen()[0])
        assertEquals("a 字", terminal().feed("a漢字\u001B[2G\u001B[X").screen()[0].replace("  ", " "))
    }

    @Test
    fun `accents join the character before them, a few at most`() {
        val terminal = terminal().feed("éa")
        assertEquals("éa", terminal.screen()[0])
        assertEquals(2 to 0, terminal.cursor())
        terminal.feed("\r" + "o" + "̈".repeat(500))
        assertTrue(terminal.screen()[0].length < 20)
        // A mark with nothing before it is dropped.
        assertEquals("x", terminal().feed("́x").screen()[0])
    }

    @Test
    fun `marks that turn the reading direction are left out`() {
        assertEquals("abc", terminal().feed("a‮b⁦c​").screen()[0])
    }

    // Moving and erasing.

    @Test
    fun `cursor movement stays on the screen`() {
        val terminal = terminal().feed("\u001B[3;5Hx")
        assertEquals(5 to 2, terminal.cursor())
        assertEquals(0 to 0, terminal.feed("\u001B[99A\u001B[99D").cursor())
        assertEquals(9 to 3, terminal.feed("\u001B[99B\u001B[99C").cursor())
        assertEquals(9 to 3, terminal.feed("\u001B[99;99H").cursor())
        assertEquals(0 to 1, terminal.feed("\u001B[2F").cursor())
    }

    @Test
    fun `erasing parts of a line and of the screen`() {
        fun full() = terminal(columns = 5, rows = 3).feed("aaaaa\r\nbbbbb\r\nccccc\u001B[2;3H")
        assertEquals(listOf("aaaaa", "bb", ""), full().feed("\u001B[J").screen())
        assertEquals(listOf("", "   bb", "ccccc"), full().feed("\u001B[1J").screen())
        assertEquals(listOf("aaaaa", "bb", "ccccc"), full().feed("\u001B[K").screen())
        assertEquals(listOf("aaaaa", "   bb", "ccccc"), full().feed("\u001B[1K").screen())
        assertEquals(listOf("aaaaa", "", "ccccc"), full().feed("\u001B[2K").screen())
        assertEquals(listOf("aaaaa", "bb bb", "ccccc"), full().feed("\u001B[X").screen())
    }

    @Test
    fun `erased cells take the background colour`() {
        val terminal = terminal(columns = 4).feed("\u001B[1;44m\u001B[2K")
        assertEquals(TerminalColor.palette(4), terminal.line(0).style(3).background)
        assertFalse(terminal.line(0).style(3).bold)
    }

    @Test
    fun `inserting and deleting characters and lines`() {
        assertEquals("ab  cdef", terminal().feed("abcdef\u001B[3G\u001B[2@").screen()[0])
        assertEquals("abef", terminal().feed("abcdef\u001B[3G\u001B[2P").screen()[0])
        val lines = terminal().feed("1\r\n2\r\n3\r\n4\u001B[2H")
        assertEquals(listOf("1", "", "2", "3"), lines.feed("\u001B[L").screen())
        assertEquals(listOf("1", "2", "3", ""), lines.feed("\u001B[M").screen())
        assertEquals("abXc", terminal().feed("abc\u001B[3G\u001B[4hX\u001B[4l").screen()[0])
    }

    @Test
    fun `a scrolling region scrolls alone`() {
        val terminal = terminal().feed("1\r\n2\r\n3\r\n4\u001B[2;3r\u001B[3;1H\nnew")
        assertEquals(listOf("1", "3", "new", "4"), terminal.screen())
        assertEquals(0, terminal.historySize)
        // Reverse index at the top of the region scrolls the other way.
        assertEquals(listOf("1", "", "3", "4"), terminal.feed("\u001B[2;1H\u001BM").screen())
    }

    @Test
    fun `moving by rows leaves the region, going down does not`() {
        val region = "\u001B[1;2r\u001B[1;1H"
        assertEquals(0 to 1, terminal().feed("$region\u001B[3B").cursor())
        assertEquals(0 to 3, terminal().feed("$region\u001B[3e").cursor())
        assertEquals(0 to 1, terminal().feed("$region\u001B[?6h\u001B[3e").cursor())
    }

    @Test
    fun `origin mode counts rows from the region's top`() {
        val terminal = terminal().feed("\u001B[2;3r\u001B[?6h\u001B[1;1Ha\u001B[9;1Hb\u001B[6n")
        assertEquals(listOf("", "a", "b", ""), terminal.screen())
        assertEquals("\u001B[2;2R", answers.toString())
    }

    @Test
    fun `tabs`() {
        val terminal = terminal(columns = 20)
        assertEquals(8 to 0, terminal.feed("\t").cursor())
        assertEquals(19 to 0, terminal.feed("\t\t\t").cursor())
        assertEquals(8 to 0, terminal.feed("\u001B[2Z").cursor())
        assertEquals(3 to 0, terminal.feed("\u001B[3g\r\u001B[3C\u001BH\r\t").cursor())
    }

    @Test
    fun `saved cursor brings back place, look, and character set`() {
        val terminal = terminal().feed("\u001B[31m\u001B(0\u001B[2;3H\u001B7\u001B[0m\u001B(B\u001B[Hx\u001B8q")
        assertEquals("  ─", terminal.screen()[1])
        assertEquals(TerminalColor.palette(1), terminal.line(1).style(2).foreground)
    }

    // The second screen.

    @Test
    fun `a full-screen program leaves the text as it was`() {
        val terminal = terminal().feed("shell\r\n$ vi\r\n")
        terminal.feed("\u001B[?1049h\u001B[Heditor\u001B[4;1H~")
        assertTrue(terminal.isAlternate)
        assertEquals(listOf("editor", "", "", "~"), terminal.screen())
        terminal.feed("\u001B[?1049l$")
        assertFalse(terminal.isAlternate)
        assertEquals(listOf("shell", "$ vi", "$", ""), terminal.screen())
        assertEquals(listOf("shell", "$ vi", "$"), terminal.transcript())
    }

    // Colours.

    @Test
    fun `colours in every spelling`() {
        fun foreground(codes: String) = terminal().feed("\u001B[${codes}mx").line(0).style(0).foreground
        assertEquals(TerminalColor.palette(2), foreground("32"))
        assertEquals(TerminalColor.palette(10), foreground("92"))
        assertEquals(TerminalColor.palette(208), foreground("38;5;208"))
        assertEquals(TerminalColor.palette(208), foreground("38:5:208"))
        assertEquals(TerminalColor.exact(1, 2, 3), foreground("38;2;1;2;3"))
        assertEquals(TerminalColor.exact(1, 2, 3), foreground("38:2::1:2:3"))
        assertEquals(TerminalColor.exact(1, 2, 3), foreground("38:2:1:2:3"))
        assertEquals(TerminalColor.DEFAULT, foreground("31;39"))
        // What follows a colour still counts; an unfinished colour does nothing.
        assertTrue(terminal().feed("\u001B[38;5;208;1mx").line(0).style(0).bold)
        assertEquals(TerminalColor.DEFAULT, foreground("38;5"))
        // The colour of an underline is read past, not mistaken for other codes.
        assertEquals(CellStyle.Plain, terminal().feed("\u001B[58;5;1mx\u001B[58:2::1:2:3m").line(0).style(0))
    }

    @Test
    fun `attributes switch on and off`() {
        val style = terminal().feed("\u001B[1;2;3;4;7;8;9mx").line(0).style(0)
        assertTrue(style.bold && style.faint && style.italic && style.underline)
        assertTrue(style.inverse && style.hidden && style.strike)
        assertEquals(CellStyle.Plain, terminal().feed("\u001B[1;2;3;4;7;8;9;22;23;24;27;28;29mx").line(0).style(0))
        assertFalse(terminal().feed("\u001B[4m\u001B[4:0mx").line(0).style(0).underline)
        assertTrue(terminal().feed("\u001B[4:3mx").line(0).style(0).underline)
    }

    // What the other side may and may not learn or do.

    @Test
    fun `cursor position and device questions are answered`() {
        terminal().feed("\u001B[2;3H\u001B[6n\u001B[5n\u001B[c\u001B[>c")
        assertEquals("\u001B[2;3R\u001B[0n\u001B[?1;2c\u001B[>0;0;0c", answers.toString())
    }

    @Test
    fun `clipboard, title, and colour requests are dropped without an answer`() {
        val terminal = terminal(columns = 20)
        terminal.feed("a\u001B]52;c;aGVsbG8=\u0007b\u001B]0;title\u001B\\c\u001B]11;?\u001B\\d\u001B[21t\u001B[18t")
        terminal.feed("\u001BP+q544e\u001B\\e\u001B_secret\u001B\\f\u001B[>4;2mg")
        assertEquals("abcdefg", terminal.screen()[0])
        assertEquals(CellStyle.Plain, terminal.line(0).style(6))
        assertEquals("", answers.toString())
    }

    @Test
    fun `huge counts do not take long`() {
        val terminal = terminal()
        val started = System.nanoTime()
        val huge = "x\u001B[999999999b\u001B[99999999L\u001B[99999999M\u001B[99999999S\u001B[9999999T"
        repeat(200) { terminal.feed(huge) }
        // Repeating a character stops at a screen full of them.
        val repeated = terminal(columns = 10, rows = 4).feed("x\u001B[9999b")
        assertEquals(41, repeated.transcript().single().length)
        assertTrue(System.nanoTime() - started < 5_000_000_000)
        assertEquals(10, terminal.columns)
    }

    @Test
    fun `a full reset leaves nothing behind`() {
        val terminal = terminal(rows = 2)
            .feed("1\r\n2\r\n3\u001B[31m\u001B(0\u001B[?1049h\u001B[?25l\u001B[?1h\u001Bcq")
        assertEquals(listOf("q", ""), terminal.screen())
        assertEquals(0, terminal.historySize)
        assertEquals(CellStyle.Plain, terminal.line(0).style(0))
        assertTrue(terminal.cursorVisible)
        assertFalse(terminal.applicationCursorKeys)
    }

    // Changing the size.

    @Test
    fun `a narrower and wider screen lays wrapped text out anew`() {
        val terminal = terminal(columns = 10, rows = 4).feed("abcdefghijklmno\r\nxy")
        assertEquals(listOf("abcdefghij", "klmno", "xy", ""), terminal.screen())
        terminal.resize(5, 4)
        assertEquals(listOf("abcde", "fghij", "klmno", "xy"), terminal.screen())
        assertEquals(2 to 3, terminal.cursor())
        terminal.resize(20, 4)
        assertEquals(listOf("abcdefghijklmno", "xy", "", ""), terminal.screen())
        assertEquals(2 to 1, terminal.cursor())
    }

    @Test
    fun `the keyboard opening and closing brings the same lines back`() {
        val terminal = terminal(rows = 6).feed((1..9).joinToString("\r\n"))
        val before = terminal.screen()
        terminal.resize(10, 3)
        assertEquals(listOf("7", "8", "9"), terminal.screen())
        assertEquals(1 to 2, terminal.cursor())
        terminal.resize(10, 6)
        assertEquals(before, terminal.screen())
        assertEquals(1 to 5, terminal.cursor())
    }

    @Test
    fun `a full screen with the cursor at the top survives the keyboard`() {
        val menu = (1..6).map { "line $it" }
        val terminal = terminal(rows = 6).feed(menu.joinToString("\r\n") + "\u001B[2;1H")
        terminal.resize(10, 3)
        // Nothing moves, as the cursor is still in view. What does not fit waits below.
        assertEquals(menu.take(3), terminal.screen())
        assertEquals(0 to 1, terminal.cursor())
        assertEquals(menu, terminal.transcript())
        terminal.resize(10, 5)
        terminal.resize(10, 6)
        assertEquals(menu, terminal.screen())
        assertEquals(0 to 1, terminal.cursor())
        assertEquals(0, terminal.historySize)
        // With the cursor lower down, the screen moves just as far as it needs.
        terminal.feed("\u001B[5;1H").resize(10, 3)
        assertEquals(menu.subList(2, 5), terminal.screen())
        terminal.resize(10, 6)
        assertEquals(menu, terminal.screen())
    }

    @Test
    fun `text below a shorter screen is gone once the screen is cleared or moves on`() {
        val menu = (1..6).joinToString("\r\n") + "\u001B[1;1H"
        for (change in listOf("\u001B[2J", "\u001B[J", "\u001B[3;1H\nnew", "\u001B[L", "\u001B[M", "\u001Bc")) {
            val terminal = terminal(rows = 6).feed(menu)
            terminal.resize(10, 3)
            terminal.feed(change).resize(10, 6)
            assertFalse(change, terminal.transcript().any { it in listOf("4", "5", "6") })
        }
        // Clearing a line, or the part above, leaves it.
        val terminal = terminal(rows = 6).feed(menu)
        terminal.resize(10, 3)
        terminal.feed("\u001B[K\u001B[1J").resize(10, 6)
        assertEquals(listOf("", "2", "3", "4", "5", "6"), terminal.screen())
    }

    @Test
    fun `a full-screen program does not find the rest of the one before`() {
        val terminal = terminal(rows = 6).feed("\u001B[?1049h" + (1..6).joinToString("\r\n") { "old $it" } + "\u001B[H")
        terminal.resize(10, 3)
        terminal.feed("\u001B[?1049l\u001B[?1049hnew").resize(10, 6)
        assertEquals(listOf("new", "", "", "", "", ""), terminal.screen())
    }

    @Test
    fun `text made on this side does not mix with a half-received sequence`() {
        val terminal = terminal(columns = 20)
        // Half a colour change, and half of "é".
        terminal.feed("\u001B[3").show("typed")
        terminal.feed("1mred ")
        terminal.receive(byteArrayOf(0xC3.toByte()))
        terminal.show("!")
        terminal.receive(byteArrayOf(0xA9.toByte()))
        assertEquals("typedred !é", terminal.screen()[0])
        assertEquals(TerminalColor.palette(1), terminal.line(0).style(6).foreground)
    }

    @Test
    fun `this side can have line feeds return whatever the other side sets`() {
        val terminal = terminal()
        terminal.newLinesReturn = true
        assertEquals(listOf("ab", "c", "d"), terminal.feed("ab\nc\u001Bcab\nc\u001B[!p\nd").transcript())
        terminal.newLinesReturn = false
        assertEquals(" e", terminal.feed("\ne").screen()[3])
    }

    @Test
    fun `text at the top stays there while it fits`() {
        val terminal = terminal(rows = 6).feed("old\r\nold\r\n".repeat(5) + "\u001B[H\u001B[2J$ ")
        assertEquals("$", terminal.screen()[0])
        terminal.resize(10, 3)
        assertEquals("$", terminal.screen()[0])
        terminal.resize(10, 8)
        assertEquals("$", terminal.screen()[0])
        assertEquals(2 to 0, terminal.cursor())
    }

    @Test
    fun `wide characters survive a new layout`() {
        val terminal = terminal(columns = 6, rows = 5).feed("漢字漢字x")
        assertEquals(listOf("漢字漢", "字x"), terminal.screen().take(2))
        terminal.resize(5, 5, redrawn = false)
        // Two fit with a cell to spare; the next two and the "x" fill the line below.
        assertEquals(listOf("漢字", "漢字x", ""), terminal.screen().take(3))
        terminal.resize(12, 5, redrawn = false)
        assertEquals(listOf("漢字漢字x", ""), terminal.screen().take(2))
        assertEquals(9 to 0, terminal.cursor())
    }

    @Test
    fun `the cursor stays on its character in a new layout`() {
        // On "f", in the middle of the line.
        val terminal = terminal(columns = 10, rows = 4).feed("abcdefghij\u001B[6G")
        terminal.resize(5, 4, redrawn = false)
        assertEquals(0 to 1, terminal.cursor())
        assertEquals(listOf("abcde", "fghij"), terminal.screen().take(2))
        terminal.resize(10, 4, redrawn = false)
        assertEquals(5 to 0, terminal.cursor())
    }

    @Test
    fun `a line being typed keeps its rows while the shell draws it again`() {
        val terminal = terminal(columns = 20, rows = 6).feed("done\r\n$ echo one two three four")
        assertEquals(listOf("done", "$ echo one two three", " four"), terminal.screen().take(3))
        terminal.resize(12, 6)
        assertEquals(listOf("done", "$ echo one t", " four"), terminal.screen().take(3).map { it.take(12) })
        // What bash does: empty its last row, go up as many rows as it had, and draw the line for the new width.
        terminal.feed("\r\u001B[K\u001B[A$ echo one two three four")
        assertEquals(listOf("done", "$ echo one t", "wo three fou", "r", ""), terminal.screen().take(5))
        // The same in the other direction, with one row more than it needs now.
        terminal.resize(30, 6)
        terminal.feed("\r\u001B[K\u001B[A\r\u001B[K\u001B[A$ echo one two three four")
        assertEquals(listOf("done", "$ echo one two three four", "", ""), terminal.screen().take(4))
        assertEquals(listOf("done", "$ echo one two three four"), terminal.transcript())
    }

    @Test
    fun `text out of sight comes back when nothing was written over it`() {
        val terminal = terminal(columns = 20, rows = 4).feed("first line\r\n{\"key\": \"a value\"}$ ")
        val before = terminal.screen()
        terminal.resize(8, 4)
        assertEquals("{\"key\": ", terminal.screen()[2].take(8))
        assertEquals(listOf("first line", "{\"key\": \"a value\"}$"), terminal.transcript())
        terminal.resize(20, 4)
        assertEquals(before, terminal.screen())
        // Written over, the rest is gone too.
        terminal.resize(8, 4)
        terminal.feed("\rnew")
        terminal.resize(20, 4)
        assertEquals("new", terminal.screen().last { it.isNotEmpty() }.take(3))
    }

    @Test
    fun `a line put together on this side is laid out anew like the rest`() {
        val terminal = terminal(columns = 20, rows = 4).feed("a long line typed here")
        terminal.resize(8, 4, redrawn = false)
        assertEquals(listOf("a long l", "ine type", "d here"), terminal.screen().take(3))
        assertEquals("a long line typed here!", terminal.feed("!").transcript().single())
    }

    @Test
    fun `no text is lost and the cursor stays in place, whatever the sizes`() {
        val random = Random(5)
        val pieces = listOf("a", "bc", " ", "\t", "名", "가나", "é", "e\u0301", "\r\n", "word ", "\u001B[44m \u001B[m")
        repeat(400) { round ->
            val terminal = terminal(columns = random.nextInt(2, 30), rows = random.nextInt(1, 12), history = 5_000)
            // The end is marked, or spaces there would not count.
            val text = terminal.feed(List(random.nextInt(1, 60)) { pieces.random(random) }.joinToString("") + "|")
                .transcript()
            val redrawn = round % 2 == 0
            repeat(5) {
                terminal.resize(random.nextInt(2, 40), random.nextInt(1, 15), redrawn)
                assertEquals("round $round", text, terminal.transcript())
            }
            // A line that keeps its rows can have the cursor's old place out of sight.
            if (redrawn) return@repeat
            assertEquals("round $round", text.dropLast(1) + (text.last() + "."), terminal.feed(".").transcript())
        }
    }

    @Test
    fun `lines are no longer joined once the text between them is gone`() {
        fun wrapped() = terminal(columns = 5, rows = 4).feed("abcdefgh")
        assertEquals(listOf("abcdefgh"), wrapped().transcript())
        // To the end of the first line, whichever way it was emptied.
        for (erase in listOf("\u001B[K", "\u001B[9X", "\u001B[P")) {
            val lines = wrapped().feed("\u001B[1;3H$erase").transcript()
            assertEquals(erase, "fgh", lines.last())
        }
        // Not when something in the middle was.
        assertEquals(listOf("a  defgh"), wrapped().feed("\u001B[1;2H\u001B[2X").transcript())
        // Lines that came to stand below another one.
        assertEquals(listOf("abcde", "", "fgh"), wrapped().feed("\u001B[2H\u001B[L").transcript())
        val deleted = terminal(columns = 5, rows = 4).feed("x\r\nabcdefgh\u001B[2H\u001B[M")
        assertEquals(listOf("x", "fgh"), deleted.transcript())
        val scrolled = terminal(columns = 5, rows = 4).feed("abcdefghijklm\u001B[1;2r\u001B[S")
        assertEquals(listOf("fghij", "", "klm"), scrolled.transcript())
    }

    @Test
    fun `leaving an editor after the keyboard closed puts the cursor back on its line`() {
        val terminal = terminal(rows = 6).feed((1..9).joinToString("\r\n") + "\r\n$ ")
        terminal.resize(10, 3)
        terminal.feed("\u001B[?1049h\u001B[Hfile")
        terminal.resize(10, 6)
        terminal.feed("\u001B[?1049l")
        assertEquals(listOf("5", "6", "7", "8", "9", "$"), terminal.screen())
        assertEquals(2 to 5, terminal.cursor())
    }

    @Test
    fun `a tiny screen does not break anything`() {
        val terminal = terminal(columns = 1, rows = 0)
        assertEquals(2, terminal.columns)
        assertEquals(1, terminal.rows)
        terminal.feed("漢字abc\u001B[5;5H\u001B[2Jx\u001B[L\u001B[M\u001B[@\u001B[P\t\u001B[Z")
        terminal.resize(3, 2)
        terminal.feed("ok")
        assertNull(terminal.line(0).marks(0))
    }
}
