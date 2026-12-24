package com.danyt.meerkat.core.net

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetcatTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private var now = 0L

    // The log.

    @Test
    fun `pieces of a stream that arrive together become one entry`() {
        val log = NetcatLog { now }
        log.received("Hel".toByteArray(), 3, "a", stream = true)
        now = 50
        log.received("lo xx".toByteArray(), 3, "a", stream = true)
        now = 500
        log.received("later".toByteArray(), 5, "a", stream = true)
        log.received("other".toByteArray(), 5, "b", stream = true)
        assertEquals(listOf("Hello ", "later", "other"), log.texts())
        assertEquals(16L, log.record().received)
        // Packets stay apart, and so do two pieces with something sent between them.
        log.received("p1".toByteArray(), 2, "b", stream = false)
        log.sent("mine".toByteArray(), "b")
        log.received("p2".toByteArray(), 2, "b", stream = true)
        assertEquals(listOf("p1", "mine", "p2"), log.texts().takeLast(3))
        assertEquals(4L, log.record().sent)
    }

    @Test
    fun `long runs are split without cutting characters`() {
        val log = NetcatLog { now }
        val text = "é".repeat(5_000)
        // An odd start, so the limit falls inside a character.
        val bytes = ("x$text").toByteArray()
        log.received(bytes, bytes.size, "a", stream = true)
        val entries = log.record().entries.filterIsInstance<NetcatData>()
        assertTrue(entries.size > 1)
        assertTrue(entries.all { it.bytes.size <= NetcatLog.MAX_ENTRY_BYTES })
        assertTrue(entries.none { "�" in it.bytes.decodeToString() })
        assertEquals("x$text", entries.joinToString("") { it.bytes.decodeToString() })
    }

    @Test
    fun `an endless stream keeps the newest data and exact counts`() {
        val log = NetcatLog { now }
        val chunk = ByteArray(16 * 1024) { 'z'.code.toByte() }
        repeat(500) { log.received(chunk, chunk.size, "a", stream = true) }
        val record = log.record()
        assertTrue(record.shortened)
        assertEquals(500L * chunk.size, record.received)
        assertTrue(record.entries.filterIsInstance<NetcatData>().sumOf { it.bytes.size } <= NetcatLog.MAX_BYTES)
        repeat(2_000) { log.note(NetcatEvent.Left) }
        assertEquals(NetcatLog.MAX_ENTRIES, log.record().entries.size)
    }

    // Connecting.

    @Test
    fun `TCP sends, receives, and closes in two halves`() = session { log, session ->
        val server = server()
        val job = launch(Dispatchers.IO) { session.connect(Protocol.Tcp, listOf(loopback), server.localPort) }
        val other = server.visitor()
        until { session.status.value.canSend }
        assertTrue(session.send("ping\n".toByteArray()))
        assertEquals("ping", other.getInputStream().bufferedReader().readLine())
        session.finishSending()
        assertEquals(-1, other.getInputStream().read())
        assertFalse(session.status.value.canSend)
        // The other side can still answer.
        other.getOutputStream().write("pong".toByteArray())
        other.close()
        withTimeout(5_000) { job.join() }
        assertEquals(listOf("ping\n", "pong"), log.texts())
        assertEquals(
            listOf(NetcatEvent.Connected, NetcatEvent.WeFinished, NetcatEvent.TheyFinished),
            log.events(),
        )
        server.close()
    }

    @Test
    fun `this side can go on after the other one finished`() = session { _, session ->
        val server = server()
        val job = launch(Dispatchers.IO) { session.connect(Protocol.Tcp, listOf(loopback), server.localPort) }
        val other = server.visitor()
        other.shutdownOutput()
        until { session.status.value.theyFinished }
        assertTrue(job.isActive)
        assertTrue(session.send("still here".toByteArray()))
        assertEquals("still here", String(ByteArray(10).also { other.getInputStream().read(it) }))
        session.finishSending()
        withTimeout(5_000) { job.join() }
        server.close()
    }

    @Test
    fun `a refused connection fails, and a cancel closes at once`() = session { _, session ->
        val free = ServerSocket(0, 1, loopback).use { it.localPort }
        val error = runCatching { session.connect(Protocol.Tcp, listOf(loopback), free) }.exceptionOrNull()
        assertEquals(ConnectProblem.Refused, connectProblem(error as IOException))
        val server = server()
        val second = NetcatSession(NetcatLog())
        val job = launch(Dispatchers.IO) { second.connect(Protocol.Tcp, listOf(loopback), server.localPort) }
        val other = server.visitor()
        withTimeout(3_000) { job.cancelAndJoin() }
        assertEquals(-1, other.getInputStream().read())
        server.close()
    }

    @Test
    fun `UDP exchanges packets, empty ones too`() = session { log, session ->
        val server = DatagramSocket(0, loopback).apply { soTimeout = PATIENCE }
        val job = launch(Dispatchers.IO) { session.connect(Protocol.Udp, listOf(loopback), server.localPort) }
        until { session.status.value.canSend }
        session.send("one".toByteArray())
        val packet = DatagramPacket(ByteArray(100), 100)
        server.receive(packet)
        assertEquals("one", String(packet.data, 0, packet.length))
        // Only received here: the desktop Java that runs these tests never sends an empty packet. Android does.
        server.send(DatagramPacket(ByteArray(0), 0, packet.socketAddress))
        server.send(DatagramPacket("a".toByteArray(), 1, packet.socketAddress))
        server.send(DatagramPacket("b".toByteArray(), 1, packet.socketAddress))
        until { log.texts().size == 4 }
        assertEquals(listOf("one", "", "a", "b"), log.texts())
        withTimeout(3_000) { job.cancelAndJoin() }
        server.close()
    }

    @Test
    fun `answers to a broadcast come in from every address`() = session { log, session ->
        val listener = DatagramSocket(0, loopback).apply { soTimeout = PATIENCE }
        val job = launch(Dispatchers.IO) {
            session.connect(Protocol.Udp, listOf(loopback), listener.localPort, group = true)
        }
        until { session.status.value.canSend }
        session.send("who is there".toByteArray())
        val packet = DatagramPacket(ByteArray(100), 100)
        listener.receive(packet)
        // A device answers from an address of its own, not from the one the question went to.
        val device = DatagramSocket(0, loopback)
        device.send(DatagramPacket("me".toByteArray(), 2, packet.socketAddress))
        until { "me" in log.texts() }
        assertEquals("127.0.0.1:${device.localPort}", log.record().entries.last().peer)
        job.cancelAndJoin()
        listener.close()
        device.close()
    }

    @Test
    fun `an answer never stands before what it answers`() = session { log, session ->
        val server = ServerSocket(0, 1, loopback).apply { soTimeout = PATIENCE }
        val job = launch(Dispatchers.IO) { session.connect(Protocol.Tcp, listOf(loopback), server.localPort) }
        val echo = thread {
            server.accept().use { socket ->
                socket.tcpNoDelay = true
                while (true) {
                    val byte = socket.getInputStream().read()
                    if (byte < 0) break
                    socket.getOutputStream().write(byte)
                }
            }
        }
        until { session.status.value.canSend }
        repeat(100) { session.send(byteArrayOf(it.toByte())) }
        until { log.record().received == 100L }
        var sent = 0
        var received = 0
        for (entry in log.record().entries.filterIsInstance<NetcatData>()) {
            if (entry.sent) sent += entry.bytes.size else received += entry.bytes.size
            assertTrue(received <= sent)
        }
        job.cancelAndJoin()
        echo.join(3_000)
        server.close()
    }

    @Test
    fun `what could not be sent is taken back`() {
        val log = NetcatLog()
        log.sent("one".toByteArray(), "a:1")
        val id = log.sent("lost".toByteArray(), "a:1")
        log.received("answer".toByteArray(), 6, "a:1", stream = true)
        log.notSent(id, "a:1")
        val record = log.record()
        assertEquals(listOf("one", "answer"), record.entries.filterIsInstance<NetcatData>().map { String(it.bytes) })
        assertEquals(NetcatEvent.NotSent, (record.entries.last() as NetcatNote).event)
        assertEquals(3L, record.sent)
    }

    // Listening.

    @Test
    fun `listening serves one device at a time and then the next`() = session { log, session ->
        val port = ServerSocket(0).use { it.localPort }
        val job = launch(Dispatchers.IO) { session.listen(Protocol.Tcp, port, everyone) }
        until { session.status.value.phase == NetcatStatus.Phase.Waiting }
        val first = Socket(loopback, port).apply { soTimeout = PATIENCE }
        until { session.status.value.canSend }
        // While it is here, others are turned away instead of being left hanging.
        val second = Socket(loopback, port).apply { soTimeout = PATIENCE }
        assertEquals(-1, second.getInputStream().read())
        session.send("hi".toByteArray())
        assertEquals("hi", String(ByteArray(2).also { first.getInputStream().read(it) }))
        // One that has nothing more to say makes room for the next.
        first.close()
        until { session.status.value.theyFinished }
        val third = Socket(loopback, port).apply { soTimeout = PATIENCE }
        third.getOutputStream().write("third".toByteArray())
        until { "third" in log.texts() }
        assertEquals(
            listOf(
                NetcatEvent.Listening, NetcatEvent.Joined, NetcatEvent.Busy, NetcatEvent.TheyFinished,
                NetcatEvent.Left, NetcatEvent.Joined,
            ),
            log.events(),
        )
        // Stopping lets go of the visitor and the port.
        withTimeout(3_000) { job.cancelAndJoin() }
        assertEquals(-1, third.getInputStream().read())
        ServerSocket(port).close()
    }

    @Test
    fun `a visitor that finished sending still gets an answer`() = session { log, session ->
        val port = ServerSocket(0).use { it.localPort }
        val job = launch(Dispatchers.IO) { session.listen(Protocol.Tcp, port, everyone) }
        until { session.status.value.phase == NetcatStatus.Phase.Waiting }
        // As "echo question | nc -N" does.
        val visitor = Socket(loopback, port).apply { soTimeout = PATIENCE }
        visitor.getOutputStream().write("question".toByteArray())
        visitor.shutdownOutput()
        until { session.status.value.theyFinished }
        assertTrue(session.send("answer".toByteArray()))
        assertEquals("answer", String(ByteArray(6).also { visitor.getInputStream().read(it) }))
        // Sent home by hand, the port waits for the next one.
        session.letGo()
        assertEquals(-1, visitor.getInputStream().read())
        until { session.status.value.phase == NetcatStatus.Phase.Waiting }
        assertEquals(NetcatEvent.Left, log.events().last())
        assertFalse(NetcatEvent.Lost in log.events())
        assertTrue(job.isActive)
        job.cancelAndJoin()
    }

    @Test
    fun `a device sent home the moment it comes does not block the port`() = session { _, session ->
        val port = ServerSocket(0).use { it.localPort }
        val job = launch(Dispatchers.IO) { session.listen(Protocol.Tcp, port, everyone) }
        until { session.status.value.phase == NetcatStatus.Phase.Waiting }
        val sending = launch(Dispatchers.IO) { while (isActive) session.letGo() }
        repeat(300) {
            // The end of the connection, or a reset.
            Socket(loopback, port).apply { soTimeout = PATIENCE }.use { runCatching { it.getInputStream().read() } }
        }
        sending.cancelAndJoin()
        // Some of them were gone before they had begun. The next one is still let in.
        Socket(loopback, port).use { until { session.status.value.canSend } }
        job.cancelAndJoin()
    }

    @Test
    fun `stopping while a device is connected is not a broken connection`() = session { log, session ->
        val port = ServerSocket(0).use { it.localPort }
        val job = launch(Dispatchers.IO) { session.listen(Protocol.Tcp, port, everyone) }
        until { session.status.value.phase == NetcatStatus.Phase.Waiting }
        val visitor = Socket(loopback, port).apply { soTimeout = PATIENCE }
        until { session.status.value.canSend }
        withTimeout(3_000) { job.cancelAndJoin() }
        assertEquals(-1, visitor.getInputStream().read())
        assertFalse(NetcatEvent.Lost in log.events())
    }

    @Test
    fun `devices that are not local are turned away, and noted once`() = session { log, session ->
        val port = ServerSocket(0).use { it.localPort }
        val job = launch(Dispatchers.IO) { session.listen(Protocol.Tcp, port) { _, _ -> false } }
        until { session.status.value.phase == NetcatStatus.Phase.Waiting }
        repeat(3) { assertEquals(-1, Socket(loopback, port).getInputStream().read()) }
        assertEquals(listOf(NetcatEvent.Listening, NetcatEvent.NotLocal), log.events())
        job.cancelAndJoin()
    }

    @Test
    fun `UDP listening answers the first sender until another is picked`() = session { log, session ->
        val port = DatagramSocket(0).use { it.localPort }
        val job = launch(Dispatchers.IO) { session.listen(Protocol.Udp, port, everyone) }
        until { session.status.value.phase == NetcatStatus.Phase.Waiting }
        val a = DatagramSocket(0, loopback).apply { soTimeout = PATIENCE }
        val b = DatagramSocket(0, loopback).apply { soTimeout = PATIENCE }
        a.send(DatagramPacket("from a".toByteArray(), 6, loopback, port))
        until { session.status.value.canSend }
        b.send(DatagramPacket("from b".toByteArray(), 6, loopback, port))
        until { session.status.value.peers.size == 2 }
        val packet = DatagramPacket(ByteArray(10), 10)
        session.send("to a".toByteArray())
        a.receive(packet)
        assertEquals("to a", String(packet.data, 0, packet.length))
        session.answer("127.0.0.1:${b.localPort}")
        session.send("to b".toByteArray())
        packet.length = 10
        b.receive(packet)
        assertEquals("to b", String(packet.data, 0, packet.length))
        assertEquals(listOf("from a", "from b", "to a", "to b"), log.texts())
        withTimeout(3_000) { job.cancelAndJoin() }
        a.close()
        b.close()
    }

    @Test
    fun `a port in use fails`() = session { _, session ->
        ServerSocket(0).use { taken ->
            val error = runCatching { session.listen(Protocol.Tcp, taken.localPort, everyone) }.exceptionOrNull()
            assertTrue(error is IOException)
        }
    }

    // Helpers.

    private fun session(block: suspend CoroutineScope.(NetcatLog, NetcatSession) -> Unit) {
        runBlocking {
            val log = NetcatLog()
            withTimeout(20_000) { block(log, NetcatSession(log)) }
            coroutineContext[Job]?.children?.forEach { it.cancel() }
        }
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(10) }

    private fun NetcatLog.texts() = record().entries.filterIsInstance<NetcatData>().map { it.bytes.decodeToString() }

    /** A server on a free port whose calls give up instead of hanging the test. */
    private fun server() = ServerSocket(0, 1, loopback).apply { soTimeout = PATIENCE }

    private fun ServerSocket.visitor() = accept().apply { soTimeout = PATIENCE }

    private fun NetcatLog.events() = record().entries.filterIsInstance<NetcatNote>().map { it.event }

    private val everyone: (InetAddress, InetAddress?) -> Boolean = { _, _ -> true }

    private companion object {
        const val PATIENCE = 5_000
    }
}
