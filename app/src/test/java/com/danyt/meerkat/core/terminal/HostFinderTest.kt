package com.danyt.meerkat.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HostFinderTest {
    private val finder = HostFinder()

    private fun terminal(text: String, columns: Int = 40, rows: Int = 8) =
        LiveTerminal(columns, rows).apply { show(text.replace("\n", "\r\n")) }

    private fun LiveTerminal.hosts(number: Long) = finder.find(TerminalText.around(this, number)).map { it.text }

    /** What is marked in each row of the screen, with "-" between two of them. */
    private fun LiveTerminal.marked(back: Int = 0, except: LongRange = LongRange.EMPTY): List<String> {
        val frame = frame(back)
        val columns = finder.columnsIn(frame, except, ::line)
        return frame.lines.mapIndexed { at, line -> columns[at].joinToString("-") { line.text(it.first, it.last + 1) } }
            .dropLastWhile { it.isEmpty() }
    }

    @Test
    fun `devices and domains are found in what tools print`() {
        val text = "192.168.1.10  1 ms\n  nas.lan\n  00:00:5E:00:53:10\n  22 80 443\nFrom 10.0.0.1: time=3.5 ms\n" +
            "a.com,b.com (1.1.1.1#53) notes.txt"
        assertEquals(
            listOf("192.168.1.10", "nas.lan", "", "", "10.0.0.1", "a.com-b.com-1.1.1.1"),
            terminal(text).marked(),
        )
    }

    @Test
    fun `a web address is one of them, with the host next to it`() {
        val terminal = terminal("see https://a.com/?b=(1,2). Or a.com!", columns = 60)
        assertEquals(listOf("https://a.com/?b=(1,2", "a.com"), terminal.hosts(0))
    }

    @Test
    fun `a web address needs no blank around it, and has no other one in it`() {
        val text = "URL:https://a.com/x git+https://b.com/?u=c.com. \u8BBF\u95EEhttp://d.com"
        assertEquals(listOf("https://a.com/x", "https://b.com/?u=c.com", "http://d.com"), terminal(text, 90).hosts(0))
    }

    @Test
    fun `a network counts as a whole`() {
        assertEquals(listOf("192.168.1.0/24", "10.0.0.1-20"), terminal("Scanning 192.168.1.0/24, 10.0.0.1-20").hosts(0))
        val text = "inetnum: 192.0.2.0 - 192.0.2.255 at https://a.com"
        assertEquals(listOf("192.0.2.0 - 192.0.2.255", "https://a.com"), terminal(text, columns = 60).hosts(0))
        // Too large for a scan, but both of them are devices.
        assertEquals(listOf("8.0.0.0", "8.255.255.255"), terminal("8.0.0.0 - 8.255.255.255").hosts(0))
    }

    @Test
    fun `what is hidden stays hidden`() {
        assertEquals(listOf("b.com"), terminal("\u001B[8ma.com\u001B[0m b.com").hosts(0))
    }

    @Test
    fun `a row that is longer than the screen counts as a whole`() {
        val terminal = terminal("abcdefghij 192.168.1.1 is up, 10.0.0.1 too$ ", columns = 50)
        // The line with the cursor keeps its rows.
        terminal.resize(15, 8)
        assertEquals(listOf("192.168.1.1", "10.0.0.1"), terminal.hosts(0))
    }

    @Test
    fun `one that runs over the edge is found as a whole, wherever it is cut off`() {
        val terminal = terminal("go to server.example.com now\n\n\n", columns = 10, rows = 2)
        assertEquals(listOf("server.example.com"), terminal.hosts(0))
        // The rows: "go to serv", "er.example", ".com now".
        assertEquals(listOf("serv", "er.example"), terminal.marked(back = 4))
        assertEquals(listOf("er.example", ".com"), terminal.marked(back = 3))
        assertEquals(listOf(".com"), terminal.marked(back = 2))
    }

    @Test
    fun `wide characters take two cells and stay in the text`() {
        val terminal = terminal("\u4F8B\u5B50.com \u4F8B 10.0.0.1")
        assertEquals(listOf("\u4F8B\u5B50.com", "10.0.0.1"), terminal.hosts(0))
        assertEquals(listOf(0..7, 12..19), finder.columnsIn(terminal.frame(), LongRange.EMPTY, terminal::line)[0])
    }

    @Test
    fun `the line with the cursor has none`() {
        val terminal = terminal("a.com\n$ ping a.com")
        assertEquals(listOf("a.com"), terminal.marked(except = typedRows(1, terminal::line)))
        assertEquals(listOf("a.com", "a.com"), terminal.marked())
    }

    @Test
    fun `nor has a long text that it stands behind`() {
        val terminal = terminal("a.com\n" + "b.com ".repeat(200) + "$ ", columns = 10, rows = 125)
        val typed = typedRows(120, terminal::line)
        assertEquals(1L..121L, typed)
        assertEquals(listOf("a.com"), terminal.marked(except = typed))
    }

    @Test
    fun `what was found is kept as long as the rows are the same`() {
        val terminal = terminal("a.com\nb.com")
        terminal.marked()
        val first = finder.find(TerminalText.around(terminal, 0))
        terminal.show("m")
        assertEquals(listOf("a.com"), terminal.marked())
        assertSame(first, finder.find(TerminalText.around(terminal, 0)))
        repeat(1_000) { terminal.show("\r\nhost$it.com") }
        assertEquals("host999.com", terminal.marked().last())
    }
}
