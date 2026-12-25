package com.danyt.meerkat.feature.tools

import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.net.ConnectProblem
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.MAX_PORT
import com.danyt.meerkat.core.net.NearNetworks
import com.danyt.meerkat.core.net.NetcatEvent
import com.danyt.meerkat.core.net.NetcatLog
import com.danyt.meerkat.core.net.NetcatRecord
import com.danyt.meerkat.core.net.NetcatSession
import com.danyt.meerkat.core.net.NetcatStatus
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.connectProblem
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.text.parseHex
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether this side opens the connection or waits for others. */
enum class NetcatRole { Connect, Listen }

/** What is added to the end of a line of text that is sent. */
enum class LineEnding(val characters: String) { None(""), Lf("\n"), CrLf("\r\n"), Cr("\r") }

/** Why a netcat session did not start. */
enum class NetcatProblem { PortInUse, NoNetwork, NeedsLocalAccess }

/**
 * What a session was started with. The form can change after it.
 *
 * @property host what to connect to, or null when listening.
 */
@Immutable
data class NetcatRun(val protocol: Protocol, val host: String?, val port: Int, val startedAt: Long) {
    val role: NetcatRole get() = if (host == null) NetcatRole.Listen else NetcatRole.Connect
}

/**
 * @property run what the session shown was started with, or null before the first.
 * @property running whether it is still open.
 * @property ownAddresses this device's addresses on its networks, for others to connect to.
 * @property connectProblem and [problem]: why the last session did not start.
 * @property showHex whether data is shown as hex rather than text.
 * @property draft what is typed to be sent, as text or, with [draftHex], as hex.
 * @property sending whether the last piece is still on its way, as when the other side does not read.
 */
@Immutable
data class NetcatUiState(
    val role: NetcatRole = NetcatRole.Connect,
    val protocol: Protocol = Protocol.Tcp,
    val host: String = "",
    val port: String = "",
    val listenPort: String = DEFAULT_LISTEN_PORT.toString(),
    val run: NetcatRun? = null,
    val running: Boolean = false,
    val status: NetcatStatus = NetcatStatus(),
    val record: NetcatRecord = NetcatRecord(),
    val ownAddresses: List<String> = emptyList(),
    val connectProblem: ConnectProblem? = null,
    val problem: NetcatProblem? = null,
    val showHex: Boolean = false,
    val draft: String = "",
    val draftHex: Boolean = false,
    val sending: Boolean = false,
    val ending: LineEnding = LineEnding.Lf,
) {
    /** The port in the form, or null while it is not a valid one. */
    val validPort: Int?
        get() = when (role) {
            NetcatRole.Connect -> port.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
            NetcatRole.Listen -> listenPort.toIntOrNull()?.takeIf { it in NetcatSession.MIN_LISTEN_PORT..MAX_PORT }
        }

    val canStart: Boolean get() = validPort != null && (role == NetcatRole.Listen || host.isNotBlank())

    /** What would be sent now, or null while that is nothing or not valid. Over UDP an empty packet is something. */
    val draftBytes: ByteArray?
        get() {
            val bytes = if (draftHex) parseHex(draft) else (draft + ending.characters).encodeToByteArray()
            return bytes?.takeIf { it.isNotEmpty() || run?.protocol == Protocol.Udp }
        }

    companion object {
        const val DEFAULT_LISTEN_PORT = 5000
    }
}

