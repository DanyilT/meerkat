package com.danyt.meerkat.core.shell

import com.danyt.meerkat.core.terminal.cellWidth
import com.danyt.meerkat.core.text.isHiddenControl

/*
 * Lays text out for a terminal, where every character takes one cell or two. A phone has room for about 45 of them in
 * a row, so nothing here counts on more.
 */

/** [text] without the sequences that colour it. */
internal fun plain(text: String): String = text.replace(Colours, "")

internal val Colours = Regex("\u001B\\[[0-9;]*m")

/** [text] with its colours, but without anything else that a terminal acts on; see [isHiddenControl]. */
internal fun harmless(text: String): String {
    fun Char.stays() = this == '\n' || this == '\t' || !isHiddenControl()
    if (text.all { it.stays() }) return text
    return buildString {
        var at = 0
        while (at < text.length) {
            val colour = if (text[at] == '\u001B') Colours.matchAt(text, at)?.value else null
            if (colour != null) append(colour) else if (text[at].stays()) append(text[at])
            at += colour?.length ?: 1
        }
    }
}

/** How many cells [text] takes on a terminal, whatever its colours. */
internal fun widthOf(text: String): Int {
    val shown = if ('\u001B' in text) plain(text) else text
    var width = 0
    var at = 0
    while (at < shown.length) {
        val code = shown.codePointAt(at)
        width += cellWidth(code)
        at += Character.charCount(code)
    }
    return width
}

/** As much of [text], which has no colours, as fits into [width] cells. */
internal fun cut(text: String, width: Int): String {
    var used = 0
    var at = 0
    while (at < text.length) {
        val code = text.codePointAt(at)
        used += cellWidth(code)
        if (used > width) return text.substring(0, at)
        at += Character.charCount(code)
    }
    return text
}

/** [text], which has no colours, in lines of at most [width] cells, broken between words where that is possible. */
internal fun wrap(text: String, width: Int): List<String> = text.lines().flatMap { line ->
    val lines = mutableListOf<String>()
    var now = ""
    line.split(' ').forEach { word ->
        val longer = if (now.isEmpty()) word else "$now $word"
        if (widthOf(longer) <= width) {
            now = longer
        } else {
            if (now.isNotEmpty()) lines += now
            var rest = word
            while (widthOf(rest) > width) {
                val piece = cut(rest, width.coerceAtLeast(2))
                lines += piece
                rest = rest.substring(piece.length)
            }
            now = rest
        }
    }
    lines + now
}

/** [text] filled up with blanks to [width] cells, on its left with [atEnd]. */
internal fun pad(text: String, width: Int, atEnd: Boolean = false): String {
    val blanks = " ".repeat((width - widthOf(text)).coerceAtLeast(0))
    return if (atEnd) blanks + text else text + blanks
}

/**
 * [rows] as lines whose columns stand below each other. What the last column has too much for the row goes on below
 * it, or on a line of its own where it would have hardly any room.
 *
 * @param width how many cells there are in a row.
 * @param right the columns that line up at their right side, as numbers do.
 */
internal fun aligned(rows: List<List<String>>, width: Int, right: Set<Int> = emptySet()): List<String> {
    if (rows.isEmpty()) return emptyList()
    val count = rows.maxOf { it.size }
    val widths = List(count - 1) { column -> rows.maxOf { row -> row.getOrNull(column)?.let(::widthOf) ?: 0 } }
    val front = widths.sumOf { it + GAP }
    val room = width - front
    return rows.flatMap { row ->
        val start = widths.indices.joinToString("") { column ->
            pad(row.getOrElse(column) { "" }, widths[column], atEnd = column in right) + " ".repeat(GAP)
        }
        val last = row.getOrElse(count - 1) { "" }
        when {
            last.isEmpty() -> listOf(start.trimEnd())
            widthOf(last) <= room || '\u001B' in last -> listOf(start + last)
            room >= LEAST_ROOM -> wrap(last, room).mapIndexed { index, line ->
                if (index == 0) start + line else " ".repeat(front) + line
            }
            else -> listOf(start.trimEnd()) + wrap(last, width - INDENT).map { " ".repeat(INDENT) + it }
        }
    }
}

/** [words] in columns as wide as the longest one, down and then across, as "ls" does it. Ends with a line break. */
internal fun inColumns(words: List<String>, width: Int): String {
    if (words.isEmpty()) return ""
    val cell = words.maxOf(::widthOf) + GAP
    val columns = (width / cell).coerceAtLeast(1)
    val rows = (words.size + columns - 1) / columns
    return (0 until rows).joinToString("\n", postfix = "\n") { row ->
        (row until words.size step rows).joinToString("") { index -> pad(words[index], cell) }.trimEnd()
    }
}

/** Blanks between two columns. */
private const val GAP = 2

/** With less than this for the last column, it is easier to read on a line of its own. */
private const val LEAST_ROOM = 14
private const val INDENT = 4
