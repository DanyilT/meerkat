package com.danyt.meerkat.core.speed

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InternetSpeedTestTest {

    @Test
    fun aSlowUplinkStillMeasuresAboveZero() = runBlocking {
        // A stand-in for the speed test server whose upload side reads slowly, like a mobile uplink behind large
        // send buffers: about 2 MB per second over all connections.
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/__down") { exchange ->
            val bytes = exchange.requestURI.query?.substringAfter("bytes=")?.toIntOrNull() ?: 0
            exchange.sendResponseHeaders(200, if (bytes == 0) -1 else bytes.toLong())
            exchange.responseBody.use { out ->
                val chunk = ByteArray(64 * 1024)
                var left = bytes
                while (left > 0) {
                    val size = minOf(left, chunk.size)
                    out.write(chunk, 0, size)
                    left -= size
                }
            }
        }
        server.createContext("/__up") { exchange ->
            val buffer = ByteArray(16 * 1024)
            exchange.requestBody.use { input ->
                while (input.read(buffer) >= 0) Thread.sleep(25)
            }
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.executor = java.util.concurrent.Executors.newFixedThreadPool(8)
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val steps = InternetSpeedTest(base, durationMillis = 3_000, warmupMillis = 500).run().toList()
            val last = steps.last()
            assertEquals(SpeedPhase.Done, last.phase)
            assertNotNull(last.download)
            val upload = last.upload ?: 0.0
            assertTrue("upload was $upload", upload > 0.5)
        } finally {
            server.stop(0)
        }
    }
}
