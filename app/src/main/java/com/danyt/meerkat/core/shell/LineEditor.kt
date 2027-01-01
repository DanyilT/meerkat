package com.danyt.meerkat.core.shell

import com.danyt.meerkat.core.terminal.cellWidth

/** What came of a key in a [LineEditor], when it is more than another letter on the line. */
sealed interface EditorEvent {
    /** The line is finished. */
    data class Entered(val line: String) : EditorEvent

    /** Ctrl+C: the user does not want this line after all. */
    data object Interrupted : EditorEvent

    /** Ctrl+D on an empty line: there is nothing more to come. */
    data object Ended : EditorEvent

    /** Tab: fill in the word at the cursor. */
    data object Completing : EditorEvent

    /** Ctrl+L: an empty screen. */
    data object Clearing : EditorEvent
}

/** How much of a terminal there is to draw on. */
data class ScreenSize(val columns: Int, val rows: Int)

/**
 * The line being typed at a prompt, with the keys that shells have for it: arrows, history, search with Ctrl+R, and
 * Ctrl+A, E, B, F, U, K, W, Y.
 *
 * It draws nothing itself. Every call returns what the terminal has to be shown, so that the prompt and the line stand
 * where they were, also when they take several rows. Of a line that takes more rows than the screen has, as many are
 * shown as fit, with the cursor among them. Once it is entered, all of it is there to be read.
 *
 * Not safe to use from several threads at once.
 *
 * @param isHidden for a password: shows nothing of what is typed, not even how long it is.
 * @param history the lines entered before, oldest first.
 */
class LineEditor(private val isHidden: Boolean = false, private val history: () -> List<String> = { emptyList() }) {
    private var prompt = ""

    /** What was typed so far, and where the cursor is in it. */
    var text = ""
        private set
    var cursor = 0
        private set

    /**
     * What was drawn last.
     *
     * @property row the row of the cursor, counted from the first row that was drawn.
     * @property columns how wide the terminal was.
     * @property above everything above the line with the cursor, with the line break before that line.
     * @property own that line, up to the cursor.
     * @property goesOn whether something stands behind the cursor.
     */
    private class Drawn(
        val row: Int,
        val columns: Int,
        val above: String,
        val own: String,
        val goesOn: Boolean,
    )

    /** Null when nothing is there. */
    private var drawn: Drawn? = null

    // The first row that is shown of a line too long for the screen.
    private var top = 0

    // Which line of the history is shown, and what was typed before it was looked for. Null outside of the history.
    private var recalled: Int? = null
    private var draft = ""

    // What was cut last with Ctrl+U, K, or W, for Ctrl+Y.
    private var cut = ""

    /** Looking for an earlier line: what for, and which line is shown. */
    private class Search(val query: String, val index: Int, val found: Boolean)

    private var search: Search? = null

    /** Whether the user looks for an earlier line at the moment. */
    val isSearching: Boolean get() = search != null

    /**
     * Begins a new line behind [prompt], which may have colours in it.
     *
     * @return what to print.
     */
    fun begin(prompt: String, size: ScreenSize): String {
        this.prompt = prompt
        text = ""
        cursor = 0
        drawn = null
        top = 0
        recalled = null
        search = null
        return draw(size)
    }

    /**
     * Takes typed keys, as a terminal sends them, up to the first one that ends the line or asks for something.
     *
     * @return what to print, what happened, and the keys that are left for the next line.
     */
    fun type(keys: String, size: ScreenSize): Typed {
        var at = 0
        while (at < keys.length) {
            val key = readKey(keys, at)
            at += key.length
            val event = press(key)
            if (event != null) {
                // After these two the line goes on as it is.
                val goesOn = event == EditorEvent.Completing || event == EditorEvent.Clearing
                val shown = if (goesOn) draw(size) else finish(event, size)
                return Typed(shown, event, keys.substring(at))
            }
        }
        return Typed(draw(size), null, "")
    }

    /** What to print after a key, what it meant, and the keys that came after it. */
    data class Typed(val output: String, val event: EditorEvent?, val rest: String)

    /** Puts [replacement] in place of the text from [from] up to the cursor, as completing a word does. */
    fun replace(from: Int, replacement: String, size: ScreenSize): String {
        text = text.substring(0, from) + replacement + text.substring(cursor)
        cursor = from + replacement.length
        recalled = null
        return draw(size)
    }

    /** What was typed so far, and not what a search has found for it. */
    val typed: String get() = if (search != null) draft else text

    /** Puts [line] in place of everything that was typed. */
    fun put(line: String, size: ScreenSize): String {
        search = null
        recalled = null
        text = line
        cursor = line.length
        return draw(size)
    }

    /** Draws the prompt and the line anew, such as when the terminal has got another size. */
    fun redraw(size: ScreenSize): String = draw(size)

