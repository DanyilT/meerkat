package com.danyt.meerkat.feature.home

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AccentSwatches
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.Corners
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.InfoTextWithIcon
import com.danyt.meerkat.core.design.RoundIcon
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.unfolds
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroHandle
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.settings.ThemeMode

/**
 * Welcomes a new user, once, over whichever main screen they have: what the app is, which tools work today, how it
 * should look, and what it should open with. Every choice takes effect at once, also behind this window.
 */
@Composable
fun Welcome(viewModel: HomeViewModel, intro: IntroHandle) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    IntroDialog(intro, stringResource(R.string.intro_home_title)) {
        WelcomeContent(state, viewModel::setThemeMode, viewModel::setAccent, viewModel::setMainScreen)
    }
}

@Composable
private fun ColumnScope.WelcomeContent(
    state: HomeUiState,
    onTheme: (ThemeMode) -> Unit,
    onAccent: (Int) -> Unit,
    onMainScreen: (MainScreen) -> Unit,
) {
    InfoText(stringResource(R.string.intro_home_what))
    InfoHeading(stringResource(R.string.intro_home_tools))
    ToolGrid((state.tiles + state.hidden).filter { it.built && it.parent == null })
    InfoTextWithIcon(stringResource(R.string.intro_home_all), AppIcons.Bullets)
    InfoTextWithIcon(stringResource(R.string.intro_home_dashboard), AppIcons.Edit)
    InfoText(stringResource(R.string.intro_home_back))
    InfoHeading(stringResource(R.string.settings_appearance))
    val themeLabels = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark)
    SegmentedControl(
        options = themeLabels.map { stringResource(it) },
        selectedIndex = state.themeMode.ordinal,
        onSelected = { onTheme(ThemeMode.entries[it]) },
    )
    AccentSwatches(state.accentColor?.let { Color(it) }, onPick = { onAccent(it.toArgb()) })
    InfoHeading(stringResource(R.string.intro_home_main_screen_title))
    InfoText(stringResource(R.string.intro_home_main_screen))
    SegmentedControl(
        options = listOf(stringResource(R.string.dashboard), stringResource(R.string.feature_terminal_title)),
        selectedIndex = state.mainScreen.ordinal,
        onSelected = { onMainScreen(MainScreen.entries[it]) },
    )
    InfoText(stringResource(R.string.intro_home_more))
}

/**
 * The tools as icons with their names, next to each other. What each of them does is on its tile. Those that have
 * others inside have a chevron. A tap fills their icon with the accent color, and unfolds the others below the row.
 */
@Composable
private fun ToolGrid(tools: List<HomeItem>) = BoxWithConstraints {
    val columns = (maxWidth / (ToolWidth * LocalDensity.current.fontScale)).toInt().coerceIn(2, MAX_COLUMNS)
    var unfolded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val animate = AppTheme.animationsEnabled
    Column(Modifier.padding(vertical = 4.dp)) {
        tools.chunked(columns).forEach { row ->
            GridRow(row, columns) { tool ->
                val isOpen = tool.route in unfolded
                val toggle = { unfolded = if (isOpen) unfolded - tool.route else unfolded + tool.route }
                GridCell(tool.title, isOpen, toggle.takeIf { tool.tabs.isNotEmpty() }) {
                    ToolIcon(tool.icon, isFilled = isOpen)
                }
            }
            row.forEach { tool ->
                AnimatedVisibility(
                    visible = tool.route in unfolded,
                    enter = if (animate) expandVertically(tween(UNFOLD_MILLIS)) + fadeIn() else EnterTransition.None,
                    exit = if (animate) shrinkVertically(tween(UNFOLD_MILLIS)) + fadeOut() else ExitTransition.None,
                ) {
                    Column {
                        tool.tabs.chunked(columns).forEach { tabs ->
                            GridRow(tabs, columns) { tab -> GridCell(tab.title) { QuietIcon(tab.icon) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> GridRow(cells: List<T>, columns: Int, cell: @Composable (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        cells.forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { cell(it) } }
        // The last row stays in line with the others.
        repeat(columns - cells.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** An icon with a name below it. With [onToggle] there is more inside, which a chevron says. */
@Composable
private fun GridCell(
    @StringRes title: Int,
    isOpen: Boolean = false,
    onToggle: (() -> Unit)? = null,
    icon: @Composable () -> Unit,
) {
    val colors = AppTheme.colors
    val turned by animateFloatAsState(
        targetValue = if (isOpen) 180f else 0f,
        animationSpec = if (AppTheme.animationsEnabled) tween(UNFOLD_MILLIS) else snap(),
        label = "chevron",
    )
    val click = if (onToggle != null) {
        Modifier.unfolds(isOpen, onToggle).clickable(role = Role.Button, onClick = onToggle)
    } else {
        Modifier
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Corners.Figure))
            .then(click)
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(title),
                style = AppTheme.typography.caption,
                color = colors.label,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (onToggle != null) {
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.padding(start = 3.dp).size(11.dp).graphicsLayer { rotationZ = turned },
                )
            }
        }
    }
}

/** The icon of a tool. It [isFilled] with the accent color for as long as it shows what is inside. */
@Composable
private fun ToolIcon(icon: ImageVector, isFilled: Boolean) {
    val filling by animateFloatAsState(
        targetValue = if (isFilled) 1f else 0f,
        animationSpec = if (AppTheme.animationsEnabled) tween(UNFOLD_MILLIS) else snap(),
        label = "filling",
    )
    Box {
        RoundIcon(icon, size = 44.dp, soft = true)
        if (filling > 0f) RoundIcon(icon, Modifier.alpha(filling), size = 44.dp)
    }
}

/** For what is inside of another tool: without the accent color, and a little smaller. */
@Composable
private fun QuietIcon(icon: ImageVector) {
    val colors = AppTheme.colors
    Box(Modifier.size(38.dp).background(colors.fill, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = colors.secondaryLabel, modifier = Modifier.size(20.dp))
    }
}

private const val UNFOLD_MILLIS = 220

/** The room that a tool's name needs, at the usual text size. */
private val ToolWidth = 72.dp
private const val MAX_COLUMNS = 4

@Preview
@Composable
private fun WelcomePreview() {
    AppTheme {
        val tools = List(8) {
            val tabs = List(if (it == 3) 4 else 0) { tab -> HomeTab("$tab", R.string.nearby_tab_wifi, AppIcons.Wifi) }
            val title = R.string.feature_lan_title
            HomeItem("$it", title, subtitle = title, AppIcons.Lan, built = true, tabs = tabs)
        }
        Column(Modifier.background(AppTheme.colors.background).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            WelcomeContent(HomeUiState(tools), {}, {}, {})
        }
    }
}
