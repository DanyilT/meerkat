package com.danyt.meerkat.core.terminal

import com.danyt.meerkat.core.links.WordUse
import com.danyt.meerkat.core.links.tappedUse

/**
 * One line of text in a terminal, with all the rows that it runs over.
 *
 * It has one character for each cell, so that places in it are places on the screen. A row can be longer than the
 * screen after that got narrower. What cannot be seen of it is part of the text all the same.
 *
 * @property first the number of the first row.
 */
internal class TerminalText(private val first: Long, private val rows: List<TerminalLine>) {
    private val starts = IntArray(rows.size)

    val cells: CharSequence = buildString {
        rows.forEachIndexed { index, row ->
            starts[index] = length
            val end = if (index < rows.lastIndex) row.fullLength else row.length
            for (at in 0 until end) append(cellAsChar(row.code(at)))
        }
    }

    /** Its first row, which tells it apart from others for the most part. */
    val start: TerminalLine get() = rows.first()

    /** The numbers of its rows. */
    val numbers: LongRange get() = first until first + rows.size

    /** Whether [other] is the same text, in the same rows. They never change, so their identity is enough. */
    fun isSameAs(other: TerminalText): Boolean =
        rows.size == other.rows.size && rows.indices.all { rows[it] === other.rows[it] }

    /** The last row that begins at [cell] or before. */
    private fun rowOf(cell: Int): Int {
        var row = starts.binarySearch(cell).let { if (it < 0) -it - 2 else it }
        // An empty row begins where the next one does.
        while (row + 1 < starts.size && starts[row + 1] <= cell) row++
        return row
    }

    /** The place in [cells] of column [column] in row [number], or null behind the end of that row. */
    fun cellAt(number: Long, column: Int): Int? {
        val row = (number - first).toInt()
        return (starts[row] + column).takeIf { it < cells.length && rowOf(it) == row }
    }

    /** Where [range] of the [cells] is on the screen. */
    fun selectionOf(range: IntRange): TerminalSelection {
        val (from, to) = rowOf(range.first) to rowOf(range.last)
        return TerminalSelection(
            fromLine = first + from,
            fromColumn = range.first - starts[from],
            toLine = first + to,
            toColumn = range.last - starts[to],
        )
    }

    /** The rows that [range] of the [cells] is in, counted from the first one. */
    fun rowsOf(range: IntRange): IntRange = rowOf(range.first)..rowOf(range.last)

    /** The columns that [range] of the [cells] takes in [row], one of its rows. */
    fun columnsOf(range: IntRange, row: Int): IntRange {
        val end = starts.getOrElse(row + 1) { cells.length }
        return maxOf(range.first, starts[row]) - starts[row]..minOf(range.last, end - 1) - starts[row]
    }

    /** Whether a program has hidden what stands at [cell]. */
    fun isHidden(cell: Int): Boolean = rowOf(cell).let { rows[it].style(cell - starts[it]).hidden }

    /** What stands in [range] of the [cells], with characters that take several of them or none. */
    fun textIn(range: IntRange): String = rowsOf(range).joinToString("") { row ->
        val part = columnsOf(range, row)
        rows[row].text(part.first, part.last + 1, trim = false)
    }

    companion object {
        /** The text that row [number] of [terminal] belongs to, as far as it is of interest there. */
        fun around(terminal: LiveTerminal, number: Long): TerminalText {
            var first = number
            while (number - first < MAX_ROWS && terminal.line(first).continues) first--
            var last = number
            while (last - number < MAX_ROWS && terminal.line(last + 1).continues) last++
            return TerminalText(first, (first..last).map(terminal::line))
        }

        /** How far a text is followed in each direction. Only a very long web address takes more. */
        const val MAX_ROWS = 40
    }
}

/** What stands for [code] in a [TerminalText]. */
internal fun cellAsChar(code: Int): Char = when (code) {
    TerminalLine.BLANK -> ' '
    in 1..0xFFFF -> code.toChar()
    // The second half of a wide character, or one that takes two chars. All that counts is that it is part of a word.
    else -> '\uFFFD'
}

/** The word at a place, with what of it stands in other rows, or null when there is none. */
internal fun wordAt(terminal: LiveTerminal, line: Long, column: Int): TerminalSelection? {
    val text = TerminalText.around(terminal, line)
    return text.cellAt(line, column)?.let { wordIn(text.cells, it) }?.let(text::selectionOf)
}

/** Where the word at [at] in [text] begins and ends, or null when there is none. A web address is one word. */
internal fun wordIn(text: CharSequence, at: Int): IntRange? =
    WebAddress.findAll(text).firstOrNull { at in it.range }?.range ?: plainWordIn(text, at)

private fun plainWordIn(text: CharSequence, at: Int): IntRange? {
    if (isWordEnd(text[at])) return null
    var from = at
    var to = at
    while (from > 0 && !isWordEnd(text[from - 1])) from--
    while (to + 1 < text.length && !isWordEnd(text[to + 1])) to++
    return from..to
}

// Addresses, paths, and names of files and interfaces are what people copy, so their punctuation is part of them.
private fun isWordEnd(char: Char) = char.isWhitespace() || char in "\"'`()[]{}<>|;,="

/** The signs at its end belong to the sentence around it. */
private val WebAddress = Regex("https?://[^\\s\"'`<>|]*[^\\s\"'`<>|.,;:!?()\\[\\]\\{\\}]", RegexOption.IGNORE_CASE)

