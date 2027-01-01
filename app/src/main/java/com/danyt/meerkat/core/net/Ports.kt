package com.danyt.meerkat.core.net

/**
 * Parses a list of ports typed by the user, such as "22, 80, 8000-8010".
 *
 * Returns the ports sorted and without repeats. Empty text gives an empty list. Returns null when the text is
 * malformed, a port is outside 1 to 65535, a range runs backwards, or there are more than [maxCount] ports.
 */
fun parsePorts(text: String, maxCount: Int = MAX_PORT): List<Int>? {
    if (text.isBlank()) return emptyList()
    val ports = sortedSetOf<Int>()
    for (part in text.split(',')) {
        val piece = part.trim()
        val first = parsePort(piece.substringBefore('-').trim()) ?: return null
        val last = if ('-' in piece) parsePort(piece.substringAfter('-').trim()) ?: return null else first
        // Checked before expanding, so a huge range is refused without building it.
        if (first > last || last - first + 1 > maxCount) return null
        ports += first..last
        if (ports.size > maxCount) return null
    }
    return ports.toList()
}

/** Writes sorted [ports] as [parsePorts] reads them, with ranges where three or more follow each other. */
fun formatPorts(ports: List<Int>): String = buildList {
    var start = 0
    ports.forEachIndexed { index, port ->
        if (ports.getOrNull(index + 1) == port + 1) return@forEachIndexed
        if (index - start >= 2) add("${ports[start]}-$port") else addAll(ports.subList(start, index + 1).map { "$it" })
        start = index + 1
    }
}.joinToString(", ")

private fun parsePort(text: String): Int? {
    if (text.isEmpty() || text.length > 5 || !text.all { it in '0'..'9' }) return null
    return text.toInt().takeIf { it in 1..MAX_PORT }
}

const val MAX_PORT = 65535
