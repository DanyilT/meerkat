package com.danyt.meerkat.feature.home

import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.ssh.SshHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolboxSearchTest {

    private val places = listOf(
        "lan" to SearchText("LAN Scanner", "Find devices on your local network.", "network hosts who is on my wifi"),
        "wifi" to SearchText("Wi-Fi", "Nearby", "wlan access point channel signal"),
        "dns" to SearchText("DNS Lookup", "Look up a name's addresses.", "nslookup dig domain"),
        "wol" to SearchText("Wake-on-LAN", "Switch on a computer on the network from here.", "magic packet start"),
        "theme" to SearchText("Theme", "Settings › Appearance", "dark light mode night"),
    )

    private fun found(query: String) = search(query, places)

    @Test
    fun `the title counts most, then other words, then the description`() {
        assertEquals("Both have it in their title; one begins with it", listOf("lan", "wol"), found("lan"))
        assertEquals(listOf("wifi", "lan"), found("wifi"))
        assertEquals("One has it among its words, one in the description", listOf("lan", "wol"), found("network"))
    }

    @Test
    fun `words are found by their beginning, in any order and case`() {
        assertEquals(listOf("theme"), found("dark"))
        assertEquals(listOf("theme"), found("NIGHT mode"))
        assertEquals(listOf("dns"), found("look"))
        assertEquals(listOf("wol"), found("lan wake"))
        assertEquals("Not in the middle of a word", emptyList<String>(), found("ookup"))
        assertEquals("Every word has to fit", emptyList<String>(), found("wake dns"))
    }

    @Test
    fun `signs between the words do not matter`() {
        listOf("wake on lan", "wakeonlan", "wake-on-lan", "Wake-On", "wakeon").forEach {
            assertEquals(it, "wol", found(it).first())
        }
        listOf("wi-fi", "wifi", "wi fi", "WiFi").forEach { assertEquals(it, "wifi", found(it).first()) }
    }

    @Test
    fun `nothing typed finds nothing`() {
        assertEquals(emptyList<String>(), found("  "))
        assertEquals(emptyList<String>(), found("-"))
    }

    @Test
    fun `networks are told apart from single addresses`() {
        assertEquals(TypedNetwork.Scannable, networkIn("192.168.1.0/24"))
        assertEquals(TypedNetwork.Scannable, networkIn(" 10.0.0.1-10.0.0.9 "))
        assertNull(networkIn("192.168.1.1"))
        assertNull(networkIn("192.168.1.1/32"))
        assertNull(networkIn("lan"))
        assertNull(networkIn(""))
        assertNull(networkIn("2001:db8::1"))
        assertNull(networkIn("2001:db8::1/128"))
        assertNull(networkIn("example.com/24"))
    }

    @Test
    fun `networks that cannot be scanned are networks all the same`() {
        assertEquals(TypedNetwork.TooLarge, networkIn("10.0.0.0/8"))
        assertEquals(TypedNetwork.TooLarge, networkIn("10.0.0.0-10.255.255.255"))
        assertEquals(TypedNetwork.NotIpv4, networkIn("2001:db8::/32"))
    }

    @Test
    fun `ports are found by their number`() {
        assertEquals(443 to listOf(Protocol.Tcp), portIn("443"))
        assertEquals(53 to listOf(Protocol.Tcp, Protocol.Udp), portIn("port 53"))
        assertEquals(53 to listOf(Protocol.Udp), portIn("53/udp"))
        assertEquals("Asked for by its name", 12345 to listOf(Protocol.Tcp), portIn("Port 12345"))
        assertNull("It can become an address", portIn("192"))
        assertNull(portIn("port 70000"))
        assertNull(portIn("0"))
        assertNull(portIn("ports"))
        assertNull(portIn("443 tcp"))
    }

    private val devices = listOf(
        Device(Ipv4.parse("192.168.1.1")!!, "router.lan"),
        Device(Ipv4.parse("192.168.1.12")!!, "printer.lan"),
        Device(Ipv4.parse("192.168.1.77")!!),
    )

    @Test
    fun `hosts from before are found by a part of them`() {
        val recents = listOf("example.com", "PRINTER.lan")
        fun hosts(query: String) = knownHosts(query, recents, devices)
        assertEquals(listOf(KnownHost("example.com", null, isRecent = true)), hosts("exam"))
        assertEquals("Only once", listOf(KnownHost("PRINTER.lan", null, isRecent = true)), hosts("print"))
        assertEquals(listOf(KnownHost("router.lan", "192.168.1.1", isRecent = false)), hosts("rout"))
        assertEquals(listOf("192.168.1.77"), hosts(".77").map { it.name })
        assertEquals("One letter says nothing yet", emptyList<KnownHost>(), hosts("e"))
    }

    @Test
    fun `a host that is typed in full is not offered once more`() {
        fun names(query: String) = knownHosts(query, listOf("example.com"), devices).map { it.name }
        assertEquals(emptyList<String>(), names("example.com"))
        assertEquals("Typed by its address", listOf("printer.lan"), names("192.168.1.1"))
    }

    @Test
    fun `the name of a device leads to its address, also when all of it is typed`() {
        val nas = listOf(Device(Ipv4.parse("192.168.1.5")!!, "NAS"))
        val expected = listOf(KnownHost("NAS", "192.168.1.5", isRecent = false))
        assertEquals(expected, knownHosts("na", emptyList(), nas))
        assertEquals(expected, knownHosts("nas", emptyList(), nas))
        assertEquals("Also after it was used", expected, knownHosts("nas", listOf("nas"), nas))
    }

    @Test
    fun `devices with the same name are all there`() {
        val same = listOf("192.168.1.20", "192.168.1.21").map { Device(Ipv4.parse(it)!!, "ESP") }
        assertEquals(listOf("192.168.1.20", "192.168.1.21"), knownHosts("esp", emptyList(), same).map { it.address })
    }

    @Test
    fun `devices are found by their MAC address, however it is written`() {
        val nas = listOf(Device(Ipv4.parse("192.168.1.5")!!, "NAS", mac = "00:11:22:AA:BB:CC"))
        listOf("00:11:22:AA:BB:CC", "00-11-22-aa-bb-cc", "001122aabbcc", "00:11:22", "22:aa", "aabbcc").forEach {
            assertEquals(it, 1, knownHosts(it, emptyList(), nas).size)
        }
        listOf("00:11:23", "aabb", "2", "22aax").forEach {
            assertEquals(it, 0, knownHosts(it, emptyList(), nas).size)
        }
    }

    @Test
    fun `servers are found by name and by host`() {
        val servers = listOf(SshHost("1", "nas", "192.168.1.10", user = "admin"), SshHost("2", "", "web.example.com"))
        assertEquals(listOf("1"), serversIn("NAS", servers).map { it.id })
        assertEquals(listOf("1"), serversIn("192.168.1.10", servers).map { it.id })
        assertEquals(listOf("2"), serversIn("example", servers).map { it.id })
        assertEquals(emptyList<String>(), serversIn("w", servers).map { it.id })
    }
}
