package com.danyt.meerkat.feature.ssh

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.links.HostMemory
import com.danyt.meerkat.core.net.MAX_PORT
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.ssh.MAX_SSH_NAME
import com.danyt.meerkat.core.ssh.SSH_PORT
import com.danyt.meerkat.core.ssh.SshBook
import com.danyt.meerkat.core.ssh.SshHost
import com.danyt.meerkat.core.ssh.SshSession
import com.danyt.meerkat.core.ssh.SshSessions
import com.danyt.meerkat.core.ssh.SshState
import com.danyt.meerkat.core.ssh.SshStore
import com.danyt.meerkat.core.ssh.parseTypedServer
import com.danyt.meerkat.core.terminal.TerminalViewState
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * @property book what is stored, or null until it has been read.
 * @property sessions the open sessions, with where they stand.
 * @property unreadable what is stored cannot be read at the moment.
 */
@Immutable
data class SshUiState(
    val book: SshBook? = null,
    val sessions: List<Pair<SshSession, SshState>> = emptyList(),
    val unreadable: Boolean = false,
)

/** The list of servers and open sessions. */
class SshViewModel(private val store: SshStore, private val sessions: SshSessions) : ViewModel() {
    private val unreadable = MutableStateFlow(false)
    val state: StateFlow<SshUiState> = combine(store.book, sessions.states, unreadable, ::SshUiState)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            SshUiState(store.book.value, sessions.all.value.map { it to it.state.value }),
        )

    init {
        load()
    }

    /** Reads what is stored, also again after that did not work. */
    fun load() {
        viewModelScope.launch {
            unreadable.value = try {
                store.load()
                false
            } catch (_: IOException) {
                true
            }
        }
    }

    /** The session with [host] to look at: the one there is, or else a new one. */
    fun open(host: SshHost): SshSession =
        sessions.all.value.lastOrNull { it.state.value.run { isActive && this.host.id == host.id } }
            ?: sessions.open(host)

    fun close(session: SshSession) = sessions.close(session)
}

/**
 * The form for a server.
 *
 * @property host what is filled in so far.
 * @property isNew whether it is not stored yet.
 * @property remember for a new one: whether to store it.
 * @property failed reading or storing it did not work.
 */
@Immutable
data class SshHostUiState(
    val host: SshHost,
    val port: String = host.port.toString(),
    val isNew: Boolean = true,
    val remember: Boolean = true,
    val failed: Boolean = false,
) {
    private val portNumber: Int? get() = port.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
    val isValid: Boolean
        get() = split().run { host.host.isNotBlank() && host.user.isNotBlank() && portNumber != null }

    /** Puts the parts of a host such as "admin@192.168.1.1:2222" into the fields they belong to. */
    internal fun split(): SshHostUiState {
        val typed = parseTypedServer(host.host)
        if (typed.host.isEmpty()) return this
        return copy(
            host = host.copy(host = typed.host, user = typed.user ?: host.user),
            port = typed.port?.toString() ?: port,
        )
    }

    internal fun complete(): SshHost = split().run {
        host.copy(
            host = host.host.trim(),
            user = host.user.trim(),
            name = host.name.trim(),
            port = portNumber ?: SSH_PORT,
        )
    }
}

/**
 * Adds or changes a server.
 *
 * @param id the stored server to change, or null.
 * @param address fills in a new one with this host and [port]. If there is a stored one with the same address, that
 *   one is shown.
 */
