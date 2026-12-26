package com.danyt.meerkat.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.Badge
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HoldMenu
import com.danyt.meerkat.core.design.HoldMenuOption
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.TitleHint
import com.danyt.meerkat.core.design.holdMenuSource
import com.danyt.meerkat.core.design.rememberHoldMenuState
import com.danyt.meerkat.core.settings.MainScreen

/**
 * Every tool in one list, whether or not it is on the dashboard.
 *
 * @param before the one of dashboard and terminal that [onBack] goes back to. The other one has a button here.
 */
@Composable
fun FeaturesScreen(
    viewModel: FeaturesViewModel,
    onOpenFeature: (String) -> Unit,
    onBack: () -> Unit,
    before: MainScreen,
    onOpenOther: (MainScreen) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    FeaturesContent(state, onOpenFeature, onBack, before, onOpenOther, onOpenSettings)
}

@Composable
private fun FeaturesContent(
    state: FeaturesUiState,
    onOpenFeature: (String) -> Unit,
    onBack: () -> Unit,
    before: MainScreen,
    onOpenOther: (MainScreen) -> Unit,
    onOpenSettings: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.all_tools),
        onTitleClick = onBack,
        titleHint = TitleHint(before.icon, stringResource(before.title)),
        actions = {
            val other = MainScreen.entries.first { it != before }
            IconButton(other.icon, stringResource(other.title), onClick = { onOpenOther(other) })
            IconButton(AppIcons.Settings, stringResource(R.string.settings), onOpenSettings)
        },
    ) {
        item {
            GroupedSection {
                state.items.forEach { item ->
                    // A tool with tabs offers them on a long press: slide to one and lift, or tap it.
                    val tabs = item.tabs.takeIf { item.built }.orEmpty()
                    val tabMenu = rememberHoldMenuState()
                    val openTab = { index: Int -> onOpenFeature(tabs[index].route) }
                    Box {
                        GroupedRow(
                            title = stringResource(item.title),
                            modifier = if (tabs.isNotEmpty()) Modifier.holdMenuSource(tabMenu, openTab) else Modifier,
                            subtitle = stringResource(item.subtitle),
                            icon = item.icon,
                            chevron = true,
                            onClick = { onOpenFeature(item.route) },
                            trailing = when {
                                !item.built -> ({ Badge(stringResource(R.string.soon)) })
                                item.isNew -> ({ Badge(stringResource(R.string.badge_new), emphasized = true) })
                                else -> null
                            },
                            onLongClick = if (tabs.isNotEmpty()) tabMenu::open else null,
                        )
                        if (tabs.isNotEmpty()) {
                            HoldMenu(tabMenu, tabs.map { HoldMenuOption(stringResource(it.title), it.icon) }, openTab)
                        }
                    }
                }
            }
        }
    }
}

private val MainScreen.icon: ImageVector
    get() = when (this) {
        MainScreen.Dashboard -> AppIcons.Grid
        MainScreen.Terminal -> AppIcons.Prompt
    }

private val MainScreen.title: Int
    get() = when (this) {
        MainScreen.Dashboard -> R.string.dashboard
        MainScreen.Terminal -> R.string.feature_terminal_title
    }

@Preview
@Composable
private fun FeaturesScreenPreview() {
    AppTheme {
        FeaturesContent(
            state = FeaturesUiState(
                listOf(
                    HomeItem("lan", R.string.feature_lan_title, R.string.feature_lan_description, AppIcons.Lan, true),
                    HomeItem(
                        route = "ssh",
                        title = R.string.feature_ssh_title,
                        subtitle = R.string.feature_ssh_description,
                        icon = AppIcons.Terminal,
                        built = false,
                    ),
                ),
            ),
            onOpenFeature = {},
            onBack = {},
            before = MainScreen.Dashboard,
            onOpenOther = {},
            onOpenSettings = {},
        )
    }
}
