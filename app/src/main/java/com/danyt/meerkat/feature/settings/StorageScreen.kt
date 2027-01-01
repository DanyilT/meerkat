package com.danyt.meerkat.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.GroupedSwitchRow
import com.danyt.meerkat.core.design.LoadingIndicator
import com.danyt.meerkat.core.links.RecentHosts
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.SavedReport
import com.danyt.meerkat.core.settings.AppSettings
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.shell.ShellHistory
import com.danyt.meerkat.core.storage.CacheManager
import com.danyt.meerkat.core.storage.formatBytes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @property cacheSizeBytes current cache size, or null while it is being measured for the first time.
 * @property clearingCache true while the cache is being deleted.
 * @property freedBytes set after a clear to report the result once, then reset by the screen.
 * @property reportCount how many reports are saved, or null while they are being read.
 * @property keepsHosts whether the hosts used last are remembered.
 * @property keepsCommands whether the lines entered in the terminal are remembered.
 * @property introsEnabled whether screens introduce themselves.
 * @property canResetIntros whether an introduction has been seen that could be shown again.
 */
@Immutable
data class StorageUiState(
    val cacheSizeBytes: Long? = null,
    val clearingCache: Boolean = false,
    val freedBytes: Long? = null,
    val reportCount: Int? = null,
    val keepsHosts: Boolean = true,
    val keepsCommands: Boolean = true,
    val introsEnabled: Boolean = true,
    val canResetIntros: Boolean = false,
)

/** What the app keeps and remembers, and can be asked to delete, and how it explains itself. */
class StorageViewModel(
    private val settingsRepository: SettingsRepository,
    private val cacheManager: CacheManager,
    private val reportStore: ReportStore,
    private val shellHistory: ShellHistory,
    private val recentHosts: RecentHosts,
) : ViewModel() {
    private val cacheState = MutableStateFlow(StorageUiState(cacheSizeBytes = cacheManager.lastSizeBytes))

    val uiState: StateFlow<StorageUiState> =
        combine(settingsRepository.settings, cacheState, reportStore.reports, ::state).stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            state(settingsRepository.latest, cacheState.value, reportStore.reports.value),
        )

    init {
        viewModelScope.launch { reportStore.load() }
        // While the screen opens. It only counts as resumed once that is over.
        refreshCacheSize()
    }

    private fun state(settings: AppSettings, cache: StorageUiState, reports: List<SavedReport>?) = cache.copy(
        reportCount = reports?.size,
        keepsHosts = settings.keepsRecentHosts,
        keepsCommands = settings.keepsCommandHistory,
        introsEnabled = settings.introsEnabled,
        canResetIntros = settings.introsEnabled && settings.seenIntros.isNotEmpty(),
    )

    fun refreshCacheSize() {
        viewModelScope.launch {
            val size = cacheManager.sizeBytes()
            cacheState.update { it.copy(cacheSizeBytes = size) }
        }
    }

    fun clearCache() {
        if (cacheState.value.clearingCache) return
        cacheState.update { it.copy(clearingCache = true) }
        viewModelScope.launch {
            val freed = cacheManager.clear()
            val remaining = cacheManager.sizeBytes()
            cacheState.update { it.copy(clearingCache = false, freedBytes = freed, cacheSizeBytes = remaining) }
        }
    }

    fun onFreedMessageShown() {
        cacheState.update { it.copy(freedBytes = null) }
    }

    /** Deletes every saved report. */
    fun deleteAllReports() {
        viewModelScope.launch { reportStore.deleteAll() }
    }

    /** Whether the hosts used last are remembered. Those that are stored go away at once when they are not. */
    fun setKeepsHosts(keep: Boolean) {
        viewModelScope.launch {
            withContext(NonCancellable) {
                settingsRepository.setKeepsRecentHosts(keep)
                if (!keep) recentHosts.clear()
            }
        }
    }

    /** Whether the terminal remembers the lines entered. What is stored goes away at once when it does not. */
    fun setKeepsCommands(keep: Boolean) {
        viewModelScope.launch {
            // Also when the page is left at once: what is not to be kept must not stay there.
            withContext(NonCancellable) {
                settingsRepository.setKeepsCommandHistory(keep)
                if (!keep) shellHistory.forgetStored()
            }
        }
    }

    fun setIntrosEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setIntrosEnabled(enabled) }
    }

    /** Makes every screen introduce itself once more. */
    fun resetIntros() {
        viewModelScope.launch { settingsRepository.resetIntros() }
    }
}

/**
 * Settings for what the app keeps and remembers, and for the help it gives.
 *
 * @param news the sheet with what this version and the earlier ones have brought.
 */
