package com.danyt.meerkat.core.ssh

import com.danyt.meerkat.core.storage.asOwner
import java.util.UUID

/**
 * Stores a key pair under [name], unless the same one is there already, and wipes its private half. Returns the stored
 * key, or null when the device's owner did not confirm.
 *
 * @param confirm finds out whether the owner is there. Called when Android wants to know that first; see [asOwner].
 */
suspend fun SshStore.addKey(name: String, pair: SshKeyPair, confirm: suspend () -> Boolean): SshKey? {
    try {
        val public = encodeKey(pair.publicKey)
        load().keys.firstOrNull { it.publicKey == public }?.let { return it }
        val key = SshKey(UUID.randomUUID().toString(), name.trim(), public, System.currentTimeMillis())
        asOwner(confirm) { saveKey(key, pair.privateKey) } ?: return null
        return key
    } finally {
        pair.privateKey.fill(0)
    }
}

/** Reads a private key from [file]; see [SshLibrary.readKey]. The [file] and the [passphrase] are wiped. */
fun SshLibrary.takeKey(file: ByteArray, passphrase: String): SshKeyPair {
    val words = passphrase.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
    try {
        return readKey(file, words)
    } finally {
        file.fill(0)
        words?.fill(0)
    }
}
