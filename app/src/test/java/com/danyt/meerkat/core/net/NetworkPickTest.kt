package com.danyt.meerkat.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPickTest {
    private fun address(text: String) = parseNumericAddress(text)!!

    private fun network(
        name: String,
        kind: NetworkKind,
        inUse: Boolean,
        vararg own: Pair<String, Int>,
        dns: List<String> = emptyList(),
    ) = NetworkFacts(name, kind, inUse, own.map { AddressPrefix(address(it.first), it.second) }, dns.map(::address))

    private fun pick(
        address: String,
        vararg networks: NetworkFacts<String>,
        shared: List<AddressPrefix> = emptyList(),
    ) = pickNetwork(address(address), networks.toList(), shared)?.network

    private val mobile = network("mobile", NetworkKind.Mobile, inUse = true, "10.45.3.9" to 30, "2a00:20::5" to 64)
    private val router = network("wifi", NetworkKind.Near, inUse = false, "192.168.88.15" to 24, "fd00:88::15" to 64)

    @Test
    fun `a device on a Wi-Fi without internet is reached through that Wi-Fi`() {
        assertEquals("wifi", pick("192.168.88.1", mobile, router))
        assertEquals("wifi", pick("fd00:88::1", mobile, router))
        // Its broadcast address, for Wake-on-LAN, and those that mean everyone around.
        assertEquals("wifi", pick("192.168.88.255", mobile, router))
        assertEquals("wifi", pick("255.255.255.255", mobile, router))
        assertEquals("wifi", pick("224.0.0.251", mobile, router))
        // Behind the router, in another part of the same site.
        assertEquals("wifi", pick("10.20.30.40", mobile, router))
    }

    @Test
    fun `everything else stays with the network in use`() {
        assertNull(pick("1.1.1.1", mobile, router))
        assertNull(pick("2606:4700:4700::1111", mobile, router))
        assertNull(pick("10.45.3.10", mobile, router))
        assertNull(pick("127.0.0.1", mobile, router))
        // Without a Wi-Fi there is nothing else to pick.
        assertNull(pick("192.168.88.1", mobile))
        // The usual case: the Wi-Fi is the network in use.
        val home = network("wifi", NetworkKind.Near, inUse = true, "192.168.1.5" to 24)
        val spare = network("mobile", NetworkKind.Mobile, inUse = false, "10.45.3.9" to 30)
        assertNull(pick("192.168.1.1", home, spare))
        assertNull(pick("10.20.30.40", home, spare))
    }

    @Test
    fun `a Wi-Fi with the same range as mobile data wins`() {
        val sameRange = network("mobile", NetworkKind.Mobile, inUse = true, "192.168.88.200" to 24)
        assertEquals("wifi", pick("192.168.88.1", sameRange, router))
        assertNull(pick("192.168.88.1", sameRange))
    }

    @Test
    fun `with two networks around the right one is picked, and in doubt the one in use`() {
        val wifi = network("wifi", NetworkKind.Near, inUse = true, "192.168.1.5" to 24, "fe80::5" to 64)
        val cable = network("cable", NetworkKind.Near, inUse = false, "10.0.0.5" to 24, "fe80::6" to 64)
        assertEquals("cable", pick("10.0.0.1", wifi, cable))
        assertNull(pick("192.168.1.1", wifi, cable))
        assertNull(pick("fe80::1", wifi, cable))
        assertNull(pick("172.16.0.1", wifi, cable))
        val same = network("cable", NetworkKind.Near, inUse = false, "192.168.1.6" to 24)
        assertNull(pick("192.168.1.1", wifi, same))
    }

    @Test
    fun `a VPN keeps what may be behind it`() {
        val vpn = network("vpn", NetworkKind.Vpn, inUse = true, "10.8.0.2" to 24)
        assertEquals("wifi", pick("192.168.88.1", vpn, router))
        assertEquals("wifi", pick("255.255.255.255", vpn, router))
        assertNull(pick("10.20.30.40", vpn, router))
        assertNull(pick("10.8.0.1", vpn, router))
        assertNull(pick("1.1.1.1", vpn, router))
    }

    @Test
    fun `devices on the own hotspot are left to Android`() {
        val hotspot = listOf(AddressPrefix(address("192.168.43.1"), 24))
        assertNull(pick("192.168.43.20", mobile, router, shared = hotspot))
        assertEquals("wifi", pick("192.168.88.1", mobile, router, shared = hotspot))
    }

    @Test
    fun `a phone that lists its hotspot like a Wi-Fi does not send everything there`() {
        val hotspot = listOf(AddressPrefix(address("192.168.43.1"), 24))
        val listed = network("hotspot", NetworkKind.Near, inUse = false, "192.168.43.1" to 24)
        assertEquals("wifi", pick("255.255.255.255", mobile, listed, router, shared = hotspot))
        assertNull(pick("10.20.30.40", mobile, listed, shared = hotspot))
    }

    @Test
    fun `the DNS servers of mobile data are reached over mobile data`() {
        val carrier = network(
            "mobile", NetworkKind.Mobile, inUse = true, "10.45.3.9" to 30, dns = listOf("10.200.0.1", "fd00:77::1"),
        )
        assertNull(pick("10.200.0.1", carrier, router))
        assertNull(pick("fd00:77::1", carrier, router))
        assertEquals("wifi", pick("10.200.0.2", carrier, router))
    }

    @Test
    fun `link-local addresses are left to Android, which knows their interface`() {
        val linkLocal = network("wifi", NetworkKind.Near, inUse = false, "192.168.88.15" to 24, "fe80::15" to 64)
        assertNull(pick("fe80::1", mobile, linkLocal))
    }

    @Test
    fun `devices on a Wi-Fi are looked up with a server that can know them`() {
        fun ask(host: String, vararg dns: String) = pickDnsServer(
            address(host),
            listOf(mobile, network("wifi", NetworkKind.Near, inUse = false, "192.168.88.15" to 24, dns = dns.toList())),
        )?.hostAddress
        assertEquals("192.168.88.1", ask("192.168.88.20", "fd00:88::1", "192.168.88.1"))
        assertEquals("fd00:88:0:0:0:0:0:1", ask("192.168.88.20", "fd00:88::1"))
        // A public server knows nothing about private addresses, and where Android is right it is not needed.
        assertNull(ask("192.168.88.20", "1.1.1.1"))
        assertNull(ask("1.1.1.1", "192.168.88.1"))
    }

    @Test
    fun `only local names are asked for on a Wi-Fi without internet`() {
        for (name in listOf("router", "NAS.lan", "printer.local.", "pi.home.arpa", "db.internal", " box ")) {
            assertTrue(name, isLocalName(name))
        }
        for (name in listOf("exmaple.com", "www.exmaple.com", "fritz.box", "lan.example.com", "", ".", "1.2.3")) {
            assertFalse(name, isLocalName(name))
        }
        val domains = listOf("fritz.box", "com")
        assertTrue(isLocalName("fritz.box", domains))
        assertTrue(isLocalName("nas.Fritz.Box", domains))
        assertFalse(isLocalName("notfritz.box", domains))
        assertFalse(isLocalName("exmaple.com", domains))
    }

    @Test
    fun `without any network in use the Wi-Fi still reaches what is on it`() {
        assertEquals("wifi", pick("192.168.88.1", router))
        assertNull(pick("1.1.1.1", router))
    }
}
