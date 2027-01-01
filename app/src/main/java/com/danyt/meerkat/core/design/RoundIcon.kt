package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * An [icon] on a round tile in the accent color.
 *
 * @param name what screen readers say, where the icon tells something that is not written next to it.
 * @param soft only tints the tile, for lists where many of them stand below each other and one is to stand out.
 */
@Composable
fun RoundIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    soft: Boolean = false,
    name: String? = null,
) {
    val colors = AppTheme.colors
    Box(
        modifier = modifier
            .size(size)
            .background(if (soft) colors.accent.copy(alpha = SOFT_ALPHA) else colors.accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = name,
            tint = if (soft) colors.accent else colors.onAccent,
            modifier = Modifier.size(size * ICON_PART),
        )
    }
}

private const val SOFT_ALPHA = 0.14f
private const val ICON_PART = 0.58f

@Preview
@Composable
private fun RoundIconPreview() {
    AppTheme {
        Row(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RoundIcon(AppIcons.Phone)
            RoundIcon(AppIcons.Router, soft = true)
            RoundIcon(AppIcons.Wifi, size = 46.dp)
        }
    }
}
