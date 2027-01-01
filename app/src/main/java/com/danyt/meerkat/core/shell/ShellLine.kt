package com.danyt.meerkat.core.shell

/** What stands between two commands of a line, and with that, when the second one runs. */
enum class Connector(val sign: String) {
    /** The second one runs in any case. */
    Then(";"),

    /** Only when the first one worked. */
    And("&&"),

    /** Only when it did not. */
    Or("||"),

    /** At the same time, on what the first one prints. */
    Pipe("|"),
}

/**
 * One command of a line, as it was typed.
 *
 * @property next what comes after it, or null at the end of the line.
 * @property below the lines it is given to read, up to the one that ends them, for a command with "<<END" in it.
 */
data class Piece(val text: String, val next: Connector?, val below: String? = null) {
    /** The command with everything that belongs to it. */
    val whole: String get() = if (below == null) text else "$text\n$below"
}

/** What is wrong with a line that cannot be read. */
enum class SyntaxProblem { OpenQuote, OpenBracket, NothingBefore, NoFile, Background }

/** A line that cannot be read. [near] is the sign it is about, if there is one. */
class ShellSyntaxException(val problem: SyntaxProblem, val near: String = "") : Exception("$problem $near")

/**
 * Takes a line apart where its commands meet: at ";", "&&", "||", "|", and line breaks. Quotes, "\", "$(...)", and
 * brackets keep together what is in them, and a "#" at the start of a word begins a comment.
 *
 * This is not a shell. It only finds the app's own commands in a line; the rest goes to Android's shell as it is.
 */
fun splitLine(line: String): List<Piece> = LineSplitter(line).split()

private class LineSplitter(private val line: String) {
    /** A text that stands in the lines below: for which piece, and the line that ends it. */
    private class Below(val piece: Int, val stop: String, val afterTabs: Boolean)

    private val pieces = mutableListOf<Piece>()
    private val expected = mutableListOf<Below>()
    private var start = 0
    private var at = 0

    fun split(): List<Piece> {
        while (at < line.length) {
            val char = line[at]
            val next = line.getOrNull(at + 1)
            when {
                // The rest of the line is a comment, and gone with it.
                startsComment(line, at, start) -> end(Connector.Then, endOfRow(line, at) - at)
                char == '\n' -> {
                    end(Connector.Then, 1)
                    takeTexts()
                }
                char == ';' && next != ';' -> end(Connector.Then, 1)
                char == '&' && next == '&' -> end(Connector.And, 2)
                char == '|' && next == '|' -> end(Connector.Or, 2)
                char == '|' -> end(Connector.Pipe, if (next == '&') 2 else 1)
                startsBackground(line, at) -> throw ShellSyntaxException(SyntaxProblem.Background, "&")
                line.startsWith("<<<", at) -> at += 3
                line.startsWith(">|", at) -> at += 2
                char == '<' && next == '<' -> {
                    val stop = endOfStop(line, at)
                    val word = line.substring(at + 2, stop)
                    val ends = word.trimStart('-', ' ').replace(Quotes, "")
                    expected += Below(pieces.size, ends, afterTabs = word.startsWith("-"))
                    at = stop
                }
                else -> at = skip(line, at)
            }
        }
        end(null, 0)
        val last = pieces.lastOrNull() ?: return emptyList()
        // Nothing follows a sign at the very end of the line.
        if (last.next != null && last.next != Connector.Then) {
            throw ShellSyntaxException(SyntaxProblem.NothingBefore, last.next.sign)
        }
        pieces[pieces.lastIndex] = last.copy(next = null)
        return pieces
    }

    /** Ends the piece here. What comes next begins [length] characters further on. */
    private fun end(connector: Connector?, length: Int) {
        val text = trimmed(line.substring(start, at))
        if (text.isNotEmpty()) {
            pieces += Piece(text, connector)
        } else if (connector != null && connector != Connector.Then) {
            throw ShellSyntaxException(SyntaxProblem.NothingBefore, connector.sign)
        }
        at += length
        start = at
    }

