package com.danyt.meerkat.core.storage

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * A file the user has chosen in Android's file picker.
 *
 * @property bytes what is in it, or null when it cannot be read or is too large. If that is a secret, wipe it after
 *   use.
 */
class ChosenFile(val name: String, val bytes: ByteArray?)

/** A file that is to be made. Its [type] is one such as "text/csv". */
class NewFile(val name: String, val type: String)

/** Android's file picker for where a new file goes. The one that comes with it only knows one type of file. */
class CreateFile : ActivityResultContract<NewFile, Uri?>() {
    override fun createIntent(context: Context, input: NewFile): Intent =
        ActivityResultContracts.CreateDocument(input.type).createIntent(context, input.name)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent?.takeIf { resultCode == Activity.RESULT_OK }?.data
}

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

/** Has [read] read the file at [uri], however large it is. Returns null when it cannot be opened. */
suspend fun <T : Any> readChosenFile(context: Context, uri: Uri, read: suspend (InputStream) -> T): T? =
    withContext(Dispatchers.IO) {
        val file = try {
            context.contentResolver.openInputStream(uri)?.buffered()
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null // From the app that has the file.
        } ?: return@withContext null
        try {
            read(file)
        } finally {
            try {
                file.close()
            } catch (_: IOException) {
                // There is nothing more to be read.
            }
        }
    }

/**
 * Has [write] fill the document at [uri], which the user has just named in Android's file picker. Returns false when it
 * could not be written. It is always written to its end, also when nobody waits for that any more: a part of it would
 * be of no use.
 */
suspend fun writeChosenFile(
    context: Context,
    uri: Uri,
    write: suspend (OutputStream) -> Unit,
): Boolean = withContext(Dispatchers.IO + NonCancellable) {
    try {
        // "wt" empties the file first, in case the user chose to replace an existing one.
        context.contentResolver.openOutputStream(uri, "wt")?.buffered()?.use { write(it) } != null
    } catch (_: OutOfMemoryError) {
        false // What is to be written is too much for this device.
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }
}
