package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.TopEnd
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R

/**
 * What there is to know about one thing in a list, such as a network or a device, on a sheet over that list.
 *
 * At first it is open half way, which shows what one usually looks for: the name with its [icon], the most important
 * [figures], and the [actions]. The rest, in [content], comes up when the sheet is dragged or scrolled.
 *
 * @param about what tells it from the others in the list. The sheet begins at its top for something else.
 * @param which one of several that are the same thing in the list, such as the access points of a network. Another one
 *   fades in, and the sheet glides to its top, as what leads there is usually further down.
 * @param neighbors its place in the list, and the ways to the others; see [rememberNeighbors]. A swipe sideways goes to
 *   the next one, and a tap on the place, "4 of 14", drops down the numbers of all of them.
 * @param subtitle a line below the name, such as what kind of thing it is.
 * @param figures up to three labels and values, side by side.
 * @param actions what can be done with it, the main thing first. Up to four of them get a button.
 */
@Composable
fun DetailSheet(
    about: Any,
    title: String,
    icon: ImageVector,
    onDismiss: () -> Unit,
    neighbors: SheetNeighbors? = null,
    subtitle: String? = null,
    figures: List<Pair<String, String>> = emptyList(),
    actions: List<SheetAction> = emptyList(),
    which: Any? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val slide = rememberSideSlide(neighbors)
    val moving = Modifier.movesWith(slide)
    val before = remember(about) { arrayOf(which) }
    if (before[0] != which) {
        before[0] = which
        // Right now, or it would be seen for a moment before it fades in.
        slide.hide()
        SideEffect(slide::comeIn)
    }
    BottomSheet(
        onDismiss = onDismiss,
        opensHalfWay = true,
        name = title,
        about = about,
        which = which,
        sideways = if (neighbors != null) Modifier.swipes(slide) else null,
        pinned = {
            Box {
                DetailHeader(title, icon, subtitle, neighbors, moving)
                // It stays where it is while the header moves, as there is always one.
                if (neighbors != null) PlaceButton(neighbors, onPick = slide::jump, Modifier.align(TopEnd))
            }
        },
    ) {
        // Another entry comes in as a whole. The rows and buttons of the last one do not turn into its own.
        key(about) {
            Column(moving) {
                Spacer(Modifier.height(4.dp))
                if (figures.isNotEmpty()) StatRow(figures, Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp))
                Unfolds(actions.isNotEmpty()) {
                    ActionRow(actions, Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp))
                }
                Spacer(Modifier.height(6.dp))
                content()
            }
        }
    }
}

@Composable
private fun DetailHeader(
    title: String,
    icon: ImageVector,
    subtitle: String?,
    neighbors: SheetNeighbors?,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val style = AppTheme.typography.title.copy(fontWeight = FontWeight.SemiBold)
    // For those who cannot swipe. A screen reader offers them when it is at the name.
    val ways = listOfNotNull(
        neighbors?.next?.let { CustomAccessibilityAction(stringResource(R.string.sheet_next)) { it(); true } },
        neighbors?.previous?.let { CustomAccessibilityAction(stringResource(R.string.sheet_previous)) { it(); true } },
    )
    val name = Modifier.semantics(mergeDescendants = true) {
        heading()
        if (ways.isNotEmpty()) customActions = ways
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = HeaderInset, end = HeaderInset, top = 4.dp, bottom = 12.dp)
            .then(name),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        RoundIcon(icon, size = 46.dp)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = style,
                color = colors.label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                autoSize = OneLineIfPossible(style.fontSize),
                // The button stands at the end of this line. The next one can use all of the width.
                modifier = Modifier.padding(end = neighbors?.let { placeWidth(it) + PlaceEnd - HeaderInset } ?: 0.dp),
            )
            if (subtitle != null) {
                Text(subtitle, style = AppTheme.typography.subhead, color = colors.secondaryLabel)
            }
        }
    }
}

