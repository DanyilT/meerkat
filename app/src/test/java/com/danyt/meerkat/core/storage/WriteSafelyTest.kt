package com.danyt.meerkat.core.storage

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WriteSafelyTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun files() = folder.root.list()!!.toList()

    @Test
    fun `replaces a file and leaves no other one`() {
        val file = File(folder.root, "book")
        writeSafely(file, byteArrayOf(1, 2, 3))
        writeSafely(file, byteArrayOf(4))
        assertArrayEquals(byteArrayOf(4), file.readBytes())
        assertEquals(listOf("book"), files())
    }

    @Test
    fun `says so when it cannot store, and leaves nothing behind`() {
        // A folder with something in it cannot be replaced by a file.
        val taken = folder.newFolder("book").also { File(it, "page").createNewFile() }
        assertThrows(IOException::class.java) { writeSafely(taken, byteArrayOf(1)) }
        assertEquals(listOf("book"), files())
    }
}
