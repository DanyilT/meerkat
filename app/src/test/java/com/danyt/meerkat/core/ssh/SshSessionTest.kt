package com.danyt.meerkat.core.ssh

import com.danyt.meerkat.core.net.NetworkChoice
import com.danyt.meerkat.core.storage.AesGcmSealer
import com.danyt.meerkat.core.storage.SecretStore
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal class SshSessionTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val owner = FakeOwnerSealer()
    private val sealKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val store by lazy {
        SshStore(
            file = File(folder.root, "ssh/book"),
            sealer = AesGcmSealer { sealKey },
            secrets = SecretStore(File(folder.root, "ssh/secrets"), owner, owner::renewKey),
        )
    }
    private val listener = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    private val jsch = JschLibrary()
    private val serverKey = jsch.createKey(SshKeyKind.Ed25519)
    private val host = SshHost("h", host = "Box.lan", port = listener.localPort, user = "me")

    @After
    fun close() {
        scope.cancel()
        listener.close()
    }

    private class Surroundings(var localAccess: Boolean = true, val screenLock: Boolean = true) : SshSurroundings {
        override val network = NetworkChoice.SystemDefault
        override fun hasScreenLock() = screenLock
        override suspend fun lookUp(host: String) =
            if (localAccess) listOf(InetAddress.getLoopbackAddress()) else null
    }

    /** A shell without a server: it is over when the test says so, or when its connection is closed. */
    private class FakeShell(private val socket: Socket, override val details: SshDetails) : SshShell {
        val sent = CopyOnWriteArrayList<String>()
        private val over = CountDownLatch(1)

        @Volatile
        var refusesSizes = false

        /** While it is closed the server does not read. */
        @Volatile
        var gate = CountDownLatch(0)

        @Volatile
        private var end: ShellEnd = ShellEnd.Broken

        @Volatile
        var closed = false

        fun finish(end: ShellEnd) {
            this.end = end
            over.countDown()
        }

        override fun send(bytes: ByteArray) {
            gate.await()
            if (over.count == 0L) throw IOException("closed")
            sent += bytes.toString(Charsets.UTF_8)
        }

        override fun resize(columns: Int, rows: Int) {
            sent += "[$columns x $rows]"
            if (refusesSizes) throw IOException("closed")
        }

        override fun awaitEnd(): ShellEnd {
            while (!over.await(5, TimeUnit.MILLISECONDS)) if (socket.isClosed) return ShellEnd.Broken
            return end
        }

        override fun close() {
            closed = true
            over.countDown()
        }
    }

    /** Logs in the way [login] says. The shell it opened last is in [shell]. */
    private inner class FakeLibrary(var login: (ShellRequest, ShellAsks) -> Unit = { _, _ -> }) : SshLibrary {
        @Volatile
        lateinit var shell: FakeShell

        @Volatile
        lateinit var output: ShellOutput
        val requests = CopyOnWriteArrayList<ShellRequest>()

        override fun openShell(
            socket: Socket,
            request: ShellRequest,
            asks: ShellAsks,
            output: ShellOutput,
        ): SshShell {
            requests += request
            this.output = output
            // As the real one does: what is not a runtime exception is taken for a refused login.
            try {
                login(request, asks)
            } catch (error: Exception) {
                if (error is RuntimeException || error is SshException) throw error
                throw SshException(SshProblem.LoginRefused)
            }
            val details = SshDetails("SSH-2.0-Test", "kex", "cipher", null, serverKey.publicKey)
            return FakeShell(socket, details).also { shell = it }
        }

        override fun createKey(kind: SshKeyKind) = jsch.createKey(kind)
        override fun readKey(file: ByteArray, passphrase: ByteArray?) = jsch.readKey(file, passphrase)
    }

    private fun session(library: SshLibrary, around: SshSurroundings = Surroundings(), host: SshHost = this.host) =
        SshSession("s", host, store, library, around, scope)

    private fun SshSession.await(what: String, condition: (SshState) -> Boolean): SshState = runBlocking {
        try {
            withTimeout(10_000) { state.first { condition(it) } }
        } catch (_: TimeoutCancellationException) {
            throw AssertionError("No $what, but ${state.value}")
        }
    }

    private inline fun <reified T : SshQuestion<*>> SshSession.asks(): T =
        await(T::class.simpleName!!) { it.question is T }.question as T

    private fun SshSession.ended() = await("end") { it.phase == SshPhase.Ended }
    private fun SshSession.connected() = await("connection") { it.phase == SshPhase.Connected }

    private fun eventually(what: String, condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            assertTrue(what, System.nanoTime() < until)
            Thread.sleep(5)
        }
    }

    @Test
    fun `asks about a new server once, and warns when it changes`() {
        var key = serverKey
        val library = FakeLibrary { _, asks ->
            if (!asks.trusts(key.publicKey)) throw SshException(SshProblem.NotTrusted)
        }
        val first = session(library).apply { connect() }
        val question = first.asks<SshQuestion.Server>()
        assertNull(question.before)
        assertEquals("box.lan", question.server.host)
        assertEquals(fingerprintOf(serverKey.publicKey), question.server.fingerprint)
        question.answer(true)
        first.connected()
        library.shell.finish(ShellEnd.Exited(0, null))
        assertEquals(ShellEnd.Exited(0, null), first.ended().end)

        first.connect()
        first.connected()
        // The server is asked for the key it is known by.
        assertEquals(listOf(false, true), library.requests.map { it.knownServerKey != null })
        first.disconnect()

        key = jsch.createKey(SshKeyKind.Ed25519)
        val again = session(library).apply { connect() }
        val changed = again.asks<SshQuestion.Server>()
        assertEquals(fingerprintOf(serverKey.publicKey), changed.before?.fingerprint)
        assertNotEquals(changed.before?.fingerprint, changed.server.fingerprint)
        changed.answer(false)
        assertEquals(SshProblem.NotTrusted, again.ended().problem)
        assertEquals(fingerprintOf(serverKey.publicKey), runBlocking { store.load() }.servers.single().fingerprint)
    }

    @Test
    fun `asks for a password until it is right, and then keeps it`() {
        runBlocking { store.saveHost(host) }
        val library = FakeLibrary { _, asks -> while (asks.password() != "right") Unit }
        val session = session(library).apply { connect() }
        val first = session.asks<SshQuestion.Password>()
        assertTrue(first.canSave)
        assertFalse(first.refused)
        first.answer(TypedPassword("wrong", save = true))
        session.await("second question") { (it.question as? SshQuestion.Password)?.refused == true }
        owner.locked = true
        session.asks<SshQuestion.Password>().answer(TypedPassword("right", save = true))
        session.connected()
        val confirm = session.asks<SshQuestion.Owner>()
        assertEquals(SshQuestion.Owner.Purpose.SavePassword, confirm.purpose)
        owner.locked = false
        confirm.answer(true)
        assertTrue(session.await("saved password") { it.host.hasPassword }.isActive)
        assertEquals("right", runBlocking { store.password(host) })
        session.disconnect()

        // The next time it only takes the owner.
        owner.locked = true
        session.connect()
        val unlock = session.asks<SshQuestion.Owner>()
        assertEquals(SshQuestion.Owner.Purpose.UsePassword, unlock.purpose)
        owner.locked = false
        unlock.answer(true)
        session.connected()
        session.disconnect()
    }

    @Test
    fun `a password for a host that is not stored cannot be kept`() {
        val library = FakeLibrary { _, asks -> asks.password() }
        assertFalse(session(library).apply { connect() }.asks<SshQuestion.Password>().canSave)
        runBlocking { store.saveHost(host) }
        val open = session(library, Surroundings(screenLock = false)).apply { connect() }
        assertFalse(open.asks<SshQuestion.Password>().canSave)
        open.asks<SshQuestion.Password>().answer(null)
        assertNull(open.ended().problem)
    }

    @Test
    fun `a session outlives its stored server, but not the saved password`() {
        runBlocking {
            store.saveHost(host)
            store.savePassword(host, "right")
        }
        val library = FakeLibrary { _, asks -> while (asks.password() != "right") Unit }
        val session = session(library, host = host.copy(hasPassword = true)).apply { connect() }
        session.connected()
        session.disconnect()
        runBlocking { store.deleteHost("h") }
        session.connect()
        val question = session.asks<SshQuestion.Password>()
        assertFalse(question.refused || question.canSave)
        question.answer(TypedPassword("right", save = false))
        session.connected()
        session.disconnect()
    }

    @Test
    fun `the private key is only fetched when the server wants it`() {
        val pair = jsch.createKey(SshKeyKind.Ed25519)
        val mine = host.copy(keyId = "k")
        runBlocking {
            store.saveKey(SshKey("k", "Phone", encodeKey(pair.publicKey), 1), pair.privateKey)
            store.saveHost(mine)
        }
        var handedOver: ByteArray? = null
        val library = FakeLibrary { _, asks -> handedOver = asks.privateKey() }
        val session = session(library, host = mine).apply { connect() }
        session.connected()
        assertTrue(pair.privateKey.contentEquals(handedOver))
        assertTrue(pair.publicKey.contentEquals(library.requests.single().publicKey))
        session.disconnect()

        owner.locked = true
        session.connect()
        val confirm = session.asks<SshQuestion.Owner>()
        assertEquals(SshQuestion.Owner.Purpose.UseKey, confirm.purpose)
        confirm.answer(false)
        assertNull("Not confirming is no error", session.ended().problem)

        // The server refused the key, and wants a password.
        library.login = { _, asks -> asks.password() }
        session.connect()
        assertTrue(session.asks<SshQuestion.Password>().keyRefused)
        session.disconnect()

        owner.loseKey()
        library.login = { _, asks -> asks.privateKey() }
        session.connect()
        assertEquals(SshProblem.SecretLost, session.ended().problem)
        assertTrue(runBlocking { store.load() }.keys.isEmpty())
    }

    @Test
    fun `asks for the permission before it connects to the local network`() {
        val around = Surroundings(localAccess = false)
        val session = session(FakeLibrary(), around).apply { connect() }
        session.asks<SshQuestion.LocalAccess>().answer(false)
        assertEquals(SshProblem.NoLocalAccess, session.ended().problem)
        session.connect()
        val question = session.asks<SshQuestion.LocalAccess>()
        around.localAccess = true
        question.answer(true)
        session.connected()
        session.disconnect()
    }

    @Test
    fun `stops at once, whatever it is waiting for`() {
        val left = CountDownLatch(1)
        val library = FakeLibrary { _, asks ->
            try {
                asks.answers("", "", listOf(ShellQuestion("Code:", visible = true)))
            } finally {
                left.countDown()
            }
        }
        val session = session(library).apply { connect() }
        val question = session.asks<SshQuestion.Fields>()
        session.disconnect()
        assertTrue("The library is still waiting", left.await(5, TimeUnit.SECONDS))
        val state = session.state.value
        assertEquals(SshPhase.Ended, state.phase)
        assertNull(state.question)
        assertNull(state.problem)
        question.answer(listOf("too late"))
        Thread.sleep(50)
        assertSame(state, session.state.value)
    }

    @Test
    fun `sends what is typed in order, and answers the terminal's own questions`() {
        val library = FakeLibrary { _, asks -> asks.banner("Welcome\nto Box") }
        val session = session(library).apply { connect() }
        val terminal = session.connected().terminal
        session.type("ls\r")
        session.resize(100, 30)
        session.type("ü")
        // "Where is the cursor?"
        val asked = "..\u001B[6n".toByteArray()
        library.output.receive(asked, 1, asked.size - 1)
        eventually("typed text") { library.shell.sent.size == 4 }
        assertEquals(listOf("ls\r", "ü", "\u001B[3;2R"), library.shell.sent.filterNot { it == "[100 x 30]" })
        assertEquals(listOf("Welcome", "to Box", "."), terminal.transcript().take(3))
        val shell = library.shell
        session.disconnect()
        eventually("closed shell") { shell.closed }
        assertNull(session.state.value.end)
    }

    @Test
    fun `the server learns of the last size, also while it takes no text`() {
        val library = FakeLibrary()
        val session = session(library).apply { connect() }
        session.connected()
        library.shell.gate = CountDownLatch(1)
        repeat(2_000) { session.type("x") }
        session.resize(100, 30)
        session.resize(50, 20)
        eventually("the size") { library.shell.sent.lastOrNull() == "[50 x 20]" }
        library.shell.gate.countDown()
        session.disconnect()
    }

    @Test
    fun `a size that cannot be sent does not end the session`() {
        val library = FakeLibrary()
        val session = session(library).apply { connect() }
        session.connected()
        library.shell.refusesSizes = true
        session.resize(100, 30)
        eventually("the size") { "[100 x 30]" in library.shell.sent }
        session.type("x")
        eventually("the text") { "x" in library.shell.sent }
        library.shell.finish(ShellEnd.Closed("Bye"))
        assertEquals(ShellEnd.Closed("Bye"), session.ended().end)
    }

    @Test
    fun `says that it may have been the code when the server starts over`() {
        val code = listOf(ShellQuestion("Verification code:", visible = true))
        val library = FakeLibrary { _, asks -> repeat(2) { asks.password(); asks.answers("", "", code) } }
        val session = session(library).apply { connect() }
        val first = session.asks<SshQuestion.Password>()
        assertFalse(first.refused || first.askedMore)
        first.answer(TypedPassword("p", save = false))
        session.asks<SshQuestion.Fields>().run {
            assertFalse(again)
            answer(listOf("1"))
        }
        val second = session.asks<SshQuestion.Password>()
        assertTrue(second.refused && second.askedMore)
        second.answer(TypedPassword("p", save = false))
        session.asks<SshQuestion.Fields>().run {
            assertTrue(again)
            answer(listOf("2"))
        }
        session.connected()
        session.disconnect()
    }

    @Test
    fun `the old text stays until there is a new connection`() {
        val library = FakeLibrary()
        val session = session(library).apply { connect() }
        val old = session.connected().terminal
        old.resize(50, 20)
        library.shell.finish(ShellEnd.Closed("Going down"))
        assertEquals(ShellEnd.Closed("Going down"), session.ended().end)

        library.login = { _, _ -> throw SshException(SshProblem.ClosedEarly, "Not now") }
        session.connect()
        val failed = session.ended()
        assertSame(old, failed.terminal)
        assertEquals(SshProblem.ClosedEarly to "Not now", failed.problem to failed.problemText)
        assertNull(failed.end)

        library.login = { _, _ -> throw IllegalStateException("A bug in the library") }
        session.connect()
        assertEquals(SshProblem.Failed, session.ended().problem)

        library.login = { _, _ -> }
        session.connect(host.copy(allowOutdated = true))
        val connected = session.connected()
        assertNotSame(old, connected.terminal)
        assertEquals(50 to 20, connected.terminal.size)
        assertNull(connected.problem)
        assertTrue(library.requests.last().allowOutdated)
        session.disconnect()
    }

    @Test
    fun `says when nothing listens there`() {
        listener.close()
        val session = session(FakeLibrary()).apply { connect() }
        assertEquals(SshProblem.Refused, session.ended().problem)
    }

    @Test
    fun `the list follows its sessions`(): Unit = runBlocking {
        var started = 0
        val library = FakeLibrary()
        val sessions = SshSessions({ session(library, host = it) }, onConnect = { started++ })
        assertTrue(sessions.states.first().isEmpty())
        val one = sessions.open(host)
        one.connected()
        val shown = sessions.states.first { list -> list.any { it.second.phase == SshPhase.Connected } }
        assertSame(one, shown.single().first)
        assertSame(one, sessions["s"])
        sessions.disconnectAll()
        assertFalse(sessions.states.first().single().second.isActive)
        sessions.connect(one)
        assertEquals(2, started)
        sessions.close(one)
        assertTrue(sessions.all.value.isEmpty())
        assertFalse(one.state.value.isActive)
    }

    @Test
    fun `with a real server, from the stored key to the end`() = LocalSshServer(folder.newFolder()).use { server ->
        val pair = jsch.createKey(SshKeyKind.Ed25519)
        val key = SshKey("k", "Phone", encodeKey(pair.publicKey), 1)
        server.letIn(key.line)
        val real = SshHost("r", host = "localhost", port = server.port, user = server.user, keyId = "k")
        runBlocking {
            store.saveKey(key, pair.privateKey)
            store.saveHost(real)
        }
        val session = session(jsch, host = real).apply { connect() }
        session.asks<SshQuestion.Server>().answer(true)
        val state = session.connected()
        eventually("a prompt") { state.terminal.transcript().any { it == "ready xterm-256color" } }
        session.resize(70, 21)
        session.type("size\r")
        eventually("the new size") { state.terminal.transcript().any { it == "21 70" } }
        session.type("hello\r")
        eventually("an answer") { state.terminal.transcript().any { it == "you said hello" } }
        session.type("exit 4\r")
        assertEquals(ShellEnd.Exited(4, null), session.ended().end)

        session.connect()
        session.connected()
        server.close()
        assertEquals(ShellEnd.Closed(null), session.ended().end)
    }
}
