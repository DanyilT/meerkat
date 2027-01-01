package com.danyt.meerkat.core.reports

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import java.io.IOException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A tool's view model that can save its results as a report in the app, and remember exports. */
abstract class ReportingViewModel(private val reportStore: ReportStore) : ViewModel() {

    /** Fingerprints of saved and exported reports, for spotting copies. */
    val reportHashes: StateFlow<ReportHashes> = reportStore.hashes

    init {
        viewModelScope.launch { reportStore.load() }
    }

    /** Saves [report] in the app, then gives [onResult] the stored copy, or null when storing failed. */
    fun saveReport(report: Report, onResult: (stored: SavedReport?) -> Unit) {
        viewModelScope.launch {
            onResult(
                try {
                    reportStore.save(report)
                } catch (_: IOException) {
                    null
                },
            )
        }
    }

    /** Remembers that the reports with these fingerprints were exported to a file. */
    fun markExported(hashes: List<String>) {
        viewModelScope.launch { reportStore.markExported(hashes) }
    }
}

/** The report sheet of a tool: save in the app, or export as text, CSV, or JSON. See [ToolReportSheet]. */
@Composable
fun ToolReport(
    visible: Boolean,
    viewModel: ReportingViewModel,
    report: () -> Report,
    onDismiss: () -> Unit,
    onOpenReport: (id: String) -> Unit,
) {
    val hashes by viewModel.reportHashes.collectAsStateWithLifecycle()
    ToolReportSheet(
        visible = visible,
        report = report,
        hashes = hashes,
        onDismiss = onDismiss,
        onExported = viewModel::markExported,
        onSave = viewModel::saveReport,
        onOpenReport = onOpenReport,
    )
}

/**
 * A report of what a terminal showed, one line to a row. Of a long text the end is kept, and the report says so.
 *
 * @param details what else to say about it, as labels and values.
 * @param isShort whether the beginning is missing from [lines] already.
 */
fun terminalReport(
    resources: Resources,
    kind: ReportKind,
    title: String,
    createdAt: Long,
    details: List<Pair<String, String>>,
    lines: List<String>,
    isShort: Boolean = false,
): Report {
    val rows = lines.flatMap(::reportPieces).map { listOf(it) }
    val kept = lastRowsWithinLimits(rows)
    return Report(
        kind = kind,
        title = title,
        createdAt = createdAt,
        details = if (isShort || kept.size < rows.size) details + resources.shortenedReport() else details,
        columns = listOf(resources.getString(R.string.report_output)),
        rows = kept,
    )
}

/** Says that a long log lost its beginning. */
fun Resources.shortenedReport(): Pair<String, String> =
    getString(R.string.report_ping_table) to getString(R.string.report_newest_only)
