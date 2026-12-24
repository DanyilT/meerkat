package com.danyt.meerkat.core.terminal

/** What a [TerminalParser] finds in the stream, in order. */
internal interface TerminalActions {
    /** A character to show, as a Unicode code point. */
    fun print(code: Int)

    /** A control character, such as carriage return. */
    fun control(code: Int)

    /** An escape sequence without parameters: ESC, an optional [intermediate] character, and [final]. */
    fun escape(intermediate: Char, final: Char)

    /** A control sequence: ESC [, parameters, and a final character. Valid only during the call. */
    fun sequence(sequence: ControlSequence)
}

/**
 * A control sequence with its parameters, such as `ESC [ 1 ; 31 m`.
 *
 * One instance is reused for every sequence, so nothing is allocated while text streams in.
 *
 * @property prefix `?`, `>`, `<`, or `=` right after the bracket, or [NONE].
 * @property intermediate the character between the parameters and [final], or [NONE].
 * @property count how many parameters there are. Zero when none were given.
 */
internal class ControlSequence {
    var prefix: Char = NONE
    var intermediate: Char = NONE
    var final: Char = NONE
    var count: Int = 0
        private set
    private val values = IntArray(MAX_PARAMETERS)
    private val joined = BooleanArray(MAX_PARAMETERS)

    /** Parameter [index], or [default] when it is missing or zero, which mean the same for most sequences. */
    fun orDefault(index: Int, default: Int): Int = this[index].let { if (it == 0) default else it }

    /** Parameter [index], or 0 when it is missing. */
    operator fun get(index: Int): Int = if (index < count) values[index] else 0

    /** Whether parameter [index] belongs to the one before it (written with ":" rather than ";"). */
    fun isJoined(index: Int): Boolean = index < count && joined[index]

    fun clear() {
        prefix = NONE
        intermediate = NONE
        final = NONE
        count = 0
    }

    /** Adds a digit to the last parameter. Values stop growing at [MAX_VALUE], far beyond any screen. */
    fun digit(digit: Int) {
        if (count == 0) open(joined = false)
        val last = count - 1
        if (!overflowed) values[last] = (values[last] * 10 + digit).coerceAtMost(MAX_VALUE)
    }

    /** Starts the next parameter. */
    fun separator(joined: Boolean) {
        if (count == 0) open(joined = false)
        open(joined)
    }

    // More parameters than any real sequence has: the rest are read but dropped.
    private var overflowed = false

    private fun open(joined: Boolean) {
        overflowed = count == MAX_PARAMETERS
        if (overflowed) return
        values[count] = 0
        this.joined[count] = joined
        count++
    }

    companion object {
        const val NONE = '\u0000'
        private const val MAX_PARAMETERS = 32
        private const val MAX_VALUE = 9_999
    }
}

/**
 * Splits what a program sends to a terminal into text, control characters, and escape sequences.
 *
 * It keeps its place between calls, so a character or a sequence may be cut anywhere, as network packets do.
 * Text is UTF-8; bytes that are not come out as "�". Strings that carry commands beyond the screen (window
 * titles, clipboard writes, downloaded fonts) are read to their end and dropped: a device on the other side has
 * no business changing the clipboard or asking the app about itself.
 */
internal class TerminalParser(private val actions: TerminalActions) {
    private enum class State { Text, Escape, EscapeIntermediate, Sequence, SkippedSequence, Command, Skipped }

    private var state = State.Text
    private val sequence = ControlSequence()
    private var intermediate = ControlSequence.NONE

    // The character being put together from UTF-8 bytes: how many are still missing, and the lowest value it
    // may have (a shorter spelling of the same character is not valid).
    private var code = 0
    private var missing = 0
    private var lowest = 0

    /** Reads [length] bytes of [bytes]. */
    fun read(bytes: ByteArray, length: Int = bytes.size) {
        for (index in 0 until length) byte(bytes[index].toInt() and 0xFF)
    }

    /** Forgets anything half read, as after a full reset. */
    fun reset() {
        state = State.Text
        missing = 0
    }

