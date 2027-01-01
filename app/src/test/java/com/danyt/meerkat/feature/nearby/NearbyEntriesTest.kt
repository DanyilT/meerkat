package com.danyt.meerkat.feature.nearby

import com.danyt.meerkat.core.nearby.WifiConnection
import com.danyt.meerkat.core.nearby.WifiNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the lists show from top to bottom, which the sheets with details go through as well. */
class NearbyEntriesTest {
    private fun point(name: String?, bssid: String, dbm: Int) = WifiNetwork(
        ssid = name,
        bssid = bssid,
        dbm = dbm,
        frequency = 5180,
        channelWidth = 80,
        security = emptyList(),
        standard = null,
        passpoint = false,
        seenAt = 0,
    )

    private fun on(bssid: String?, name: String) = WifiConnection(bssid, name, null, null, null, null)

    /** Strongest first, as the scanner has them. */
    private val points = listOf(
        point("Cafe", "a1", -40),
        point("Home", "b1", -50),
        point(null, "c1", -55),
        point("Home", "b2", -60),
        point(null, "c2", -70),
    )

    @Test
    fun `access points with one name are one row, and those without a name stay apart`() {
        val rows = WifiTabState(networks = points).rows()
        assertEquals(listOf("a1", "b1", "c1", "c2"), rows.map { it.network.bssid })
        assertEquals(listOf(1, 2, 1, 1), rows.map { it.points })
        assertEquals(0, rows.count { it.isConnected })
    }

    @Test
    fun `the network this device is on comes first, with the access point it is on`() {
        val rows = WifiTabState(networks = points, connection = on("b2", "Home")).rows()
        assertEquals(listOf("b2", "a1", "c1", "c2"), rows.map { it.network.bssid })
        assertEquals(listOf(true, false, false, false), rows.map { it.isConnected })
        val unknown = WifiTabState(networks = points, connection = on(null, "Home")).rows()
        assertEquals("Android does not tell which one", "b1", unknown.first().network.bssid)
    }

    private fun entry(selected: String?, wifi: WifiTabState = WifiTabState(networks = points)) =
        entriesOf(NearbyTab.Wifi, wifi, BluetoothTabState(), CellTabState(), selected)

    @Test
    fun `another access point of a network belongs to its row`() {
        assertEquals(listOf("Cafe", "Home", "\u0000c1", "\u0000c2") to "Home", entry("b1"))
        assertEquals("Home", entry("b2").second)
        assertEquals("One without a name only to its own", "\u0000c2", entry("c2").second)
    }

    @Test
    fun `a network keeps its place when another access point of it becomes the strongest`() {
        val turned = listOf(points[3], points[0], points[2], points[1], points[4])
        assertEquals("Home", entry("b1", WifiTabState(networks = turned)).second)
        assertEquals(entry("b1").first.toSet(), entry("b1", WifiTabState(networks = turned)).first.toSet())
    }

    @Test
    fun `without a selection there is nowhere to go`() {
        assertEquals(emptyList<String>() to null, entry(null))
        assertNull("It is gone", entry("d1").second)
    }
}
