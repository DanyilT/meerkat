package com.danyt.meerkat.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a field takes that is for an IPv4 or an IPv6 address. */
class IpInputTest {
    private fun type(keys: String, isV6: Boolean, start: String = "") =
        keys.fold(start) { text, key -> formatIpInput(text, text + key, isV6) }

    @Test
    fun `an IPv4 address gets its dots by itself`() {
        assertEquals("192.168.1.5", type("1921681.5", isV6 = false))
        assertEquals("1.1.1.1", type("1.1.1.1", isV6 = false))
        // Nothing else goes in, and no fifth number.
        assertEquals("8.8.8.8", type("a8.b8:.8.8x", isV6 = false))
        assertEquals("200.200.200.200", type("200200200200.200", isV6 = false))
    }

    @Test
    fun `an IPv6 address is typed as it is`() {
        val addresses = listOf(
            "2606:4700:4700::1111", "2620:fe::fe", "::1", "fe80::1", "1:2:3:4:5:6:7:8", "1:2:3:4:5:6:7::",
            "::ffff:192.168.1.1", "1:2:3:4:5:6:10.0.0.1",
        )
        addresses.forEach { address ->
            assertEquals(address, type(address, isV6 = true))
            assertTrue(address, parseNumericAddress(address) != null)
        }
        assertEquals("2620:fe::fe", type("2620:FE::FE", isV6 = true))
    }

    @Test
    fun `a key that leads to no IPv6 address does nothing`() {
        assertEquals("2606:4700", type("26061:4700", isV6 = true))
        assertEquals("1::2", type("1:::2", isV6 = true))
        assertEquals("1::2:3", type("1::2::3", isV6 = true))
        assertEquals("1:2:3:4:5:6:7:8888", type("1:2:3:4:5:6:7:8888:9", isV6 = true))
        assertEquals("fe", type("fxyz/e%", isV6 = true))
    }

    @Test
    fun `a dot behind the first digits says that it is an IPv4 address`() {
        assertEquals("192.", type("192.", isV6 = true))
        assertEquals("nothing that begins like that", "300", type("300.", isV6 = true))
        assertEquals("fe", type("fe.", isV6 = true))
        // Over an address of the other kind, all of which was selected.
        assertEquals("1", formatIpInput("2620:fe::fe", "1", isV6 = true))
        assertEquals("1.", formatIpInput("1", "1.", isV6 = true))
    }

    @Test
    fun `every address can be typed, key by key`() {
        // All the ways to write some addresses, with the zeros left out at every place.
        val words = listOf("2001", "db8", "0", "0", "a", "0", "0", "1")
        for (from in 0..7) {
            for (to in from + 1..8) {
                val head = words.take(from).joinToString(":")
                val address = head + "::" + words.drop(to).joinToString(":")
                assertEquals(address, type(address, isV6 = true))
                assertTrue(address, parseIpv6(address) != null)
            }
        }
    }

    @Test
    fun `what can be an address is never refused, and what cannot is`() {
        listOf("", ":", "::", "1", "1:", "1::", "::1:", "1:2:3:4:5:6:7:", "1::2:3:4:5:6:7", "::1.2").forEach {
            assertTrue("\"$it\"", isPartialIpv6(it))
        }
        listOf(":1", ":::", "1::2::", "12345", "1:2:3:4:5:6:7:8:", "1::2:3:4:5:6:7:8", "1.2", "1:1.2", "::1.2:3")
            .forEach { assertFalse("\"$it\"", isPartialIpv6(it)) }
    }

    @Test
    fun `a pasted address can be of either kind`() {
        listOf(true, false).forEach { isV6 ->
            assertEquals("2606:4700:4700::1111", formatIpInput("", "[2606:4700:4700::1111]:53", isV6))
            assertEquals("fe80::1", formatIpInput("", "nameserver fe80::1%wlan0", isV6))
            assertEquals("192.168.1.5", formatIpInput("", "nameserver 192.168.1.5", isV6))
            assertEquals("192.168.1.5", formatIpInput("2620:fe::", "2620:fe::192.168.1.5x".drop(9), isV6))
        }
        // Not everything with colons in it is an address.
        assertEquals("", formatIpInput("", "AA:BB:CC:DD:EE:FF", isV6 = false))
    }

    @Test
    fun `what is pasted over an address takes its place, however long it is`() {
        val addresses = listOf("2606:4700:4700::1111", "2620:fe::fe", "192.168.1.5", "1.1.1.1", "::1")
        val texts = addresses.associateBy { it } + mapOf(
            "[2620:fe::fe]:53" to "2620:fe::fe",
            "fe80::1%wlan0" to "fe80::1",
            "1.1.1.1:53" to "1.1.1.1",
            "DNS: 192.168.1.5" to "192.168.1.5",
            "https://[2606:4700:4700::1001]/dns-query" to "2606:4700:4700::1001",
        )
        for (before in addresses) {
            for ((text, address) in texts) {
                if (text == before) continue
                for (isV6 in listOf(true, false)) {
                    assertEquals("$text over $before", address, formatIpInput(before, text, isV6))
                }
            }
        }
        // No address at all changes nothing, although there are hex digits in it.
        assertEquals("2620:fe::fe", formatIpInput("2620:fe::fe", "hello", isV6 = true))
        assertEquals("", formatIpInput("", "decoded", isV6 = true))
        // A piece of one is put in like something that is typed.
        assertEquals("2606:4700:4700", formatIpInput("2606:", "2606:4700:4700", isV6 = true))
    }

    @Test
    fun `it can be deleted again`() {
        listOf("2606:4700:4700::1111", "fd00::53", "::ffff:192.168.1.1").forEach { address ->
            var text = address
            while (text.isNotEmpty()) {
                val shorter = formatIpInput(text, text.dropLast(1), isV6 = true)
                assertEquals(text.dropLast(1), shorter)
                text = shorter
            }
        }
    }

    @Test
    fun `every part of it can be deleted, and every word typed again there`() {
        val address = "2606:4700:4::1111"
        for (from in address.indices) {
            for (to in from + 1..address.length) {
                val without = address.removeRange(from, to)
                assertEquals(without, formatIpInput(address, without, isV6 = true))
                // Without a colon between them two words are one, which is too long.
                if (':' in address.substring(from, to)) continue
                var text = without
                for (at in from until to) {
                    val asked = text.take(at) + address[at] + text.drop(at)
                    text = formatIpInput(text, asked, isV6 = true)
                    assertEquals("$from to $to", asked, text)
                }
                assertEquals(address, text)
            }
        }
    }
}
