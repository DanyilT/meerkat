package com.danyt.meerkat.core.net

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanScanSessionTest {

    private fun ip(text: String) = Ipv4.parse(text)!!

    /** Hosts whose last number is even answer ping. */
    private val prober = object : Prober {
        override fun ping(address: Ipv4, timeoutMillis: Int): Long? = if (address.bits % 2u == 0u) 1 else null

        override fun tcp(address: Ipv4, port: Int, timeoutMillis: Int) =
            PortResult(port, Protocol.Tcp, PortState.Filtered)

        override fun udp(address: Ipv4, port: Int, timeoutMillis: Int) =
            PortResult(port, Protocol.Udp, PortState.OpenOrFiltered)
    }

    private fun withSession(block: suspend (LanScanSession) -> Unit) = runBlocking {
        val job = Job()
        val scanner = LanScanner(prober, NameResolver { _, _, _ -> HostIdentity() })
        try {
            block(LanScanSession(scanner, CoroutineScope(Dispatchers.Default + job)))
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun LanScanSession.awaitFinished() =
        withTimeout(5_000) { state.first { it.status == ScanStatus.Finished } }

    @Test
    fun `starts idle with no target`() = withSession { session ->
        assertEquals(ScanStatus.Idle, session.state.value.status)
        assertNull(session.state.value.target)
    }

    @Test
    fun `collects devices sorted by address and finishes`() = withSession { session ->
        session.start("10.0.0.1-12", IpRange(ip("10.0.0.1"), ip("10.0.0.12")), ScanConfig(tcpPorts = emptyList()))

        val state = session.awaitFinished()

        assertEquals("10.0.0.1-12", state.target)
        assertEquals(12, state.scanned)
        assertEquals(12, state.total)
        val expected = listOf("10.0.0.2", "10.0.0.4", "10.0.0.6", "10.0.0.8", "10.0.0.10", "10.0.0.12")
        assertEquals(expected, state.devices.map { it.address.toString() })
    }

    @Test
    fun `a new scan replaces the results of the last one`() = withSession { session ->
        val config = ScanConfig(tcpPorts = emptyList())
        session.start("first", IpRange(ip("10.0.0.1"), ip("10.0.0.8")), config)
        session.awaitFinished()

        session.start("second", IpRange(ip("10.0.1.2"), ip("10.0.1.2")), config)
        val state = session.awaitFinished()

        assertEquals("second", state.target)
        assertEquals(listOf("10.0.1.2"), state.devices.map { it.address.toString() })
    }

    @Test
    fun `cancelling keeps the status and does nothing when idle`() = withSession { session ->
        session.cancel()
        assertEquals(ScanStatus.Idle, session.state.value.status)

        session.start("done", IpRange(ip("10.0.0.2"), ip("10.0.0.2")), ScanConfig(tcpPorts = emptyList()))
        session.awaitFinished()
        session.cancel()
        assertEquals(ScanStatus.Finished, session.state.value.status)
    }

    @Test
    fun `clearing forgets the results`() = withSession { session ->
        session.start("done", IpRange(ip("10.0.0.1"), ip("10.0.0.8")), ScanConfig(tcpPorts = emptyList()))
        session.awaitFinished()
        session.clear()
        assertEquals(LanScanState(), session.state.value)
        // Also when there is nothing to forget.
        session.clear()
        assertEquals(LanScanState(), session.state.value)
    }

    @Test
    fun `clearing stops a scan that still runs`() = runBlocking {
        val asked = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        // Answers late, when nobody waits for it any more.
        val slow = object : Prober by prober {
            override fun forScan(): Prober = this

            override fun ping(address: Ipv4, timeoutMillis: Int): Long? {
                asked.countDown()
                goOn.await(5, TimeUnit.SECONDS)
                return 1
            }
        }
        val job = Job()
        val scanner = LanScanner(slow, NameResolver { _, _, _ -> HostIdentity() })
        try {
            val session = LanScanSession(scanner, CoroutineScope(Dispatchers.Default + job))
            session.start("slow", IpRange(ip("10.0.0.1"), ip("10.0.0.8")), ScanConfig(tcpPorts = emptyList()))
            assertTrue(asked.await(5, TimeUnit.SECONDS))
            session.clear()
            goOn.countDown()
            // Everything the scan had started is over then.
            job.children.toList().joinAll()
            assertEquals(LanScanState(), session.state.value)
        } finally {
            goOn.countDown()
            job.cancelAndJoin()
        }
    }

    // ---- What is new since the last time ----

    /** Answers for the addresses in [hosts], which can change between two scans. */
    private class Network(var hosts: Set<String>) : Prober {
        override fun ping(address: Ipv4, timeoutMillis: Int): Long? = if (address.toString() in hosts) 1 else null

        override fun tcp(address: Ipv4, port: Int, timeoutMillis: Int) =
            PortResult(port, Protocol.Tcp, PortState.Filtered)

        override fun udp(address: Ipv4, port: Int, timeoutMillis: Int) =
            PortResult(port, Protocol.Udp, PortState.OpenOrFiltered)
    }

    private val range = IpRange(ip("10.0.0.1"), ip("10.0.0.9"))
    private val pingOnly = ScanConfig(tcpPorts = emptyList())

    /** The network this device is on, and the address it has there. */
    private var on: LocalSubnet? = null

    /**
     * Scans [network] as often as [block] asks for it, and gives it the addresses that were new. The results are
     * cleared in between, which has nothing to do with what counts as new.
     */
    private fun withNetwork(network: Network, block: suspend (suspend (ScanConfig) -> List<String>) -> Unit) =
        runBlocking {
            val job = Job()
            val scanner = LanScanner(network, NameResolver { _, _, _ -> HostIdentity() })
            var time = 0L
            val session = LanScanSession(scanner, CoroutineScope(Dispatchers.Default + job)) { ++time }
            try {
                block { config ->
                    session.start("10.0.0.1-9", range, config, network = on, own = listOfNotNull(on?.address))
                    val state = session.awaitFinished()
                    session.clear()
                    state.devices.filter(state::isNew).map { it.address.toString() }
                }
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun `the first scan has nothing to compare with`() = withNetwork(Network(setOf("10.0.0.1"))) { scan ->
        assertEquals(emptyList<String>(), scan(pingOnly))
    }

    @Test
    fun `a device that was never there before is new, once`() {
        val network = Network(setOf("10.0.0.1", "10.0.0.2"))
        withNetwork(network) { scan ->
            scan(pingOnly)
            network.hosts = setOf("10.0.0.1", "10.0.0.7")
            assertEquals(listOf("10.0.0.7"), scan(pingOnly))
            // One that had only been away for a scan is not new either.
            network.hosts = setOf("10.0.0.1", "10.0.0.2", "10.0.0.7")
            assertEquals(emptyList<String>(), scan(pingOnly))
        }
    }

    @Test
    fun `scans with other settings find others, and are not compared`() {
        val network = Network(setOf("10.0.0.1"))
        withNetwork(network) { scan ->
            scan(pingOnly)
            network.hosts = setOf("10.0.0.1", "10.0.0.7")
            assertEquals(emptyList<String>(), scan(pingOnly.copy(udpPorts = listOf(53))))
            assertEquals(listOf("10.0.0.7"), scan(pingOnly))
        }
    }

    @Test
    fun `a scan without a network is no measure for the next one`() {
        val network = Network(emptySet())
        withNetwork(network) { scan ->
            scan(pingOnly)
            network.hosts = setOf("10.0.0.1", "10.0.0.7")
            assertEquals(emptyList<String>(), scan(pingOnly))
        }
    }

    @Test
    fun `other networks with the same addresses are not compared`() {
        val network = Network(setOf("10.0.0.1"))
        val home = LocalSubnet(ip("10.0.0.5"), 24, gateway = ip("10.0.0.1"), signs = "10.0.0.1 home.lan")
        withNetwork(network) { scan ->
            on = home
            scan(pingOnly)
            on = home.copy(signs = "10.0.0.1 office.lan")
            network.hosts = setOf("10.0.0.1", "10.0.0.8")
            assertEquals(emptyList<String>(), scan(pingOnly))
            on = home.copy(gateway = ip("10.0.0.254"))
            assertEquals(emptyList<String>(), scan(pingOnly))
            on = home
            assertEquals(listOf("10.0.0.8"), scan(pingOnly))
        }
    }

    @Test
    fun `this device is not new, whichever address it has got`() {
        val network = Network(setOf("10.0.0.1", "10.0.0.5"))
        withNetwork(network) { scan ->
            on = LocalSubnet(ip("10.0.0.5"), 24)
            scan(pingOnly)
            on = LocalSubnet(ip("10.0.0.6"), 24)
            network.hosts = setOf("10.0.0.1", "10.0.0.6", "10.0.0.7")
            assertEquals(listOf("10.0.0.7"), scan(pingOnly))
        }
    }

    @Test
    fun `knows how it scanned`() = withSession { session ->
        val config = pingOnly.copy(timeoutMillis = 250)
        session.start("10.0.0.1", IpRange(ip("10.0.0.1"), ip("10.0.0.1")), config, mode = "Custom")
        assertEquals(config, session.awaitFinished().config)
    }

    @Test
    fun `keeps the network it was started on`() = withSession { session ->
        val network = LocalSubnet(ip("10.0.0.5"), prefixLength = 24)
        session.start("10.0.0.1", IpRange(ip("10.0.0.1"), ip("10.0.0.1")), pingOnly, network = network)
        assertEquals("10.0.0.0/24", session.awaitFinished().network)
    }
}
