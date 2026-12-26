package com.danyt.meerkat.core.ssh

import java.security.AlgorithmParameters
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SshFormatsTest {
    // Made with ssh-keygen.
    private val ed25519 = "AAAAC3NzaC1lZDI1NTE5AAAAIGsYFhB3Y0GVZ2Y3o0Fq1Hkq0Q3p0Vh6eF7cXv1mZqKJ"

    @Test
    fun `names a key by its type and length`() {
        val key = decodeKey(ed25519)!!
        assertEquals("ssh-ed25519", keyTypeOf(key))
        assertEquals("Ed25519", keyLabelOf(key))
        assertEquals("ssh-ed25519 $ed25519 my phone", publicKeyLine(key, " my\nphone‮".replace("\n", " ")))
        assertEquals("ssh-ed25519 $ed25519", publicKeyLine(key, ""))
        assertEquals("RSA 3072", keyLabelOf(JschLibrary().createKey(SshKeyKind.Rsa).publicKey))
        val ecdsa = text("ecdsa-sha2-nistp256") + text("nistp256") + text("x")
        assertEquals("ECDSA 256", keyLabelOf(ecdsa))
        assertEquals("?", keyLabelOf(byteArrayOf(1, 2, 3)))
        assertEquals("RSA", keyLabelOf(text("ssh-rsa")))
    }

    @Test
    fun `takes only what is a key`() {
        assertArrayEquals(decodeKey(ed25519), decodeKey(encodeKey(decodeKey(ed25519)!!)))
        for (wrong in listOf("", "AAAA", "not base64!", "////////", encodeKey(text("")), encodeKey(text("a b")))) {
            assertNull(wrong, decodeKey(wrong))
        }
    }

    @Test
    fun `writes an address the way ssh does`() {
        assertEquals("me@nas.lan", sshAddress("me", "nas.lan", 22))
        assertEquals("me@nas.lan:2222", sshAddress("me", "nas.lan", 2222))
        assertEquals("me@fe80::1", sshAddress("me", "fe80::1", 22))
        assertEquals("me@[fe80::1]:2222", sshAddress("me", "fe80::1", 2222))
        assertEquals("nas", sshAddress("", "nas", 22))
    }

    @Test
    fun `takes a pasted address apart`() {
        fun parts(text: String) = parseTypedServer(text).run { listOf(host, user, port) }
        assertEquals(listOf("nas.lan", null, null), parts(" nas.lan "))
        assertEquals(listOf("192.168.1.1", "admin", null), parts("admin@192.168.1.1"))
        assertEquals(listOf("nas", "admin", 2222), parts("ssh://admin@nas:2222/"))
        assertEquals(listOf("nas", "admin", null), parts("ssh admin@nas"))
        assertEquals(listOf("nas", "admin", 2222), parts("ssh -p 2222 admin@nas"))
        assertEquals(listOf("nas", "admin", 2222), parts("ssh admin@nas -p2222 uptime"))
        assertEquals(listOf("nas", "admin", 2222), parts("ssh -v -i ~/.ssh/id -l admin -tt nas -p 2222"))
        assertEquals(listOf("nas", "admin", 2222), parts("ssh -vp 2222 admin@nas"))
        assertEquals(listOf("nas", "admin", 2222), parts("ssh -4Cp2222 -tl admin nas"))
        assertEquals(listOf("", null, 22), parts("ssh -p 22"))
        assertEquals(listOf("ssh", null, null), parts("ssh"))
        assertEquals(listOf("nas", "admin", null), parts("ssh://admin:secret@nas"))
        assertEquals(listOf("fe80::1", null, null), parts("fe80::1"))
        assertEquals(listOf("fe80::1", "me", 22), parts("me@[fe80::1]:22"))
        assertEquals(listOf("fe80::1", null, null), parts("[fe80::1]"))
        assertEquals(listOf("nas", null, null), parts("nas:99999"))
        assertEquals(listOf("192.168.1.1", null, 2222), parts("192.168.1.1:2222"))
        assertEquals(listOf("fe80::1", null, 2222), parts("[fe80::1]:2222"))
        assertEquals(listOf("nas", null, null), parts("nas:"))
        assertEquals(listOf("fe80::", null, null), parts("fe80::"))
        assertEquals(listOf("", null, null), parts(""))
    }

    @Test
    fun `text from a server cannot hide anything`() {
        assertEquals("Hello\nworld", "Hello\r\n\u001B‮world\u0007".fromServer())
        assertEquals("ab", "abc".fromServer(maxLength = 2))
    }

    @Test
    fun `knows the numbers behind the names of curves`() {
        // Called the way Java does it, which only a class of the same package or an heir can.
        class Asked : AlgorithmParameters(NistCurves(), null, "EC")
        for (name in listOf("secp256r1", "secp384r1", "secp521r1")) {
            val expected = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec(name)) }
                .getParameterSpec(ECParameterSpec::class.java)
            val curve = Asked().apply { init(ECGenParameterSpec(name)) }.getParameterSpec(ECParameterSpec::class.java)
            assertEquals(expected.order, curve.order)
            assertEquals(expected.curve, curve.curve)
            assertEquals(expected.generator, curve.generator)
        }
    }

    private fun text(text: String) = byteArrayOf(0, 0, 0, text.length.toByte()) + text.toByteArray()

    @Test
    fun `the command for a server survives quotes in a key's name`() {
        val command = authorizeCommand("ssh-ed25519 AAAA it's mine")
        assertTrue(command, "printf '\\n%s\\n' 'ssh-ed25519 AAAA it'\\''s mine' >> ~/.ssh/authorized_keys" in command)
    }
}
