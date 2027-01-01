package com.danyt.meerkat.app

import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.feature.home.HomeItem
import com.danyt.meerkat.feature.home.HomeTab
import com.danyt.meerkat.feature.tools.ToolGroup
import com.danyt.meerkat.feature.tools.ToolsTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureCatalogTest {
    @Test
    fun `tools still to come are listed after all that work`() {
        val built = Features.map { it.built }
        assertEquals(built.sortedDescending(), built)
        assertEquals(Features.size, Features.map { it.route }.distinct().size)
    }

    @Test
    fun `the tools of a section stand together`() {
        val groups = ToolsTab.entries.map { it.group }
        assertEquals(groups.sorted(), groups)
        assertEquals(ToolGroup.entries, groups.distinct())
    }

    @Test
    fun `a link leads to a screen of the catalog, with every field in its place`() {
        // Stands in for Uri.encode, and shows that each value is encoded, once.
        val encode = { text: String -> text.replace("%", "%25") }
        val host = Ipv4.parse("192.168.1.20")!!
        val routes = mapOf(
            ToolLink.Ports(host) to "ports?host=192.168.1.20",
            ToolLink.Ping("fe80::1%wlan0") to "tools/ping?host=fe80::1%25wlan0",
            ToolLink.Traceroute("nas.lan") to "tools/traceroute?host=nas.lan",
            ToolLink.Dns("example.com") to "tools/dns?host=example.com",
            ToolLink.Dns(server = "192.168.1.1") to "tools/dns?server=192.168.1.1",
            ToolLink.Whois("example.com") to "tools/whois?host=example.com",
            ToolLink.Ssh("192.168.1.20", 2222) to "ssh/host?host=192.168.1.20&port=2222",
            ToolLink.Telnet("192.168.1.20", 23) to "tools/telnet?host=192.168.1.20&port=23",
            ToolLink.Netcat("192.168.1.20", 161, Protocol.Udp) to
                "tools/netcat?host=192.168.1.20&port=161&protocol=Udp",
            ToolLink.Web("http://192.168.1.20/") to null,
        )
        assertEquals(routes, routes.mapValues { (link, _) -> Routes.link(link, encode) })
        val screens = Features.flatMap { feature -> feature.tabs.map(feature::routeOf) + feature.route }
        val linked = routes.values.filterNotNull().map { it.substringBefore('?') }
        assertEquals(emptyList<String>(), linked - screens.toSet() - Routes.SSH_HOST)
    }

    @Test
    fun `a tool has a badge when it or one of its tabs is new, but not before it works`() {
        val icon = Features.first().icon
        val tabs = listOf("tools/ping", "tools/netcat").map { HomeTab(it, title = 0, icon) }
        val tools = HomeItem("tools", title = 0, subtitle = 0, icon, built = true, tabs = tabs)
        assertFalse(tools.withBadges(setOf("lan")).isNew)
        assertTrue(tools.withBadges(setOf("tools")).isNew)
        val withNewTab = tools.withBadges(setOf("tools/netcat"))
        assertTrue(withNewTab.isNew)
        assertEquals(listOf(false, true), withNewTab.tabs.map { it.isNew })
        assertFalse(tools.copy(built = false).withBadges(setOf("tools", "tools/ping")).isNew)
    }

    @Test
    fun `the search knows every tool that works, and every part of one`() {
        val tools = Features.filter { it.built }.flatMap { tool -> listOf(tool.route) + tool.tabs.map(tool::routeOf) }
        val found = SearchPlaces.filterNot { it.isSetting }.map { it.route }
        assertEquals(tools + Routes.SSH_KEYS, found)
    }

    @Test
    fun `nothing can be found twice`() {
        assertEquals(SearchPlaces.size, SearchPlaces.distinctBy { it.route to it.title }.size)
        assertEquals("Each has words of its own", SearchPlaces.size, SearchPlaces.distinctBy { it.words }.size)
    }
}
