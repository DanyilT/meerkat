package com.danyt.meerkat.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalNewsTest {
    private val terminal = LiveTerminal(columns = 40, rows = 6).apply { show("$ ") }
    private val news = TerminalNews(terminal)

    /** The user types [text], and the shell shows it. */
    private fun type(text: String) {
        news.typed(text)
        terminal.show(text)
    }

    /** The user presses Enter, and the cursor goes to the next row. */
    private fun enter() {
        news.typed("\r")
        terminal.show("\r\n")
    }

    @Test
    fun `what is typed is not news, what a command answers is`() {
        type("da")
        assertNull(news.next())
        type("te")
        enter()
        terminal.show("Sunday\r\n$ ")
        assertEquals("Sunday\n$", news.next())
        // Only once.
        assertNull(news.next())
        type("ls")
        assertNull(news.next())
    }

    @Test
    fun `an answer that comes line by line is heard line by line`() {
        type("ping 192.168.1.1")
        enter()
        assertNull(news.next())
        // Each of them stands where the cursor was, and leaves it on the next row.
        repeat(3) {
            terminal.show("reply $it\r\n")
            assertEquals("reply $it", news.next())
        }
        terminal.show("$ ")
        assertEquals("$", news.next())
    }

    @Test
    fun `an answer after a while is heard, too`() {
        type("sleep 1; echo hello")
        enter()
        assertNull(news.next())
        terminal.show("hello\r\n$ ")
        assertEquals("hello\n$", news.next())
    }

    @Test
    fun `a question on the row of the cursor is heard, but not its answer`() {
        enter()
        terminal.show("login: ")
        assertEquals("login:", news.next())
        type("admin")
        assertNull(news.next())
        enter()
        terminal.show("Password: ")
        assertEquals("Password:", news.next())
        // What is typed now is not shown, and Enter leads to the next row.
        news.typed("secret")
        enter()
        terminal.show("Welcome\r\n$ ")
        assertEquals("Welcome\n$", news.next())
    }

    @Test
    fun `how far something is says it once, when it goes on`() {
        type("scan")
        enter()
        terminal.show("10 of 254")
        assertEquals("10 of 254", news.next())
        listOf(20, 30, 40).forEach {
            terminal.show("\r$it of 254")
            assertNull(news.next())
        }
        // A device takes that row, and the progress goes on in the next one.
        terminal.show("\r\u001b[K192.168.1.1  router.lan\r\n50 of 254")
        assertEquals("192.168.1.1  router.lan\n50 of 254", news.next())
        terminal.show("\r60 of 254")
        assertNull(news.next())
        terminal.show("\r\u001b[K2 devices found.\r\n$ ")
        assertEquals("2 devices found.\n$", news.next())
    }

    @Test
    fun `of much output the end is heard`() {
        type("help")
        enter()
        repeat(30) { terminal.show("line $it\r\n") }
        val text = news.next()!!.lines()
        assertEquals("line 29", text.last())
        assertEquals("line 19", text.first())
        terminal.show("line 30\r\n")
        assertEquals("line 30", news.next())
    }

    @Test
    fun `what Tab leads to is heard`() {
        type("pi")
        assertNull(news.next())
        news.typed("\t")
        terminal.show("ng ")
        assertEquals("ng", news.next())
        // Where there is more than one way to go on, they are listed, and the line is there again below them.
        news.typed("\t")
        terminal.show("\r\nrouter.lan  nas.lan\r\n$ ping ")
        assertEquals("router.lan  nas.lan\n$ ping", news.next())
    }

    @Test
    fun `a slip of the finger does not get in the way`() {
        type("pix")
        assertNull(news.next())
        type("\b \b")
        assertNull(news.next())
        news.typed("\t")
        terminal.show("ng ")
        assertEquals("ng", news.next())
    }

    @Test
    fun `typed text that takes more than one row is not news`() {
        type("x".repeat(100))
        assertNull(news.next())
        type("y")
        assertNull(news.next())
        enter()
        terminal.show("done\r\n$ ")
        assertEquals("done\n$", news.next())
        // The same in one go.
        type("z".repeat(100))
        enter()
        terminal.show("done again\r\n$ ")
        assertEquals("done again\n$", news.next())
    }

    @Test
    fun `pasted text is not news, unless it was run`() {
        // A program that takes it as a whole shows its lines, and waits.
        news.typed("\u001b[200~BEGIN KEY\rsecret\rEND KEY\u001b[201~")
        terminal.show("BEGIN KEY\r\nsecret\r\nEND KEY")
        assertNull(news.next())
        news.typed("\u001b[200~date\u001b[201~\r")
        terminal.show("date\r\nSunday\r\n$ ")
        assertEquals("Sunday\n$", news.next())
    }

    @Test
    fun `another size is no news`() {
        repeat(5) { terminal.show("\r\nline $it") }
        assertEquals("line 0\nline 1\nline 2\nline 3\nline 4", news.next())
        listOf(12, 4, 20, 6).forEach {
            terminal.resize(40, it)
            assertNull("$it rows", news.next())
        }
        terminal.show("\r\nline 5")
        assertEquals("line 5", news.next())
    }

    @Test
    fun `a screen that is cleared starts anew`() {
        terminal.show("\r\none\r\ntwo\r\n$ ")
        news.next()
        // Everything erased, and the cursor in the first row.
        terminal.show("\u001b[H\u001b[2J$ ")
        assertNull(news.next())
        terminal.show("\r\nthree\r\n$ ")
        assertEquals("three\n$", news.next())
    }

    @Test
    fun `nothing of a full-screen program`() {
        terminal.show("\u001b[?1049h\r\nmenu\r\nitem\r\n")
        assertNull(news.next())
        // Back to the lines from before, with what came after them.
        terminal.show("\u001b[?1049l")
        assertNull(news.next())
        terminal.show("\r\nbye")
        assertEquals("bye", news.next())
    }

    @Test
    fun `while the cursor is hidden it waits`() {
        terminal.show("\u001b[?25l\r\nworking")
        assertNull(news.next())
        terminal.show("\r\ndone\u001b[?25h")
        assertEquals("working\ndone", news.next())
    }

    @Test
    fun `very long lines are cut at the start`() {
        val wide = LiveTerminal(columns = 500, rows = 24)
        val heard = TerminalNews(wide)
        repeat(3) { wide.show("\r\n" + "$it".repeat(480)) }
        val text = heard.next()!!
        assertEquals(800, text.length)
        assertEquals('2', text.last())
    }
}
