package com.danyt.meerkat.core.shell

import com.danyt.meerkat.R
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompleterTest {
    private val folder: File = Files.createTempDirectory("complete").toFile()
    private val recent = mutableListOf<String>()
    private val known = object : KnownNames {
        override val hosts = listOf("nas.lan", "192.168.1.10")
        override val servers = listOf("Home server")
        override val sleepers = emptyList<String>()
    }

    private class Command(name: String, listed: Boolean = true, vararg options: ShellOption) : ShellCommand(
        name = name,
        group = CommandGroup.Network,
        summary = R.string.shell_ping,
        usage = listOf(name),
        options = options.toList(),
        aliases = listOf("$name-too"),
    ) {
        override val isListed = listed
        override suspend fun run(call: ShellCall) = 0
        override fun suggest(words: List<String>, known: KnownNames) = known.hosts + known.servers
    }

    private val commands = listOf(
        Command(
            name = "ping",
            listed = true,
            ShellOption("-c", "--count", value = "n", about = 1),
            ShellOption("-n", about = 1),
        ),
        Command("nmap", listed = false),
    ).flatMap { command -> (command.aliases + command.name).map { it to command } }.toMap()
    private val completer = Completer(commands, known) { recent }

    private fun choices(text: String) = completer.choices(text, text.length, folder)
    private fun suggestions(text: String) = completer.suggestions(text, text.length, folder)

    @After
    fun cleanUp() {
        folder.deleteRecursively()
    }

    @Test
    fun `the first word is a command, of the app or of Android`() {
        assertEquals(listOf("ping", "printenv", "printf"), (choices("pi") + choices("print")).sorted())
        assertEquals("those for a row of buttons are only the app's", listOf("ping"), suggestions("p"))
        assertFalse("nmap" in choices("nm"))
    }

    @Test
    fun `what follows are names the command knows, or its options`() {
        assertEquals(listOf("nas.lan", "192.168.1.10", "Home\\ server"), choices("ping "))
        assertEquals(listOf("nas.lan"), choices("ping n"))
        assertEquals("case does not matter", listOf("Home\\ server"), choices("ping -c 1 ho"))
        assertEquals(listOf("-c", "-n"), choices("ping -"))
        assertEquals("each command of a line on its own", listOf("nas.lan"), choices("ls | ping na"))
    }

    @Test
    fun `other commands get files`() {
        File(folder, "notes.txt").createNewFile()
        File(folder, "my file").createNewFile()
        File(folder, "sub").mkdir()
        File(folder, "sub/inner").createNewFile()
        File(folder, ".hidden").createNewFile()
        assertEquals(listOf("my\\ file", "notes.txt", "sub/"), choices("cat "))
        assertEquals(listOf("sub/inner"), choices("cat sub/"))
        assertEquals(listOf(".hidden"), choices("cat ."))
        assertEquals(listOf("${folder.path}/notes.txt"), choices("cat ${folder.path}/no"))
        assertEquals(emptyList<String>(), choices("cat nothing-like-it"))
    }

    @Test
    fun `names with signs in them are written so that a shell takes them as they are`() {
        File(folder, "a b (1)\$x.txt").createNewFile()
        File(folder, "sub dir").mkdir()
        File(folder, "sub dir/it's").createNewFile()
        File(folder, "bad\u001B[2Jname").createNewFile()
        assertEquals(listOf("a\\ b\\ \\(1\\)\\\$x.txt"), choices("cat a"))
        assertEquals("further on in such a name", choices("cat a"), choices("cat a\\ b\\ \\(1"))
        assertEquals(listOf("sub\\ dir/it\\'s"), choices("cat sub\\ dir/i"))
        assertEquals("what a terminal would act on is left out", emptyList<String>(), choices("cat bad"))
        assertEquals("servers too", listOf("Home\\ server"), choices("ping Home\\ s"))
    }

    @Test
    fun `a name that another device has chosen is never more than a word`() {
        val evil = listOf("nas;reboot", "x\$(id>f)", "y`id`", "z\${IFS}|sh", "Bob's NAS", "a\nb\u001B[2J")
        val others = object : KnownNames by known {
            override val servers = evil
        }
        Completer(commands, others).choices("ping ", 5, folder).drop(2).zip(evil).forEach { (choice, name) ->
            val words = wordsOf("ping $choice")
            assertEquals(listOf("ping", name.filterNot(Char::isISOControl)), words.list)
            assertFalse(choice, words.needsShell)
            assertEquals(choice, 1, splitLine("ping $choice").size)
        }
    }

    @Test
    fun `an empty line offers what was entered lately, and good ones to start with`() {
        recent += listOf("scan", "ping nas.lan", "echo " + "x".repeat(60), "dig a", "ping nas.lan", "ip")
        val offered = suggestions("")
        assertEquals(listOf("ip", "ping nas.lan", "dig a", "help"), offered.take(4))
        assertTrue("scan" in offered)
        assertEquals(offered, offered.distinct())
    }

    @Test
    fun `in the middle of a word there is nothing to add`() {
        assertEquals(emptyList<String>(), completer.suggestions("ping nas", 6, folder))
        assertEquals("a whole word is not offered again", emptyList<String>(), suggestions("ping"))
    }
}
