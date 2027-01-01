package com.danyt.meerkat.core.help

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.rememberSheetGate
import com.danyt.meerkat.core.design.unfolds

/**
 * Something that came with a version of the app.
 *
 * @property route where it is to be seen, or null for what is everywhere.
 */
class News(
    val icon: ImageVector,
    @param:StringRes val title: Int,
    @param:StringRes val text: Int,
    val route: String? = null,
)

/**
 * A version of the app, and what came with it.
 *
 * @property code its version code, which grows with every version.
 * @property about it in a few words, for the list of the earlier ones.
 */
class Version(val name: String, val code: Int, @param:StringRes val about: Int, val news: List<News>)

/**
 * Tells what the latest of [versions] has brought, and the earlier ones when they are unfolded, back to the first.
 *
 * @param changesUrl the page with all changes. It opens in the browser, when it is tapped.
 * @param onOpen opens a route. The sheet is there again when the user comes back.
 */
@Composable
fun WhatsNewSheet(
    versions: List<Version>,
    changesUrl: String,
    onOpen: (route: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val gate = rememberSheetGate()
    // Outside of the sheet, which is another one when the device is turned.
    var unfolded by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    if (!gate.isOpen) return
    val uriHandler = LocalUriHandler.current
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.news_title)) {
        val follow = { route: String -> gate.leave { onOpen(route) } }
        val latest = versions.first()
        GroupedSection(header = stringResource(R.string.news_version, latest.name)) { NewsRows(latest.news, follow) }
        GroupedSection(header = stringResource(R.string.news_earlier)) {
            versions.drop(1).forEach { version ->
                val isOpen = version.code in unfolded
                EarlierVersion(version, isOpen, follow) {
                    unfolded = if (isOpen) unfolded - version.code else unfolded + version.code
                }
            }
        }
        GroupedSection {
            GroupedRow(
                title = stringResource(R.string.news_all),
                titleColor = AppTheme.colors.accent,
                onClick = { runCatching { uriHandler.openUri(changesUrl) } },
            )
        }
    }
}

@Composable
private fun NewsRows(news: List<News>, onOpen: (route: String) -> Unit) {
    news.forEach {
        GroupedRow(
            title = stringResource(it.title),
            subtitle = stringResource(it.text),
            icon = it.icon,
            chevron = it.route != null,
            onClick = it.route?.let { route -> { onOpen(route) } },
        )
    }
}

/** A version that came before, which unfolds with a tap. */
@Composable
private fun EarlierVersion(version: Version, isOpen: Boolean, onOpen: (String) -> Unit, onToggle: () -> Unit) {
    val animate = AppTheme.animationsEnabled
    val turned by animateFloatAsState(
        targetValue = if (isOpen) 180f else 0f,
        animationSpec = if (animate) tween(UNFOLD_MILLIS) else snap(),
        label = "chevron",
    )
    Column {
        GroupedRow(
            title = version.name,
            modifier = Modifier.unfolds(isOpen, onToggle),
            subtitle = stringResource(version.about),
            onClick = onToggle,
            trailing = {
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = AppTheme.colors.secondaryLabel,
                    modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = turned },
                )
            },
        )
        AnimatedVisibility(
            visible = isOpen,
            enter = if (animate) expandVertically(tween(UNFOLD_MILLIS)) + fadeIn() else EnterTransition.None,
            exit = if (animate) shrinkVertically(tween(UNFOLD_MILLIS)) + fadeOut() else ExitTransition.None,
        ) {
            Column(Modifier.padding(bottom = 6.dp)) { NewsRows(version.news, onOpen) }
        }
    }
}

private const val UNFOLD_MILLIS = 240

@Preview
@Composable
private fun WhatsNewPreview() {
    AppTheme {
        val news = listOf(News(AppIcons.Search, R.string.search, R.string.toolbox_search, route = "search"))
        Column(Modifier.background(AppTheme.colors.background).padding(vertical = 16.dp)) {
            GroupedSection(header = "Version 1.1") { NewsRows(news) {} }
            GroupedSection(header = "Earlier versions") {
                EarlierVersion(Version("1.0", 1, R.string.search, news), isOpen = true, onOpen = {}, onToggle = {})
            }
        }
    }
}
