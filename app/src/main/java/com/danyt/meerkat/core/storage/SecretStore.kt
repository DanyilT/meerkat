package com.danyt.meerkat.core.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** There is no secret under that id. Unlike a [KeyLostException] this says nothing about the others. */
class NoSuchSecretException : GeneralSecurityException("No such secret")

/**
 * Keeps secrets in [directory], each in a sealed file of its own, so that only the one that is needed is ever opened.
 *
 * What [sealer] throws is passed on, such as an [OwnerNeededException]. When the key is lost, everything is.
 *
 * @param renewKey gives the sealer a new key, which it needs before the first secret and after its key was lost.
 */
class SecretStore(
    private val directory: File,
    private val sealer: Sealer,
    private val renewKey: () -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Keeps [secret] under [id], in place of what was there. */
    suspend fun put(id: String, secret: ByteArray): Unit = withContext(dispatcher) {
        writeSafely(fileFor(id), sealer.seal(secret))
    }

    /** The secret kept under [id]. Wipe it after use. Throws a [NoSuchSecretException] when there is none. */
    suspend fun get(id: String): ByteArray = withContext(dispatcher) {
        val file = fileFor(id)
        if (!file.isFile) throw NoSuchSecretException()
        sealer.open(file.readBytes())
    }

    /** Deletes the secret kept under [id], if there is one. */
    suspend fun remove(id: String): Unit = withContext(dispatcher) { fileFor(id).delete() }

    /** Deletes every secret, and begins with a new key. */
    suspend fun startOver(): Unit = withContext(dispatcher) {
        directory.listFiles().orEmpty().forEach { it.delete() }
        renewKey()
    }

    private fun fileFor(id: String): File {
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }) { "Not an id" }
        return File(directory, "$id.secret")
    }
}

/**
 * Writes [bytes] to [file] by way of a side file, so that a crash half way leaves the old file as it was. Creates the
 * folder when needed. Throws an [IOException] when it does not work.
 */
internal fun writeSafely(file: File, bytes: ByteArray) {
    val directory = file.absoluteFile.parentFile
    if (directory != null && !directory.isDirectory && !directory.mkdirs()) {
        throw IOException("Cannot create the folder")
    }
    val temporary = File(directory, file.name + ".tmp")
    var stored = false
    try {
        FileOutputStream(temporary).use {
            it.write(bytes)
            // The new name could otherwise reach the disk before the content does, and a power cut leave an empty file.
            it.fd.sync()
        }
        stored = temporary.renameTo(file)
    } finally {
        if (!stored) temporary.delete()
    }
    if (!stored) throw IOException("Cannot store the file")
}
