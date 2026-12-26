package com.danyt.meerkat.core.terminal

import androidx.compose.runtime.Immutable
import com.danyt.meerkat.core.storage.Json
import com.danyt.meerkat.core.storage.JsonException
import com.danyt.meerkat.core.storage.SealedText
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Something the user types often, kept so that a tap types it.
 *
 * @property name what to call it, or empty for the text itself.
 * @property text what is typed. It can have several lines.
 * @property enters whether Enter is pressed after it.
 * @property isKey whether it is one of the keys above the keyboard.
 */
@Immutable
data class SavedCommand(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val text: String = "",
    val enters: Boolean = false,
    val isKey: Boolean = false,
) {
    val label: String get() = name.ifBlank { text.lineSequence().firstOrNull().orEmpty() }

    companion object {
        const val MAX_NAME = 40
        const val MAX_TEXT = 4_000
    }
}

/**
 * The commands the user has saved, for every terminal of the app. They are stored sealed: they can name hosts and hold
 * secrets.
 */
class SavedCommands(private val stored: SealedText) {
    private val mutex = Mutex()
    private var loaded = false
    private val _list = MutableStateFlow<List<SavedCommand>>(emptyList())

    /** In the order they were added. Empty until [load] has run. */
    val list: StateFlow<List<SavedCommand>> = _list.asStateFlow()

    /** Reads what is stored, once. Returns false when that is not possible at the moment. */
    suspend fun load(): Boolean = mutex.withLock { ensureLoaded() }

    private suspend fun ensureLoaded(): Boolean {
        if (loaded) return true
        val text = try {
            stored.read()
        } catch (_: IOException) {
            return false
        }
        _list.value = text?.let(::commandsFromJson).orEmpty()
        loaded = true
        return true
    }

    /** Stores [command], in place of the one with the same id. Returns false when that does not work. */
    suspend fun save(command: SavedCommand): Boolean = change { list ->
        if (list.any { it.id == command.id }) {
            list.map { if (it.id == command.id) command else it }
        } else {
            list + command
        }
    }

    /** Deletes the command with [id]. Returns false when that does not work. */
    suspend fun delete(id: String): Boolean = change { list -> list.filterNot { it.id == id } }

    private suspend fun change(change: (List<SavedCommand>) -> List<SavedCommand>): Boolean = mutex.withLock {
        // What could not be read is not written over.
        if (!ensureLoaded()) return@withLock false
        val after = change(_list.value)
        val stored = stored.write(after.toJson())
        if (stored) _list.value = after
        stored
    }
}

private fun List<SavedCommand>.toJson(): String = Json.write(
    map {
        mapOf("id" to it.id, "name" to it.name, "text" to it.text, "enters" to it.enters, "key" to it.isKey)
    },
)

private fun commandsFromJson(text: String): List<SavedCommand> = try {
    (Json.read(text) as? List<*>).orEmpty().mapNotNull { entry ->
        val fields = entry as? Map<*, *> ?: return@mapNotNull null
        SavedCommand(
            id = fields["id"] as? String ?: return@mapNotNull null,
            name = fields["name"] as? String ?: "",
            text = fields["text"] as? String ?: return@mapNotNull null,
            enters = fields["enters"] == true,
            isKey = fields["key"] == true,
        )
    }
} catch (_: JsonException) {
    emptyList()
}
