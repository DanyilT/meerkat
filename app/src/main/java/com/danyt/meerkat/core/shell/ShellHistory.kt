package com.danyt.meerkat.core.shell

import com.danyt.meerkat.core.storage.SealedText
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The lines the user has entered, for the arrow keys and Ctrl+R.
 *
 * They are kept from one start of the app to the next, sealed like the reports: they name hosts, and now and then hold
 * a secret. A line that begins with a blank is not kept at all, as in other shells.
 *
 * @param keeps whether the user wants them kept. Without that they are only there until the app ends.
 */
class ShellHistory(private val stored: SealedText, private val keeps: suspend () -> Boolean = { true }) {
    private val mutex = Mutex()

    /** Oldest first. */
    @Volatile
    var lines: List<String> = emptyList()
        private set

    /** Those of them that are stored. Lines entered while the user did not want that are never among them. */
    private var kept: List<String> = emptyList()

    /** Whether what was stored could not be read at the moment. Then it stays as it is, and new lines are not kept. */
    private var isLocked = false

    /** Reads what was kept. */
    suspend fun load() = mutex.withLock {
        kept = try {
            stored.read().orEmpty().split(SEPARATOR).filter { it.isNotEmpty() }
        } catch (_: IOException) {
            isLocked = true
            emptyList()
        }
        lines = (kept + lines).takeLast(MAX_LINES)
    }

    /** Adds [line], unless it is the same as the last one, or not to be remembered. */
    suspend fun add(line: String) = mutex.withLock {
        val text = line.trimEnd()
        if (text.isBlank() || text.first().isWhitespace() || text.length > MAX_LENGTH || text == lines.lastOrNull()) {
            return@withLock
        }
        lines = (lines + text).takeLast(MAX_LINES)
        if (isLocked || !keeps()) return@withLock
        kept = (kept + text).takeLast(MAX_LINES)
        stored.write(kept.joinToString(SEPARATOR))
    }

    /** Deletes what is kept. The lines stay until the app ends, but none of them is stored again. */
    suspend fun forgetStored() = mutex.withLock { forget() }

    /** Forgets all of them. */
    suspend fun clear() = mutex.withLock {
        lines = emptyList()
        forget()
    }

    private suspend fun forget() {
        kept = emptyList()
        stored.delete()
        isLocked = false
    }

    private companion object {
        /** A line can have line breaks in it, but never this. */
        const val SEPARATOR = "\u0000"
        const val MAX_LINES = 500
        const val MAX_LENGTH = 4_000
    }
}
