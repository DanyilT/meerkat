package com.danyt.meerkat.core.shell

import com.danyt.meerkat.R
import com.danyt.meerkat.core.nearby.NfcTag
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.storage.ChosenFile
import com.danyt.meerkat.core.storage.SealedText
import com.danyt.meerkat.core.storage.Sealer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellSessionTest {
    private val folder: File = Files.createTempDirectory("session").toFile().canonicalFile
    private val scope = CoroutineScope(Dispatchers.Default)
    private val stopped = CompletableDeferred<String>()

    /** The commands that have begun and would never end by themselves. */
    private val begun = MutableStateFlow(emptyList<String>())
    private var asked = mutableListOf<List<String>>()
    private var opened = mutableListOf<AppPlace>()
    private var copied: String? = null
    private var holds = setOf<String>()

    /** A command made of the function it runs. */
    private class Command(name: String, private val action: suspend ShellCall.(List<String>) -> Int) : ShellCommand(
        name = name,
        group = CommandGroup.Network,
        summary = R.string.shell_ping,
        usage = listOf(name),
        options = listOf(Count, Quiet, Long, Half),
        aliases = listOf("$name-too"),
    ) {
        override val inBackground get() = name != "radio"
        override suspend fun run(call: ShellCall) = call.action(call.args)
    }

    private val commands = listOf(
        Command("say") { words ->
            line(words.joinToString("|"))
            0
        },
        Command("fail") { words -> words.firstOrNull()?.toInt() ?: 1 },
        Command("upper") {
            line(input?.readText()?.text.orEmpty().uppercase().trimEnd())
            0
        },
        Command("ask") {
            val name = desk.readLine("Name? ")
            line("Hello $name")
            if (agrees("Sure?")) 0 else 1
        },
        Command("secret") {
            line("It is " + desk.readLine("Passphrase? ", hidden = true))
            0
        },
        Command("take") {
            line(desk.chooseFile(100)?.bytes?.decodeToString().orEmpty())
            if (desk.saveFile("a.txt", "text/plain") { it.write("all".encodeToByteArray()) } == true) 0 else 1
        },
        Command("find") { words ->
            line("some text")
            found(Report("", ReportKind.Lan, words.joinToString(), 1, emptyList(), emptyList(), emptyList()))
            0
        },
        Command("table") {
            val piped = input
            piped?.readText()
            line("Found: " + if (piped != null) (piped as? ShellPipe)?.report?.title else desk.lastReport?.title)
            0
        },
        Command("wait") {
            begun.update { it + name }
            try {
                awaitCancellation()
            } finally {
                stopped.complete(name)
            }
        },
        Command("radio") {
            begun.update { it + name }
            try {
                awaitCancellation()
            } finally {
                stopped.complete(name)
            }
        },
        Command("parse") {
            val given = arguments()
            line("${given.value(Count)} ${given.has(Quiet)} ${given.value(Long)} ${given.has(Half)} ${given.rest}")
            0
        },
        Command("count") { arguments().number(Count, 1..5) ?: 0 },
        Command("broken") { throw IllegalStateException("a mistake") },
        Command("offline") { throw IOException("gone") },
        Command("work") {
            repeat(3) {
                progress("step $it")
                line("done $it")
            }
            0
        },
        Command("last") {
            val (text, isShort) = desk.lastOutput
            line(text.lines().run { if (size < 9) toString() else "$size from ${first()} to ${last()}, $isShort" })
            0
        },
        Command("allow") { words -> if (desk.allow(words)) 0 else 1 },
        Command("colour") {
            line(bold("bold") + " " + output.isTerminal)
            0
        },
        Command("leave") {
            desk.close()
            0
        },
        Command("clear") {
            desk.clear()
            0
        },
        Command("copy") { if (desk.copy(input!!.readText().text)) 0 else 1 },
        Command("first") {
            line(input!!.read()!!.decodeToString().lineSequence().first())
            0
        },
        Command("stuck") {
            progress("half of it")
            throw ShellException(R.string.shell_not_allowed)
        },
        Command("look") {
            desk.keepLast()
            line("${desk.lastLine}: ${desk.lastOutput.text}")
            0
        },
        Command("lines") {
            line("${desk.thisLine}, ${desk.lastLine}")
            0
        },
        Command("much") {
            repeat(100_000) { line("line $it") }
            0
        },
    )
    private val sealer = object : Sealer {
        override fun seal(plain: ByteArray) = plain.reversedArray()
        override fun open(sealed: ByteArray) = sealed.reversedArray()
    }
    private val historyFile = File(folder, "history")
    private val history = ShellHistory(SealedText(historyFile, sealer))
    private var closed = false
    private val host = object : ShellHost {
        override suspend fun allow(permissions: List<String>) = asked.add(permissions).let { "yes" in permissions }
        override suspend fun allowLocalNetwork() = true
        override suspend fun confirmOwner(title: String, message: String) = true
        override suspend fun chooseFile(maxBytes: Int) = ChosenFile("notes.txt", "hello".encodeToByteArray())
        override suspend fun <T : Any> readFile(read: suspend (InputStream) -> T) = read("hello".byteInputStream())
        override suspend fun saveFile(name: String, type: String, write: suspend (OutputStream) -> Unit): Boolean {
            copied = "$name: " + ByteArrayOutputStream().also { write(it) }.toByteArray().decodeToString()
            return true
        }
        override fun tags(): Flow<NfcTag> = emptyFlow()
        override fun open(place: AppPlace) {
            opened += place
        }
        override fun copy(text: String) {
            copied = text
        }
        override fun close() {
            closed = true
        }
    }
    private val session = ShellSession(
        commands = commands,
        resources = TestResources(),
        system = SystemShell(
            notes = File(folder, "notes"),
            program = "/bin/sh",
            environment = "env -0",
            parents = { emptyMap() },
        ),
        history = history,
        known = object : KnownNames {
            override val hosts = listOf("nas.lan")
            override val servers = emptyList<String>()
            override val sleepers = emptyList<String>()
        },
        access = object : ShellAccess {
            override fun has(permission: String) = permission in holds
            override fun hasLocalNetwork() = false
        },
        home = File(folder, "home"),
        scope = scope,
    ).also { it.host = host }

    @After
    fun cleanUp() {
        scope.cancel()
        folder.deleteRecursively()
    }

    private fun shown() = session.transcript()

    /** Empty while there is nothing at all, as in the moment in which the screen is cleared. */
    private fun lastLine() = shown().lastOrNull().orEmpty()

    private suspend fun until(what: String, condition: () -> Boolean) {
        try {
            withTimeout(15_000) { while (!condition()) delay(5) }
        } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Waited in vain for $what. On the screen:\n" + shown().joinToString("\n"), error)
        }
    }

    /** Whether the last line is a prompt that waits, and the lines [fit]. One look at them, as they can change. */
    private fun isWaiting(fit: (List<String>) -> Boolean = { true }): Boolean {
        val lines = shown()
        return session.state.value.running == null && lines.lastOrNull()?.endsWith("$") == true && fit(lines)
    }

    /** Enters [line] and gives what is printed until the next prompt, without the line itself. */
    private fun enter(typed: String): List<String> = runBlocking {
        // Several lines are only one when they are pasted.
        val line = if ('\n' in typed) "\u001B[200~$typed\u001B[201~" else typed
        start()
        session.type(CLEAR_LINE)
        val before = history.lines.size
        session.type("clear\r")
        until("an empty screen") { isWaiting { it.size == 1 } }
        session.type(line + "\r")
        until("the end of $line") { isWaiting { it.size > 1 } }
        assertTrue(history.lines.size >= before)
        shown().drop(1).dropLast(1)
    }

    /** Enters [first] and then [second], and gives what only that one prints. */
    private fun enterBoth(first: String, second: String): List<String> = runBlocking {
        val before = enter(first).size + 2
        session.type(second + "\r")
        until("the end of $second") { isWaiting { it.size > before } }
        shown().drop(before).dropLast(1)
    }

    private suspend fun start() {
        // As a screen does it once it is laid out.
        session.resized()
        session.start()
        until("the first prompt") { isWaiting() }
    }

    @Test
    fun `it begins with everything there is`() = runBlocking {
        session.terminal.resize(40, 24)
        start()
        val names = commands.joinToString(" ") { it.name }
        val greeting = shown().dropLast(1)
        // In one column next to the name of the group, and broken between words.
        assertTrue(greeting.first(), greeting.first().startsWith("Network  say fail upper ask"))
        assertEquals(names, greeting.takeWhile { it.isNotEmpty() }.joinToString(" ") { it.drop(9).trim() })
        assertTrue("“help”" in greeting.dropWhile { it.isNotEmpty() }[1])
    }

    @Test
    fun `nothing of a password is shown`() = runBlocking {
        start()
        session.type("secret\r")
        until("the question") { lastLine().startsWith("Passphrase?") }
        session.type("hunter2${"\u007F"}3")
        // Tab, and Ctrl+R, which looks for something in the history elsewhere.
        session.type("\t\u0012")
        delay(50)
        assertEquals("Passphrase?", shown().last())
        session.type("\r")
        until("the answer") { isWaiting { it.size > 2 } }
        assertEquals(listOf("Passphrase?", "It is hunter3"), shown().takeLast(3).dropLast(1))
    }

    @Test
    fun `two questions of one line are asked one after the other`() = runBlocking {
        start()
        session.type("clear\r")
        session.type("ask | ask\r")
        until("the first question") { lastLine().startsWith("Name?") }
        repeat(2) { session.type("me\ry\r") }
        until("both to be answered") { isWaiting { it.size > 3 } }
    }

    @Test
    fun `a private key on the line is kept nowhere`() {
        val key = "cat <<END | wc -l\n-----BEGIN OPENSSH PRIVATE KEY-----\nabc\nEND"
        assertEquals("lines, null", enterBoth(key, "lines").last())
        assertTrue(history.lines.none { "PRIVATE" in it })
        assertTrue("nor is it in screenshots", session.state.value.hidden)
    }

    @Test
    fun `what a command finds goes to who asks for it, and to nobody else`() {
        assertEquals(listOf("Found: a, net"), enterBoth("find a net", "table"))
        assertEquals("from the one before in a pipe", listOf("Found: b"), enter("find b | table"))
        assertEquals("not when something has changed the text", listOf("Found: null"), enter("find b | cat | table"))
        assertEquals("nor when there is more than one", listOf("Found: null"), enterBoth("find c; find d", "table"))
        assertEquals(listOf("Found: null"), enterBoth("say only text", "table"))
    }

    @Test
    fun `files are chosen on the screen, or not at all`() {
        assertEquals(listOf("hello"), enter("take"))
        assertEquals("a.txt: all", copied)
        session.host = null
        assertEquals(listOf("take: Not done, because the terminal was not on the screen."), enter("take"))
    }

    @Test
    fun `the app's own commands run, and others go to the shell of the system`() {
        assertEquals(listOf("a|b c"), enter("say a 'b c'"))
        assertEquals(listOf("a|x"), enter("say-too a x"))
        assertEquals(listOf("from the shell"), enter("echo from the shell"))
        val unknown = enter("\\upper")
        assertTrue("quoted, it is the system's own", "not found" in unknown.first())
        assertTrue("and there is a word about where to look", "“help”" in unknown[1])
        listOf("(upper a)", "for i in 1 2; do upper \$i; done", "if true; then upper a; fi").forEach { line ->
            assertTrue(line, enter(line).joinToString(" ").endsWith("behind another word such as time."))
        }
    }

    @Test
    fun `commands are joined as in any shell`() {
        assertEquals(listOf("a", "b"), enter("say a; say b"))
        assertEquals(listOf("yes"), enter("say x > /dev/null && say yes || say no"))
        assertEquals(listOf("no"), enter("fail && say yes || say no"))
        assertEquals(listOf("A|B"), enter("say a b | upper"))
        assertEquals("from the system to the app", listOf("HELLO"), enter("echo hello | cat | upper"))
        assertEquals("and back", listOf("x|y"), enter("say x y | cat | sed s/a/b/"))
        assertEquals("the end of a pipe counts", listOf("ok"), enter("fail | say in > /dev/null && say ok"))
        assertEquals("brackets stay together", listOf("A", "B"), enter("(echo a; echo b) | upper"))
        assertEquals("loops too", listOf("1", "2"), enter("for i in 1 2; do echo \$i; done"))
    }

    @Test
    fun `a pipe ends when nobody reads it any more`() {
        assertEquals(listOf("line 0"), enter("much | head -n 1"))
        assertEquals(listOf("100000"), enter("much | wc -l").map { it.trim() })
        assertEquals("one of the system too", listOf("y"), enter("yes | first"))
        assertEquals(listOf("y"), enter("yes | first | cat"))
    }

    @Test
    fun `output can go to files, and come from them`() {
        assertEquals(emptyList<String>(), enter("say one > a.txt; say two >> a.txt"))
        assertEquals("one\ntwo\n", File(folder, "home/a.txt").readText())
        assertEquals(listOf("ONE", "TWO"), enter("upper < a.txt"))
        assertEquals(listOf("one", "two"), enter("cat ~/a.txt"))
        assertEquals("names are filled in", listOf("a.txt|b.txt"), enter("say x > b.txt; say *.txt"))
        assertEquals(listOf("upper: nothing.txt cannot be opened."), enter("upper < nothing.txt"))
        enter("say x > \"\$(echo c).txt\"")
        assertEquals("names are worked out", "x\n", File(folder, "home/c.txt").readText())
        assertEquals(listOf("X"), enter("upper < \$(echo c.txt)"))
        assertEquals(listOf("one|two"), enter("say \$(cat < a.txt)"))
        enter("mkfifo pipe")
        assertEquals("nobody would ever answer", listOf("upper: pipe cannot be opened."), enter("upper < pipe"))
        assertEquals(listOf("say: pipe cannot be opened."), enter("say x > pipe"))
    }

    @Test
    fun `lines below a command are read by it, and not run`() {
        enter("WHO=me")
        // The screen shows the lines as they were entered, and then what came of them.
        assertEquals(listOf("HELLO ME", "IT'S (DONE)"), enter("upper <<END\nhello \$WHO\nit's (done)\nEND").takeLast(2))
        assertEquals("me", enter("cat <<END | sort | say x | cat\nb\nEND\necho \$WHO").last())
        enter("cat > run.txt <<END\nradio; say no\nEND")
        assertEquals("radio; say no\n", File(folder, "home/run.txt").readText())
    }

    @Test
    fun `what would get past an own command does not run`() {
        val refused = "The app's own commands do not work in loops, in brackets, or behind another word such as time."
        listOf(
            "(radio)",
            "while true; do radio; done",
            "(radio | cat) | upper",
            "say \$(radio)",
            "echo \"\$(radio)\"",
            "time radio",
            "! radio",
            "X=1 radio",
            "if false; then echo; elif radio; then echo; fi",
            "f() { radio; }; f",
            "cat <<END\n\$(radio)\nEND",
            "upper <<END\n`radio`\nEND",
        ).forEach { line ->
            val printed = enter(line).joinToString("").replace(" ", "")
            assertTrue("$line: $printed", printed.endsWith(refused.replace(" ", "")))
        }
        assertFalse("none of them has run", "radio" in begun.value)
        assertEquals("text is no command", listOf("a; radio"), enter("(echo 'a; radio')"))
        assertEquals(listOf("(radio)"), enter("(echo \"(radio)\")"))
    }

    @Test
    fun `lines that only mention an own command are left alone`() {
        listOf(
            "radio=home; echo \"net: \${radio}\"" to "net: home",
            "radio=1; echo \$((radio+1))" to "2",
            "printf 'nfc\\nssh\\n' | grep -E \"radio|nfc$\"" to "nfc",
            "echo \"\$((1)); radio\"" to "1; radio",
            "echo a | sed \"s/$/|radio/\"" to "a|radio",
            "for radio in a; do echo \$radio; done" to "a",
            "case radio in a) echo 1;; radio) echo 2;; esac" to "2",
        ).forEach { (line, wanted) -> assertEquals(line, listOf(wanted), enter(line)) }
        assertEquals("nor text below", "\$ (radio) it's", enter("cat <<'END'\n\$ (radio) it's\nEND").last())
    }

    @Test
    fun `a line that ends in the middle of something is no reason to end the app`() {
        listOf("ls *\\", "echo ~\\", "echo \$(echo a)\\ ", "say *\\", "say <", "echo \${", "say \"\$").forEach { line ->
            enter(line)
            assertEquals(line, listOf("on it goes"), enter("say 'on it goes'"))
        }
    }

    @Test
    fun `mistakes behind an own command are told by it`() {
        assertEquals(listOf("There has to be a file name after >."), enter("say a >"))
        assertEquals(listOf("There has to be a file name after <."), enter("say a <"))
        assertEquals("another arrow", emptyList<String>(), enter("say a >| over.txt"))
        assertEquals(listOf("A"), enter("upper < over.txt"))
        assertEquals("text in the line", listOf("ME AND YOU"), enter("WHO=me; upper <<< \"\$WHO and you\""))
        assertEquals("and nothing at all", listOf(""), enter("upper < /dev/null"))
        val missing = enter("upper <no.txt >ok.txt")
        assertEquals("the right file is named", listOf("upper: no.txt cannot be opened."), missing)
    }

    @Test
    fun `a variable that is too large takes no others with it`() {
        enter("WHO=me")
        val printed = enter("BIG=\$(head -c 1500000 /dev/zero | tr '\\0' x); cd /")
        assertTrue(printed.toString(), printed.joinToString(" ").startsWith("The variables of this line are not kept"))
        assertEquals(listOf("me ${File(folder, "home").path}"), enter("echo \$WHO \$HOME"))
        assertTrue(shown().last(), shown().last().startsWith("/ $"))
    }

    @Test
    fun `whatever a command prints, the terminal is as usual after it`() {
        // Half a sequence, line drawing characters, the second screen, light on dark, two rows only, no line wrap.
        runBlocking { start() }
        val long = (1..40).joinToString("-")
        listOf("]0;half", "(0", "[?1049h", "[?5h", "[1;2r", "[?7l", "P").forEach { sequence ->
            val line = "printf 'x\\033$sequence'"
            // One of them has the prompt start again at the top.
            runBlocking {
                session.type(line + "\r")
                until("the end of $line") { history.lines.lastOrNull() == line && isWaiting() }
            }
            assertEquals(sequence, listOf(long, "two", "three"), enter("say $long; say two; say three"))
            assertFalse(sequence, session.terminal.frame().run { alternate || inverse })
        }
    }

    @Test
    fun `folders and variables last`() {
        enter("mkdir -p sub; cd sub; WHO=me")
        assertEquals(listOf("me|${File(folder, "home/sub").path}"), enter("say \$WHO \$PWD"))
        assertEquals(listOf("me"), enter("echo \$WHO"))
        assertTrue(shown().last(), shown().last().startsWith("~/sub"))
    }

    @Test
    fun `how a command ended is known to the next one`() = runBlocking {
        assertEquals(listOf("7"), enter("fail 7; echo \$?"))
        assertEquals(listOf("0"), enter("fail 7; say a > /dev/null; echo \$?"))
        session.type("fail 9\recho [\$?]\r")
        until("the next line") { "[9]" in shown() }
    }

    @Test
    fun `a folder that is gone leads back home`() {
        enter("mkdir -p gone; cd gone")
        assertTrue(shown().last(), shown().last().startsWith("~/gone"))
        enter("rmdir ../gone")
        assertTrue(shown().last(), shown().last().startsWith("~ $"))
        assertEquals(listOf(File(folder, "home").path), enter("pwd"))
        enter("rmdir ../home")
        assertEquals("also when that one is gone", listOf(File(folder, "home").path), enter("pwd"))
    }

    @Test
    fun `mistakes are explained`() {
        assertEquals(listOf("The quote ' is not closed."), enter("say 'a"))
        assertEquals(listOf("There has to be a command on both sides of |."), enter("say a |"))
        assertEquals(
            listOf("parse: There is no option -x.", "“help parse” explains how it is used."),
            enter("parse -x"),
        )
        assertEquals("count: “9” has to be a number from 1 to 5.", enter("count -c 9").first())
        assertEquals("count: -c needs a value after it.", enter("count -c").first())
        assertTrue(enter("broken").single().endsWith("a mistake"))
        assertTrue("the terminal goes on after that", enter("say ok") == listOf("ok"))
        assertTrue(enter("offline").single().startsWith("offline: "))
        assertEquals(
            "how far it had come is not told below the next one",
            listOf("stuck: Android does not allow that.", "a", "b"),
            enter("stuck; say a; echo b"),
        )
    }

    @Test
    fun `options are read in all the usual ways`() {
        assertEquals(listOf("4 false null false [a, b]"), enter("parse a -c 4 b"))
        assertEquals(listOf("4 true null false [a]"), enter("parse -qc4 a"))
        assertEquals(listOf("7 false null false []"), enter("parse --count=7"))
        assertEquals(listOf("7 false x false []"), enter("parse --count 7 --long x"))
        assertEquals(listOf("- false null true [-, a]"), enter("parse -sS -c- - a"))
        assertEquals(listOf("null false null false [-c, 4]"), enter("parse -- -c 4"))
    }

    @Test
    fun `a command can ask, and gets the line`() = runBlocking {
        start()
        session.type("ask && say yes\r")
        until("the question") { lastLine() == "Name?" }
        session.type("Ann${BACKSPACE}a\r")
        until("the second one") { lastLine() == "Sure? (y/N)" }
        assertTrue("Hello Ana" in shown())
        session.type("y\r")
        until("the end") { isWaiting() }
        assertTrue("yes" in shown())
        assertFalse("answers are not commands", history.lines.any { it == "y" || "An" in it })
    }

    @Test
    fun `Ctrl+C ends a command, and what was typed meanwhile is not lost`() = runBlocking {
        start()
        session.type("wait\r")
        until("the command") { "wait" in begun.value }
        assertEquals("wait", session.state.value.running)
        session.type("say late\r")
        session.type("\u0003")
        assertEquals("wait", withTimeout(5_000) { stopped.await() })
        until("the prompt") { isWaiting() }
        assertFalse("Ctrl+C takes back what was typed before it", "late" in shown())
        session.type("say next\r")
        until("the next one") { isWaiting { "next" in it } }
    }

    @Test
    fun `Ctrl+C is never too early`() = runBlocking {
        start()
        repeat(50) { round ->
            session.type("wait\r")
            session.type("\u0003")
            session.type("say round $round\r")
            until("round $round") { isWaiting { "round|$round" in it } }
        }
    }

    @Test
    fun `keys typed while a command runs go to the next line`() = runBlocking {
        start()
        session.type("sleep 1\r")
        until("the command") { session.state.value.running != null }
        session.type("say ahead\r")
        until("the line typed ahead") { "ahead" in shown() }
    }

    @Test
    fun `what needs the user ends when they leave`() = runBlocking {
        start()
        session.type("radio\r")
        until("the command") { "radio" in begun.value }
        assertTrue(session.state.value.needsScreen)
        session.leftScreen()
        assertEquals("radio", withTimeout(5_000) { stopped.await() })
        until("the prompt") { isWaiting() }
        session.type("wait\r")
        until("the other command") { "wait" in begun.value }
        session.leftScreen()
        delay(100)
        assertEquals("others go on", "wait", session.state.value.running)
        // What was typed ahead must not begin when nobody is there any more.
        session.type("radio\r")
        until("the line typed ahead") { session.state.value.running == "wait" }
        delay(100)
        session.leftScreen()
        session.stop()
        until("the prompt") { isWaiting() }
        delay(200)
        assertEquals(listOf("radio", "wait"), begun.value)
    }

    @Test
    fun `how far something is stands below the output, and goes away`() {
        assertEquals(listOf("done 0", "done 1", "done 2"), enter("work"))
        enter("work")
        assertEquals("it is not part of what was printed", listOf("[done 0, done 1, done 2]"), runLast())
    }

    private fun runLast(sign: String = "["): List<String> = runBlocking {
        session.type("last\r")
        until("the end") { isWaiting() && history.lines.lastOrNull() == "last" }
        shown().takeLast(2).filter { sign in it }
    }

    @Test
    fun `the last output is kept as text`() {
        enter("printf 'one\\033[31m red\\033[0m\\nover\\rO\\n'")
        assertEquals(listOf("[one red, Over]"), runLast())
        enter("seq 1 3000")
        assertEquals(listOf("3000 from 1 to 3000, false"), runLast(" to "))
        enter("seq 1 25000")
        assertEquals("all of it is there", listOf("25000 from 1 to 25000, false"), runLast(" to "))
        enter("seq 1 300000")
        val (first, rest) = runLast(" to ").single().substringAfter("from ").split(" to ")
        assertTrue("whole lines from the end: $first", first.toInt() in 100_000..299_000)
        assertEquals("300000, true", rest)
        assertEquals("colours are only for the screen", listOf("bold false"), enter("colour | cat"))
        assertEquals(listOf("bold true"), enter("colour"))
        enter("say text | copy")
        assertEquals("text\n", copied)
        session.host = null
        assertEquals("without a screen that does not work", listOf("no"), enter("say more | copy || say no"))
        assertEquals("text\n", copied)
    }

    @Test
    fun `a command knows its line and the one before, unless they are nobody else's business`() = runBlocking {
        enter("say nothing yet")
        session.type("clear\rsay one\rlines\r say two\rlines\r lines\r")
        until("all of them") { isWaiting { lines -> lines.count { ", " in it } == 3 } }
        assertEquals(listOf("lines, say one", "lines, null", "null, lines"), shown().filter { ", " in it })
        session.type("clear\rsay two\rlook\rlook\rsay a; look\rlook\r")
        until("all of these") { isWaiting { lines -> lines.count { ": " in it } == 5 } }
        // Together with another command it is a line like any other, and so is what it printed.
        val wanted = List(3) { "say two: two" } + listOf("say a; look: a", "say two: two")
        assertEquals("one that only looks does not count", wanted, shown().filter { ": " in it })
    }

    @Test
    fun `permissions that are there are not asked for`() {
        holds = setOf("held")
        assertEquals(listOf("ok"), enter("allow held && say ok"))
        assertTrue(asked.isEmpty())
        assertEquals(listOf("ok"), enter("allow yes && say ok"))
        assertEquals(listOf("no"), enter("allow other || say no"))
        assertEquals(2, asked.size)
        session.host = null
        assertEquals("without a screen nobody can be asked", listOf("no"), enter("allow yes || say no"))
    }

    @Test
    fun `lines are remembered, sealed, except those that begin with a blank`() = runBlocking {
        enter("say one")
        enter(" say secret")
        enter("say one")
        val kept = history.lines.filter { it != "clear" }
        assertEquals(listOf("say one", "say one"), kept)
        assertFalse("say one" in historyFile.readText())
        val again = ShellHistory(SealedText(historyFile, sealer))
        again.load()
        assertEquals(history.lines, again.lines)
        again.clear()
        assertFalse(historyFile.exists())
    }

    @Test
    fun `a suggestion takes the place of the word, and Tab fills in the rest`() = runBlocking {
        start()
        session.type("say na")
        until("what is typed") { lastLine().endsWith("say na") }
        session.accept("nas.lan")
        until("the suggestion") { lastLine().endsWith("say nas.lan") }
        session.type("${CLEAR_LINE}upp\t")
        until("the rest of the word") { lastLine().endsWith("$ upper") }
        session.type("${CLEAR_LINE}c\t")
        until("the choices") { shown().any { "colour" in it } && shown().any { "copy" in it } }
        assertTrue(shown().last(), shown().last().endsWith("$ c"))
        File(folder, "home/sub dir").mkdirs()
        session.type("${CLEAR_LINE}ls su")
        until("the start of a name") { lastLine().endsWith("ls su") }
        session.accept("sub\\ dir/")
        session.type("x")
        until("a folder, with no blank after it") { lastLine().endsWith("ls sub\\ dir/x") }
    }

    @Test
    fun `leaving closes the screen, and starts anew with the greeting`() = runBlocking {
        start()
        val first = shown()
        enter("SECRET=x; cd /")
        session.type("leave\r")
        until("the screen to close") { closed }
        until("a new prompt") { isWaiting { it == first } }
        assertTrue(first.toString(), first.first().startsWith("Network") && first.last() == "~ $")
        assertEquals("nothing is left of before", listOf("[]"), enter("echo [\$SECRET]"))
    }

    private companion object {
        val Count = ShellOption("-c", "--count", value = "count", about = R.string.shell_ping_count)
        val Quiet = ShellOption("-q", about = R.string.shell_ping_count)
        val Long = ShellOption("--long", value = "text", about = R.string.shell_ping_count)
        val Half = ShellOption("-sS", about = R.string.shell_ping_count)
        const val BACKSPACE = "\u007F"
        const val CLEAR_LINE = "\u0005\u0015"
    }

    @Test
    fun `a line that was picked runs at once, and what was typed already comes back`() = runBlocking {
        enter("say one")
        // Several lines in it, of which none may run by itself.
        session.type("\u001B[200~say half\nsay more\u001B[201~")
        until("the typed lines") { shown().any { it.endsWith("say more") } }
        session.run("say 'picked one'")
        until("what it prints") { shown().contains("picked one") }
        until("the typed lines again") { session.state.value.running == null && lastLine().endsWith("say more") }
        assertFalse("half" in shown())
        assertEquals("say 'picked one'", history.lines.last())
        session.type("\r")
        until("their own end") { isWaiting { "half" in it && "more" in it } }
    }

    @Test
    fun `what was typed already is not the answer to a question, and is there after Ctrl+C`() = runBlocking {
        enter("say one")
        session.type("say half")
        until("the typed line") { lastLine().endsWith("say half") }
        session.run("ask")
        until("the question") { lastLine().startsWith("Name?") }
        delay(50)
        assertEquals("Name?", shown().last().trim())
        session.type("me\r")
        until("the next one") { lastLine().startsWith("Sure?") }
        session.type("y\r")
        until("the typed line again") { lastLine().endsWith("$ say half") }
        session.run("wait")
        until("the command") { session.state.value.running == "wait" }
        session.run("say never")
        session.type("\u0003")
        until("the typed line once more") { lastLine().endsWith("$ say half") }
        assertNull(session.state.value.next)
        session.run("ask")
        until("the question") { lastLine().startsWith("Name?") }
        session.run("say never")
        session.type("\u0003")
        until("the typed line after the question") { lastLine().endsWith("$ say half") }
        assertFalse("never" in shown())
    }

    @Test
    fun `what was typed already is no part of what is typed after it`() = runBlocking {
        enter("say one")
        session.type("say half")
        until("the typed line") { lastLine().endsWith("say half") }
        session.run("sleep 1")
        until("the command") { session.state.value.running == "sleep 1" }
        session.type("say ahead\r")
        until("the line typed ahead") { "ahead" in shown() }
        until("the other one after it") { lastLine().endsWith("$ say half") }
        assertFalse(shown().any { it == "half" })
    }

    @Test
    fun `while something runs, a line that was picked waits for its end`() = runBlocking {
        enter("say one")
        session.type("wait\r")
        until("the command") { session.state.value.running == "wait" }
        session.run("say first")
        session.run("say second")
        assertEquals("say second", session.state.value.next)
        session.stop()
        until("the last one that was picked") { isWaiting { "second" in it } }
        assertNull(session.state.value.next)
        assertFalse("first" in shown())
        // A question of a command gets no answer that was not meant for it.
        session.type("ask\r")
        until("the question") { lastLine().startsWith("Name?") }
        session.run("say third")
        assertEquals("Name?", shown().last().trim())
        session.type("nobody\r")
        until("the next question") { lastLine().startsWith("Sure?") }
        session.type("y\r")
        until("the line after it") { isWaiting { "Hello nobody" in it && "third" in it } }
    }

    @Test
    fun `what was picked does not run with nobody there`() = runBlocking {
        enter("say one")
        session.type("radio\r")
        until("the command") { session.state.value.running == "radio" }
        session.run("say later")
        session.leftScreen()
        until("its end") { isWaiting { it.size > 4 } }
        assertNull(session.state.value.next)
        assertFalse("later" in shown())
    }

    @Test
    fun `the last commands come first, and can be forgotten`() = runBlocking {
        enter("say one")
        until("the commands") { session.state.value.suggestions.firstOrNull() == "say one" }
        // "clear" is one of them.
        assertEquals(listOf("say one", "clear"), session.state.value.run { suggestions.take(lately) })
        session.type("s")
        until("other ones") { session.state.value.lately == 0 && session.state.value.suggestions.isNotEmpty() }
        session.type(CLEAR_LINE)
        session.forgetLines()
        until("an empty history") { history.lines.isEmpty() }
        until("no last line") { session.lastLine == null }
        until("the others alone") { session.state.value.run { lately == 0 && suggestions.firstOrNull() == "help" } }
        assertFalse(historyFile.exists())
    }
}
