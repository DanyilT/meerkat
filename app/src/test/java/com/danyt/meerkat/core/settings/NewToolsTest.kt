package com.danyt.meerkat.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NewToolsTest {

    @Test
    fun `a new install marks nothing as new`() {
        val update = reconcileNewTools(listOf("lan", "ports"), layout = null, known = null, fresh = emptySet())
        assertEquals(NewToolsUpdate(null, setOf("lan", "ports"), emptySet()), update)
    }

    @Test
    fun `a new tool is added to the end of a customized dashboard and marked new`() {
        val update = reconcileNewTools(
            built = listOf("lan", "ports", "hotspot"),
            layout = listOf("ports", "ssh", "lan"),
            known = setOf("lan", "ports"),
            fresh = emptySet(),
        )
        val expected = NewToolsUpdate(
            layout = listOf("ports", "ssh", "lan", "hotspot"),
            known = setOf("lan", "ports", "hotspot"),
            fresh = setOf("hotspot"),
        )
        assertEquals(expected, update)
    }

    @Test
    fun `a tool that was already on the dashboard as Soon gets the badge but is not added twice`() {
        val update = reconcileNewTools(
            built = listOf("lan", "ssh"),
            layout = listOf("ssh", "lan"),
            known = setOf("lan"),
            fresh = emptySet(),
        )
        assertEquals(NewToolsUpdate(listOf("ssh", "lan"), setOf("lan", "ssh"), setOf("ssh")), update)
    }

    @Test
    fun `the default dashboard shows working tools before Soon ones`() {
        assertEquals(
            listOf("lan", "tools", "reports", "ssh", "traffic"),
            defaultDashboard(built = listOf("lan", "tools", "reports"), soon = listOf("ssh", "traffic")),
        )
    }

    @Test
    fun `on the default dashboard a new tool goes after the others and before Soon, and stays there`() {
        // SSH has just been finished: it was "Soon", between LAN and Tools in the catalog.
        val update = reconcileNewTools(
            built = listOf("lan", "ssh", "tools"),
            layout = null,
            known = setOf("lan", "tools"),
            fresh = emptySet(),
            soon = listOf("traffic"),
        )
        // The order is saved, so SSH keeps its place once its badge is gone.
        assertEquals(
            NewToolsUpdate(listOf("lan", "tools", "ssh", "traffic"), setOf("lan", "tools", "ssh"), setOf("ssh")),
            update,
        )
    }

    @Test
    fun `a removed tool is never put back`() {
        val known = setOf("lan", "ports")
        assertNull(reconcileNewTools(listOf("lan", "ports"), layout = listOf("lan"), known = known, fresh = emptySet()))
    }

    @Test
    fun `an update from a version without tracking treats the current dashboard as known`() {
        val update = reconcileNewTools(
            built = listOf("lan", "ports", "hotspot"),
            layout = listOf("lan", "ports", "ssh"),
            known = null,
            fresh = emptySet(),
        )
        val expected = NewToolsUpdate(
            layout = listOf("lan", "ports", "ssh", "hotspot"),
            known = setOf("lan", "ports", "hotspot"),
            fresh = setOf("hotspot"),
        )
        assertEquals(expected, update)
    }

    private val tabs = mapOf(
        "nearby" to listOf("nearby?tab=wifi", "nearby?tab=nfc"),
        "tools" to listOf("tools/ping", "tools/dns"),
    )

    @Test
    fun `on a fresh install no tab is new`() {
        assertEquals(NewTabsUpdate(tabs.values.flatten().toSet(), emptySet()), reconcileNewTabs(tabs, null, null))
    }

    @Test
    fun `when tabs are first tracked only those of a new tool are new`() {
        val update = reconcileNewTabs(tabs, knownTools = setOf("lan", "nearby"), knownTabs = null)
        assertEquals(setOf("tools/ping", "tools/dns"), update?.added)
        assertEquals(tabs.values.flatten().toSet(), update?.known)
    }

    @Test
    fun `a tab added to a known tool is new, and nothing changes once it is known`() {
        val known = setOf("nearby?tab=wifi", "nearby?tab=nfc", "tools/ping")
        val update = reconcileNewTabs(tabs, knownTools = setOf("nearby", "tools"), knownTabs = known)
        assertEquals(NewTabsUpdate(known + "tools/dns", setOf("tools/dns")), update)
        assertNull(reconcileNewTabs(tabs, setOf("nearby", "tools"), known + "tools/dns"))
    }
}
