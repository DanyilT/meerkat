package com.danyt.meerkat.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.BuildConfig
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.Explanation
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.GroupedSwitchRow
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.deviceSupportsBlur
import com.danyt.meerkat.core.design.toHexString
import com.danyt.meerkat.core.settings.AppSettings
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.settings.SearchBarPlace
import com.danyt.meerkat.core.settings.ThemeMode

/** How the app looks, the ways to the other settings, and what it is. */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenCredits: () -> Unit,
    onOpenLicense: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var showAccentSheet by rememberSaveable { mutableStateOf(false) }
    var showFonts by rememberSaveable { mutableStateOf(false) }

    SettingsContent(
        settings = settings,
        actions = SettingsActions(
            onBack = onBack,
            onThemeMode = viewModel::setThemeMode,
            onMainScreen = viewModel::setMainScreen,
            onAccentClick = { showAccentSheet = true },
            onFontClick = { showFonts = true },
            onAnimations = viewModel::setAnimationsEnabled,
            onBlur = viewModel::setBlurEnabled,
            onSearchBar = viewModel::setSearchBar,
            onSearchOnDashboard = viewModel::setSearchOnDashboard,
            onOpenTools = onOpenTools,
            onOpenStorage = onOpenStorage,
            onOpenCredits = onOpenCredits,
            onOpenLicense = onOpenLicense,
        ),
    )

    if (showFonts) FontSheet(settings.font, viewModel::setFont, onDismiss = { showFonts = false })
    if (showAccentSheet) {
        AccentColorSheet(
            initialColor = Color(settings.accentColor),
            initialMonochrome = settings.monochrome,
            onChange = viewModel::setAccent,
            onDismiss = { showAccentSheet = false },
        )
    }
}

/** Everything the screen can ask its owner to do, grouped so the content takes one parameter for them. */
private class SettingsActions(
    val onBack: () -> Unit = {},
    val onThemeMode: (ThemeMode) -> Unit = {},
    val onMainScreen: (MainScreen) -> Unit = {},
    val onAccentClick: () -> Unit = {},
    val onFontClick: () -> Unit = {},
    val onAnimations: (Boolean) -> Unit = {},
    val onBlur: (Boolean) -> Unit = {},
    val onSearchBar: (SearchBarPlace) -> Unit = {},
    val onSearchOnDashboard: (Boolean) -> Unit = {},
    val onOpenTools: () -> Unit = {},
    val onOpenStorage: () -> Unit = {},
    val onOpenCredits: () -> Unit = {},
    val onOpenLicense: () -> Unit = {},
)

@Composable
private fun SettingsContent(settings: AppSettings, actions: SettingsActions) {
    AppScaffold(title = stringResource(R.string.settings), onTitleClick = actions.onBack) {
        item { AppearanceSection(settings, actions) }
        item { NavigationSection(settings, actions) }
        item {
            GroupedSection(header = stringResource(R.string.settings_more)) {
                GroupedRow(
                    title = stringResource(R.string.settings_tools_row),
                    subtitle = stringResource(R.string.settings_tools_about),
                    chevron = true,
                    onClick = actions.onOpenTools,
                )
                GroupedRow(
                    title = stringResource(R.string.settings_storage_help),
                    subtitle = stringResource(R.string.settings_storage_help_about),
                    chevron = true,
                    onClick = actions.onOpenStorage,
                )
            }
        }
        item {
            GroupedSection(header = stringResource(R.string.settings_about)) {
                GroupedRow(
                    title = stringResource(R.string.settings_version),
                    value = stringResource(
                        R.string.settings_version_value,
                        BuildConfig.VERSION_NAME,
                        BuildConfig.VERSION_CODE,
                    ),
                )
                GroupedRow(
                    title = stringResource(R.string.license),
                    value = LICENSE_NAME,
                    chevron = true,
                    onClick = actions.onOpenLicense,
                )
                GroupedRow(title = stringResource(R.string.credits), chevron = true, onClick = actions.onOpenCredits)
                // The legal pages open in the browser; nothing is loaded until tapped.
                val uriHandler = LocalUriHandler.current
                GroupedRow(
                    title = stringResource(R.string.settings_privacy_policy),
                    chevron = true,
                    onClick = { runCatching { uriHandler.openUri(PRIVACY_URL) } },
                )
                GroupedRow(
                    title = stringResource(R.string.settings_terms),
                    chevron = true,
                    onClick = { runCatching { uriHandler.openUri(TERMS_URL) } },
                )
            }
        }
    }
}