/** @param host with its [port] and [protocol], filled in from the start, as by a link from another tool. */
class NetcatViewModel(
    private val localNetwork: LocalNetwork,
    reportStore: ReportStore,
    host: String? = null,
    port: Int? = null,
    protocol: Protocol = Protocol.Tcp,
) : ReportingViewModel(reportStore) {
    private val _state = MutableStateFlow(
        NetcatUiState(host = host.orEmpty(), port = port?.toString().orEmpty(), protocol = protocol),
    )
    val state: StateFlow<NetcatUiState> = _state.asStateFlow()
    private var job: Job? = null
    private var session: NetcatSession? = null
    private var log: NetcatLog? = null

    fun setRole(role: NetcatRole) = form { it.copy(role = role) }
    fun setProtocol(protocol: Protocol) = form { it.copy(protocol = protocol) }
    fun setHost(host: String) = form { it.copy(host = host) }
    fun setPort(port: String) = form { it.copy(port = port.filter(Char::isDigit).take(5)) }
    fun setListenPort(port: String) = form { it.copy(listenPort = port.filter(Char::isDigit).take(5)) }

    /** Forgets why the last session did not start, as after an edit or once the screen has acted on it. */
    fun clearProblem() = form { it }

    private fun form(change: (NetcatUiState) -> NetcatUiState) =
        _state.update { change(it).copy(problem = null, connectProblem = null) }

    fun setShowHex(hex: Boolean) = _state.update { it.copy(showHex = hex) }
    fun setDraft(draft: String) = _state.update { it.copy(draft = draft) }
    fun setDraftHex(hex: Boolean) = _state.update {
        // A tap on the one that is chosen must not cost the text.
        if (hex == it.draftHex) it else it.copy(draftHex = hex, draft = "")
    }
    fun setEnding(ending: LineEnding) = _state.update { it.copy(ending = ending) }

    /**
     * Connects or starts to listen, as the form says. [localAccess] says whether the app may reach the local network;
     * where that is needed and missing, [NetcatProblem.NeedsLocalAccess] is set, so the screen can ask.
     */
    fun start(localAccess: Boolean) {
        val form = _state.value
        val port = form.validPort ?: return
        if (!form.canStart || form.running) return
        val host = form.host.trim().takeIf { form.role == NetcatRole.Connect }
        // Who connects to a listening port is on the local network, so that always needs the permission.
        if (host == null && !localAccess) {
            _state.update { it.copy(problem = NetcatProblem.NeedsLocalAccess) }
            return
        }
        val log = NetcatLog()
        val session = NetcatSession(log, localNetwork)
        this.log = log
        this.session = session
        _state.update {
            it.copy(
                run = NetcatRun(form.protocol, host, port, System.currentTimeMillis()),
                running = true,
                status = session.status.value,
                record = NetcatRecord(),
                ownAddresses = emptyList(),
                problem = null,
                connectProblem = null,
            )
        }
        job = viewModelScope.launch {
            val watching = launch { watch(log, session) }
            try {
                if (host != null) {
                    val addresses = localNetwork.lookUp(host, localAccess)
                    if (addresses == null) {
                        _state.update { it.copy(run = null, problem = NetcatProblem.NeedsLocalAccess) }
                        return@launch
                    }
                    val group = withContext(Dispatchers.IO) { localNetwork.near().isGroup(addresses.first()) }
                    session.connect(form.protocol, addresses, port, group)
                } else {
                    val near = withContext(Dispatchers.IO) { localNetwork.near() }
                    if (near.addresses.isEmpty()) {
                        _state.update { it.copy(run = null, problem = NetcatProblem.NoNetwork) }
                        return@launch
                    }
                    _state.update { it.copy(ownAddresses = near.shownAddresses()) }
                    session.listen(form.protocol, port, Doorkeeper(near)::admit)
                }
            } catch (error: IOException) {
                failed(error, log, started = session.status.value.phase != NetcatStatus.Phase.Opening)
            } finally {
                watching.cancel()
                this@NetcatViewModel.session = null
                _state.update { it.copy(running = false, record = log.record(), status = NetcatStatus()) }
            }
        }
    }

    /** This device's addresses to type on another one. Those of IPv6 only when there are no others. */
    private fun NearNetworks.shownAddresses(): List<String> =
        addresses.filterIsInstance<Inet4Address>()
            .ifEmpty { addresses.filterNot { it.isLinkLocalAddress } }
            .mapNotNull { it.hostAddress?.substringBefore('%') }

    /** Decides who may use the port. The networks can change meanwhile, so they are read again now and then. */
    private inner class Doorkeeper(private var near: NearNetworks) {
        private var readAt = SystemClock.elapsedRealtime()

        fun admit(peer: InetAddress, at: InetAddress?): Boolean {
            // Not for every packet: there can be thousands of them in a second.
            val now = SystemClock.elapsedRealtime()
            if (now - readAt > NETWORKS_VALID_MILLIS) {
                near = localNetwork.near()
                readAt = now
            }
            return near.admit(peer, at)
        }
    }

    private fun failed(error: IOException, log: NetcatLog, started: Boolean) {
        when {
            // It worked until now.
            started -> log.note(NetcatEvent.Lost)
            _state.value.run?.role == NetcatRole.Listen ->
                _state.update { it.copy(run = null, problem = NetcatProblem.PortInUse) }
            else -> _state.update { it.copy(run = null, connectProblem = connectProblem(error)) }
        }
    }

    /** Copies the log into the state a few times a second at most, however fast data comes in. */
    private suspend fun watch(log: NetcatLog, session: NetcatSession) {
        combine(log.changes, session.status) { _, status -> status }.conflate().collect { status ->
            _state.update { it.copy(record = log.record(), status = status) }
            delay(REFRESH_MILLIS)
        }
    }

    /** Closes the connection or the port. The log stays. */
    fun stop() {
        job?.cancel()
    }

    /**
     * Called when the app leaves the screen. A port open to the network closes then, because nobody would see who
     * uses it.
     */
    fun leaveScreen() {
        if (_state.value.running && _state.value.run?.role == NetcatRole.Listen) {
            log?.note(NetcatEvent.Hidden)
            stop()
        }
    }

    /** Sends what is typed, then empties the field. */
    fun send() {
        val state = _state.value
        val bytes = state.draftBytes ?: return
        val session = session ?: return
        if (state.sending || !state.status.canSend) return
        _state.update { it.copy(sending = true) }
        viewModelScope.launch {
            val sent = session.send(bytes)
            // What was typed meanwhile stays.
            _state.update { it.copy(sending = false, draft = if (sent && it.draft == state.draft) "" else it.draft) }
        }
    }

    fun finishSending() {
        val session = session ?: return
        viewModelScope.launch { session.finishSending() }
    }

    /** Disconnects the device that is connected to the port, and waits for the next one. */
    fun letGo() {
        session?.letGo()
    }

    /** Sends to [peer] from now on, when several devices wrote to the port. */
    fun answer(peer: String) {
        session?.answer(peer)
    }

    private companion object {
        const val REFRESH_MILLIS = 100L
        const val NETWORKS_VALID_MILLIS = 5_000L
    }
}
