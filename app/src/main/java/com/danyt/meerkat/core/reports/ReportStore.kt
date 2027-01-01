package com.danyt.meerkat.core.reports

import androidx.compose.runtime.Immutable
import com.danyt.meerkat.core.storage.Sealer
import com.danyt.meerkat.core.storage.writeSafely
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The fingerprints the app knows about, for spotting copies.
 *
 * @property saved fingerprints of the reports stored in the app.
 * @property exported fingerprints of the reports that were written to a file before.
 */
data class ReportHashes(val saved: Set<String> = emptySet(), val exported: Set<String> = emptySet())

/**
 * A saved report without its details and its table. Those stay in the file until somebody wants to see them; see
 * [ReportStore.read]. Some have thousands of rows, and there can be hundreds of reports.
 *
 * @property hash its fingerprint; see [contentHash].
 * @property size about how many bytes it has as JSON.
 */
@Immutable
data class SavedReport(
    val id: String,
    val kind: ReportKind,
    val title: String,
    val createdAt: Long,
    val name: String,
    val description: String,
    val hash: String,
    val size: Long,
) {
    /** The title to show; see [Report.displayTitle]. */
    val displayTitle: String get() = name.ifBlank { title }
}

/** One report alone needs more memory than this device gives the app. */
class TooLargeException(cause: Throwable) : IOException("Too large for this device", cause)

/**
 * Keeps saved reports as encrypted files, one per report, in [directory].
 *
 * Reports can hold a map of someone's network, so they are never written in the clear. All disk work runs on
 * [dispatcher]. There is never more than one of them in memory as a whole.
 */
