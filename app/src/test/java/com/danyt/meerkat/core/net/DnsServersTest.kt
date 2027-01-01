package com.danyt.meerkat.core.net

import com.danyt.meerkat.core.settings.DnsServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsServersTest {
    private val home = DnsServer("192.168.1.5", "Pi-hole")
    private val router = DnsServer("192.168.1.1")
    private val six = DnsServer("2620:fe::fe", "Six")
    private val list = listOf(home, router, six)

    @Test
    fun `a new one goes to the end, and one that is there changes in its place`() {
        val work = DnsServer("10.0.0.53", "Work")
        assertEquals(list + work, list.with(work))
        assertEquals(listOf(home, router.copy(name = "Router"), six), list.with(router.copy(name = "Router")))
        // Also when the address is another one now.
        assertEquals(listOf(home, work, six), list.with(work, before = router.address))
    }

    @Test
    fun `one that gets the address of another one replaces that`() {
        val moved = DnsServer(home.address, "Router")
        assertEquals(listOf(moved, six), list.with(moved, before = router.address))
        val renamed = home.copy(name = "Home")
        assertEquals(listOf(renamed, router), listOf(home, six, router).with(renamed, before = six.address))
    }

    @Test
    fun `adding one again without a name does not take the name away`() {
        assertEquals(list, list.with(DnsServer("192.168.1.5")))
        assertEquals(listOf(home.copy(name = "New"), router, six), list.with(DnsServer("192.168.1.5", "New")))
        // Whoever edits it can take it away.
        val nameless = DnsServer(home.address)
        assertEquals(listOf(nameless, router, six), list.with(nameless, before = home.address))
    }

    @Test
    fun `a public one that is saved as well is there once, with the name of the user`() {
        val own = DnsServer("8.8.8.8", "Dad's")
        assertEquals(listOf("Dad's", "Cloudflare", "Quad9"), listOf(own).withPublic().map { it.name })
        assertEquals(PublicDnsServers, emptyList<DnsServer>().withPublic())
    }

    @Test
    fun `an address is the same however it is written`() {
        assertTrue(list.holds("2620:00fe:0:0:0:0:0:FE"))
        assertTrue(list.holds(" 192.168.1.5 "))
        assertFalse(list.holds("192.168.1.50"))
        assertFalse(list.holds("Pi-hole"))
        assertEquals(listOf(home, router), list.without("2620:fe:0::fe"))
        assertEquals(list, list.without("nonsense"))
    }

    @Test
    fun `only an address that a server can have will do`() {
        assertEquals(DnsServer("192.168.1.5", "Pi-hole"), dnsServerAt(" 192.168.1.5 ", " Pi-hole "))
        assertEquals(DnsServer("2620:fe::fe"), dnsServerAt("2620:fe::fe"))
        listOf("", "dns.example.com", "192.168.1", "192.168.1.0/24", "0.0.0.0", "255.255.255.255", "224.0.0.251", "::")
            .forEach { assertNull(it, dnsServerAt(it)) }
        assertNull("Needs the name of an interface", dnsServerAt("fe80::1"))
    }

    @Test
    fun `a name from another device cannot do harm`() {
        assertEquals("nas.lan", dnsServerAt("10.0.0.1", "na‮s.l\u0007an")?.name)
        assertEquals("ab", dnsServerAt("10.0.0.1", "a\tb\n")?.name)
        assertEquals(60, dnsServerAt("10.0.0.1", "x".repeat(500))?.name?.length)
        // Nor pose as another server.
        listOf("10.0.0.1", "1.1.1.1", "2606:4700:4700::1111").forEach {
            assertEquals("", dnsServerAt("10.0.0.1", it)?.name)
        }
    }

    @Test
    fun `a command can name a server instead of its address`() {
        val known = list + PublicDnsServers
        assertEquals("192.168.1.5", known.addressOf("pi-hole"))
        assertEquals("9.9.9.9", known.addressOf("Quad9"))
        assertEquals("1.2.3.4", known.addressOf("1.2.3.4"))
        // The router has no name.
        assertEquals("", known.addressOf(""))
        // An address means what it says, whatever a list from an earlier version has in it.
        assertEquals("1.1.1.1", listOf(DnsServer("10.6.6.6", "1.1.1.1")).addressOf("1.1.1.1"))
    }

    @Test
    fun `a full list takes no other one, and loses none`() {
        val full = List(MAX_DNS_SERVERS) { DnsServer("10.0.0.${it + 1}") }
        val other = DnsServer("10.0.1.1")
        assertFalse(full.hasRoomFor(other))
        assertEquals(full, full.with(other))
        // One for another still goes, and so does another name.
        assertTrue(full.hasRoomFor(other, before = "10.0.0.3"))
        assertEquals(full.take(2) + other + full.drop(3), full.with(other, before = "10.0.0.3"))
        assertEquals("Home", full.with(DnsServer("10.0.0.3", "Home"))[2].name)
        assertTrue(full.drop(1).hasRoomFor(other))
    }
}
