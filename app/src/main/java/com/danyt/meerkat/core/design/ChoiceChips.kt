package com.danyt.meerkat.core.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * A choice of one option among many, as pills that wrap onto as many rows as they need. Each pill is as wide as
 * its text. The chosen one is filled with the accent colour, like the selection of a [SegmentedControl]; the
 * others are outlined.
 *
 * @param selectedIndex the chosen pill, or -1 for none.
 * @param onSelected called with the tapped pill, also when it is already the chosen one (so it can be cleared).
 */
@Composable
fun ChoiceChips(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val animate = AppTheme.animationsEnabled
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEachIndexed { index, label ->
            val chosen = index == selectedIndex
            val fill by animateColorAsState(
                targetValue = if (chosen) colors.accent else colors.card,
                animationSpec = if (animate) tween(180) else snap(),
                label = "chipFill",
            )
            Text(
                text = label,
                style = AppTheme.typography.subhead,
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                color = if (chosen) colors.onAccent else colors.label,
                maxLines = 1,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(fill, CircleShape)
                    .border(1.dp, if (chosen) colors.accent else colors.outline, CircleShape)
                    .semantics { selected = chosen }
                    .clickable(role = Role.Tab) { onSelected(index) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}

@Preview(widthDp = 360)
@Composable
private fun ChoiceChipsPreview() {
    AppTheme {
        ChoiceChips(
            options = listOf("All", "Device", "Screen", "Cameras", "Chip", "Memory", "Storage", "Battery", "Wireless"),
            selectedIndex = 0,
            onSelected = {},
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
        )
    }
}
