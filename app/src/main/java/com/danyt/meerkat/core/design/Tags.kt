package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * Small words that say what something in a list has, such as "Web", "SSH", and "Files". They cannot be tapped.
 *
 * @param limit how many are shown at most. How many more there are stands behind them, as in "+4".
 */
@Composable
fun Tags(texts: List<String>, modifier: Modifier = Modifier, limit: Int = 4) {
    if (texts.isEmpty()) return
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // "+1" takes the room of the word it stands for.
        val shown = if (texts.size > limit + 1) texts.take(limit) else texts
        shown.forEach { Tag(it) }
        if (shown.size < texts.size) Tag("+${texts.size - shown.size}")
    }
}

@Composable
private fun Tag(text: String) = Text(
    text = text,
    style = AppTheme.typography.caption,
    color = AppTheme.colors.label.copy(alpha = 0.78f),
    maxLines = 1,
    modifier = Modifier
        .background(AppTheme.colors.fill, RoundedCornerShape(Corners.Tag))
        .padding(horizontal = 8.dp, vertical = 2.dp),
)

@Preview
@Composable
private fun TagsPreview() {
    AppTheme {
        Column(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Tags(listOf("Web", "SSH"))
            Tags(listOf("Web", "SSH", "Files", "Print", "Media", "DNS"), limit = 3)
        }
    }
}
