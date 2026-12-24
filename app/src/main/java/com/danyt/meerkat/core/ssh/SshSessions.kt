package com.danyt.meerkat.core.ssh

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

/**
 * Every session the user has open. They stay when their screen is left, and after their end until they are closed.
 *
 * @param create makes a session for a host.
 * @param onConnect called each time a connection is started, by the user and with the app in front. Android only
 *   leaves the connections of an app in the background alone while it shows a notification, and this is the moment to
 *   see to that.
 */
class SshSessions(private val create: (SshHost) -> SshSession, private val onConnect: () -> Unit) {
    private val _all = MutableStateFlow<List<SshSession>>(emptyList())

    /** The sessions, oldest first. */
    val all: StateFlow<List<SshSession>> = _all.asStateFlow()

    /** The sessions together with where they stand. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val states: Flow<List<Pair<SshSession, SshState>>> = _all.flatMapLatest { sessions ->
        if (sessions.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(sessions.map { it.state }) { states -> sessions.zip(states) }
        }
    }

    operator fun get(id: String): SshSession? = _all.value.firstOrNull { it.id == id }

    /** Opens a new session with [host]. */
    fun open(host: SshHost): SshSession {
        val session = create(host)
        _all.update { it + session }
        connect(session)
        return session
    }

    /** Connects [session] again, with [host] in place of the settings it had. */
    fun connect(session: SshSession, host: SshHost = session.state.value.host) {
        session.connect(host)
        onConnect()
    }

    /** Ends [session] and forgets it, with everything it printed. */
    fun close(session: SshSession) {
        session.disconnect()
        _all.update { it - session }
    }

    /** Ends every connection. The sessions stay, to be read or connected again. */
    fun disconnectAll() = _all.value.forEach { it.disconnect() }
}
