package com.danyt.meerkat.core.shell

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellLineTest {
    private fun pieces(line: String) = splitLine(line).map { it.text to it.next?.sign }

    @Test
    fun `a line comes apart where its commands meet`() {
        assertEquals(listOf("ping x" to null), pieces("  ping x "))
        assertEquals(listOf("a" to ";", "b" to "&&", "c" to "||", "d" to "|", "e" to null), pieces("a;b&&c || d|e"))
        assertEquals(listOf("a" to ";", "b" to null), pieces("a\nb\n"))
        assertEquals(emptyList<Any>(), pieces("   "))
        assertEquals(emptyList<Any>(), pieces("# only a comment | really"))
    }

    @Test
    fun `quotes and brackets hold together what is in them`() {
        assertEquals(listOf("echo 'a;b' \"c|d\"" to "|", "cat" to null), pieces("echo 'a;b' \"c|d\" | cat"))
        assertEquals(listOf("echo \$(ls | wc -l; date)" to null), pieces("echo \$(ls | wc -l; date)"))
        assertEquals(listOf("echo a\\;b" to null), pieces("echo a\\;b"))
        assertEquals(listOf("(a; b)" to "|", "c" to null), pieces("(a; b) | c"))
        assertEquals(listOf("echo \"\$(echo \")\")\"" to null), pieces("echo \"\$(echo \")\")\""))
    }

    @Test
    fun `a comment ends the line, but a hash inside a word does not begin one`() {
        assertEquals(listOf("ping x" to null), pieces("ping x # ; rm"))
        assertEquals(listOf("open http://a/#b" to null), pieces("open http://a/#b"))
    }

    @Test
    fun `what is missing is named`() {
        fun problem(line: String) = assertThrows(ShellSyntaxException::class.java) { splitLine(line) }.problem
        assertEquals(SyntaxProblem.OpenQuote, problem("echo 'a"))
        assertEquals(SyntaxProblem.OpenQuote, problem("echo \"a"))
        assertEquals(SyntaxProblem.OpenBracket, problem("echo \$(a"))
        assertEquals(SyntaxProblem.NothingBefore, problem("| cat"))
        assertEquals(SyntaxProblem.NothingBefore, problem("ls |"))
        assertEquals(SyntaxProblem.NothingBefore, problem("ls &&"))
        assertEquals(SyntaxProblem.NothingBefore, problem("a && || b"))
        assertEquals(SyntaxProblem.Background, problem("ping x &"))
    }

    @Test
    fun `outputs that are joined do not run anything in the background`() {
        assertEquals(1, splitLine("ls 2>&1").size)
        assertEquals(1, splitLine("ls &>file").size)
        assertEquals(2, splitLine("ls 2>&1 | cat").size)
    }

    @Test
    fun `nothing goes to the background, not in brackets either`() {
        fun problem(line: String) = assertThrows(ShellSyntaxException::class.java) { splitLine(line) }.problem
        assertEquals(SyntaxProblem.Background, problem("(sleep 9 &)"))
        assertEquals(SyntaxProblem.Background, problem("{ sleep 9 & }"))
        assertEquals(SyntaxProblem.Background, problem("echo \"\$(sleep 9 &)\""))
        listOf("(a && b)", "(ls 2>&1)", "(ls |& cat)", "(ls &>file)", "echo \$((5 & (3 & 1)))", "(echo '&')").forEach {
            assertEquals(listOf(it), splitLine(it).map(Piece::text))
        }
    }

    @Test
    fun `the lines below belong to the command that reads them`() {
        val pieces = splitLine("cat > a.txt <<END\nping x; it's (\nEND\necho done")
        assertEquals(listOf("cat > a.txt <<END", "echo done"), pieces.map { it.text })
        assertEquals(listOf("ping x; it's (\nEND", null), pieces.map { it.below })
        assertEquals("cat > a.txt <<END\nping x; it's (\nEND", pieces[0].whole)
        val pipe = splitLine("cat <<-'E F' | upper && next\n\ta | b\n\tE F")
        assertEquals(listOf("cat <<-'E F'", "upper", "next"), pipe.map { it.text })
        assertEquals("\ta | b\n\tE F", pipe[0].below)
        val two = splitLine("cat <<A; cat <<B\none\nA\ntwo\nB\nlast")
        assertEquals(listOf("one\nA", "two\nB", null), two.map { it.below })
        assertEquals("not those of one word", listOf("cat <<<a", "b"), splitLine("cat <<<a\nb").map { it.text })
        assertEquals("a sum", 2, splitLine("echo \$((1<<2))\nb").size)
    }

    @Test
    fun `a command can read the lines below it`() {
        val words = wordsOf("nc -C host 80 <<END > out.txt\nGET / HTTP/1.0\n\nEND")
        assertEquals(listOf("nc", "-C", "host", "80"), words.list)
        assertEquals("<<END\nGET / HTTP/1.0\n\nEND", words.below)
        assertEquals("out.txt", words.output?.file)
        assertEquals("nc -C host 80", words.bare)
    }

    @Test
    fun `a line that ends with a backslash goes on in the next one`() {
        assertEquals(listOf("dig", "+short", "a.com"), wordsOf("dig \\\n  +short a.com").list)
        assertEquals(listOf("ab", "cd"), wordsOf("a\\\nb \"c\\\nd\"").list)
        assertEquals(1, splitLine("dig \\\n  +short a.com").size)
    }

    @Test
    fun `words lose their quotes`() {
        assertEquals(listOf("a", "b c", "d'e", ""), wordsOf("a 'b c' \"d'e\" ''").list)
        assertEquals(listOf("a b", "c\"d", "\\"), wordsOf("a\\ b c\\\"d '\\'").list)
        assertEquals(listOf("onetwo"), wordsOf("one'two'").list)
    }

    @Test
    fun `variables are filled in, except in single quotes`() {
        val variables = mapOf("HOST" to "nas", "TWO" to "a b")
        fun words(text: String) = wordsOf(text, variables::get)
        assertEquals(listOf("ping", "nas"), words("ping \$HOST").list)
        assertEquals(listOf("nas.lan", "nas"), words("\${HOST}.lan \"\$HOST\"").list)
        assertEquals(listOf("\$HOST"), words("'\$HOST'").list)
        assertEquals("one that is not set is nothing", listOf("ping"), words("ping \$NONE").list)
        assertEquals("but quoted it is an empty word", listOf("ping", ""), words("ping \"\$NONE\"").list)
        assertTrue("several words need a real shell", words("ping \$TWO").needsShell)
        assertFalse(words("ping \"\$TWO\"").needsShell)
    }

    @Test
    fun `what only a shell can do is left to it`() {
        assertTrue(wordsOf("echo *.txt").needsShell)
        assertTrue(wordsOf("echo ~/a").needsShell)
        assertTrue(wordsOf("echo \$(date)").needsShell)
        assertTrue(wordsOf("echo \"\$(date)\"").needsShell)
        assertTrue(wordsOf("echo `date`").needsShell)
        assertFalse(wordsOf("echo '*' a~b").needsShell)
    }

    @Test
    fun `a command in a command keeps its own arrows and quotes`() {
        listOf(
            "say \$(cat < hosts)",
            "say `cat < hosts`",
            "say \"\$(cat no 2>/dev/null; echo \"x\")\"",
        ).forEach { line ->
            val words = wordsOf(line)
            assertTrue(line, words.needsShell)
            assertEquals(line, words.bare)
            assertNull(words.source ?: words.errors)
        }
        val file = wordsOf("scan -n > scan-\$(date +%F).txt")
        assertEquals("scan-\$(date +%F).txt", file.output?.typed)
        assertFalse("only the name of the file needs it", file.needsShell)
        assertEquals("\"a \$(date)\"", wordsOf("scan > \"a \$(date)\"").output?.typed)
        assertEquals("a name as it stands is not asked about", null, wordsOf("scan > 'a b'").output?.typed)
    }

    @Test
    fun `files are taken out of the words`() {
        val both = wordsOf("scan x > out.txt 2>> err.txt < in.txt -n")
        assertEquals(listOf("scan", "x", "-n"), both.list)
        assertEquals("scan x    -n", both.bare)
        assertEquals(Redirect("out.txt", append = false), both.output)
        assertEquals(Redirect("err.txt", append = true), both.errors)
        assertEquals("in.txt", both.source?.file)
        assertTrue(wordsOf("scan 2>&1 >a").joined)
        assertEquals(Redirect("a", append = false), wordsOf("scan &>a").output)
        assertEquals(listOf("nc", "host", "80"), wordsOf("nc host 80>out").list)
        val port = wordsOf("nc host 80>out")
        assertEquals("a number stands for an output only when it is alone", "out", port.output?.file)
        assertThrows(ShellSyntaxException::class.java) { wordsOf("scan >") }
    }

    @Test
    fun `lines that go on keep their words apart`() {
        assertEquals(listOf("say a", "cat"), splitLine("say a \\\n | cat").map { it.text })
        assertEquals(listOf("say a", "say b"), splitLine("say a\\\n&& \\\n  say b").map { it.text })
        val blank = splitLine("say a\\  | cat").map { it.text }
        assertEquals("a blank can be part of a word", listOf("say a\\ ", "cat"), blank)
        assertEquals(listOf("say", "a "), wordsOf(splitLine("say a\\ ").single().text).list)
    }

    @Test
    fun `comments in brackets are none of the code`() {
        assertEquals(2, splitLine("f() {\n# don't stop (\necho hi # } &\n}\nf").size)
        assertEquals(1, splitLine("(echo a # it's\necho b)").size)
        assertEquals("nor is this a comment", 1, splitLine("echo \${#a} \${a# b}").size)
        listOf("copy < My\\ file\\ #2.txt", "(echo a\\ #b)", "echo {#}", "echo `date # now`", "echo a\\\n#b").forEach {
            assertEquals(listOf(it), splitLine(it).map(Piece::text))
        }
        assertEquals("nor does it hide what follows", 2, splitLine("cat Track\\ #1.txt | nc h 80").size)
        assertEquals("but this is one", listOf("echo a"), splitLine("echo a \\\n# b | c").map { it.text })
    }

    @Test
    fun `an arrow with a sign behind it is still one`() {
        assertEquals(1, splitLine("say a >| b").size)
        assertEquals("b", wordsOf("say a >| b").output?.file)
        val given = wordsOf("nc h 80 <<< \"GET \$X\" -C") { "/" }
        assertEquals("GET /", given.given?.file)
        assertEquals(listOf("nc", "h", "80", "-C"), given.list)
    }

    @Test
    fun `commands are found wherever a shell would`() {
        fun names(line: String) = commandsIn(splitLine(line)).filter { it !in listOf("}", "done", "esac") }
        assertEquals(listOf("a", "b", "c"), names("a | b && c"))
        assertEquals(listOf("true", "nc", "echo"), names("while true; do nc -l; echo wifi; done"))
        assertEquals(listOf("nc", "x"), names("(nc -l 1) | { x; }"))
        assertEquals(listOf("nc"), names("X=1 Y=\"a b\" time ! nc"))
        assertEquals(listOf("echo", "nc", "wifi", "cell"), names("echo \"\$(nc)\" `wifi` \${x:-\$(cell)}"))
        assertEquals(listOf("f", "nc", "f"), names("f() { nc; }; f"))
        assertEquals(listOf("cat", "nc"), names("cat <<E\nit's \$(nc) (x\nE"))
        assertEquals(listOf("cat"), names("cat <<'E'\nit's \$(nc)\nE"))
        assertEquals(listOf("case", "nc", "b"), names("case \$x in wifi | cell) nc;; bt) b;; esac"))
        assertEquals(listOf("case", "nc"), names("case \$x in (wifi) nc;; esac"))
        assertEquals(listOf("function", "nc"), names("function f { nc; }").filter { it != "f" })
        assertEquals("a list of words", listOf("echo", "nc"), names("list=(wifi cell); echo \$list; x=(\$(nc) bt)"))
        assertEquals(listOf("a"), names("a > nc 2>wifi <cell; # nc"))
        val others = listOf("echo nc", "'nc'", "\\nc", "echo '\$(nc)'", "echo \$((nc+1))", "echo \${nc}")
        (others + "for nc in 1; do :; done").forEach { assertFalse(it, "nc" in names(it)) }
    }

    @Test
    fun `whatever is typed is read, or refused with a reason`() {
        val signs = "a nc ' \" \\ $ ( ) { } ` | & ; < > # = * ~ <<E case in \${ $(".split(' ') +
            listOf(" ", "\n", "\nE\n")
        val random = Random(7)
        repeat(300_000) {
            val line = List(random.nextInt(1, 12)) { signs.random(random) }.joinToString("")
            try {
                val pieces = splitLine(line)
                commandsIn(pieces)
                pieces.forEach { piece ->
                    commandOf(piece.text)
                    commandsWithin(wordsOf(piece.whole) { "x y" }.bare)
                }
            } catch (_: ShellSyntaxException) {
                // Said to the user. Anything else would be a mistake of ours.
            } catch (error: RuntimeException) {
                throw AssertionError("«$line»", error)
            }
        }
    }

    @Test
    fun `the command of a piece is its first plain word`() {
        assertEquals("ping", commandOf("ping -c 1 x"))
        assertEquals("what is wrong behind it does not matter here", "ping", commandOf("ping x > "))
        assertEquals("ping", commandOf("ping \"x"))
        assertNull("quoted, it is Android's own", commandOf("\\ping x"))
        assertNull(commandOf("'ping' x"))
        assertNull(commandOf(""))
    }
}
