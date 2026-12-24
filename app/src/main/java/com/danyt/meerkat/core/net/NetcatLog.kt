package com.danyt.meerkat.core.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * One entry of a netcat session's log.
 *
 * @property id counts up, and stays the same while more data joins the entry.
 * @property time when it happened, in milliseconds since 1970 UTC.
 * @property peer the other side, as "address:port", or null when nobody in particular.
 */
sealed interface NetcatEntry {
    val id: Long
    val time: Long
    val peer: String?
}

/** [bytes] that were sent or received. */
class NetcatData(
    override val id: Long,
    override val time: Long,
    override val peer: String?,
    val sent: Boolean,
    val bytes: ByteArray,
) : NetcatEntry

/** Something that happened to the connection. */
class NetcatNote(
    override val id: Long,
    override val time: Long,
    override val peer: String?,
    val event: NetcatEvent,
) : NetcatEntry

enum class NetcatEvent {
    /** A connection was opened, or a UDP destination chosen. */
    Connected,

    /** Waiting for others on a port. */
    Listening,

    /** A device connected to the port this one listens on. */
    Joined,

    /** That device left. */
    Left,

    /** The other side has nothing more to send. This one still may. */
    TheyFinished,

    /** This side said it has nothing more to send. */
    WeFinished,

    /** Nothing uses the UDP port the data went to. */
    NobodyThere,

    /** A second device was turned away while one was connected. */
    Busy,

    /** A device that is not on the local network was turned away. */
    NotLocal,

    /** The data could not be sent. */
    NotSent,

    /** The connection broke. */
    Lost,

    /** Waiting ended because the app left the screen. */
    Hidden,
}

/**
 * A netcat session's log at one moment.
 *
 * @property sent and [received] count every byte of the session, also those of entries no longer kept.
 * @property shortened whether old entries were dropped to stay within the limits.
 */
class NetcatRecord(
    val entries: List<NetcatEntry> = emptyList(),
    val sent: Long = 0,
    val received: Long = 0,
    val shortened: Boolean = false,
)

/**
 * What happened in a netcat session, oldest first. Safe to use from several threads.
 *
 * It keeps the newest entries within limits, so a side that sends without end cannot fill the memory. [changes]
 * goes up with every change; read the log with [record].
 */
class NetcatLog(private val clock: () -> Long = System::currentTimeMillis) {
    private val entries = ArrayDeque<NetcatEntry>()
    private var keptBytes = 0
    private var nextId = 0L
    private var lastDataAt = 0L
    private var sent = 0L
    private var received = 0L
    private var shortened = false

    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** The log as it is now. */
    fun record(): NetcatRecord = synchronized(entries) { NetcatRecord(entries.toList(), sent, received, shortened) }

    /** Records that [event] happened, with [peer] if it has to do with one. */
    fun note(event: NetcatEvent, peer: String? = null) = change {
        add(NetcatNote(nextId++, clock(), peer, event))
    }

    /** Records [bytes] as sent. Returns the entry's id, for [notSent]. */
    fun sent(bytes: ByteArray, peer: String?): Long {
        var id = 0L
        change {
            id = nextId++
            sent += bytes.size
            add(NetcatData(id, clock(), peer, sent = true, bytes))
        }
        return id
    }

    /** Takes back the entry [id]: sending it to [peer] failed. */
    fun notSent(id: Long, peer: String?) = change {
        val entry = entries.firstOrNull { it.id == id }
        if (entry is NetcatData) {
            entries.remove(entry)
            keptBytes -= entry.bytes.size
            sent -= entry.bytes.size
        }
        add(NetcatNote(nextId++, clock(), peer, NetcatEvent.NotSent))
    }

    /**
     * Records [length] bytes as received.
     *
     * @param stream true for TCP, where the network cuts data into pieces that mean nothing: pieces that arrive
     *   together become one entry, and long runs are split into entries of a readable size. A UDP packet is
     *   always one entry.
     */
    fun received(bytes: ByteArray, length: Int, peer: String?, stream: Boolean) = change {
        val now = clock()
        received += length
        var from = 0
        if (stream) {
            val last = entries.lastOrNull()
            if (last is NetcatData && !last.sent && last.peer == peer && now - lastDataAt < JOIN_MILLIS) {
                val end = cut(bytes, from = 0, end = MAX_ENTRY_BYTES - last.bytes.size, length)
                if (end > 0) {
                    entries.removeLast()
                    keptBytes -= last.bytes.size
                    add(NetcatData(last.id, last.time, peer, sent = false, last.bytes + bytes.copyOf(end)))
                    from = end
                }
            }
            while (from < length) {
                val end = cut(bytes, from, from + MAX_ENTRY_BYTES, length)
                add(NetcatData(nextId++, now, peer, sent = false, bytes.copyOfRange(from, end)))
                from = end
            }
        } else {
            add(NetcatData(nextId++, now, peer, sent = false, bytes.copyOf(length)))
        }
        lastDataAt = now
    }

    /** Where to end a piece that may reach [end]: not in the middle of a UTF-8 character, when it can be helped. */
    private fun cut(bytes: ByteArray, from: Int, end: Int, length: Int): Int {
        if (end >= length) return length
        var cut = end
        while (cut > from && end - cut < MAX_CONTINUATIONS && bytes[cut].toInt() and 0xC0 == 0x80) cut--
        return cut
    }

    private fun add(entry: NetcatEntry) {
        entries.addLast(entry)
        if (entry is NetcatData) keptBytes += entry.bytes.size
        while (entries.size > MAX_ENTRIES || (keptBytes > MAX_BYTES && entries.size > 1)) {
            val old = entries.removeFirst()
            if (old is NetcatData) keptBytes -= old.bytes.size
            shortened = true
        }
    }

    private inline fun change(block: () -> Unit) {
        synchronized(entries) { block() }
        _changes.update { it + 1 }
    }

    companion object {
        const val MAX_ENTRIES = 1_000
        const val MAX_BYTES = 1024 * 1024
        const val MAX_ENTRY_BYTES = 4 * 1024
        private const val JOIN_MILLIS = 100L
        private const val MAX_CONTINUATIONS = 3
    }
}
