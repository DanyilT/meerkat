package com.danyt.meerkat.core.help

import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.commonPorts
import com.danyt.meerkat.core.net.webPageAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PortNotesTest {

    @Test
    fun `every port with a name has a note`() {
        Protocol.entries.forEach { protocol ->
            commonPorts(protocol).forEach { port ->
                assertNotEquals("$port/$protocol", R.string.port_note_unknown, portNote(port, protocol))
            }
        }
    }

    @Test
    fun `web pages are told apart by their encryption`() {
        val pages = commonPorts(Protocol.Tcp).filter { webPageAt("", it) != null }
        val plain = pages.filter { portNote(it, Protocol.Tcp) == R.string.port_note_http }
        val encrypted = pages.filter { portNote(it, Protocol.Tcp) == R.string.port_note_https }
        assertEquals(listOf(80, 81, 3000, 8000, 8080, 8081, 8888, 9000, 9090), plain)
        assertEquals(listOf(443, 4443, 8443), encrypted)
    }

    @Test
    fun `who asks for an address is not taken for who gives them`() {
        assertEquals(R.string.port_note_dhcp, portNote(67, Protocol.Udp))
        assertEquals(R.string.port_note_dhcp_client, portNote(68, Protocol.Udp))
    }

    @Test
    fun `other ports say that they are not known`() {
        assertEquals(R.string.port_note_unknown, portNote(12345, Protocol.Tcp))
        assertEquals("UDP is something else", R.string.port_note_unknown, portNote(443, Protocol.Udp))
    }
}
