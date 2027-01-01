package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.core.nearby.NfcTag
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.shell.AppPlace
import com.danyt.meerkat.core.shell.KeptText
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellDesk
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellHistory
import com.danyt.meerkat.core.shell.TestResources
import com.danyt.meerkat.core.shell.TextInput
import com.danyt.meerkat.core.shell.TextOutput
import com.danyt.meerkat.core.storage.ChosenFile
import com.danyt.meerkat.core.storage.SealedText
import com.danyt.meerkat.core.storage.Sealer
import com.danyt.meerkat.core.terminal.LiveTerminal
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Changes nothing. */
class NoSealer : Sealer {
    override fun seal(plain: ByteArray) = plain
    override fun open(sealed: ByteArray) = sealed
}

/** The place of a user who answers from a list, for one command at a time without a terminal around it. */
class TestDesk(folder: File) : ShellDesk {
    /** What the user will say, the first answer first. Null for nothing. */
    val answers = ArrayDeque<String?>()

    /** What they were asked, and what they answered to a hidden question. */
    val asked = mutableListOf<String>()
    var opened: AppPlace? = null
    var chosen: ChosenFile? = null

    /** The last file that was written, as its name, its type, and its text. */
    var saved: Triple<String, String, String>? = null

    /** What is in that file. */
    var savedBytes = ByteArray(0)
    var isOwner = true
    var keepsLast = false
    private val resources = TestResources()

    override val terminal = LiveTerminal(60, 24)
    override var commands: List<ShellCommand> = emptyList()
    override val history = ShellHistory(SealedText(File(folder, "history"), NoSealer()))
    override var thisLine: String? = "scan"
    override var lastLine: String? = "ip"
    override var lastOutput = KeptText("")
    override var lastReport: Report? = null
    override val reachesLocalNetwork = true

    /** Runs [command] and gives what it prints. When it fails, the last line is why. */
    suspend fun run(command: ShellCommand, vararg args: String, input: String? = null): List<String> {
        val output = TextOutput()
        val piped = input?.let(::TextInput)
        val call = ShellCall(command, command.name, args.toList(), output, output, piped, resources, this)
        val problem = try {
            command.run(call)
            null
        } catch (error: ShellException) {
            resources.getString(error.text, *error.args)
        }
        return output.toString().trimEnd().lines().filter { it.isNotEmpty() } + listOfNotNull(problem)
    }

    override suspend fun readLine(prompt: String, hidden: Boolean): String? {
        asked += prompt.trim() + if (hidden) " (hidden)" else ""
        return answers.removeFirst()
    }

    override suspend fun confirmOwner(title: String, message: String) = isOwner
    override suspend fun chooseFile(maxBytes: Int) = chosen
    override suspend fun <T : Any> readFile(read: suspend (InputStream) -> T): T? {
        val file = chosen ?: return null
        return read((file.bytes ?: throw IOException("Cannot open the file")).inputStream())
    }

    override suspend fun saveFile(name: String, type: String, write: suspend (OutputStream) -> Unit): Boolean? {
        savedBytes = ByteArrayOutputStream().also { write(it) }.toByteArray()
        saved = Triple(name, type, savedBytes.decodeToString())
        return true
    }

    override fun open(place: AppPlace): Boolean {
        opened = place
        return true
    }

    override suspend fun <T> withKeys(
        onType: (String) -> Unit,
        onResize: (columns: Int, rows: Int) -> Unit,
        block: suspend () -> T,
    ): T = block()

    override fun keepLast() {
        keepsLast = true
    }

    override fun progress(text: String?) = Unit
    override fun hide() = Unit
    override fun clear() = Unit
    override suspend fun allow(permissions: List<String>) = true
    override suspend fun allowLocalNetwork() = true
    override fun tags(): Flow<NfcTag> = emptyFlow()
    override fun copy(text: String) = true
    override fun close() = Unit
}