class SshHostViewModel(
    private val store: SshStore,
    private val sessions: SshSessions,
    val memory: HostMemory,
    id: String?,
    address: String?,
    port: Int?,
) : ViewModel() {
    private val _state = MutableStateFlow<SshHostUiState?>(null)

    // Storing takes a moment, in which a second tap must not do it all again.
    private var busy = false

    /** The form, or null until the stored servers have been read. */
    val state: StateFlow<SshHostUiState?> = _state.asStateFlow()
    val book: StateFlow<SshBook?> = store.book

    init {
        viewModelScope.launch {
            var failed = false
            val hosts = try {
                store.load().hosts
            } catch (_: IOException) {
                failed = true
                emptyList()
            }
            val stored = hosts.firstOrNull { it.id == id }
                ?: hosts.firstOrNull { address != null && it.host == address && it.port == (port ?: SSH_PORT) }
            val new = SshHost(UUID.randomUUID().toString(), host = address.orEmpty(), port = port ?: SSH_PORT)
            _state.value = SshHostUiState(stored ?: new, isNew = stored == null, failed = failed)
        }
    }

    private fun change(change: (SshHostUiState) -> SshHostUiState) =
        _state.update { form -> form?.let { change(it).copy(failed = false) } }

    /**
     * Takes the host as typed. A pasted "admin@192.168.1.1:2222" fills in the other fields as well. One that is typed
     * does so when the field is left: a field that changes under the fingers can lose the next key.
     */
    fun setHost(text: String) = change { form ->
        val changed = form.copy(host = form.host.copy(host = text))
        if (text.length - form.host.host.length > 1) changed.split() else changed
    }

    fun leaveHost() = change { it.split() }

    fun setPort(text: String) = change { it.copy(port = text.filter(Char::isDigit).take(5)) }
    fun setUser(text: String) = change { it.copy(host = it.host.copy(user = text)) }
    fun setName(text: String) = change { it.copy(host = it.host.copy(name = text.take(MAX_SSH_NAME))) }
    fun setKey(id: String?) = change { it.copy(host = it.host.copy(keyId = id)) }
    fun setAllowOutdated(allow: Boolean) = change { it.copy(host = it.host.copy(allowOutdated = allow)) }
    fun setRemember(remember: Boolean) = change { it.copy(remember = remember) }

    /** Stores the server, then calls [onDone]. */
    fun save(onDone: () -> Unit) = store(onDone) { store.saveHost(it) }

    /** Connects, after storing the server if the user wants that. [onDone] gets the session. */
    fun connect(onDone: (SshSession) -> Unit) {
        val form = _state.value ?: return
        var session: SshSession? = null
        store({ session?.let(onDone) }) { host ->
            if (form.remember || !form.isNew) store.saveHost(host)
            session = sessions.open(host)
        }
    }

    fun forgetPassword() {
        store({ change { it.copy(host = it.host.copy(hasPassword = false)) } }) { store.forgetPassword(it.id) }
    }

    fun delete(onDone: () -> Unit) = store(onDone) { store.deleteHost(it.id) }

    private fun store(onDone: () -> Unit, block: suspend (SshHost) -> Unit) {
        val form = _state.value ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val typed = form.complete()
                // A server typed in once more is the one that is there already, with its saved password.
                val known = if (form.isNew && form.remember) store.load().twinOf(typed) else null
                block(known ?: typed)
                onDone()
            } catch (_: IOException) {
                _state.update { it?.copy(failed = true) }
            } finally {
                busy = false
            }
        }
    }
}

/** One session on the screen. */
class SshSessionViewModel(
    private val sessions: SshSessions,
    private val store: SshStore,
    private val settingsRepository: SettingsRepository,
    reportStore: ReportStore,
    id: String,
) : ReportingViewModel(reportStore) {
    private val session: SshSession? = sessions[id]

    /** Null when there is no such session any more, as after Android has ended the app. */
    val state: StateFlow<SshState>? = session?.state

    /** The size of the text. */
    val textSize: StateFlow<Float> =
        settingsRepository.state(viewModelScope) { it.terminalTextSize ?: TerminalViewState.DEFAULT_TEXT_SIZE }

    /** Whether the user has never been told what the notification is for. */
    val explainsNotification: StateFlow<Boolean> =
        settingsRepository.state(viewModelScope) { !it.sshNotificationExplained }

    fun type(text: String) {
        session?.type(text)
    }

    fun resize(columns: Int, rows: Int) {
        session?.resize(columns, rows)
    }

    fun disconnect() {
        session?.disconnect()
    }

    /** Ends the session and forgets what it printed. */
    fun close() {
        session?.let(sessions::close)
    }

    /** Connects again, with the server's settings as they are stored now. */
    fun connect() {
        val session = session ?: return
        val host = session.state.value.host
        sessions.connect(session, stored(host.id) ?: host)
    }

    /** Connects again, and takes old encryption this time and from now on. */
    fun connectWithOutdated() {
        val session = session ?: return
        val host = session.state.value.host
        viewModelScope.launch {
            val changed = (stored(host.id) ?: host).copy(allowOutdated = true)
            try {
                if (stored(host.id) != null) store.saveHost(changed)
            } catch (_: IOException) {
                // Then it is only for this time.
            }
            sessions.connect(session, changed)
        }
    }

    private fun stored(id: String) = store.book.value?.hosts?.firstOrNull { it.id == id }

    fun isStored(host: SshHost): Boolean = stored(host.id) != null

    fun setTextSize(size: Float) {
        viewModelScope.launch { settingsRepository.setTerminalTextSize(size) }
    }

    fun notificationExplained() {
        viewModelScope.launch { settingsRepository.setSshNotificationExplained() }
    }
}