/** Where in the list the sheet is, such as "4 of 14". A tap drops down the numbers, to go on with another one. */
@Composable
private fun PlaceButton(neighbors: SheetNeighbors, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val color = AppTheme.colors.secondaryLabel
    val free = freeArea()
    var isOpen by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf<Places?>(null) }
    val here = remember { arrayOf(Rect.Zero) }
    Box(modifier.padding(end = PlaceEnd)) {
        Row(
            modifier = Modifier
                .onGloballyPositioned { here[0] = it.boundsInWindow() }
                // The list takes its place, and lets shine through what is behind.
                .alpha(if (isOpen) 0f else 1f)
                .clip(RoundedCornerShape(Corners.Touch))
                .clickable(onClickLabel = stringResource(R.string.sheet_jump), role = Role.Button) {
                    places = Places(here[0], free(), neighbors.count, neighbors.index)
                    isOpen = true
                }
                .padding(horizontal = PlaceInset, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(PlaceGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(placeText(neighbors), style = AppTheme.typography.caption, color = color, maxLines = 1)
            Icon(AppIcons.ChevronDown, contentDescription = null, Modifier.size(PlaceChevron), tint = color)
        }
        places?.let { PlaceMenu(isOpen, it, onPick, onDismiss = { isOpen = false }) }
    }
}

@Composable
private fun placeText(neighbors: SheetNeighbors) =
    stringResource(R.string.sheet_place, neighbors.index + 1, neighbors.count)

/** How much of the title's line the [PlaceButton] takes. */
@Composable
private fun placeWidth(neighbors: SheetNeighbors) =
    rememberTextWidth(placeText(neighbors), AppTheme.typography.caption) + PlaceGap + PlaceChevron + PlaceInset * 2

private val HeaderInset = 18.dp
private val PlaceEnd = 10.dp
private val PlaceInset = 8.dp
private val PlaceGap = 4.dp
private val PlaceChevron = 10.dp

/** A section of labels and values in a [DetailSheet]. */
@Composable
fun FactSection(header: String?, facts: List<Pair<String, String>>, footer: String? = null) {
    if (facts.isEmpty()) return
    GroupedSection(header = header, footer = footer) {
        facts.forEach { (label, value) -> FactRow(label, value) }
    }
}

/** A label with its value at the other end of the line. Long ones take more lines. A long press copies the value. */
@Composable
fun FactRow(label: String, value: String, copied: String = value) {
    val colors = AppTheme.colors
    val copy = rememberCopyText()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onHold { copy(copied) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(label, style = AppTheme.typography.subhead, color = colors.label, modifier = Modifier.weight(0.42f))
        Text(
            text = value,
            style = AppTheme.typography.subhead,
            color = colors.secondaryLabel,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.58f),
        )
    }
}

/** A row of labelled figures, such as "Sent 10 · Received 9 · Loss 10 %". */
@Composable
fun StatRow(stats: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.forEach { (label, value) ->
            Column(
                Modifier
                    .weight(1f)
                    .background(colors.fill, RoundedCornerShape(Corners.Figure))
                    // Or a screen reader would read all of the labels first, and then all of the values.
                    .readAsOne()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(label, style = AppTheme.typography.caption, color = colors.secondaryLabel, maxLines = 1)
                Text(
                    text = value,
                    style = AppTheme.typography.headline,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Preview
@Composable
private fun DetailSheetPreview() {
    AppTheme {
        Column(Modifier.background(AppTheme.colors.background).padding(vertical = 16.dp)) {
            val place = SheetNeighbors(key = 0, index = 0, count = 9, open = {})
            DetailHeader("Meerkat Home", AppIcons.Wifi, "Connected · Wi-Fi 7 · WPA3", place)
            StatRow(
                listOf("Signal" to "-44 dBm", "Speed" to "1201 Mbit/s", "Channel" to "36"),
                Modifier.padding(horizontal = 16.dp).padding(bottom = 20.dp),
            )
            FactSection("Radio", listOf("Band" to "5 GHz", "Security" to "WPA3 Personal\nWPA2 Personal"))
        }
    }
}
