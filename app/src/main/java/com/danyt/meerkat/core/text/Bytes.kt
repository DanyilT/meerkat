package com.danyt.meerkat.core.text

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * [bytes] from another device as text to show. UTF-8 is read as such and everything else becomes "�". New lines and
 * tabs are kept; other control characters, and marks that turn the reading direction, show as "·", so nothing
 * goes unnoticed and nothing can pose as other text.
 */
fun readableText(bytes: ByteArray): String = bytes.decodeToString().replace("\r\n", "\n").map { char ->
    if (char.isHiddenControl() && char != '\n' && char != '\t') '·' else char
}.joinToString("")

/** Whether [bytes] are plain text: valid UTF-8 without control characters other than new lines and tabs. */
fun isPlainText(bytes: ByteArray): Boolean = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).none { char ->
        char.isHiddenControl() && char != '\n' && char != '\r' && char != '\t'
    }
} catch (_: CharacterCodingException) {
    false
}

/** [bytes] as pairs of hex digits, such as "48 65 6C". */
fun toHex(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): String =
    (from until to).joinToString(" ") { "%02X".format(bytes[it].toInt() and 0xFF) }

/**
 * [bytes] as a hex listing: on each line the position of its first byte, [perLine] bytes, and the characters they
 * stand for, with "." for those that are not plain ASCII. It lines up only in a fixed-width font.
 */
fun hexListing(bytes: ByteArray, perLine: Int = 8): String = bytes.indices.step(perLine).joinToString("\n") { start ->
    val end = (start + perLine).coerceAtMost(bytes.size)
    val characters = (start until end).joinToString("") { index ->
        val char = bytes[index].toInt().toChar()
        if (char in ' '..'~') char.toString() else "."
    }
    "%04X  %s  %s".format(start, toHex(bytes, start, end).padEnd(perLine * 3 - 1), characters)
}

/**
 * Reads bytes typed as hex, such as "48 65 6c", "0x48,0x65", or "\x48\x65". Null when it is something else or a
 * digit is missing. Empty text gives no bytes.
 */
fun parseHex(text: String): ByteArray? {
    val digits = text.replace("0x", "", ignoreCase = true).replace("\\x", "", ignoreCase = true)
        .filterNot { it.isWhitespace() || it in ",:;-" }
    if (digits.length % 2 != 0 || !digits.all(::isHexDigit)) return null
    return ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/**
 * Formats bytes as they are typed in hex: only hex digits get through, in capitals and in pairs. A space follows
 * every pair typed at the end, so typing goes straight on; bytes pasted in any form [parseHex] knows are regrouped.
 *
 * @param old the text before the change.
 * @param new the text the keyboard asks for.
 * @return the text to show.
 */
fun formatHexInput(old: String, new: String): String {
    val typedAtEnd = new.length == old.length + 1 && new.startsWith(old)
    // Pasted text can have marks in front of each byte.
    val plain = if (typedAtEnd) new else new.replace("0x", "", ignoreCase = true).replace("\\x", "", ignoreCase = true)
    val digits = plain.filter(::isHexDigit).uppercase()
    val grouped = digits.chunked(2).joinToString(" ")
    return if (typedAtEnd && isHexDigit(new.last()) && digits.length % 2 == 0) "$grouped " else grouped
}

private fun isHexDigit(char: Char) = char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F'
