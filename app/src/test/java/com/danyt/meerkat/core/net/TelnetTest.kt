package com.danyt.meerkat.core.net

import com.danyt.meerkat.core.terminal.LiveTerminal
import com.danyt.meerkat.core.terminal.pasteSequence
import java.io.DataInputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelnetTest {
    private val replies = mutableListOf<String>()
    private val protocol = TelnetProtocol(listOf("xterm-256color", "xterm", "vt100"), 80, 24) { replies += name(it) }

    /** Reads what a server sends, written as in the standards: "IAC WILL ECHO". Returns the text in it. */
    private fun receive(vararg parts: String): String =
        protocol.receive(parts.flatMap { bytes(it).toList() }.toByteArray()).decodeToString()

    // Negotiation.

    @Test
    fun `the options of a login server are answered once`() {
        receive("IAC DO TTYPE", "IAC DO TSPEED", "IAC DO XDISPLOC", "IAC DO NEW-ENVIRON")
        assertEquals(
            listOf("IAC WILL TTYPE", "IAC WONT TSPEED", "IAC WONT XDISPLOC", "IAC WONT NEW-ENVIRON"),
            replies,
        )
        replies.clear()
        receive("IAC SB TTYPE 1 IAC SE")
        assertEquals(listOf("IAC SB TTYPE 0 'xterm-256color' IAC SE"), replies)
        replies.clear()
        receive("IAC WILL SGA", "IAC DO ECHO", "IAC DO NAWS", "IAC WILL STATUS", "IAC DO LFLOW")
        assertEquals(
            listOf(
                "IAC DO SGA", "IAC WONT ECHO", "IAC WILL NAWS", "IAC SB NAWS 0 80 0 24 IAC SE",
                "IAC DONT STATUS", "IAC WONT LFLOW",
            ),
            replies,
        )
        assertFalse(protocol.serverEchoes)
        receive("IAC WILL ECHO")
        assertTrue(protocol.serverEchoes)
    }

    @Test
    fun `an agreement is not answered with another`() {
        receive("IAC WILL ECHO", "IAC WILL ECHO", "IAC DO SGA", "IAC DO SGA")
        assertEquals(listOf("IAC DO ECHO", "IAC WILL SGA"), replies)
        replies.clear()
        receive("IAC WONT ECHO", "IAC WONT ECHO", "IAC DONT SGA", "IAC DONT SGA", "IAC WONT LINEMODE")
        assertEquals(listOf("IAC DONT ECHO", "IAC WONT SGA"), replies)
        assertFalse(protocol.serverEchoes)
    }

    @Test
    fun `terminal names run out with the last one twice, then start again`() {
        receive("IAC DO TTYPE")
        replies.clear()
        repeat(5) { receive("IAC SB TTYPE 1 IAC SE") }
        assertEquals(
            listOf("xterm-256color", "xterm", "vt100", "vt100", "xterm-256color"),
            replies.map { it.substringAfter("'").substringBefore("'") },
        )
        // Nothing is told without the option, or for a question that is not one.
        replies.clear()
        receive("IAC DONT TTYPE", "IAC SB TTYPE 1 IAC SE", "IAC SB TTYPE 0 IAC SE", "IAC SB NEW-ENVIRON 1 IAC SE")
        assertEquals(listOf("IAC WONT TTYPE"), replies)
    }

    @Test
    fun `the size is sent when it changes, with 255 doubled`() {
        assertFalse(protocol.resize(100, 30))
        receive("IAC DO NAWS")
        assertEquals("IAC SB NAWS 0 100 0 30 IAC SE", replies.last())
        assertFalse(protocol.resize(100, 30))
        assertTrue(protocol.resize(255, 300))
        assertArrayEquals(byteArrayOf(-1, -6, 31, 0, -1, -1, 1, 44, -1, -16), protocol.sizeMessage())
        receive("IAC DONT NAWS")
        assertFalse(protocol.resize(100, 30))
    }

    // Text.

    @Test
    fun `commands are taken out of the text wherever the network cuts it`() {
        val sent = bytes(
            "'ab' IAC WILL ECHO 'c' IAC IAC 'd' 13 0 'e' 13 10 IAC SB NAWS 1 IAC IAC 2 IAC SE 'f' IAC NOP 'g'",
        )
        val whole = TelnetProtocol(listOf("vt100"), 80, 24) {}.receive(sent)
        assertArrayEquals(bytes("'abc' 255 'd' 13 'e' 13 10 'fg'"), whole)
        val piecewise = TelnetProtocol(listOf("vt100"), 80, 24) {}
        assertArrayEquals(whole, sent.flatMap { piecewise.receive(byteArrayOf(it)).toList() }.toByteArray())
    }

    @Test
    fun `details that never end do not swallow the text after them`() {
        assertEquals("ok", receive("IAC SB TTYPE 1 IAC WILL ECHO 'ok'"))
        assertTrue(protocol.serverEchoes)
        val text = receive("IAC SB TTYPE 1", "65 ".repeat(1_000).trim(), "13 10 'still here'")
        assertTrue(text.endsWith("\r\nstill here"))
    }

    @Test
    fun `Enter is sent as chosen, and as a plain return in 8-bit mode`() {
        fun sent(enter: EnterKey) = protocol.encode("a\r", enter).decodeToString()
        assertEquals("a\r\n", sent(EnterKey.CrLf))
        assertEquals("a\n", sent(EnterKey.Lf))
        // The zero after a lone return belongs to telnet. A serial device behind a plain adapter would get it too.
        assertEquals("a\r", sent(EnterKey.Cr))
        receive("IAC WILL SGA")
        assertEquals("a\r\u0000", sent(EnterKey.Cr))
        receive("IAC DO BINARY")
        assertEquals("a\r", sent(EnterKey.CrLf))
        assertEquals("a\r", sent(EnterKey.Cr))
        assertEquals("a\n", sent(EnterKey.Lf))
        receive("IAC DONT BINARY")
        assertEquals("a\r\n", sent(EnterKey.CrLf))
        assertArrayEquals(bytes("'x' 255 255"), protocol.encode("x", EnterKey.Lf) + bytes("255 255"))
    }

    @Test
    fun `option numbers that look like commands are not taken for them`() {
        assertEquals("Fabric OS", receive("IAC WILL 253 IAC WILL ECHO 'Fabric OS' IAC DO 251"))
        assertEquals(listOf("IAC DONT 253", "IAC DO ECHO", "IAC WONT 251"), replies)
        replies.clear()
        // Commands without a meaning here, or without any, are two bytes and nothing more.
        assertEquals("abcd", receive("'a' IAC 239 'b' IAC 242 'c' IAC 13 'd'"))
        assertEquals(emptyList<String>(), replies)
    }

    /**
     * What real servers open with, and what a client has to answer. Those marked (c) were captured by others, most
     * of them for nmap's service detection.
     */
    @Test
    fun `real servers get the right answers, however the network cuts their opening`() {
        val size = "IAC WILL NAWS|IAC SB NAWS 0 80 0 24 IAC SE"
        val servers = listOf(
            // Cisco IOS router (c).
            Opening("IAC WILL ECHO IAC WILL SGA IAC DO TTYPE IAC DO NAWS 13 10 'Username: '",
                "IAC DO ECHO|IAC DO SGA|IAC WILL TTYPE|$size", echoes = true, enter = "13 10"),
            // Another IOS, asking for 8-bit data (c).
            Opening("IAC WILL ECHO IAC WILL SGA IAC WILL BINARY IAC DO BINARY IAC DO NAWS 'Username: '",
                "IAC DO ECHO|IAC DO SGA|IAC DO BINARY|IAC WILL BINARY|$size", echoes = true, enter = "13"),
            // BusyBox, on routers and small devices (c).
            Opening("IAC DO ECHO IAC DO NAWS IAC DO LFLOW IAC WILL ECHO IAC WILL SGA 13 13 10 'login: '",
                "IAC WONT ECHO|$size|IAC WONT LFLOW|IAC DO ECHO|IAC DO SGA", echoes = true, enter = "13 10"),
            // Microsoft's server (c). A line feed after the return would become part of the password.
            Opening("IAC DO 37 IAC WILL ECHO IAC WILL SGA IAC DO NEW-ENVIRON IAC DO NAWS IAC DO BINARY IAC WILL BINARY",
                "IAC WONT 37|IAC DO ECHO|IAC DO SGA|IAC WONT NEW-ENVIRON|$size|IAC WILL BINARY|IAC DO BINARY",
                echoes = true, enter = "13"),
            // A virtual machine's serial console in QEMU (c).
            Opening("IAC WILL ECHO IAC WILL SGA IAC WILL BINARY IAC DO BINARY",
                "IAC DO ECHO|IAC DO SGA|IAC DO BINARY|IAC WILL BINARY", echoes = true, enter = "13"),
            // ser2net, a serial port on the network (c).
            Opening("IAC WILL SGA IAC WILL ECHO IAC DONT ECHO IAC DO BINARY 13 10 'ser2net port 2001'",
                "IAC DO SGA|IAC DO ECHO|IAC WILL BINARY", echoes = true, enter = "13"),
            // The Quagga and FRRouting router console (c).
            Opening("13 10 'User Access Verification' 13 10 IAC WILL ECHO IAC WILL SGA IAC DONT LINEMODE IAC DO NAWS",
                "IAC DO ECHO|IAC DO SGA|$size", echoes = true, enter = "13 10"),
            // An HP printer (c). It says it will not repeat typing, which is how things are anyway.
            Opening("IAC WONT ECHO 13 10 'HP JetDirect' 13 10 'Password:'", "", echoes = false, enter = "13 10"),
            // A cable router (c) asking for the terminal without having asked whether that is all right.
            Opening("IAC SB TTYPE 1 IAC SE IAC WILL ECHO IAC WILL SGA 'Login: '", "IAC DO ECHO|IAC DO SGA",
                echoes = true, enter = "13 10"),
            // A game server (c).
            Opening("IAC DO TTYPE 'LPmud' IAC DO NAWS IAC WILL 86 IAC DO 91 IAC WILL 201 IAC SB TTYPE 1 IAC SE",
                "IAC WILL TTYPE|$size|IAC DONT 86|IAC WONT 91|IAC DONT 201|IAC SB TTYPE 0 'xterm-256color' IAC SE",
                echoes = false, enter = "13 10"),
        )
        for (server in servers) {
            val sent = bytes(server.sends)
            for (cut in 0..sent.size) {
                val answers = mutableListOf<String>()
                val client = TelnetProtocol(listOf("xterm-256color", "xterm", "vt100"), 80, 24) { answers += name(it) }
                client.receive(sent.copyOfRange(0, cut))
                client.receive(sent.copyOfRange(cut, sent.size))
                assertEquals("${server.sends} cut at $cut", server.answers, answers.joinToString("|"))
                assertEquals(server.sends, server.echoes, client.serverEchoes)
                assertArrayEquals(server.sends, bytes(server.enter), client.encode("\r", EnterKey.CrLf))
            }
        }
    }

    private class Opening(val sends: String, val answers: String, val echoes: Boolean, val enter: String)

    @Test
    fun `an urgent data mark takes nothing with it`() {
        // The end of a cancelled ping on an old OpenBSD (captured by Wireshark's authors), in its three packets.
        assertEquals("", receive("IAC"))
        assertEquals("", receive("242"))
        assertEquals("\r--- statistics ---", receive("13 0 '--- statistics ---'"))
    }

    // Typing without the server's echo.

    @Test
    fun `keys without a meaning in a line leave the text around them alone`() {
        // An arrow, an application-mode arrow, Ctrl+Left, F5, Delete, and Alt+x.
        for (key in listOf("\u001B[A", "\u001BOA", "\u001B[1;5D", "\u001B[15~", "\u001B[3~", "\u001Bx")) {
            val input = LineInput()
            assertEquals(key, LineInput.Result("ab", ""), input.type("a${key}b"))
            assertEquals(key, "ab", input.take())
        }
        // Cut off, it is only the end that is missing.
        assertEquals(LineInput.Result("a", ""), LineInput().type("a\u001B["))
        assertEquals(LineInput.Result("a", ""), LineInput().type("a\u001B"))
    }

    @Test
    fun `text marked as pasted arrives without the marks`() {
        val pasted = pasteSequence("one\ntwo", marked = true)
        assertEquals(LineInput.Result("one\r\ntwo", "one\r"), LineInput().type(pasted))
    }

    @Test
    fun `pasted text is marked only when the program itself reads the keys`() =
        connected(TelnetOptions(typing = TypingMode.Line)) { session, terminal, server ->
            server.getOutputStream().write(bytes("27 '[?2004h' 'x'"))
            while (terminal.transcript().isEmpty()) delay(10)
            assertFalse(terminal.bracketedPaste)
            session.options = TelnetOptions(typing = TypingMode.Key)
            assertTrue(terminal.bracketedPaste)
        }

    @Test
    fun `a line is shown while typed and sent on Enter`() {
        val line = LineInput()
        assertEquals(LineInput.Result("GET", ""), line.type("GET"))
        assertEquals(LineInput.Result(" /\r\n", "GET /\r"), line.type(" /\r"))
        assertEquals(LineInput.Result("\r\n", "\r"), line.type("\r"))
        // Several pasted lines go out together.
        assertEquals(LineInput.Result("a\r\nb\r\nc", "a\rb\r"), line.type("a\rb\rc"))
        assertEquals("c", line.take())
        assertEquals("", line.take())
    }

    @Test
    fun `backspace corrects the line before it is sent`() {
        val terminal = LiveTerminal(columns = 5, rows = 4)
        val line = LineInput()
        fun type(text: String) = line.type(text).also { terminal.show(it.show) }.send
        // Across the right edge, over a wide character, and over an accent written as its own character.
        type("abcdef漢é")
        repeat(3) { type("\u007F") }
        assertEquals("abcde", terminal.transcript().joinToString("|"))
        type("x\u007F\u007F\u007F!")
        assertEquals("abc!", terminal.transcript().joinToString("|"))
        assertEquals("abc!\r", type("\r"))
        // Nothing left to erase, so nothing happens.
        assertEquals(LineInput.Result("", ""), line.type("\u007F\u007F"))
    }

    @Test
    fun `control keys go out at once`() {
        val line = LineInput()
        line.type("half a line")
        assertEquals(LineInput.Result("^C\r\n", "\u0003"), line.type("\u0003"))
        line.type("last")
        assertEquals(LineInput.Result("", "last\u0004"), line.type("\u0004"))
        // Arrow keys do nothing here.
        assertEquals(LineInput.Result("", ""), line.type("\u001B[A"))
    }

    // A whole connection.

    @Test
    fun `a session shows the server's text and sends what is typed`() = runBlocking {
        val heard = StringBuilder()
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply { soTimeout = PATIENCE }
        val serving = thread {
            server.accept().use { socket ->
                socket.soTimeout = PATIENCE
                val output = socket.getOutputStream()
                output.write(bytes("IAC WILL ECHO IAC WILL SGA IAC DO NAWS 'login: '"))
                // Until the login name and the answers to the options are in, in whichever order.
                val input = socket.getInputStream()
                while ("root\r\n" !in heard || !heard.contains("\u00F0")) heard.append(input.read().toChar())
                output.write(bytes("'root' 13 10 'bye' 13 10"))
            }
        }
        val terminal = LiveTerminal(20, 5)
        val session = TelnetSession(terminal)
        withTimeout(10_000) {
            val job = launch { session.run(listOf(InetAddress.getLoopbackAddress()), server.localPort) {} }
            while ("login:" !in terminal.transcript()) delay(10)
            session.type("root\r")
            job.join()
        }
        serving.join()
        server.close()
        assertEquals(listOf("login: root", "bye"), terminal.transcript())
        assertTrue(heard.contains("root\r\n"))
        assertTrue(heard.contains("\u0000\u0014\u0000\u0005"))
    }

    /** Runs [steps] against a real connection and gives them the server's end of it. */
    private fun connected(options: TelnetOptions, steps: suspend (TelnetSession, LiveTerminal, Socket) -> Unit) {
        runBlocking {
            val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply { soTimeout = PATIENCE }
            val terminal = LiveTerminal(20, 5)
            val session = TelnetSession(terminal, options)
            val job = launch(Dispatchers.IO) { session.run(listOf(server.inetAddress), server.localPort) {} }
            server.accept().use { socket ->
                socket.soTimeout = PATIENCE
                withTimeout(15_000) { steps(session, terminal, socket) }
            }
            job.cancelAndJoin()
            server.close()
        }
    }

    private fun Socket.read(count: Int) = ByteArray(count).also { DataInputStream(getInputStream()).readFully(it) }

    @Test
    fun `half a line typed before the server takes over is handed to it once`() =
        connected(TelnetOptions()) { session, terminal, server ->
            session.type("abc")
            server.getOutputStream().write(bytes("IAC WILL ECHO"))
            // The line comes before or after the answer, but whole and without an end.
            val got = server.read(6)
            assertTrue(got.contentEquals(bytes("'abc' IAC DO ECHO")) || got.contentEquals(bytes("IAC DO ECHO 'abc'")))
            session.type("\u007Fd")
            assertArrayEquals(bytes("127 'd'"), server.read(2))
            assertEquals(listOf("abc"), terminal.transcript())
        }

    @Test
    fun `typing key by key works without the server's word, with the chosen Backspace`() {
        val options = TelnetOptions(TypingMode.Key, EnterKey.Cr, BackspaceKey.Backspace)
        connected(options) { session, terminal, server ->
            session.type("a\u007F\u001B[A\r")
            assertArrayEquals(bytes("'a' 8 27 '[A' 13"), server.read(6))
            assertEquals(emptyList<String>(), terminal.transcript())
            // Back to lines in the middle of it.
            session.options = options.copy(typing = TypingMode.Line)
            session.type("b\u007Fc\r")
            assertArrayEquals(bytes("'c' 13"), server.read(2))
            assertEquals(listOf("c"), terminal.transcript())
        }
    }

    @Test
    fun `lines that end in a line feed alone start at the left, until the server handles the terminal`() =
        connected(TelnetOptions()) { _, terminal, server ->
            server.getOutputStream().write(bytes("'one' 10 'two' 10"))
            while (terminal.transcript().size < 2) delay(10)
            assertEquals(listOf("one", "two"), terminal.transcript())
            server.getOutputStream().write(bytes("IAC WILL ECHO"))
            server.read(3)
            server.getOutputStream().write(bytes("'three' 10 'four'"))
            while (terminal.transcript().size < 4) delay(10)
            assertEquals(listOf("one", "two", "three", "     four"), terminal.transcript())
        }

    @Test
    fun `text that came before the server took over keeps its lines, also in the same packet`() =
        connected(TelnetOptions()) { _, terminal, server ->
            server.getOutputStream().write(bytes("'one' 10 'two' 10 'three' IAC WILL ECHO"))
            server.read(3)
            assertEquals(listOf("one", "two", "three"), terminal.transcript())
        }

    @Test
    fun `a server's reset does not change how its lines end`() =
        connected(TelnetOptions()) { _, terminal, server ->
            server.getOutputStream().write(bytes("27 'c' 'one' 10 'two' 10"))
            while (terminal.transcript().size < 2) delay(10)
            assertEquals(listOf("one", "two"), terminal.transcript())
        }

    @Test
    fun `commands go only to servers that speak telnet`() =
        connected(TelnetOptions()) { session, _, server ->
            assertFalse(session.send(TelnetCommand.Break))
            server.getOutputStream().write(bytes("IAC WILL SGA"))
            server.read(3)
            assertTrue(session.send(TelnetCommand.Break))
            assertArrayEquals(bytes("IAC 243"), server.read(2))
        }

    @Test
    fun `a server that floods questions and never reads does not block or fill the memory`() =
        connected(TelnetOptions()) { session, _, server ->
            server.soTimeout = PATIENCE
            val flood = bytes("IAC DO 200 27 '[6n'").let { one -> ByteArray(one.size * 2_000) { one[it % one.size] } }
            val writing = thread { runCatching { repeat(200) { server.getOutputStream().write(flood) } } }
            delay(500)
            val started = System.nanoTime()
            session.type("still quick")
            assertTrue(System.nanoTime() - started < 1_000_000_000)
            server.close()
            writing.join(5_000)
            assertFalse(writing.isAlive)
        }

    /** Types more than the connection and the queue hold while nobody reads. */
    private fun fill(session: TelnetSession) {
        val text = "x".repeat(16 * 1024)
        repeat(3_000) { session.type(text) }
    }

    /** Reads until nothing more comes for a moment, and returns the last bytes. */
    private fun Socket.readToLast(count: Int): ByteArray {
        val buffer = ByteArray(64 * 1024)
        var last = ByteArray(0)
        soTimeout = 500
        try {
            while (true) last = (last + buffer.copyOf(getInputStream().read(buffer))).takeLast(count).toByteArray()
        } catch (_: SocketTimeoutException) {
            return last
        }
    }

    @Test
    fun `a server that reads again after a pause is told the last size`() =
        connected(TelnetOptions(TypingMode.Key)) { session, _, server ->
            server.getOutputStream().write(bytes("IAC DO NAWS"))
            server.read(12)
            fill(session)
            session.resize(90, 20)
            session.resize(100, 30)
            val size = bytes("IAC SB NAWS 0 100 0 30 IAC SE")
            assertArrayEquals(size, server.readToLast(size.size))
        }

    @Test
    fun `a server that no longer wants the size is not told it`() =
        connected(TelnetOptions(TypingMode.Key)) { session, terminal, server ->
            server.getOutputStream().write(bytes("IAC DO NAWS"))
            server.read(12)
            fill(session)
            session.resize(100, 30)
            server.getOutputStream().write(bytes("IAC DONT NAWS"))
            while (terminal.tellsSize) delay(10)
            // At the end there may be the answer to that, if it still found room behind the text, but never a size.
            val end = String(server.readToLast(12), Charsets.ISO_8859_1)
            assertFalse(end, String(bytes("IAC SB"), Charsets.ISO_8859_1) in end)
        }

    @Test
    fun `disconnecting ends a silent session at once`() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply { soTimeout = PATIENCE }
        val session = TelnetSession(LiveTerminal(20, 5))
        val job = launch(Dispatchers.IO) { session.run(listOf(server.inetAddress), server.localPort) {} }
        val client = server.accept().apply { soTimeout = PATIENCE }
        withTimeout(3_000) { job.cancelAndJoin() }
        // The server sees the end of the connection.
        assertEquals(-1, client.getInputStream().read())
        server.close()
    }

    @Test
    fun `the next address is tried when one refuses, and the first error is the one reported`() = runBlocking {
        val dead = InetAddress.getByName("::1")
        // Another program can have the same port there. Then nobody refuses: a Mac says nothing at all.
        fun refuses(port: Int) = runCatching { Socket().use { it.connect(InetSocketAddress(dead, port), 500) } }
            .exceptionOrNull() is ConnectException
        val server = generateSequence { ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) }
            .first { server -> refuses(server.localPort).also { if (!it) server.close() } }
        server.soTimeout = PATIENCE
        val port = server.localPort
        val connected = thread { server.accept().close() }
        withTimeout(10_000) { TelnetSession(LiveTerminal()).run(listOf(dead, server.inetAddress), port) {} }
        connected.join()
        server.close()
        val error = runCatching {
            TelnetSession(LiveTerminal()).run(listOf(server.inetAddress), port) {}
        }.exceptionOrNull()
        assertEquals(ConnectProblem.Refused, connectProblem(error as IOException))
    }

    private companion object {
        const val PATIENCE = 5_000
        val Names = mapOf(
            "SE" to 240, "NOP" to 241, "SB" to 250, "WILL" to 251, "WONT" to 252, "DO" to 253, "DONT" to 254,
            "IAC" to 255, "BINARY" to 0, "ECHO" to 1, "SGA" to 3, "STATUS" to 5, "TTYPE" to 24, "NAWS" to 31,
            "TSPEED" to 32, "LFLOW" to 33, "LINEMODE" to 34, "XDISPLOC" to 35, "NEW-ENVIRON" to 39,
        )
        val Verbs = setOf(251, 252, 253, 254, 250)

        /** "IAC WILL ECHO 'text' 13" as bytes. */
        fun bytes(text: String): ByteArray = Regex("'([^']*)'|\\S+").findAll(text).flatMap { match ->
            when {
                match.value.startsWith("'") -> match.groupValues[1].encodeToByteArray().toList()
                else -> listOf((Names[match.value] ?: match.value.toInt()).toByte())
            }
        }.toList().toByteArray()

        /** The other way round, for comparing. Numbers inside details stay numbers; text there is quoted. */
        fun name(bytes: ByteArray): String {
            val values = bytes.map { it.toInt() and 0xFF }
            fun command(value: Int) = Names.entries.first { it.value == value && value >= 240 }.key
            fun option(value: Int) = Names.entries.firstOrNull { it.value == value && value < 240 }?.key ?: "$value"
            val head = "${command(values[0])} ${command(values[1])} ${option(values[2])}"
            if (values[1] !in Verbs || values.size == 3) return head
            val body = values.subList(3, values.size - 2)
            val inside = if (values[2] == 24) {
                "${body.first()} '${String(body.drop(1).map { it.toChar() }.toCharArray())}'"
            } else {
                body.joinToString(" ")
            }
            return "$head $inside IAC SE"
        }
    }
}