    /** Gives the texts that begin here to the commands they are for. */
    private fun takeTexts() {
        expected.forEach { text ->
            val from = at
            while (at < line.length) {
                val next = line.indexOf('\n', at).let { if (it < 0) line.length else it }
                val row = line.substring(at, next)
                at = (next + 1).coerceAtMost(line.length)
                if ((if (text.afterTabs) row.trimStart('\t') else row) == text.stop) break
            }
            pieces[text.piece] = pieces[text.piece].copy(below = line.substring(from, at).removeSuffix("\n"))
        }
        expected.clear()
        start = at
    }
}

/** [text] without the blanks and the continued line breaks around it. A blank behind a "\" is part of a word. */
private fun trimmed(text: String): String {
    var end = text.length
    while (end > 0 && text[end - 1].isWhitespace()) {
        val isEscaped = text.substring(0, end - 1).takeLastWhile { it == '\\' }.length % 2 == 1
        if (isEscaped && text[end - 1] != '\n') break
        end -= if (isEscaped) 2 else 1
    }
    var from = 0
    while (from < end && (text[from].isWhitespace() || text.startsWith("\\\n", from))) {
        from += if (text[from] == '\\') 2 else 1
    }
    return if (from < end) text.substring(from, end) else ""
}

/** Where the word behind the "<<" at [at] ends. It says which line ends the text below. */
private fun endOfStop(text: String, at: Int): Int {
    var end = at + 2
    if (text.getOrNull(end) == '-') end++
    while (text.getOrNull(end) == ' ') end++
    while (end < text.length && !text[end].isWhitespace() && text[end] !in ";|&<>()") end = skip(text, end)
    return end
}

/** Whether the "&" at [at] sends a command to the background. Not in "&&", "|&", "2>&1", and "&>file". */
private fun startsBackground(line: String, at: Int): Boolean {
    if (line[at] != '&') return false
    val before = line.getOrNull(at - 1)
    val after = line.getOrNull(at + 1)
    return after != '&' && after != '>' && (before == null || before !in "&|<>")
}

/**
 * Where to go on after what starts at [at]: one character, or everything up to the end of a quote or a bracket.
 *
 * @param isCode whether there are commands around it. Not in "$((...))", where an "&" is part of a sum, and not in
 *   "${...}", where a "#" begins no comment.
 */
private fun skip(line: String, at: Int, isCode: Boolean = true): Int = when (line[at]) {
    '\\' -> (at + 2).coerceAtMost(line.length)
    '\'' -> line.indexOf('\'', at + 1).let { if (it < 0) throw openQuote("'") else it + 1 }
    '"' -> skipQuoted(line, at)
    '`' -> skipUntil(line, at + 1, '`')
    '(' -> skipUntil(line, at + 1, ')', isCode && line.getOrNull(at + 1) != '(')
    '{' -> skipUntil(line, at + 1, '}', isCode && line.getOrNull(at - 1) != '$')
    else -> at + 1
}

private fun skipQuoted(line: String, from: Int): Int {
    var at = from + 1
    while (at < line.length) {
        when {
            line[at] == '"' -> return at + 1
            line[at] == '\\' -> at += 2
            line[at] == '$' && line.getOrNull(at + 1) == '(' -> at = skip(line, at + 1)
            else -> at++
        }
    }
    throw openQuote("\"")
}

private fun skipUntil(line: String, from: Int, end: Char, isCode: Boolean = true): Int {
    var at = from
    while (at < line.length) {
        if (line[at] == end) return at + 1
        if (isCode && startsBackground(line, at)) throw ShellSyntaxException(SyntaxProblem.Background, "&")
        at = when {
            // Behind a "{" goes on what is a word with it.
            !isCode || !startsComment(line, at, if (end == '}') -1 else from) -> skip(line, at, isCode)
            // Those quotes end a comment as well.
            end == '`' -> line.indexOf(end, at).let { if (it < 0) line.length else minOf(it, endOfRow(line, at)) }
            else -> endOfRow(line, at)
        }
    }
    throw if (end == '`') openQuote("`") else ShellSyntaxException(SyntaxProblem.OpenBracket, end.toString())
}

