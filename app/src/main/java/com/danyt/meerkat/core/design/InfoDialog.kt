package com.danyt.meerkat.core.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.danyt.meerkat.R
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay

private val InfoShape = RoundedCornerShape(Corners.Window)

/**
 * A card in the middle of the screen that explains something.
 *
 * Used for welcome messages and for help opened with a "?" or info button. It has no buttons of its own:
 * tapping the title, tapping outside, or back closes it, the same way a tap on a page title goes back.
 * Questions that need an answer use [ConfirmDialog] instead, which sits at the bottom edge.
 *
 * @param onDismiss called when the card is closed.
 * @param containerColor the card's color. Defaults to the theme's raised surface.
 * @param pinned optional controls under the title that stay in place while [content] scrolls, such as tabs.
 * @param action an optional button at the right of the title, such as a shortcut to another tool.
 * @param content the explanation, laid out in a column that scrolls when it is taller than the screen.
 */
@Composable
fun InfoDialog(
    title: String,
    onDismiss: () -> Unit,
    containerColor: Color = AppTheme.colors.elevated,
    pinned: (@Composable ColumnScope.() -> Unit)? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
            Outside(onDismiss)
            Box(
                modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                InfoCard(
                    title = title,
                    onClose = onDismiss,
                    // Taps on the card do not count as "outside".
                    modifier = Modifier.keepsTaps().semantics {
                        paneTitle = title
                        isTraversalGroup = true
                    },
                    containerColor = containerColor,
                    pinned = pinned,
                    action = action,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun InfoCard(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = AppTheme.colors.elevated,
    pinned: (@Composable ColumnScope.() -> Unit)? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = AppTheme.colors
    val hazeState = rememberHazeState()
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    var titleHeight by remember { mutableIntStateOf(0) }
    val fadePx = with(density) { TitleFadeDistance.toPx() }
    // Like a screen title: the title stays put, and once the text scrolls under it, it turns into a glass bar.
    val covered by remember { derivedStateOf { (scroll.value / fadePx).coerceIn(0f, 1f) } }
    val blurSource = if (isBlurSupported()) Modifier.hazeSource(hazeState) else Modifier
    TitledLayout(
        onTitleMeasured = { titleHeight = it },
        modifier = modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .clip(InfoShape)
            .background(containerColor)
            .border(1.dp, colors.outline, InfoShape),
    ) {
        Column(
            modifier = Modifier
                .then(blurSource)
                .verticalScroll(scroll)
                // Room for the title inside what scrolls, so the text can pass under it.
                .layout { measurable, constraints ->
                    val top = titleHeight
                    val text = measurable.measure(constraints)
                    layout(text.width, text.height + top) { text.place(0, top) }
                }
                .padding(horizontal = 22.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
        // It lies above the text, and a screen reader is to begin with it.
        Box(Modifier.fillMaxWidth().semantics { isTraversalGroup = true; traversalIndex = -1f }) {
            GlassSurface(Modifier.matchParentSize().graphicsLayer { alpha = covered }, hazeState = hazeState)
            Hairline(Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = covered })
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { InfoTitle(title, onClose) }
                    if (action != null) {
                        Row(
                            modifier = Modifier.padding(top = 10.dp, end = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            content = action,
                        )
                    }
                }
                // Controls that stay in place while the text scrolls under them, such as a tab switch.
                if (pinned != null) {
                    Column(
                        modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = pinned,
                    )
                }
            }
        }
    }
}

/**
 * Lays out the text of an info window and, over its top, the title. The title is measured first and its height told
 * to [onTitleMeasured], so the text already knows how much room to leave when it is measured itself.
 */
@Composable
private fun TitledLayout(onTitleMeasured: (Int) -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { (text, title), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val placedTitle = title.measure(loose)
        onTitleMeasured(placedTitle.height)
        val placedText = text.measure(loose)
        layout(placedText.width, maxOf(placedText.height, placedTitle.height)) {
            placedText.place(0, 0)
            placedTitle.place(0, 0)
        }
    }
}

private val TitleFadeDistance = 24.dp

/**
 * The window's title, which closes it when tapped. Like a screen title, holding it a moment shows what a tap
 * does: here a close mark slides in before the text. A quick tap just closes.
 */
@Composable
private fun InfoTitle(title: String, onClose: () -> Unit) {
    val colors = AppTheme.colors
    val animate = AppTheme.animationsEnabled
    val presses = remember { MutableInteractionSource() }
    val held by presses.collectIsPressedAsState()
    var revealed by remember { mutableStateOf(false) }
    // Shown after a short hold. It stays while a tap closes the window, and folds back if the finger slides away.
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(held) {
        if (held) {
            delay(HOLD_REVEAL_MILLIS)
            revealed = true
        } else if (!closing) {
            revealed = false
        }
    }
    Row(
        modifier = Modifier
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(Corners.Touch))
            .clickable(
                interactionSource = presses,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = stringResource(R.string.label_close),
            ) {
                closing = true
                onClose()
            }
            .semantics { heading() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = animate && revealed,
            enter = expandHorizontally(tween(BACK_REVEAL_MILLIS), expandFrom = Alignment.Start) +
                slideInHorizontally(tween(BACK_REVEAL_MILLIS)) { -it } +
                fadeIn(tween(BACK_REVEAL_MILLIS)),
            exit = if (closing) {
                ExitTransition.None
            } else {
                shrinkHorizontally(tween(BACK_REVEAL_MILLIS), shrinkTowards = Alignment.Start) +
                    fadeOut(tween(BACK_REVEAL_MILLIS))
            },
        ) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.padding(end = 12.dp).size(20.dp),
            )
        }
        Text(
            text = title,
            style = AppTheme.typography.title.copy(fontWeight = FontWeight.SemiBold),
            color = colors.label,
        )
    }
}

