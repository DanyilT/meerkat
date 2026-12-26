package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellOption
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments

/** "help": every command in a line, or how one of them is used. */
class HelpCommand : ShellCommand(
    name = "help",
    group = CommandGroup.Terminal,
    summary = R.string.shell_help,
    usage = listOf("help", "help command"),
    aliases = listOf("?", "man"),
) {
    override suspend fun run(call: ShellCall): Int {
        val wanted = call.arguments().rest.firstOrNull()
        if (wanted == null) call.overview() else call.explain(wanted)
        return ShellStatus.OK
    }

    private suspend fun ShellCall.overview() {
        val listed = desk.commands.filter { it.isListed }
        val width = listed.maxOf { it.name.length }
        CommandGroup.entries.forEach { group ->
            line(dim(text(group.title)))
            val commands = listed.filter { it.group == group }
            table(commands.map { listOf(bold(it.name.padEnd(width)), text(it.summary)) })
            line()
        }
        listOf(R.string.shell_help_one, R.string.shell_help_system, R.string.shell_help_keys).forEach { say(text(it)) }
    }

    private suspend fun ShellCall.explain(name: String) {
        val command = desk.commands.firstOrNull { it.name == name || name in it.aliases }
            ?: throw ShellException(R.string.shell_help_not_ours, name)
        say(text(command.summary))
        line()
        command.usage.forEach { line("  " + bold(it)) }
        if (command.options.isNotEmpty()) {
            line()
            table(
                command.options.map { option ->
                    val names = option.names.joinToString(", ") + option.value?.let { " $it" }.orEmpty()
                    listOf(accent(names), text(option.about))
                },
            )
        }
        command.about?.let { about ->
            line()
            say(text(about))
        }
        if (command.aliases.isNotEmpty()) {
            line()
            say(text(R.string.shell_help_aliases, command.aliases.joinToString(", ")), ::dim)
        }
    }

    override fun suggest(words: List<String>, known: KnownNames): List<String> = emptyList()
}

/**
 * "nmap": says how the same is done here. The program of that name is not part of the app: it is a trademark, has a
 * license of its own, and is made for computers.
 */
class NmapCommand(private val scan: ScanCommand) : ShellCommand(
    name = "nmap",
    group = CommandGroup.Network,
    summary = R.string.shell_nmap,
    usage = listOf("nmap"),
) {
    override val isListed: Boolean get() = false

    override suspend fun run(call: ShellCall): Int {
        // Options that "scan" has as well stay, and the others are left out.
        val known = scan.options.flatMap { it.names.toList() }.toSet()
        val withValue = scan.options.filter { it.value != null }.flatMap { it.names.toList() }.toSet()
        var keepsNext = false
        val kept = call.args.filter { word ->
            val keep = keepsNext || !word.startsWith("-") || word in known || withValue.any { word.startsWith(it) }
            keepsNext = word in withValue
            keep
        }
        call.say(call.text(R.string.shell_nmap_not_here))
        call.line()
        call.line("  " + call.bold((listOf("scan") + kept).joinToString(" ")))
        return ShellStatus.FAILED
    }
}

/** "history": the lines entered before. */
class HistoryCommand : ShellCommand(
    name = "history",
    group = CommandGroup.Terminal,
    summary = R.string.shell_history,
    usage = listOf("history", "history 20"),
    about = R.string.shell_history_about,
    options = listOf(Clear),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        if (arguments.has(Clear)) {
            call.desk.history.clear()
            call.line(call.text(R.string.shell_history_cleared))
            return ShellStatus.OK
        }
        val count = arguments.rest.firstOrNull()?.toIntOrNull()?.coerceAtLeast(1) ?: Int.MAX_VALUE
        val lines = call.desk.history.lines
        val first = (lines.size - count.toLong()).coerceAtLeast(0).toInt()
        call.table(
            lines.drop(first).mapIndexed { index, line -> listOf(call.dim("${first + index + 1}"), line) },
            right = setOf(0),
        )
        return ShellStatus.OK
    }

    private companion object {
        val Clear = ShellOption("-c", about = R.string.shell_history_clear)
    }
}

/** "clear": an empty terminal. */
class ClearCommand : ShellCommand(
    name = "clear",
    group = CommandGroup.Terminal,
    summary = R.string.shell_clear,
    usage = listOf("clear"),
) {
    override suspend fun run(call: ShellCall): Int {
        call.desk.clear()
        return ShellStatus.OK
    }
}

/** "exit": leaves the terminal, which starts anew the next time. */
class ExitCommand : ShellCommand(
    name = "exit",
    group = CommandGroup.Terminal,
    summary = R.string.shell_exit,
    usage = listOf("exit"),
    aliases = listOf("quit", "logout"),
) {
    override suspend fun run(call: ShellCall): Int {
        call.desk.close()
        return ShellStatus.OK
    }
}
