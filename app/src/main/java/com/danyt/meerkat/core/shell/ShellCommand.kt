package com.danyt.meerkat.core.shell

import android.content.res.Resources
import androidx.annotation.StringRes
import com.danyt.meerkat.R
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.nearby.NfcTag
import com.danyt.meerkat.core.permission.AndroidPage
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.storage.ChosenFile
import com.danyt.meerkat.core.terminal.LiveTerminal
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow

/** How a command ended, as a number: 0 when it worked. The others are those that shells use. */
object ShellStatus {
    const val OK = 0
    const val FAILED = 1
    const val MISUSED = 2
    const val NOT_FOUND = 127
    const val STOPPED = 130
}

/** The groups that "help" lists the commands in. */
enum class CommandGroup(@get:StringRes val title: Int) {
    Network(R.string.shell_group_network),
    Connections(R.string.shell_group_connections),
    Radio(R.string.shell_group_radio),
    Device(R.string.shell_group_device),
    Terminal(R.string.shell_group_terminal),
}

/**
 * An option of a command. This one description reads it, completes it, and explains it in the command's help.
 *
 * @property names how it can be written, the usual way first, such as "-c" and "--count".
 * @property value what has to come after it, as the help calls it, or null when nothing does.
 * @property about what it does, in a few words.
 */
class ShellOption(vararg val names: String, val value: String? = null, @param:StringRes val about: Int)

/**
 * One of the app's own commands.
 *
 * @property name what is typed to run it.
 * @property summary what it does, in a few words.
 * @property usage how it is called, without its options, such as "ping host". One line for each way.
 * @property about more to know about it, for its help, or null.
 * @property aliases other names for it.
 */
abstract class ShellCommand(
    val name: String,
    val group: CommandGroup,
    @param:StringRes val summary: Int,
    val usage: List<String>,
    @param:StringRes val about: Int? = null,
    val options: List<ShellOption> = emptyList(),
    val aliases: List<String> = emptyList(),
) {
    /** Whether it may go on while the terminal is not in front. What uses a radio or opens a port may not. */
    open val inBackground: Boolean get() = true

    /** Whether "help" lists it and it is suggested. Not for those that only say where to look instead. */
    open val isListed: Boolean get() = true

    /** Whether a line with it is offered again on an empty line. Not for what is done once, such as a setting. */
    open val isRepeated: Boolean get() = group != CommandGroup.Terminal

    /** Runs it. Returns how it ended; see [ShellStatus]. A [ShellException] is shown as its message. */
    abstract suspend fun run(call: ShellCall): Int

    /**
     * What can come after [words], which begin with the command's name. Options need not be in it. The caller picks
     * those that fit what was typed so far, and writes them so that each is one word.
     */
    open fun suggest(words: List<String>, known: KnownNames): List<String> = emptyList()
}

/** Names worth suggesting, from what the app has seen or stored. */
interface KnownNames {
    /** Devices found by the last scan and hosts used before, by name or address. */
    val hosts: List<String>

    /** The stored SSH servers. */
    val servers: List<String>

    /** The computers stored for Wake-on-LAN. */
    val sleepers: List<String>
}

/**
 * One use of a command.
 *
 * @property name the name it was called by, which can be an alias.
 * @property input what is piped into it, or null when there is only the keyboard; see [ShellDesk.readLine].
 * @property error gets messages, which belong on the screen also when the output goes elsewhere.
 */
class ShellCall(
    val command: ShellCommand,
    val name: String,
    val args: List<String>,
    val output: ShellOutput,
    val error: ShellOutput,
    val input: ShellInput?,
    val resources: Resources,
    val desk: ShellDesk,
) {
    /** How wide the terminal is, in characters. */
    val columns: Int get() = desk.terminal.size.first

    suspend fun line(text: String = "") = output.line(text)

    /** Prints a sentence, which on the screen is broken between words, and looks the way [style] makes it look. */
    suspend fun say(text: String, style: (String) -> String = { it }) =
        output.line(broken(text, output).joinToString("\n", transform = style))

    /** Prints a message of this command, as in "ping: ...". */
    suspend fun complain(text: String) = error.line(broken("$name: $text", error).joinToString("\n"))

    private fun broken(text: String, to: ShellOutput) = if (to.isTerminal) wrap(text, columns) else listOf(text)

    /**
     * Shows [text] below everything that was printed, in place of the one before it, or takes it away. For how far
     * something has come. Goes nowhere but to the screen.
     */
    fun progress(text: String?) = desk.progress(text)

    /** Hands over what this command has found as a table; see [ShellOutput.take]. */
    fun found(report: Report) = output.take(report)

    /** Asks a question that is answered with yes or no. Everything else, and nothing, means no. */
    suspend fun agrees(question: String): Boolean {
        val answer = desk.readLine("$question ${text(R.string.shell_yes_no)} ") ?: return false
        return answer.trim().lowercase().let { it == "y" || it == "yes" }
    }

    fun text(@StringRes id: Int, vararg args: Any): String = resources.getString(id, *args)

    /** [text] in the colours of the terminal, unless it goes to a file or another command. */
    fun bold(text: String) = styled(text, "1")
    fun dim(text: String) = styled(text, "90")
    fun good(text: String) = styled(text, "32")
    fun bad(text: String) = styled(text, "31")
    fun accent(text: String) = styled(text, "34")

    private fun styled(text: String, code: String) =
        if (output.isTerminal && text.isNotEmpty()) "\u001B[${code}m$text\u001B[0m" else text
}

