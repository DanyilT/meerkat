package com.danyt.meerkat.feature.tools

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.Menu
import com.danyt.meerkat.core.design.MenuItem
import com.danyt.meerkat.core.net.ConnectProblem
import com.danyt.meerkat.core.permission.openAppSettings
import com.danyt.meerkat.core.permission.rememberLocalNetworkRequest

/** The side padding of a tool's form, matching grouped sections. */
internal val ToolInset = Modifier.padding(horizontal = 16.dp)

/**
 * Returns a function that asks for local network access, which Android 17 wants for hosts on the local network, and
 * then calls [onGranted]. When the user says no, or Android no longer asks, a dialog explains it and leads to the
 * settings.
 */
@Composable
internal fun rememberLocalAccess(onGranted: () -> Unit): () -> Unit {
    val context = LocalContext.current
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLocalNetworkRequest { granted -> if (granted) onGranted() else refused = true }
    if (refused) {
        ConfirmDialog(
            title = stringResource(R.string.lan_access_title),
            message = stringResource(R.string.tool_access_message),
            confirmLabel = stringResource(R.string.lan_access_open_settings),
            onConfirm = {
                refused = false
                openAppSettings(context)
            },
            onDismiss = { refused = false },
        )
    }
    return ask
}

/** A row that shows the current choice and opens a menu of [options] when tapped. */
@Composable
internal fun <T> PickRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onPick: (T) -> Unit,
    enabled: Boolean = true,
) {
    var picking by remember { mutableStateOf(false) }
    Box {
        GroupedRow(
            title = title,
            value = label(selected),
            enabled = enabled,
            onClick = { picking = true },
            trailing = {
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = AppTheme.colors.tertiaryLabel,
                    modifier = Modifier.size(15.dp),
                )
            },
        )
        PickMenu(picking, options, selected, label, onPick, onDismiss = { picking = false })
    }
}

/** The same choice as a small pill, for where a whole row takes too much room. [text] says what is chosen. */
@Composable
internal fun <T> PickPill(
    text: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onPick: (T) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    val colors = AppTheme.colors
    Box {
        Row(
            modifier = Modifier
                .height(40.dp)
                .clip(CircleShape)
                .border(1.dp, colors.outline, CircleShape)
                .clickable(role = Role.DropdownList) { picking = true }
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = AppTheme.typography.subhead, color = colors.label, maxLines = 1)
            Icon(AppIcons.ChevronDown, contentDescription = null, Modifier.size(13.dp), tint = colors.tertiaryLabel)
        }
        PickMenu(picking, options, selected, label, onPick, onDismiss = { picking = false })
    }
}

@Composable
private fun <T> PickMenu(
    expanded: Boolean,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    Menu(expanded, onDismiss) {
        options.forEach { option ->
            MenuItem(
                text = label(option),
                onClick = {
                    onDismiss()
                    onPick(option)
                },
                trailing = if (option == selected) {
                    { Icon(AppIcons.Check, contentDescription = null, tint = AppTheme.colors.accent) }
                } else {
                    null
                },
            )
        }
    }
}

/** A row of labelled figures, such as "Sent 10 · Received 9 · Loss 10 %". */
@Composable
internal fun StatRow(stats: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.forEach { (label, value) ->
            Column(
                Modifier
                    .weight(1f)
                    .background(colors.fill, RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(label, style = AppTheme.typography.caption, color = colors.secondaryLabel, maxLines = 1)
                Text(
                    text = value,
                    style = AppTheme.typography.headline,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.label,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Why a connection could not be made, in words. */
internal val ConnectProblem.message: Int
    get() = when (this) {
        ConnectProblem.UnknownHost -> R.string.tool_unknown_host
        ConnectProblem.Refused -> R.string.tool_connect_refused
        ConnectProblem.Timeout -> R.string.tool_connect_timeout
        ConnectProblem.NoRoute -> R.string.tool_ping_no_route
        ConnectProblem.Failed -> R.string.tool_failed
    }

/** An exact number of bytes, such as "1,024 bytes". */
internal fun Resources.bytes(count: Long): String =
    getQuantityString(R.plurals.byte_count, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), "%,d".format(count))

/** A round-trip time as "12.3 ms", with fewer decimals for longer times. */
internal fun Resources.millis(millis: Double): String = getString(
    R.string.tool_millis,
    when {
        millis < 10 -> "%.2f".format(millis)
        millis < 100 -> "%.1f".format(millis)
        else -> "%.0f".format(millis)
    },
)
