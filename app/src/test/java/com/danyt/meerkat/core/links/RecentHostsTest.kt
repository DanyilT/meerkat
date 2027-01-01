package com.danyt.meerkat.core.links

import com.danyt.meerkat.core.storage.SealedText
import com.danyt.meerkat.core.storage.Sealer
import java.io.File
import java.security.GeneralSecurityException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecentHostsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var isLocked = false
    private val keeps = MutableStateFlow(true)

    /** Turns the bytes around, so that the file cannot be read as it is. */
    private val sealer = object : Sealer {
        override fun seal(plain: ByteArray) = plain.reversedArray()
        override fun open(sealed: ByteArray): ByteArray {
            if (isLocked) throw GeneralSecurityException("Not now")
            return sealed.reversedArray()
        }
    }

    private val file by lazy { File(folder.root, "hosts") }

    /** Deleting goes on by itself, whoever has asked for it. */
    private suspend fun awaitDeleted() = withTimeout(5_000) { while (file.exists()) delay(5) }

    /** What is there after the app was started again. */
    private fun opened() = RecentHosts(SealedText(file, sealer), CoroutineScope(Dispatchers.Unconfined), keeps)

    @Test
    fun `the last one comes first, and each only once`() = runBlocking {
        val recent = opened()
        listOf("example.com", "192.168.1.1", " EXAMPLE.com. ").forEach { recent.add(it) }
        assertEquals(listOf("EXAMPLE.com", "192.168.1.1"), recent.hosts.value)
        val again = opened()
        assertEquals("Not before they are read", emptyList<String>(), again.hosts.value)
        again.load()
        assertEquals(listOf("EXAMPLE.com", "192.168.1.1"), again.hosts.value)
    }

    @Test
    fun `only twelve are kept`() = runBlocking {
        val recent = opened()
        (1..15).forEach { recent.add("10.0.0.$it") }
        assertEquals((15 downTo 4).map { "10.0.0.$it" }, recent.hosts.value)
    }

    @Test
    fun `what is no host is not kept`() = runBlocking {
        val recent = opened()
        val long = "a.b.".repeat(100) + "com"
        listOf("", "nas", "two words", long, "0.0.0.0", "line\nbreak.com").forEach { recent.add(it) }
        assertEquals(emptyList<String>(), recent.hosts.value)
        recent.add("as64500")
        assertEquals("Whois knows these", listOf("AS64500"), recent.hosts.value)
    }

    @Test
    fun `one that is added before the others are read does not replace them`() = runBlocking {
        opened().add("example.com")
        val again = opened()
        again.add("example.org")
        assertEquals(listOf("example.org", "example.com"), again.hosts.value)
        assertEquals(listOf("example.org", "example.com"), opened().apply { load() }.hosts.value)
    }

    @Test
    fun `nothing is remembered when that is not wanted`() = runBlocking {
        keeps.value = false
        val recent = opened()
        recent.add("example.com")
        assertEquals(emptyList<String>(), recent.hosts.value)
        assertFalse(file.exists())
    }

    @Test
    fun `they go away when they are no longer wanted`() = runBlocking {
        val recent = opened()
        recent.add("example.com")
        keeps.value = false
        awaitDeleted()
        assertEquals(emptyList<String>(), recent.hosts.value)
        keeps.value = true
        recent.add("example.org")
        assertEquals(listOf("example.org"), recent.hosts.value)
    }

    @Test
    fun `what was left behind goes away with the next start`() = runBlocking {
        opened().add("example.com")
        // As when the app had to end right after the switch was turned.
        assertTrue(file.exists())
        keeps.value = false
        val again = opened()
        again.load()
        awaitDeleted()
        assertEquals(emptyList<String>(), again.hosts.value)
    }

    @Test
    fun `who gives up while they are read loses nothing`() = runBlocking {
        opened().add("example.com")
        val again = opened()
        val reading = launch(start = CoroutineStart.UNDISPATCHED) { again.load() }
        reading.cancelAndJoin()
        again.add("example.org")
        assertEquals(listOf("example.org", "example.com"), again.hosts.value)
    }

    @Test
    fun `clearing deletes them`() = runBlocking {
        val recent = opened()
        recent.add("example.com")
        assertTrue(file.exists())
        recent.clear()
        awaitDeleted()
        assertEquals(emptyList<String>(), recent.hosts.value)
    }

    @Test
    fun `a file that cannot be read for the moment is not written over`() = runBlocking {
        opened().add("example.com")
        val before = file.readBytes()
        isLocked = true
        val recent = opened()
        recent.add("example.org")
        assertEquals("It is there until the app ends", listOf("example.org"), recent.hosts.value)
        assertEquals(before.toList(), file.readBytes().toList())
    }
}
