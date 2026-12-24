package com.danyt.meerkat.feature.ssh

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.ssh.KnownServer
import com.danyt.meerkat.core.ssh.SshBook
import com.danyt.meerkat.core.ssh.SshKey
import com.danyt.meerkat.core.ssh.SshKeyException
import com.danyt.meerkat.core.ssh.SshKeyKind
import com.danyt.meerkat.core.ssh.SshKeyPair
import com.danyt.meerkat.core.ssh.SshLibrary
import com.danyt.meerkat.core.ssh.SshStore
import com.danyt.meerkat.core.ssh.encodeKey
import com.danyt.meerkat.core.storage.asOwner
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the keys screen is doing.
 *
 * @property working a key is being made or stored.
 * @property problem why the last file could not be read.
 * @property failed reading or storing did not work.
 * @property finished the key that was just stored, until the screen has shown it.
 * @property othersLost when it was stored it turned out that Android had destroyed the key to all earlier ones.
 * @property confirming waits for whether the device's owner has confirmed that it is them. Null while nobody asks.
 */
@Immutable
data class SshKeysUiState(
    val working: Boolean = false,
    val problem: SshKeyException.Problem? = null,
    val failed: Boolean = false,
    val finished: SshKey? = null,
    val othersLost: Boolean = false,
    val confirming: CompletableDeferred<Boolean>? = null,
)

/** The user's keys, and the servers they have confirmed. */
class SshKeysViewModel(private val store: SshStore, private val library: SshLibrary) : ViewModel() {
    val book: StateFlow<SshBook?> = store.book
    private val _state = MutableStateFlow(SshKeysUiState())
    val state: StateFlow<SshKeysUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        change { store.load() }
    }

    /** Makes a new key. */
    fun create(name: String, kind: SshKeyKind) = work { keep(name, library.createKey(kind)) }

    /** Reads a private key from [file], which is wiped. */
    fun import(name: String, file: ByteArray, passphrase: String) = work {
        val words = passphrase.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
        try {
            keep(name, library.readKey(file, words))
        } finally {
            file.fill(0)
            words?.fill(0)
        }
    }

    /** Stores a key pair, unless the same one is there already. Null when the owner did not confirm. */
    private suspend fun keep(name: String, pair: SshKeyPair): SshKey? {
        try {
            val public = encodeKey(pair.publicKey)
            store.load().keys.firstOrNull { it.publicKey == public }?.let { return it }
            val key = SshKey(UUID.randomUUID().toString(), name.trim(), public, System.currentTimeMillis())
            asOwner(::confirm) { store.saveKey(key, pair.privateKey) } ?: return null
            return key
        } finally {
            pair.privateKey.fill(0)
        }
    }

    private fun work(block: suspend () -> SshKey?) {
        if (_state.value.working) return
        _state.value = SshKeysUiState(working = true)
        job = viewModelScope.launch {
            var problem: SshKeyException.Problem? = null
            var failed = false
            var key: SshKey? = null
            var lost = false
            try {
                val before = store.load().keys
                key = withContext(Dispatchers.Default) { block() }
                lost = !store.load().keys.containsAll(before)
            } catch (error: SshKeyException) {
                problem = error.problem
            } catch (_: IOException) {
                failed = true
            } catch (_: GeneralSecurityException) {
                failed = true
            }
            _state.value = SshKeysUiState(problem = problem, failed = failed, finished = key, othersLost = lost)
        }
    }

    /** Stops what is going on, and forgets it: the user has closed the sheet it was for. */
    fun abandon() {
        job?.cancel()
        _state.value = SshKeysUiState()
    }

    private suspend fun confirm(): Boolean {
        val answer = CompletableDeferred<Boolean>()
        _state.update { it.copy(confirming = answer) }
        return answer.await().also { _state.update { it.copy(confirming = null) } }
    }

    /** Whether the owner confirmed that it is them; the answer to [SshKeysUiState.confirming]. */
    fun confirmed(yes: Boolean) {
        _state.value.confirming?.complete(yes)
    }

    /** Forgets how the last work went, once it was shown or before the next try. */
    fun clearResult() = _state.update { it.copy(problem = null, failed = false, finished = null) }

    fun rename(key: SshKey, name: String) = change { store.renameKey(key.id, name.trim()) }
    fun delete(key: SshKey) = change { store.deleteKey(key.id) }
    fun forget(server: KnownServer) = change { store.forget(server) }

    private fun change(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (_: IOException) {
                _state.update { it.copy(failed = true) }
            }
        }
    }
}