    /** Takes the prompt and the line off the screen, to print something in their place. */
    fun hide(size: ScreenSize): String {
        val row = drawnRow(size.columns)
        drawn = null
        return (if (row > 0) "$ESC[${row}A" else "") + "\r$ESC[J"
    }

    /** Goes below the line, to print something there. It stays on the screen, and [redrawBelow] draws it once more. */
    fun below(size: ScreenSize): String {
        val before = cursor
        cursor = text.length
        return (draw(size, whole = true) + "\r\n").also { cursor = before }
    }

    /** Draws the prompt and the line where the cursor of the terminal is now. */
    fun redrawBelow(size: ScreenSize): String {
        drawn = null
        return draw(size)
    }

    private fun press(key: Key): EditorEvent? {
        val looking = search
        if (looking != null) return searchPress(looking, key)
        when (key) {
            is Key.Text -> insert(key.text)
            is Key.Pasted -> insert(clean(key.text))
            is Key.Alt -> when (key.char) {
                'b' -> cursor = wordStart()
                'f' -> cursor = wordEnd()
                'd' -> remove(cursor, wordEnd())
                '\u007F' -> remove(wordStart(), cursor)
            }
            is Key.Sequence -> sequence(key.code)
            is Key.Control -> return control(key.char)
        }
        return null
    }

    private fun control(char: Char): EditorEvent? {
        when (char) {
            '\r', '\n' -> return EditorEvent.Entered(text)
            '\t' -> return EditorEvent.Completing
            CTRL_C -> return EditorEvent.Interrupted
            CTRL_D -> if (text.isEmpty()) return EditorEvent.Ended else delete()
            CTRL_L -> return EditorEvent.Clearing
            CTRL_A -> cursor = lineStart()
            CTRL_E -> cursor = lineEnd()
            CTRL_B -> left()
            CTRL_F -> right()
            '\b', '\u007F' -> backspace()
            CTRL_U -> remove(0, cursor, keep = true)
            CTRL_K -> remove(cursor, text.length, keep = true)
            CTRL_W -> remove(blankWordStart(), cursor, keep = true)
            CTRL_Y -> insert(cut)
            CTRL_P -> recall(-1)
            CTRL_N -> recall(1)
            // There is nothing to find for a password, and what is looked for would be shown.
            CTRL_R -> if (!isHidden) startSearch()
        }
        return null
    }

    private fun sequence(code: String) {
        when (code) {
            "[A", "OA" -> recall(-1)
            "[B", "OB" -> recall(1)
            "[C", "OC" -> right()
            "[D", "OD" -> left()
            "[1;5C", "[1;3C" -> cursor = wordEnd()
            "[1;5D", "[1;3D" -> cursor = wordStart()
            "[H", "OH", "[1~" -> cursor = lineStart()
            "[F", "OF", "[4~" -> cursor = lineEnd()
            "[3~" -> delete()
        }
    }

    // ---- Changing the text ----

    private fun insert(new: String) {
        if (new.isEmpty() || text.length + new.length > MAX_LENGTH) return
        text = text.substring(0, cursor) + new + text.substring(cursor)
        cursor += new.length
        recalled = null
    }

    private fun remove(from: Int, to: Int, keep: Boolean = false) {
        if (from >= to) return
        if (keep) cut = text.substring(from, to)
        text = text.removeRange(from, to)
        cursor = from
        recalled = null
    }

    private fun backspace() {
        if (cursor > 0) remove(text.offsetByCodePoints(cursor, -1), cursor)
    }

    private fun delete() {
        if (cursor < text.length) remove(cursor, text.offsetByCodePoints(cursor, 1))
    }

    private fun left() {
        if (cursor > 0) cursor = text.offsetByCodePoints(cursor, -1)
    }

    private fun right() {
        if (cursor < text.length) cursor = text.offsetByCodePoints(cursor, 1)
    }

    private fun lineStart() = text.lastIndexOf('\n', cursor - 1) + 1

