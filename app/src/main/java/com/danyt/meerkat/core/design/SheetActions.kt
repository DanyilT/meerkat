package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Something that can be done with what a [DetailSheet] is about. It gets a button.
 *
 * @property text what the button says. Where there is only room for its [icon], it says that while it is held, and
 *   screen readers always do.
 * @property progress how far that is what the button stops, from 0 to 1, or null when it starts something.
 * @property key stays the same for a button that says something else now, such as one that starts and stops something.
 */
@Immutable
class SheetAction(
    val text: String,
    val icon: ImageVector,
    val progress: Float? = null,
    val key: Any = text,
    val onClick: () -> Unit,
)

/**
 * The buttons for [actions] next to each other. The first one is the main one, and filled.
 *
 * One or two have room for their texts. More than that share four spaces, of which one button can take two to say its
 * text. Of three that is the first one. Of four all only show their icons, and there is no room for more. An icon that
 * is held turns into its text: for as long as that takes, its button has the two spaces, and the others share the rest.
 */
@Composable
internal fun ActionRow(actions: List<SheetAction>, modifier: Modifier = Modifier) {
    val offered = actions.take(MAX_ACTIONS)
    val buttons = rememberRows(offered, key = { it.key }).shown
    val keys = offered.map { it.key }
    // The button that is held, or was a moment ago.
    var asked by remember { mutableStateOf<Any?>(null) }
    val speakers = speakers(keys, asked)
    val touches = buttons.map { button -> key(button.key) { remember { MutableInteractionSource() } } }
    val isTouched = touches.mapIndexed { index, it -> key(buttons[index].key) { it.collectIsPressedAsState() } }
        .any { it.value }
    if (asked != null) {
        LaunchedEffect(asked, isTouched) {
            // Nothing changes under a finger, which is over the text, too.
            if (isTouched) return@LaunchedEffect
            delay(TIME_TO_READ)
            asked = null
        }
    }
    // When another one comes in, or says its text, they all make room for it.
    val goals = buttons.map { if (keys.size > 2 && it.key in speakers) keys.size - 1f else 1f }
    val weights = buttons.mapIndexed { index, button -> key(button.key) { glidingTo(goals[index]) } }
    val rooms = buttons.map { button -> key(button.key) { remember { ButtonRoom() } } }
    Spread(
        parts = { buttons.mapIndexed { at, button -> SpreadPart(weights[at].value, goals[at], button.share) } },
        rooms = rooms,
        modifier = modifier,
    ) {
        buttons.forEachIndexed { index, button ->
            key(button.key) {
                CompositionLocalProvider(LocalButtonRoom provides rooms[index]) {
                    ComingItem(button, resizes = false) {
                        val action = button.item
                        // One that says its text otherwise only shows its icon while another one is asked.
                        val canBeAsked = button.key !in speakers(keys, asked = null) || asked != null && keys.size > 2
                        BaseButton(
                            text = action.text,
                            onClick = action.onClick,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = true,
                            isFilled = button.key == keys.firstOrNull() && action.progress == null,
                            progress = action.progress,
                            icon = action.icon.takeUnless { button.key in speakers },
                            onHold = { asked = button.key }.takeIf { canBeAsked },
                            touches = touches[index],
                        )
                    }
                }
            }
        }
    }
}

/**
 * Which buttons of an [ActionRow] say their texts. Of more than two only one can, as it is as wide as all the others
 * together: the one that is [asked], or else the first one of three.
 */
internal fun speakers(keys: List<Any>, asked: Any?): Set<Any> = when {
    keys.size < 3 -> keys.toSet()
    asked != null && asked in keys -> setOf(asked)
    keys.size == 3 -> setOf(keys.first())
    else -> emptySet()
}

