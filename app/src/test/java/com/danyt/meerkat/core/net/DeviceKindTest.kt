package com.danyt.meerkat.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceKindTest {

    private fun device(name: String? = null, vararg tcp: Int, udp: List<Int> = emptyList()) = Device(
        address = Ipv4.parse("192.168.1.10")!!,
        hostname = name,
        ports = tcp.map { PortResult(it, Protocol.Tcp, PortState.Open) } +
            udp.map { PortResult(it, Protocol.Udp, PortState.Open) },
    )

    private fun kindOf(name: String? = null, vararg tcp: Int) = guessKind(device(name, *tcp))

    @Test
    fun `the way out of the network is the router, whatever else it is`() {
        assertEquals(DeviceKind.Router, guessKind(device("nas.lan", 445), isGateway = true))
        assertEquals(DeviceKind.Server, guessKind(device("nas.lan", 445)))
    }

    @Test
    fun `names say what a device is`() {
        val names = mapOf(
            "front-door-camera.lan" to DeviceKind.Camera,
            "Reolink_1234.local" to DeviceKind.Camera,
            "living-room-tv" to DeviceKind.Tv,
            "LivingRoomTV" to DeviceKind.Tv,
            "LGwebOSTV.lan" to DeviceKind.Tv,
            "Sams-iPhone.local" to DeviceKind.Phone,
            "iPhone" to DeviceKind.Phone,
            "Android_7F3A21.local" to DeviceKind.Phone,
            "MacBookPro.lan" to DeviceKind.Computer,
            "DESKTOP-4F7KQ2A" to DeviceKind.Computer,
            "DiskStation" to DeviceKind.Server,
            "raspberrypi.local" to DeviceKind.Server,
            "NPI3A91F0.lan" to DeviceKind.Printer,
            "BRW1234567890AB" to DeviceKind.Printer,
            "EPSON4C2D11.lan" to DeviceKind.Printer,
            "NPIA1B2C3.lan" to DeviceKind.Printer,
            "BRWB05216ABCDEF" to DeviceKind.Printer,
            "CanonFACADE.local" to DeviceKind.Printer,
            "HPE4E749ABCDEF-2.local" to DeviceKind.Printer,
            "HP-Laptop" to DeviceKind.Computer,
            "SonosZP" to DeviceKind.Speaker,
            "fritz.box" to DeviceKind.Router,
        )
        names.forEach { (name, kind) -> assertEquals(name, kind, kindOf(name)) }
    }

    @Test
    fun `the network's own name says nothing about its devices`() {
        assertEquals(DeviceKind.Computer, kindOf("laptop.fritz.box"))
        assertEquals(DeviceKind.Unknown, kindOf("kitchen.fritz.box"))
        assertEquals(DeviceKind.Unknown, kindOf("kitchen.router.lan"))
    }

    @Test
    fun `parts of other words do not count`() {
        // "pc", "tv", "cam", and "nas" are in these, but not as words.
        listOf("upcoming", "atv", "camden", "dynasty", "epcot", "hpfacade", "security", "npifacadexx").forEach { name ->
            assertEquals(name, DeviceKind.Unknown, kindOf(name))
        }
    }

    @Test
    fun `open ports say what a device without a telling name is`() {
        assertEquals(DeviceKind.Phone, kindOf(null, 62078))
        assertEquals(DeviceKind.Printer, kindOf(null, 80, 443, 631, 9100))
        assertEquals(DeviceKind.Printer, kindOf(null, 80, 631))
        assertEquals("A computer that shares its printer", DeviceKind.Unknown, kindOf(null, 22, 631))
        assertEquals(DeviceKind.Tv, kindOf(null, 8008, 8443))
        assertEquals(DeviceKind.Camera, kindOf(null, 80, 554))
        assertEquals(DeviceKind.Computer, kindOf(null, 135, 139, 445, 3389))
        assertEquals(DeviceKind.Computer, kindOf(null, 139, 445))
        assertEquals(DeviceKind.Server, kindOf(null, 22, 80, 445))
        assertEquals(DeviceKind.Router, kindOf(null, 53, 80, 443))
        assertEquals(DeviceKind.Unknown, kindOf(null, 80))
        assertEquals(DeviceKind.Unknown, kindOf(null))
    }

    @Test
    fun `ports that UDP answered on say nothing about the kind`() {
        assertEquals(DeviceKind.Unknown, guessKind(device(udp = listOf(554, 3389))))
    }

    @Test
    fun `services come once each, the most wanted ones first`() {
        val nas = device("nas", 53, 22, 443, 80, 445, 139, 5432, udp = listOf(53, 5353))
        assertEquals(
            listOf(ServiceGroup.Web, ServiceGroup.Ssh, ServiceGroup.Files, ServiceGroup.Database, ServiceGroup.Dns),
            serviceGroups(nas),
        )
        assertEquals(emptyList<ServiceGroup>(), serviceGroups(device()))
    }

    @Test
    fun `every port has at most one group`() {
        assertEquals("Also a web page, but what it is for counts", ServiceGroup.Print, serviceGroup(631, Protocol.Tcp))
        assertEquals(ServiceGroup.Web, serviceGroup(8443, Protocol.Tcp))
        assertEquals(ServiceGroup.Media, serviceGroup(8008, Protocol.Tcp))
        assertEquals(ServiceGroup.Dns, serviceGroup(53, Protocol.Udp))
        assertNull(serviceGroup(62078, Protocol.Tcp))
        assertNull(serviceGroup(5353, Protocol.Udp))
        assertNull("The number means something else with UDP", serviceGroup(443, Protocol.Udp))
        assertNull(serviceGroup(12345, Protocol.Tcp))
    }
}
