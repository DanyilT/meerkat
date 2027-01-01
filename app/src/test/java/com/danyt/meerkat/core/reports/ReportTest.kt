package com.danyt.meerkat.core.reports

import com.danyt.meerkat.core.storage.AesGcmSealer
import com.danyt.meerkat.core.storage.Json
import com.danyt.meerkat.core.storage.JsonException
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReportTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val report = Report(
        kind = ReportKind.Lan,
        title = "192.168.1.0/24",
        createdAt = 1_780_000_000_000,
        details = listOf("Profile" to "Quick", "Devices" to "2"),
        columns = listOf("Address", "Name", "Open ports"),
        rows = listOf(
            listOf("192.168.1.1", "router \"main\"", "53, 80"),
            listOf("192.168.1.20", "nas\nline two é中", ""),
        ),
    )

    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun newSealer() = newKey().let { key -> AesGcmSealer { key } }

    @Test
    fun `JSON survives a round trip, including quotes, new lines, and other alphabets`() {
        assertEquals(report, reportFromJson(report.toJson()))
    }

    @Test
    fun `a report cut to the limits can be read back`() {
        val long = "x".repeat(10_000)
        val big = report.copy(details = listOf("Answer" to long), rows = listOf(listOf(long, "a", "b")))
        assertThrows(ReportFormatException::class.java) { reportFromJson(big.toJson()) }
        val fitted = big.withinLimits()
        val read = reportFromJson(fitted.toJson())
        assertEquals(fitted, read)
        assertTrue(read.details.single().second.endsWith("…"))
        assertEquals(report, report.withinLimits())
    }

    @Test
    fun `a report never grows past what can be read back`() {
        // Each cell is allowed, and together they are far too much. Quotes and "é" take more room in the file.
        val rows = List(3_000) { index -> listOf("$index", "\"é".repeat(900), "x") }
        val fitted = report.copy(rows = rows).withinLimits()
        assertTrue(fitted.rows.size in 100 until rows.size)
        val json = fitted.toJson()
        assertTrue(json.toByteArray().size <= MAX_REPORT_BYTES)
        assertEquals(fitted, reportFromJson(json))
        // A log keeps its end rather than its start.
        val latest = lastRowsWithinLimits(rows)
        assertEquals("2999", latest.last().first())
        assertTrue(latest.size < rows.size)
        assertEquals(latest, report.copy(rows = latest).withinLimits().rows)
        assertEquals(report.rows, lastRowsWithinLimits(report.rows))
    }

    @Test
    fun `long lines go on in the next row, without cutting characters`() {
        assertEquals(listOf("short"), reportPieces("short"))
        val long = "a" + "🙂".repeat(3_000)
        val pieces = reportPieces(long)
        assertTrue(pieces.size > 1)
        assertEquals(long, pieces.joinToString(""))
        assertTrue(pieces.none { it.first().isLowSurrogate() })
        val fitted = report.copy(rows = pieces.map { listOf(it, "", "") }).withinLimits()
        assertEquals(pieces, fitted.rows.map { it.first() })
    }

    @Test
    fun `the JSON reader handles the whole syntax`() {
        val value = Json.read(""" { "a" : [1, -2.5, true, false, null, "xA\n\/"], "b" : {} , "c":[] } """)
        val expected = mapOf(
            "a" to listOf(1L, -2.5, true, false, null, "xA\n/"),
            "b" to emptyMap<String, Any?>(),
            "c" to emptyList<Any?>(),
        )
        assertEquals(expected, value)
    }

    @Test
    fun `broken JSON is refused`() {
        val deep = "[".repeat(40) + "]".repeat(40)
        listOf("", "{", "[1,]", "{\"a\":}", "\"open", "{\"a\":1} extra", "tru", "{'a':1}", deep)
            .forEach { text -> assertThrows(text, JsonException::class.java) { Json.read(text) } }
    }

    @Test
    fun `files that are not reports are refused`() {
        val wrong = listOf(
            "not json",
            "[]",
            """{"format":"other","version":1}""",
            report.toJson().replace("\"version\":1", "\"version\":2"),
            report.toJson().replace("\"kind\":\"lan\"", "\"kind\":\"teleport\""),
            report.toJson().replace("\"columns\":[\"Address\",", "\"columns\":["),
            report.toJson().replace("\"title\":\"192.168.1.0/24\"", "\"title\":5"),
        )
        wrong.forEach { text -> assertThrows(text, ReportFormatException::class.java) { reportFromJson(text) } }
    }

    @Test
    fun `CSV quotes cells that need it`() {
        val lines = report.toCsv().split("\r\n")
        assertEquals("Address,Name,Open ports", lines[0])
        assertEquals("192.168.1.1,\"router \"\"main\"\"\",\"53, 80\"", lines[1])
        assertTrue(report.toCsv().contains("\"nas\nline two"))
    }

    @Test
    fun `CSV defuses cells a spreadsheet would run as a formula`() {
        val hostile = report.copy(rows = listOf(listOf("=HYPERLINK(\"http://x\")", "+1", "@cmd")))
        assertEquals("\"'=HYPERLINK(\"\"http://x\"\")\",'+1,'@cmd", hostile.toCsv().split("\r\n")[1])
    }

    @Test
    fun `text export lines the columns up`() {
        val lines = report.toText().lines()
        assertEquals("192.168.1.0/24", lines[0])
        assertTrue(lines.contains("Profile  Quick"))
        val header = lines.indexOfFirst { it.startsWith("Address") }
        assertEquals(lines[header].indexOf("Name"), lines[header + 2].indexOf("router"))
        assertTrue(lines[header + 1].all { it == '-' || it == ' ' })
        // A new line inside a cell must not break the table.
        assertTrue(lines.any { it.contains("nas line two") })
    }

    @Test
    fun `sealed data opens again and is not readable as it is`() {
        val sealer = newSealer()
        val plain = "secret network map".toByteArray()
        val sealed = sealer.seal(plain)
        assertArrayEquals(plain, sealer.open(sealed))
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("secret"))
        assertFalse(sealed.contentEquals(sealer.seal(plain)))
    }

    @Test
    fun `data of any length comes back whole`() {
        val key = newKey()
        listOf(0, 1, 65_535, 65_536, 65_537, 200_000, 262_144).forEach { size ->
            val plain = Random(size).nextBytes(size)
            val sealed = AesGcmSealer { key }.seal(plain)
            assertEquals("a nonce and a tag come with it", size + 28, sealed.size)
            assertArrayEquals("$size bytes", plain, AesGcmSealer { key }.open(sealed))
        }
    }

    @Test
    fun `changed data or another key is refused`() {
        val sealer = newSealer()
        val sealed = sealer.seal("data".toByteArray())
        val changed = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertThrows(GeneralSecurityException::class.java) { sealer.open(changed) }
        assertThrows(GeneralSecurityException::class.java) { newSealer().open(sealed) }
        assertThrows(GeneralSecurityException::class.java) { sealer.open(ByteArray(5)) }
    }

    @Test
    fun `the store saves, lists newest first, reloads, and deletes`() = runBlocking {
        val directory = File(folder.root, "reports")
        val sealer = newSealer()
        val store = ReportStore(directory, sealer)
        assertNull(store.reports.value)

        val older = store.save(report)
        val newer = store.save(report.copy(title = "10.0.0.5", createdAt = report.createdAt + 1000))
        assertEquals(listOf(newer, older), store.reports.value)
        assertTrue(older.id.isNotEmpty() && older.id != newer.id)

        // Nothing readable on disk.
        directory.listFiles()!!.forEach { file ->
            assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("192.168"))
        }

        val reopened = ReportStore(directory, sealer).also { it.load() }
        assertEquals(listOf(newer, older), reopened.reports.value)

        reopened.delete(listOf(older.id))
        reopened.delete(listOf("../../etc/passwd"))
        assertEquals(listOf(newer), reopened.reports.value)
        assertEquals(1, directory.listFiles()!!.size)
    }

    @Test
    fun `the table stays in the file, and is there when it is wanted`() = runBlocking {
        val directory = File(folder.root, "reports")
        val sealer = newSealer()
        val store = ReportStore(directory, sealer)
        val saved = store.save(report)
        assertEquals(report.copy(id = saved.id), store.read(saved.id))
        assertEquals(report.contentHash(), saved.hash)
        assertTrue("${saved.size}", saved.size >= report.toJson().length)
        assertEquals(report.copy(id = saved.id), store.exportable(saved).read())

        // Another name does not make another report of it.
        store.describe(saved.id, "Mine", "My notes")
        val renamed = saved.copy(name = "Mine", description = "My notes", size = store.reports.value!!.single().size)
        assertEquals(listOf(renamed), store.reports.value)
        assertEquals(report.copy(id = saved.id, name = "Mine", description = "My notes"), store.read(saved.id))
        assertEquals(listOf(renamed), ReportStore(directory, sealer).also { it.load() }.reports.value)

        store.describe("no such report", "x", "y")
        store.delete(listOf(saved.id))
        store.describe(saved.id, "x", "y")
        assertNull(store.read(saved.id))
        assertNull(store.read("../../etc/passwd"))
        assertEquals(emptyList<SavedReport>(), store.reports.value)
        assertThrows(IOException::class.java) { runBlocking { store.exportable(saved).read() } }
        Unit
    }

    @Test
    fun `whatever is stored can be read again, however long it was`() = runBlocking {
        val directory = File(folder.root, "reports")
        val sealer = newSealer()
        val long = report.copy(title = "t".repeat(3_000), details = listOf("Command" to "c".repeat(5_000)))
        val stored = ReportStore(directory, sealer).save(long)
        val again = ReportStore(directory, sealer).also { it.load() }
        assertEquals(listOf(stored), again.reports.value)
        assertEquals("c".repeat(1_999) + "…", again.read(stored.id)!!.details.single().second)
    }

    @Test
    fun `files the store cannot read are skipped`() = runBlocking {
        val directory = File(folder.root, "reports").apply { mkdirs() }
        val sealer = newSealer()
        val kept = ReportStore(directory, sealer).save(report)
        File(directory, "11111111-2222-3333-4444-555555555555.report").writeBytes(ByteArray(64))
        File(directory, "notes.txt").writeText("hello")

        // A store with another key, as after the Keystore key was lost, reads nothing and does not crash.
        assertEquals(emptyList<SavedReport>(), ReportStore(directory, newSealer()).also { it.load() }.reports.value)
        assertEquals(listOf(kept), ReportStore(directory, sealer).also { it.load() }.reports.value)
    }

    @Test
    fun `the fingerprint is stable and follows the content, not the copy`() {
        val hash = report.contentHash()
        assertEquals(64, hash.length)
        assertEquals(hash, report.copy(id = "stored-somewhere").contentHash())
        assertEquals(hash, reportFromJson(report.toJson()).contentHash())
        // Exporting what was imported gives the very same file.
        assertEquals(report.toJson(), reportFromJson(report.toJson()).toJson())
        assertFalse(hash == report.copy(title = "192.168.2.0/24").contentHash())
        assertFalse(hash == report.copy(createdAt = report.createdAt + 1).contentHash())
        assertFalse(hash == report.copy(rows = report.rows.reversed()).contentHash())
    }

    @Test
    fun `exports carry the scan time in UTC and the fingerprint`() {
        val json = report.toJson()
        assertTrue(json.contains("\"createdAtUtc\":\"2026-05-28 20:26:40 UTC\""))
        assertTrue(json.contains("\"sha256\":\"${report.contentHash()}\""))
        val text = report.toText().lines()
        assertEquals("2026-05-28 20:26:40 UTC", text[1])
        assertEquals("SHA-256 ${report.contentHash()}", text[2])
        assertEquals("meerkat-lan-20260528-202640Z", report.exportable().fileName)
    }

    @Test
    fun `one wide cell does not make all lines of a text as wide`() {
        val rows = listOf(listOf("x".repeat(2_000), "1")) + List(1_000) { listOf("$it", "2") }
        val text = Report("", ReportKind.Lan, "t", 0, emptyList(), listOf("A", "B"), rows).toText()
        assertTrue("${text.length}", text.length < 150_000)
        assertTrue(text.lines().contains("x".repeat(2_000) + "  1"))
        assertTrue(text.lines().contains("7".padEnd(100) + "  2"))
    }

    @Test
    fun `the store knows which reports are saved and which were exported`() = runBlocking {
        val directory = File(folder.root, "reports")
        val sealer = newSealer()
        val store = ReportStore(directory, sealer)
        val hash = report.contentHash()
        store.load()
        assertEquals(ReportHashes(), store.hashes.value)

        val saved = store.save(report)
        store.markExported(listOf(hash, "not a hash", hash))
        assertEquals(ReportHashes(saved = setOf(hash), exported = setOf(hash)), store.hashes.value)

        // Deleting the saved copy does not forget the export, and both survive a restart.
        store.delete(listOf(saved.id))
        val reopened = ReportStore(directory, sealer).also { it.load() }
        assertEquals(ReportHashes(saved = emptySet(), exported = setOf(hash)), reopened.hashes.value)
    }
}
