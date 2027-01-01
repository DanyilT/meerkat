package com.danyt.meerkat.core.links

import com.danyt.meerkat.core.storage.SealedText
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Takes note of the hosts that the tools are used with, and has them ready to be used again. */
interface HostMemory {
    /** The last one first. There are none before they were read; see [load]. */
    val hosts: StateFlow<List<String>>

    /** Reads what was kept, once. */
    suspend fun load()

    /** Called when a tool starts something with [host]. */
    fun used(host: String)

    companion object {
        /** Remembers nothing, for previews. */
        val None: HostMemory = object : HostMemory {
            override val hosts = MutableStateFlow(emptyList<String>())
            override suspend fun load() = Unit
            override fun used(host: String) = Unit
        }
    }
}

/**
 * The hosts that the tools were used with last, so that one of them can be picked again.
 *
 * They are kept from one start of the app to the next, sealed like the reports, because they tell what somebody looks
 * at. Nothing but the names and addresses is kept: neither when they were used, nor with which tool.
 *
 * @param scope outlives the screens, so that what is to be deleted is deleted, whoever leaves in the meantime.
 * @param keeps whether the user wants them remembered. Without that nothing is, not even until the app ends. What is
 *   there goes away as soon as this says no, also when the screen with the switch was left before it called [clear].
 */
class RecentHosts(
    private val stored: SealedText,
    private val scope: CoroutineScope,
    private val keeps: Flow<Boolean> = flowOf(true),
) : HostMemory {
    private val mutex = Mutex()
    private val _hosts = MutableStateFlow<List<String>>(emptyList())

    override val hosts: StateFlow<List<String>> = _hosts.asStateFlow()

    private var isLoaded = false

    /** Whether what was stored could not be read at the moment. Then it stays as it is. */
    private var isLocked = false

    init {
        scope.launch { keeps.collect { wanted -> if (!wanted) mutex.withLock { forget() } } }
    }

    override suspend fun load() = mutex.withLock { if (keeps.first()) read() }

    private suspend fun read() {
        if (isLoaded) return
        val kept = try {
            stored.read().orEmpty().lines().filter { it.isNotEmpty() }
        } catch (_: IOException) {
            isLocked = true
            emptyList()
        }
        // Not before that: who gives up while it is read has read nothing.
        isLoaded = true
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
        if (!keeps.first()) return@withLock
        // Before anything is written, or what is stored would be lost.
        read()
        _hosts.value = (listOf(name) + _hosts.value.filterNot { it.equals(name, ignoreCase = true) }).take(MAX_HOSTS)
        if (!isLocked) stored.write(_hosts.value.joinToString("\n"))
    }

    /** Forgets all of them. */
    fun clear() {
        scope.launch { mutex.withLock { forget() } }
    }

    private suspend fun forget() {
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
