package com.danyt.meerkat.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AccentPresets
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.InfoTextWithIcon
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.toHexString
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.settings.ThemeMode

/**
 * Welcomes a new user, once, over whichever main screen they have: what the app is, which tools work today, how it
 * should look, and what it should open with. Every choice takes effect at once, also behind this window.
 */
@Composable
fun Welcome(viewModel: HomeViewModel, intros: Intros) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val intro = rememberIntro(intros, IntroKeys.HOME)
    // Wait for the saved layout, so the window lists the right tools from its first frame.
    if (state.loaded) {
        IntroDialog(intro, stringResource(R.string.intro_home_title)) {
            WelcomeContent(state, viewModel::setThemeMode, viewModel::setAccent, viewModel::setMainScreen)
        }
    }
}

@Composable
private fun ColumnScope.WelcomeContent(
    state: HomeUiState,
    onTheme: (ThemeMode) -> Unit,
    onAccent: (Int) -> Unit,
    onMainScreen: (MainScreen) -> Unit,
) {
    val colors = AppTheme.colors
    InfoText(stringResource(R.string.intro_home_what))
    InfoHeading(stringResource(R.string.intro_home_tools))
    // Each tool as its icon and name, with the one-line description below. Spacing keeps them apart.
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        (state.tiles + state.hidden).filter { it.built }.forEach { tool ->
            Column {
                val titleStyle = AppTheme.typography.headline
                val iconSize = with(LocalDensity.current) { titleStyle.fontSize.toDp() }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(tool.icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(iconSize))
                    Text(
                        text = stringResource(tool.title),
                        style = titleStyle,
                        color = colors.label,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Text(
                    text = stringResource(tool.subtitle),
                    style = AppTheme.typography.subhead,
                    color = colors.secondaryLabel,
                    modifier = Modifier.padding(start = iconSize + 8.dp, top = 2.dp),
                )
            }
        }
    }
    InfoTextWithIcon(stringResource(R.string.intro_home_dashboard), AppIcons.Edit)
    InfoTextWithIcon(stringResource(R.string.intro_home_all), AppIcons.Prompt)
    InfoText(stringResource(R.string.intro_home_back))
    InfoHeading(stringResource(R.string.settings_appearance))
    val themeLabels = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark)
    SegmentedControl(
        options = themeLabels.map { stringResource(it) },
        selectedIndex = state.themeMode.ordinal,
        onSelected = { onTheme(ThemeMode.entries[it]) },
    )
    // The same swatches as the accent sheet in Settings: a full-height touch area with no press highlight.
    Row(Modifier.fillMaxWidth()) {
        AccentPresets.forEach { preset ->
            val selected = preset.toArgb() == state.accentColor
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClickLabel = preset.toHexString(),
                    ) { onAccent(preset.toArgb()) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .border(2.dp, if (selected) colors.label else Color.Transparent, CircleShape)
                        .padding(5.dp)
                        .background(preset, CircleShape),
                )
            }
        }
    }
    InfoHeading(stringResource(R.string.settings_main_screen))
    InfoText(stringResource(R.string.intro_home_main_screen))
    SegmentedControl(
        options = listOf(stringResource(R.string.dashboard), stringResource(R.string.feature_terminal_title)),
        selectedIndex = state.mainScreen.ordinal,
        onSelected = { onMainScreen(MainScreen.entries[it]) },
    )
    InfoText(stringResource(R.string.intro_home_more))
}

@Preview
@Composable
private fun WelcomePreview() {
    AppTheme {
        val tool = HomeItem("lan", R.string.feature_lan_title, R.string.feature_lan_description, AppIcons.Lan, true)
        Column(Modifier.background(AppTheme.colors.background).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            WelcomeContent(HomeUiState(listOf(tool), loaded = true), {}, {}, {})
        }
    }
}