@Composable
fun StorageScreen(
    viewModel: StorageViewModel,
    onBack: () -> Unit,
    news: @Composable (onDismiss: () -> Unit) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteReports by rememberSaveable { mutableStateOf(false) }
    var confirmForget by rememberSaveable { mutableStateOf(false) }
    var showNews by rememberSaveable { mutableStateOf(false) }

    // The cache can change while the app is in the background, so measure again on every return.
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshCacheSize()
        onPauseOrDispose {}
    }

    StorageContent(
        state = state,
        onBack = onBack,
        onClearCacheClick = { confirmClear = true },
        onDeleteReportsClick = { confirmDeleteReports = true },
        onKeepHosts = viewModel::setKeepsHosts,
        // That deletes them, and they cannot be brought back.
        onKeepCommands = { keep -> if (keep) viewModel.setKeepsCommands(true) else confirmForget = true },
        onIntros = viewModel::setIntrosEnabled,
        onResetIntros = viewModel::resetIntros,
        onNewsClick = { showNews = true },
    )

    if (showNews) news { showNews = false }
    if (confirmDeleteReports) {
        val count = state.reportCount ?: 0
        ConfirmDialog(
            title = stringResource(R.string.reports_delete_all_title),
            message = pluralStringResource(R.plurals.reports_delete_all_message, count, count),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = {
                confirmDeleteReports = false
                viewModel.deleteAllReports()
            },
            onDismiss = { confirmDeleteReports = false },
        )
    }
    if (confirmForget) {
        ConfirmDialog(
            title = stringResource(R.string.settings_history_off_title),
            message = stringResource(R.string.settings_history_off_message),
            confirmLabel = stringResource(R.string.action_turn_off),
            destructive = true,
            onConfirm = {
                confirmForget = false
                viewModel.setKeepsCommands(false)
            },
            onDismiss = { confirmForget = false },
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.clear_cache_title),
            message = stringResource(R.string.clear_cache_message, formatBytes(state.cacheSizeBytes ?: 0)),
            confirmLabel = stringResource(R.string.action_clear),
            destructive = true,
            onConfirm = {
                confirmClear = false
                viewModel.clearCache()
            },
            onDismiss = { confirmClear = false },
        )
    }
    state.freedBytes?.let { freed ->
        ConfirmDialog(
            title = stringResource(R.string.cache_cleared_title),
            message = stringResource(R.string.cache_cleared_message, formatBytes(freed)),
            confirmLabel = stringResource(R.string.action_ok),
            dismissLabel = null,
            onConfirm = viewModel::onFreedMessageShown,
            onDismiss = viewModel::onFreedMessageShown,
        )
    }
}

@Composable
private fun StorageContent(
    state: StorageUiState,
    onBack: () -> Unit,
    onClearCacheClick: () -> Unit,
    onDeleteReportsClick: () -> Unit,
    onKeepHosts: (Boolean) -> Unit,
    onKeepCommands: (Boolean) -> Unit,
    onIntros: (Boolean) -> Unit,
    onResetIntros: () -> Unit,
    onNewsClick: () -> Unit,
) {
    val colors = AppTheme.colors
    AppScaffold(title = stringResource(R.string.settings_storage_help), onTitleClick = onBack) {
        item {
            val size = state.cacheSizeBytes
            GroupedSection(header = stringResource(R.string.settings_storage)) {
                GroupedRow(
                    title = stringResource(R.string.settings_clear_cache),
                    titleColor = colors.accent,
                    help = stringResource(R.string.settings_storage_footer),
                    value = size?.let(::formatBytes),
                    enabled = !state.clearingCache && size != null && size > 0,
                    onClick = onClearCacheClick,
                    trailing = if (state.clearingCache || size == null) ({ LoadingIndicator() }) else null,
                )
                val reports = state.reportCount
                GroupedRow(
                    title = stringResource(R.string.reports_delete_all),
                    titleColor = colors.destructive,
                    value = reports?.toString(),
                    enabled = reports != null && reports > 0,
                    onClick = onDeleteReportsClick,
                )
            }
        }
        item {
            GroupedSection(header = stringResource(R.string.settings_memory)) {
                GroupedSwitchRow(
                    title = stringResource(R.string.settings_recent),
                    checked = state.keepsHosts,
                    onCheckedChange = onKeepHosts,
                    help = stringResource(R.string.settings_recent_footer),
                )
                GroupedSwitchRow(
                    title = stringResource(R.string.settings_history),
                    checked = state.keepsCommands,
                    onCheckedChange = onKeepCommands,
                    help = stringResource(R.string.settings_history_footer),
                )
            }
        }
        item {
            GroupedSection(header = stringResource(R.string.settings_help)) {
                GroupedRow(title = stringResource(R.string.news_title), chevron = true, onClick = onNewsClick)
                GroupedSwitchRow(
                    title = stringResource(R.string.settings_intros),
                    checked = state.introsEnabled,
                    onCheckedChange = onIntros,
                    help = stringResource(R.string.settings_help_footer),
                )
                GroupedRow(
                    title = stringResource(R.string.settings_intros_reset),
                    titleColor = colors.accent,
                    enabled = state.canResetIntros,
                    onClick = onResetIntros,
                )
            }
        }
    }
}

@Preview
@Composable
private fun StorageScreenPreview() {
    AppTheme {
        StorageContent(
            state = StorageUiState(cacheSizeBytes = 1_300_000, reportCount = 3, canResetIntros = true),
            onBack = {},
            onClearCacheClick = {},
            onDeleteReportsClick = {},
            onKeepHosts = {},
            onKeepCommands = {},
            onIntros = {},
            onResetIntros = {},
            onNewsClick = {},
        )
    }
}
