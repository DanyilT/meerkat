package com.danyt.meerkat.core.ssh

import com.danyt.meerkat.core.storage.Json
import com.danyt.meerkat.core.storage.JsonException
import com.danyt.meerkat.core.storage.KeyLostException
import com.danyt.meerkat.core.storage.NoSuchSecretException
import com.danyt.meerkat.core.storage.Sealer
import com.danyt.meerkat.core.storage.SecretStore
import com.danyt.meerkat.core.storage.writeSafely
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Remembers servers and how to log in to them.
 *
 * Which servers there are, with which user names, is nobody else's business, so [file] is sealed. Passwords and private
 * keys go to [secrets] instead, which asks more of whoever wants to read them.
 *
 * Every call throws an [IOException] when reading or storing does not work, and those with a secret pass on what
 * [SecretStore] throws. When that is a [KeyLostException], all secrets are gone, and with them the keys and the note
 * which servers have a saved password.
 */
class SshStore(
    private val file: File,
    private val sealer: Sealer,
    private val secrets: SecretStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _book = MutableStateFlow<SshBook?>(null)

    /** Everything that is remembered. Null until [load] has run. */
    val book: StateFlow<SshBook?> = _book.asStateFlow()

    /**
     * Reads what is stored, once. Later calls only return it. When it throws, nothing is known and nothing can be
     * stored, so what is there cannot be overwritten by mistake. The next call tries again.
     */
    suspend fun load(): SshBook = mutex.withLock { loaded() }

    private suspend fun loaded(): SshBook =
        _book.value ?: withContext(dispatcher) { read() }.also { _book.value = it }

    private suspend fun read(): SshBook {
        if (!file.isFile) return SshBook()
        var trouble: Exception? = null
        repeat(READ_TRIES) {
            try {
                return bookFromJson(sealer.open(file.readBytes()).toString(Charsets.UTF_8))
            } catch (_: AEADBadTagException) {
                // Damaged, or sealed with a key that is gone.
                return startOver()
            } catch (_: JsonException) {
                return startOver()
            } catch (error: IOException) {
                trouble = error
            } catch (error: GeneralSecurityException) {
                // Android's key service has its moments, for example right after the start.
                trouble = error
            }
            delay(READ_AGAIN_MILLIS)
        }
        throw IOException("Cannot be read at the moment", trouble)
    }

    /** Puts a file that nobody can read any more out of the way, and begins with an empty book. */
    private fun startOver(): SshBook {
        file.renameTo(File(file.path + ".unreadable"))
        return SshBook()
    }

    private suspend fun change(change: (SshBook) -> SshBook) = mutex.withLock {
        val before = loaded()
        val after = change(before)
        if (after == before) return@withLock
        withContext(dispatcher) {
            try {
                writeSafely(file, sealer.seal(after.toJson().toByteArray(Charsets.UTF_8)))
            } catch (error: GeneralSecurityException) {
                throw IOException("Cannot encrypt it", error)
            }
        }
        _book.value = after
    }

    /**
     * Stores [host], in place of the one with the same id. It keeps its saved password, unless it is now another
     * server or another user: a password must never go where it does not belong.
     */
    suspend fun saveHost(host: SshHost) {
        val before = load().hosts.firstOrNull { it.id == host.id }
        val keeps = before?.hasPassword == true && before.address == host.address
        change { book ->
            val stored = host.copy(hasPassword = keeps)
            if (before == null) book.copy(hosts = book.hosts + stored) else book.withHost(host.id) { stored }
        }
        if (!keeps) secrets.remove(host.id)
    }

    /** Deletes a host and its password. */
    suspend fun deleteHost(id: String) {
        change { book -> book.copy(hosts = book.hosts.filterNot { it.id == id }) }
        secrets.remove(id)
    }

    /** Whether the password of [host] is saved: that of the stored host, if it still is the same server and user. */
    suspend fun hasPassword(host: SshHost): Boolean = load().stored(host)?.hasPassword == true

    /**
     * Keeps the [password] of [host]. Returns false, and keeps nothing, when that host is not stored any more or has
     * become another server or user in the meantime.
     */
    suspend fun savePassword(host: SshHost, password: String): Boolean = whole {
        if (load().stored(host) == null) return@whole false
        val bytes = password.toByteArray(Charsets.UTF_8)
        try {
            keep(host.id, bytes)
        } finally {
            bytes.fill(0)
        }
        change { book ->
            if (book.stored(host) == null) book else book.withHost(host.id) { it.copy(hasPassword = true) }
        }
        hasPassword(host).also { kept -> if (!kept) secrets.remove(host.id) }
    }

    /** Deletes the saved password of a host, which is asked for from then on. */
    suspend fun forgetPassword(hostId: String) {
        change { book -> book.withHost(hostId) { it.copy(hasPassword = false) } }
        secrets.remove(hostId)
    }

    /** The saved password of [host]. Throws a [NoSuchSecretException] when there is none; see [hasPassword]. */
    suspend fun password(host: SshHost): String {
        if (!hasPassword(host)) throw NoSuchSecretException()
        val bytes = reveal(host.id)
        return bytes.toString(Charsets.UTF_8).also { bytes.fill(0) }
    }

    /** Stores a key pair. [privateKey] is not wiped. */
    suspend fun saveKey(key: SshKey, privateKey: ByteArray) = whole {
        keep(key.id, privateKey)
        change { book -> book.copy(keys = book.keys.filterNot { it.id == key.id } + key) }
    }

    /** Calls a key by another [name]. */
    suspend fun renameKey(id: String, name: String) =
        change { book -> book.copy(keys = book.keys.map { if (it.id == id) it.copy(name = name) else it }) }

    /** Deletes a key pair. Hosts that used it ask for a password from then on. */
    suspend fun deleteKey(id: String) {
        change { book ->
            book.copy(
                keys = book.keys.filterNot { it.id == id },
                hosts = book.hosts.map { if (it.keyId == id) it.copy(keyId = null) else it },
            )
        }
        secrets.remove(id)
    }

    /** The private half of a key, as a file in the format of OpenSSH. Wipe it after use. */
    suspend fun privateKey(id: String): ByteArray = reveal(id)

    /** Remembers [server], in place of what was known about the same address. */
    suspend fun trust(server: KnownServer) = change { book ->
        book.copy(servers = book.servers.filterNot { it.isAt(server.host, server.port) } + server)
    }

    /** Forgets [server], so that the user is asked about its key again. */
    suspend fun forget(server: KnownServer) = change { book -> book.copy(servers = book.servers - server) }

    private fun SshBook.stored(host: SshHost) =
        hosts.firstOrNull { it.id == host.id && it.address == host.address }

    /** Runs [block] to its end, or not at all when the caller is cancelled before. A secret has two places to go to. */
    private suspend fun <T> whole(block: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) { block() }
    }

    private suspend fun keep(id: String, secret: ByteArray) {
        try {
            secrets.put(id, secret)
        } catch (_: KeyLostException) {
            // The first secret there is, or the first since Android has destroyed the key to the others.
            forgetSecrets()
            secrets.startOver()
            secrets.put(id, secret)
        }
    }

    private suspend fun reveal(id: String): ByteArray = try {
        secrets.get(id)
    } catch (error: KeyLostException) {
        forgetSecrets()
        throw error
    }

    /** Takes back every promise that there is a secret, once Android has thrown away the key to all of them. */
    private suspend fun forgetSecrets() {
        change { book ->
            book.copy(keys = emptyList(), hosts = book.hosts.map { it.copy(keyId = null, hasPassword = false) })
        }
    }

    private fun SshBook.withHost(id: String, change: (SshHost) -> SshHost) =
        copy(hosts = hosts.map { if (it.id == id) change(it) else it })

    private companion object {
        const val READ_TRIES = 3
        const val READ_AGAIN_MILLIS = 150L
    }
}

