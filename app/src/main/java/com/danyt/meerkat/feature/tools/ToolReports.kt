package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.help.IntroHandle

/** A tool's top-right buttons: the introduction, when turned on, and the report, once there is a result. */
@Composable
internal fun RowScope.ToolActions(intro: IntroHandle, hasReport: Boolean, onReport: () -> Unit) {
    if (intro.enabled) IconButton(AppIcons.Info, stringResource(R.string.intro_button), intro.open)
    IconButton(
        icon = AppIcons.Reports,
        contentDescription = stringResource(R.string.report_button),
        onClick = onReport,
        enabled = hasReport,
    )
}