/** Whether a comment begins at [at]: with a "#" that is the start of a word, at [from] or behind a blank. */
private fun startsComment(line: String, at: Int, from: Int): Boolean {
    if (line[at] != '#') return false
    var before = at - 1
    // Lines that are continued are one.
    while (before > from && line.startsWith("\\\n", before - 1)) before -= 2
    if (before < from || at == from) return true
    val isEscaped = line.substring(0, before.coerceAtLeast(0)).takeLastWhile { it == '\\' }.length % 2 == 1
    return line.getOrNull(before)?.let { it == ';' || (it.isWhitespace() && !isEscaped) } == true
}

/** Where the row ends in which [at] is: at its line break, or at the end of [line]. */
private fun endOfRow(line: String, at: Int): Int = line.indexOf('\n', at).let { if (it < 0) line.length else it }

private fun openQuote(sign: String) = ShellSyntaxException(SyntaxProblem.OpenQuote, sign)

private val Quotes = Regex("['\"\\\\]")

/**
 * A [file] that a command writes to, from its start or at its end, or that it reads.
 *
 * @property typed the name as it was typed, when only a real shell can say what it is, as with "$(date).txt".
 */
data class Redirect(val file: String, val append: Boolean = false, val typed: String? = null)

/**
 * The words of one command, and where it reads from and writes to.
 *
 * @property bare the command as it was typed, without the parts about files.
 * @property output the file for what it prints, or null for the terminal or the next command.
 * @property errors the file for its messages, or null for the terminal.
 * @property joined whether its messages go where its output goes, as with "2>&1".
 * @property source the file it reads, or null.
 * @property below the text it reads instead: "<<END" with the lines below it, or null.
 * @property given the text it reads instead, as with "<<< text", or null. It is written down like the name of a file.
 * @property needsShell whether something in it only a real shell can work out, such as "*" or "$(...)".
 */
data class Words(
    val list: List<String>,
    val bare: String,
    val output: Redirect? = null,
    val errors: Redirect? = null,
    val joined: Boolean = false,
    val source: Redirect? = null,
    val below: String? = null,
    val given: Redirect? = null,
    val needsShell: Boolean = false,
)

/**
 * Takes a command apart into words, without the quotes, and with [variable] in place of "$NAME".
 *
 * @param text one command, with the lines below it if it reads some; see [Piece.whole].
 * @param variable the value of a variable, or null when there is none of that name.
 */
fun wordsOf(text: String, variable: (String) -> String? = { null }): Words = WordReader(text, variable).read()

private class WordReader(private val text: String, private val variable: (String) -> String?) {
    /** What the next word is the name of a file for. */
    private enum class Wanted(val arrow: String) {
        Output(">"), Errors(">"), Both(">"), Source("<"), Given("<<<")
    }

    private val words = mutableListOf<String>()
    private val bare = StringBuilder()
    private val word = StringBuilder()

    /** Whether a word has begun. An empty pair of quotes is a word too. */
    private var begun = false

    /** Where it begins, and whether only a real shell can say what it is. */
    private var from = 0
    private var isOpen = false

    private var needsShell = false
    private var output: Redirect? = null
    private var errors: Redirect? = null
    private var joined = false
    private var source: Redirect? = null
    private var below: String? = null
    private var given: Redirect? = null
    private var wanted: Wanted? = null
    private var append = false

    /** Up to where [text] is in [bare] already, or was left out of it. */
    private var kept = 0
    private var at = 0

    /** Where the command ends, and the lines below it begin. */
    private var end = text.length

    fun read(): Words {
        while (at < end) next()
        finish()
        wanted?.let { throw ShellSyntaxException(SyntaxProblem.NoFile, it.arrow) }
        if (kept < end) bare.append(text, kept, end)
        return Words(words, bare.toString().trim(), output, errors, joined, source, below, given, needsShell)
    }

