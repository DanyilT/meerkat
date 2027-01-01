package com.danyt.meerkat.core.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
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
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import dev.chrisbanes.haze.HazeState

/** Filled button in the accent color, for the main action on a screen or sheet. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    BaseButton(text, onClick, modifier, enabled, isFilled = true, destructive)
}

/**
 * The [PrimaryButton] of a tool, which starts something with [onStart], and stops it while it [isRunning].
 *
 * @param text what it says when it starts something.
 * @param enabled whether it can be started. It can always be stopped.
 * @param isQuiet for something that usually runs all the time: the button is only outlined then.
 */
@Composable
fun RunButton(
    text: String,
    isRunning: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isQuiet: Boolean = false,
) = BaseButton(
    text = if (isRunning) stringResource(R.string.action_stop) else text,
    onClick = if (isRunning) onStop else onStart,
    modifier = modifier.fillMaxWidth(),
    enabled = isRunning || enabled,
    isFilled = !isRunning || !isQuiet,
)

/**
 * Outlined button with accent text, for secondary actions.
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
) {
    BaseButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        isFilled = false,
        destructive = destructive,
        progress = progress,
    )
}

/** A smaller button, for the end of a line on a card. Its place is as high as one needs it to be for a finger. */
@Composable
fun CompactButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, outlined: Boolean = false) {
    BaseButton(
        text = text,
        onClick = onClick,
        modifier = modifier.minimumInteractiveComponentSize(),
        enabled = true,
        isFilled = !outlined,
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
    BaseButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        isFilled = false,
        destructive = destructive,
        hasOutline = false,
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
            .dimmedUnless(enabled)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Swap(icon, grows = true) { Icon(it, contentDescription, Modifier.size(24.dp), tint = AppTheme.colors.accent) }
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

/**
 * What all buttons have in common. One that says something else, or is filled no longer, turns into that.
 *
 * @param isFilled whether it is filled with its color. Otherwise it has an outline, if it [hasOutline].
 * @param icon is shown instead of [text], where there is no room for that. Screen readers say the text all the same.
 * @param onHold called when it is held, and [touches] tell how long it is.
 */
@Composable
internal fun BaseButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    isFilled: Boolean,
    destructive: Boolean = false,
    hasOutline: Boolean = true,
    minHeight: Dp = 48.dp,
    horizontalPadding: Dp = 22.dp,
    textStyle: TextStyle = AppTheme.typography.headline,
    progress: Float? = null,
    icon: ImageVector? = null,
    onHold: (() -> Unit)? = null,
    touches: MutableInteractionSource? = null,
) {
    val colors = AppTheme.colors
    val room = LocalButtonRoom.current
    val press = remember { Press() }
    val currentText by rememberUpdatedState(text)
    // Somebody who wants to stop what ends by itself in that moment would start it again otherwise.
    val onTap = { if (press.text == null || press.text == text) onClick() }
    val color = if (destructive) colors.destructive else colors.accent
    val filling by glidingTo(if (isFilled) 1f else 0f)
    val contentColor = color.towards(if (destructive) Color.White else colors.onAccent, filling)
    val outline = colors.outline.run { copy(alpha = if (hasOutline) alpha * (1f - filling) else 0f) }
    val click = if (onHold == null) {
        Modifier.clickable(enabled = enabled, role = Role.Button, interactionSource = touches, onClick = onTap)
    } else {
        Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onLongClickLabel = stringResource(R.string.label_name),
            onLongClick = onHold,
            interactionSource = touches,
            onClick = onTap,
        )
    }
    Box(
        modifier = modifier
            .dimmedUnless(enabled)
            .clip(CircleShape)
            .background(color.copy(alpha = color.alpha * filling))
            .fillsUp(progress)
            .border(1.dp, outline, CircleShape)
            .then(click)
            .tells(press) { currentText }
            .heightIn(min = minHeight)
            .then(if (room == null) Modifier else Modifier.laidOutFor(room)),
        contentAlignment = Alignment.Center,
    ) {
        Swap(text to icon, alignment = Alignment.Center) { (text, icon) ->
            if (icon != null) {
                Icon(icon, contentDescription = text, Modifier.size(22.dp), tint = contentColor)
                return@Swap
            }
            Text(
                text = text,
                modifier = Modifier.padding(horizontal = horizontalPadding),
                style = textStyle,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Two buttons next to each other leave little room on a narrow phone. Smaller is better than half the
                // text.
                autoSize = sizesThatFit(textStyle),
            )
        }
    }
}

/** What a button has said when the finger went down that is on it, or null while there is none. */
private class Press(var text: String? = null)

/** Tells the [press] what the button says when a finger goes down, and that there is none once all are up. */
private fun Modifier.tells(press: Press, text: () -> String): Modifier = pointerInput(press) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
        press.text = text()
        // To the last pass of the last event: the tap comes before that.
        do { val event = awaitPointerEvent(PointerEventPass.Final) } while (event.changes.any { it.pressed })
        press.text = null
    }
}

/**
 * How wide a button is, in pixels, when it does not have that width yet or any more. It is for one that makes room for
 * another button, or comes in next to one.
 */
internal class ButtonRoom {
    var whole = 0
}

internal val LocalButtonRoom = staticCompositionLocalOf<ButtonRoom?> { null }

/** Lays out what a button says as for the whole of its [room], or a text would change its size with every step. */
private fun Modifier.laidOutFor(room: ButtonRoom) = layout { measurable, constraints ->
    val most = maxOf(constraints.maxWidth, room.whole)
    val label = measurable.measure(constraints.copy(minWidth = 0, maxWidth = most))
    val width = constraints.constrainWidth(label.width)
    layout(width, label.height) { label.place((width - label.width) / 2, 0) }
}

/**
 * Fills what it is put on with the accent color, from the left, as [progress] goes from 0 to 1. Unlike a bar it takes
 * no room, so nothing moves when something starts or ends. Null for what is not running.
 */
@Composable
internal fun Modifier.fillsUp(progress: Float?): Modifier {
    val accent = AppTheme.colors.accent
    val part = progress?.coerceIn(0f, 1f)
    val last = remember { Filled() }
    // What has ended fades away where it was, and does not run back. The next run begins at the left again.
    val filled by animateFloatAsState(
        targetValue = part ?: last.part,
        animationSpec = if (AppTheme.animationsEnabled && last.isRunning) tween(FILL_MILLIS) else snap(),
        label = "progress",
    )
    val shade by glidingTo(if (part != null) FILL_ALPHA else 0f)
    SideEffect {
        last.isRunning = part != null
        if (part != null) last.part = part
    }
    val filling = drawBehind { drawRect(accent, size = Size(size.width * filled, size.height), alpha = shade) }
    if (part == null) return filling
    return filling.semantics { progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f) }
}

/** How far something was the last time, and whether it was running then. */
private class Filled(var part: Float = 0f, var isRunning: Boolean = false)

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
