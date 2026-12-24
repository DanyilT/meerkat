package com.danyt.meerkat.feature.ssh

import com.danyt.meerkat.core.ssh.SshHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SshHostUiStateTest {
    private fun form(host: String, user: String = "", port: String = "22") =
        SshHostUiState(SshHost("a", host = host, user = user), port)

    @Test
    fun `a whole address in the host field fills in the others`() {
        assertEquals("admin@nas:2222", form("ssh://admin@nas:2222").complete().address)
        assertEquals("me@192.168.1.1:2222", form("192.168.1.1:2222", user = "me").complete().address)
        assertEquals("me@nas:2200", form(" nas ", user = " me ", port = "2200").complete().address)
        assertEquals("admin@nas", form("admin@nas", user = "me").complete().address)
    }

    @Test
    fun `needs a host, a user, and a port`() {
        assertTrue(form("admin@nas").isValid)
        assertTrue(form("nas", user = "me").isValid)
        assertFalse(form("nas").isValid)
        assertFalse(form("", user = "me").isValid)
        assertFalse(form("nas", user = "me", port = "0").isValid)
        assertFalse(form("nas", user = "me", port = "").isValid)
    }

    @Test
    fun `the command for a server survives quotes in a key's name`() {
        val command = authorizeCommand("ssh-ed25519 AAAA it's mine")
        assertTrue(command, "printf '\\n%s\\n' 'ssh-ed25519 AAAA it'\\''s mine' >> ~/.ssh/authorized_keys" in command)
    }
}
