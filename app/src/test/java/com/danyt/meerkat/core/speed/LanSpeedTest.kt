package com.danyt.meerkat.core.speed

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSpeedTest {

    @Test
    fun aTestRunsBetweenServerAndClient() = runBlocking {
        val port = 50_517
        // Loopback stands in for the local network here.
        val server = LanSpeedServer(port = port, durationMillis = 600, accepts = { _, _ -> true })
        val tested = launch { server.serve().filterIsInstance<LanServerEvent.Tested>().first() }
        // Give the server a moment to start listening.
        kotlinx.coroutines.delay(300)
        val steps = withTimeout(20_000) {
            LanSpeedClient(port = port, durationMillis = 600).test(InetAddress.getLoopbackAddress()).toList()
        }
        val last = steps.last()
        assertEquals(SpeedPhase.Done, last.phase)
        assertNotNull(last.latency)
        assertTrue((last.download ?: 0.0) > 0.0)
        assertTrue((last.upload ?: 0.0) > 0.0)
        assertTrue(last.bytes > 0)
        tested.join()
    }

    @Test
    fun aStrangerIsTurnedAway() = runBlocking {
        val port = 50_518
        val server = LanSpeedServer(port = port, durationMillis = 300, accepts = { _, _ -> false })
        val job = launch { server.serve().collect {} }
        kotlinx.coroutines.delay(300)
        val failed = runCatching {
            withTimeout(10_000) {
                LanSpeedClient(port = port, durationMillis = 300).test(InetAddress.getLoopbackAddress()).toList()
            }
        }
        assertTrue(failed.isFailure || failed.getOrNull()?.lastOrNull()?.phase != SpeedPhase.Done)
        job.cancel()
    }

    @Test
    fun stoppingLetsGoOfABlockedTest() = runBlocking {
        val server = LanSpeedServer(port = 0, durationMillis = 60_000, accepts = { _, _ -> true })
        val listening = CompletableDeferred<Int>()
        val job = launch(Dispatchers.IO) {
            server.serve().collect { if (it is LanServerEvent.Listening) listening.complete(it.port) }
        }
        val port = withTimeout(5_000) { listening.await() }
        // A client that asks for data and never reads it: the server's writes soon block.
        Socket("127.0.0.1", port).use { client ->
            client.getOutputStream().write("MEERKAT-SPEED 1 DOWN\n".toByteArray())
            client.getOutputStream().flush()
            kotlinx.coroutines.delay(500)
            // Stop must end the test at once rather than wait for the write.
            withTimeout(3_000) { job.cancelAndJoin() }
        }
        // And the port is free again.
        ServerSocket(port).close()
    }
}

