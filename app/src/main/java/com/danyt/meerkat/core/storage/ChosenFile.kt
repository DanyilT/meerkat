package com.danyt.meerkat.core.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A file the user has chosen in Android's file picker.
 *
 * @property bytes what is in it, or null when it cannot be read or is too large. If that is a secret, wipe it after
 *   use.
 */
class ChosenFile(val name: String, val bytes: ByteArray?)

/** Reads the file at [uri], unless it has more than [maxBytes], so none is loaded into memory that does not fit. */
suspend fun readChosenFile(context: Context, uri: Uri, maxBytes: Int): ChosenFile = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    // The app that has the file answers, and it can fail in any way.
    val name = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0) else null
        }
    } catch (_: RuntimeException) {
        null
    }
    val buffer = ByteArray(maxBytes + 1)
    var size = 0
    val isRead = try {
        resolver.openInputStream(uri)?.use { input ->
            while (size < buffer.size) {
                val count = input.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
            }
        } != null
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }
    val bytes = if (isRead && size <= maxBytes) buffer.copyOf(size) else null
    buffer.fill(0)
    ChosenFile(name.orEmpty().ifBlank { "?" }, bytes)
}

/**
 * Writes [text] to the document at [uri], which the user has just named in Android's file picker. Returns false when
 * it could not be written.
 */
suspend fun writeChosenFile(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
    try {
        // "wt" empties the file first, in case the user chose to replace an existing one.
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }
}
