package com.danyt.meerkat.core.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import dev.chrisbanes.haze.HazeState

/**
 * Filled button in the accent color, for the main action on a screen or sheet.
 *
 * @param icon is shown instead of [text], where there is no room for that. Screen readers say the text all the same.
 * @param onHold called when it is held.
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    icon: ImageVector? = null,
    onHold: (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    BaseButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        background = if (destructive) colors.destructive else colors.accent,
        contentColor = if (destructive) Color.White else colors.onAccent,
        icon = icon,
        onHold = onHold,
    )
}

/**
 * Outlined button with accent text, for secondary actions. See [PrimaryButton] for [icon] and [onHold].
 *
 * @param progress how far that is what the button stops, from 0 to 1. It fills with color accordingly.
 */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    progress: Float? = null,
    icon: ImageVector? = null,
    onHold: (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    BaseButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        background = Color.Transparent,
        contentColor = if (destructive) colors.destructive else colors.accent,
        outline = colors.outline,
        progress = progress,
        icon = icon,
        onHold = onHold,
    )
}

/** A smaller button, for the end of a line on a card. Its place is as high as one needs it to be for a finger. */
@Composable
fun CompactButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, outlined: Boolean = false) {
    val colors = AppTheme.colors
    BaseButton(
        text = text,
        onClick = onClick,
        modifier = modifier.minimumInteractiveComponentSize(),
        enabled = true,
        background = if (outlined) Color.Transparent else colors.accent,
        contentColor = if (outlined) colors.accent else colors.onAccent,
        outline = if (outlined) colors.outline else Color.Transparent,
        minHeight = 40.dp,
        horizontalPadding = 16.dp,
        textStyle = AppTheme.typography.subhead.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Plain text button in the accent color, for low-emphasis actions and bar items. */
@Composable
fun TextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    emphasized: Boolean = false,
) {
    val colors = AppTheme.colors
    BaseButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        background = Color.Transparent,
        contentColor = if (destructive) colors.destructive else colors.accent,
        minHeight = 44.dp,
        horizontalPadding = 12.dp,
        textStyle = if (emphasized) AppTheme.typography.headline else AppTheme.typography.body,
    )
}

/** Round icon-only button in the accent color, sized for a 44dp touch target. Used in the top bar. */
@Composable
fun IconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = AppTheme.colors.accent,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * A button that floats over the end of a screen, on a glass pill with an icon in front of its [text]. Place it above
 * the bottom edge, and leave room below the content, so that it covers nothing.
 *
 * @param hazeState what it blurs, on devices that can.
 * @param isSmall for something that is only offered by the way.
 */
@Composable
fun FloatingButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    isSmall: Boolean = false,
) {
    val colors = AppTheme.colors
    GlassSurface(
        modifier = modifier
            .clip(CircleShape)
            .border(1.dp, colors.outline, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        shape = CircleShape,
        hazeState = hazeState,
    ) {
        Row(
            modifier = if (isSmall) {
                Modifier.heightIn(min = 40.dp).padding(start = 14.dp, end = 17.dp)
            } else {
                Modifier.heightIn(min = 48.dp).padding(start = 18.dp, end = 22.dp)
            },
            horizontalArrangement = Arrangement.spacedBy(if (isSmall) 7.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val type = AppTheme.typography
            val style = if (isSmall) type.subhead.copy(fontWeight = FontWeight.SemiBold) else type.headline
            Icon(icon, contentDescription = null, Modifier.size(if (isSmall) 14.dp else 20.dp), tint = colors.accent)
            Text(text, style = style, color = colors.accent, maxLines = 1)
        }
    }
}

@Composable
private fun BaseButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    background: Color,
    contentColor: Color,
    minHeight: Dp = 48.dp,
    horizontalPadding: Dp = 22.dp,
    textStyle: TextStyle = AppTheme.typography.headline,
    outline: Color = Color.Transparent,
    progress: Float? = null,
    icon: ImageVector? = null,
    onHold: (() -> Unit)? = null,
) {
    val click = if (onHold == null) {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onLongClickLabel = stringResource(R.string.label_name),
            onLongClick = onHold,
            onClick = onClick,
        )
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(background)
            .fillsUp(progress)
            .border(1.dp, outline, CircleShape)
            .then(click)
            .heightIn(min = minHeight)
            .padding(horizontal = if (icon == null) horizontalPadding else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = text, Modifier.size(22.dp), tint = contentColor)
            return@Box
        }
        Text(
            text = text,
            style = textStyle,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Two buttons next to each other leave little room on a narrow phone. Smaller is better than half the text.
            autoSize = sizesThatFit(textStyle),
        )
    }
}

/**
 * Fills what it is put on with the accent color, from the left, as [progress] goes from 0 to 1. Unlike a bar it takes
 * no room, so nothing moves when something starts or ends. Null for what is not running.
 */
@Composable
internal fun Modifier.fillsUp(progress: Float?): Modifier {
    val color = AppTheme.colors.accent.copy(alpha = FILL_ALPHA)
    val part = progress?.coerceIn(0f, 1f)
    val filled by animateFloatAsState(
        targetValue = part ?: 0f,
        // It is gone at once when it has ended, and does not run back.
        animationSpec = if (AppTheme.animationsEnabled && part != null) tween(FILL_MILLIS) else snap(),
        label = "progress",
    )
    val filling = drawBehind { drawRect(color, size = Size(size.width * filled, size.height)) }
    if (part == null) return filling
    return filling.semantics { progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f) }
}

private const val FILL_ALPHA = 0.16f
private const val FILL_MILLIS = 200

@Preview
@Composable
private fun ButtonsPreview() {
    AppTheme {
        Column(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PrimaryButton("Start Scan", onClick = {}, modifier = Modifier.fillMaxWidth())
            PrimaryButton("Delete", onClick = {}, modifier = Modifier.fillMaxWidth(), destructive = true)
            SecondaryButton("Cancel", onClick = {}, modifier = Modifier.fillMaxWidth())
            SecondaryButton("Stop", onClick = {}, modifier = Modifier.fillMaxWidth(), progress = 0.4f)
            PrimaryButton("Disabled", onClick = {}, modifier = Modifier.fillMaxWidth(), enabled = false)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CompactButton("Scan Again", onClick = {})
                CompactButton("Stop", onClick = {}, outlined = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Never Show", onClick = {}, modifier = Modifier.width(140.dp))
                PrimaryButton("Wi-Fi Settings", onClick = {}, modifier = Modifier.width(140.dp))
            }
            TextButton("Learn More", onClick = {})
            FloatingButton("Edit Dashboard", AppIcons.Edit, onClick = {})
            IconButton(AppIcons.Settings, contentDescription = "Settings", onClick = {})
        }
    }
}
