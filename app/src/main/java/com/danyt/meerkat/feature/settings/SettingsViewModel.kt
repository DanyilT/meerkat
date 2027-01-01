package com.danyt.meerkat.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.settings.AppFont
import com.danyt.meerkat.core.settings.AppSettings
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.settings.SearchBarPlace
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.ThemeMode
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(private val settingsRepository: SettingsRepository) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepository.state(viewModelScope) { it }

    // Latest accent picked in the sheet. Conflated so a fast drag never queues up disk writes.
    private val accentRequests = Channel<Pair<Int, Boolean>>(Channel.CONFLATED)

    init {
        viewModelScope.launch {
            for ((argb, monochrome) in accentRequests) {
                settingsRepository.setAccent(argb, monochrome)
                delay(ACCENT_WRITE_INTERVAL_MILLIS)
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setMainScreen(screen: MainScreen) {
        viewModelScope.launch { settingsRepository.setMainScreen(screen) }
    }

    fun setFont(font: AppFont) {
        viewModelScope.launch { settingsRepository.setFont(font) }
    }

    fun setSearchBar(place: SearchBarPlace) {
        viewModelScope.launch { settingsRepository.setSearchBar(place) }
    }

    fun setSearchOnDashboard(show: Boolean) {
        viewModelScope.launch { settingsRepository.setSearchOnDashboard(show) }
    }

    /** Applies the accent across the app right away. Safe to call on every drag event. */
    fun setAccent(argb: Int, monochrome: Boolean) {
        accentRequests.trySend(argb to monochrome)
    }

    fun setAnimationsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAnimationsEnabled(enabled) }
    }

    fun setBlurEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBlurEnabled(enabled) }
    }

    private companion object {
        const val ACCENT_WRITE_INTERVAL_MILLIS = 50L
    }
}
