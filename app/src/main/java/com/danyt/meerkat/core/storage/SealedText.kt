package com.danyt.meerkat.core.storage

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A text of the app's own, kept in a sealed [file]. */
class SealedText(
    private val file: File,
    private val sealer: Sealer,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * What is stored, or null when there is nothing, or nothing that could ever be read. Throws an [IOException] when
     * it only cannot be read at the moment, so that nobody writes over it.
     */
    suspend fun read(): String? = withContext(dispatcher) {
        try {
            if (file.isFile) sealer.open(file.readBytes()).toString(Charsets.UTF_8) else null
        } catch (_: AEADBadTagException) {
            null
        } catch (error: GeneralSecurityException) {
            throw IOException(error)
        }
    }

    /** Stores [text] in place of what was there. Returns false when that does not work. */
    suspend fun write(text: String): Boolean = withContext(dispatcher) {
        try {
            writeSafely(file, sealer.seal(text.toByteArray(Charsets.UTF_8)))
            true
        } catch (_: IOException) {
            false
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    /** Deletes it. */
    suspend fun delete(): Unit = withContext(dispatcher) { file.delete() }
}
