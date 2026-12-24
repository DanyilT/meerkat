package com.danyt.meerkat.core.net

import com.danyt.meerkat.core.terminal.cellWidth
import java.io.ByteArrayOutputStream

/** What the Enter key sends. Servers differ in what they take as the end of a line. */
enum class EnterKey {
    /** Carriage return and line feed: what the telnet standard asks for. */
    CrLf,

    /** Carriage return alone, for devices that take the line feed as a second Enter. */
    Cr,

    /** Line feed alone, for simple text services. */
    Lf,
}

/** What the Backspace key sends. Most systems expect [Delete]; some old ones only know the other. */
enum class BackspaceKey(val code: Char) { Delete('\u007F'), Backspace('\b') }

/** Who puts typed lines together. */
enum class TypingMode {
    /** The server does once it says that it repeats typing, and this side until then. */
    Automatic,

    /** This side: a line is shown and can be corrected while typed, and is sent on Enter. */
    Line,

    /** The server: every key is sent at once. For consoles that never say so, as behind plain serial adapters. */
    Key,
}

/** How a telnet session treats typing. */
data class TelnetOptions(
    val typing: TypingMode = TypingMode.Automatic,
    val enter: EnterKey = EnterKey.CrLf,
    val backspace: BackspaceKey = BackspaceKey.Delete,
)

/** Things telnet can say to a server outside of the text. */
enum class TelnetCommand(internal val code: Int) {
    /** A break signal, as on a serial line. Console servers pass it on; routers use it for password recovery. */
    Break(243),

    /** Stop the program that runs, even if it does not read its input. */
    Interrupt(244),

    /** Throw away the output that is still on its way. */
    AbortOutput(245),

    /** Answer with something, to show that you are there. */
    AreYouThere(246),
}

/**
 * The telnet protocol without a connection (RFC 854 and the option documents): it takes commands out of what the
 * server sends, answers them, and wraps what the user types.
 *
 * It never starts a negotiation, it only answers. So the same client also works with services that are not
 * telnet at all, such as a mail server's port, where a command out of nowhere would be read as text.
 *
 * Few options are agreed to: the server repeating what is typed, sending without turn-taking, 8-bit data, the
 * terminal's name, and its size. All others are refused, among them those that hand over environment variables,
 * the user's name, or a display address.
 *
 * Not safe to use from several threads at once.
 *
 * @param terminals the terminal's names, best first. A server that does not know one asks for the next.
 * @param reply gets the answers to send, in order.
 */
