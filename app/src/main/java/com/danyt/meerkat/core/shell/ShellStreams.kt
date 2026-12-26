package com.danyt.meerkat.core.shell

import com.danyt.meerkat.core.reports.Report
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

/** Takes what a command prints: the terminal, the next command of a pipe, or a file. */
interface ShellOutput {
    /** Whether someone reads it as it comes, so that colours and a line that changes make sense. */
    val isTerminal: Boolean get() = false

    suspend fun write(bytes: ByteArray)

    /**
     * Takes what a command has found as the report its tool would make of it, next to the text it prints. Where nobody
     * can ask for a report, as in a file, it is gone.
     */
    fun take(report: Report) = Unit
}

/**
 * Prints [text], of which only colours may do something to the terminal. Much of what the app's commands print was
 * written by other devices.
 */
suspend fun ShellOutput.print(text: String) = write(harmless(text).encodeToByteArray())

/** Prints [text] as a line of its own. */
suspend fun ShellOutput.line(text: String = "") = print(text + "\n")

/** Gives a command something to read: what the one before it in a pipe prints, or a file. */
interface ShellInput {
    /** The next piece, or null at the end. */
    suspend fun read(): ByteArray?
}

/** A text of which only the end is there when it [isShort]. It then begins with a whole line. */
data class KeptText(val text: String, val isShort: Boolean = false)

/** Keeps the end of what is added to it: at least the last [limit] bytes, and never more than twice as many. */
internal class TailBuffer(private val limit: Int = MAX_KEPT_BYTES) {
    private var older = ByteArray(0)
    private var newer = ByteArrayOutputStream()
    private var isShort = false

    fun add(bytes: ByteArray) {
        newer.write(bytes, 0, bytes.size)
        if (newer.size() < limit) return
        isShort = isShort || older.isNotEmpty()
        older = newer.toByteArray()
        newer = ByteArrayOutputStream()
    }

    fun clear() {
        older = ByteArray(0)
        newer = ByteArrayOutputStream()
        isShort = false
    }

    /** What is there now. */
    fun kept(): KeptText {
        val text = (older + newer.toByteArray()).decodeToString()
        return KeptText(if (isShort) text.substringAfter('\n') else text, isShort)
    }
}

/** Reads everything there is, and keeps the end of it; see [TailBuffer]. */
suspend fun ShellInput.readText(limit: Int = MAX_KEPT_BYTES): KeptText {
    val tail = TailBuffer(limit)
    while (true) tail.add(read() ?: return tail.kept())
}

/** What stands between two commands of a pipe. The first one waits when the second one does not keep up. */
class ShellPipe : ShellOutput, ShellInput {
    private val pieces = Channel<ByteArray>(PIPE_PIECES)

    /** What the first command has found, once everything it printed has been read. Null when that was only text. */
    @Volatile
    var report: Report? = null
        private set

    override fun take(report: Report) {
        this.report = report
    }

    override suspend fun write(bytes: ByteArray) = pieces.send(bytes)

    override suspend fun read(): ByteArray? = pieces.receiveCatching().getOrNull()

    /** Says that nothing more will be written. What is there can still be read. */
    fun finish() {
        pieces.close()
    }

    /** Says that nobody reads any more. That ends whoever still writes. */
    fun abandon() = pieces.cancel()
}

/** Writes to [file], in place of what is in it, or at its end. */
class FileOutput(private val file: File, append: Boolean) : ShellOutput, AutoCloseable {
    private val stream = FileOutputStream(file, append)

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) { stream.write(bytes) }

    override fun close() = stream.close()
}

/** Reads [file] from its start. Throws an [IOException] when it cannot be opened. */
class FileInput(file: File) : ShellInput, AutoCloseable {
    private val stream = file.inputStream()

    override suspend fun read(): ByteArray? = withContext(Dispatchers.IO) {
        val buffer = ByteArray(FILE_PIECE_BYTES)
        val count = stream.read(buffer)
        if (count < 0) null else buffer.copyOf(count)
    }

    override fun close() = stream.close()
}

/** Keeps what is printed, to be used in one piece. */
class TextOutput : ShellOutput {
    private val all = ByteArrayOutputStream()

    override suspend fun write(bytes: ByteArray) = all.write(bytes, 0, bytes.size)

    override fun toString() = all.toByteArray().decodeToString()
}

/** Gives [text] to read. */
class TextInput(text: String) : ShellInput {
    private var left: ByteArray? = text.encodeToByteArray()

    override suspend fun read(): ByteArray? = left.also { left = null }?.takeIf { it.isNotEmpty() }
}

/** Goes nowhere. */
object NoOutput : ShellOutput {
    override suspend fun write(bytes: ByteArray) = Unit
}

private const val PIPE_PIECES = 32
private const val FILE_PIECE_BYTES = 16 * 1024

/** Small devices give an app 48 MB for everything. */
private const val MAX_KEPT_BYTES = 512 * 1024
