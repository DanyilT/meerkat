package com.danyt.meerkat.feature.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Each library as a pair of string resources: its name, and one line about it with its license. */
private val Libraries = listOf(
    R.string.credits_compose to R.string.credits_compose_line,
    R.string.credits_androidx to R.string.credits_androidx_line,
    R.string.credits_kotlin to R.string.credits_kotlin_line,
    R.string.credits_haze to R.string.credits_haze_line,
    R.string.credits_jsch to R.string.credits_jsch_line,
    R.string.credits_bouncycastle to R.string.credits_bouncycastle_line,
)

/** The same for the fonts that come with the app. */
private val Fonts = listOf(
    R.string.font_opendyslexic to R.string.credits_opendyslexic_line,
    R.string.font_lexend to R.string.credits_lexend_line,
)

/** Lists the libraries and fonts the app is built with, one line each, and leads to their licenses. */
@Composable
fun CreditsScreen(onBack: () -> Unit, onOpenNotices: () -> Unit) {
    AppScaffold(title = stringResource(R.string.credits), onTitleClick = onBack) {
        item {
            GroupedSection(header = stringResource(R.string.credits_libraries)) {
                Libraries.forEach { (name, line) ->
                    GroupedRow(title = stringResource(name), subtitle = stringResource(line))
                }
            }
        }
        item {
            GroupedSection(header = stringResource(R.string.credits_fonts)) {
                Fonts.forEach { (name, line) ->
                    GroupedRow(title = stringResource(name), subtitle = stringResource(line))
                }
            }
        }
        item {
            GroupedSection {
                GroupedRow(
                    title = stringResource(R.string.credits_notices),
                    subtitle = stringResource(R.string.credits_notices_line),
                    chevron = true,
                    onClick = onOpenNotices,
                )
            }
        }
    }
}

/** The licenses of the libraries and fonts, word for word, as most of them ask of an app that contains them. */
@Composable
fun NoticesScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    val text by produceState(emptyList(), resources) {
        value = withContext(Dispatchers.IO) {
            val file = resources.openRawResource(R.raw.library_licenses)
            file.bufferedReader().use { it.readText() }.trim().split("\n\n")
        }
    }
    AppScaffold(title = stringResource(R.string.credits_notices), onTitleClick = onBack) {
        items(text) { paragraph ->
            val isTitle = paragraph.startsWith(TITLE_MARK)
            Text(
                text = paragraph.removePrefix(TITLE_MARK),
                style = if (isTitle) AppTheme.typography.headline else AppTheme.typography.caption,
                color = if (isTitle) AppTheme.colors.label else AppTheme.colors.secondaryLabel,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = if (isTitle) 18.dp else 0.dp, bottom = 10.dp),
            )
        }
    }
}

private const val TITLE_MARK = "# "

@Preview
@Composable
private fun CreditsScreenPreview() {
    AppTheme { CreditsScreen(onBack = {}, onOpenNotices = {}) }
}
