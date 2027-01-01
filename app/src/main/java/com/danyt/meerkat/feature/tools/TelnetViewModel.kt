package com.danyt.meerkat.feature.tools

import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.links.HostMemory
import com.danyt.meerkat.core.net.ConnectProblem
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.MAX_PORT
import com.danyt.meerkat.core.net.TelnetCommand
import com.danyt.meerkat.core.net.TelnetOptions
import com.danyt.meerkat.core.net.TelnetSession
import com.danyt.meerkat.core.net.connectProblem
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.terminal.LiveTerminal
import com.danyt.meerkat.core.terminal.TerminalViewState
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where a telnet connection stands. Until it is [Connected] the form is shown, and after that the terminal. */
enum class TelnetPhase { Form, Connecting, Connected, Ended }

/** Who or what ended a telnet connection. [Background] is Android, closing those of apps that are not in front. */
enum class TelnetEnd { Server, User, Broken, Background }

/**
 * What a terminal on the screen is, or was, connected to. The form can change after it.
 *
 * @property address the address the host name resolved to.
 */
@Immutable
data class TelnetRun(val host: String, val port: Int, val startedAt: Long, val address: String?)

/**
 * @property run the connection [terminal] belongs to, or null while there is none.
 * @property terminal what the server printed, from the moment the connection was made. It stays after the end, also
 *   while a new connection is tried, until that one is made.
 * @property view how the user looks at it: text size, scrolling, and selection.
 * @property end why the connection ended.
 * @property problem why the last attempt did not connect.
 * @property needsLocalAccess whether Android's local network permission is missing for this host.
 */
@Immutable
data class TelnetUiState(
    val host: String = "",
    val port: String = TelnetSession.DEFAULT_PORT.toString(),
    val options: TelnetOptions = TelnetOptions(),
    val phase: TelnetPhase = TelnetPhase.Form,
    val run: TelnetRun? = null,
    val terminal: LiveTerminal? = null,
    val view: TerminalViewState? = null,
    val end: TelnetEnd? = null,
    val problem: ConnectProblem? = null,
    val needsLocalAccess: Boolean = false,
) {
    val canConnect: Boolean get() = host.isNotBlank() && port.toIntOrNull() in 1..MAX_PORT

    /** Without a connection, and back at what there was before it was tried: the form, or the text of an old one. */
    internal fun notConnected() = copy(phase = if (terminal == null) TelnetPhase.Form else TelnetPhase.Ended)
}

