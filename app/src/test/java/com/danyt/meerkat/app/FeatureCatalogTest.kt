package com.danyt.meerkat.app

import com.danyt.meerkat.feature.home.HomeItem
import com.danyt.meerkat.feature.home.HomeTab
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
}
