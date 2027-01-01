package com.danyt.meerkat.core.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R

/**
 * What a tool was run with and how that went, for the card of a [FoldingForm].
 *
 * @property title what it was run for, such as the scanned network.
 * @property detail how it went, on the next line. It is asked for where it is shown, so a time in it can move on alone.
 * @property progress how far it is, from 0 to 1, or null when it is not running.
 * @property action what the button on the card says, such as "Scan Again", and [onAction] what it does.
 */
class RunSummary(
    val title: String,
    val detail: @Composable () -> String,
    val progress: Float?,
    val action: String,
    val onAction: () -> Unit,
)

/**
 * The form of a tool, which makes room for what the tool has found. From the first run on, a card says what the results
 * below it belong to, and the form is folded away. A tap on the card brings it back, for a run with something else.
 *
 * @param summary the last run, or null before the first one. Then there is only the form.
 * @param isOpen whether the form is there although there is a [summary].
 * @param onToggle called when the card is tapped. Null while the form is of no use, as during a run.
 * @param form the fields and the button, one below the other.
 */
@Composable
fun FoldingForm(
    summary: RunSummary?,
    isOpen: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    form: @Composable ColumnScope.() -> Unit,
) {
    val animate = AppTheme.animationsEnabled
    val fold = tween<IntSize>(FOLD_MILLIS)
    val enter = if (animate) expandVertically(fold) + fadeIn(tween(FOLD_MILLIS)) else EnterTransition.None
    val exit = if (animate) shrinkVertically(fold) + fadeOut(tween(FOLD_MILLIS / 2)) else ExitTransition.None
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        AnimatedVisibility(visible = summary != null, enter = enter, exit = exit) {
            if (summary != null) RunCard(summary, isOpen, onToggle, Modifier.padding(bottom = 14.dp))
        }
        AnimatedVisibility(visible = summary == null || isOpen, enter = enter, exit = exit) {
            Column(
                modifier = Modifier.padding(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = form,
            )
        }
    }
}

/** The card of a [FoldingForm]. It fills with color while something runs, so its height never changes for that. */
@Composable
private fun RunCard(summary: RunSummary, isOpen: Boolean, onToggle: (() -> Unit)?, modifier: Modifier) {
    val colors = AppTheme.colors
    val animate = AppTheme.animationsEnabled
    val turned by animateFloatAsState(
        targetValue = if (isOpen) 180f else 0f,
        animationSpec = if (animate) tween(FOLD_MILLIS) else snap(),
        label = "chevron",
    )
    val click = if (onToggle != null) {
        val label = stringResource(if (isOpen) R.string.form_close else R.string.form_open)
        Modifier.unfolds(isOpen, onToggle).clickable(onClickLabel = label, role = Role.Button, onClick = onToggle)
    } else {
        Modifier
    }
    val title = AppTheme.typography.headline
    WithAction(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(colors.card)
            .fillsUp(summary.progress)
            .border(1.dp, colors.outline, CardShape)
            .then(click)
            .heightIn(min = 68.dp)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        // The title and the chevron behind it.
        needed = rememberTextWidth(summary.title, title) + ChevronGap + ChevronSize,
        // With the form open, its own button starts the next run.
        action = if (isOpen) {
            null
        } else {
            { CompactButton(summary.action, summary.onAction, outlined = summary.progress != null) }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = summary.title,
                style = title,
                color = colors.label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (onToggle != null) {
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = colors.secondaryLabel,
                    modifier = Modifier
                        .padding(start = ChevronGap)
                        .size(ChevronSize)
                        .graphicsLayer { rotationZ = turned },
                )
            }
        }
        RunDetail(summary.detail)
    }
}

/**
 * Lines of text with an [action] behind them. Where that leaves less room than is [needed], as with large text on a
 * narrow screen, the action goes below them.
 */
@Composable
private fun WithAction(
    needed: Dp,
    action: (@Composable () -> Unit)?,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = Layout(
    content = {
        Column(content = content)
        action?.invoke()
    },
    modifier = modifier,
) { measurables, constraints ->
    val gap = ActionGap.roundToPx()
    val width = constraints.maxWidth
    val button = measurables.getOrNull(1)?.measure(Constraints(maxWidth = width))
    val beside = width - (button?.let { it.width + gap } ?: 0)
    val fits = beside >= needed.roundToPx()
    val text = measurables[0].measure(Constraints(maxWidth = if (fits) beside else width))
    val stacked = if (fits) 0 else button?.height ?: 0
    val height = maxOf(constraints.minHeight, text.height + stacked, if (fits) button?.height ?: 0 else 0)
    layout(width, height) {
        text.place(0, (height - text.height - stacked) / 2)
        button?.place(width - button.width, if (fits) (height - button.height) / 2 else height - button.height)
    }
}

/** How wide [text] is on one line. */
@Composable
internal fun rememberTextWidth(text: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, style, density, measurer) {
        // One pixel to spare, or rounding could break it.
        with(density) { (measurer.measure(text, style, maxLines = 1).size.width + 1).toDp() }
    }
}

/** On its own, because the time in it changes while the rest of the card stays as it is. */
@Composable
private fun RunDetail(text: @Composable () -> String) {
    Text(
        text = text(),
        style = AppTheme.typography.subhead,
        color = AppTheme.colors.secondaryLabel,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

private val CardShape = RoundedCornerShape(Corners.Card)
private val ChevronGap = 6.dp
private val ChevronSize = 15.dp
private val ActionGap = 12.dp
private const val FOLD_MILLIS = 240

@Preview(widthDp = 380)
@Composable
private fun FoldingFormPreview() {
    AppTheme {
        Column(Modifier.background(AppTheme.colors.background).padding(vertical = 16.dp)) {
            val form: @Composable ColumnScope.() -> Unit = {
                TextField("192.168.1.0/24", onValueChange = {}, label = "Target")
                PrimaryButton("Scan", onClick = {}, modifier = Modifier.fillMaxWidth())
            }
            val done = RunSummary("192.168.1.0/24", { "Full · 16 devices · just now" }, null, "Scan Again", {})
            val long = RunSummary("192.168.100.1-192.168.103.254", { "Quick · 3 devices" }, null, "Scan Again", {})
            val running = RunSummary("192.168.1.0/24", { "Full · 120 of 254" }, 0.47f, "Stop", {})
            FoldingForm(done, isOpen = false, onToggle = {}, form = form)
            FoldingForm(running, isOpen = false, onToggle = null, form = form)
            FoldingForm(long, isOpen = false, onToggle = {}, form = form)
            FoldingForm(done, isOpen = true, onToggle = {}, form = form)
        }
    }
}
