package com.danyt.meerkat.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalSearchTest {
    private fun terminal(text: String, columns: Int = 20, rows: Int = 4) =
        LiveTerminal(columns, rows).apply { show(text.replace("\n", "\r\n")) }

    private fun LiveTerminal.texts(query: String) =
        find(query).places.map { text(it.fromLine, it.fromColumn, it.toLine, it.toColumn) }

    @Test
    fun `it finds all of them, in the history as well, and does not care about capitals`() {
        val terminal = terminal("Error one\nfine\nerror two\n\n\n\nno ERROR")
        assertEquals(listOf("Error", "error", "ERROR"), terminal.texts("error"))
        val places = terminal.find("eRRor").places.map { it.fromLine to it.fromColumn }
        assertEquals(listOf(0L to 0, 2L to 0, 6L to 3), places)
        assertEquals(emptyList<String>(), terminal.texts(""))
        assertEquals(emptyList<String>(), terminal.texts("warning"))
        // Not across two lines.
        assertEquals(emptyList<String>(), terminal.texts("one fine"))
    }

    @Test
    fun `what runs over the edge is one match`() {
        val found = terminal("the address is 192.168.1.10 here", columns = 20).find("192.168.1.10").places.single()
        assertEquals(TerminalSelection(0, 15, 1, 6), found)
        assertEquals(listOf("aa", "aa"), terminal("aaaaa").texts("aa"))
    }

    @Test
    fun `wide characters are found, and what is hidden is not`() {
        val terminal = terminal("x \u4F8B\u5B50 y \u001B[8msecret\u001B[0m")
        assertEquals(TerminalSelection(0, 2, 0, 5), terminal.find("\u4F8B\u5B50").places.single())
        assertEquals(emptyList<String>(), terminal.texts("secret"))
    }

    private fun TerminalSearch.search(terminal: LiveTerminal, query: String) = found(query, terminal.find(query))

    private val TerminalSearch.place get() = "${current + 1}/${matches.size}"

    @Test
    fun `it begins with the newest one, and goes round`() {
        val terminal = terminal("a\nb\na\nb\na")
        val search = TerminalSearch().apply { open() }
        search.search(terminal, "a")
        assertEquals("3/3", search.place)
        search.step(-1)
        assertEquals("2/3", search.place)
        search.step(2)
        assertEquals("1/3", search.place)
        search.search(terminal, "b")
        assertEquals("another word begins anew", "2/2", search.place)
        search.search(terminal, "c")
        assertNull(search.shown)
        search.step(1)
        assertEquals("1/0", search.place)
    }

    @Test
    fun `it stays with a match while more text comes in`() {
        val terminal = terminal("find me\nx\nfind me")
        val search = TerminalSearch().apply { open() }
        search.search(terminal, "find")
        search.step(-1)
        repeat(10) { terminal.show("\r\nfind $it") }
        search.search(terminal, "find")
        assertEquals("1/12", search.place)
    }

    /** As the view does it. */
    private fun TerminalSearch.resize(terminal: LiveTerminal, columns: Int, rows: Int) {
        laidOut(terminal.resize(columns, rows)!!.shift)
    }

    @Test
    fun `it stays with a match when the terminal has another size`() {
        // Each line has one in the same place, and all of them get other numbers.
        val terminal = terminal(List(50) { "ping $it" }.joinToString("\n"))
        val search = TerminalSearch().apply { open() }
        search.search(terminal, "ping")
        search.step(-20)
        fun line() = search.shown!!.let { terminal.text(it.fromLine, 0, it.fromLine, 9) }
        assertEquals("30/50" to "ping 29", search.place to line())
        val visit = search.visit
        search.resize(terminal, columns = 20, rows = 20)
        assertEquals("at once", "30/50" to "ping 29", search.place to line())
        assertEquals("nobody has asked for another one", visit, search.visit)
        assertEquals(true, search.marksIn(search.shown!!.fromLine).single().isShown)
        search.search(terminal, "ping")
        assertEquals("30/50" to "ping 29", search.place to line())
        // Rows are broken in other places.
        search.resize(terminal, columns = 6, rows = 4)
        search.resize(terminal, columns = 6, rows = 6)
        assertEquals(emptyList<SearchMark>(), search.marksIn(search.shown!!.fromLine))
        search.search(terminal, "ping")
        val first = search.shown!!.fromLine
        assertEquals("30/50" to "ping 29", search.place to terminal.text(first, 0, first + 1, 5))
    }

    @Test
    fun `of very many it has the newest ones`() {
        val terminal = terminal(List(200) { "e".repeat(40) }.joinToString("\n"), columns = 40)
        val found = terminal.find("e")
        assertEquals(5_000 to true, found.places.size to found.isCut)
        assertEquals(TerminalSelection(199, 39, 199, 39), found.places.last())
        assertEquals(TerminalSelection(75, 0, 75, 0), found.places.first())
        assertEquals(false, terminal("e").find("e").isCut)
    }

    @Test
    fun `one emoji is not like the other`() {
        val terminal = terminal("\uD83D\uDE80 \uD83D\uDE00 \u4F8B\uD83D\uDE80")
        assertEquals(listOf(0 to 1, 8 to 9), terminal.find("\uD83D\uDE80").places.map { it.fromColumn to it.toColumn })
        // A joined one, of which the terminal shows the parts, and one with a sign for its looks on one side only.
        assertEquals(1, terminal("\uD83D\uDC68\u200D\uD83D\uDCBB").find("\uD83D\uDC68\u200D\uD83D\uDCBB").places.size)
        assertEquals(1, terminal("\uD83D\uDE80").find("\uD83D\uDE80\uFE0F").places.size)
    }

    @Test
    fun `each line knows what of it was found`() {
        val terminal = terminal("the address is 192.168.1.10 here")
        val search = TerminalSearch().apply { open() }
        search.search(terminal, "192.168.1.10")
        assertEquals(15..Int.MAX_VALUE, search.marksIn(0).single().columns)
        assertEquals(0..6, search.marksIn(1).single().columns)
        assertEquals(true, search.marksIn(1).single().isShown)
        assertEquals(emptyList<SearchMark>(), search.marksIn(2))
        search.close()
        assertEquals("nothing once it is closed", emptyList<SearchMark>(), search.marksIn(0))
    }
}
