package com.danyt.meerkat.core.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortScanSessionTest {

    private fun ip(text: String) = Ipv4.parse(text)!!

    /** Ports 22 and 443 are open, ports below 100 are closed, everything else is silent. */
    private val prober = object : Prober {
        override fun ping(address: Ipv4, timeoutMillis: Int): Long? = null

        override fun tcp(address: Ipv4, port: Int, timeoutMillis: Int): PortResult {
            val state = when {
                port == 22 || port == 443 -> PortState.Open
                port < 100 -> PortState.Closed
                else -> PortState.Filtered
            }
            return PortResult(port, Protocol.Tcp, state)
        }

        override fun udp(address: Ipv4, port: Int, timeoutMillis: Int) =
            PortResult(port, Protocol.Udp, PortState.OpenOrFiltered)
    }

    @Test
    fun `a scan started from another screen does not take away the one that is shown`() {
        val open = listOf(PortResult(22, Protocol.Tcp, PortState.Open))
        val running = PortScanState(ip("10.0.0.5"), status = ScanStatus.Running, total = 9, startedAt = 1)
        val finished = running.copy(status = ScanStatus.Finished, open = open, closed = 8)
        val other = PortScanState(ip("10.0.0.9"), status = ScanStatus.Running, total = 9, startedAt = 2)
        // The same scan goes on, and before the first one there is nothing to keep.
        assertEquals(finished, running.followedBy(finished))
        assertEquals(running, PortScanState().followedBy(running))
        assertEquals(finished, finished.followedBy(other))
        // There is one at a time, so the other one has ended this one.
        assertEquals(running.copy(status = ScanStatus.Cancelled), running.followedBy(other))
        assertEquals(finished, finished.followedBy(other.copy(status = ScanStatus.Finished)))
    }

    @Test
    fun `counts every port and lists the open ones in order`() = runBlocking {
        val job = Job()
        val session = PortScanSession(PortScanner(prober), CoroutineScope(Dispatchers.Default + job))
        try {
            session.start(ip("10.0.0.5"), listOf(443, 8080, 22, 80, 21, 9000), Protocol.Tcp)
            val state = withTimeout(5_000) { session.state.first { it.status == ScanStatus.Finished } }

            assertEquals(ip("10.0.0.5"), state.host)
            assertEquals(listOf(22, 443), state.open.map { it.port })
            assertEquals(2, state.closed)
            assertEquals(2, state.silent)
            assertEquals(6, state.scanned)
            assertEquals(6, state.total)

            session.clear()
            assertEquals(PortScanState(), session.state.value)
            // Another screen that shows it keeps it.
            assertEquals(state, state.followedBy(session.state.value))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `names common services per protocol`() {
        assertEquals("SSH", serviceName(22, Protocol.Tcp))
        assertEquals("NTP", serviceName(123, Protocol.Udp))
        assertNull(serviceName(123, Protocol.Tcp))
        assertNull(serviceName(40000, Protocol.Tcp))
    }

    @Test
    fun `the common ports are sorted and include the usual ones`() {
        val tcp = commonPorts(Protocol.Tcp)
        assertEquals(tcp.sorted(), tcp)
        assertTrue(tcp.containsAll(listOf(22, 80, 443, 445, 3389)))
        assertTrue(commonPorts(Protocol.Udp).containsAll(listOf(53, 123, 5353)))
    }

    @Test
    fun `knows which ranges reach into local address space`() {
        fun range(first: String, last: String) = IpRange(ip(first), ip(last))
        assertTrue(range("192.168.1.1", "192.168.1.254").touchesLocalNetwork())
        assertTrue(range("10.0.0.1", "10.0.0.1").touchesLocalNetwork())
        assertTrue(range("172.31.255.255", "172.32.0.5").touchesLocalNetwork())
        assertTrue(range("9.255.255.0", "11.0.0.1").touchesLocalNetwork())
        assertFalse(range("8.8.8.8", "8.8.8.8").touchesLocalNetwork())
        assertFalse(range("172.32.0.0", "172.32.0.9").touchesLocalNetwork())
    }
}
