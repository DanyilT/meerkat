package com.danyt.meerkat.core.shell

import java.io.File

/**
 * Works out what the word at the cursor could become: a command, one of its options, a host the app knows, or a file.
 *
 * @param commands the app's own commands by name, with their other names.
 * @param recent the lines entered before, oldest first.
 */
class Completer(
    private val commands: Map<String, ShellCommand>,
    private val known: KnownNames,
    private val recent: () -> List<String> = { emptyList() },
) {
    private val own = commands.values.distinct().filter { it.isListed }

    /** Where the word at [cursor] begins. A sign with a "\" before it belongs to the word. */
    fun wordStart(text: String, cursor: Int): Int {
        var at = cursor
        while (at > 0 && (text[at - 1] !in WordEnds || text.getOrNull(at - 2) == '\\')) at--
        return at
    }

    /** Everything the word could become, in order. For Tab. */
    fun choices(text: String, cursor: Int, folder: File): List<String> {
        val from = wordStart(text, cursor)
        val word = text.substring(from, cursor)
        val words = wordsBefore(text, from)
        if (words.isEmpty()) {
            if ('/' in word) return files(word, folder)
            return (own.map { it.name } + SystemCommands).filter { it.startsWith(word) }.distinct().sorted()
        }
        val command = commands[words.first()] ?: return files(word, folder)
        if (word.startsWith("-")) return command.options.map { it.names.first() }.filter { it.startsWith(word) }
        val typed = word.replace(Escaped, "$1")
        // Some of them are what other devices call themselves, so none may be more than a word to the shell.
        val names = command.suggest(words, known).filter { it.startsWith(typed, ignoreCase = true) }.map(::asWord)
        return names.ifEmpty { files(word, folder) }.distinct()
    }

    /** [text] the way it has to be typed to be one plain word. */
    private fun asWord(text: String) = text.filterNot(Char::isISOControl).replace(Special, "\\\\$0")

    /** A few of them for a row of buttons. On an empty line: what was entered lately, and what is a good start. */
    fun suggestions(text: String, cursor: Int, folder: File): List<String> {
        if (text.isBlank()) return (lately() + Starters).distinct().take(MAX_SUGGESTIONS)
        // In the middle of a word there is nothing to add.
        if (cursor < text.length && text[cursor] !in WordEnds) return emptyList()
        val from = wordStart(text, cursor)
        val word = text.substring(from, cursor)
        val words = wordsBefore(text, from)
        val found = when {
            words.isNotEmpty() -> choices(text, cursor, folder)
            // Only names that say what they do. The other ones are for those who know them.
            else -> own.map { it.name }.filter { it.startsWith(word) }.sorted()
        }
        return found.filter { it != word }.take(MAX_SUGGESTIONS)
    }

    /** What was entered last, and is short enough for a button. On an empty line the suggestions begin with these. */
    fun lately(): List<String> = recent().asReversed().asSequence().distinct()
        .filter { it.length <= SHORT && '\n' !in it }
        .filter { commands[it.trim().substringBefore(' ')]?.isRepeated != false }
        .take(LATELY)
        .toList()

    /** The words of the command that the word at [from] belongs to, without that word. */
    private fun wordsBefore(text: String, from: Int): List<String> {
        val start = text.substring(0, from).indexOfLast { it in "|;&\n" } + 1
        return text.substring(start, from).split(' ').filter { it.isNotEmpty() }
    }

    private fun files(typed: String, folder: File): List<String> {
        val word = typed.replace(Escaped, "$1")
        val path = word.substringBeforeLast('/', "")
        val name = word.substringAfterLast('/')
        val within = when {
            '/' !in word -> folder
            word.startsWith("/") -> File("$path/")
            word.startsWith("~") -> return emptyList()
            else -> File(folder, path)
        }
        val front = if ('/' in word) "$path/" else ""
        return within.listFiles().orEmpty()
            .filter { it.name.startsWith(name) && (name.startsWith(".") || !it.name.startsWith(".")) }
            // Nobody can type those, and on a terminal they do things.
            .filter { file -> file.name.none(Char::isISOControl) }
            .map { asWord(front + it.name) + if (it.isDirectory) "/" else "" }
            .sorted()
    }

    private companion object {
        const val WordEnds = " |;&\n<>()"

        /** What means something to a shell, and needs a "\" before it to be only a sign. */
        val Special = Regex("[\\s'\"\\\\$|;&<>()*?\\[\\]\\{\\}`!#]")
        val Escaped = Regex("\\\\(.)")
        const val MAX_SUGGESTIONS = 12
        const val LATELY = 3

        /** Longer lines would fill the row of suggestions by themselves. */
        const val SHORT = 28
        val Starters = listOf("help", "scan", "ping", "wifi", "device", "ip", "dig", "ssh", "speedtest")

        /** What comes with Android and is of use to an app. Android does not let apps look for themselves. */
        val SystemCommands = listOf(
            "awk", "base64", "basename", "bc", "cal", "cat", "cd", "chmod", "cmp", "cp", "cut", "date", "dd", "df",
            "diff", "dirname", "du", "echo", "env", "expr", "false", "file", "find", "free", "getprop", "grep",
            "gunzip", "gzip", "head", "hostname", "id", "kill", "ln", "logcat", "ls", "md5sum", "mkdir", "more", "mv",
            "nl", "od", "paste", "printenv", "printf", "ps", "pwd", "readlink", "realpath", "rev", "rm", "rmdir",
            "sed", "seq", "sha1sum", "sha256sum", "sleep", "sort", "split", "stat", "strings", "tail", "tar", "tee",
            "test", "time", "top", "touch", "tr", "true", "uname", "uniq", "unzip", "uptime", "vmstat", "wc", "which",
            "whoami", "xargs", "xxd", "yes",
        )
    }
}
