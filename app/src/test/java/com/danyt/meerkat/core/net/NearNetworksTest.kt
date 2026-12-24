package com.danyt.meerkat.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NearNetworksTest {
    private fun address(text: String) = parseNumericAddress(text)!!

    private fun near(vararg own: Pair<String, Int>, mobileData: Boolean = false) = NearNetworks(
        addresses = own.map { address(it.first) },
        prefixes = own.map { AddressPrefix(address(it.first), it.second) },
        mobileData = mobileData,
    )

    private val home = near("192.168.1.23" to 24, "2001:db8:1:2::7" to 64, "fe80::7" to 64)

    @Test
    fun `a prefix holds its own network only`() {
        val prefix = AddressPrefix(address("10.1.2.3"), 20)
        assertTrue(address("10.1.15.255") in prefix)
        assertFalse(address("10.1.16.0") in prefix)
        assertFalse(address("2001:db8::1") in prefix)
        assertTrue(address("2001:db8:1:2::50") in AddressPrefix(address("2001:db8:1:2::7"), 64))
        assertFalse(address("2001:db8:1:3::50") in AddressPrefix(address("2001:db8:1:2::7"), 64))
        assertTrue(address("1.2.3.4") in AddressPrefix(address("9.9.9.9"), 0))
        assertFalse(address("9.9.9.8") in AddressPrefix(address("9.9.9.9"), 32))
    }

    @Test
    fun `neighbours may connect, by either kind of address`() {
        assertTrue(home.admit(address("192.168.1.50"), at = address("192.168.1.23")))
        assertTrue(home.admit(address("2001:db8:1:2::50"), at = address("2001:db8:1:2::7")))
        assertTrue(home.admit(address("fe80::50"), at = address("fe80::7")))
        // The wired network of the same office.
        assertTrue(home.admit(address("192.168.7.9"), at = address("192.168.1.23")))
        assertTrue(home.admit(address("127.0.0.1"), at = address("127.0.0.1")))
    }

    @Test
    fun `strangers may not, even when their address looks local`() {
        assertFalse(home.admit(address("2001:db8:9::1"), at = address("2001:db8:1:2::7")))
        assertFalse(home.admit(address("8.8.8.8"), at = address("192.168.1.23")))
        // Mobile networks hand out private addresses. Without Wi-Fi there are no neighbours at all.
        val mobile = near(mobileData = true)
        assertFalse(mobile.admit(address("10.45.3.9")))
        assertFalse(mobile.admit(address("100.72.1.1"), at = address("100.72.9.9")))
        // With Wi-Fi as well, what counts is the address of this device they came to.
        val both = home.copy(mobileData = true)
        assertFalse(both.admit(address("10.45.3.9"), at = address("10.45.8.8")))
        assertFalse(both.admit(address("10.45.3.9")))
        assertTrue(both.admit(address("192.168.1.50")))
        assertTrue(both.admit(address("10.45.3.9"), at = address("192.168.1.23")))
    }

    @Test
    fun `addresses of many devices are recognized`() {
        assertTrue(home.isGroup(address("192.168.1.255")))
        assertTrue(home.isGroup(address("255.255.255.255")))
        assertTrue(home.isGroup(address("239.255.255.250")))
        assertTrue(home.isGroup(address("ff02::1")))
        assertFalse(home.isGroup(address("192.168.1.254")))
        assertFalse(home.isGroup(address("10.0.0.255")))
        assertFalse(home.isGroup(address("2001:db8:1:2:ffff:ffff:ffff:ffff")))
        assertEquals(false, near("10.0.0.1" to 31).isGroup(address("10.0.0.1")))
    }
}
