package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.BackspaceKey
import com.danyt.meerkat.core.net.Doorkeeper
import com.danyt.meerkat.core.net.EnterKey
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.MAX_PORT
import com.danyt.meerkat.core.net.NetcatEvent
import com.danyt.meerkat.core.net.NetcatLog
import com.danyt.meerkat.core.net.NetcatNote
import com.danyt.meerkat.core.net.NetcatSession
import com.danyt.meerkat.core.net.NetcatStatus
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.TelnetOptions
import com.danyt.meerkat.core.net.TelnetSession
import com.danyt.meerkat.core.net.TypingMode
import com.danyt.meerkat.core.net.shownAddresses
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellArguments
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellOption
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments
import com.danyt.meerkat.core.shell.line
import com.danyt.meerkat.core.shell.misused
import com.danyt.meerkat.core.text.describe
import com.danyt.meerkat.core.text.hexListing
import com.danyt.meerkat.core.text.readableText
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

/** "telnet": a connection in this very terminal, until Ctrl+] is pressed or the server ends it. */
class TelnetCommand(private val network: LocalNetwork) : ShellCommand(
    name = "telnet",
    group = CommandGroup.Connections,
    summary = R.string.shell_telnet,
    usage = listOf("telnet host", "telnet host port"),
    about = R.string.shell_telnet_about,
    options = listOf(Typing, Enter, Backspace),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        arguments.atMost(2)
        val host = arguments.rest.firstOrNull() ?: throw misused(R.string.shell_no_host)
        val port = arguments.rest.getOrNull(1)?.let(::portOf) ?: TelnetSession.DEFAULT_PORT
        if (!call.output.isTerminal || call.input != null) throw ShellException(R.string.shell_only_here)
        val options = TelnetOptions(
            typing = arguments.choice(Typing, TypingMode.entries) ?: TypingMode.Automatic,
            enter = arguments.choice(Enter, EnterKey.entries) ?: EnterKey.CrLf,
            backspace = arguments.choice(Backspace, BackspaceKey.entries) ?: BackspaceKey.Delete,
        )
        val addresses = call.lookUpAll(network, host)
        call.say(call.text(R.string.tool_connecting, host, port))
        // What is on a device's console, such as its configuration, is nobody else's business.
        call.desk.hide()
        val session = TelnetSession(call.desk.terminal, options, network)
        val left = CompletableDeferred<Unit>()
        val ended = call.desk.withKeys(
            onType = { keys ->
                if (LEAVE in keys) left.complete(Unit) else session.type(keys)
            },
            onResize = session::resize,
        ) {
            coroutineScope {
                val running = async {
                    session.run(addresses, port) {
                        call.desk.terminal.show(call.dim(call.text(R.string.shell_telnet_connected)) + "\r\n")
                    }
                }
                select {
                    running.onAwait { R.string.tool_telnet_closed }
                    left.onAwait {
                        running.cancel()
                        R.string.tool_telnet_disconnected
                    }
                }
            }
        }
        if (!call.desk.terminal.atRowStart) call.line()
        call.line(call.dim(call.text(ended)))
        return ShellStatus.OK
    }

    /** The one of [choices] that was given for [option], or null when it was not given. */
    private fun <T : Enum<T>> ShellArguments.choice(option: ShellOption, choices: List<T>): T? {
        val word = value(option) ?: return null
        return choices.firstOrNull { it.name.equals(word, ignoreCase = true) }
            ?: throw misused(R.string.shell_settings_bad, word, choices.joinToString(", ") { it.name.lowercase() })
    }

    override fun suggest(words: List<String>, known: KnownNames) = known.hosts

    private companion object {
        val Typing = ShellOption("--typing", value = "how", about = R.string.shell_telnet_typing)
        val Enter = ShellOption("--enter", value = "what", about = R.string.shell_telnet_enter)
        val Backspace = ShellOption("--backspace", value = "what", about = R.string.shell_telnet_backspace)

        /** Ctrl+], as in every telnet program. */
        const val LEAVE = '\u001D'
    }
}

