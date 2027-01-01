package com.danyt.meerkat.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordInTest {
    /** The word of [text] at the sign "^", which is not part of it. */
    private fun word(text: String): String? {
        val at = text.indexOf('^')
        val plain = text.removeRange(at, at + 1)
        return wordIn(plain, at)?.let { plain.substring(it) }
    }

    @Test
    fun `a word ends at blanks, quotes, and brackets`() {
        assertEquals("192.168.1.10", word("host 192.1^68.1.10 up"))
        assertEquals("/etc/hosts", word("^/etc/hosts"))
        assertEquals("fe80::1%wlan0", word("(fe80::1%wlan^0)"))
        assertEquals("nas.lan", word("name=^nas.lan;"))
        assertNull(word("one ^ two"))
        assertNull(word("a^=b"))
    }

    @Test
    fun `a web address is one word with all its signs`() {
        val address = "https://example.com/a?id=5&list=(1,2)#top"
        assertEquals(address, word("see https://example.com/a?id=^5&list=(1,2)#top."))
        assertEquals(address, word("^$address"))
        assertEquals("http://10.0.0.1:8080", word("(http://10.0^.0.1:8080)"))
        assertEquals("the end of the sentence is not part of it", "http://a.com/x", word("Is it http://a.^com/x?"))
        assertEquals("and what stands next to it is no address", "see", word("s^ee http://a.com"))
    }

    /** The same for a host. */
    private fun host(text: String): String? {
        val at = text.indexOf('^')
        val plain = text.removeRange(at, at + 1)
        return wordIn(plain, at)?.let { hostIn(plain, it) }?.takeIf { at in it }?.let { plain.substring(it) }
    }

    @Test
    fun `a host does not take along the signs around it`() {
        assertEquals("192.168.1.1", host("From 192.^168.1.1: icmp_seq=1"))
        assertEquals("1.1.1.1", host("dig @1.1^.1.1 example.com"))
        assertEquals("1.1.1.1", host("SERVER: 1.^1.1.1#53(1.1.1.1)"))
        assertEquals("example.com", host("Did you mean exam^ple.com?"))
        assertEquals("fe80::", host("via ^fe80::, then"))
        assertEquals("2001:db8::1", host("[2001:^db8::1]:443"))
        assertEquals("nas.lan:22", host("nas.^lan:22"))
        assertNull("the sign itself is no host", host("192.168.1.1^: up"))
        assertNull(host("one ^ two"))
    }
}
