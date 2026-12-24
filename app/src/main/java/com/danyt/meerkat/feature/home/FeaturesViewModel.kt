package com.danyt.meerkat.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.settings.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class FeaturesUiState(val items: List<HomeItem> = emptyList())

/** The list of every tool, in the same order and with the same "New" badges as on the dashboard. */
class FeaturesViewModel(items: List<HomeItem>, settingsRepository: SettingsRepository) : ViewModel() {
    val uiState: StateFlow<FeaturesUiState> = settingsRepository.settings
        .map { settings -> FeaturesUiState(items.map { it.withBadges(settings.newTools) }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FeaturesUiState(items))
}