    /** The first word, or null when there is none. What is wrong behind it does not matter. */
    fun first(): String? {
        while (at < end && words.isEmpty()) next()
        if (words.isEmpty()) finish()
        return words.firstOrNull()
    }

    private fun next() {
        val char = text[at]
        when {
            char.isWhitespace() -> {
                finish()
                at++
            }
            text.startsWith("<<", at) && text.getOrNull(at + 2) != '<' -> readBelow()
            char == '>' || char == '<' || (char == '&' && text.getOrNull(at + 1) == '>') -> readArrow()
            // A line that ends with it goes on in the next one.
            text.startsWith("\\\n", at) -> at += 2
            char == '\\' -> {
                begin()
                text.getOrNull(at + 1)?.let(word::append)
                at = (at + 2).coerceAtMost(text.length)
            }
            char == '\'' -> {
                val close = text.indexOf('\'', at + 1)
                if (close < 0) throw openQuote("'")
                begin()
                word.append(text, at + 1, close)
                at = close + 1
            }
            char == '"' -> readQuoted()
            char == '`' || char == '(' || text.startsWith("$(", at) -> readBlock()
            char == '$' -> readVariable(quoted = false)
            else -> {
                begin()
                // Names of files to be filled in, and home folders.
                if (wanted == null && (char in "*?[" || (char == '~' && word.isEmpty()))) isOpen = true
                word.append(char)
                at++
            }
        }
    }

    private fun begin() {
        if (!begun) from = at
        begun = true
    }

    private fun finish() {
        if (!begun) return
        val file = Redirect(word.toString(), append, typed = if (isOpen) text.substring(from, at) else null)
        when (wanted) {
            null -> {
                words += word.toString()
                needsShell = needsShell || isOpen
            }
            Wanted.Output -> output = file
            Wanted.Errors -> errors = file
            Wanted.Both -> {
                output = file
                joined = true
            }
            Wanted.Source -> source = file
            Wanted.Given -> given = file
        }
        if (wanted != null) kept = at
        wanted = null
        drop()
    }

    private fun drop() {
        word.clear()
        begun = false
        isOpen = false
    }

    /** Reads ">", ">>", ">|", "2>", "&>", "<", "<<<", and "2>&1". */
    private fun readArrow() {
        // A number right in front says which output is meant: 1, or 2 for messages.
        val number = word.toString().takeIf { begun && wanted == null && it.length == 1 && it[0].isDigit() }
        val start = if (number != null) at - 1 else at
        if (number != null) drop() else finish()
        if (wanted != null) throw ShellSyntaxException(SyntaxProblem.NoFile, text[at].toString())
        if (start > kept) bare.append(text, kept, start)
        val both = text[at] == '&'
        if (both) at++
        val isGiven = text.startsWith("<<<", at)
        val arrow = text[at]
        at += if (isGiven) 3 else 1
        append = arrow == '>' && text.getOrNull(at) == '>'
        if (append || (arrow == '>' && text.getOrNull(at) == '|')) at++
        val target = text.getOrNull(at + 1)
        if (arrow == '>' && text.getOrNull(at) == '&' && (target == '1' || target == '2' || target == '-')) {
            // One output into the other. Only the messages can go with the rest.
            if (number == "2" && target == '1') joined = true
            at += 2
            kept = at
            return
        }
        wanted = when {
            isGiven -> Wanted.Given
            arrow == '<' -> Wanted.Source
            both -> Wanted.Both
            number == "2" -> Wanted.Errors
            else -> Wanted.Output
        }
        kept = at
    }

    /** Reads "<<END": what the command is given to read stands in the lines below it. */
    private fun readBelow() {
        finish()
        if (at > kept) bare.append(text, kept, at)
        val stop = endOfStop(text, at)
        end = stop
        while (end < text.length && text[end] != '\n') end = skip(text, end)
        below = text.substring(at, stop) + text.substring(end)
        at = stop
        kept = stop
    }

