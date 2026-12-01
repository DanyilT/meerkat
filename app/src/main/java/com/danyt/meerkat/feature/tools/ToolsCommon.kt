package com.danyt.meerkat.feature.tools

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.Menu
import com.danyt.meerkat.core.design.MenuItem

/** The side padding of a tool's form, matching grouped sections. */
internal val ToolInset = Modifier.padding(horizontal = 16.dp)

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
        Menu(expanded = picking, onDismiss = { picking = false }) {
            options.forEach { option ->
                MenuItem(
                    text = label(option),
                    onClick = {
                        picking = false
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

/** A round-trip time as "12.3 ms", with fewer decimals for longer times. */
internal fun Resources.millis(millis: Double): String = getString(
    R.string.tool_millis,
    when {
        millis < 10 -> "%.2f".format(millis)
        millis < 100 -> "%.1f".format(millis)
        else -> "%.0f".format(millis)
    },
)