    private fun lineEnd() = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }

    private fun wordStart(): Int {
        var at = cursor
        while (at > 0 && !text[at - 1].isLetterOrDigit()) at--
        while (at > 0 && text[at - 1].isLetterOrDigit()) at--
        return at
    }

    private fun wordEnd(): Int {
        var at = cursor
        while (at < text.length && !text[at].isLetterOrDigit()) at++
        while (at < text.length && text[at].isLetterOrDigit()) at++
        return at
    }

    /** Where the word before the cursor begins, going by blanks alone, as Ctrl+W does. */
    private fun blankWordStart(): Int {
        var at = cursor
        while (at > 0 && text[at - 1].isWhitespace()) at--
        while (at > 0 && !text[at - 1].isWhitespace()) at--
        return at
    }

    // ---- Earlier lines ----

    private fun recall(step: Int) {
        val lines = history()
        val now = recalled
        val next = (now ?: lines.size) + step
        when {
            next < 0 -> return
            next < lines.size -> {
                if (now == null) draft = text
                show(lines[next])
                recalled = next
            }
            now != null -> {
                show(draft)
                recalled = null
            }
        }
    }

    private fun show(line: String) {
        text = line
        cursor = line.length
    }

    private fun startSearch() {
        draft = text
        search = Search("", history().size, found = true)
    }

    /** Looks for [query] in the lines before number [before]. */
    private fun look(query: String, before: Int): Search {
        val lines = history()
        val index = (before.coerceAtMost(lines.size) - 1 downTo 0).firstOrNull { query in lines[it] }
        if (index == null || query.isEmpty()) return Search(query, before, found = query.isEmpty())
        show(lines[index])
        cursor = lines[index].indexOf(query)
        return Search(query, index, found = true)
    }

    private fun searchPress(looking: Search, key: Key): EditorEvent? {
        when {
            key is Key.Text -> search = look(looking.query + key.text, history().size)
            key is Key.Control && key.char == CTRL_R -> {
                val further = look(looking.query, looking.index)
                search = if (further.found) further else Search(looking.query, looking.index, found = false)
            }
            key is Key.Control && (key.char == '\b' || key.char == '\u007F') -> {
                val query = looking.query.dropLast(1)
                if (query.isEmpty()) show(draft)
                search = look(query, history().size)
            }
            key is Key.Control && (key.char == CTRL_C || key.char == CTRL_G) -> {
                search = null
                show(draft)
            }
            else -> {
                // Any other key goes on with the line that was found.
                search = null
                return press(key)
            }
        }
        return null
    }

    // ---- Drawing ----

    private fun finish(event: EditorEvent, size: ScreenSize): String {
        // What comes next begins below the line, however many rows the cursor stands above its end.
        cursor = text.length
        val sign = if (event == EditorEvent.Interrupted) "^C" else ""
        return draw(size, whole = true) + "$sign\r\n"
    }

    /**
     * The row of the cursor on a terminal with [columns], counted from the first row that was drawn. After a change of
     * its width, the terminal has laid out anew what stands above the line with the cursor, and left that line alone.
     */
    private fun drawnRow(columns: Int): Int {
        val last = drawn ?: return 0
        if (last.columns == columns || last.above.isEmpty()) return last.row
        val above = Layout(columns).apply { add(last.above) }.rows.lastIndex
        val within = Layout(last.columns).run {
            add(last.own)
            place(last.goesOn).first
        }
        return above + within
    }

    /** @param whole whether every row is drawn, although some of them end up above the screen. */
    private fun draw(size: ScreenSize, whole: Boolean = false): String {
        val front = search?.let(::searchPrompt) ?: prompt
        val text = if (isHidden) "" else text
        val cursor = if (isHidden) 0 else cursor
        val layout = Layout(size.columns)
        layout.add(front)
        layout.add(text.substring(0, cursor))
        // Behind a full row the cursor stands in the next one. That is another line, unless this one goes on there.
        val standsBelow = layout.isFull && (cursor == text.length || text[cursor] == '\n')
        val (row, column) = layout.place(hasMore = cursor < text.length)
        layout.add(text.substring(cursor))
        layout.place(hasMore = false)
        val all = layout.rows.size
        val inOnePiece = whole || all <= size.rows
        top = if (inOnePiece) 0 else top.coerceIn(row - size.rows + 1, row).coerceIn(0, all - size.rows)
        val shown = if (inOnePiece) all else size.rows
        val before = drawnRow(size.columns)
        val ahead = front + text.substring(0, cursor) + if (standsBelow) "\n" else ""
        drawn = Drawn(
            row = row - top,
            columns = size.columns,
            // Without one piece, every row is a line of its own.
            above = if (inOnePiece) {
                ahead.substring(0, ahead.lastIndexOf('\n') + 1)
            } else {
                layout.rows.subList(top, row).joinToString("") { "$it\n" }
            },
            own = if (inOnePiece) ahead.substringAfterLast('\n') else "",
            goesOn = cursor < text.length,
        )
        return buildString {
            append(ESC).append("[?25l")
            if (before > 0) append(ESC).append('[').append(before).append('A')
            append('\r').append(ESC).append("[J")
            if (inOnePiece) {
                // So that the terminal knows which rows belong together.
                append(front).append(text.replace("\n", "\r\n"))
                if (layout.endsFull) append("\r\n")
            } else {
                append(layout.rows.subList(top, top + shown).joinToString("\r\n"))
            }
            val up = top + shown - 1 - row
            if (up > 0) append(ESC).append('[').append(up).append('A')
            append('\r')
            if (column > 0) append(ESC).append('[').append(column).append('C')
            append(ESC).append("[?25h")
        }
    }

    private fun searchPrompt(looking: Search) = "(${if (looking.found) "" else "!"}${looking.query})? "

    /** Lays text out in rows the way a terminal does. */
    private class Layout(columns: Int) {
        // A wide character has to fit.
        private val columns = columns.coerceAtLeast(2)
        val rows = mutableListOf(StringBuilder())
        private var column = 0

        /** Whether there is no room left in the last row. */
        val isFull: Boolean get() = column >= columns

        /** Whether the last row is only there because the one above it is full. */
        var endsFull = false
            private set

        fun add(text: String) {
            var at = 0
            while (at < text.length) {
                val colour = if (text[at] == ESC) Colours.matchAt(text, at)?.value else null
                val code = text.codePointAt(at)
                when {
                    colour != null -> rows.last().append(colour)
                    code == '\n'.code -> newRow()
                    else -> {
                        val width = cellWidth(code)
                        if (column + width > columns) newRow()
                        rows.last().appendCodePoint(code)
                        column += width
                        endsFull = false
                    }
                }
                at += colour?.length ?: Character.charCount(code)
            }
        }

        /**
         * Where the cursor is for what comes next, as row and column. A terminal goes to the next row only with another
         * character, but the cursor has to stand there already. If none comes, that takes a row of its own.
         */
        fun place(hasMore: Boolean): Pair<Int, Int> {
            if (!isFull) return rows.lastIndex to column
            if (hasMore) return rows.size to 0
            newRow()
            endsFull = true
            return rows.lastIndex to 0
        }

        private fun newRow() {
            rows += StringBuilder()
            column = 0
        }
    }

    private companion object {
        const val ESC = '\u001B'
        const val MAX_LENGTH = 32_000
        const val CTRL_A = '\u0001'
        const val CTRL_B = '\u0002'
        const val CTRL_C = '\u0003'
        const val CTRL_D = '\u0004'
        const val CTRL_E = '\u0005'
        const val CTRL_F = '\u0006'
        const val CTRL_G = '\u0007'
        const val CTRL_K = '\u000B'
        const val CTRL_L = '\u000C'
        const val CTRL_N = '\u000E'
        const val CTRL_P = '\u0010'
        const val CTRL_R = '\u0012'
        const val CTRL_U = '\u0015'
        const val CTRL_W = '\u0017'
        const val CTRL_Y = '\u0019'
    }
}

