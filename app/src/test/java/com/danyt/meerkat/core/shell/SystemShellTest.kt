package com.danyt.meerkat.core.shell

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** With the shell of the computer the tests run on, which knows everything these lines need. */
class SystemShellTest {
    private val folder: File = Files.createTempDirectory("shell").toFile().canonicalFile
    private val shell = SystemShell(
        notes = File(folder, "notes"),
        program = "/bin/sh",
        environment = "env -0",
        parents = ::processes,
        signal = { process, number -> run("kill", "-$number", "$process") },
    )
    private val place = ShellPlace(folder)

    @Before
    fun needsShell() = assumeTrue(File("/bin/sh").canExecute() && run("env", "-0").isNotEmpty())

    @After
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private fun run(vararg command: String): String =
        ProcessBuilder(*command).redirectErrorStream(true).start().inputStream.readBytes().decodeToString()

    private fun processes(): Map<Int, Int> = run("ps", "-axo", "pid=,ppid=,state=").lines()
        .map { it.trim().split(Regex("\\s+")) }
        .filter { it.size >= 3 && !it[2].startsWith("Z") }
        .associate { it[0].toInt() to it[1].toInt() }

    private fun printed(
        line: String,
        from: ShellPlace = place,
        input: ShellInput? = null,
    ): Pair<String, SystemShell.Result> = runBlocking {
        val output = TextOutput()
        val result = withTimeout(20_000) { shell.run(line, from, output, input = input) }
        output.toString() to result
    }

    @Test
    fun `a line runs, and says how it ended`() {
        assertEquals("a\nb\n" to 0, printed("echo a; echo b").let { it.first to it.second.status })
        assertEquals(3, printed("(exit 3)").second.status)
        assertEquals(4, printed("exit 4").second.status)
        assertTrue(printed("there-is-no-such-command").second.status != 0)
        val quoted = printed("echo \"it's \\\"fine\\\" \\\$HOME\"").first
        assertEquals("quotes stay as they are", "it's \"fine\" \$HOME\n", quoted)
    }

    @Test
    fun `errors come with the output, unless they are wanted apart`() = runBlocking {
        assertTrue("oops" in printed("echo oops >&2").first)
        val output = TextOutput()
        val errors = TextOutput()
        shell.run("echo out; echo err >&2", place, output, errors)
        assertEquals("out\n" to "err\n", output.toString() to errors.toString())
    }

    @Test
    fun `the folder and the variables are still there for the next line`() {
        File(folder, "sub dir").mkdir()
        val (_, after) = printed("cd 'sub dir'; NAME='a b\nc'; export OTHER=2; false")
        assertEquals(File(folder, "sub dir"), after.place.folder)
        assertEquals(1, after.status)
        assertEquals("a b\nc|2|sub dir\n", printed("echo \"\$NAME|\$OTHER|\$(basename \"\$PWD\")\"", after.place).first)
        val gone = printed("unset NAME", after.place).second.place
        assertEquals("|2\n", printed("echo \"\$NAME|\$OTHER\"", gone).first)
        val own = listOf("MEERKAT", "__line", "__note", "__environment", "__before", "__status")
        assertFalse("nothing of its own leaks out", gone.variables.keys.any { name -> own.any(name::startsWith) })
        val search = "env | grep " + own.joinToString(" ") { "-e $it" }
        assertEquals("not to programs either", "", printed(search, gone).first)
    }

    @Test
    fun `a line that ends the shell keeps the place too`() {
        val (_, after) = printed("cd /; exit 5")
        assertEquals(File("/") to 5, after.place.folder to after.status)
        val unreadable = printed("if then", place).second
        assertEquals("and one that cannot be read changes nothing", folder, unreadable.place.folder)
    }

    @Test
    fun `it reads what is given to it, and may stop early`() {
        fun input(vararg pieces: String) = object : ShellInput {
            val left = pieces.toMutableList()
            override suspend fun read() = left.removeFirstOrNull()?.encodeToByteArray()
        }
        assertEquals("one\ntwo\n", printed("cat", input = input("one\n", "two\n")).first)
        val much = Array(2_000) { "x".repeat(1_000) + "\n" }
        assertEquals("x".repeat(1_000) + "\n", printed("head -n 1", input = input(*much)).first)
        assertEquals("without anything it ends at once", "", printed("cat").first)
    }

    @Test
    fun `cancelling ends it with everything it has started`() {
        val line = "(sleep 47; true) | cat & echo go; sleep 48; echo no"
        assertEquals(emptyList<String>(), leftOf(line, "sleep 47", "sleep 48"))
    }

    @Test
    fun `and with what goes on in the background and only then starts something`() {
        val line = "(sleep 0.2; sleep 46; true) | cat & echo go; sleep 45"
        assertEquals(emptyList<String>(), leftOf(line, "sleep 46"))
    }

    /** Those of [programs] that still run after the [line] was cancelled, right after it has printed something. */
    private fun leftOf(line: String, vararg programs: String): List<String> = runBlocking {
        val began = CompletableDeferred<Unit>()
        val output = object : ShellOutput {
            override suspend fun write(bytes: ByteArray) {
                began.complete(Unit)
            }
        }
        val job = launch(Dispatchers.IO) { shell.run(line, place, output) }
        withTimeout(10_000) { began.await() }
        withTimeout(10_000) { job.cancelAndJoin() }
        run("ps", "-axo", "command=").lines().map { it.trim() }.filter { it in programs }
    }

    @Test
    fun `one that does not listen is ended all the same`() = runBlocking {
        val began = CompletableDeferred<Unit>()
        val output = object : ShellOutput {
            override suspend fun write(bytes: ByteArray) {
                began.complete(Unit)
            }
        }
        val line = "trap '' INT TERM; echo go; while :; do sleep 0.1; done"
        val job = launch(Dispatchers.IO) { shell.run(line, place, output) }
        withTimeout(10_000) { began.await() }
        withTimeout(10_000) { job.cancelAndJoin() }
        assertEquals(emptyList<File>(), File(folder, "notes").listFiles().orEmpty().toList())
    }

    @Test
    fun `text can stand in the line itself`() {
        assertEquals("one\ntwo\n", printed("cat <<END\none\ntwo\nEND").first)
    }

    @Test
    fun `much output comes through whole`() {
        val (text, _) = printed("i=0; while [ \$i -lt 20000 ]; do echo line \$i; i=\$((i+1)); done")
        assertEquals(20_000, text.lines().size - 1)
        assertTrue(text.endsWith("line 19999\n"))
    }
}
