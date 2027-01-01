package com.danyt.meerkat.core.links

import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.commonPorts
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.net.usesTls
import com.danyt.meerkat.core.net.webPageAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolLinkTest {
    /** The links in short, to be compared at a glance: "Ports Ping Traceroute Dns Whois". */
    private fun names(links: List<ToolLink>) = links.joinToString(" ") { it.javaClass.simpleName }

    private fun offered(host: String, address: String? = null) = names(hostLinks(host, address))

    @Test
    fun `an address can go where its kind makes sense`() {
        assertEquals("Ports Ping Traceroute Dns Whois", offered("93.184.216.34"))
        // Private, shared, and unique local addresses: nobody registered those.
        listOf("192.168.1.20", "10.0.0.1", "100.64.0.7").forEach {
            assertEquals(it, "Ports Ping Traceroute Dns", offered(it))
        }
        assertEquals("Ping Traceroute Dns", offered("fd00::5"))
        assertEquals("Ping Traceroute Dns Whois", offered("2606:4700::1111"))
        // This device, and an address a device gave itself: no DNS server knows their names.
        assertEquals("Ports Ping Traceroute", offered("127.0.0.1"))
        assertEquals("Ports Ping Traceroute", offered("169.254.10.3"))
        assertEquals("Ping Traceroute", offered("::1"))
    }

    @Test
    fun `addresses that name no single host get nothing`() {
        // Filters answer with the first one for blocked names.
        val addresses = listOf("0.0.0.0", "::", "255.255.255.255", "224.0.0.251", "ff02::fb")
        addresses.forEach { assertEquals(it, "", offered(it)) }
    }

    @Test
    fun `a link-local IPv6 address needs the name of its network, and no other address has one`() {
        assertEquals(
            listOf(ToolLink.Ping("fe80::1%wlan0"), ToolLink.Traceroute("fe80::1%wlan0")),
            hostLinks("fe80::1%wlan0"),
        )
        assertEquals("", offered("fe80::1"))
        assertEquals("", offered("192.168.1.1%wlan0"))
        assertEquals("", offered("2606:4700::1111%wlan0"))
    }

    @Test
    fun `a name can go where names are known`() {
        assertEquals("Ping Traceroute Dns Whois", offered("example.com"))
        assertEquals(ToolLink.Whois("example.com"), hostLinks("example.com.").last())
        // Registries know neither what is below a registered domain, nor local names.
        listOf("www.example.com", "example.co.uk", "nas", "nas.lan", "router.home").forEach {
            assertEquals(it, "Ping Traceroute Dns", offered(it))
        }
        assertEquals("Ping Traceroute", offered("printer.local"))
        assertEquals("Ping Traceroute Dns Whois", offered("bücher.example"))
        // Such names have records, but no address.
        assertEquals("Dns", offered("_sip._tcp.example.com"))
        assertEquals("Dns", offered("_dmarc.example.com"))
        assertEquals("Dns", offered("mail._domainkey.example.com"))
        assertEquals("Ping Traceroute Dns", offered("my_pc.lan"))
    }

    @Test
    fun `what a name is no use for is offered for its address`() {
        assertEquals(
            listOf(
                ToolLink.Ports(Ipv4.parse("93.184.216.34")!!),
                ToolLink.Ping("www.example.com"),
                ToolLink.Traceroute("www.example.com"),
                ToolLink.Dns("www.example.com"),
                ToolLink.Whois("93.184.216.34"),
            ),
            hostLinks("www.example.com", "93.184.216.34"),
        )
        assertEquals("Ping Traceroute Dns", offered("nas.lan", "fd00::5"))
        assertEquals("Ports Ping Traceroute Dns", offered("10.0.0.1", "10.0.0.1"))
    }

    @Test
    fun `text that is no host gets nothing`() {
        val texts = listOf(
            "", ".", " ", "1.2.3", "host name", "a..b", "-rf", "a-.example", "example.com/path", "a".repeat(64),
            List(60) { "abcd" }.joinToString("."), "user@example.com", "example.com:80", "300.1.1.1",
        )
        texts.forEach { assertEquals(it, "", offered(it)) }
    }

    @Test
    fun `records lead to the host in them`() {
        assertEquals(hostLinks("93.184.216.34"), recordLinks(DnsType.A, "93.184.216.34"))
        assertEquals(hostLinks("2606:4700::1111"), recordLinks(DnsType.AAAA, "2606:4700::1111"))
        listOf(DnsType.CNAME, DnsType.NS, DnsType.PTR).forEach {
            assertEquals(hostLinks("ns1.example.com"), recordLinks(it, "ns1.example.com"))
        }
        assertEquals(hostLinks("mail.example.com"), recordLinks(DnsType.MX, "10 mail.example.com"))
        assertEquals(hostLinks("sip.example.com"), recordLinks(DnsType.SRV, "0 5 5060 sip.example.com"))
        // "No mail here", a service that is not there, and names with a space in them.
        assertEquals(emptyList<ToolLink>(), recordLinks(DnsType.MX, "0 "))
        assertEquals(emptyList<ToolLink>(), recordLinks(DnsType.SRV, "0 0 0 ."))
        assertEquals(emptyList<ToolLink>(), recordLinks(DnsType.MX, "10 evil example.com"))
        assertEquals(emptyList<ToolLink>(), recordLinks(DnsType.SRV, "0 5 5060 evil example.com"))
        listOf(DnsType.TXT, DnsType.SOA, DnsType.CAA, null).forEach {
            assertEquals(emptyList<ToolLink>(), recordLinks(it, "example.com"))
        }
    }

    @Test
    fun `a port leads to the tool for what usually listens there`() {
        val host = Ipv4.parse("192.168.1.20")!!
        val at = "192.168.1.20"
        fun tcp(port: Int) = portLink(host, port, Protocol.Tcp)
        fun udp(port: Int) = portLink(host, port, Protocol.Udp)
        assertEquals(ToolLink.Ssh(at, 22), tcp(22))
        assertEquals(ToolLink.Ssh(at, 2222), tcp(2222))
        assertEquals(ToolLink.Telnet(at, 23), tcp(23))
        assertEquals(ToolLink.Dns(server = at), tcp(53))
        assertEquals(ToolLink.Dns(server = at), udp(53))
        assertEquals(ToolLink.Web("http://192.168.1.20/"), tcp(80))
        assertEquals(ToolLink.Web("http://192.168.1.20:8080/"), tcp(8080))
        assertEquals(ToolLink.Web("https://192.168.1.20/"), tcp(443))
        assertEquals(ToolLink.Web("https://192.168.1.20:8443/"), tcp(8443))
        assertEquals(ToolLink.Netcat(at, 25, Protocol.Tcp), tcp(25))
        assertEquals(ToolLink.Netcat(at, 12_345, Protocol.Tcp), tcp(12_345))
        // The same numbers mean something else over UDP.
        listOf(22, 23, 80, 443, 161).forEach { assertEquals(ToolLink.Netcat(at, it, Protocol.Udp), udp(it)) }
        // Nothing here speaks to a mail server behind encryption.
        listOf(465, 993, 8883).forEach { assertNull(tcp(it)) }
    }

    @Test
    fun `netcat is offered for what can also be read as text`() {
        val host = Ipv4.parse("192.168.1.20")!!
        fun netcat(port: Int, protocol: Protocol = Protocol.Tcp) = ToolLink.Netcat("192.168.1.20", port, protocol)
        listOf(22, 23, 80, 8080).forEach { port ->
            val best = portLink(host, port, Protocol.Tcp)
            assertEquals(listOf(best, netcat(port)), portLinks(host, port, Protocol.Tcp))
        }
        // Once is enough.
        assertEquals(listOf(netcat(25)), portLinks(host, 25, Protocol.Tcp))
        assertEquals(listOf(netcat(161, Protocol.Udp)), portLinks(host, 161, Protocol.Udp))
        // Encrypted, or not made to be read.
        assertEquals(listOf(ToolLink.Web("https://192.168.1.20/")), portLinks(host, 443, Protocol.Tcp))
        assertEquals(listOf(ToolLink.Dns(server = "192.168.1.20")), portLinks(host, 53, Protocol.Tcp))
        assertEquals(emptyList<ToolLink>(), portLinks(host, 993, Protocol.Tcp))
    }

    @Test
    fun `encrypted ports lead to a web page or nowhere`() {
        (1..65_535).filter(::usesTls).forEach { port ->
            val link = portLink(Ipv4.parse("10.0.0.1")!!, port, Protocol.Tcp)
            assertTrue("$port", link == null || (link as? ToolLink.Web)?.url.orEmpty().startsWith("https://"))
        }
        // Whatever is called a web server leads to the browser.
        val web = commonPorts(Protocol.Tcp).filter { serviceName(it, Protocol.Tcp).orEmpty().startsWith("HTTP") }
        assertTrue(web.size > 5)
        web.forEach { assertNotNull("$it", webPageAt("10.0.0.1", it)) }
    }

    @Test
    fun `a host in a terminal is found with what stands around it`() {
        fun names(text: String) = textLinks(text).map { it::class.simpleName }
        val all = listOf("Ports", "Ping", "Traceroute", "Dns")
        assertEquals(all, names("192.168.1.10"))
        assertEquals("a port is left off", all, names("192.168.1.10:8080"))
        assertEquals("a prefix too", all, names(" 192.168.1.10/24 "))
        assertEquals(ToolLink.Ping("nas.lan"), textLinks("nas.lan:22").filterIsInstance<ToolLink.Ping>().single())
        assertEquals("2001:db8::1", textLinks("[2001:db8::1]:443").filterIsInstance<ToolLink.Ping>().single().host)
        assertEquals("2001:db8::1", textLinks("2001:db8::1").filterIsInstance<ToolLink.Ping>().single().host)
        val web = textLinks("https://www.example.com:8443/a?b#c")
        assertEquals(ToolLink.Web("https://www.example.com:8443/a?b#c"), web.first())
        assertEquals(ToolLink.Ping("www.example.com"), web.filterIsInstance<ToolLink.Ping>().single())
        listOf("", "word", "two words", "192.168.1", "/etc/hosts", "http://", "a.b c").forEach {
            assertEquals(it, emptyList<ToolLink>(), textLinks(it))
        }
    }
}
