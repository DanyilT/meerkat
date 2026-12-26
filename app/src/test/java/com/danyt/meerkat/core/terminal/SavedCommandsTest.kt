package com.danyt.meerkat.core.terminal

import com.danyt.meerkat.core.storage.SealedText
import com.danyt.meerkat.core.storage.Sealer
import java.io.File
import java.nio.file.Files
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedCommandsTest {
    private val folder: File = Files.createTempDirectory("saved").toFile()
    private val file = File(folder, "terminal/commands")
    private var works = true
    private val sealer = object : Sealer {
        override fun seal(plain: ByteArray): ByteArray {
            if (!works) throw GeneralSecurityException("no key")
            return byteArrayOf(MARK) + plain.reversedArray()
        }

        override fun open(sealed: ByteArray): ByteArray {
            if (!works) throw GeneralSecurityException("no key")
            if (sealed.firstOrNull() != MARK) throw AEADBadTagException("damaged")
            return sealed.drop(1).toByteArray().reversedArray()
        }
    }

    private fun opened() = SavedCommands(SealedText(file, sealer))

    @After
    fun cleanUp() {
        folder.deleteRecursively()
    }

    @Test
    fun `commands come back as they were saved, in their order`() = runBlocking {
        val saved = opened()
        val status = SavedCommand(name = "Status", text = "systemctl status \"nginx\"", enters = true, isKey = true)
        val lines = SavedCommand(text = "one\ntwo\t漢")
        saved.save(status)
        saved.save(lines)
        val again = opened()
        again.load()
        assertEquals(listOf(status, lines), again.list.value)
        assertEquals(listOf("Status", "one"), again.list.value.map { it.label })
        assertFalse("systemctl" in file.readText())
    }

    @Test
    fun `one that is saved again takes its own place`() = runBlocking {
        val saved = opened()
        val first = SavedCommand(text = "a")
        saved.save(first)
        saved.save(SavedCommand(text = "b"))
        saved.save(first.copy(text = "A"))
        assertEquals(listOf("A", "b"), saved.list.value.map { it.text })
        saved.delete(first.id)
        assertEquals(listOf("b"), opened().apply { load() }.list.value.map { it.text })
    }

    @Test
    fun `what cannot be stored is not shown either`() = runBlocking {
        val saved = opened()
        assertTrue(saved.save(SavedCommand(text = "a")))
        works = false
        assertFalse(saved.save(SavedCommand(text = "b")))
        assertEquals("it would be gone later", listOf("a"), saved.list.value.map { it.text })
    }

    @Test
    fun `what cannot be read at the moment is not written over`() = runBlocking {
        opened().save(SavedCommand(text = "a"))
        works = false
        val saved = opened()
        assertFalse(saved.load())
        assertFalse(saved.save(SavedCommand(text = "b")))
        works = true
        assertTrue("it works again, and all is there", saved.save(SavedCommand(text = "c")))
        assertEquals(listOf("a", "c"), saved.list.value.map { it.text })
    }

    @Test
    fun `what is damaged is gone, and new ones can be saved`() = runBlocking {
        opened().save(SavedCommand(text = "a"))
        file.writeText("not what it was")
        val saved = opened()
        assertTrue(saved.load())
        assertEquals(emptyList<SavedCommand>(), saved.list.value)
        assertTrue(saved.save(SavedCommand(text = "b")))
    }

    private companion object {
        const val MARK: Byte = 1
    }
}
