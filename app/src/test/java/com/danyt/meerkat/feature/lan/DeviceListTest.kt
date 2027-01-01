package com.danyt.meerkat.feature.lan

import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.portLinks
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.LanScanState
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.PortScanState
import com.danyt.meerkat.core.net.PortState
import com.danyt.meerkat.core.net.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceListTest {

    private fun ip(text: String) = Ipv4.parse(text)!!

    private fun open(port: Int, protocol: Protocol = Protocol.Tcp) = PortResult(port, protocol, PortState.Open)

    private val router = Device(ip("192.168.1.1"), "router.lan", ports = listOf(22, 53, 80, 443).map { open(it) })
    private val nas = Device(
        address = ip("192.168.1.10"),
        hostname = "NAS.lan",
        mac = "00:11:32:AA:BB:CC",
        ports = listOf(open(80), open(445), open(5353, Protocol.Udp)),
    )
    private val silent = Device(ip("192.168.1.77"))
    private val scan = LanScanState(devices = listOf(router, nas, silent))

    private fun LanScanState.shown() = choicesOf(this).associate { choice ->
        choice.key to choice.devices.map { it.address.toString().substringAfterLast('.').toInt() }
    }

    @Test
    fun `all devices come first, then what their ports are for`() {
        assertEquals(
            mapOf(
                "all" to listOf(1, 10, 77),
                "Web" to listOf(1, 10),
                "Ssh" to listOf(1),
                "Files" to listOf(10),
                "Dns" to listOf(1),
            ),
            scan.shown(),
        )
        assertEquals(listOf("all", "Web", "Ssh", "Files", "Dns"), choicesOf(scan).map { it.key })
    }

    @Test
    fun `new ones only have their place when there are some`() {
        assertFalse("Nothing to compare with", DeviceChoice.NEW in scan.shown())
        assertFalse(DeviceChoice.NEW in scan.copy(known = scan.devices.map { it.address }.toSet()).shown())
        val known = scan.copy(known = setOf(router.address, silent.address))
        assertEquals(listOf(10), known.shown()[DeviceChoice.NEW])
        assertEquals("Right behind all of them", DeviceChoice.NEW, choicesOf(known)[1].key)
    }

    @Test
    fun `without devices there is still something to choose`() {
        assertEquals(mapOf("all" to emptyList<Int>()), LanScanState().shown())
    }

    @Test
    fun `a search finds names, addresses, and makers`() {
        assertTrue(nas.matches("nas"))
        assertTrue(nas.matches(" .1.10 "))
        assertTrue(nas.matches("synology", maker = "Synology Incorporated"))
        assertFalse(nas.matches("router"))
        assertTrue("Everything, before something is typed", silent.matches("  "))
        assertFalse(silent.matches("nas"))
    }

    @Test
    fun `a MAC address is found however it is written`() {
        listOf("00:11:32", "00-11-32", "001132", "aa:bb", "aabbcc").forEach { assertTrue(it, nas.matches(it)) }
        assertFalse(nas.matches("00:11:33"))
        assertFalse("A colon alone is no address", nas.matches(":"))
    }

    @Test
    fun `ports are found by their whole number, or by what they are for`() {
        assertTrue(nas.matches("445"))
        assertTrue(nas.matches("smb"))
        assertTrue(nas.matches("mdns"))
        assertFalse("Only a part of 445", nas.matches("44"))
    }

    @Test
    fun `a port scan adds to what the network scan has found`() {
        val portScan = PortScanState(host = nas.address, open = listOf(open(22), open(80), open(8443)))
        val ports = portsOf(nas, portScan).map { it.port to it.protocol }
        assertEquals(
            listOf(22, 80, 445, 8443).map { it to Protocol.Tcp } + (5353 to Protocol.Udp),
            ports,
        )
        assertEquals(nas.ports, portsOf(nas, null))
    }

    @Test
    fun `the buttons of a sheet are for the page and the command line`() {
        fun main(vararg ports: Int) = mainLinks(ports.flatMap { portLinks(ip("192.168.1.1"), it, Protocol.Tcp) })
        val page = ToolLink.Web("http://192.168.1.1/")
        val ssh = ToolLink.Ssh("192.168.1.1", 22)
        val telnet = ToolLink.Telnet("192.168.1.1", 23)
        assertEquals(listOf(page, ssh), main(22, 23, 53, 80, 443))
        assertEquals(listOf(page, telnet), main(23, 80))
        assertEquals(listOf(ssh), main(22, 445))
        assertEquals(listOf(telnet), main(23))
        assertEquals(emptyList<ToolLink>(), main(53, 445, 9100))
    }
}