/** A button and, only at times, another one in front of it, for which it makes room. Both are as wide then. */
@Composable
fun ButtonPair(
    showsFirst: Boolean,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val share = glidingTo(if (showsFirst) 1f else 0f)
    val isThere by remember { derivedStateOf { share.value > 0f } }
    val rooms = remember { List(2) { ButtonRoom() } }
    Spread({ listOf(SpreadPart(share = share.value), SpreadPart()) }, rooms, modifier) {
        val fades = Modifier.graphicsLayer { alpha = share.value }
        Box(if (showsFirst) fades else fades.leaving(), propagateMinConstraints = true) {
            if (showsFirst || isThere) CompositionLocalProvider(LocalButtonRoom provides rooms[0], content = first)
        }
        Box(propagateMinConstraints = true) {
            CompositionLocalProvider(LocalButtonRoom provides rooms[1], content = second)
        }
    }
}

/** What a [Spread] goes by: the [weight] of a button, on its way to its [goal], and how much of it is there. */
private class SpreadPart(val weight: Float = 1f, val goal: Float = weight, val share: Float = 1f)

/**
 * Puts buttons next to each other that share all of the width: each by its weight, and by how much of it is there.
 *
 * @param rooms are told how wide each of them is as a whole.
 */
@Composable
private fun Spread(
    parts: () -> List<SpreadPart>,
    rooms: List<ButtonRoom>,
    modifier: Modifier,
    content: @Composable () -> Unit,
) = Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
    val width = constraints.maxWidth
    val now = parts()
    val places = spread(width, now.map { it.weight }, now.map { it.share }, ButtonGap.toPx())
    val whole = spread(width, now.map { it.goal }, now.map { 1f }, ButtonGap.toPx())
    val isSettled = now.all { it.share == 1f && it.weight == it.goal }
    val placed = measurables.mapIndexed { index, button ->
        val wide = places[index].run { last - first }
        // What it says now may need the width that it had before, and what it says next the one that it will have.
        rooms[index].apply {
            this.whole = if (isSettled) wide else maxOf(this.whole, wide, whole[index].run { last - first })
        }
        button.measure(Constraints.fixedWidth(wide))
    }
    layout(width, placed.maxOfOrNull { it.height } ?: 0) {
        placed.forEachIndexed { index, button -> button.place(places[index].first, 0) }
    }
}

/**
 * Where things next to each other begin and end that share [width] by their [weights], with [gap] between them.
 *
 * @param shares how much of each is there, from 0 to 1. The others have the room of one that is not.
 */
internal fun spread(width: Int, weights: List<Float>, shares: List<Float>, gap: Float): List<IntRange> {
    val parts = weights.zip(shares) { weight, share -> weight * share }
    val gaps = shares.mapIndexed { index, share -> gap * share * shares.take(index).sum().coerceAtMost(1f) }
    // A window can be laid out without any width for a moment.
    val unit = (width - gaps.sum()).coerceAtLeast(0f) / parts.sum().coerceAtLeast(MIN_PARTS)
    var x = 0f
    return parts.mapIndexed { index, part ->
        x += gaps[index]
        val start = x.roundToInt()
        x += part * unit
        start..x.roundToInt()
    }
}

private const val MAX_ACTIONS = 4

/** How long the text of a button that was held can still be read, in milliseconds. */
private const val TIME_TO_READ = 1_500L
private const val MIN_PARTS = 0.001f
private val ButtonGap = 10.dp

@Preview
@Composable
private fun ActionRowPreview() {
    AppTheme {
        val all = listOf(
            SheetAction("Scan Ports", AppIcons.Ports) {},
            SheetAction("Open in Browser", AppIcons.Dns) {},
            SheetAction("Open SSH", AppIcons.Terminal) {},
            SheetAction("Save DNS Server", AppIcons.ServerAdd) {},
        )
        Column(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            (1..4).forEach { ActionRow(all.take(it)) }
            ActionRow(listOf(SheetAction("Stop", AppIcons.Stop, progress = 0.4f) {}) + all.drop(1).take(2))
            var hasOptions by remember { mutableStateOf(true) }
            ButtonPair(
                showsFirst = hasOptions,
                first = { SecondaryButton("Options", onClick = {}) },
                second = { PrimaryButton("Scan", onClick = { hasOptions = !hasOptions }) },
            )
        }
    }
}
