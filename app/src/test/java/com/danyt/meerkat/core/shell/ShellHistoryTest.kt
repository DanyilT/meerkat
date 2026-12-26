package com.danyt.meerkat.core.shell

import com.danyt.meerkat.core.storage.SealedText
import com.danyt.meerkat.core.storage.Sealer
import java.io.File
import java.nio.file.Files
import java.security.GeneralSecurityException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShellHistoryTest {
    private val folder: File = Files.createTempDirectory("history").toFile()
    private val file = File(folder, "history")
    private var works = true
    private var keeps = true
    private val sealer = object : Sealer {
        override fun seal(plain: ByteArray) = turned(plain)
        override fun open(sealed: ByteArray) = turned(sealed)
        private fun turned(bytes: ByteArray) =
            if (works) bytes.reversedArray() else throw GeneralSecurityException("no key")
    }

    private fun opened() = ShellHistory(SealedText(file, sealer), keeps = { keeps })

    private suspend fun kept() = opened().apply { load() }.lines

    @After
    fun cleanUp() {
        folder.deleteRecursively()
    }

    @Test
    fun `lines come back in their order, the latest of them`() = runBlocking {
        val history = opened()
        repeat(600) { history.add("line $it") }
        history.add("two\nlines")
        history.add("two\nlines")
        history.add("  ")
        assertEquals(500, kept().size)
        assertEquals(listOf("line 599", "two\nlines"), kept().takeLast(2))
    }

    @Test
    fun `nothing is stored when the user does not want it`() = runBlocking {
        val history = opened()
        history.add("one")
        keeps = false
        history.add("two")
        history.forgetStored()
        assertFalse(file.exists())
        assertEquals("they are there until the app ends", listOf("one", "two"), history.lines)
        keeps = true
        history.add("three")
        assertEquals("and are not stored later either", listOf("three"), kept())
        assertEquals(listOf("one", "two", "three"), history.lines)
    }

    @Test
    fun `what cannot be read at the moment is not written over`() = runBlocking {
        opened().add("before")
        works = false
        val history = opened()
        history.load()
        works = true
        history.add("now")
        assertEquals(listOf("before"), kept())
        history.clear()
        history.add("later")
        assertEquals("but it can be deleted", listOf("later"), kept())
    }
}
