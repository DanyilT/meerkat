package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/** A row that shows the current choice and opens a menu of [options] when tapped. */
@Composable
fun <T> PickRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onPick: (T) -> Unit,
    enabled: Boolean = true,
    more: (@Composable (close: () -> Unit) -> Unit)? = null,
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
        PickMenu(picking, options, selected, label, onPick, onDismiss = { picking = false }, more)
    }
}

/** The same choice as a small pill, for where a whole row takes too much room. [text] says what is chosen. */
@Composable
fun <T> PickPill(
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
    more: (@Composable (close: () -> Unit) -> Unit)? = null,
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
        more?.invoke(onDismiss)
    }
}

@Preview
@Composable
private fun PickRowPreview() {
    AppTheme {
        Column(
            modifier = Modifier.background(AppTheme.colors.background).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GroupedSection { PickRow("Record type", listOf("A", "AAAA"), "A", { it }, onPick = {}) }
            PickPill("Ends with LF", listOf("LF", "CR LF"), "LF", { it }, onPick = {})
        }
    }
}