    private fun readQuoted() {
        begin()
        at++
        while (true) {
            val char = text.getOrNull(at) ?: throw openQuote("\"")
            when {
                char == '"' -> {
                    at++
                    return
                }
                text.startsWith("\\\n", at) -> at += 2
                char == '\\' && text.getOrNull(at + 1)?.let { it in "\"\\$`" } == true -> {
                    word.append(text[at + 1])
                    at += 2
                }
                char == '`' || text.startsWith("$(", at) -> readBlock()
                char == '$' -> readVariable(quoted = true)
                else -> {
                    word.append(char)
                    at++
                }
            }
        }
    }

    /** Takes "$(...)", "`...`", "(...)", and "${...}" as they are. What is in them is none of this command's words. */
    private fun readBlock() {
        begin()
        val close = skip(text, if (text[at] == '$') at + 1 else at)
        word.append(text, at, close)
        isOpen = true
        at = close
    }

    private fun readVariable(quoted: Boolean) {
        val braces = text.getOrNull(at + 1) == '{'
        val start = at + if (braces) 2 else 1
        var stop = start
        while (stop < text.length && (text[stop].isLetterOrDigit() || text[stop] == '_')) stop++
        val name = text.substring(start, stop)
        // Such as "${name%.txt}".
        if (braces && (name.isEmpty() || text.getOrNull(stop) != '}')) return readBlock()
        if (name.isEmpty()) {
            begin()
            // Such as "$?". A lone sign is only that.
            val next = text.getOrNull(at + 1)
            if (next != null && !next.isWhitespace() && next != '"') isOpen = true
            word.append('$')
            at++
            return
        }
        val value = variable(name).orEmpty()
        if (quoted || value.isNotEmpty()) begin()
        // Without quotes, a value of several words is several words.
        if (!quoted && wanted == null && value.any(Char::isWhitespace)) isOpen = true
        word.append(value)
        at = stop + if (braces) 1 else 0
    }
}

/** The word that names the command in [piece], or null when it does not begin with a plain word. */
fun commandOf(piece: String): String? {
    val first = try {
        WordReader(piece) { null }.first()
    } catch (_: ShellSyntaxException) {
        null
    } ?: return null
    // "\ping" and "'ping'" are how to reach Android's own program of that name.
    return first.takeIf { piece.startsWith(it) }
}

/** [text] the way it has to stand on a line to be one word, with nothing in it that a shell would act on. */
fun plainWord(text: String): String {
    val isPlain = text.isNotEmpty() && text.all { it.isLetterOrDigit() || it in "._-:/@%+" }
    return if (isPlain) text else "'" + text.filterNot(Char::isISOControl).replace("'", "'\\''") + "'"
}

/** Whether [word] begins something only a real shell can carry out, such as a loop. */
fun isShellWord(word: String): Boolean = word in ShellWords

private val ShellWords = setOf(
    "if", "then", "elif", "else", "fi", "for", "while", "until", "do", "done", "case", "esac", "select", "function",
    "time", "!", "[[",
)

/**
 * The names of all commands in a line that goes to a real shell as it is: also those in loops, brackets, and "$(...)",
 * and behind words such as "time". Names in quotes are not among them, as that is how to reach Android's own programs.
 */
fun commandsIn(pieces: List<Piece>): List<String> {
    // Line breaks count like ";", and the texts below some of the commands are looked at apart from them.
    val finder = CommandFinder(pieces.joinToString("") { it.text + it.next?.sign.orEmpty() })
    finder.lookInCommands()
    return finder.names + pieces.flatMap { commandsBelow(it.text, it.below.orEmpty()) }
}

/** The same for the words of a command: those in "$(...)" and "`...`". */
fun commandsWithin(words: String): List<String> = CommandFinder(words).apply { lookInWords() }.names

/** The same for the lines [below] a [command], where quotes are only signs. */
fun commandsBelow(command: String, below: String): List<String> =
    // With the word behind "<<" in quotes, nothing in them is filled in.
    if (QuotedStop.containsMatchIn(command)) {
        emptyList()
    } else {
        CommandFinder(below).apply { lookInWords(hasQuotes = false) }.names
    }

