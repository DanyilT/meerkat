package com.danyt.meerkat.core.ssh

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** With a real server, as far as the computer has one; see [LocalSshServer]. */
class JschLibraryTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val library = JschLibrary()

    /** Answers as told, and notes what it was asked. */
    private open class Asks(private val key: ByteArray? = null, private val trust: Boolean = true) : ShellAsks {
        val seen = mutableListOf<String>()
        var serverKey: ByteArray? = null
        var handedOut: ByteArray? = null

        override fun trusts(key: ByteArray): Boolean {
            seen += "trust"
            serverKey = key
            return trust
        }

        override fun privateKey(): ByteArray {
            seen += "key"
            return key!!.clone().also { handedOut = it }
        }

        override fun password(): String {
            seen += "password"
            throw GaveUp()
        }

        override fun answers(title: String, text: String, questions: List<ShellQuestion>) = throw GaveUp()

        override fun banner(text: String) {
            seen += "banner $text"
        }
    }

    private class GaveUp : RuntimeException()

    private class Output : ShellOutput {
        private val text = StringBuffer()

        override fun receive(bytes: ByteArray, from: Int, length: Int) {
            text.append(String(bytes, from, length, Charsets.UTF_8))
        }

        fun await(what: String): String {
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (what !in text) {
                assertTrue("\"$what\" did not come, but \"$text\"", System.nanoTime() < until)
                Thread.sleep(5)
            }
            return text.toString()
        }
    }

    private fun LocalSshServer.request(key: ByteArray? = null, known: ByteArray? = null, outdated: Boolean = false) =
        ShellRequest("127.0.0.1", port, user, 91, 33, "xterm-256color", key, known, outdated)

    private fun SshShell.say(line: String) = send((line + "\n").toByteArray())

    @Test
    fun `logs in with a key and talks to the shell`() = LocalSshServer(folder.root, "Banner none").use { server ->
        for (kind in SshKeyKind.entries) {
            val pair = library.createKey(kind)
            server.letIn(publicKeyLine(pair.publicKey, "test"))
            val asks = Asks(pair.privateKey)
            val output = Output()
            library.openShell(server.connect(), server.request(pair.publicKey), asks, output).run {
                assertEquals(listOf("trust", "key"), asks.seen)
                assertTrue("The private key is wiped", asks.handedOut!!.all { it == 0.toByte() })
                output.await("ready xterm-256color")
                say("size")
                output.await("33 91")
                resize(100, 40)
                say("size")
                output.await("40 100")
                say("größer")
                output.await("you said größer")
                assertTrue(details.server.startsWith("SSH-2.0-OpenSSH"))
                assertEquals("mlkem768x25519-sha256", details.keyExchange)
                assertEquals("aes128-gcm@openssh.com", details.cipher)
                assertNull(details.mac)
                assertArrayEquals(asks.serverKey, details.serverKey)
                say("exit 3")
                assertEquals(ShellEnd.Exited(3, null), awaitEnd())
                close()
            }
        }
    }

    @Test
    fun `shows the server's fingerprint as OpenSSH does, and asks for the kind of key it knows`() =
        LocalSshServer(folder.root).use { server ->
            val asks = Asks(trust = false)
            val refused = assertFails<SshException> {
                library.openShell(server.connect(), server.request(), asks, Output())
            }
            assertEquals(SshProblem.NotTrusted, refused.problem)
            assertEquals(listOf("trust"), asks.seen)
            assertEquals(server.fingerprint(folder.root.resolve("server")), fingerprintOf(asks.serverKey!!))

            val rsa = decodeKey(folder.root.resolve("server_rsa.pub").readText().split(' ')[1])!!
            val again = Asks(trust = false)
            assertFails<SshException> {
                library.openShell(server.connect(), server.request(known = rsa), again, Output())
            }
            assertArrayEquals(rsa, again.serverKey)
        }

    @Test
    fun `says why it could not log in`() = LocalSshServer(folder.root).use { server ->
        val stranger = library.createKey(SshKeyKind.Ed25519)
        val asks = Asks(stranger.privateKey)
        val refused = assertFails<SshException> {
            library.openShell(server.connect(), server.request(stranger.publicKey), asks, Output())
        }
        assertEquals(SshProblem.LoginRefused, refused.problem)
        assertEquals("The private key stays where it is", listOf("trust"), asks.seen)
    }

    @Test
    fun `passes on when the user gives up`() {
        LocalSshServer(folder.root).use { server ->
            val asks = object : Asks() {
                override fun trusts(key: ByteArray): Boolean = throw GaveUp()
            }
            val socket = server.connect()
            assertFails<GaveUp> { library.openShell(socket, server.request(), asks, Output()) }
            assertTrue(socket.isClosed)
        }
    }

    @Test
    fun `tells an ended shell from a lost connection`() = LocalSshServer(folder.root).use { server ->
        val pair = library.createKey(SshKeyKind.Ed25519)
        server.letIn(publicKeyLine(pair.publicKey, ""))
        fun open(output: Output, socket: Socket = server.connect()) =
            library.openShell(socket, server.request(pair.publicKey), Asks(pair.privateKey), output)
                .also { output.await("ready") }

        val killed = open(Output())
        killed.say("die")
        assertEquals(ShellEnd.Exited(null, "TERM"), killed.awaitEnd())

        val socket = server.connect()
        val cut = open(Output(), socket)
        thread {
            Thread.sleep(200)
            socket.close()
        }
        assertEquals(ShellEnd.Broken, cut.awaitEnd())

        val output = Output()
        val busy = open(output)
        busy.say("lots")
        val all = output.await("done\r\n")
        assertEquals(20_000, all.lines().count { it.startsWith("line ") })
        busy.close()
        // Closing it here is not the server's doing. It may still get to say that it hangs up its shell.
        assertTrue(busy.awaitEnd() in listOf(ShellEnd.Exited(null, null), ShellEnd.Exited(null, "HUP")))
    }

    @Test
    fun `notices what is not an SSH server, or knows no common encryption`() {
        LocalSshServer(folder.root, "Ciphers aes128-cbc", "KexAlgorithms diffie-hellman-group14-sha1").use { server ->
            val pair = library.createKey(SshKeyKind.Ed25519)
            server.letIn(publicKeyLine(pair.publicKey, ""))
            val refused = assertFails<SshException> {
                library.openShell(server.connect(), server.request(pair.publicKey), Asks(pair.privateKey), Output())
            }
            assertEquals(SshProblem.NoCommonEncryption, refused.problem)

            val request = server.request(pair.publicKey, outdated = true)
            val shell = library.openShell(server.connect(), request, Asks(pair.privateKey), Output())
            assertEquals("diffie-hellman-group14-sha1", shell.details.keyExchange)
            assertEquals("aes128-cbc", shell.details.cipher)
            assertEquals("hmac-sha2-256-etm@openssh.com", shell.details.mac)
            shell.close()
        }
        val answers = LinkedBlockingQueue(listOf("HTTP/1.1 400 Bad Request\r\n\r\n", ""))
        ServerSocket(0, 2, InetAddress.getLoopbackAddress()).use { listener ->
            thread {
                while (answers.isNotEmpty()) {
                    listener.accept().use { it.getOutputStream().write(answers.poll()!!.toByteArray()) }
                }
            }
            repeat(2) {
                val request = ShellRequest("127.0.0.1", listener.localPort, "me", 80, 24, "xterm")
                val refused = assertFails<SshException> {
                    library.openShell(Socket("127.0.0.1", listener.localPort), request, Asks(), Output())
                }
                assertEquals(SshProblem.NotSsh, refused.problem)
            }
        }
    }

    @Test
    fun `reads the usual files with private keys`() = LocalSshServer(folder.root).use { server ->
        val locked = arrayOf("-N", "secret words")
        val files = listOf(
            server.makeKey("a", "ed25519"),
            server.makeKey("b", "rsa", "-b", "2048"),
            server.makeKey("c", "ecdsa", "-b", "384"),
            server.makeKey("d", "rsa", "-b", "2048", "-m", "PEM"),
            server.makeKey("e", "ecdsa", "-m", "PEM"),
            server.makeKey("f", "rsa", "-m", "PKCS8"),
            server.makeKey("g", "ed25519", *locked),
            server.makeKey("h", "rsa", "-m", "PEM", *locked),
            server.makeKey("i", "rsa", "-m", "PKCS8", *locked),
        )
        for (file in files) {
            val name = file.name
            val bytes = file.readBytes()
            if (name >= "g") {
                assertEquals(name, SshKeyException.Problem.NeedsPassphrase, keyProblem(bytes))
                assertEquals(name, SshKeyException.Problem.WrongPassphrase, keyProblem(bytes, "wrong"))
            }
            val pair = library.readKey(bytes, "secret words".toByteArray())
            assertEquals(name, server.fingerprint(file), fingerprintOf(pair.publicKey))
            // What is kept is not locked, and opens the server as the original does.
            val kept = library.readKey(pair.privateKey)
            assertArrayEquals(name, pair.publicKey, kept.publicKey)
            server.letIn(publicKeyLine(pair.publicKey, name))
            library.openShell(server.connect(), server.request(pair.publicKey), Asks(pair.privateKey), Output()).close()
            assertEquals(name, SshKeyException.Problem.PublicKey, keyProblem(File("$file.pub").readBytes()))
        }
    }

    @Test
    fun `refuses what is not a private key`() {
        val pair = library.createKey(SshKeyKind.Ed25519)
        val file = pair.privateKey.toString(Charsets.US_ASCII)
        for (text in listOf("", "hello", "-----BEGIN", "-----BEGIN RSA PRIVATE KEY-----\nAAAA\n", file.take(150))) {
            assertEquals(text, SshKeyException.Problem.NotAKey, keyProblem(text.toByteArray()))
        }
        assertEquals(SshKeyException.Problem.NotAKey, keyProblem(ByteArray(100_000) { '-'.code.toByte() }))
        val hungry = "PuTTY-User-Key-File-3: ssh-ed25519\nEncryption: aes256-cbc\nArgon2-Memory: 99999999\n"
        assertEquals(SshKeyException.Problem.NotAKey, keyProblem(hungry.toByteArray()))
        // Broken in every place, one at a time: never a crash.
        val bytes = file.toByteArray()
        for (at in bytes.indices step 3) {
            val broken = bytes.clone().also { it[at] = 'z'.code.toByte() }
            try {
                library.readKey(broken)
            } catch (_: SshKeyException) {
                // As it should be.
            }
        }
    }

    private fun keyProblem(file: ByteArray, passphrase: String? = null): SshKeyException.Problem =
        assertFails<SshKeyException> { library.readKey(file, passphrase?.toByteArray()) }.problem

    private inline fun <reified T : Throwable> assertFails(block: () -> Unit): T {
        try {
            block()
        } catch (error: Throwable) {
            if (error is T) return error
            throw error
        }
        fail("Expected ${T::class.simpleName}")
        throw IOException()
    }

    @Test
    fun `knows a question for the password when it sees one`() {
        val usual = listOf("Password:", "password", "(me@nas) Password: ", "me@nas's password:", "Password for me@nas:")
        for (text in usual) assertTrue(text, isPasswordPrompt(text))
        for (text in listOf("New password:", "Verification code:", "Retype password:", "One-time password:", "")) {
            assertFalse(text, isPasswordPrompt(text))
        }
    }
}