@Composable
private fun AppearanceSection(settings: AppSettings, actions: SettingsActions) {
    GroupedSection(header = stringResource(R.string.settings_appearance)) {
        ChoiceRow(
            title = stringResource(R.string.settings_theme),
            options = ThemeMode.entries.map { stringResource(it.label) },
            selectedIndex = settings.themeMode.ordinal,
            onSelected = { actions.onThemeMode(ThemeMode.entries[it]) },
        )
        GroupedRow(
            title = stringResource(R.string.settings_accent),
            value = if (settings.monochrome) {
                stringResource(R.string.accent_monochrome)
            } else {
                Color(settings.accentColor).toHexString()
            },
            chevron = true,
            onClick = actions.onAccentClick,
            trailing = { Box(Modifier.size(22.dp).background(AppTheme.colors.accent, CircleShape)) },
        )
        GroupedRow(
            title = stringResource(R.string.settings_font),
            value = stringResource(settings.font.title),
            chevron = true,
            onClick = actions.onFontClick,
        )
        GroupedSwitchRow(
            title = stringResource(R.string.settings_animations),
            checked = settings.animationsEnabled,
            onCheckedChange = actions.onAnimations,
            help = stringResource(R.string.settings_animations_about),
        )
        GroupedSwitchRow(
            title = stringResource(R.string.settings_blur),
            subtitle = if (deviceSupportsBlur) null else stringResource(R.string.settings_blur_needs),
            checked = settings.blurEnabled && deviceSupportsBlur,
            onCheckedChange = actions.onBlur,
            enabled = deviceSupportsBlur,
            help = stringResource(R.string.settings_blur_about),
        )
    }
}

/** What the app opens with, and how one gets around from there. */
@Composable
private fun NavigationSection(settings: AppSettings, actions: SettingsActions) {
    GroupedSection(header = stringResource(R.string.settings_navigation)) {
        ChoiceRow(
            title = stringResource(R.string.settings_main_screen),
            help = stringResource(R.string.settings_main_screen_about),
            options = MainScreen.entries.map { stringResource(it.label) },
            selectedIndex = settings.mainScreen.ordinal,
            onSelected = { actions.onMainScreen(MainScreen.entries[it]) },
        )
        ChoiceRow(
            title = stringResource(R.string.settings_search_bar),
            help = stringResource(R.string.settings_search_bar_about),
            options = SearchBarPlace.entries.map { stringResource(it.label) },
            selectedIndex = settings.searchBar.ordinal,
            onSelected = { actions.onSearchBar(SearchBarPlace.entries[it]) },
        )
        GroupedSwitchRow(
            title = stringResource(R.string.settings_search_dashboard),
            checked = settings.searchOnDashboard,
            onCheckedChange = actions.onSearchOnDashboard,
        )
    }
}

private val SearchBarPlace.label: Int
    get() = when (this) {
        SearchBarPlace.Top -> R.string.settings_search_top
        SearchBarPlace.Bottom -> R.string.settings_search_bottom
    }

/** A setting with a few choices, which are all there to be seen below its [title]. */
@Composable
private fun ChoiceRow(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    help: String? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 10.dp)) {
        Row(Modifier.heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = AppTheme.typography.body, color = AppTheme.colors.label)
            if (help != null) Explanation(title, help)
        }
        SegmentedControl(options, selectedIndex, onSelected, Modifier.padding(top = 2.dp))
    }
}

/** The name shown for each theme choice. Kept here so the settings model stays free of UI resources. */
private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.System -> R.string.theme_system
        ThemeMode.Light -> R.string.theme_light
        ThemeMode.Dark -> R.string.theme_dark
    }

private val MainScreen.label: Int
    get() = when (this) {
        MainScreen.Dashboard -> R.string.dashboard
        MainScreen.Terminal -> R.string.feature_terminal_title
    }

@Preview
@Composable
private fun SettingsScreenPreview() {
    AppTheme { SettingsContent(AppSettings(), SettingsActions()) }
}
