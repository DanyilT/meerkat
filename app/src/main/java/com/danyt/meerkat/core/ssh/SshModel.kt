package com.danyt.meerkat.core.ssh

import androidx.compose.runtime.Immutable

/**
 * A server and how to log in to it.
 *
 * @property id names it in the app's own files.
 * @property name what the user calls it, or empty.
 * @property keyId the [SshKey] to log in with, or null for a password.
 * @property hasPassword whether its password is saved. Without that, it is asked for each time.
 * @property allowOutdated whether to accept old encryption, for old devices that know nothing better.
 */
@Immutable
data class SshHost(
    val id: String,
    val name: String = "",
    val host: String = "",
    val port: Int = SSH_PORT,
    val user: String = "",
    val keyId: String? = null,
    val hasPassword: Boolean = false,
    val allowOutdated: Boolean = false,
) {
    /** "user@host", with the port when it is not the usual one. */
    val address: String get() = sshAddress(user, host, port)

    /** What to call it in the app. */
    val label: String get() = name.ifBlank { address }
}

/**
 * A key pair to log in with. The private half is not part of this: it is kept in the [SecretStore][
 * com.danyt.meerkat.core.storage.SecretStore] under the same [id].
 *
 * @property publicKey the public half, in base64.
 */
@Immutable
data class SshKey(val id: String, val name: String, val publicKey: String, val createdAt: Long) {
    /** What kind of key it is, such as "Ed25519". */
    val kind: String get() = keyLabelOf(bytes)

    val fingerprint: String get() = fingerprintOf(bytes)

    /** The line for the server's list of keys that may log in. */
    val line: String get() = publicKeyLine(bytes, name)

    internal val bytes: ByteArray get() = decodeKey(publicKey) ?: ByteArray(0)
}

/**
 * A server whose identity the user has confirmed.
 *
 * Every SSH server has a key pair of its own. When a server shows another key than the last time, it was set up
 * anew, or someone is in between.
 *
 * @property publicKey the public half of the server's key, in base64.
 * @property since when the user confirmed it.
 */
@Immutable
data class KnownServer(val host: String, val port: Int, val publicKey: String, val since: Long) {
    val kind: String get() = keyLabelOf(bytes)

    val fingerprint: String get() = fingerprintOf(bytes)

    internal val bytes: ByteArray get() = decodeKey(publicKey) ?: ByteArray(0)

    /** Whether this is the server at [host] and [port]. */
    fun isAt(host: String, port: Int) = this.port == port && this.host == serverName(host)

    companion object {
        /** The one way a host is written here, however it was typed. */
        fun serverName(host: String) = host.trim().trimEnd('.').lowercase()
    }
}

/** Everything the app remembers about SSH, apart from the secrets. */
@Immutable
data class SshBook(
    val hosts: List<SshHost> = emptyList(),
    val keys: List<SshKey> = emptyList(),
    val servers: List<KnownServer> = emptyList(),
) {
    /**
     * The stored host that [host], which is not stored yet, would only be a copy of: the same server and user with the
     * same way to log in. One that was given no name matches whatever the other one is called. Null without one.
     */
    fun twinOf(host: SshHost): SshHost? {
        if (hosts.any { it.id == host.id }) return null
        val twins = hosts.filter {
            KnownServer.serverName(it.host) == KnownServer.serverName(host.host) && it.port == host.port &&
                it.user == host.user && it.keyId == host.keyId && it.allowOutdated == host.allowOutdated &&
                (host.name.isEmpty() || it.name == host.name)
        }
        // There can be several, when one was changed into a copy of another.
        return twins.firstOrNull { it.hasPassword } ?: twins.firstOrNull()
    }
}
