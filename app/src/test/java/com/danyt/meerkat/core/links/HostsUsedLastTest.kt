package com.danyt.meerkat.core.links

import org.junit.Assert.assertEquals
import org.junit.Test

class HostsUsedLastTest {
    private val hosts = listOf("nas.lan", "192.168.1.10", "example.com", "2001:db8::1", "AS64500")

    private fun offered(
        text: String,
        isTouched: Boolean = true,
        fits: (ToolLink) -> Boolean = { it is ToolLink.Ping },
    ) = hostsToOffer(hosts, text, isTouched, fits)

    @Test
    fun `an empty field offers all that the tool can do something with`() {
        assertEquals(hosts - "AS64500", offered(""))
        assertEquals("It scans IPv4 only", listOf("192.168.1.10"), offered("") { it is ToolLink.Ports })
        assertEquals("example.com" to "AS64500", offered("") { it is ToolLink.Whois }.run { first() to last() })
    }

    @Test
    fun `what was typed narrows them down`() {
        assertEquals(listOf("nas.lan"), offered("LAN"))
        assertEquals(listOf("192.168.1.10"), offered(" 192.168 "))
        assertEquals(emptyList<String>(), offered("elsewhere"))
    }

    @Test
    fun `the one that is in the field already is left out`() {
        assertEquals(emptyList<String>(), offered("NAS.lan"))
    }

    @Test
    fun `a field that is as it was offers something else in its place`() {
        assertEquals(hosts - "AS64500" - "nas.lan", offered("nas.lan", isTouched = false))
    }
}
