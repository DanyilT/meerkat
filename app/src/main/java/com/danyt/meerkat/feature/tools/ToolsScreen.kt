package com.danyt.meerkat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.Badge
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoItem
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.settings.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Which of the Tools' tools carry a "New" badge, by route. */
class ToolsViewModel(settingsRepository: SettingsRepository) : ViewModel() {
    val newTools: StateFlow<Set<String>> = settingsRepository.settings
        .map { it.newTools }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
}

/**
 * Tools: a plain list of small tools, each opening its own screen. Unlike Nearby there is no tab switcher, since
 * the tools have little in common.
 *
 * @param routeOf the route that opens a tool, also its key in the "New" badges.
 * @param onOpen opens a tool by its route, taking away its "New" badge.
 */
@Composable
fun ToolsScreen(
    viewModel: ToolsViewModel,
    intros: Intros,
    routeOf: (ToolsTab) -> String,
    onOpen: (route: String) -> Unit,
    onBack: () -> Unit,
) {
    val newTools by viewModel.newTools.collectAsStateWithLifecycle()
    val intro = rememberIntro(intros, IntroKeys.TOOLS)
    ToolsContent(newTools, routeOf, onOpen, onBack, onInfo = intro.open.takeIf { intro.enabled })
    IntroDialog(intro, stringResource(R.string.feature_tools_title)) {
        InfoText(stringResource(R.string.intro_tools_what))
        InfoText(stringResource(R.string.intro_tools_tip))
    }
}

@Composable
private fun ToolsContent(
    newTools: Set<String>,
    routeOf: (ToolsTab) -> String,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
    onInfo: (() -> Unit)? = null,
) {
    AppScaffold(
        title = stringResource(R.string.feature_tools_title),
        onTitleClick = onBack,
        actions = { onInfo?.let { IconButton(AppIcons.Info, stringResource(R.string.intro_button), it) } },
    ) {
        item(key = "tools") {
            GroupedSection {
                ToolsTab.entries.forEach { tool ->
                    val route = routeOf(tool)
                    GroupedRow(
                        title = stringResource(tool.title),
                        subtitle = stringResource(tool.description),
                        icon = tool.icon,
                        chevron = true,
                        onClick = { onOpen(route) },
                        titleAccessory = if (route in newTools) {
                            { Badge(stringResource(R.string.badge_new), emphasized = true) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

@Preview
@Composable
private fun ToolsScreenPreview() {
    AppTheme {
        ToolsContent(setOf("tools/ping"), { "tools/${it.key}" }, {}, {})
    }
}
