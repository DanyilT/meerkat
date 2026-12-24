package com.danyt.meerkat.core.ssh

import androidx.compose.runtime.Immutable
import com.danyt.meerkat.core.net.ConnectProblem
import com.danyt.meerkat.core.net.NetworkChoice
import com.danyt.meerkat.core.net.connectProblem
import com.danyt.meerkat.core.net.noticeSilence
import com.danyt.meerkat.core.net.withConnection
import com.danyt.meerkat.core.ssh.SshQuestion.Owner.Purpose
import com.danyt.meerkat.core.storage.KeyLostException
import com.danyt.meerkat.core.storage.asOwner
import com.danyt.meerkat.core.terminal.LiveTerminal
import com.danyt.meerkat.core.terminal.Terminal
import java.io.IOException
import java.net.InetAddress
import java.security.GeneralSecurityException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

enum class SshPhase { Connecting, Connected, Ended }

/**
 * Where a session stands.
 *
 * @property terminal what the server printed. It stays after the end, and while another connection is tried.
 * @property question what the user has to answer before it goes on.
 * @property address the address the host name led to.
 * @property details how the connection is protected, from the login on.
 * @property openedAt when the shell opened, or null while there never was one.
 * @property end how the shell ended, or null when the user ended it.
 * @property problem why there is no shell, after an attempt that did not work.
 * @property problemText what the server said about it.
 */
@Immutable
data class SshState(
    val host: SshHost,
    val terminal: LiveTerminal,
    val phase: SshPhase = SshPhase.Connecting,
    val question: SshQuestion<*>? = null,
    val address: String? = null,
    val details: SshDetails? = null,
    val openedAt: Long? = null,
    val end: ShellEnd? = null,
    val problem: SshProblem? = null,
    val problemText: String? = null,
) {
    /** Whether there is a connection, or going to be one. */
    val isActive: Boolean get() = phase != SshPhase.Ended
}

/** What a session has to know about the device it is on. */
interface SshSurroundings {
    val network: NetworkChoice

    /** Whether there is a screen lock, without which no secret can be kept. */
    fun hasScreenLock(): Boolean

    /** The addresses of [host], or null when reaching them needs the permission that is missing. */
    suspend fun lookUp(host: String): List<InetAddress>?
}

/**
 * One connection to an SSH server, with a shell on its terminal.
 *
 * It does not belong to a screen: it goes on in [scope] while the user looks at something else. What it needs from the
 * user it asks through [SshState.question].
 */