/** @param host and [port] filled in from the start, as by a link from another tool. */
class TelnetViewModel(
    private val localNetwork: LocalNetwork,
    private val settingsRepository: SettingsRepository,
    reportStore: ReportStore,
    private val memory: HostMemory,
    host: String? = null,
    port: Int? = null,
) : ReportingViewModel(reportStore) {
    private val _state = MutableStateFlow(
        TelnetUiState(host = host.orEmpty(), port = (port ?: TelnetSession.DEFAULT_PORT).toString()),
    )
    val state: StateFlow<TelnetUiState> = _state.asStateFlow()
    private var job: Job? = null
    private var session: TelnetSession? = null
    private var hidden = false
    private var shownAgainAt: Long? = null

    // Stands for the connection being made or used. One that was given up can still finish a step after that, on
    // another thread or in a slow name lookup, and must not change anything any more.
    @Volatile
    private var attempt: Any? = null

    fun setHost(host: String) = _state.update { it.copy(host = host, problem = null) }

    fun setPort(port: String) = _state.update { it.copy(port = port.filter(Char::isDigit).take(5), problem = null) }

    /** Changes how typing is treated, also in the middle of a connection. */
    fun setOptions(options: TelnetOptions) {
        _state.update { it.copy(options = options) }
        session?.options = options
    }

    /** Told when the app leaves the screen and comes back, to explain a connection that did not survive it. */
    fun setHidden(hidden: Boolean) {
        if (this.hidden && !hidden) shownAgainAt = SystemClock.elapsedRealtime()
        this.hidden = hidden
    }

    private fun wasInBackground(): Boolean =
        hidden || shownAgainAt?.let { SystemClock.elapsedRealtime() - it < RETURN_MILLIS } == true

    /** Forgets that the permission is missing, once the screen has asked for it. */
    fun askedForLocalAccess() = _state.update { it.copy(needsLocalAccess = false) }

    /**
     * Connects to the host in the form. [localAccess] says whether the app may reach the local network; without it
     * a local host is not contacted and [TelnetUiState.needsLocalAccess] is set, so the screen can ask.
     */
    fun connect(localAccess: Boolean) {
        val form = _state.value
        val port = form.port.toIntOrNull() ?: return
        if (!form.canConnect || form.phase == TelnetPhase.Connecting || form.phase == TelnetPhase.Connected) return
        val host = form.host.trim()
        val startedAt = System.currentTimeMillis()
        val mine = Any()
        attempt = mine
        _state.update { it.copy(phase = TelnetPhase.Connecting, end = null, problem = null) }
        job = viewModelScope.launch {
            try {
                val addresses = localNetwork.lookUp(host, localAccess)
                if (addresses == null) {
                    change(mine) { it.notConnected().copy(needsLocalAccess = true) }
                    return@launch
                }
                val textSize = settingsRepository.settings.first().terminalTextSize
                val terminal = LiveTerminal()
                val current = TelnetSession(terminal, _state.value.options, localNetwork)
                session = current
                current.run(addresses, port) { address ->
                    memory.used(host)
                    val run = TelnetRun(host, port, startedAt, address.hostAddress)
                    val view = TerminalViewState(textSize ?: TerminalViewState.DEFAULT_TEXT_SIZE)
                    change(mine) {
                        it.copy(phase = TelnetPhase.Connected, run = run, terminal = terminal, view = view)
                    }
                }
                change(mine) { it.copy(phase = TelnetPhase.Ended, end = TelnetEnd.Server) }
            } catch (error: IOException) {
                val end = if (wasInBackground()) TelnetEnd.Background else TelnetEnd.Broken
                change(mine) {
                    if (it.phase == TelnetPhase.Connected) {
                        it.copy(phase = TelnetPhase.Ended, end = end)
                    } else {
                        it.notConnected().copy(problem = connectProblem(error))
                    }
                }
            } finally {
                if (attempt === mine) session = null
            }
        }
    }

    /** Changes the state for the attempt [mine], unless it was given up. Called from any thread. */
    private fun change(mine: Any, change: (TelnetUiState) -> TelnetUiState) =
        _state.update { if (attempt === mine) change(it) else it }

    private fun giveUp() {
        attempt = null
        job?.cancel()
        session = null
    }

    /** Closes the connection, or stops trying. What was printed stays to be read. */
    fun disconnect() {
        giveUp()
        _state.update { it.notConnected().copy(end = TelnetEnd.User) }
    }

    /** Leaves the terminal, back to the form. */
    fun close() {
        giveUp()
        _state.update {
            it.copy(phase = TelnetPhase.Form, run = null, terminal = null, view = null, end = null, problem = null)
        }
    }

    fun type(text: String) {
        session?.type(text)
    }

    fun resize(columns: Int, rows: Int) {
        session?.resize(columns, rows)
    }

    /** Whether the server understands a [TelnetCommand]. Plain services would take one for text. */
    val speaksTelnet: Boolean get() = session?.speaksTelnet == true

    fun send(command: TelnetCommand) {
        session?.send(command)
    }

    /** Remembers the text size for the next terminal. */
    fun setTextSize(size: Float) {
        viewModelScope.launch { settingsRepository.setTerminalTextSize(size) }
    }

    private companion object {
        /** A connection that Android closed is noticed a moment after the app is back. */
        const val RETURN_MILLIS = 5_000L
    }
}
