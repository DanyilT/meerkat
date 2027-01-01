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

    @Test
    fun `a tap in a terminal is about addresses and domains`() {
        fun host(text: String) = tappedUse(text)?.tools?.filterIsInstance<ToolLink.Ping>()?.singleOrNull()?.host
        listOf(
            "192.168.1.10", "fe80::1%wlan0", "example.com", "dns.google", "one.one.one.one", "nas.lan", "printer.local",
            "router.home.arpa", "get.example.sh", "www.example.co.uk", "www.example.md", "пример.рф",
            "xn--bcher-kva.example.xn--p1ai",
        ).forEach { assertEquals(it, it, host(it)) }
        assertEquals("example.com", host("example.com:443"))
        assertEquals("example.com", host("example.com."))
        assertEquals("10.0.0.5", host("10.0.0.5/24"))
        assertEquals("2001:db8::1", host("[2001:db8::1]:53"))
    }

    @Test
    fun `a web address is for the browser alone`() {
        listOf("https://example.com/notes.txt", "http://10.0.0.1:8080", "HTTPS://a.com").forEach {
            assertEquals(WordUse(ToolLink.Web(it), emptyList()), tappedUse(it))
            assertEquals(WordUse(ToolLink.Web(it), emptyList()), selectedUse(" $it\n"))
        }
    }

    @Test
    fun `a host has the page that is most likely there`() {
        fun page(text: String) = tappedUse(text)?.page?.url
        assertEquals("https://example.com/", page("example.com"))
        assertEquals("https://example.com/", page("example.com."))
        assertEquals("https://example.com/a/b?c=1", page("example.com/a/b?c=1"))
        assertEquals("http://192.168.1.1/", page("192.168.1.1"))
        assertEquals("http://8.8.8.8/", page("8.8.8.8"))
        assertEquals("http://nas.lan/", page("nas.lan"))
        assertEquals("http://nas.lan:8080/", page("nas.lan:8080"))
        assertEquals("https://10.0.0.1:8443/", page("10.0.0.1:8443"))
        assertEquals("http://10.0.0.1:12345/", page("10.0.0.1:12345"))
        assertEquals("there is no page on the port of SSH", "http://nas.lan/", page("nas.lan:22"))
        assertEquals("nor on that of DNS with encryption", "http://1.1.1.1/", page("1.1.1.1:853"))
        assertEquals("http://10.0.0.1/", page("10.0.0.1:0"))
        assertEquals("http://[2001:db8::1]/", page("2001:db8::1"))
        assertEquals("https://[2001:db8::1]/", page("[2001:db8::1]:443"))
        listOf(
            "10.0.0.0/24", "10.0.0.0/255.255.255.0", "fe80::1%wlan0", "0.0.0.0", "224.0.0.251", "_sip._tcp.example.com",
            "00:00:5E:00:53:01",
        ).forEach { assertNull(it, page(it)) }
    }

    @Test
    fun `a network or a range can be scanned`() {
        fun tools(text: String) = tappedUse(text)?.tools
        listOf("192.168.1.0/24", "192.168.1.10-192.168.1.20", "10.0.0.1-50").forEach {
            assertEquals(listOf(ToolLink.Lan(it)), tools(it))
            assertEquals(null, tappedUse(it)?.page)
        }
        // The registries know the public ones, also those that are too large for a scan.
        assertEquals(listOf(ToolLink.Lan("203.0.112.0/24"), ToolLink.Whois("203.0.112.0")), tools("203.0.112.0/24"))
        assertEquals(listOf(ToolLink.Whois("8.0.0.0")), tools("8.0.0.0/8"))
        assertEquals(listOf(ToolLink.Whois("2620:fe::")), tools("2620:fe::/48"))
        // Other ways to write them.
        assertEquals(listOf(ToolLink.Lan("192.168.1.10-192.168.1.20")), tools("192.168.1.10 - 192.168.1.20"))
        assertEquals(listOf(ToolLink.Lan("10.1.0.0/20")), tools("10.1.0.0/255.255.240.0"))
        // A device, with the network it is in.
        assertEquals(listOf(ToolLink.Lan("192.168.1.23/24")) + hostLinks("192.168.1.23"), tools("192.168.1.23/24"))
        assertEquals(hostLinks("192.168.1.23"), tools("192.168.1.23/32"))
        assertEquals(hostLinks("2001:db8::5"), tools("2001:db8::5/64"))
    }

    @Test
    fun `what can only be copied is not for a tap`() {
        listOf(
            "0.0.0.0", "255.255.255.255", "224.0.0.251", "fe80::1", "fe80::1/64", "10.0.0.0/8", "::", "0.0.0.0/0",
            "224.0.0.0/24", "0.0.0.0/24", "10.0.0.0/255.0.0.0",
            "00:00:5E:00:53:01", "00-00-5e-00-53-01", "0000.5e00.53ab",
        ).forEach {
            assertNull(it, tappedUse(it))
            assertNull(it, selectedUse(it))
        }
    }

    @Test
    fun `other words with a dot in them are only words`() {
        listOf(
            "", ".", "..", "help", "notes.txt", "README.md", "build.sh", "libc.so", "id_rsa.pub", "network.target",
            "meerkat-0.1.3.zip", "foo.test.py", "www.conf", "www.tar.gz", "/etc/resolv.conf", "./run.sh",
            "www.access.log", "docs/ideas.md", "1.2.3", "17.0", "v0.1.3", "e.g.", "3.5ms", "com.example.app",
            "com.google.android", "ro.build.id", "ro.product.model", "persist.sys.timezone", "Math.random",
            "Meerkat.", "...", "example.com,",
            "512719dabcde", "12:30:45", "a@example.com", "-rw-r--r--",
        ).forEach { assertNull(it, tappedUse(it)) }
    }
}
