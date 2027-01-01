package com.danyt.meerkat.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.appTypography
import com.danyt.meerkat.core.design.onlyForTheEye
import com.danyt.meerkat.core.settings.AppFont

/** The fonts to choose from, each shown in itself. A tap uses one at once, also behind this sheet. */
@Composable
internal fun FontSheet(selected: AppFont, onPick: (AppFont) -> Unit, onDismiss: () -> Unit) {
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.settings_font)) {
        GroupedSection(footer = stringResource(R.string.settings_font_footer)) {
            AppFont.entries.forEach { font -> FontRow(font, isSelected = font == selected, onPick = { onPick(font) }) }
        }
    }
}

@Composable
private fun FontRow(font: AppFont, isSelected: Boolean, onPick: () -> Unit) {
    val colors = AppTheme.colors
    val type = remember(font) { appTypography(font) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(isSelected, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(font.title), style = type.headline, color = colors.label)
            Text(stringResource(font.about), style = type.subhead, color = colors.secondaryLabel)
            // What this app shows most, and the letters that are easiest to mix up.
            val sample = stringResource(R.string.font_sample)
            Text(sample, style = type.subhead, color = colors.label, modifier = Modifier.onlyForTheEye())
        }
        Icon(
            imageVector = AppIcons.Check,
            contentDescription = null,
            tint = colors.accent,
            // Its place is there for every font, so nothing moves with the choice.
            modifier = Modifier.padding(start = 12.dp).size(22.dp).alpha(if (isSelected) 1f else 0f),
        )
    }
}

@get:StringRes
internal val AppFont.title: Int
    get() = when (this) {
        AppFont.System -> R.string.font_system
        AppFont.OpenDyslexic -> R.string.font_opendyslexic
        AppFont.Lexend -> R.string.font_lexend
    }

@get:StringRes
private val AppFont.about: Int
    get() = when (this) {
        AppFont.System -> R.string.font_system_about
        AppFont.OpenDyslexic -> R.string.font_opendyslexic_about
        AppFont.Lexend -> R.string.font_lexend_about
    }

@Preview
@Composable
private fun FontRowsPreview() {
    AppTheme {
        GroupedSection { AppFont.entries.forEach { FontRow(it, isSelected = it == AppFont.Lexend, onPick = {}) } }
    }
}
