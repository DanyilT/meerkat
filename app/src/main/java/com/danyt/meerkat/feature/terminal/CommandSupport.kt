package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.shell.KeptText
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellInput
import com.danyt.meerkat.core.shell.aligned
import com.danyt.meerkat.core.shell.harmless
import com.danyt.meerkat.core.shell.plain
import com.danyt.meerkat.core.shell.readText
import java.net.InetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// What several commands need.

/**
 * The first address of [host], a name or an address. Asks for Android's local network permission where that is needed,
 * and ends the command when the user says no.
 */
internal suspend fun ShellCall.lookUp(network: LocalNetwork, host: String): InetAddress =
    lookUp { access -> network.lookUpFirst(host, access) }

/** The same for every address of [host], the best one first. */
internal suspend fun ShellCall.lookUpAll(network: LocalNetwork, host: String): List<InetAddress> =
    lookUp { access -> network.lookUp(host, access) }

/** Runs [block] with whether the local network can be reached. When it gives null, asks for that and runs it again. */
private suspend fun <T : Any> ShellCall.lookUp(block: suspend (access: Boolean) -> T?): T {
    block(desk.reachesLocalNetwork)?.let { return it }
    needLocalNetwork()
    return block(true) ?: throw ShellException(R.string.tool_access_message)
}

/** Ends the command unless devices on the local network can be reached, or the user allows it now. */
internal suspend fun ShellCall.needLocalNetwork() {
    if (!desk.allowLocalNetwork()) throw ShellException(R.string.tool_access_message)
}

/** Prints [rows] in columns; see [aligned]. Another command, or a file, gets every row in one piece. */
internal suspend fun ShellCall.table(rows: List<List<String>>, right: Set<Int> = emptySet()) =
    aligned(rows, if (output.isTerminal) columns else Int.MAX_VALUE, right).forEach { line(it) }

/** Prints labels and values, one to a line. */
internal suspend fun ShellCall.facts(rows: List<Pair<String, String>>) =
    table(rows.flatMap { (label, value) ->
        value.lines().mapIndexed { index, text -> listOf(if (index == 0) dim(label) else "", text) }
    })

/** Everything there is to read, as plain text: it can come from another device. */
internal suspend fun ShellInput.readPlain(): KeptText = readText().run { copy(text = plain(harmless(text)).trimEnd()) }

/** Where things go on that nobody can stop, such as the wait for an answer. */
private val leftBehind = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Runs [block]. When the command is stopped, that takes effect at once. What still waits in there ends unseen. */
internal suspend fun <T> stoppable(block: suspend () -> T): T {
    val job = leftBehind.async { block() }
    try {
        return job.await()
    } finally {
        job.cancel()
    }
}

/** The same for what comes one by one, such as the devices a scan finds. */
internal fun <T> Flow<T>.stoppable(): Flow<T> = flow {
    val items = Channel<T>(Channel.BUFFERED)
    val job = leftBehind.launch {
        try {
            collect(items::send)
            items.close()
        } catch (error: Exception) {
            items.close(error)
        }
    }
    try {
        for (item in items) emit(item)
    } finally {
        job.cancel()
    }
}

/**
 * Runs [block], and then [atEnd] in any case, such as to print what was found when the user stops the command. Without
 * that a cancelled command could not print any more.
 */
internal suspend fun <T> ShellCall.concluding(atEnd: suspend () -> Unit, block: suspend () -> T): T = try {
    block()
} finally {
    progress(null)
    withContext(NonCancellable) { atEnd() }
}
