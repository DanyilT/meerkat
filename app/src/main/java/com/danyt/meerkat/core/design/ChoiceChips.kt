package com.danyt.meerkat.core.design

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.launch

/**
 * A choice of one option among many, as pills that wrap onto as many rows as they need. Each pill is as wide as
 * its text. The chosen one is filled with the accent colour, like the selection of a [SegmentedControl]; the
 * others are outlined.
 *
 * @param selectedIndex the chosen pill, or -1 for none.
 * @param onSelected called with the tapped pill, also when it is already the chosen one (so it can be cleared).
 * @param singleLine keeps them on one line, which scrolls sideways and fades out where there are more. There, one that
 *   comes in later makes room for itself.
 * @param keys what tells the options apart, where the texts on them can change.
 */
@Composable
fun ChoiceChips(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    keys: List<Any> = options,
) {
    val spacing = Arrangement.spacedBy(ChipGap)
    if (!singleLine) {
        FlowRow(modifier, horizontalArrangement = spacing, verticalArrangement = spacing) {
            options.forEachIndexed { index, label -> Chip(label, index == selectedIndex) { onSelected(index) } }
        }
        return
    }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val fade = with(LocalDensity.current) { FadeWidth.roundToPx() }
    val places = remember { mutableMapOf<Any, IntRect>() }
    // One at the edge comes all the way out from under it when it is tapped.
    val show = { key: Any ->
        places[key]?.let { place ->
            val furthest = place.left - fade
            val nearest = place.right + fade - scroll.viewportSize
            if (scroll.value > furthest || scroll.value < nearest) {
                scope.launch { scroll.animateScrollTo(if (scroll.value > furthest) furthest else nearest) }
            }
        }
    }
    val chips = rememberRows(
        rows = options.mapIndexed { index, label -> ChipOption(keys[index], label, index, index == selectedIndex) },
        key = { it.key },
    )
    Row(modifier.fadingEdges(scroll).horizontalScroll(scroll)) {
        chips.shown.forEach { chip ->
            key(chip.key) {
                ComingItem(
                    row = chip,
                    modifier = Modifier.onPlaced { places[chip.key] = IntRect(it.positionInParent().round(), it.size) },
                    sideways = true,
                ) {
                    val option = chip.item
                    Box(Modifier.padding(start = if (option.index == 0) 0.dp else ChipGap)) {
                        Chip(option.label, option.isChosen) {
                            show(chip.key)
                            onSelected(option.index)
                        }
                    }
                }
            }
        }
    }
}

private data class ChipOption(val key: Any, val label: String, val index: Int, val isChosen: Boolean)

@Composable
private fun Chip(label: String, chosen: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val filling by glidingTo(if (chosen) 1f else 0f)
    Text(
        text = label,
        style = AppTheme.typography.subhead,
        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
        color = colors.label.towards(colors.onAccent, filling),
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.card.towards(colors.accent, filling), CircleShape)
            .border(1.dp, colors.outline.towards(colors.accent, filling), CircleShape)
            .semantics { selected = chosen }
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

/** Lets what scrolls sideways with [scroll] fade out at an edge behind which there is more of it. */
private fun Modifier.fadingEdges(scroll: ScrollState): Modifier = this
    // A layer of its own, or the gradient would take away what is behind the chips, too.
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val fade = FadeWidth.toPx()
        if (scroll.canScrollBackward) {
            val shades = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), endX = fade)
            drawRect(shades, size = Size(fade, size.height), blendMode = BlendMode.DstIn)
        }
        if (scroll.canScrollForward) {
            val start = size.width - fade
            val shades = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), start, endX = size.width)
            drawRect(shades, Offset(start, 0f), Size(fade, size.height), blendMode = BlendMode.DstIn)
        }
    }

private val FadeWidth = 28.dp
private val ChipGap = 8.dp

@Preview(widthDp = 360)
@Composable
private fun ChoiceChipsPreview() {
    AppTheme {
        val options = listOf("All", "Device", "Screen", "Cameras", "Chip", "Memory", "Storage", "Battery", "Wireless")
        Column(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ChoiceChips(options, selectedIndex = 0, onSelected = {})
            ChoiceChips(options, selectedIndex = 1, onSelected = {}, singleLine = true)
        }
    }
}
