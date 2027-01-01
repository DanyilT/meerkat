package com.danyt.meerkat.core.design

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SheetMotionTest {

    /** A sheet of 1800 pixels that is half open at 1000. */
    private fun stopOf(shown: Int, velocity: Int = 0, moved: Int = 0, hasHalf: Boolean = true) = restingStop(
        shown = shown.toFloat(),
        velocity = velocity.toFloat(),
        moved = moved.toFloat(),
        half = 1000f.takeIf { hasHalf },
        height = 1800f,
        fling = 300f,
    )

    @Test
    fun `who scrolls while the sheet is still coming in does not close it`() {
        assertEquals("A slow finger", SheetStop.Half, stopOf(shown = 120, velocity = -100, moved = -40))
        assertEquals("One that has stopped", SheetStop.Half, stopOf(shown = 120, velocity = 0, moved = -40))
        assertEquals("A fast one wants to see all of it", SheetStop.Open, stopOf(120, velocity = -900, moved = -40))
        assertEquals(SheetStop.Open, stopOf(shown = 120, velocity = 0, moved = -40, hasHalf = false))
    }

    @Test
    fun `it goes to the stop that is next to it`() {
        assertEquals(SheetStop.Half, stopOf(shown = 1200, moved = -200))
        assertEquals(SheetStop.Open, stopOf(shown = 1500, moved = -500))
        assertEquals(SheetStop.Open, stopOf(shown = 1600, moved = 200))
        assertEquals(SheetStop.Half, stopOf(shown = 1300, moved = 500))
        assertEquals("Not far enough to close it", SheetStop.Half, stopOf(shown = 700, moved = 300))
        assertEquals(SheetStop.Hidden, stopOf(shown = 500, moved = 500))
    }

    @Test
    fun `a fling counts by its direction`() {
        assertEquals(SheetStop.Open, stopOf(shown = 1050, velocity = -500, moved = -50))
        assertEquals("From the top to the half", SheetStop.Half, stopOf(shown = 1700, velocity = 800, moved = 100))
        assertEquals("A hard one goes past it", SheetStop.Hidden, stopOf(shown = 1700, velocity = 9000, moved = 100))
        assertEquals("From the half it closes", SheetStop.Hidden, stopOf(shown = 950, velocity = 500, moved = 50))
        assertEquals(SheetStop.Hidden, stopOf(shown = 1750, velocity = 500, moved = 50, hasHalf = false))
        assertEquals("Up at last, after it was pulled down", SheetStop.Open, stopOf(1500, velocity = -400, moved = 300))
    }

    // ---- The sheet itself, without animations ----

    private var isGone = false

    private fun sheet(height: Int = 1800, hasHalf: Boolean = true) =
        SheetMotion(CoroutineScope(Dispatchers.Unconfined), hasHalf, animates = false, fling = 300f) { isGone = true }
            .apply { measured(height.toFloat(), room = 2000f) }

    /** A sheet with a finger on it. */
    private fun touched(hasHalf: Boolean = true) = sheet(hasHalf = hasHalf).apply { touched(true) }

    private fun SheetMotion.scroll(delta: Int): Int {
        val available = Offset(0f, delta.toFloat())
        val taken = scrolling.onPreScroll(available, NestedScrollSource.UserInput)
        return taken.y.toInt()
    }

    private fun SheetMotion.scrollBeyond(delta: Int): Int =
        scrolling.onPostScroll(Offset.Zero, Offset(0f, delta.toFloat()), NestedScrollSource.UserInput).y.toInt()

    private fun SheetMotion.letGo(velocity: Int = 0): Int = runBlocking {
        scrolling.onPreFling(Velocity(0f, velocity.toFloat())).y.toInt()
    }

    @Test
    fun `scrolling opens all of it first, and then moves the content`() {
        val sheet = touched()
        assertEquals(1000f, sheet.shown)
        assertEquals("All of it goes to the sheet", -500, sheet.scroll(-500))
        assertEquals("Only as much as there was left", -300, sheet.scroll(-500))
        assertEquals(1800f, sheet.shown)
        assertEquals("The rest is for the content", 0, sheet.scroll(-500))
        assertEquals("And so is the fling", 0, sheet.letGo(-2000))
        assertEquals(SheetStop.Open, sheet.stop)
    }

    @Test
    fun `beyond the end of the content nothing moves`() {
        val sheet = touched().apply { goTo(SheetStop.Open) }
        assertEquals(0, sheet.scrollBeyond(-400))
        assertEquals(0, sheet.letGo(-3000))
        assertEquals(1800f, sheet.shown)
        assertEquals(SheetStop.Open, sheet.stop)
    }

    @Test
    fun `at the top of the content the sheet goes down with the finger`() {
        val sheet = touched().apply { goTo(SheetStop.Open) }
        assertEquals("While there is something to scroll, it stays", 0, sheet.scroll(300))
        assertEquals(300, sheet.scrollBeyond(300))
        assertEquals(1500f, sheet.shown)
        assertEquals("And up again", -100, sheet.scroll(-100))
        assertEquals("The content gets nothing of the speed", 900, sheet.letGo(900))
        assertEquals(SheetStop.Half, sheet.stop)
        assertEquals(1000f, sheet.shown)
    }

    @Test
    fun `pulled down it goes away, once`() {
        val sheet = touched()
        sheet.scrollBeyond(700)
        assertEquals(false, isGone)
        sheet.letGo()
        assertEquals(true, isGone)
        assertEquals(0f, sheet.shown)
    }

    @Test
    fun `it follows its content when that grows`() {
        val open = sheet(height = 600)
        assertEquals("All of a small one is there at once", 600f, open.shown)
        open.measured(900f, room = 2000f)
        assertEquals(900f, open.shown)
        open.measured(1500f, room = 2000f)
        assertEquals("But never more than half, unless somebody asks for it", 1000f, open.shown)
        open.goTo(SheetStop.Open)
        open.measured(1700f, room = 2000f)
        assertEquals(1700f, open.shown)
    }

    @Test
    fun `what a finger has scrolled counts, also when it is gone by then`() {
        val sheet = touched()
        assertEquals(-200, sheet.scroll(-200))
        sheet.touched(false)
        assertEquals(-200, sheet.scroll(-200))
        assertEquals("It goes on with the speed of the finger", -900, sheet.letGo(-900))
        assertEquals(SheetStop.Open, sheet.stop)
    }

    @Test
    fun `a key or a mouse wheel never lets go, and leaves the sheet nowhere in between`() {
        val sheet = sheet()
        assertEquals("The first one opens it", -80, sheet.scroll(-80))
        assertEquals(1800f, sheet.shown)
        assertEquals(SheetStop.Open, sheet.stop)
        assertEquals("The next ones scroll", 0, sheet.scroll(-80))
        assertEquals("At the top it stays", 0, sheet.scrollBeyond(80))
        assertEquals(1800f, sheet.shown)
    }

    @Test
    fun `one without a half is there as a whole`() {
        val sheet = touched(hasHalf = false)
        assertEquals(1800f, sheet.shown)
        assertEquals("Its content scrolls at once", 0, sheet.scroll(-200))
    }

    @Test
    fun `what was to happen after it happens once, and not when a finger has caught the sheet`() {
        val frames = Channel<Unit>()
        val clock = object : MonotonicFrameClock {
            var now = 0L
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                frames.receive()
                now += 16_000_000
                return onFrame(now)
            }
        }
        var gone = 0
        val done = mutableListOf<String>()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock)
        val sheet = SheetMotion(scope, hasHalf = false, animates = true, fling = 300f) { gone++ }
        sheet.measured(height = 500f, room = 1_000f)
        repeat(40) { frames.trySend(Unit) }
        assertEquals(500f, sheet.shown, 0f)
        sheet.close { done += "caught" }
        repeat(3) { frames.trySend(Unit) }
        // Pulled up again, and closed in another way later.
        sheet.drag(-20f)
        sheet.drop(velocity = -2_000f)
        repeat(60) { frames.trySend(Unit) }
        assertEquals(500f, sheet.shown, 0f)
        sheet.close()
        repeat(40) { frames.trySend(Unit) }
        assertEquals(1 to emptyList<String>(), gone to done)
        sheet.goTo(SheetStop.Open)
        repeat(40) { frames.trySend(Unit) }
        sheet.close { done += "first" }
        sheet.close { done += "second" }
        sheet.close()
        repeat(40) { frames.trySend(Unit) }
        assertEquals(2 to listOf("first"), gone to done)
        // A finger that only helps it on its way changes nothing.
        sheet.goTo(SheetStop.Open)
        repeat(40) { frames.trySend(Unit) }
        sheet.close { done += "helped" }
        repeat(3) { frames.trySend(Unit) }
        sheet.drag(20f)
        sheet.drop(velocity = 2_000f)
        repeat(60) { frames.trySend(Unit) }
        assertEquals(3 to listOf("first", "helped"), gone to done)
        scope.cancel()
    }
}