private const val VERSION = 1

internal fun SshBook.toJson(): String = Json.write(
    mapOf(
        "version" to VERSION,
        "hosts" to hosts.map {
            mapOf(
                "id" to it.id,
                "name" to it.name,
                "host" to it.host,
                "port" to it.port,
                "user" to it.user,
                "key" to it.keyId,
                "password" to it.hasPassword,
                "outdated" to it.allowOutdated,
            )
        },
        "keys" to keys.map {
            mapOf("id" to it.id, "name" to it.name, "public" to it.publicKey, "created" to it.createdAt)
        },
        "servers" to servers.map {
            mapOf("host" to it.host, "port" to it.port, "public" to it.publicKey, "since" to it.since)
        },
    ),
)

/** Reads what [toJson] wrote. An entry without its most important parts is left out. */
internal fun bookFromJson(text: String): SshBook {
    val root = Json.read(text) as? Map<*, *> ?: throw JsonException("Not a list of servers")
    fun <T : Any> each(name: String, read: (Map<*, *>) -> T?): List<T> =
        (root[name] as? List<*>).orEmpty().mapNotNull { entry -> (entry as? Map<*, *>)?.let(read) }

    fun Map<*, *>.text(name: String) = this[name] as? String
    fun Map<*, *>.port() = (this["port"] as? Long)?.toInt()?.takeIf { it in 1..65_535 }
    return SshBook(
        hosts = each("hosts") { entry ->
            SshHost(
                id = entry.text("id") ?: return@each null,
                name = entry.text("name").orEmpty(),
                host = entry.text("host") ?: return@each null,
                port = entry.port() ?: SSH_PORT,
                user = entry.text("user").orEmpty(),
                keyId = entry.text("key"),
                hasPassword = entry["password"] == true,
                allowOutdated = entry["outdated"] == true,
            )
        },
        keys = each("keys") { entry ->
            SshKey(
                id = entry.text("id") ?: return@each null,
                name = entry.text("name").orEmpty(),
                publicKey = entry.text("public")?.takeIf { decodeKey(it) != null } ?: return@each null,
                createdAt = entry["created"] as? Long ?: 0,
            )
        },
        servers = each("servers") { entry ->
            KnownServer(
                host = entry.text("host") ?: return@each null,
                port = entry.port() ?: return@each null,
                publicKey = entry.text("public")?.takeIf { decodeKey(it) != null } ?: return@each null,
                since = entry["since"] as? Long ?: 0,
            )
        },
    )
}
