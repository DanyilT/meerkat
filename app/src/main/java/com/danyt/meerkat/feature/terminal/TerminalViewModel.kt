package com.danyt.meerkat.feature.terminal

import android.app.Activity
import android.content.res.Resources
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.nearby.NfcReader
import com.danyt.meerkat.core.nearby.NfcTag
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.terminalReport
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.shell.ShellSession
import com.danyt.meerkat.core.terminal.SavedCommands
import com.danyt.meerkat.core.terminal.TerminalViewState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The app's command line on the screen. The [session] is there before the screen and after it. */
class TerminalViewModel(
    val session: ShellSession,
    val savedCommands: SavedCommands,
    private val nfcReader: NfcReader,
    private val settingsRepository: SettingsRepository,
    reportStore: ReportStore,
) : ReportingViewModel(reportStore) {
    /** The size of the text, or null until it has been read. */
    val textSize: StateFlow<Float?> = settingsRepository.settings
        .map { it.terminalTextSize ?: TerminalViewState.DEFAULT_TEXT_SIZE }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        session.start()
    }

    fun setTextSize(size: Float) {
        viewModelScope.launch { settingsRepository.setTerminalTextSize(size) }
    }

    /**
     * Reads NFC tags for [activity] while someone collects this. The numbers of bank cards are left alone, whatever the
     * settings say: a terminal keeps what it shows.
     */
    fun tags(activity: Activity): Flow<NfcTag> = callbackFlow {
        nfcReader.start(activity, readCardDetails = { false }) { trySend(it) }
        awaitClose { nfcReader.stop(activity) }
    }.flowOn(Dispatchers.Main)

    /** Everything the terminal still shows, as a report. */
    fun report(resources: Resources): Report {
        val title = resources.getString(R.string.feature_terminal_title)
        return terminalReport(
            resources = resources,
            kind = ReportKind.Terminal,
            title = title,
            createdAt = System.currentTimeMillis(),
            details = listOf(resources.getString(R.string.report_tool) to title),
            lines = session.transcript(),
        )
    }
}
