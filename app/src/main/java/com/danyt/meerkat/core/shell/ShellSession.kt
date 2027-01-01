package com.danyt.meerkat.core.shell

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.nearby.NfcTag
import com.danyt.meerkat.core.net.connectProblem
import com.danyt.meerkat.core.reports.MAX_REPORT_ROWS
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.storage.ChosenFile
import com.danyt.meerkat.core.terminal.LiveTerminal
import com.danyt.meerkat.core.terminal.Terminal
import com.danyt.meerkat.core.text.message
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Where the command line stands.
 *
 * @property running the line that runs, or null while the user can type the next one.
 * @property needsScreen whether what runs ends when the user leaves; see [ShellCommand.inBackground].
 * @property suggestions what the word at the cursor could become, for a tap.
 * @property lately how many of them, from the first one on, are lines that were entered before.
 * @property next the line that runs after this one, because the user has picked it while this one runs.
 * @property hidden whether something on the screen is nobody else's business.
 */
data class ShellState(
    val running: String? = null,
    val needsScreen: Boolean = false,
    val suggestions: List<String> = emptyList(),
    val lately: Int = 0,
    val next: String? = null,
    val hidden: Boolean = false,
)

/** What Android lets the app do at the moment. */
interface ShellAccess {
    fun has(permission: String): Boolean

    /** Whether devices on the local network can be reached. */
    fun hasLocalNetwork(): Boolean
}

/** What the command line needs from the screen it is shown on, while there is one. */
interface ShellHost {
    /** Asks the user for all of [permissions]. True when they are there afterwards. */
    suspend fun allow(permissions: List<String>): Boolean
    suspend fun allowLocalNetwork(): Boolean

    /** See the functions of the same names in [ShellDesk]. */
    suspend fun confirmOwner(title: String, message: String): Boolean
    suspend fun chooseFile(maxBytes: Int): ChosenFile?
    suspend fun <T : Any> readFile(read: suspend (InputStream) -> T): T?
    suspend fun saveFile(name: String, type: String, write: suspend (OutputStream) -> Unit): Boolean?

    /** Reads NFC tags while someone collects this. */
    fun tags(): Flow<NfcTag>
    fun open(place: AppPlace)
    fun copy(text: String)
    fun close()
}

/**
 * The app's command line: a prompt, the line being typed, and what the commands print, all on one [terminal].
 *
 * It knows the app's own [commands], and gives everything else to Android's shell. It belongs to no screen, so what
 * runs goes on while the user looks at something else, and the text is still there afterwards.
 *
 * @param known names to suggest.
 * @param home the folder the user starts in.
 */