/** "nc": raw data over TCP or UDP, from the keyboard or from another command. */
class NetcatCommand(private val network: LocalNetwork, private val scan: ScanCommand) : ShellCommand(
    name = "nc",
    group = CommandGroup.Connections,
    summary = R.string.shell_nc,
    usage = listOf("nc host port", "nc -l port", "nc -z host ports"),
    about = R.string.shell_nc_about,
    options = listOf(Listen, Keep, Udp, CrLf, Hex, Check, Port, Idle, Verbose, NoNames),
    aliases = listOf("netcat", "ncat"),
) {
    // A port that is open to the network is only there while someone sees who uses it.
    override val inBackground: Boolean get() = false

    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        arguments.atMost(2)
        val words = arguments.rest
        val protocol = if (arguments.has(Udp)) Protocol.Udp else Protocol.Tcp
        if (arguments.has(Check)) {
            if (words.size < 2) throw misused(R.string.shell_nc_no_port)
            val wanted = listOfNotNull("-sU".takeIf { protocol == Protocol.Udp }, "-p", words[1], words[0])
            return scan.run(with(call) { ShellCall(scan, name, wanted, output, error, null, resources, desk) })
        }
        val talk = Talk(
            call = call,
            protocol = protocol,
            ending = if (arguments.has(CrLf)) "\r\n" else "\n",
            showsHex = arguments.has(Hex),
            // Between other commands only what goes wrong is worth a word.
            tellsAll = arguments.has(Verbose) || (call.input == null && call.output.isTerminal),
        )
        val idle = arguments.seconds(Idle, 1.0..3_600.0)
        if (arguments.has(Listen)) {
            arguments.atMost(1)
            val port = portOf(arguments.value(Port) ?: words.firstOrNull() ?: throw misused(R.string.shell_nc_no_port))
            if (port < NetcatSession.MIN_LISTEN_PORT) throw ShellException(R.string.tool_netcat_low_port)
            call.needLocalNetwork()
            val near = withContext(Dispatchers.IO) { network.near() }
            if (near.addresses.isEmpty()) throw ShellException(R.string.tool_netcat_no_network)
            val shown = near.shownAddresses().joinToString(", ") { call.text(R.string.report_host_port, it, port) }
            call.error.line(call.dim(call.text(R.string.tool_netcat_from_there, shown)))
            val admit = Doorkeeper(near, network::near)::admit
            return talk.run(idle, failed = R.string.tool_netcat_port_in_use) { session ->
                // Over UDP nobody ever says that they are done.
                if (protocol == Protocol.Udp || arguments.has(Keep)) {
                    session.listen(protocol, port, admit)
                } else {
                    talk.untilFirstHasLeft { session.listen(protocol, port, admit) }
                }
            }
        }
        val host = words.firstOrNull() ?: throw misused(R.string.shell_no_host)
        val port = portOf(words.getOrNull(1) ?: throw misused(R.string.shell_nc_no_port))
        val addresses = call.lookUpAll(network, host)
        val group = withContext(Dispatchers.IO) { network.near().isGroup(addresses.first()) }
        return talk.run(idle) { it.connect(protocol, addresses, port, group) }
    }

    /** One conversation: what is typed or piped in goes out, and what comes in is printed. */
    private inner class Talk(
        private val call: ShellCall,
        private val protocol: Protocol,
        private val ending: String,
        private val showsHex: Boolean,
        private val tellsAll: Boolean,
    ) {
        // What came in and what happened, in that order.
        private val pieces = Channel<Piece>(PIECES)
        private val log = NetcatLog()
        private var lastNote = -1L

        // Waiting here makes the other side wait, so nothing gets lost however slow the output is.
        private val session = NetcatSession(log, network) { bytes ->
            // What has happened before it comes first, such as that someone has connected.
            passNotes()
            pieces.trySendBlocking(Piece.Data(bytes))
        }

        /**
         * Runs [conversation] until both sides are done.
         *
         * @param idle ends it when nothing has happened for so many milliseconds.
         * @param failed what to say when it could not begin, or null for the reason that Android gives.
         */
        suspend fun run(idle: Long?, failed: Int? = null, conversation: suspend (NetcatSession) -> Unit): Int {
            try {
                coroutineScope {
                    val printing = launch {
                        try {
                            print()
                        } finally {
                            // Whoever still waits to hand something over must not wait for ever.
                            pieces.cancel()
                        }
                    }
                    val noting = launch { log.changes.collect { passNotes() } }
                    val helpers = listOfNotNull(
                        launch { send() },
                        // What comes from another command is sent to its end.
                        if (call.input == null) launch { finish() } else null,
                        idle?.let { launch { watch(it) } },
                    )
                    conversation(session)
                    noting.cancelAndJoin()
                    passNotes()
                    pieces.close()
                    printing.join()
                    helpers.forEach { it.cancel() }
                }
            } catch (_: IdleException) {
                // Not even a connection, in all that time.
                val opening = session.status.value.phase == NetcatStatus.Phase.Opening
                if (opening) throw ShellException(R.string.tool_connect_timeout)
                return ShellStatus.OK
            } catch (error: IOException) {
                if (session.status.value.phase != NetcatStatus.Phase.Opening) throw ShellException(R.string.netcat_lost)
                throw if (failed != null) ShellException(failed) else error
            }
            return ShellStatus.OK
        }

        /** Runs [listening], which would go on for ever, until the first one who came has left again. */
        suspend fun untilFirstHasLeft(listening: suspend () -> Unit) = coroutineScope {
            val job = launch { listening() }
            log.changes.first { log.record().entries.any { it is NetcatNote && it.event == NetcatEvent.Left } }
            job.cancelAndJoin()
        }

        private suspend fun print() {
            val whole = WholeCharacters()
            for (piece in pieces) {
                when (piece) {
                    is Piece.Note -> call.error.line(call.dim(piece.text))
                    is Piece.Data if showsHex -> call.line(hexListing(piece.bytes))
                    // Another command gets every byte as it is. On the screen, none of them may do anything.
                    is Piece.Data -> call.output.write(
                        if (call.output.isTerminal) {
                            readableText(whole.add(piece.bytes)).encodeToByteArray()
                        } else {
                            piece.bytes
                        },
                    )
                }
            }
        }

        /** Hands on what the log says has happened since the last time. */
        @Synchronized
        private fun passNotes() {
            log.record().entries.filter { it.id > lastNote }.forEach { entry ->
                lastNote = entry.id
                // That this side is done is no news to the user.
                if (entry !is NetcatNote || entry.event == NetcatEvent.WeFinished) return@forEach
                if (tellsAll || entry.event in Problems) {
                    pieces.trySendBlocking(Piece.Note(call.resources.describe(entry)))
                }
            }
        }

        /** Has nothing more to say either once the other side is done, which ends the conversation. */
        private suspend fun finish() {
            session.status.collect { if (it.theyFinished && !it.weFinished) session.finishSending() }
        }

        private suspend fun send() {
            val input = call.input
            while (true) {
                val bytes = if (input != null) {
                    input.read()
                } else {
                    call.desk.readLine()?.let { (it + ending).encodeToByteArray() }
                } ?: break
                // While this device listens, there may be nobody yet.
                session.status.first { it.canSend }
                session.send(bytes)
            }
            session.status.first { it.phase == NetcatStatus.Phase.Open }
            if (protocol == Protocol.Tcp) session.finishSending()
        }

        private suspend fun watch(idle: Long) {
            log.changes.collectLatest {
                delay(idle)
                throw IdleException()
            }
        }
    }

    private class IdleException : Exception()

    /** Something to print during a conversation. */
    private sealed interface Piece {
        class Data(val bytes: ByteArray) : Piece
        class Note(val text: String) : Piece
    }

    override fun suggest(words: List<String>, known: KnownNames) = known.hosts

    private companion object {
        val Listen = ShellOption("-l", about = R.string.shell_nc_listen)
        val Keep = ShellOption("-k", about = R.string.shell_nc_keep)
        val Udp = ShellOption("-u", about = R.string.shell_nc_udp)
        val CrLf = ShellOption("-C", about = R.string.shell_nc_crlf)
        val Hex = ShellOption("-x", about = R.string.shell_nc_hex)
        val Check = ShellOption("-z", about = R.string.shell_nc_check)
        val Port = ShellOption("-p", value = "port", about = R.string.shell_nc_port)
        val Idle = ShellOption("-w", value = "seconds", about = R.string.shell_nc_idle)

        // Known from other versions. Here it always says what happens, and never looks up names of others.
        val Verbose = ShellOption("-v", about = R.string.shell_nc_verbose)
        val NoNames = ShellOption("-n", about = R.string.shell_no_names)
        val Problems = setOf(
            NetcatEvent.NobodyThere,
            NetcatEvent.Busy,
            NetcatEvent.NotLocal,
            NetcatEvent.NotSent,
            NetcatEvent.Lost,
        )
        const val PIECES = 32
    }
}