/** Where the user sits: the keyboard, the screen, and the app around the terminal. */
interface ShellDesk {
    val terminal: LiveTerminal

    /** The app's own commands. */
    val commands: List<ShellCommand>

    /** The lines entered so far. */
    val history: ShellHistory

    /** The line that runs now. Null when it began with a blank: such a line is not to be kept anywhere. */
    val thisLine: String?

    /** The line before that, in the same way. */
    val lastLine: String?

    /** What the line before this one printed, without colours. */
    val lastOutput: KeptText

    /** What the line before this one has found as a table. Null when that was only text, or of several commands. */
    val lastReport: Report?

    /**
     * Lets [lastLine] and what it printed stay what they are for the next line, if this command is alone on its line.
     * For one that only does something with them, and may be followed by another such one.
     */
    fun keepLast()

    /**
     * Asks for a line, which can be corrected until Enter is pressed. Null when the user has nothing more to say.
     *
     * @param hidden for a password: nothing of it is shown.
     */
    suspend fun readLine(prompt: String = "", hidden: Boolean = false): String?

    /**
     * While [block] runs, gives every key to [onType] as it is pressed, Ctrl+C too, and every new size of the
     * terminal to [onResize].
     */
    suspend fun <T> withKeys(
        onType: (String) -> Unit,
        onResize: (columns: Int, rows: Int) -> Unit,
        block: suspend () -> T,
    ): T

    /** See [ShellCall.progress]. */
    fun progress(text: String?)

    /** Keeps the screen's content out of screenshots from now on, because of what is on it. */
    fun hide()

    /** Empties the terminal, with everything that has scrolled off it. */
    fun clear()

    /** Whether devices on the local network can be reached without asking first; see [allowLocalNetwork]. */
    val reachesLocalNetwork: Boolean

    /** Asks Android for all of [permissions]. False when one is refused, or nobody is there to ask. */
    suspend fun allow(permissions: List<String>): Boolean

    /** The same for reaching devices on the local network, which only newer versions ask about. */
    suspend fun allowLocalNetwork(): Boolean

    /** The NFC tags held to the back of the device while someone collects them. Nothing without a screen. */
    fun tags(): Flow<NfcTag>

    /**
     * Has Android find out whether the device's owner is there, by fingerprint, face, or screen lock. It shows [title],
     * and [message] says what for.
     */
    suspend fun confirmOwner(title: String, message: String): Boolean

    /**
     * Has the user choose a file with Android's file picker, and reads it if it has at most [maxBytes]. Null when they
     * have not chosen one. Ends the command when the terminal is not on the screen, as [saveFile] does.
     */
    suspend fun chooseFile(maxBytes: Int): ChosenFile?

    /**
     * The same for a file of any size, which [read] goes through from its beginning. Throws [IOException] when it
     * cannot be opened.
     */
    suspend fun <T : Any> readFile(read: suspend (InputStream) -> T): T?

    /**
     * Has the user choose where to keep a file that [write] fills, for which [name] is suggested. Null when they have
     * not, and otherwise whether it was written.
     *
     * @param type what kind of file it is, such as "text/csv".
     */
    suspend fun saveFile(name: String, type: String, write: suspend (OutputStream) -> Unit): Boolean?

    /** Shows another part of the app. False when the terminal is not on the screen, and nothing was done. */
    fun open(place: AppPlace): Boolean

    /** Puts [text] on the clipboard. False when the terminal is not on the screen, and nothing was done. */
    fun copy(text: String): Boolean

    /** Ends the terminal. */
    fun close()
}

