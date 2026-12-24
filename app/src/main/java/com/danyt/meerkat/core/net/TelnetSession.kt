package com.danyt.meerkat.core.net

import com.danyt.meerkat.core.terminal.LiveTerminal
import com.danyt.meerkat.core.terminal.Terminal
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

/**
 * One telnet connection, shown on [terminal]. Use it once: a new connection takes a new session.
 *
 * Telnet has no encryption. Everything, passwords included, can be read and changed by anyone on the way.
 *
 * @param network picks the network the connection leaves through.
 */
class TelnetSession(
    private val terminal: LiveTerminal,
    options: TelnetOptions = TelnetOptions(),
    private val network: NetworkChoice = NetworkChoice.SystemDefault,
) {
    private val outgoing = Channel<ByteArray>(OUTGOING_LIMIT)

    // That the server has to be told a new size. Not in line with the text: only the last size counts.
    private val resized = Channel<Unit>(Channel.CONFLATED)
    private val line = LineInput()

    // Also the lock for itself, [line], and [keyByKey]: the network thread and the keyboard both use them.
    private val protocol = terminal.size.let { (columns, rows) -> TelnetProtocol(NAMES, columns, rows, ::queue) }

    // Whether every key goes out at once, or lines are put together here.
    private var keyByKey = false

    /** How typing is treated. It can change at any time. */
    var options: TelnetOptions = options
        set(value) {
            synchronized(protocol) {
                field = value
                settle()
            }
        }

    init {
        synchronized(protocol) { settle() }
    }

    /**
     * Connects to the first of [addresses] that answers, tells [onConnected] which one, and stays until the server
     * ends the connection. Throws an [IOException] when it cannot connect or the connection breaks. Cancelling
     * closes the connection at once.
     */
    suspend fun run(addresses: List<InetAddress>, port: Int, onConnected: (InetAddress) -> Unit) {
        withContext(Dispatchers.IO) {
            withConnection(addresses, port, network) { socket ->
                // Keys go out as they are typed.
                socket.tcpNoDelay = true
                socket.noticeSilence()
                // Telnet marks some commands as urgent. Left out of line, their last byte would go missing.
                socket.oobInline = true
                onConnected(socket.inetAddress)
                val writer = launch { write(socket) }
                try {
                    read(socket)
                } finally {
                    writer.cancel()
                }
            }
        }
    }

    private fun read(socket: Socket) {
        val input = socket.getInputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return
            val text = synchronized(protocol) { protocol.receive(buffer, count) }
            val answer = if (text.isEmpty()) null else terminal.receive(text)
            synchronized(protocol) {
                // After the text, which was written before anything the server asked for was in force.
                settle()
                if (answer != null) queue(protocol.encode(answer, options.enter))
            }
        }
    }

    /** Works out who puts lines together now, after the server or the user may have changed it. */
    private fun settle() {
        val before = keyByKey
        keyByKey = when (options.typing) {
            TypingMode.Automatic -> protocol.serverEchoes
            TypingMode.Line -> false
            TypingMode.Key -> true
        }
        terminal.keyByKey = keyByKey
        terminal.tellsSize = protocol.tellsSize
        if (keyByKey == before) return
        // The server goes on with what was typed so far.
        if (keyByKey) line.take().ifEmpty { null }?.let { queue(protocol.encode(it, options.enter)) }
    }

    // Each piece goes out in one write: some servers misread a command or an Enter that arrives in two parts.
    private suspend fun write(socket: Socket) {
        try {
            val output = socket.getOutputStream()
            while (true) {
                // The text comes first when both are there: with it goes the word that this side tells its size at all.
                val bytes = select {
                    outgoing.onReceive { it }
                    resized.onReceive {
                        // Unless the server has taken that back meanwhile.
                        synchronized(protocol) { if (protocol.tellsSize) protocol.sizeMessage() else null }
                    }
                }
                if (bytes != null) output.write(bytes)
            }
        } catch (_: IOException) {
            // The connection broke. The reading side finds out too, and ends the session.
        }
    }

    /** Sends typed or pasted [text]. A carriage return is the Enter key, and code 127 the Backspace key. */
    fun type(text: String) {
        synchronized(protocol) {
            if (keyByKey) {
                val typed = text.replace(BackspaceKey.Delete.code, options.backspace.code)
                queue(protocol.encode(typed, options.enter))
            } else {
                val typed = line.type(text)
                if (typed.show.isNotEmpty()) terminal.show(typed.show)
                if (typed.send.isNotEmpty()) queue(protocol.encode(typed.send, options.enter))
            }
        }
    }

    /** Whether the server has shown that it speaks telnet, so that it understands a [TelnetCommand]. */
    val speaksTelnet: Boolean get() = synchronized(protocol) { protocol.isTelnet }

    /** Sends [command]. False when the other side has not shown that it speaks telnet, and would take it for text. */
    fun send(command: TelnetCommand): Boolean = synchronized(protocol) {
        if (protocol.isTelnet) queue(protocol.encode(command))
        protocol.isTelnet
    }

    /** Tells the server the terminal's new size. */
    fun resize(columns: Int, rows: Int) {
        synchronized(protocol) { if (protocol.resize(columns, rows)) resized.trySend(Unit) }
    }

    /** Called from the main thread too, so it never waits. A server that stopped reading loses what is typed. */
    private fun queue(bytes: ByteArray) {
        outgoing.trySend(bytes)
    }

    companion object {
        /** The usual telnet port. */
        const val DEFAULT_PORT = 23

        /** Names for the terminal, from the most to the least able. */
        private val NAMES = listOf(Terminal.NAME, "xterm", "vt100")
        private const val OUTGOING_LIMIT = 1_024
        private const val BUFFER_BYTES = 16 * 1024
    }
}