/** A paragraph of body text inside an [InfoDialog]. */
@Composable
fun InfoText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = AppTheme.typography.subhead, color = AppTheme.colors.secondaryLabel, modifier = modifier)
}

/**
 * A paragraph in the info style where `%1$s` in [text] is replaced by [icon], drawn at the size of the text,
 * so the words can point at a button by showing it.
 *
 * @param name what screen readers say in the place of the icon, or nothing where it only stands before the text.
 */
@Composable
fun InfoTextWithIcon(text: String, icon: ImageVector, name: String? = null) {
    val colors = AppTheme.colors
    val style = AppTheme.typography.subhead
    val content = buildAnnotatedString {
        append(text.substringBefore("%1\$s"))
        if ("%1\$s" in text) {
            appendInlineContent("icon", name ?: " ")
            append(text.substringAfter("%1\$s"))
        }
    }
    val inlineContent = mapOf(
        "icon" to InlineTextContent(
            Placeholder(style.fontSize, style.fontSize, PlaceholderVerticalAlign.TextCenter),
        ) {
            Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.fillMaxSize())
        },
    )
    Text(content, style = style, color = colors.secondaryLabel, inlineContent = inlineContent)
}

/** A small heading that starts a new part inside an [InfoDialog]. */
@Composable
fun InfoHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = AppTheme.typography.subhead.copy(fontWeight = FontWeight.SemiBold),
        color = AppTheme.colors.label,
        modifier = modifier.padding(top = 4.dp).semantics { heading() },
    )
}

/**
 * One line of a list inside an [InfoDialog]: a short [label] in the label color, then what it means.
 * Give the items of one list the same [labelWidth] so their descriptions line up.
 */
@Composable
fun InfoItem(label: String, text: String, modifier: Modifier = Modifier, labelWidth: Dp = 76.dp) {
    val colors = AppTheme.colors
    Row(modifier.fillMaxWidth().readAsOne(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = AppTheme.typography.subhead, color = colors.label, modifier = Modifier.width(labelWidth))
        Text(text, style = AppTheme.typography.subhead, color = colors.secondaryLabel, modifier = Modifier.weight(1f))
    }
}

@Preview
@Composable
private fun InfoDialogPreview() {
    AppTheme {
        Box(Modifier.background(AppTheme.colors.background).padding(16.dp)) {
            InfoCard(title = "Port Ranges", onClose = {}) {
                InfoText("Ports are numbered 1 to 65535.")
                InfoHeading("Ranges")
                InfoItem("1-1023", "Well-known ports, used by standard services.")
                InfoItem("1024-49151", "Registered ports.")
            }
        }
    }
}