internal class TelnetProtocol(
    private val terminals: List<String>,
    private var columns: Int,
    private var rows: Int,
    private val reply: (ByteArray) -> Unit,
) {
    private enum class State { Text, Command, Option, Details, DetailsCommand }

    private var state = State.Text
    private var verb = 0
    private val details = ByteArrayOutputStream()
    private var afterReturn = false
    private var nextTerminal = 0

    // The options in force, on the server's side and on ours.
    private val theirs = mutableSetOf<Int>()
    private val ours = mutableSetOf<Int>()

    /** Whether the server repeats what is typed. Until it says so, typing has to be shown on this side. */
    val serverEchoes: Boolean get() = ECHO in theirs

    /** Whether the server asked for the terminal's size, and is told when it changes. */
    val tellsSize: Boolean get() = WINDOW_SIZE in ours

    /** Whether the server sent any telnet command so far. Without one it may be some other service. */
    var isTelnet = false
        private set

    /** Reads [length] bytes from the server and returns the text among them. */
    fun receive(bytes: ByteArray, length: Int = bytes.size): ByteArray {
        val text = ByteArrayOutputStream(length)
        for (index in 0 until length) {
            val byte = bytes[index].toInt() and 0xFF
            when (state) {
                State.Text -> when {
                    byte == IAC -> state = State.Command
                    // "Carriage return, zero" is how telnet writes a carriage return on its own.
                    byte == 0 && afterReturn && BINARY !in theirs -> afterReturn = false
                    else -> {
                        text.write(byte)
                        afterReturn = byte == RETURN
                    }
                }
                State.Command -> {
                    state = State.Text
                    if (byte != IAC) isTelnet = true
                    when (byte) {
                        // Doubled, it is a plain byte with this value.
                        IAC -> {
                            text.write(byte)
                            afterReturn = false
                        }
                        WILL, WONT, DO, DONT -> {
                            verb = byte
                            state = State.Option
                        }
                        DETAILS -> {
                            details.reset()
                            state = State.Details
                        }
                        // The rest (go ahead, no operation, data mark, end of record, …) needs nothing done.
                    }
                }
                State.Option -> {
                    state = State.Text
                    negotiate(verb, byte)
                }
                State.Details -> if (byte == IAC) state = State.DetailsCommand else keepDetail(byte)
                State.DetailsCommand -> when (byte) {
                    IAC -> {
                        state = State.Details
                        keepDetail(byte)
                    }
                    DETAILS_END -> {
                        state = State.Text
                        answerDetails(details.toByteArray())
                    }
                    // Not allowed here: the details were cut off, and this is a command of its own.
                    WILL, WONT, DO, DONT -> {
                        verb = byte
                        state = State.Option
                    }
                    else -> state = State.Text
                }
            }
        }
        return text.toByteArray()
    }

    private fun keepDetail(byte: Int) {
        details.write(byte)
        // The end never came. Back to text, or nothing would be shown any more.
        if (details.size() >= MAX_DETAILS) state = State.Text
    }

    // An answer is sent only when something changes, as RFC 1143 explains: answering an agreement with an
    // agreement would make both sides go on forever.
    private fun negotiate(verb: Int, option: Int) {
        when (verb) {
            WILL -> if (option !in theirs) {
                val agreed = option in AcceptedFromServer
                if (agreed) theirs += option
                command(if (agreed) DO else DONT, option)
            }
            WONT -> if (theirs.remove(option)) command(DONT, option)
            DO -> if (option !in ours) {
                val agreed = option in AcceptedFromUs
                if (agreed) ours += option
                command(if (agreed) WILL else WONT, option)
                if (option == WINDOW_SIZE) reply(sizeMessage())
            }
            DONT -> if (ours.remove(option)) command(WONT, option)
        }
    }

    private fun answerDetails(details: ByteArray) {
        // The one question answered here: which terminal is this?
        if (details.size < 2 || details[0].toInt() != TERMINAL_TYPE || details[1].toInt() != SEND) return
        if (TERMINAL_TYPE !in ours) return
        // One name for each question. The last one twice in a row says the list is over; then it starts again.
        val name = terminals.getOrElse(nextTerminal) { terminals.last() }
        nextTerminal = if (nextTerminal >= terminals.size) 0 else nextTerminal + 1
        reply(
            byteArrayOf(IAC.toByte(), DETAILS.toByte(), TERMINAL_TYPE.toByte(), IS.toByte()) +
                name.encodeToByteArray() + byteArrayOf(IAC.toByte(), DETAILS_END.toByte()),
        )
    }

    /** Takes the terminal's new size. True when the server has to be told, with the [sizeMessage]. */
    fun resize(columns: Int, rows: Int): Boolean {
        if (columns == this.columns && rows == this.rows) return false
        this.columns = columns
        this.rows = rows
        return tellsSize
    }

    /** The bytes that tell the server how large the terminal is now. */
    fun sizeMessage(): ByteArray {
        val size = listOf(columns shr 8, columns, rows shr 8, rows).map { it.toByte() }.toByteArray()
        return byteArrayOf(IAC.toByte(), DETAILS.toByte(), WINDOW_SIZE.toByte()) + escape(size) +
            byteArrayOf(IAC.toByte(), DETAILS_END.toByte())
    }

    private fun command(verb: Int, option: Int) = reply(byteArrayOf(IAC.toByte(), verb.toByte(), option.toByte()))

    /** The bytes for [command]. */
    fun encode(command: TelnetCommand): ByteArray = byteArrayOf(IAC.toByte(), command.code.toByte())

    /** The bytes to send for typed [text]. A carriage return in it is the Enter key, sent as [enter] says. */
    fun encode(text: String, enter: EnterKey): ByteArray {
        val end = when {
            enter == EnterKey.Lf -> "\n"
            // 8-bit data is sent as it is, so there a return is just a return. Servers that agreed on that take a
            // line feed after it as a second Enter, and an empty password.
            BINARY in ours -> "\r"
            enter == EnterKey.CrLf -> "\r\n"
            // The zero belongs to telnet. Anything else would pass it on, to a serial device for example.
            isTelnet -> "\r\u0000"
            else -> "\r"
        }
        return escape(text.replace("\r", end).encodeToByteArray())
    }

    /** Doubles the byte that would otherwise start a command. */
    private fun escape(bytes: ByteArray): ByteArray {
        if (bytes.none { it == IAC.toByte() }) return bytes
        val out = ByteArrayOutputStream(bytes.size + 1)
        for (byte in bytes) {
            out.write(byte.toInt())
            if (byte == IAC.toByte()) out.write(IAC)
        }
        return out.toByteArray()
    }

    private companion object {
        const val RETURN = 0x0D

        // Commands. IAC, "interpret as command", starts each one.
        const val DETAILS_END = 240
        const val DETAILS = 250
        const val WILL = 251
        const val WONT = 252
        const val DO = 253
        const val DONT = 254
        const val IAC = 255

        // Options.
        const val BINARY = 0
        const val ECHO = 1
        const val NO_TURNS = 3
        const val TERMINAL_TYPE = 24
        const val WINDOW_SIZE = 31

        // Inside a terminal type exchange.
        const val IS = 0
        const val SEND = 1

        val AcceptedFromServer = setOf(BINARY, ECHO, NO_TURNS)
        val AcceptedFromUs = setOf(BINARY, NO_TURNS, TERMINAL_TYPE, WINDOW_SIZE)

        /** Far more than any option agreed to here has. */
        const val MAX_DETAILS = 256
    }
}

