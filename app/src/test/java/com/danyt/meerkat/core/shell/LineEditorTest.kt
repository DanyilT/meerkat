package com.danyt.meerkat.core.shell

import com.danyt.meerkat.core.terminal.LiveTerminal
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineEditorTest {
    private val history = mutableListOf<String>()
    private val editor = LineEditor { history }
    private val terminal = LiveTerminal(20, 8)
    private val size = ScreenSize(20, 8)

    private fun begin(prompt: String = "$ ") = terminal.show(editor.begin(prompt, size))

    private fun type(keys: String): EditorEvent? = editor.type(keys, size).also { terminal.show(it.output) }.event

    private fun shown() = terminal.transcript()

    @Test
    fun `what is typed is shown, and entered`() {
        begin()
        assertNull(type("ping nas"))
        assertEquals(listOf("$ ping nas"), shown())
        assertEquals(EditorEvent.Entered("ping nas"), type("\r"))
        assertTrue(terminal.atRowStart)
    }

    @Test
    fun `keys after Enter are left for the next line`() {
        begin()
        val typed = editor.type("one\rtwo", size)
        assertEquals(EditorEvent.Entered("one"), typed.event)
        assertEquals("two", typed.rest)
    }

    @Test
    fun `the cursor moves and text is put in and taken out there`() {
        begin()
        type("ping nas$LEFT$LEFT${LEFT}my")
        assertEquals("ping mynas", editor.text)
        type("$HOME${RIGHT}$BACKSPACE")
        assertEquals("ing mynas", editor.text)
        type("$DELETE$END!")
        assertEquals("ng mynas!", editor.text)
        type("${CTRL_LEFT}x")
        assertEquals("ng xmynas!", editor.text)
    }

    @Test
    fun `words and ends of the line can be cut and put back`() {
        begin()
        type("one two three")
        type("$CTRL_W")
        assertEquals("one two ", editor.text)
        type("$CTRL_A$CTRL_K")
        assertEquals("", editor.text)
        type("$CTRL_Y$CTRL_Y")
        assertEquals("one two one two ", editor.text)
        type("$CTRL_U")
        assertEquals("", editor.text)
    }

    @Test
    fun `arrows go through the lines before, and back to what was typed`() {
        history += listOf("first", "second")
        begin()
        type("draft")
        type(UP)
        assertEquals("second", editor.text)
        type("$UP$UP")
        assertEquals("first", editor.text)
        type("$DOWN$DOWN")
        assertEquals("draft", editor.text)
    }

    @Test
    fun `Ctrl+R finds an earlier line`() {
        history += listOf("ping nas", "dig a", "ping router", "dig b")
        begin()
        type("${CTRL_R}pin")
        assertEquals("ping router", editor.text)
        assertTrue(shown().toString(), shown().single().startsWith("(pin)?"))
        type("$CTRL_R")
        assertEquals("ping nas", editor.text)
        type("$CTRL_R")
        assertEquals("there is no other", "ping nas", editor.text)
        assertEquals(EditorEvent.Entered("ping nas"), type("\r"))
    }

    @Test
    fun `a search that was given up leaves the line as it was`() {
        history += "ping nas"
        begin()
        type("abc${CTRL_R}ping")
        type("$CTRL_C")
        assertEquals("abc", editor.text)
        assertEquals(listOf("$ abc"), shown())
    }

    @Test
    fun `pasted lines stay together until Enter is pressed`() {
        begin()
        assertNull(type("\u001B[200~one\r\ntwo\tx\u001B[31m\u001B[201~"))
        assertEquals("one\ntwo x[31m", editor.text)
        assertEquals(EditorEvent.Entered("one\ntwo x[31m"), type("\r"))
    }

    @Test
    fun `Ctrl+C drops the line, and Ctrl+D ends an empty one`() {
        begin()
        assertEquals(EditorEvent.Interrupted, type("abc$CTRL_C"))
        assertEquals("$ abc^C", shown().first())
        begin()
        assertEquals(EditorEvent.Ended, type("$CTRL_D"))
        begin()
        type("ab$HOME$CTRL_D")
        assertEquals("b", editor.text)
    }

    @Test
    fun `a line that fills the row to its end keeps the cursor behind it`() {
        begin("> ")
        type("x".repeat(18))
        assertTrue("the cursor waits in the next row", terminal.atRowStart)
        type("y")
        assertEquals("> " + "x".repeat(18) + "y", shown().joinToString("").trimEnd())
        type("$BACKSPACE$BACKSPACE")
        assertEquals("> " + "x".repeat(17), shown().joinToString("").trimEnd())
    }

    @Test
    fun `a line longer than the screen can be edited, and is there as a whole once entered`() {
        val lines = List(30) { "line number $it" }
        begin()
        type("\u001B[200~${lines.joinToString("\n")}\u001B[201~")
        assertEquals(8, terminal.transcript().size)
        assertEquals("line number 29", shown().last())
        type("$HOME$UP".repeat(3))
        type("\r")
        assertEquals("$ line number 0", shown().first())
        assertEquals(lines.drop(1), shown().drop(1))
    }

    /** What there has to be on a screen: each row, and where the cursor is. */
    private class Expected(prompt: String, text: String, cursor: Int, private val width: Int) {
        val rows = mutableListOf("")
        private var column = 0
        val cursorRow: Int
        val cursorColumn: Int

        init {
            add(plain(prompt))
            add(text.substring(0, cursor))
            // Behind a full row, the cursor waits in the next one.
            cursorRow = if (column == width) rows.size else rows.lastIndex
            cursorColumn = if (column == width) 0 else column
            add(text.substring(cursor))
        }

        private fun add(text: String) = text.codePoints().forEach { code ->
            val letter = String(Character.toChars(code))
            if (letter == "\n" || column + widthOf(letter) > width) {
                rows += ""
                column = 0
            }
            if (letter != "\n") {
                rows[rows.lastIndex] += letter
                column += widthOf(letter)
            }
        }
    }

    /**
     * Types at random, on terminals of any size, with other output and with resizes in between, and compares what is on
     * the screen with what there has to be.
     */
    @Test
    fun `whatever is typed, the screen shows the line as it is`() {
        val keys = listOf(LEFT, RIGHT, HOME, END, UP, DOWN, BACKSPACE, DELETE, CTRL_LEFT) +
            listOf(CTRL_W, CTRL_K, CTRL_Y).map { it.toString() }
        val letters = "abc déf 漢字é🙂-/.\n".codePoints().toArray()
        repeat(600) { seed ->
            val random = Random(seed)
            var size = ScreenSize(random.nextInt(4, 24), random.nextInt(3, 12))
            val screen = LiveTerminal(size.columns, size.rows)
            val editor = LineEditor { listOf("an earlier line", "漢字漢字漢字", "x") }
            val prompt = listOf("$ ", "\u001B[90m~/漢字\u001B[0m $ ", "a long prompt > ", "").random(random)
            val turns = seed % 2 == 0
            screen.show("before\r\n")
            screen.show(editor.begin(prompt, size))
            // Rows of the line that have once left the screen at its top cannot be taken away any more.
            var hasFitted = true
            fun expected() = Expected(prompt, editor.text, editor.cursor, size.columns)
            fun look() {
                hasFitted = hasFitted && expected().rows.size <= size.rows
            }
            repeat(60) { step ->
                val text = StringBuilder()
                repeat(random.nextInt(1, 6)) {
                    if (random.nextInt(3) == 0) {
                        text.append(keys.random(random))
                    } else {
                        val letter = String(Character.toChars(letters.random(random)))
                        // A line break only comes from pasting.
                        text.append(if (letter != "\n") letter else "\u001B[200~\n\u001B[201~")
                    }
                }
                if (editor.text.length > 60) text.append(CTRL_U)
                screen.show(editor.type(text.toString(), size).output)
                if (random.nextInt(12) == 0) screen.show(editor.hide(size) + "printed\r\n" + editor.redrawBelow(size))
                if (turns && random.nextInt(6) == 0) {
                    // The terminal keeps the line as it is until it is drawn anew, on what may be fewer rows.
                    val next = ScreenSize(random.nextInt(4, 24), random.nextInt(3, 12))
                    size = size.copy(rows = minOf(size.rows, next.rows))
                    look()
                    size = next
                    screen.resize(size.columns, size.rows)
                    screen.show(editor.redraw(size))
                }
                look()
                check("seed $seed, step $step, $size", expected(), screen, hasFitted)
            }
        }
    }

    private fun check(what: String, expected: Expected, screen: LiveTerminal, hasFitted: Boolean) {
        val frame = screen.frame()
        val cursor = frame.cursor!!
        assertEquals("$what: column of the cursor", expected.cursorColumn, cursor.column)
        val rows = frame.lines.takeLast(frame.rows).map { it.text() }
        rows.forEachIndexed { index, row ->
            val number = expected.cursorRow - cursor.row + index
            val wanted = expected.rows.getOrElse(number) { "" }
            if (number >= 0) assertEquals("$what: row $index of $rows", wanted.trimEnd(), row.trimEnd())
            // On a narrower terminal it takes more than one row.
            val inOneRow = frame.columns >= Printed.maxOf { it.length }
            if (number == -1 && inOneRow && hasFitted) {
                assertTrue("$what: what was there before is still there: $rows", row in Printed)
            }
        }
    }

    private companion object {
        val Printed = listOf("before", "printed")
        const val LEFT = "\u001B[D"
        const val RIGHT = "\u001B[C"
        const val UP = "\u001B[A"
        const val DOWN = "\u001B[B"
        const val HOME = "\u001B[H"
        const val END = "\u001B[F"
        const val DELETE = "\u001B[3~"
        const val CTRL_LEFT = "\u001B[1;5D"
        const val BACKSPACE = "\u007F"
        const val CTRL_A = '\u0001'
        const val CTRL_C = '\u0003'
        const val CTRL_D = '\u0004'
        const val CTRL_K = '\u000B'
        const val CTRL_R = '\u0012'
        const val CTRL_U = '\u0015'
        const val CTRL_W = '\u0017'
        const val CTRL_Y = '\u0019'
    }
}
