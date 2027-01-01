package com.danyt.meerkat.core.links

import com.danyt.meerkat.core.storage.SealedText
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Takes note of the hosts that the tools are used with. */
fun interface HostMemory {
    /** Called when a tool starts something with [host]. */
    fun used(host: String)

    companion object {
        /** Remembers nothing. */
        val None = HostMemory {}
    }
}

/**
 * The hosts that the tools were used with last, so that one of them can be picked again.
 *
 * They are kept from one start of the app to the next, sealed like the reports, because they tell what somebody looks
 * at. Nothing but the names and addresses is kept: neither when they were used, nor with which tool.
 *
 * @param keeps whether the user wants them remembered. Without that nothing is, not even until the app ends.
 */
class RecentHosts(
    private val stored: SealedText,
    private val scope: CoroutineScope,
    private val keeps: suspend () -> Boolean = { true },
) : HostMemory {
    private val mutex = Mutex()
    private val _hosts = MutableStateFlow<List<String>>(emptyList())

    /** The last one first. */
    val hosts: StateFlow<List<String>> = _hosts.asStateFlow()

    private var isLoaded = false

    /** Whether what was stored could not be read at the moment. Then it stays as it is. */
    private var isLocked = false

    /** Reads what was kept, once. */
    suspend fun load() = mutex.withLock { read() }

    private suspend fun read() {
        if (isLoaded) return
        isLoaded = true
        val kept = try {
            stored.read().orEmpty().lines().filter { it.isNotEmpty() }
        } catch (_: IOException) {
            isLocked = true
            emptyList()
        }
        _hosts.value = (_hosts.value + kept).distinctBy { it.lowercase() }.take(MAX_HOSTS)
    }

    override fun used(host: String) {
        scope.launch { add(host) }
    }

    /** Puts [host] in front of the others, if it is one. */
    suspend fun add(host: String) = mutex.withLock {
        val typed = host.trim().removeSuffix(".")
        // "as64500" is no name, and is written the other way.
        val name = if (typed.startsWith("as", ignoreCase = true) && '.' !in typed) typed.uppercase() else typed
        if (name.length > MAX_LENGTH || typedLinks(name).isEmpty()) return@withLock
        if (!keeps()) return@withLock
        // Before anything is written, or what is stored would be lost.
        read()
        _hosts.value = (listOf(name) + _hosts.value.filterNot { it.equals(name, ignoreCase = true) }).take(MAX_HOSTS)
        if (!isLocked) stored.write(_hosts.value.joinToString("\n"))
    }

    /** Forgets all of them. */
    suspend fun clear() = mutex.withLock {
        isLoaded = true
        isLocked = false
        _hosts.value = emptyList()
        stored.delete()
    }

    private companion object {
        const val MAX_HOSTS = 12

        /** The longest name there can be. */
        const val MAX_LENGTH = 253
    }
}