class ShellSession(
    override val commands: List<ShellCommand>,
    private val resources: Resources,
    private val system: SystemShell,
    override val history: ShellHistory,
    known: KnownNames,
    private val access: ShellAccess,
    private val home: File,
    private val scope: CoroutineScope,
) : ShellDesk {
    override val terminal = LiveTerminal()
    private val byName = commands.flatMap { command -> (command.aliases + command.name).map { it to command } }.toMap()
    private val completer = Completer(byName, known, recent = { history.lines })

    private val _state = MutableStateFlow(ShellState())
    val state: StateFlow<ShellState> = _state.asStateFlow()

    /** The screen in front, or null while there is none. */
    @Volatile
    var host: ShellHost? = null

    private sealed interface Event {
        class Typed(val text: String) : Event
        data object Resized : Event
    }

    private val events = Channel<Event>(EVENTS_LIMIT)

    /** Done once the screen has said how wide the terminal is. */
    private val measured = CompletableDeferred<Unit>()

    /** Who gets what is typed. Guarded by [lock], like the editor and what is printed around it. */
    private sealed interface Reader {
        /** The user types a line, for the prompt or for a command that asked. */
        class Line(val editor: LineEditor, val done: CompletableDeferred<String?>, val forPrompt: Boolean) : Reader

        /** A command takes every key. */
        class Keys(val onType: (String) -> Unit, val onResize: (Int, Int) -> Unit) : Reader
    }

    private val lock = Any()
    private var reader: Reader? = null
    private val typedAhead = StringBuilder()

    /** What stood at the prompt when [run] took its place, for the next one. It never runs without the user's Enter. */
    private var draft: String? = null

    /** What [run] was given while there was no prompt. */
    private var waiting: String? = null
        set(value) {
            field = value
            _state.update { it.copy(next = value) }
        }

    /** Whether Ctrl+C was pressed since the last line was entered. */
    private var interrupted = false

    // By the one name that the shell knows the folder by, or it would not be recognized.
    private var own = home
    private var place = ShellPlace(home)

    /** How the last command has ended; see [ShellStatus]. */
    @Volatile
    private var status = ShellStatus.OK

    @Volatile
    private var current: Deferred<Int>? = null

    @Volatile
    private var currentInBackground = true

    /** What was ended because the user left, to tell them when they come back. */
    @Volatile
    private var endedByLeaving: Deferred<Int>? = null

    // What a command shows about how far it has come: one row under everything else, or null.
    private var progress: String? = null

    // What the running line and the one before it have printed, and what they found next to that.
    private val printing = TailBuffer()
    private var printed = KeptText("")
    private var finding: Report? = null
    override var lastReport: Report? = null
        private set

    @Volatile
    override var thisLine: String? = null
        private set

    @Volatile
    override var lastLine: String? = null
        private set

    /** See [keepLast]. */
    @Volatile
    private var keepsLast = false

    /** Whether the line that runs has only one command. */
    @Volatile
    private var isAlone = false
    private val started = AtomicBoolean(false)

    /** Shows the first prompt. Called when a screen opens; does nothing after the first time. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch(Dispatchers.Default) { listen() }
        scope.launch(Dispatchers.IO) {
            home.mkdirs()
            system.tidyUp()
            own = home.canonicalFile
            place = firstPlace()
            history.load()
            // The greeting is laid out for the width there is.
            withTimeoutOrNull(MEASURE_MILLIS) { measured.await() }
            greet()
            while (true) prompt()
        }
    }

    /** Shows by name what there is: the start of everything, as the tiles are on the dashboard. */
    private fun greet() {
        val listed = commands.filter { it.isListed }
        val rows = CommandGroup.entries.mapNotNull { group ->
            val names = listed.filter { it.group == group }.joinToString(" ") { it.name }
            if (names.isEmpty()) null else listOf(DIM + resources.getString(group.title) + PLAIN, names)
        }
        val hint = wrap(resources.getString(R.string.shell_greeting), columns)
        terminal.show(newLines((aligned(rows, columns) + "" + hint).joinToString("\n", postfix = "\n")))
    }

    /** Where the user starts, before a "cd" and without variables of their own. */
    private fun firstPlace() = ShellPlace(own, mapOf("HOME" to own.path))

    /** Takes what is typed, as a terminal sends it. */
    fun type(text: String) {
        events.trySend(Event.Typed(text))
    }

    /** Called when the terminal has got a size, or another one. */
    fun resized() {
        measured.complete(Unit)
        events.trySend(Event.Resized)
    }

    /** Ends what runs, as Ctrl+C does. */
    fun stop() {
        current?.cancel()
    }

    /** Called when the screen is left. Ends what may only run in front of the user. */
    fun leftScreen() {
        // What waits for its turn could use a radio or open a port, with nobody there to see it.
        synchronized(lock) {
            typedAhead.clear()
            waiting = null
        }
        val running = current
        if (currentInBackground || running == null) return
        endedByLeaving = running
        running.cancel()
    }

    /** Puts [suggestion] in place of the word at the cursor. */
    fun accept(suggestion: String) = synchronized(lock) {
        val line = reader as? Reader.Line ?: return@synchronized
        val at = completer.wordStart(line.editor.text, line.editor.cursor)
        terminal.show(line.editor.replace(at, whole(suggestion), size))
        suggest(line)
    }

    /**
     * Runs [line] as if the user had typed it. What they have typed already stands at the next prompt again. While
     * something else runs, [line] waits until that has ended.
     */
    fun run(line: String) = synchronized(lock) {
        val prompt = (reader as? Reader.Line)?.takeIf { it.forPrompt }
        if (prompt != null) enter(prompt, line) else waiting = line
    }

    private fun enter(prompt: Reader.Line, line: String) {
        prompt.editor.typed.ifEmpty { null }?.let { draft = it }
        terminal.show(prompt.editor.put(line, size))
        edit(prompt, "\r")
    }

    /** [choice] as it is put on the line: with a blank after it, except for a folder, where the path goes on. */
    private fun whole(choice: String) = if (choice.endsWith('/')) choice else "$choice "

    /** Forgets all lines that were entered before, also those that are stored. */
    fun forgetLines() {
        scope.launch(Dispatchers.IO) {
            history.clear()
            lastLine = null
            synchronized(lock) { (reader as? Reader.Line)?.let(::suggest) }
        }
    }

    /** Everything on the terminal, for a report. */
    fun transcript(): List<String> = terminal.transcript()

    private val columns: Int get() = terminal.size.first
    private val size: ScreenSize get() = terminal.size.let { (columns, rows) -> ScreenSize(columns, rows) }

    // ---- Typing ----

    private suspend fun listen() {
        for (event in events) {
            when (event) {
                is Event.Typed -> typed(event.text)
                Event.Resized -> synchronized(lock) {
                    when (val now = reader) {
                        is Reader.Line -> terminal.show(now.editor.redraw(size))
                        is Reader.Keys -> terminal.size.let { (columns, rows) -> now.onResize(columns, rows) }
                        null -> Unit
                    }
                }
            }
        }
    }

    private fun typed(text: String) {
        synchronized(lock) {
            when (val now = reader) {
                is Reader.Line -> edit(now, text)
                is Reader.Keys -> now.onType(text)
                null -> {
                    // Nobody reads at the moment. Ctrl+C ends what runs, and the rest waits for whoever reads next.
                    val rest = text.substringAfterLast(CTRL_C)
                    if (CTRL_C in text) {
                        typedAhead.clear()
                        waiting = null
                        terminal.show("^C")
                        interrupted = true
                        stop()
                    }
                    if (typedAhead.length + rest.length <= MAX_AHEAD) typedAhead.append(rest)
                }
            }
        }
    }

    private fun edit(line: Reader.Line, keys: String) {
        var left = keys
        while (true) {
            val typed = line.editor.type(left, size)
            terminal.show(typed.output)
            left = typed.rest
            when (val event = typed.event) {
                null -> {
                    suggest(line)
                    return
                }
                EditorEvent.Completing -> complete(line)
                EditorEvent.Clearing -> terminal.show(CLEAR + line.editor.redrawBelow(size))
                EditorEvent.Interrupted -> if (line.forPrompt) {
                    finish(line, "", "")
                    return
                } else {
                    // Here too it means all of it.
                    waiting = null
                    finish(line, null, "")
                    stop()
                    return
                }
                EditorEvent.Ended -> if (!line.forPrompt) {
                    finish(line, null, left)
                    return
                }
                is EditorEvent.Entered -> {
                    finish(line, event.line, left)
                    return
                }
            }
        }
    }

    private fun finish(line: Reader.Line, text: String?, rest: String) {
        reader = null
        interrupted = false
        typedAhead.insert(0, rest)
        _state.update { it.copy(suggestions = emptyList(), lately = 0) }
        line.done.complete(text)
    }

    private fun suggest(line: Reader.Line) {
        val offers = line.forPrompt && !line.editor.isSearching
        val text = line.editor.text
        val suggestions = if (offers) completer.suggestions(text, line.editor.cursor, place.folder) else emptyList()
        val lately = if (offers && text.isBlank()) completer.lately().size else 0
        _state.update { it.copy(suggestions = suggestions, lately = lately) }
    }

    /** What Tab does: the rest of the word if there is only one, or else a list of what it could be. */
    private fun complete(line: Reader.Line) {
        val editor = line.editor
        if (!line.forPrompt) return
        val from = completer.wordStart(editor.text, editor.cursor)
        val word = editor.text.substring(from, editor.cursor)
        val choices = completer.choices(editor.text, editor.cursor, place.folder)
        val common = choices.reduceOrNull { a, b -> a.commonPrefixWith(b) }.orEmpty()
        when {
            choices.size == 1 -> terminal.show(editor.replace(from, whole(choices[0]), size))
            common.length > word.length -> terminal.show(editor.replace(from, common, size))
            choices.isNotEmpty() -> {
                val shown = inColumns(choices.take(MAX_CHOICES), columns)
                terminal.show(editor.below(size) + newLines(shown) + editor.redrawBelow(size))
            }
        }
    }

    // ---- Reading for commands ----

    /** Two commands of a pipe can have a question at the same time. The second one waits for its turn. */
    private val questions = Mutex()

    override suspend fun readLine(prompt: String, hidden: Boolean): String? =
        questions.withLock { read(prompt, LineEditor(hidden), forPrompt = false) }

    private suspend fun read(prompt: String, editor: LineEditor, forPrompt: Boolean): String? {
        val done = CompletableDeferred<String?>()
        synchronized(lock) {
            dropProgress()
            if (forPrompt && !terminal.atRowStart) terminal.show("\r\n")
            val line = Reader.Line(editor, done, forPrompt)
            reader = line
            terminal.show(MARK_PASTED + editor.begin(prompt, size))
            suggest(line)
            val next = waiting.takeIf { forPrompt }
            val before = draft.takeIf { forPrompt }
            when {
                next != null -> {
                    waiting = null
                    enter(line, next)
                }
                typedAhead.isNotEmpty() -> {
                    val ahead = typedAhead.toString()
                    typedAhead.clear()
                    edit(line, ahead)
                }
                // Only on a line of its own, or it would run as a part of what was typed after it.
                before != null -> {
                    draft = null
                    terminal.show(editor.put(before, size))
                    suggest(line)
                }
            }
        }
        try {
            return done.await()
        } finally {
            synchronized(lock) { (reader as? Reader.Line)?.takeIf { it.done === done }?.let { reader = null } }
        }
    }

    override suspend fun <T> withKeys(
        onType: (String) -> Unit,
        onResize: (columns: Int, rows: Int) -> Unit,
        block: suspend () -> T,
    ): T {
        val keys = Reader.Keys(onType, onResize)
        synchronized(lock) {
            dropProgress()
            reader = keys
            typedAhead.clear()
            // Only the prompt wants that. Whether the other side does, it says itself.
            terminal.show(PASTE_AS_TYPED)
        }
        try {
            return block()
        } finally {
            synchronized(lock) { if (reader === keys) reader = null }
            terminal.keyByKey = true
            terminal.tellsSize = true
            tidy()
        }
    }

    /** Brings the terminal back to the usual. What was printed can have left it in any state, also in mid-sequence. */
    private fun tidy() {
        terminal.receive(byteArrayOf(CANCEL))
        terminal.show(RESET)
    }

    // ---- Printing ----

    private val screen = object : ShellOutput {
        override val isTerminal = true

        override suspend fun write(bytes: ByteArray) = synchronized(lock) {
            val editor = (reader as? Reader.Line)?.editor
            // What a command prints while it waits for a line goes above that line.
            if (editor != null) terminal.show(editor.hide(size))
            if (progress != null) terminal.show(ERASE_ROW)
            terminal.receive(newLines(bytes))
            printing.add(bytes)
            if (editor != null) {
                if (!terminal.atRowStart) terminal.show("\r\n")
                terminal.show(editor.redrawBelow(size))
            }
            drawProgress()
        }

        // Of several commands, none stands for what the line has printed.
        override fun take(report: Report) = synchronized(lock) { finding = report.takeIf { isAlone } }
    }

    override fun progress(text: String?) = synchronized(lock) {
        // A line that waits to be typed stands where it would go.
        if (reader != null) return@synchronized
        if (progress != null) terminal.show(ERASE_ROW)
        progress = text
        drawProgress()
    }

    private fun drawProgress() {
        val text = progress ?: return
        if (!terminal.atRowStart) terminal.show("\r\n")
        // One row, as it is taken away as one.
        terminal.show(DIM + cut(text, columns - 1) + PLAIN)
    }

    private fun dropProgress() {
        if (progress != null) terminal.show(ERASE_ROW)
        progress = null
    }

    // ---- Running ----

    private suspend fun prompt() {
        // Someone may have deleted the folder.
        if (!place.folder.isDirectory) {
            own.mkdirs()
            place = place.copy(folder = own)
        }
        val line = read(promptText(), LineEditor { history.lines }, forPrompt = true).orEmpty()
        if (line.isBlank()) return
        synchronized(lock) {
            printing.clear()
            finding = null
        }
        val hasKey = PrivateKey.containsMatchIn(line)
        val isPrivate = hasKey || line.first().isWhitespace()
        // It stands on the screen now.
        if (hasKey) hide()
        thisLine = line.takeUnless { isPrivate }
        keepsLast = false
        val run = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) { runLine(line) }
        currentInBackground = inBackground(line)
        current = run
        // Ctrl+C right after Enter was too early to find it.
        if (synchronized(lock) { interrupted }) run.cancel()
        _state.update { it.copy(running = line, needsScreen = !currentInBackground) }
        if (!isPrivate) history.add(line)
        status = try {
            run.await()
        } catch (_: CancellationException) {
            // Not this loop was ended, only the command.
            currentCoroutineContext().ensureActive()
            if (endedByLeaving === run) say(resources.getString(R.string.shell_left))
            ShellStatus.STOPPED
        }
        current = null
        _state.update { it.copy(running = null, needsScreen = false) }
        synchronized(lock) {
            dropProgress()
            tidy()
            if (!terminal.atRowStart) terminal.show("\r\n")
            if (!keepsLast) {
                printed = printing.kept()
                lastReport = finding
            }
        }
        if (!keepsLast) lastLine = thisLine
    }

    private fun promptText(): String {
        val folder = when {
            place.folder == own -> "~"
            place.folder.startsWith(own) -> "~/" + place.folder.relativeTo(own).path
            else -> place.folder.path
        }
        val sign = if (status == ShellStatus.OK) "$ACCENT$$PLAIN" else "$RED$$PLAIN"
        // On a phone, a long path would leave no room for the line.
        val shown = if (folder.length <= MAX_FOLDER) folder else "…" + folder.takeLast(MAX_FOLDER - 1)
        return "$DIM$shown$PLAIN $sign "
    }

    private fun inBackground(line: String): Boolean = try {
        splitLine(line).mapNotNull { byName[commandOf(it.text)] }.all { it.inBackground }
    } catch (_: ShellSyntaxException) {
        true
    } catch (_: RuntimeException) {
        // A mistake of the parser, which is told when the line runs. Here it would end the prompt for good.
        true
    }

    /** Runs a whole line, and returns how it ended. */
    internal suspend fun runLine(line: String): Int = try {
        val pieces = splitLine(line)
        when {
            pieces.isEmpty() -> ShellStatus.OK
            isForSystem(pieces) -> {
                refuse(commandsIn(pieces))
                runSystem(line, screen, input = null, keep = true)
            }
            else -> runPieces(pieces)
        }
    } catch (error: ShellSyntaxException) {
        say(resources.getString(error.problem.message, error.near))
        ShellStatus.MISUSED
    } catch (error: ShellException) {
        say(resources.getString(error.text, *error.args))
        error.status
    } catch (error: CancellationException) {
        throw error
    } catch (error: RuntimeException) {
        // A mistake in here must not end the app, with everything else that goes on in it.
        say(error.toString())
        ShellStatus.FAILED
    }

    /** Whether none of the app's own commands is in a line, or it has loops and the like, which are not for them. */
    private fun isForSystem(pieces: List<Piece>): Boolean {
        val names = pieces.map { commandOf(it.text) }
        return names.none { it in byName } || names.any { it != null && isShellWord(it) }
    }

    private suspend fun runPieces(pieces: List<Piece>): Int {
        isAlone = pieces.size == 1
        var from = 0
        var before = Connector.Then
        while (from < pieces.size) {
            var to = from
            while (pieces[to].next == Connector.Pipe) to++
            val runs = when (before) {
                Connector.And -> status == ShellStatus.OK
                Connector.Or -> status != ShellStatus.OK
                else -> true
            }
            if (runs) status = runPipe(pieces.subList(from, to + 1))
            before = pieces[to].next ?: Connector.Then
            from = to + 1
        }
        return status
    }

    /** Runs commands at the same time, each on what the one before it prints. */
    private suspend fun runPipe(commands: List<Piece>): Int {
        // What follows each other for Android's shell goes there in one piece.
        val stages = mutableListOf<String>()
        var lastWasSystem = false
        commands.forEach { piece ->
            val isSystem = commandOf(piece.text) !in byName
            if (isSystem) refuse(commandsIn(listOf(piece)))
            // Nothing may stand behind the last line of a text.
            val text = if (piece.below != null && isSystem) "{ ${piece.whole}\n}" else piece.whole
            if (isSystem && lastWasSystem) stages[stages.lastIndex] += " | $text" else stages += text
            lastWasSystem = isSystem
        }
        if (stages.size == 1) return runStage(stages[0], input = null, output = screen, keep = true)
        return coroutineScope {
            val pipes = List(stages.size - 1) { ShellPipe() }
            val runs = stages.mapIndexed { index, text ->
                val from = pipes.getOrNull(index - 1)
                val to = pipes.getOrNull(index)
                async {
                    try {
                        runStage(text, from, to ?: screen, keep = false)
                    } finally {
                        from?.abandon()
                        to?.finish()
                    }
                }
            }
            // The last one is the one that counts. Whoever still writes to it then has nobody to write to.
            runs.last().await().also { runs.forEach { it.cancel() } }
        }
    }

    private suspend fun runStage(text: String, input: ShellInput?, output: ShellOutput, keep: Boolean): Int {
        val command = byName[commandOf(text)] ?: return runSystem(text, output, input, keep)
        return try {
            runOwn(command, wordsOf(text) { place.variables[it] ?: System.getenv(it) }, input, output)
        } catch (error: ShellException) {
            explain(command, resources.getString(error.text, *error.args))
            if (error.status == ShellStatus.MISUSED) {
                say(resources.getString(R.string.shell_see_help, command.name))
            }
            error.status
        } catch (error: IOException) {
            explain(command, resources.getString(connectProblem(error).message))
            ShellStatus.FAILED
        } catch (_: SecurityException) {
            explain(command, resources.getString(R.string.shell_not_allowed))
            ShellStatus.FAILED
        } catch (error: CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            // A mistake in one command must not end the app, with everything else that goes on in it.
            explain(command, error.toString())
            ShellStatus.FAILED
        } catch (_: OutOfMemoryError) {
            // Nor must too much of something. What the command held is free again by now.
            explain(command, resources.getString(R.string.shell_too_much))
            ShellStatus.FAILED
        }
    }

    private suspend fun explain(command: ShellCommand, message: String) = say("${command.name}: $message")

    /** Tells the user something, in lines that end between words. */
    private suspend fun say(text: String, dim: Boolean = false) =
        screen.line(wrap(text, columns).joinToString("\n") { if (dim) DIM + it + PLAIN else it })

    private suspend fun runOwn(command: ShellCommand, words: Words, input: ShellInput?, output: ShellOutput): Int {
        val list = if (words.needsShell) expand(words.bare) else words.list
        val name = list.firstOrNull() ?: return ShellStatus.OK
        val files = mutableListOf<AutoCloseable>()
        try {
            // The one that is being opened, to name it when that does not work.
            var now: Redirect? = null

            suspend fun open(target: Redirect): ShellOutput {
                now = target
                if (target.file == NOTHING) return NoOutput
                return FileOutput(regular(fileOf(target)), target.append).also(files::add)
            }

            val to: ShellOutput
            val errors: ShellOutput
            val from: ShellInput?
            try {
                to = words.output?.let { open(it) } ?: output
                errors = if (words.joined) to else words.errors?.let { open(it) } ?: screen
                now = words.source
                from = words.source?.let { openSource(it, files) } ?: words.below?.let { textBelow(it) }
                    ?: words.given?.let { TextInput(textOf(it) + "\n") } ?: input
            } catch (_: IOException) {
                throw ShellException(R.string.shell_bad_file, now?.file.orEmpty())
            }
            return command.run(ShellCall(command, name, list.drop(1), to, errors, from, resources, desk = this))
        } finally {
            files.forEach { it.close() }
            // Also when it has failed: the next command of the line has nothing to do with it.
            progress(null)
        }
    }

    /** Has Android's shell fill in what only it can: names of files, and what other commands print. */
    private suspend fun expand(text: String): List<String> {
        refuse(commandsWithin(text))
        return fromSystem("printf '%s\\0' $text").split('\u0000').dropLast(1)
    }

    /** The text in the lines below a command: "<<END" and those lines, in which there can be variables. */
    private suspend fun textBelow(text: String): ShellInput {
        refuse(commandsBelow(command = text.substringBefore('\n'), below = text.substringAfter('\n', "")))
        return TextInput(fromSystem("cat $text"))
    }

    /** What stands behind an arrow, as the user meant it. */
    private suspend fun textOf(target: Redirect): String =
        target.typed?.let { expand(it).joinToString(" ") } ?: target.file

    private suspend fun openSource(source: Redirect, files: MutableList<AutoCloseable>): ShellInput {
        if (source.file == NOTHING) return TextInput("")
        return FileInput(regular(fileOf(source))).also(files::add)
    }

    /** What [line] prints in Android's shell. */
    private suspend fun fromSystem(line: String): String {
        val printed = TextOutput()
        val result = system.run(line, place, printed, error = screen, lastStatus = status)
        if (result.status != ShellStatus.OK) throw ShellException(R.string.shell_not_expanded)
        return printed.toString()
    }

    private suspend fun runSystem(line: String, output: ShellOutput, input: ShellInput?, keep: Boolean): Int {
        val (columns, rows) = terminal.size
        val size = mapOf("COLUMNS" to columns.toString(), "LINES" to rows.toString())
        val here = place.copy(variables = place.variables + size)
        val result = try {
            system.run(line, here, output, error = screen.takeIf { output !== screen }, input, status)
        } catch (_: IOException) {
            say(resources.getString(R.string.shell_no_system))
            return ShellStatus.FAILED
        }
        if (keep) place = result.place
        if (result.lostVariables) say(resources.getString(R.string.shell_variables_lost), dim = true)
        if (result.status == ShellStatus.NOT_FOUND) {
            val isOurs = try {
                commandsIn(splitLine(line)).any { it in byName }
            } catch (_: ShellSyntaxException) {
                false
            }
            say(resources.getString(if (isOurs) R.string.shell_not_inside else R.string.shell_not_found), dim = true)
        }
        return result.status
    }

    /**
     * Ends the line when one of [names], which stand where only Android's shell looks, is an own command that watches
     * over what it does. For "nc" Android has a program of its own, which lets everyone connect, and goes on when the
     * user has left. This is no lock: "\nc" is there for those who want that one.
     */
    private fun refuse(names: List<String>) {
        if (names.any { byName[it]?.inBackground == false }) throw ShellException(R.string.shell_not_inside)
    }

    /** The file that a command writes to or reads. */
    private suspend fun fileOf(target: Redirect): File = file(
        target.typed?.let { expand(it).singleOrNull() ?: throw IOException("Not one name") } ?: target.file,
    )

    /** [file], if it is one, or can become one. Others can have the terminal wait for ever, as a named pipe does. */
    private fun regular(file: File): File =
        if (file.isFile || !file.exists()) file else throw IOException("Not a regular file")

    /** The file that [name] means from here. */
    private fun file(name: String): File = when {
        name == "~" || name.startsWith("~/") -> File(own, name.drop(2))
        name.startsWith("/") -> File(name)
        else -> File(place.folder, name)
    }

    // ---- The app around ----

    override fun hide() = _state.update { it.copy(hidden = true) }

    override val reachesLocalNetwork: Boolean get() = access.hasLocalNetwork()

    override suspend fun allow(permissions: List<String>) =
        permissions.all(access::has) || host?.allow(permissions) == true

    override suspend fun allowLocalNetwork() = reachesLocalNetwork || host?.allowLocalNetwork() == true

    override suspend fun confirmOwner(title: String, message: String) = host?.confirmOwner(title, message) == true

    override suspend fun chooseFile(maxBytes: Int): ChosenFile? = hostNow().chooseFile(maxBytes)

    override suspend fun <T : Any> readFile(read: suspend (InputStream) -> T): T? = hostNow().readFile(read)

    override suspend fun saveFile(name: String, type: String, write: suspend (OutputStream) -> Unit) =
        hostNow().saveFile(name, type, write)

    private fun hostNow() = host ?: throw ShellException(R.string.shell_needs_screen)

    override fun tags(): Flow<NfcTag> = host?.tags() ?: emptyFlow()

    override fun open(place: AppPlace): Boolean = onScreen { it.open(place) }

    override fun copy(text: String): Boolean = onScreen { it.copy(text) }

    private fun onScreen(action: (ShellHost) -> Unit): Boolean {
        action(host ?: return false)
        return true
    }

    override fun close() {
        clear()
        // Whoever comes next starts anew, without what was set here.
        place = firstPlace()
        synchronized(lock) {
            typedAhead.clear()
            waiting = null
            draft = null
        }
        greet()
        host?.close()
    }

    override fun clear() {
        synchronized(lock) {
            dropProgress()
            tidy()
            terminal.show(CLEAR)
        }
        _state.update { it.copy(hidden = false) }
    }

    override fun keepLast() {
        keepsLast = isAlone
    }

    override val lastOutput: KeptText
        get() {
            // A terminal of its own takes out colours, and what was printed over. It is wide enough for any line.
            val record = Terminal(RECORD_COLUMNS, RECORD_ROWS, maxHistory = RECORD_LINES)
            record.receive(newLines(printed.text).encodeToByteArray())
            val isShort = printed.isShort || printed.text.count { it == '\n' } > RECORD_LINES
            return KeptText(record.transcript().joinToString("\n"), isShort)
        }

    private companion object {
        const val EVENTS_LIMIT = 1_024

        /** How long to wait for a screen to be drawn before it is taken to have the usual size. */
        const val MEASURE_MILLIS = 700L
        const val MAX_AHEAD = 10_000
        const val MAX_CHOICES = 100
        const val MAX_FOLDER = 18
        const val CTRL_C = '\u0003'

        /** How files with a private key begin. A line with one in it is nobody else's business. */
        val PrivateKey = Regex("PRIVATE KEY|PuTTY-User-Key-File")

        /** The file that is always empty, and swallows everything. */
        const val NOTHING = "/dev/null"

        // For "copy" and "report": more lines than a report can hold, so that it says when it does not hold them all.
        const val RECORD_LINES = 2 * MAX_REPORT_ROWS
        const val RECORD_COLUMNS = 200
        const val RECORD_ROWS = 24

        /** Ends a sequence that is only half there. */
        const val CANCEL: Byte = 0x18

        /** An empty screen, without what has scrolled off it. */
        const val CLEAR = "\u001B[H\u001B[2J\u001B[3J"
        const val ERASE_ROW = "\r\u001B[K"

        /** Back to the usual: the normal screen, light and dark, colours, characters, keys, and cursor. */
        const val RESET = "\u001B[?1047l\u001B[?5l\u001B[!p"

        /** Has pasted text marked as such, so that several lines of it stay together until Enter is pressed. */
        const val MARK_PASTED = "\u001B[?2004h"
        const val PASTE_AS_TYPED = "\u001B[?2004l"
        const val PLAIN = "\u001B[0m"
        const val DIM = "\u001B[90m"
        const val ACCENT = "\u001B[1;34m"
        const val RED = "\u001B[1;31m"
    }
}

/** What to say about a line that cannot be read. */
private val SyntaxProblem.message: Int
    get() = when (this) {
        SyntaxProblem.OpenQuote -> R.string.shell_open_quote
        SyntaxProblem.OpenBracket -> R.string.shell_open_bracket
        SyntaxProblem.NothingBefore -> R.string.shell_nothing_before
        SyntaxProblem.NoFile -> R.string.shell_no_file
        SyntaxProblem.Background -> R.string.shell_no_background
    }

/** [bytes] with each line feed going back to the start of the line too, as the system does for a real terminal. */
private fun newLines(bytes: ByteArray): ByteArray {
    val missing = bytes.indices.count { bytes[it] == LINE_FEED && (it == 0 || bytes[it - 1] != RETURN) }
    if (missing == 0) return bytes
    val all = ByteArray(bytes.size + missing)
    var to = 0
    bytes.forEachIndexed { index, byte ->
        if (byte == LINE_FEED && (index == 0 || bytes[index - 1] != RETURN)) all[to++] = RETURN
        all[to++] = byte
    }
    return all
}

private fun newLines(text: String): String = newLines(text.encodeToByteArray()).decodeToString()

private const val LINE_FEED = '\n'.code.toByte()
private const val RETURN = '\r'.code.toByte()