/** Puts characters and line ends together that the network has cut in two. */
internal class WholeCharacters {
    private var rest = ByteArray(0)

    /** Everything up to the last whole character of what was left and [bytes]. */
    fun add(bytes: ByteArray): ByteArray {
        val all = rest + bytes
        val end = all.size - unfinished(all)
        rest = all.copyOfRange(end, all.size)
        return all.copyOf(end)
    }

    /** How many bytes at the end of [bytes] begin something that goes on. */
    private fun unfinished(bytes: ByteArray): Int {
        if (bytes.lastOrNull() == '\r'.code.toByte()) return 1
        for (back in 1..minOf(LONGEST - 1, bytes.size)) {
            val byte = bytes[bytes.size - back].toInt() and 0xFF
            val length = when {
                byte >= 0xF0 -> 4
                byte >= 0xE0 -> 3
                byte >= 0xC0 -> 2
                byte >= 0x80 -> continue
                else -> 1
            }
            return if (length > back) back else 0
        }
        return 0
    }

    private companion object {
        /** How many bytes a character takes at most in UTF-8. */
        const val LONGEST = 4
    }
}

/** The port in [text]. Ends the command when it is none. */
internal fun portOf(text: String): Int = text.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
    ?: throw misused(R.string.shell_bad_number, text, 1, MAX_PORT)