/** One key as a terminal sends it. [length] is how many characters that took. */
private sealed interface Key {
    val length: Int

    /** Characters to put on the line. */
    data class Text(val text: String) : Key {
        override val length get() = text.length
    }

    /** Text that was pasted in one piece, without the marks around it. */
    data class Pasted(val text: String, override val length: Int) : Key
    data class Control(val char: Char) : Key {
        override val length get() = 1
    }

    data class Alt(val char: Char) : Key {
        override val length get() = 2
    }

    /** An arrow or the like: what comes after the escape character. */
    data class Sequence(val code: String) : Key {
        override val length get() = code.length + 1
    }
}

private const val ESCAPE = '\u001B'
private const val PASTE_START = "\u001B[200~"
private const val PASTE_END = "\u001B[201~"

private fun readKey(keys: String, at: Int): Key {
    val char = keys[at]
    if (char == ESCAPE) return readEscape(keys, at)
    if (char.isISOControl()) return Key.Control(char)
    var end = at
    while (end < keys.length && keys[end] != ESCAPE && !keys[end].isISOControl()) end++
    return Key.Text(keys.substring(at, end))
}

private fun readEscape(keys: String, at: Int): Key {
    if (keys.startsWith(PASTE_START, at)) {
        val from = at + PASTE_START.length
        val end = keys.indexOf(PASTE_END, from)
        return if (end < 0) {
            Key.Pasted(keys.substring(from), keys.length - at)
        } else {
            Key.Pasted(keys.substring(from, end), end + PASTE_END.length - at)
        }
    }
    val next = keys.getOrNull(at + 1) ?: return Key.Control(ESCAPE)
    if (next == 'O' && at + 2 < keys.length) return Key.Sequence(keys.substring(at + 1, at + 3))
    if (next != '[') return if (next == ESCAPE) Key.Control(ESCAPE) else Key.Alt(next)
    var end = at + 2
    while (end < keys.length && keys[end] !in '@'..'~') end++
    return Key.Sequence(keys.substring(at + 1, (end + 1).coerceAtMost(keys.length)))
}

/** [text] as it can stand on the line: line breaks stay, a tab is a blank, and other control characters go. */
private fun clean(text: String): String =
    text.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ').filter { it == '\n' || !it.isISOControl() }
