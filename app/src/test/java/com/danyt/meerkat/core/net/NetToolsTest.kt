package com.danyt.meerkat.core.net

import java.net.IDN
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NetToolsTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun namesInOtherScripts() {
        assertEquals("xn--mnchen-3ya.de", asciiName("münchen.de", IDN::toASCII))
        assertThrows(UnknownHostException::class.java) { asciiName("ü..de") { null } }
        // Names in ASCII stay as they are, also those that are no host names.
        assertEquals("_sip._tcp.Example.com.", asciiName("_sip._tcp.Example.com.") { error("Not needed") })
    }

    @Test
    fun pingStatistics() {
        val replies = listOf(
            PingReply(1, 10.0),
            PingReply(2, null, failure = PingFailure.Timeout),
            PingReply(3, 14.0),
            PingReply(4, 12.0),
        )
        val stats = PingStats.of(replies)
        assertEquals(4, stats.sent)
        assertEquals(3, stats.received)
        assertEquals(25.0, stats.lossPercent, 0.001)
        assertEquals(10.0, stats.min!!, 0.001)
        assertEquals(12.0, stats.average!!, 0.001)
        assertEquals(14.0, stats.max!!, 0.001)
        // Differences between replies that arrived: 4 and 2.
        assertEquals(3.0, stats.jitter!!, 0.001)
        assertNull(PingStats.of(emptyList()).average)
        assertEquals(0.0, PingStats.of(emptyList()).lossPercent, 0.0)
    }

    @Test
    fun echoReplies() {
        val v4 = bytes(0, 0, 0, 0, 0x12, 0x34, 0x00, 0x07)
        assertEquals(7, echoReplySequence(v4, v4.size, v6 = false))
        // An echo request (type 8) is not a reply.
        assertNull(echoReplySequence(bytes(8, 0, 0, 0, 0, 0, 0, 7), 8, v6 = false))
        val v6 = bytes(129, 0, 0, 0, 0, 0, 0x01, 0x02)
        assertEquals(258, echoReplySequence(v6, v6.size, v6 = true))
        assertNull(echoReplySequence(v4, 4, v6 = false))
        assertEquals(128, icmpv6EchoRequest(5)[0].toInt() and 0xFF)
    }

    @Test
    fun routerErrors() {
        // sock_extended_err: errno, origin ICMP (2), type 11 (time exceeded), code, pad, info, data; then
        // sockaddr_in: family, port, address 10.0.0.1.
        val timeExceeded = bytes(113, 0, 0, 0, 2, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0) +
            bytes(2, 0, 0, 0, 10, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0)
        val error = parseExtendedError(timeExceeded, v6 = false)!!
        assertEquals(InetAddress.getByName("10.0.0.1"), error.offender)
        assertEquals(false, error.unreachable)
        val unreachable = timeExceeded.copyOf().also { it[5] = 3 }
        assertEquals(true, parseExtendedError(unreachable, v6 = false)!!.unreachable)
        // Not from ICMP (origin 1, local): ignored.
        assertNull(parseExtendedError(timeExceeded.copyOf().also { it[4] = 1 }, v6 = false))
        assertNull(parseExtendedError(bytes(1, 2, 3), v6 = false))
    }

    @Test
    fun systemPingOutput() {
        val target = InetAddress.getByName("8.8.8.8")
        val output = "PING 8.8.8.8 (8.8.8.8) 56(84) bytes of data.\nFrom 192.168.1.1 icmp_seq=1 Time to live exceeded\n"
        val hop = parseSystemPing(output, target)!!
        assertEquals(InetAddress.getByName("192.168.1.1"), hop.from)
        assertEquals(false, hop.reached)
        val end = parseSystemPing("64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=12.4 ms\n", target)!!
        assertEquals(true, end.reached)
        assertEquals(12.4, end.millis!!, 0.001)
        assertNull(parseSystemPing("1 packets transmitted, 0 received, 100% packet loss", target))
    }

    @Test
    fun dnsAnswerWithSeveralTypes() {
        // Header: id, flags (answer, NOERROR), 1 question, 3 answers, 0 authority, 0 additional.
        val header = bytes(0x12, 0x34, 0x81, 0x80, 0, 1, 0, 3, 0, 0, 0, 0)
        val name = bytes(7) + "example".toByteArray() + bytes(3) + "com".toByteArray() + bytes(0)
        val question = name + bytes(0, 15, 0, 1)
        // Answers refer back to the name at offset 12 with a pointer (0xC00C).
        val a = bytes(0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0x0E, 0x10, 0, 4, 93, 184, 216, 34)
        val mxData = bytes(0, 10) + bytes(4) + "mail".toByteArray() + bytes(0xC0, 0x0C)
        val mx = bytes(0xC0, 0x0C, 0, 15, 0, 1, 0, 0, 0, 60, 0, mxData.size) + mxData
        val txtData = bytes(5) + "hello".toByteArray() + bytes(6) + " world".toByteArray()
        val txt = bytes(0xC0, 0x0C, 0, 16, 0, 1, 0, 0, 0, 60, 0, txtData.size) + txtData
        val answer = parseDnsAnswer(header + question + a + mx + txt)!!
        assertEquals(0, answer.code)
        assertEquals(listOf("93.184.216.34", "10 mail.example.com", "hello world"), answer.answers.map { it.value })
        assertEquals("example.com", answer.answers[0].name)
        assertEquals(3600L, answer.answers[0].ttl)
        assertEquals(DnsType.MX, DnsType.of(answer.answers[1].type))
    }

    @Test
    fun dnsNoSuchName() {
        val header = bytes(0, 1, 0x81, 0x83, 0, 0, 0, 0, 0, 0, 0, 0)
        val answer = parseDnsAnswer(header)!!
        assertEquals(3, answer.code)
        assertTrue(answer.answers.isEmpty())
        assertNull(parseDnsAnswer(bytes(1, 2, 3)))
    }

    @Test
    fun reverseNames() {
        assertEquals("4.3.2.1.in-addr.arpa", reverseLookupName("1.2.3.4"))
        val v6 = reverseLookupName("2001:db8::1")!!
        assertTrue(v6.startsWith("1.0.0.0."))
        assertTrue(v6.endsWith(".8.b.d.0.1.0.0.2.ip6.arpa"))
        assertNull(reverseLookupName("example.com"))
    }

    @Test
    fun macAddresses() {
        val mac = bytes(0xAA, 0xBB, 0xCC, 0x01, 0x02, 0x03)
        assertArrayEquals(mac, parseMac("AA:BB:CC:01:02:03"))
        assertArrayEquals(mac, parseMac("aa-bb-cc-01-02-03"))
        assertArrayEquals(mac, parseMac("aabb.cc01.0203"))
        assertArrayEquals(mac, parseMac(" AABBCC010203 "))
        assertNull(parseMac("AA:BB:CC:01:02"))
        assertNull(parseMac("GG:BB:CC:01:02:03"))
        assertEquals("AA:BB:CC:01:02:03", formatMac(mac))
    }

    @Test
    fun magicPacketLayout() {
        val mac = bytes(1, 2, 3, 4, 5, 6)
        val packet = magicPacket(mac)
        assertEquals(102, packet.size)
        assertTrue(packet.take(6).all { it == 0xFF.toByte() })
        assertArrayEquals(mac, packet.copyOfRange(6, 12))
        assertArrayEquals(mac, packet.copyOfRange(96, 102))
    }

    @Test
    fun macTyping() {
        // Typing digit by digit: a colon follows each pair.
        var text = ""
        "aabbcc010203".forEach { text = formatMacInput(text, text + it) }
        assertEquals("AA:BB:CC:01:02:03", text)
        // A colon typed by hand after an added one changes nothing.
        assertEquals("AA:", formatMacInput("AA:", "AA::"))
        // Letters that are not hex, and a thirteenth digit, are refused.
        assertEquals("AA:B", formatMacInput("AA:B", "AA:Bg").let { formatMacInput("AA:B", it) })
        assertEquals("AA:BB:CC:01:02:03", formatMacInput("AA:BB:CC:01:02:03", "AA:BB:CC:01:02:034"))
        // A pasted address in another form is regrouped.
        assertEquals("AA:BB:CC:DD:EE:FF", formatMacInput("", "aa-bb-cc-dd-ee-ff"))
        // Deleting the added colon leaves the pair.
        assertEquals("AA:BB", formatMacInput("AA:BB:", "AA:BB"))
    }

    @Test
    fun whoisQueries() {
        assertEquals("example.com", whoisQuery(" https://Example.com/path?x=1 "))
        assertEquals("example.com", whoisQuery("user@example.com"))
        assertEquals("8.8.8.8", whoisQuery("8.8.8.8"))
        assertEquals("2001:db8::1", whoisQuery("2001:DB8::1"))
        assertEquals("xn--mnchen-3ya.de", whoisQuery("https://münchen.de/", IDN::toASCII))
        assertNull(whoisQuery("ü..de") { throw UnknownHostException(it) })
        assertNull(whoisQuery("  "))
        assertNull(whoisQuery("two words"))
    }

    @Test
    fun whoisReferralsAndFields() {
        val iana = "% IANA WHOIS server\nrefer:        whois.verisign-grs.com\n\ndomain:       COM\n"
        assertEquals("whois.verisign-grs.com", referral(iana))
        val registry = """
            Domain Name: EXAMPLE.COM
            Registrar WHOIS Server: whois.example-registrar.com
            Registrar: Example Registrar, Inc.
            Creation Date: 1995-08-14T04:00:00Z
            Registry Expiry Date: 2026-08-13T04:00:00Z
            Domain Status: clientDeleteProhibited https://icann.org/epp#clientDeleteProhibited
            Name Server: A.IANA-SERVERS.NET
            Name Server: B.IANA-SERVERS.NET
            DNSSEC: signedDelegation
        """.trimIndent()
        assertEquals("whois.example-registrar.com", referral(registry))
        val fields = whoisFields(registry)
        assertEquals(listOf("EXAMPLE.COM"), fields[WhoisField.Domain])
        assertEquals(listOf("Example Registrar, Inc."), fields[WhoisField.Registrar])
        assertEquals(listOf("2026-08-13T04:00:00Z"), fields[WhoisField.Expires])
        assertEquals(listOf("a.iana-servers.net", "b.iana-servers.net"), fields[WhoisField.NameServers])
        val network = "NetRange:       8.8.8.0 - 8.8.8.255\nCIDR:           8.8.8.0/24\nNetName:        GOGL\n" +
            "OrgName:        Google LLC\nCountry:        US\n"
        val net = whoisFields(network)
        assertEquals(listOf("8.8.8.0 - 8.8.8.255", "8.8.8.0/24"), net[WhoisField.Range])
        assertEquals(listOf("Google LLC"), net[WhoisField.Organisation])
        assertNull(referral("% no referral here"))
    }

    @Test
    fun numericAddressesParseWithoutALookup() {
        assertEquals("192.168.1.10", (parseNumericAddress(" 192.168.1.10 ") as Inet4Address).hostAddress)
        val v6 = parseNumericAddress("fe80::1") as Inet6Address
        val expected = ByteArray(16).apply {
            this[0] = 0xfe.toByte()
            this[1] = 0x80.toByte()
            this[15] = 1
        }
        assertArrayEquals(expected, v6.address)
        assertEquals(
            parseNumericAddress("2001:db8::8:800:200c:417a"),
            parseNumericAddress("2001:DB8:0:0:8:800:200C:417A"),
        )
        assertArrayEquals(ByteArray(16), parseNumericAddress("::")?.address)
        // An IPv4 address mapped into IPv6 comes back as the IPv4 address.
        assertEquals("10.0.0.1", parseNumericAddress("::ffff:10.0.0.1")?.hostAddress)
        // Anything else is refused, never resolved as a host name.
        for (text in listOf(
            "", "192.168.1", "999.1.1.1", "1.2.3.", "example.com", "1::2::3", "12345::1",
            "1:2:3:4:5:6:7:8:9", "1:2:3:4:5:6:7", "fe80::1%wlan0", "1.2.3.4::", "g::1",
        )) {
            assertNull(text, parseNumericAddress(text))
        }
    }

    @Test
    fun pingTotalsCountEveryReply() {
        val replies = listOf(
            PingReply(1, 10.0),
            PingReply(2, null, failure = PingFailure.Timeout),
            PingReply(3, 14.0),
            PingReply(4, 11.0),
        )
        val tally = replies.fold(PingTally()) { sum, reply -> sum + reply }
        assertEquals(PingStats.of(replies), tally.stats)
        assertEquals(4, tally.stats.sent)
        assertEquals(3, tally.stats.received)
        assertEquals(10.0, tally.stats.min!!, 0.0)
        assertEquals(14.0, tally.stats.max!!, 0.0)
        // Changes between consecutive replies: 4 and 3.
        assertEquals(3.5, tally.stats.jitter!!, 0.0)
    }
}
