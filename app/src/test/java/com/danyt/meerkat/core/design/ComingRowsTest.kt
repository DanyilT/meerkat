package com.danyt.meerkat.core.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ComingRowsTest {
    private fun rowsOf(vararg names: String, glides: Boolean = false) =
        ComingRows(names.toList(), { it }, isLazy = !glides, glides).apply { laidOut() }

    /** Every row is 100 pixels high, and all of them are on the screen, with the heading. */
    private fun ComingRows<String>.laidOut() {
        frame.isOnScreen = true
        shown.forEach {
            it.whole = 100
            it.isOnScreen = true
        }
    }

    private fun ComingRows<String>.show(vararg names: String, animates: Boolean = true, room: Int = 20) =
        show(names.toList(), animates, room)

    /** What is seen, with how much of it. */
    private fun ComingRows<String>.seen() = shown.joinToString(" ") { row ->
        if (row.share == 1f) row.item else "${row.item}:${row.share}"
    }

    private fun ComingRows<String>.goOn(progress: Float) {
        val motions = take()
        motions.forEach { it.progress = progress }
        if (progress == 1f) tidy()
    }

    @Test
    fun `what a search leaves out folds away where it was`() {
        val rows = rowsOf("a", "b", "c", "d")
        rows.show("c")
        assertEquals("a b c d", rows.seen())
        rows.goOn(0.5f)
        assertEquals("a:0.5 b:0.5 c d:0.5", rows.seen())
    }

    @Test
    fun `what has folded away is gone`() {
        val rows = rowsOf("a", "b", "c")
        rows.show("b")
        rows.goOn(1f)
        assertEquals("b", rows.seen())
        assertTrue(rows.shown.all { it.motion == null })
    }

    @Test
    fun `what comes back unfolds again from where it was`() {
        val rows = rowsOf("a", "b")
        rows.show("a")
        val first = rows.take().single()
        first.progress = 0.75f
        assertEquals("a b:0.25", rows.seen())
        rows.show("a", "b")
        assertEquals("a b:0.25", rows.seen())
        val second = rows.take().single()
        // The first one still ends, but has nothing to say about it any more.
        first.progress = 1f
        rows.tidy()
        assertEquals("a b:0.25", rows.seen())
        second.progress = 1f
        rows.tidy()
        assertEquals("a b", rows.seen())
    }

    @Test
    fun `new rows unfold between the others`() {
        val rows = rowsOf("b", "d")
        rows.show("a", "b", "c", "d")
        assertEquals("a:0.0 b c:0.0 d", rows.seen())
        rows.goOn(1f)
        assertEquals("a b c d", rows.seen())
    }

    @Test
    fun `nothing moves without animations`() {
        val rows = rowsOf("a", "b")
        rows.show("b", "c", animates = false)
        assertEquals("b c", rows.seen())
        assertTrue(rows.take().isEmpty())
        rows.show(animates = false)
        assertTrue(rows.isGone)
    }

    @Test
    fun `turning animations off ends what moves`() {
        val rows = rowsOf("a", "b")
        rows.show("b")
        rows.goOn(0.5f)
        rows.show("b", animates = false)
        assertEquals("b", rows.seen())
    }

    @Test
    fun `what cannot be seen goes at once`() {
        val rows = rowsOf("a", "b", "c")
        rows.shown.first { it.item == "c" }.isOnScreen = false
        rows.show("a")
        assertEquals("a b", rows.seen())
    }

    @Test
    fun `a full screen first unfolds what fits on it and the rest comes later`() {
        val names = List(100) { "row $it" }
        val rows = rowsOf("row 50")
        rows.show(names, animates = true, room = 10)
        // The first ten, and the one that was there.
        assertEquals(names.take(10) + "row 50", rows.shown.map { it.item })
        assertEquals(10, rows.shown.count { it.share == 0f })
        rows.goOn(1f)
        assertEquals(names, rows.shown.map { it.item })
        assertTrue(rows.shown.all { it.share == 1f })
    }

    @Test
    fun `below a full screen new rows are there at once`() {
        val names = List(30) { "row $it" }
        val rows = rowsOf(*names.toTypedArray())
        rows.show(names + "last", animates = true, room = 10)
        assertEquals(names + "last", rows.shown.map { it.item })
        assertTrue(rows.take().isEmpty())
    }

    @Test
    fun `above the screen new rows are there at once`() {
        val rows = rowsOf("c", "d")
        // The heading is out of sight.
        rows.frame.isOnScreen = false
        rows.show("a", "b", "c", "d")
        assertEquals("a b c d", rows.seen())
        // With the heading in sight, they are too.
        val others = rowsOf("c", "d")
        others.show("a", "b", "c", "d")
        assertEquals("a:0.0 b:0.0 c d", others.seen())
    }

    @Test
    fun `the heading comes with the first row and goes with the last one`() {
        val rows = rowsOf()
        assertTrue(rows.isGone)
        rows.show("a")
        assertFalse(rows.isGone)
        assertEquals(0f, rows.frame.share)
        rows.goOn(1f)
        assertEquals(1f, rows.frame.share)
        rows.laidOut()
        rows.show()
        rows.goOn(0.5f)
        assertEquals(0.5f, rows.frame.share)
        assertFalse(rows.isGone)
        rows.show()
        rows.shown.forEach { assertTrue(it.isLeaving) }
    }

    @Test
    fun `all is gone in the end`() {
        val rows = rowsOf("a", "b")
        rows.show()
        rows.goOn(1f)
        assertTrue(rows.isGone)
        assertTrue(rows.shown.isEmpty())
    }

    @Test
    fun `what is around the rows still says the last thing while they go`() {
        val rows = rowsOf("a")
        assertEquals("1 device", rows.around("1 device"))
        rows.show()
        assertEquals("1 device", rows.around("0 devices"))
        rows.goOn(1f)
        rows.show("b", "c")
        assertEquals("2 devices", rows.around("2 devices"))
    }

    @Test
    fun `a row that is changed stays the same row`() {
        val rows = ComingRows(listOf("a" to 1, "b" to 2), { it.first })
        val before = rows.shown.first()
        rows.show(listOf("a" to 9, "b" to 2), animates = true, room = 10)
        assertTrue(rows.shown.first() === before)
        assertEquals(9, before.item.second)
        assertTrue(rows.take().isEmpty())
    }

    @Test
    fun `rows glide to their new places from where they were`() {
        val rows = rowsOf("a", "b", "c", glides = true)
        rows.show("c", "a", "b")
        assertEquals(listOf(200f, -100f, -100f), rows.shown.map { it.shift })
        val motion = rows.take().single()
        motion.progress = 0.5f
        assertEquals(listOf(100f, -50f, -50f), rows.shown.map { it.shift })
        // Back again before they are there: each goes on from where it is seen.
        val seen = rows.shown.mapIndexed { index, row -> row.item to index * 100f + row.shift }.toMap()
        rows.show("a", "b", "c")
        assertEquals(seen, rows.shown.mapIndexed { index, row -> row.item to index * 100f + row.shift }.toMap())
    }

    @Test
    fun `a gliding row is left alone when nothing changes for it`() {
        val rows = rowsOf("a", "b", glides = true)
        rows.show("b", "a")
        val motion = rows.take().single()
        motion.progress = 0.5f
        val before = rows.shown.map { it.motion }
        rows.show("b", "a", "c")
        assertEquals(before, rows.shown.take(2).map { it.motion })
    }

    @Test
    fun `rows that only make room do not glide`() {
        val rows = rowsOf("a", "b", "c", glides = true)
        rows.show("x", "a", "c")
        // They are moved by those that unfold and fold away.
        assertTrue(rows.shown.all { it.shift == 0f })
        assertEquals("x:0.0 a b c", rows.seen())
    }

    @Test
    fun `leaving rows stay behind those they were behind`() {
        val before = listOf("a", "b", "c", "d", "e")
        val now = listOf("e", "b", "x")
        val shown = withLeaving(before, now, stays = now.toSet(), leaving = setOf("a", "c", "d"))
        assertEquals(listOf("a", "e", "b", "c", "d", "x"), shown)
    }

    @Test
    fun `a leaving row does not get lost behind one that nobody sees`() {
        // "b" is gone at once, and "c" was behind it.
        val shown = withLeaving(listOf("a", "b", "c"), listOf("a"), stays = setOf("a"), leaving = setOf("c"))
        assertEquals(listOf("a", "c"), shown)
    }

    @Test
    fun `new rows come in as far as they are seen`() {
        val isNew = listOf(true, true, false, true, true, true, false, true)
        assertEquals(
            listOf("AtOnce", "AtOnce", "AtOnce", "Unfolds", "Later", "Later", "AtOnce", "AtOnce"),
            entrances(isNew, first = 2, room = 2).map { it.name },
        )
    }

    private val many = List(MOST_MOVING + 1) { "row $it" }

    @Test
    fun `nothing of a long list moves, and only what is looked at is made`() {
        var asked = 0
        val rows = ComingRows(many, key = { it.also { asked++ } })
        assertEquals(many.size, rows.shown.size)
        assertEquals("row 7", rows.shown[7].item)
        rows.show(listOf("new") + many, animates = true, room = 20)
        assertEquals("new", rows.shown[0].item)
        assertEquals("row 7", rows.shown[8].item)
        assertTrue(rows.take().isEmpty())
        assertTrue("$asked were asked for", asked <= 3)
    }

    @Test
    fun `a row of a long list stays the same one`() {
        val rows = ComingRows(many, key = { it })
        val seventh = rows.shown[7]
        rows.show(listOf("new") + many, animates = true, room = 20)
        assertSame(seventh, rows.shown[8])
        assertNotSame(seventh, rows.shown[7])
    }

    @Test
    fun `what was on the screen of a long list folds away when it is cleared`() {
        val rows = ComingRows(many, key = { it })
        rows.frame.isOnScreen = true
        (0..2).forEach { rows.shown[it].apply { whole = 100; isOnScreen = true } }
        // It was asked for, as it lies near the others, but nobody sees it.
        rows.shown[3]
        rows.show()
        assertEquals("row 0 row 1 row 2", rows.seen())
        assertFalse(rows.isGone)
        rows.goOn(1f)
        assertTrue(rows.isGone)
        assertTrue(rows.shown.isEmpty())
    }

    @Test
    fun `a list that gets long while some of it still unfolds is there at once`() {
        val rows = rowsOf("a", "b")
        rows.show("a", "b", "c")
        val motion = rows.take().single()
        motion.progress = 0.5f
        rows.show(listOf("a", "b", "c") + many, animates = true, room = 20)
        assertEquals(listOf(1f, 1f, 1f, 1f), (0..3).map { rows.shown[it].share })
        // The end of what began before changes nothing.
        motion.progress = 1f
        rows.tidy()
        assertEquals(many.size + 3, rows.shown.size)
    }

    @Test
    fun `a list that is not lazy is never too long to move`() {
        val rows = ComingRows(many, key = { it }, isLazy = false)
        rows.show(many + "new", animates = true, room = many.size + 20)
        assertEquals(0f, rows.shown.last().share)
    }
}