/**
 * Typing while the server does not repeat it: the line is put together here, shown as it is typed, and sent when
 * Enter is pressed. Backspace corrects it before it leaves the device.
 */
internal class LineInput {
    private val line = StringBuilder()

    /**
     * What typing does.
     *
     * @property show what to write on the terminal.
     * @property send what goes to the server, with a carriage return for Enter; empty for nothing yet.
     */
    data class Result(val show: String, val send: String)

    /** Takes typed or pasted [text], which may hold several lines and control characters. */
    fun type(text: String): Result {
        val show = StringBuilder()
        val send = StringBuilder()
        var index = 0
        while (index < text.length) {
            val code = text.codePointAt(index)
            index += Character.charCount(code)
            when {
                code == ENTER -> {
                    send.append(line).append('\r')
                    line.clear()
                    show.append("\r\n")
                }
                code == DELETE || code == BACKSPACE -> show.append(erase(all = false))
                code == ERASE_LINE -> show.append(erase(all = true))
                // An interrupt drops the line and goes out at once; so do the other control keys, after the line.
                code == INTERRUPT -> {
                    line.clear()
                    send.append(code.toChar())
                    show.append("^C\r\n")
                }
                // An arrow or function key, or a mark around pasted text: there is nothing for it to do here.
                code == ESCAPE -> index = endOfSequence(text, index)
                code == TAB -> {
                    line.append(' ')
                    show.append(' ')
                }
                code < SPACE -> {
                    send.append(line).append(code.toChar())
                    line.clear()
                }
                else -> {
                    line.appendCodePoint(code)
                    show.appendCodePoint(code)
                }
            }
        }
        return Result(show.toString(), send.toString())
    }

    /** Where the key sequence ends that started with an escape right before [from]. */
    private fun endOfSequence(text: String, from: Int): Int {
        if (from >= text.length) return from
        // "[", then numbers and signs, then one character that says which key it is. "O" and the key. Or Alt and a key.
        val next = when (text[from]) {
            '[' -> (from + 1 until text.length).firstOrNull { text[it] in '@'..'~' }?.plus(1)
            'O' -> from + 2
            else -> from + 1
        }
        return (next ?: text.length).coerceAtMost(text.length)
    }

    /** Takes what was typed so far without Enter, for when the server starts to handle typing itself. */
    fun take(): String = line.toString().also { line.clear() }

    /** Takes back the last character, with the marks on it, or the whole line. Returns what clears it away. */
    private fun erase(all: Boolean): String {
        val wipe = StringBuilder()
        while (line.isNotEmpty() && (all || wipe.isEmpty())) {
            val last = line.codePointBefore(line.length)
            line.setLength(line.length - Character.charCount(last))
            wipe.append(WIPE.repeat(cellWidth(last)))
        }
        return if (wipe.isEmpty()) "" else REVERSE_WRAP_ON + wipe + REVERSE_WRAP_OFF
    }

    private companion object {
        const val INTERRUPT = 0x03
        const val BACKSPACE = 0x08
        const val TAB = 0x09
        const val ENTER = 0x0D
        const val ERASE_LINE = 0x15
        const val ESCAPE = 0x1B
        const val SPACE = 0x20
        const val DELETE = 0x7F

        /** Back one cell, blank it, and back again. */
        const val WIPE = "\b \b"

        // With this mode on, stepping back from the start of a wrapped line reaches the line above.
        const val REVERSE_WRAP_ON = "\u001B[?45h"
        const val REVERSE_WRAP_OFF = "\u001B[?45l"
    }
}
