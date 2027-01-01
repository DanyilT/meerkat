package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.shell.plainWord
import com.danyt.meerkat.core.shell.splitLine
import com.danyt.meerkat.core.shell.wordsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkCommandTest {
    @Test
    fun `each tool has its command`() {
        assertEquals(
            listOf("scan 8.8.8.8", "ping 8.8.8.8", "traceroute 8.8.8.8", "dig 8.8.8.8", "whois 8.8.8.8"),
            hostLinks("8.8.8.8").map(::commandFor),
        )
        assertEquals("scan 10.0.0.0/24", commandFor(ToolLink.Lan("10.0.0.0/24")))
        assertEquals("ping fe80::1%wlan0", commandFor(ToolLink.Ping("fe80::1%wlan0")))
        assertEquals("dig @10.0.0.1 a.com", commandFor(ToolLink.Dns("a.com", server = "10.0.0.1")))
        assertEquals("ssh -p 2222 nas.lan", commandFor(ToolLink.Ssh("nas.lan", 2222)))
        assertEquals("telnet 10.0.0.1 23", commandFor(ToolLink.Telnet("10.0.0.1", 23)))
        assertEquals("nc -u 10.0.0.1 53", commandFor(ToolLink.Netcat("10.0.0.1", 53, Protocol.Udp)))
        assertEquals("nc 10.0.0.1 25", commandFor(ToolLink.Netcat("10.0.0.1", 25, Protocol.Tcp)))
        assertEquals("scan 10.0.0.1", commandFor(ToolLink.Ports(Ipv4.parse("10.0.0.1")!!)))
        // A page is for the browser, and a DNS server alone is no question.
        assertNull(commandFor(ToolLink.Web("https://a.com/")))
        assertNull(commandFor(ToolLink.Dns(server = "10.0.0.1")))
    }

    @Test
    fun `no name is more than a word to the shell`() {
        listOf("a.com", "fe80::1%wlan0", "a&b;reboot", "$(id)`id`'x'\"y\"", "*?~#|a>b", "a b", "").forEach { word ->
            val piece = splitLine("ping " + plainWord(word)).single()
            assertEquals(word, listOf("ping", word), wordsOf(piece.text).list)
        }
        assertEquals("a.com", plainWord("a.com"))
    }
}