    private fun byte(byte: Int) {
        if (missing > 0) {
            if (byte and 0xC0 == 0x80) {
                code = code shl 6 or (byte and 0x3F)
                missing--
                // Halves of UTF-16 pairs are not characters, and neither is anything past the last code point.
                if (missing == 0) {
                    val valid = code >= lowest && code <= Character.MAX_CODE_POINT && code !in 0xD800..0xDFFF
                    character(if (valid) code else REPLACEMENT)
                }
                return
            }
            // Cut short: the part so far is one unreadable character, and this byte starts something new.
            missing = 0
            character(REPLACEMENT)
        }
        when {
            byte < 0x80 -> character(byte)
            byte in 0xC2..0xDF -> start(byte and 0x1F, missing = 1, lowest = 0x80)
            byte in 0xE0..0xEF -> start(byte and 0x0F, missing = 2, lowest = 0x800)
            byte in 0xF0..0xF4 -> start(byte and 0x07, missing = 3, lowest = 0x10000)
            else -> character(REPLACEMENT)
        }
    }

    private fun start(bits: Int, missing: Int, lowest: Int) {
        code = bits
        this.missing = missing
        this.lowest = lowest
    }

    private fun character(code: Int) {
        when {
            // These start or stop a sequence wherever they appear, even inside another one.
            code == ESC -> {
                state = State.Escape
                intermediate = ControlSequence.NONE
            }
            code == CANCEL || code == SUBSTITUTE -> state = State.Text
            // The 8-bit form of a sequence start is the same as ESC and a letter.
            code in 0x80..0x9F -> {
                state = State.Escape
                intermediate = ControlSequence.NONE
                escape(code - 0x40)
            }
            else -> when (state) {
                State.Text -> if (code < SPACE) actions.control(code) else if (code != DELETE) actions.print(code)
                State.Escape, State.EscapeIntermediate -> escape(code)
                State.Sequence, State.SkippedSequence -> parameter(code)
                State.Command -> if (code == BELL) state = State.Text
                State.Skipped -> Unit
            }
        }
    }

    /** A character after ESC. */
    private fun escape(code: Int) {
        when {
            // Control characters still work in the middle of a sequence.
            code < SPACE -> actions.control(code)
            code in 0x20..0x2F -> {
                intermediate = code.toChar()
                state = State.EscapeIntermediate
            }
            code >= DELETE -> if (code != DELETE) state = State.Text
            state == State.EscapeIntermediate -> {
                state = State.Text
                actions.escape(intermediate, code.toChar())
            }
            else -> when (code.toChar()) {
                '[' -> {
                    sequence.clear()
                    state = State.Sequence
                }
                // Operating system commands end with BEL too; the other strings only with ESC \.
                ']' -> state = State.Command
                'P', 'X', '^', '_' -> state = State.Skipped
                else -> {
                    state = State.Text
                    actions.escape(ControlSequence.NONE, code.toChar())
                }
            }
        }
    }

    /** A character after ESC [. */
    private fun parameter(code: Int) {
        val skipped = state == State.SkippedSequence
        when {
            code < SPACE -> actions.control(code)
            code in 0x40..0x7E -> {
                state = State.Text
                if (!skipped) {
                    sequence.final = code.toChar()
                    actions.sequence(sequence)
                }
            }
            code == DELETE || skipped -> Unit
            // Not something a sequence can hold, so it was not one after all.
            code > DELETE -> state = State.Text
            code in 0x20..0x2F -> sequence.intermediate = code.toChar()
            // After an intermediate only the final character may follow.
            sequence.intermediate != ControlSequence.NONE -> state = State.SkippedSequence
            code in 0x30..0x39 -> sequence.digit(code - 0x30)
            code == ';'.code || code == ':'.code -> sequence.separator(joined = code == ':'.code)
            // < = > ? are only valid right after the bracket.
            sequence.count == 0 && sequence.prefix == ControlSequence.NONE -> sequence.prefix = code.toChar()
            else -> state = State.SkippedSequence
        }
    }

    private companion object {
        const val BELL = 0x07
        const val CANCEL = 0x18
        const val SUBSTITUTE = 0x1A
        const val ESC = 0x1B
        const val SPACE = 0x20
        const val DELETE = 0x7F
        const val REPLACEMENT = 0xFFFD
    }
}