class ReportStore(
    private val directory: File,
    private val sealer: Sealer,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _reports = MutableStateFlow<List<SavedReport>?>(null)

    /** The saved reports, newest first. Null until [load] has run. */
    val reports: StateFlow<List<SavedReport>?> = _reports.asStateFlow()

    private val _hashes = MutableStateFlow(ReportHashes())

    /** Fingerprints of the saved and the exported reports. Empty until [load] has run. */
    val hashes: StateFlow<ReportHashes> = _hashes.asStateFlow()

    private var exported: List<String> = emptyList()

    /** Looks at the saved reports, once. Later calls do nothing. Files that cannot be read are skipped. */
    suspend fun load() = withContext(dispatcher) {
        mutex.withLock {
            if (_reports.value != null) return@withLock
            val files = directory.listFiles { file -> file.isFile && file.name.endsWith(EXTENSION) }.orEmpty()
            exported = try {
                exportedFile().takeIf { it.isFile }?.readLines().orEmpty().filter(HashPattern::matches)
            } catch (_: IOException) {
                emptyList()
            }
            publish(files.mapNotNull { file -> open(file) { it.saved(file.length()) } })
        }
    }

    /** All of a saved report, or null when there is none with this [id] any more, or when its file cannot be read. */
    suspend fun read(id: String): Report? = withContext(dispatcher) {
        if (isValidId(id)) open(fileFor(id)) { it } else null
    }

    /** [report] as something to export. Its file is read when it is its turn. */
    fun exportable(report: SavedReport) = Exportable(
        hash = report.hash,
        fileName = reportFileName(report.kind, report.createdAt),
        createdAt = report.createdAt,
        size = report.size,
        read = { read(report.id) ?: throw IOException("The report is gone") },
    )

    /**
     * Remembers that the reports with these fingerprints were written to a file, so a later export of the same
     * report can say so. Only the fingerprints are kept, never the reports or where the file went.
     */
    suspend fun markExported(hashes: Collection<String>) = withContext(dispatcher) {
        load()
        mutex.withLock {
            val others = hashes.filter { HashPattern.matches(it) && it !in exported }.distinct()
            if (others.isEmpty()) return@withLock
            exported = (exported + others).takeLast(MAX_EXPORTED)
            try {
                if (directory.isDirectory || directory.mkdirs()) exportedFile().writeText(exported.joinToString("\n"))
            } catch (_: IOException) {
                // The note about an earlier export is a convenience. Losing it is not worth an error.
            }
            publish(_reports.value.orEmpty())
        }
    }

    private fun publish(reports: List<SavedReport>) {
        _reports.value = reports.sortedByDescending { it.createdAt }
        _hashes.value = ReportHashes(reports.mapTo(HashSet()) { it.hash }, exported.toSet())
    }

    /**
     * Saves [report] under a new id, cut down to what a file may hold: anything more could never be read again. Throws
     * [IOException] when the file cannot be written, which is a [TooLargeException] when this report is the reason.
     *
     * Like every other change, it is made also when nobody waits for it any more, as when the user has left the screen.
     */
    suspend fun save(report: Report): SavedReport = withContext(dispatcher + NonCancellable) {
        load()
        mutex.withLock {
            val saved = write(report) { it.withinLimits().copy(id = UUID.randomUUID().toString()) }
            publish(listOf(saved) + _reports.value.orEmpty())
            saved
        }
    }

    /**
     * Changes what the user calls the report with this [id], and their notes about it. Does nothing when there is none.
     * Throws [IOException] when that cannot be written.
     */
    suspend fun describe(id: String, name: String, description: String) = withContext(dispatcher + NonCancellable) {
        load()
        mutex.withLock {
            val current = _reports.value.orEmpty()
            if (current.none { it.id == id }) return@withLock
            val report = open(fileFor(id)) { it } ?: throw IOException("Cannot read the report")
            val changed = write(report) { it.copy(name = name, description = description) }
            publish(current.map { if (it.id == id) changed else it })
        }
    }

    /** Deletes every saved report. The record of past exports is kept. Returns how many were deleted. */
    suspend fun deleteAll(): Int = withContext(dispatcher + NonCancellable) {
        load()
        mutex.withLock {
            val current = _reports.value.orEmpty()
            current.forEach { fileFor(it.id).delete() }
            publish(emptyList())
            current.size
        }
    }

    /** Writes what [change] makes of [report]. */
    private fun write(report: Report, change: (Report) -> Report): SavedReport = try {
        val changed = change(report)
        val file = fileFor(changed.id)
        // Before the file is there, as this takes as much memory as writing it does.
        val saved = changed.saved(size = 0)
        writeSafely(file, sealer.seal(changed.toJson().toByteArray(Charsets.UTF_8)))
        saved.copy(size = file.length())
    } catch (e: GeneralSecurityException) {
        throw IOException("Cannot encrypt the report", e)
    } catch (e: OutOfMemoryError) {
        throw TooLargeException(e)
    }

    private fun Report.saved(size: Long) =
        SavedReport(id, kind, title, createdAt, name, description, contentHash(), size)

    /** Deletes the reports with these [ids]. Unknown ones are ignored. */
    suspend fun delete(ids: Collection<String>) = withContext(dispatcher + NonCancellable) {
        load()
        mutex.withLock {
            ids.filter(::isValidId).forEach { fileFor(it).delete() }
            publish(_reports.value.orEmpty().filterNot { it.id in ids })
        }
    }

    /** What [take] wants of the report in [file], or null when that cannot be read. */
    private fun <T : Any> open(file: File, take: (Report) -> T): T? = try {
        val id = file.name.removeSuffix(EXTENSION)
        if (!isValidId(id) || file.length() > MAX_FILE_BYTES) {
            null
        } else {
            take(reportFromJson(sealer.open(file.readBytes()).toString(Charsets.UTF_8)).copy(id = id))
        }
    } catch (_: IOException) {
        null
    } catch (_: GeneralSecurityException) {
        null // Damaged, or sealed with a key that no longer exists.
    } catch (_: ReportFormatException) {
        null
    } catch (_: OutOfMemoryError) {
        null // One that came from somebody else can be made of a million tiny pieces.
    }

    private fun exportedFile() = File(directory, "exported.txt")

    private fun fileFor(id: String) = File(directory, id + EXTENSION)

    /** Ids become file names, so only the form this store creates is accepted. */
    private fun isValidId(id: String) = IdPattern.matches(id)

    private companion object {
        const val EXTENSION = ".report"
        const val MAX_FILE_BYTES = MAX_REPORT_BYTES * 2L
        const val MAX_EXPORTED = 1000
        val HashPattern = Regex("[0-9a-f]{64}")
        val IdPattern = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