private val QuotedStop = Regex("<<-?\\s*[\"'\\\\]")

private class CommandFinder(private val text: String) {
    val names = mutableListOf<String>()

    /** Looks from [from] to [end], where there are commands. */
    fun lookInCommands(from: Int = 0, end: Int = text.length) {
        var at = from
        // Whether the next word names a command.
        var expected = true
        // Whether it is what a "case" looks for, before the ")".
        var isPattern = false
        while (at < end) {
            val char = text[at]
            when {
                // Words are taken whole below, so it begins one.
                char == '#' -> at = endOfRow(text, at).coerceAtMost(end)
                text.startsWith(";;", at) -> {
                    isPattern = true
                    at += 2
                }
                char == ')' || char in ";|&\n" -> {
                    if (char == ')') isPattern = false
                    expected = !isPattern
                    at++
                }
                char.isWhitespace() -> at++
                char == '{' && text.getOrNull(at + 1)?.isWhitespace() == true -> {
                    expected = !isPattern
                    at++
                }
                char == '(' -> {
                    val close = skip(text, at)
                    // A sum, a list of words as in "names=(a b)", or what a "case" looks for.
                    val hasWords = text.startsWith("((", at) || (at > from && text[at - 1] == '=') || isPattern
                    if (hasWords) lookInWords(at, close) else lookInCommands(at + 1, close - 1)
                    // What a function does comes behind "name()", and what a "case" does behind "(a)".
                    if (close == at + 2 || isPattern) expected = true
                    isPattern = false
                    at = close
                }
                char == '<' || char == '>' -> at = skipFile(at, end)
                else -> {
                    val stop = endOfWord(at, end)
                    val word = text.substring(at, stop)
                    lookInWords(at, stop)
                    // As in "2>file", or "NAME=value" for the command behind it.
                    val isOther = text.getOrNull(stop) in Arrows && word.all(Char::isDigit) ||
                        Assignment.containsMatchIn(word) || word in Openers
                    if (isPattern) {
                        if (word == "esac") isPattern = false
                    } else if (expected && !isOther) {
                        names += word
                        expected = false
                        isPattern = word == "case"
                    }
                    at = stop
                }
            }
        }
    }

    /** Looks from [from] to [end], where there are only words, and what is in quotes. */
    fun lookInWords(from: Int = 0, end: Int = text.length, hasQuotes: Boolean = true) {
        var at = from
        var isQuoted = false
        while (at < end) {
            val char = text[at]
            when {
                char == '\\' -> at += 2
                char == '\'' && hasQuotes && !isQuoted -> at = skip(text, at)
                char == '"' && hasQuotes -> {
                    isQuoted = !isQuoted
                    at++
                }
                char == '`' || (text.startsWith("$(", at) && !text.startsWith("$((", at)) -> {
                    val open = if (char == '`') at else at + 1
                    val close = skip(text, open)
                    lookInCommands(open + 1, close - 1)
                    at = close
                }
                else -> at++
            }
        }
    }

    /** Goes past an arrow and the file behind it, or into the brackets of "<(...)". */
    private fun skipFile(from: Int, end: Int): Int {
        var at = from
        while (at < end && text[at] in "<>&|-") at++
        if (at < end && text[at] == '(') return at
        while (at < end && text[at] == ' ') at++
        val stop = endOfWord(at, end)
        lookInWords(at, stop)
        return stop
    }

    private fun endOfWord(from: Int, end: Int): Int {
        var at = from
        while (at < end && !text[at].isWhitespace() && (text[at] !in ";|&()<>")) {
            val isBlock = text.startsWith("$(", at) || text.startsWith("\${", at)
            at = skip(text, if (isBlock) at + 1 else at)
        }
        return at.coerceAtMost(end)
    }

    private companion object {
        val Arrows = setOf('<', '>')
        val Assignment = Regex("^[A-Za-z_][A-Za-z0-9_]*\\+?=")

        /** Words with a command behind them. */
        val Openers = setOf("if", "then", "elif", "else", "while", "until", "do", "!", "time")
    }
}