/** A part of the app that a command can open. */
sealed interface AppPlace {
    data class Link(val link: ToolLink) : AppPlace

    /** The LAN scanner with a target filled in. */
    data class LanScanner(val target: String) : AppPlace

    /** An SSH session that has been started, by its id. */
    data class SshSession(val id: String) : AppPlace

    /** A saved report, by its id. */
    data class Report(val id: String) : AppPlace

    /** A tool or a page, by its route in the app, such as "lan" or "settings". */
    data class Page(val route: String) : AppPlace

    /** The form for a stored SSH server, by its id. */
    data class SshHost(val id: String) : AppPlace

    /** A page of Android's settings, which is outside of the app. */
    data class Android(val page: AndroidPage) : AppPlace
}

/** Ends a command with a message for the user: the text [message] with [args] put in. */
class ShellException(
    @param:StringRes val text: Int,
    vararg val args: Any,
    val status: Int = ShellStatus.FAILED,
) : Exception("shell message $text")

/** The same for a command that was not called the right way. The user is told where to read how it is. */
fun misused(@StringRes text: Int, vararg args: Any) = ShellException(text, *args, status = ShellStatus.MISUSED)

/**
 * What a command was called with.
 *
 * @property rest the words that belong to no option.
 */
class ShellArguments internal constructor(private val given: Map<ShellOption, String?>, val rest: List<String>) {
    fun has(option: ShellOption): Boolean = option in given

    /** What came after [option], or null when it was not given. */
    fun value(option: ShellOption): String? = given[option]

    /** The same as a number in [range]. Ends the command when it is none. */
    fun number(option: ShellOption, range: IntRange): Int? {
        val text = value(option) ?: return null
        return text.toIntOrNull()?.takeIf { it in range }
            ?: throw misused(R.string.shell_bad_number, text, range.first, range.last)
    }

    /** The same as a number of seconds in [range], with a decimal point if need be. Gives milliseconds. */
    fun seconds(option: ShellOption, range: ClosedFloatingPointRange<Double>): Long? {
        val text = value(option) ?: return null
        val seconds = text.toDoubleOrNull()?.takeIf { it in range } ?: throw misused(
            R.string.shell_bad_seconds,
            text,
            plainNumber(range.start),
            plainNumber(range.endInclusive),
        )
        return (seconds * MILLIS).toLong()
    }

    /** The only word besides the options. Ends the command with [missing] when there is none. */
    fun single(@StringRes missing: Int): String {
        atMost(1)
        return rest.firstOrNull() ?: throw misused(missing)
    }

    /** Ends the command when there are more than [count] words besides the options. */
    fun atMost(count: Int) {
        rest.getOrNull(count)?.let { throw misused(R.string.shell_too_many, it) }
    }

    private fun plainNumber(value: Double) = value.toString().removeSuffix(".0")

    private companion object {
        const val MILLIS = 1_000
    }
}

/**
 * Takes the words of this call apart by the options its command has, in the ways the usual programs do: "-c 4", "-c4",
 * "-nv" for "-n -v", "--count=4", and "--" before words that begin with a dash. Ends the command when one of them is
 * not known.
 */
fun ShellCall.arguments(): ShellArguments {
    val byName = command.options.flatMap { option -> option.names.map { it to option } }.toMap()
    val given = linkedMapOf<ShellOption, String?>()
    val rest = mutableListOf<String>()
    var at = 0

    fun next(name: String) = args.getOrNull(++at) ?: throw misused(R.string.shell_missing_value, name)

    /** Takes "-nvc4" apart: letters without a value, and at the end perhaps one with it. */
    fun cluster(word: String) {
        for (index in 1 until word.length) {
            val option = byName["-${word[index]}"] ?: throw misused(R.string.shell_unknown_option, word)
            if (option.value == null) {
                given[option] = null
            } else {
                given[option] = word.substring(index + 1).ifEmpty { next("-${word[index]}") }
                return
            }
        }
    }

    while (at < args.size) {
        val word = args[at]
        val option = byName[word]
        when {
            word == "--" -> {
                rest += args.drop(at + 1)
                break
            }
            !word.startsWith("-") || word == "-" -> rest += word
            option != null -> given[option] = if (option.value == null) null else next(word)
            word.startsWith("--") -> {
                val long = byName[word.substringBefore('=')]?.takeIf { it.value != null && '=' in word }
                    ?: throw misused(R.string.shell_unknown_option, word)
                given[long] = word.substringAfter('=')
            }
            else -> cluster(word)
        }
        at++
    }
    return ShellArguments(given, rest)
}