class SshSession(
    val id: String,
    host: SshHost,
    private val store: SshStore,
    private val library: SshLibrary,
    private val surroundings: SshSurroundings,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(SshState(host, LiveTerminal()))
    val state: StateFlow<SshState> = _state.asStateFlow()
    private var job: Job? = null

    // Stands for the connection being made or used. One that was given up can still finish a step after that, on
    // another thread, and must not change anything any more.
    @Volatile
    private var attempt: Attempt? = null

    /** Connects, or connects again after the end. Does nothing while there is a connection. */
    @Synchronized
    fun connect() {
        if (attempt != null) return
        val mine = Attempt()
        attempt = mine
        _state.update {
            it.copy(phase = SshPhase.Connecting, question = null, end = null, problem = null, problemText = null)
        }
        job = scope.launch(Dispatchers.IO) { mine.run() }
    }

    /** The same with changed settings, such as after the user allowed old encryption. */
    fun connect(host: SshHost) {
        _state.update { if (it.isActive && attempt != null) it else it.copy(host = host) }
        connect()
    }

    /** Ends the connection, or stops trying. What was printed stays to be read. */
    @Synchronized
    fun disconnect() {
        if (attempt == null) return
        attempt = null
        job?.cancel()
        _state.update { it.copy(phase = SshPhase.Ended, question = null) }
    }

    /** Sends typed or pasted [text]. A carriage return is the Enter key. */
    fun type(text: String) {
        attempt?.outgoing?.trySend(text.toByteArray(Charsets.UTF_8))
    }

    /** Tells the server the terminal's new size. */
    fun resize(columns: Int, rows: Int) {
        attempt?.size?.value = columns to rows
    }

    private inner class Attempt {
        // Called from the main thread too, so it never waits. A server that stopped reading loses what is typed.
        val outgoing = Channel<ByteArray>(OUTGOING_LIMIT)

        /** The terminal's size, when the server has to be told. Not in line with the text: only the last one counts. */
        val size = MutableStateFlow<Pair<Int, Int>?>(null)

        /** Changes the state, unless this attempt was given up. Called from any thread. */
        fun change(change: (SshState) -> SshState) = _state.update { if (attempt === this) change(it) else it }

        suspend fun run() {
            var end: ShellEnd? = null
            var problem: SshProblem? = null
            var text: String? = null
            try {
                end = connectAndStay()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Anything: the library stumbles over odd things from a server, which must not take the app down.
                problem = problemOf(error)
                text = (error as? SshException)?.text
            }
            synchronized(this@SshSession) {
                change {
                    it.copy(phase = SshPhase.Ended, question = null, end = end, problem = problem, problemText = text)
                }
                if (attempt === this) attempt = null
            }
        }

        private suspend fun connectAndStay(): ShellEnd {
            val book = store.load()
            val host = _state.value.host
            val addresses = lookUp(host)
            return withConnection(addresses, host.port, surroundings.network) { socket ->
                // Keys go out as they are typed.
                socket.tcpNoDelay = true
                socket.noticeSilence()
                val old = _state.value
                val terminal = LiveTerminal(old.terminal.size.first, old.terminal.size.second)
                // Before the first login there is nothing to lose, and the server may have something to say.
                if (old.openedAt == null) change { it.copy(terminal = terminal) }
                val login = Login(host, book, terminal, coroutineContext.job)
                val request = login.request()
                val shell = library.openShell(socket, request, login) { bytes, from, length ->
                    val answer = terminal.receive(bytes.copyOfRange(from, from + length))
                    if (answer != null) type(answer)
                }
                try {
                    change {
                        it.copy(
                            phase = SshPhase.Connected,
                            terminal = terminal,
                            address = socket.inetAddress?.hostAddress,
                            details = shell.details,
                            openedAt = System.currentTimeMillis(),
                        )
                    }
                    if (terminal.size != request.columns to request.rows) size.value = terminal.size
                    val writer = launch {
                        launch { untilBroken { size.filterNotNull().collect { shell.resize(it.first, it.second) } } }
                        untilBroken { for (bytes in outgoing) shell.send(bytes) }
                    }
                    val saver = launch { login.keepPassword() }
                    shell.awaitEnd().also {
                        writer.cancel()
                        saver.cancel()
                    }
                } finally {
                    shell.close()
                }
            }
        }

        private suspend fun lookUp(host: SshHost): List<InetAddress> {
            surroundings.lookUp(host.host)?.let { return it }
            if (!ask(SshQuestion.LocalAccess())) throw SshException(SshProblem.NoLocalAccess)
            return surroundings.lookUp(host.host) ?: throw SshException(SshProblem.NoLocalAccess)
        }

        /** Runs [send] until the connection breaks. The reading side finds out about that too, and ends the session. */
        private suspend fun untilBroken(send: suspend () -> Unit) {
            try {
                send()
            } catch (_: IOException) {
                // Nothing more to send to.
            }
        }

        suspend fun <T> ask(question: SshQuestion<T>): T {
            change { it.copy(question = question) }
            try {
                return question.await()
            } finally {
                change { if (it.question === question) it.copy(question = null) else it }
            }
        }

        /** Answers what comes up while logging in, from what is stored or by asking the user. */
        private inner class Login(
            private val host: SshHost,
            private val book: SshBook,
            private val terminal: LiveTerminal,
            private val job: Job,
        ) : ShellAsks {
            private val key = book.keys.firstOrNull { it.id == host.keyId }
            private val known = book.servers.firstOrNull { it.isAt(host.host, host.port) }
            private var keyUsed = false
            private var passwords = 0

            // The server's own questions so far.
            private val asked = mutableSetOf<List<String>>()

            @Volatile
            private var toKeep: String? = null

            fun request(): ShellRequest {
                val (columns, rows) = terminal.size
                return ShellRequest(
                    host = host.host,
                    port = host.port,
                    user = host.user,
                    columns = columns,
                    rows = rows,
                    terminalName = Terminal.NAME,
                    publicKey = key?.bytes,
                    knownServerKey = known?.bytes,
                    allowOutdated = host.allowOutdated,
                )
            }

            override fun trusts(key: ByteArray): Boolean {
                val shown = KnownServer(
                    host = KnownServer.serverName(host.host),
                    port = host.port,
                    publicKey = encodeKey(key),
                    since = System.currentTimeMillis(),
                )
                if (known?.publicKey == shown.publicKey) return true
                return waitFor {
                    ask(SshQuestion.Server(shown, known)).also { trusted -> if (trusted) store.trust(shown) }
                }
            }

            override fun privateKey(): ByteArray {
                keyUsed = true
                val id = key?.id ?: throw GaveUp()
                return waitFor { asOwner({ confirm(Purpose.UseKey) }) { store.privateKey(id) } } ?: throw GaveUp()
            }

            override fun password(): String {
                if (passwords == 0 && waitFor { store.hasPassword(host) }) {
                    passwords++
                    return waitFor { asOwner({ confirm(Purpose.UsePassword) }) { store.password(host) } }
                        ?: throw GaveUp()
                }
                val question = SshQuestion.Password(
                    refused = passwords > 0,
                    askedMore = asked.isNotEmpty(),
                    keyRefused = key != null && !keyUsed,
                    canSave = book.hosts.any { it.id == host.id } && surroundings.hasScreenLock(),
                )
                val answer = waitFor { ask(question) } ?: throw GaveUp()
                passwords++
                toKeep = answer.password.takeIf { answer.save }
                return answer.password
            }

            private suspend fun confirm(purpose: Purpose) = ask(SshQuestion.Owner(purpose))

            override fun answers(title: String, text: String, questions: List<ShellQuestion>): List<String> {
                val again = !asked.add(questions.map { it.text })
                return waitFor { ask(SshQuestion.Fields(title, text, questions, again)) } ?: throw GaveUp()
            }

            override fun banner(text: String) {
                if (text.isNotBlank()) terminal.show(text.trimEnd().replace("\n", "\r\n") + "\r\n")
            }

            /** Stores the password the user typed, now that the server has taken it. */
            suspend fun keepPassword() {
                val password = toKeep ?: return
                toKeep = null
                try {
                    val kept = asOwner({ confirm(Purpose.SavePassword) }) { store.savePassword(host, password) }
                    if (kept == true) change { it.copy(host = it.host.copy(hasPassword = true)) }
                } catch (_: IOException) {
                    // It is asked for again the next time.
                } catch (_: GeneralSecurityException) {
                    // The same.
                }
            }

            /** Waits on the library's thread for what only a coroutine can do. Ends when the attempt is given up. */
            private fun <T> waitFor(block: suspend () -> T): T {
                // Its own job, so that an error in there goes the way of the library's own errors.
                val waiting = SupervisorJob(job)
                try {
                    return runBlocking(waiting) { block() }
                } catch (error: IOException) {
                    throw CarriedException(error)
                } catch (error: GeneralSecurityException) {
                    throw CarriedException(error)
                } finally {
                    waiting.complete()
                }
            }
        }
    }

    private companion object {
        const val OUTGOING_LIMIT = 1_024
    }
}

/** The user did not want to go on. */
private class GaveUp : RuntimeException()

/** Takes an error of this app through the library, which only lets runtime exceptions pass. */
private class CarriedException(override val cause: Exception) : RuntimeException(cause)

/** What to tell the user about [error], or null when it was their own doing. */
private fun problemOf(error: Exception): SshProblem? = when (error) {
    is GaveUp -> null
    is CarriedException -> problemOf(error.cause)
    is SshException -> error.problem
    is IOException -> connectProblem(error).toSsh()
    is KeyLostException -> SshProblem.SecretLost
    else -> SshProblem.Failed
}

private fun ConnectProblem.toSsh() = when (this) {
    ConnectProblem.UnknownHost -> SshProblem.UnknownHost
    ConnectProblem.Refused -> SshProblem.Refused
    ConnectProblem.Timeout -> SshProblem.Timeout
    ConnectProblem.NoRoute -> SshProblem.NoRoute
    ConnectProblem.Failed -> SshProblem.Failed
}