/** As the registries print it: "192.0.2.0 - 192.0.2.255". */
private val RangeWithBlanks = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\s+-\\s+\\d{1,3}(\\.\\d{1,3}){3}\\b")

/**
 * The part of [word] in [text] that can be a host: without an "@" before it, as in "dig @1.1.1.1", a port the way dig
 * writes it ("1.1.1.1#53"), and the signs of the sentence around it.
 */
internal fun hostIn(text: CharSequence, word: IntRange): IntRange {
    val from = if (text[word.first] == '@' && word.first < word.last) word.first + 1 else word.first
    var to = (from..word.last).firstOrNull { text[it] == '#' && it > from }?.minus(1) ?: word.last
    // "fe80::" is whole with its colons, and "192.168.1.1:" is not.
    while (to > from && text[to] in ".,:;!?" && !(text[to] == ':' && text[to - 1] == ':')) to--
    return from..to
}

/**
 * The rows of the text that [cursor] stands in, which are the ones where one types. A tap there is for the keyboard, so
 * nothing in them looks or works like something to tap.
 */
internal fun typedRows(cursor: Long, lineAt: (number: Long) -> TerminalLine): LongRange {
    var first = cursor
    while (cursor - first < MAX_TYPED_ROWS && lineAt(first).continues) first--
    var last = cursor
    while (last - cursor < MAX_TYPED_ROWS && lineAt(last + 1).continues) last++
    return first..last
}

/** More than any screen has. */
private const val MAX_TYPED_ROWS = 400

/**
 * A device, a domain, or a web address in a [TerminalText].
 *
 * @property cells where it stands there.
 * @property use what can be done with it, next to copying it.
 */
internal class HostInText(val cells: IntRange, val text: String, val use: WordUse)

/**
 * Finds the devices, domains, and web addresses in the text of a terminal, for their looks and for a tap on them. What
 * was found for the last frame is kept, as most of it is in the next one too.
 */
internal class HostFinder {
    private class Found(val text: TerminalText, val hosts: List<HostInText>) {
        /** The columns that the hosts take in each row. */
        val columns: List<List<IntRange>> = List(text.numbers.count()) { mutableListOf<IntRange>() }.also { rows ->
            hosts.forEach { host ->
                text.rowsOf(host.cells).forEach { row -> rows[row] += text.columnsOf(host.cells, row) }
            }
        }
    }

    // By the first row of the text.
    private var known = HashMap<TerminalLine, Found>()

    /** The hosts in [text]. */
    fun find(text: TerminalText): List<HostInText> = found(text).hosts

    private fun found(text: TerminalText) =
        known[text.start]?.takeIf { it.text.isSameAs(text) } ?: Found(text, hostsIn(text))

    /**
     * The columns that are part of a host, for each line of [frame].
     *
     * @param except the numbers of the rows that have none; see [typedRows].
     * @param lineAt gets the rows above and below, where a text goes on that is only partly in there.
     */
    fun columnsIn(
        frame: TerminalFrame,
        except: LongRange,
        lineAt: (number: Long) -> TerminalLine,
    ): List<List<IntRange>> {
        val lines = ArrayDeque(frame.lines)
        var above = 0
        while (above < TerminalText.MAX_ROWS && lines.firstOrNull()?.continues == true) {
            above++
            lines.addFirst(lineAt(frame.first - above))
        }
        for (below in 0 until TerminalText.MAX_ROWS) {
            lines += lineAt(frame.first + frame.lines.size + below).takeIf { it.continues } ?: break
        }
        val next = HashMap<TerminalLine, Found>()
        val result = ArrayList<List<IntRange>>(lines.size)
        while (result.size < lines.size) {
            val from = result.size
            var to = from + 1
            while (to < lines.size && lines[to].continues) to++
            val text = TerminalText(frame.first - above + from, lines.subList(from, to).toList())
            result += if (text.numbers.first in except || text.numbers.last in except) {
                List(to - from) { emptyList() }
            } else {
                found(text).also { next[text.start] = it }.columns
            }
        }
        known = next
        return result.subList(above, above + frame.lines.size)
    }

    private fun hostsIn(text: TerminalText): List<HostInText> {
        val cells = text.cells
        // No address and no domain goes without one of them, and most lines do.
        if (cells.none(::isHostSign)) return emptyList()
        val found = mutableListOf<HostInText>()

        /** Returns whether there was something. */
        fun look(range: IntRange): Boolean {
            // A quick look first, as there are many words.
            if (range.none { isHostSign(cells[it]) } || text.isHidden(range.first)) return false
            val name = text.textIn(range)
            return tappedUse(name)?.let { found += HostInText(range, name, it) } != null
        }

        // The words of everything between what was found as a whole.
        fun lookBetween(from: Int, until: Int) {
            var at = from
            while (at < until) {
                val start = at
                while (at < until && !isWordEnd(cells[at])) at++
                if (at > start) look(hostIn(cells, start until at)) else at++
            }
        }
        var at = 0
        // Web addresses need no blank around them, and a range can have some in it.
        val wholes = WebAddress.findAll(cells) + RangeWithBlanks.findAll(cells)
        wholes.map { it.range }.sortedBy { it.first }.forEach { whole ->
            if (whole.first < at) return@forEach
            lookBetween(at, whole.first)
            // The two ends of a range that is too large for a scan are addresses all the same.
            if (!look(whole)) lookBetween(whole.first, whole.last + 1)
            at = whole.last + 1
        }
        lookBetween(at, cells.length)
        return found
    }

    private fun isHostSign(char: Char) = char == '.' || char == ':'
}
