package com.danyt.meerkat.core.reports

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The kinds of file a report can be exported as. */
enum class ReportFormat(val ending: String, val type: String, val textOf: (Report) -> String) {
    Text("txt", "text/plain", Report::toText),
    Csv("csv", "text/csv", Report::toCsv),

    /** The only one that can be imported again. */
    Json("json", "application/json", Report::toJson),
}

/**
 * What can be exported: a report that a tool has just made, or a saved one.
 *
 * @property hash its fingerprint; see [contentHash].
 * @property fileName what its file is called, without the ending.
 * @property size about how many bytes it has as JSON.
 * @property read gives all of it, when it is its turn: several are never in memory at once. Throws [IOException] when
 *   it cannot be read any more.
 */
class Exportable(
    val hash: String,
    val fileName: String,
    val createdAt: Long,
    val size: Long,
    val read: suspend () -> Report,
)

/** This report as something to export. */
fun Report.exportable() =
    Exportable(contentHash(), reportFileName(kind, createdAt), createdAt, size = 0, read = { this })

/**
 * A file with exported reports.
 *
 * @property name what it is called, if the user does not want another name.
 * @property type what kind of file it is, such as "text/csv".
 * @property write writes what is in it.
 */
class ReportFile(val name: String, val type: String, val write: suspend (OutputStream) -> Unit)

/** One report as a file of its own, or several in a ZIP file, each of them in such a file. */
fun reportFile(reports: List<Exportable>, format: ReportFormat, now: Long = System.currentTimeMillis()): ReportFile {
    suspend fun textOf(report: Exportable) = format.textOf(report.read()).encodeToByteArray()
    reports.singleOrNull()?.let { report ->
        return ReportFile("${report.fileName}.${format.ending}", format.type) { it.write(textOf(report)) }
    }
    return ReportFile("meerkat-reports-${fileDate(now)}.zip", ZIP_TYPE) { out ->
        val names = HashSet<String>()
        val zip = ZipOutputStream(out)
        reports.forEach { report ->
            // Two tools can have begun in the same second.
            val name = generateSequence(1) { it + 1 }
                .map { report.fileName + (if (it == 1) "" else "-$it") + "." + format.ending }
                .first(names::add)
            zip.putNextEntry(ZipEntry(name).apply { time = report.createdAt })
            zip.write(textOf(report))
            zip.closeEntry()
        }
        zip.finish()
    }
}

const val ZIP_TYPE = "application/zip"

/** Whether all of [reports] can be imported again from one file with them as JSON. */
fun canComeBack(reports: List<Exportable>): Boolean =
    reports.size <= MAX_FILES && reports.sumOf { it.size } <= MAX_UNPACKED_BYTES

/** The limits for what comes out of a ZIP file, as a small one can hold a lot of nothing. */
private const val MAX_UNPACKED_BYTES = 64L * 1024 * 1024
private const val MAX_FILES = 1_000

/** Whether a ZIP file begins here. Nothing of it counts as read after that, so this needs to support [mark]. */
internal fun InputStream.isZip(): Boolean {
    mark(ZipStart.size)
    val start = ZipStart.map { read().toByte() }
    reset()
    return start == ZipStart
}

private val ZipStart = listOf<Byte>('P'.code.toByte(), 'K'.code.toByte(), 3, 4)

/** All that is left, or null when that is more than [most] bytes. [onRead] hears how many were read each time. */
internal fun InputStream.readAtMost(most: Int, onRead: (count: Int) -> Unit = {}): ByteArray? {
    val buffer = ByteArray(BUFFER_SIZE)
    val content = ByteArrayOutputStream()
    while (true) {
        val count = read(buffer)
        if (count < 0) return content.toByteArray()
        onRead(count)
        if (content.size() + count > most) return null
        content.write(buffer, 0, count)
    }
}

/**
 * What a ZIP file has besides reports.
 *
 * @property others how many files there are in it that were left out: all that are no reports.
 * @property isCut whether it was not read to its end, because it is damaged or holds too much.
 */
data class ZipRest(val others: Int, val isCut: Boolean)

/** A report that somebody has exported, with its fingerprint. */
internal class ReadReport(val report: Report, val hash: String)

/**
 * Reads the reports in a ZIP file that were exported as JSON, and hands each of them to [take] before it goes on with
 * the next one. So there is never more than one in memory. When [take] gives back false, nothing more is read.
 */
internal suspend fun readZippedReports(file: InputStream, take: suspend (ReadReport) -> Boolean): ZipRest {
    val zip = ZipInputStream(file)
    var others = 0
    var files = 0
    var unpacked = 0L
    fun count(bytes: Int) {
        unpacked += bytes
        if (unpacked > MAX_UNPACKED_BYTES) throw IOException("Too large")
    }
    while (true) {
        currentCoroutineContext().ensureActive()
        val entry: ZipEntry
        val content: ByteArray?
        try {
            entry = zip.nextEntry ?: return ZipRest(others, isCut = false)
            content = zip.readAtMost(MAX_REPORT_BYTES, ::count)
            // No report is that large. The rest of it counts as well.
            if (content == null) zip.passOver(::count)
            if (++files > MAX_FILES) throw IOException("Too many files")
        } catch (_: IOException) {
            return ZipRest(others, isCut = true)
        } catch (_: IllegalArgumentException) {
            return ZipRest(others, isCut = true) // A name that is no text.
        }
        if (entry.isDirectory || entry.name.isMadeByMac()) continue
        val isJson = entry.name.endsWith(".json", ignoreCase = true)
        val report = content?.takeIf { isJson }?.let(::reportIn)
        if (report == null) others++ else if (!take(report)) return ZipRest(others, isCut = true)
    }
}

/** The report in a file that was exported as JSON, or null when it is none. */
internal fun reportIn(json: ByteArray): ReadReport? = try {
    reportFromJson(json.decodeToString()).let { ReadReport(it, it.contentHash()) }
} catch (_: ReportFormatException) {
    null
} catch (_: OutOfMemoryError) {
    null // It can be made of a million tiny pieces, which is too much for some devices.
}

/** Reads what is left without keeping it. [onRead] hears how many bytes were read each time. */
private fun InputStream.passOver(onRead: (count: Int) -> Unit) {
    val buffer = ByteArray(BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) return
        onRead(count)
    }
}

/** Macs put some files of their own into a ZIP file. */
private fun String.isMadeByMac() = startsWith("__MACOSX/") || substringAfterLast('/').startsWith(".")

private const val BUFFER_SIZE = 16 * 1024
