package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.help.IntroHandle
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportHashes
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ToolReportSheet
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
    fun saveReport(report: Report, onResult: (stored: Report?) -> Unit) {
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

    /** Remembers that the report with this fingerprint was exported to a file. */
    fun markExported(hash: String) {
        viewModelScope.launch { reportStore.markExported(hash) }
    }
}

/** A tool's top-right buttons: the introduction, when turned on, and the report, once there is a result. */
@Composable
internal fun RowScope.ToolActions(intro: IntroHandle, hasReport: Boolean, onReport: () -> Unit) {
    if (intro.enabled) IconButton(AppIcons.Info, stringResource(R.string.intro_button), intro.open)
    IconButton(
        icon = AppIcons.Reports,
        contentDescription = stringResource(R.string.report_button),
        onClick = onReport,
        enabled = hasReport,
    )
}

/** The report sheet of a tool: save in the app, or export as text, CSV, or JSON. */
@Composable
internal fun ToolReport(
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
