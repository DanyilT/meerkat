package com.danyt.meerkat.core.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.danyt.meerkat.core.design.isExploredByTouch
import com.danyt.meerkat.core.design.rememberAnnouncer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Finds what [terminal] has shown since the last time, for a screen reader to say it. That is what programs write, and
 * not what the user has typed, which comes back from the other side in the same way.
 */
internal class TerminalNews(private val terminal: LiveTerminal) {
    private var columns = 0
    private var rows = 0

    /** The row in which the cursor was the last time, and what was written there. */
    private var row = 0L
    private var text = ""

    /** Whether a program has written over that row, as it does to show how far it is. That is said when it goes on. */
    private var isRewritten = false

    /** Whether something was typed since then, and whether that ended with Enter or Tab, which something answers. */
    private var hasTyped = false
    private var hasAsked = false

    init {
        // What is there already is no news.
        next()
    }

    /** The user has typed or pasted [text], which will show up in the terminal soon. */
    fun typed(text: String) {
        hasTyped = true
        // Text that a program takes as a whole can have lines in it, which are not run.
        if (text.endsWith('\r') || text.endsWith('\t') || '\r' in text && !text.startsWith(PASTED)) hasAsked = true
    }

    /** The new text, or null where there is none. Of a lot of it only the end, which is where the result is. */
    fun next(): String? {
        val frame = terminal.frame()
        // A full-screen program draws all over its screen, and one that hides the cursor is still at work.
        val cursor = frame.cursor?.takeUnless { frame.alternate } ?: return null
        val now = frame.screenStart + cursor.row
        val written = textOf(now)
        val news = when {
            // With another size rows have other numbers. Above the last one the screen was cleared.
            frame.columns != columns || frame.rows != rows || now < row -> null
            hasTyped && !hasAsked -> null
            now == row -> sameRow(written)
            else -> below(now)
        }
        columns = frame.columns
        rows = frame.rows
        // What the user changes in it, as with Backspace, is another matter.
        isRewritten = now == row && !hasTyped && (isRewritten || !written.startsWith(text))
        row = now
        text = written
        hasTyped = false
        hasAsked = false
        return news?.trim()?.takeLast(MAX_LENGTH)?.ifEmpty { null }
    }

    /** What was added to the row that the cursor is still in, such as a question. */
    private fun sameRow(written: String): String? =
        if (isRewritten || !written.startsWith(text)) null else written.removePrefix(text)

    /** What was added to the row in which the cursor was, and all that came in below it, down to the row [now]. */
    private fun below(now: Long): String? {
        var first = row
        // The rest of that row is what was typed, and it can go on in the next one.
        if (hasAsked) do first++ while (first <= now && terminal.line(first).continues)
        val from = maxOf(first, now - MAX_ROWS + 1)
        if (from > now) return null
        val all = terminal.text(from, 0, now, Int.MAX_VALUE - 1)
        return if (from == row && !isRewritten) all.removePrefix(text) else all
    }

    private fun textOf(row: Long) = terminal.text(row, 0, row, Int.MAX_VALUE - 1)

    private companion object {
        const val PASTED = "\u001b[200~"
        const val MAX_ROWS = 12
        const val MAX_LENGTH = 800
    }
}

/** The [TerminalNews] of [terminal], or null without a screen reader. They are said as soon as there is a pause. */
@Composable
internal fun rememberSpokenNews(terminal: LiveTerminal): TerminalNews? {
    if (!isExploredByTouch()) return null
    val say = rememberAnnouncer()
    val news = remember(terminal) { TerminalNews(terminal) }
    LaunchedEffect(news, say) {
        terminal.changes.collectLatest {
            delay(PAUSE_MILLIS)
            news.next()?.let(say)
        }
    }
    return news
}

private const val PAUSE_MILLIS = 300L
