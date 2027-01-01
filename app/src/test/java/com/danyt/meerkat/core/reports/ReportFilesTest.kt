package com.danyt.meerkat.core.reports

import com.danyt.meerkat.feature.terminal.NoSealer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReportFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private val store by lazy { ReportStore(File(folder.root, "reports"), NoSealer()) }

    private fun report(title: String, createdAt: Long = 1_780_000_000_000) = Report(
        kind = ReportKind.Lan,
        title = title,
        createdAt = createdAt,
        details = listOf("Mode" to "Quick"),
        columns = listOf("Address"),
        rows = listOf(listOf(title)),
        name = "My $title",
    )

    private fun fileWith(reports: List<Report>, format: ReportFormat, now: Long = 0) =
        reportFile(reports.map { it.exportable() }, format, now)

    private fun ReportFile.bytes() = ByteArrayOutputStream().also { runBlocking { write(it) } }.toByteArray()

    private fun ByteArray.isZip() = inputStream().isZip()

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun read(bytes: ByteArray): Pair<List<Report>, ZipRest> = runBlocking {
        val found = mutableListOf<Report>()
        val rest = readZippedReports(bytes.inputStream()) { found.add(it.report) }
        found to rest
    }

    private fun rest(others: Int = 0, isCut: Boolean = false) = ZipRest(others, isCut)

    @Test
    fun `one report is a file of its own`() {
        val file = fileWith(listOf(report("10.0.0.1")), ReportFormat.Csv)
        assertEquals("meerkat-lan-20260528-202640Z.csv", file.name)
        assertEquals("text/csv", file.type)
        assertEquals(report("10.0.0.1").toCsv(), file.bytes().decodeToString())
        assertFalse(file.bytes().isZip())
    }

    @Test
    fun `several go into one ZIP file, each with a name of its own`() {
        // Two that began in the same second, and one later.
        val reports = listOf(report("a"), report("b"), report("c", createdAt = 1_780_000_001_000))
        val file = fileWith(reports, ReportFormat.Text, now = 1_780_000_005_000)
        assertEquals("meerkat-reports-20260528-202645Z.zip", file.name)
        assertEquals("application/zip", file.type)
        assertTrue(file.bytes().isZip())
        val files = linkedMapOf<String, String>()
        ZipInputStream(file.bytes().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { files[it.name] = zip.readBytes().decodeToString() }
        }
        val names = listOf("20260528-202640Z", "20260528-202640Z-2", "20260528-202641Z").map { "meerkat-lan-$it.txt" }
        assertEquals(names, files.keys.toList())
        assertEquals(reports.map { it.toText() }, files.values.toList())
    }

    @Test
    fun `what was exported as JSON can be read again`() {
        val reports = List(5) { report("10.0.0.$it", createdAt = 1_780_000_000_000 + it) }
        assertEquals(reports to rest(), read(fileWith(reports, ReportFormat.Json).bytes()))
    }

    @Test
    fun `other files in there are counted and left out`() {
        val json = report("a").toJson().encodeToByteArray()
        val bytes = zip(
            "folder/" to ByteArray(0),
            "folder/one.json" to json,
            "__MACOSX/folder/._one.json" to json,
            ".DS_Store" to byteArrayOf(1),
            "notes.txt" to "hello".encodeToByteArray(),
            "other.json" to "{}".encodeToByteArray(),
            // More than a report can have, but that is no reason to stop.
            "photo.jpg" to Random(1).nextBytes(5 shl 20),
            "two.JSON" to json,
        )
        val (found, rest) = read(bytes)
        assertEquals(listOf("a", "a"), found.map { it.title })
        assertEquals(rest(others = 3), rest)
        val tables = fileWith(List(3) { report("$it") }, ReportFormat.Csv)
        assertEquals(emptyList<Report>() to rest(others = 3), read(tables.bytes()))
    }

    @Test
    fun `a small file with a lot in it does not fill the memory`() {
        val json = report("a").toJson().encodeToByteArray()
        // 64 MB of blanks take 64 KB.
        val (found, rest) = read(zip("a.json" to json, "bomb.json" to ByteArray(64 shl 20) { 32 }, "b.json" to json))
        assertEquals(1, found.size)
        assertEquals(rest(isCut = true), rest)
        val (some, others) = read(zip(*Array(1_200) { "$it.json" to json }))
        assertEquals(1_000, some.size)
        assertEquals(rest(isCut = true), others)
    }

    @Test
    fun `a damaged file is read as far as that goes`() {
        val whole = fileWith(List(3) { report("10.0.0.$it") }, ReportFormat.Json).bytes()
        val sizes = 4 until whole.size step 50
        assertEquals(listOf(0, 1, 2, 3), sizes.map { read(whole.copyOf(it)).first.size }.distinct())
        // In the middle of the first one.
        assertEquals(emptyList<Report>() to rest(isCut = true), read(whole.copyOf(100)))
        assertFalse("PK".encodeToByteArray().isZip())
        assertFalse(ByteArray(0).isZip())
    }

    private fun import(bytes: ByteArray) = runBlocking { store.import(bytes.inputStream()) }

    private fun titles() = store.reports.value.orEmpty().map { it.title }.sorted()

    @Test
    fun `one report is saved, and a copy is up to the user`() {
        val json = report("a").toJson().encodeToByteArray()
        val result = import(json)
        assertEquals(Imported.One(store.reports.value!!.single()), result)
        assertEquals(Imported.Copy(report("a")), import(json))
        assertEquals(listOf("a"), titles())
        runBlocking { store.keep(report("a")) }
        assertEquals(listOf("a", "a"), titles())
    }

    @Test
    fun `those of a ZIP file are saved, without the ones that are there`() {
        val reports = List(4) { report("10.0.0.$it") }
        import(reports[2].toJson().encodeToByteArray())
        val bytes = fileWith(reports, ReportFormat.Json).bytes()
        assertEquals(Imported.Several(saved = 3, known = 1, rest()), import(bytes))
        assertEquals(reports.map { it.title }, titles())
        assertEquals(Imported.Several(saved = 0, known = 4, rest()), import(bytes))
        // Cut off in the middle, which says so, also when there was nothing before.
        runBlocking { store.deleteAll() }
        val most = bytes.copyOf(bytes.size * 5 / 9)
        assertEquals(Imported.Several(saved = 2, known = 0, rest(isCut = true)), import(most))
        assertEquals(Imported.Several(saved = 0, known = 0, rest(isCut = true)), import(bytes.copyOf(100)))
    }

    @Test
    fun `what is no report is said to be none`() {
        assertEquals(Imported.Failure.NotAReport, import("{}".encodeToByteArray()))
        assertEquals(Imported.Failure.NotAReport, import(ByteArray(0)))
        assertEquals(Imported.Failure.NotAReport, import(zip("notes.txt" to ByteArray(5))))
        assertEquals(Imported.Failure.Unreadable, import(ByteArray(3 shl 20)))
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("The stick was pulled out")
        }
        assertEquals(Imported.Failure.Unreadable, runBlocking { store.import(broken) })
    }

    @Test
    fun `nothing that is saved is lost when there is no more room`() {
        val first = report("10.0.0.1")
        import(first.toJson().encodeToByteArray())
        val directory = File(folder.root, "reports")
        assertTrue(directory.setWritable(false))
        try {
            val others = fileWith(List(2) { report("10.0.1.$it") }, ReportFormat.Json).bytes()
            assertEquals(Imported.Failure.NotSaved, import(others))
            assertEquals(Imported.Failure.NotSaved, import(report("b").toJson().encodeToByteArray()))
            // One that is there already counts all the same.
            val some = fileWith(listOf(first, report("c"), report("d")), ReportFormat.Json).bytes()
            val outcome = Imported.Several(saved = 0, known = 1, rest(isCut = true), isFull = true)
            assertEquals(outcome, import(some))
        } finally {
            directory.setWritable(true)
        }
        assertEquals(listOf("10.0.0.1"), titles())
    }

    @Test
    fun `it is known before whether all of them can come back`() {
        fun some(count: Int, size: Long) = List(count) { Exportable("$it", "a", 0, size) { report("a") } }
        assertTrue(canComeBack(some(1_000, size = 60_000)))
        assertFalse(canComeBack(some(1_001, size = 1)))
        assertFalse(canComeBack(some(40, size = 2L shl 20)))
    }
}
