package com.danyt.meerkat.feature.tools

import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.settings.DnsServer
import org.junit.Assert.assertEquals
import org.junit.Test

class DnsUiStateTest {
    @Test
    fun `a link fills in the question or the server`() {
        assertEquals(DnsUiState(), DnsUiState.of(name = null, server = null))
        assertEquals(DnsUiState(name = "example.com"), DnsUiState.of("example.com", server = null))
        // An address is asked for its name.
        listOf("192.168.1.20", "2606:4700::1111").forEach {
            assertEquals(DnsUiState(name = it, type = DnsType.PTR), DnsUiState.of(it, server = null))
        }
        assertEquals(
            DnsUiState(server = DnsServerChoice.Custom, customServer = "192.168.1.1"),
            DnsUiState.of(name = null, server = "192.168.1.1"),
        )
        // One of those on the list is picked there.
        val quad9 = DnsServerChoice.Listed(DnsServer("9.9.9.9", "Quad9"))
        assertEquals(DnsUiState("example.com", server = quad9), DnsUiState.of("example.com", "9.9.9.9"))
        val own = DnsServer("192.168.1.1", "Router")
        assertEquals(
            DnsUiState(server = DnsServerChoice.Listed(own)),
            DnsUiState.of(name = null, server = "192.168.1.1", saved = listOf(own)),
        )
    }

    @Test
    fun `the chosen server follows the changes of the list`() {
        val home = DnsServer("192.168.1.5", "Pi-hole")
        val work = DnsServer("10.0.0.53", "Work")
        val chosen = DnsServerChoice.Listed(home)
        val old = listOf(work, home)
        // Others come and go.
        assertEquals(chosen, chosen.follow(old, listOf(home)))
        assertEquals(chosen, chosen.follow(old, old + DnsServer("9.9.9.10")))
        // It has moved, or has another name.
        val moved = home.copy(address = "192.168.1.6")
        assertEquals(DnsServerChoice.Listed(moved), chosen.follow(old, listOf(work, moved)))
        val named = home.copy(name = "Home")
        assertEquals(DnsServerChoice.Listed(named), chosen.follow(old, listOf(work, named)))
        // It is gone.
        assertEquals(DnsServerChoice.Network, chosen.follow(old, listOf(work)))
        // Nobody can take these away.
        val quad9 = DnsServerChoice.Listed(DnsServer("9.9.9.9", "Quad9"))
        listOf(quad9, DnsServerChoice.Custom, DnsServerChoice.Network).forEach {
            assertEquals(it, it.follow(old, emptyList()))
        }
    }
}
