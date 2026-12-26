package com.danyt.meerkat.core.shell

import com.danyt.meerkat.core.net.closingOnCancel
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What stays from one line to the next.
 *
 * @property folder the folder commands run in.
 * @property variables the variables that have been set, as programs get them.
 */
data class ShellPlace(val folder: File, val variables: Map<String, String> = emptyMap())

/**
 * Runs lines with the shell that comes with Android, as this app's own user.
 *
 * Each line gets a shell of its own, which can always be ended with everything it has started. The folder and the
 * variables go from one to the next, so "cd" and "NAME=value" work as if it were one.
 *
 * @param notes a folder for the notes the shell leaves behind. Not one that anybody else empties: without its note, a
 *   shell cannot be ended with everything it has started.
 * @param program the shell.
 * @param environment prints the variables a program is started with, each with a zero byte behind it.
 * @param parents the processes that run, each with the one that started it.
 * @param signal sends a signal to a process, by their numbers.
 */
class SystemShell(
    private val notes: File,
    private val program: String = "/system/bin/sh",
    // By its path: the shell has a "cat" of its own, which would show what the shell itself was started with.
    private val environment: String = "/system/bin/cat /proc/self/environ",
    private val parents: () -> Map<Int, Int> = ::runningProcesses,
    private val signal: (process: Int, number: Int) -> Unit = { process, number ->
        android.os.Process.sendSignal(process, number)
    },
) {
    /**
     * How a line ended.
     *
     * @property lostVariables whether the variables are those from before it. One that it has set is too large then, as
     *   the system has a limit for what a program can be given.
     */
    data class Result(val status: Int, val place: ShellPlace, val lostVariables: Boolean = false)

    /** Deletes notes that are left from before, when the app was ended in the middle of something. */
    fun tidyUp() {
        notes.listFiles()?.forEach { it.delete() }
    }

    /**
     * Runs [line] in [place], and returns once it and everything it waits for is over. Cancelling ends all of it.
     *
     * @param input what it can read, or null for nothing.
     * @param output gets what it prints.
     * @param error gets what it says about errors, or null when that belongs with [output].
     * @param lastStatus how the command before it ended, for "$?".
     */
    suspend fun run(
        line: String,
        place: ShellPlace,
        output: ShellOutput,
        error: ShellOutput? = null,
        input: ShellInput? = null,
        lastStatus: Int = ShellStatus.OK,
    ): Result = withContext(Dispatchers.IO) {
        notes.mkdirs()
        // Of its own, as several can run at the same time.
        val note = File(notes, UUID.randomUUID().toString())
        try {
            val process = start(line, place, note, joined = error == null, lastStatus)
            // Reading from a process does not notice when nobody waits for it any more.
            closingOnCancel(onCancel = { end(process, note) }) {
                val status = try {
                    attend(process, input, output, error)
                } catch (error: Exception) {
                    // Whoever took its output does not any more. It would wait for ever to get rid of the rest.
                    end(process, note)
                    throw error
                }
                ensureActive()
                resultOf(status, note, place)
            }
        } finally {
            note.delete()
            processNote(note).delete()
        }
    }

    private fun start(line: String, place: ShellPlace, note: File, joined: Boolean, lastStatus: Int): Process =
        ProcessBuilder(program, "-c", WRAPPER, NAME)
            .directory(place.folder.takeIf { it.isDirectory } ?: notes)
            .redirectErrorStream(joined)
            .apply {
                // Where the shell puts the text of "<<", which has no other place an app may write to.
                environment()["TMPDIR"] = notes.path
                environment().putAll(place.variables)
                environment()[LINE] = line
                environment()[NOTE] = note.path
                environment()[ENVIRONMENT] = environment
                environment()[STATUS] = lastStatus.toString()
            }
            .start()

    /** Passes on what goes in and comes out, until the shell is done. */
    private suspend fun CoroutineScope.attend(
        process: Process,
        input: ShellInput?,
        output: ShellOutput,
        error: ShellOutput?,
    ): Int {
        val writer = launch {
            try {
                process.outputStream.use { into ->
                    while (input != null) {
                        into.write(input.read() ?: break)
                        into.flush()
                    }
                }
            } catch (_: IOException) {
                // It has read enough, and is gone.
            }
        }
        val complaints = error?.let { launch { copy(process.errorStream, it) } }
        copy(process.inputStream, output)
        complaints?.join()
        return process.waitFor().also { writer.cancel() }
    }

    private suspend fun copy(from: InputStream, to: ShellOutput) {
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val count = try {
                from.read(buffer)
            } catch (_: IOException) {
                // It was ended.
                return
            }
            if (count < 0) return
            to.write(buffer.copyOf(count))
        }
    }

    /** Ends the shell and what it has started: first as Ctrl+C does, and what is there a moment later, for good. */
    private fun end(process: Process, note: File) {
        val shell = try {
            processNote(note).readText().trim().toIntOrNull()
        } catch (_: IOException) {
            null
        }
        if (shell != null) {
            // Noted now: what loses its parent belongs to nobody after that.
            var family = familyOf(listOf(shell))
            family.forEach { send(it, SIGNAL_INTERRUPT) }
            for (attempt in 1..PATIENCE) {
                // What runs in the background does not listen to that, and may only now start something.
                family = familyOf(family)
                if (family.isEmpty()) break
                Thread.sleep(PATIENCE_MILLIS)
            }
            familyOf(family).forEach { send(it, SIGNAL_KILL) }
        }
        process.destroy()
    }

    private fun send(process: Int, number: Int) {
        try {
            signal(process, number)
        } catch (_: RuntimeException) {
            // It has ended by itself.
        }
    }

    /** The processes [first] and everything that was started from them, as far as it still runs. */
    private fun familyOf(first: List<Int>): List<Int> {
        val parents = parents()
        val family = first.filterTo(linkedSetOf()) { it in parents }
        var size = -1
        while (size != family.size) {
            size = family.size
            parents.forEach { (process, parent) -> if (parent in family) family += process }
        }
        return family.toList()
    }

    /** How it ended, with the folder and the variables the shell had at its end. */
    private fun resultOf(status: Int, note: File, before: ShellPlace): Result {
        val text = try {
            note.readText()
        } catch (_: IOException) {
            return Result(status, before)
        }
        val folder = text.substringBefore('\n', "").takeIf { it.isNotEmpty() } ?: return Result(status, before)
        // There is always one, such as PATH.
        val entries = text.substringAfter('\n').ifEmpty {
            return Result(status, before.copy(folder = File(folder)), lostVariables = true)
        }
        val variables = entries.split('\u0000')
            .mapNotNull { entry -> entry.split('=', limit = 2).takeIf { it.size == 2 } }
            .associate { (name, value) -> name to value }
            .filterKeys { it !in OwnVariables }
        return Result(status, ShellPlace(File(folder), variables))
    }

    private fun processNote(note: File) = File(note.path + ".pid")

    private companion object {
        /** What messages of the shell begin with. */
        const val NAME = "sh"
        const val LINE = "MEERKAT_LINE"
        const val NOTE = "MEERKAT_NOTE"
        const val ENVIRONMENT = "MEERKAT_ENVIRONMENT"
        const val STATUS = "MEERKAT_STATUS"

        /** Set for each program by the shell itself, and by the lines below. */
        val OwnVariables = setOf("_", "__status")

        /**
         * Runs the line and notes the folder and the variables afterwards, however it ends. Every variable that is set
         * goes to programs too ("set -a"), or there would be no way to see it. What it needs itself does not.
         */
        val WRAPPER = """
            __line="${'$'}$LINE"; __note="${'$'}$NOTE"; __environment="${'$'}$ENVIRONMENT"; __before="${'$'}$STATUS"
            unset $LINE $NOTE $ENVIRONMENT $STATUS
            echo $$ > "${'$'}__note.pid"
            trap '
                __status=${'$'}?
                { pwd; eval "${'$'}__environment"; } > "${'$'}__note" 2>/dev/null
                exit ${'$'}__status
            ' EXIT
            set -a
            [ "${'$'}__before" = 0 ] || (exit "${'$'}__before")
            eval "${'$'}__line"
        """.trimIndent()

        const val BUFFER_BYTES = 16 * 1024
        const val SIGNAL_INTERRUPT = 2
        const val SIGNAL_KILL = 9
        const val PATIENCE = 10
        const val PATIENCE_MILLIS = 40L
    }
}

/** The processes of this app, each with the one that started it. Android shows an app no others. */
private fun runningProcesses(): Map<Int, Int> = File("/proc").list().orEmpty().mapNotNull { name ->
    val process = name.toIntOrNull() ?: return@mapNotNull null
    try {
        // "123 (name of it) S 45 ...": the parent comes after the state. The name can hold anything.
        val fields = File("/proc/$name/stat").readText().substringAfterLast(')').trim().split(' ')
        // One that has ended, and only waits for its parent to notice, does not count.
        process.takeIf { fields[0] != "Z" }?.let { it to fields[1].toInt() }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}.toMap()
