package com.danyt.meerkat.feature.tools

import com.danyt.meerkat.core.net.DnsType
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
        assertEquals(DnsUiState("example.com", server = DnsServerChoice.Quad9), DnsUiState.of("example.com", "9.9.9.9"))
    }
}
