package com.danyt.meerkat.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpFloat
import com.danyt.meerkat.R

private val SectionShape = RoundedCornerShape(Corners.Card)
private val RowInset = 16.dp

/**
 * An outlined, rounded card that groups related rows.
 *
 * Rows are separated by spacing only, with no divider lines. The section brings its own horizontal margin and
 * bottom spacing so sections can simply be stacked.
 *
 * @param header optional label above the card, in sentence case.
 * @param help an explanation of the section, behind a "?" next to [header].
 * @param footer optional explanatory text below the card.
 * @param headerAction optional small control at the right end of the header line, such as a [HeaderButton].
 * @param expanded false folds the card and footer away, leaving the header line, for a section the user can hide.
 */
@Composable
fun GroupedSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    help: String? = null,
    footer: String? = null,
    headerAction: (@Composable () -> Unit)? = null,
    expanded: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = AppTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 22.dp)) {
        if (header != null || headerAction != null) SectionHeader(header.orEmpty(), help, headerAction)
        Unfolds(expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SectionShape)
                    .background(colors.card)
                    .border(1.dp, colors.outline, SectionShape)
                    .padding(vertical = RowsEdge),
            ) {
                content()
            }
            UnfoldsWith(footer) { SectionFooter(it) }
        }
    }
}

@Composable
private fun SectionHeader(text: String, help: String?, action: (@Composable () -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = RowInset, end = RowInset, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = text,
                style = AppTheme.typography.subhead.copy(fontWeight = FontWeight.SemiBold),
                color = AppTheme.colors.secondaryLabel,
                // With a screen reader one can go from heading to heading.
                modifier = Modifier.weight(1f, fill = false).then(if (text.isEmpty()) Modifier else Heading),
            )
            // Its room to tap reaches over the line, which stays as low as others.
            if (help != null) {
                Explanation(text, help, Modifier.height(20.dp).wrapContentHeight(unbounded = true))
            }
        }
        // The same goes for a button, which can also come later, without moving what is below.
        if (action != null) Box(Modifier.withoutHeight()) { action() }
    }
}

/** Takes no height, and lies over what is above and below its middle. */
private fun Modifier.withoutHeight(): Modifier = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(content.width, 0) { content.place(0, -content.height / 2) }
}

@Composable
private fun SectionFooter(text: String) {
    Text(
        text = text,
        style = AppTheme.typography.caption,
        color = AppTheme.colors.secondaryLabel,
        modifier = Modifier.padding(start = RowInset, end = RowInset, top = 8.dp),
    )
}

/**
 * Adds a [GroupedSection] to a lazy list one row at a time: only the rows on the screen are laid out, so a section with
 * hundreds of them scrolls as easily as a short one, also while more are coming in.
 *
 * @param key names the section among the list's items.
 * @param rows what the rows are about. Nothing is shown, not even the [header], when there are none.
 * @param headerAction an optional small control at the right end of the header line, such as a [HeaderButton].
 */
fun <T> LazyListScope.groupedItems(
    key: String,
    rows: ComingRows<T>,
    header: (@Composable () -> String)? = null,
    footer: (@Composable () -> String)? = null,
    headerAction: (@Composable () -> Unit)? = null,
    row: @Composable (T) -> Unit,
) {
    if (rows.isGone) return
    val around = rows.around(AroundRows(header, footer, headerAction))
    val shown = rows.shown
    item(key = "$key-top") {
        ComingItem(rows.frame, SectionInset) {
            if (around.header != null || around.headerAction != null) {
                SectionHeader(around.header?.invoke().orEmpty(), help = null, around.headerAction)
            }
            CardSlice(above = { 0f }, below = { shown.heightFrom(0, it) + RowsEdge.toPx() }) {
                Spacer(Modifier.height(RowsEdge))
            }
        }
    }
    itemsIndexed(shown, key = { _, it -> "$key-${it.key}" }, contentType = { _, _ -> key }) { index, it ->
        CardSlice(
            modifier = SectionInset,
            above = { enough -> shown.heightUpTo(index, enough) + RowsEdge.toPx() },
            below = { enough -> shown.heightFrom(index + 1, enough) + RowsEdge.toPx() },
            share = { rows.frame.share },
        ) { ComingItem(it) { row(it.item) } }
    }
    item(key = "$key-end") {
        Column(Modifier.folded({ rows.frame.share }).then(SectionInset).padding(bottom = 22.dp)) {
            CardSlice(above = { shown.heightUpTo(shown.size, it) + RowsEdge.toPx() }, below = { 0f }) {
                Spacer(Modifier.height(RowsEdge))
            }
            around.footer?.let { SectionFooter(it()) }
        }
    }
}

/** What [groupedItems] have around the rows. */
private class AroundRows(
    val header: (@Composable () -> String)?,
    val footer: (@Composable () -> String)?,
    val headerAction: (@Composable () -> Unit)?,
)

/** How high the rows before [index] are, in pixels, or something above [enough]. */
private fun List<ComingRow<*>>.heightUpTo(index: Int, enough: Float): Float {
    var height = 0f
    var at = minOf(index, size) - 1
    while (at >= 0 && height < enough) height += this[at--].height
    return height
}

/** How high the rows from [index] on are, in pixels, or something above [enough]. */
private fun List<ComingRow<*>>.heightFrom(index: Int, enough: Float): Float {
    var height = 0f
    var at = index
    while (at < size && height < enough) height += this[at++].height
    return height
}

/** The space above the first row of a card and below the last one. */
private val RowsEdge = 5.dp
private val SectionInset = Modifier.padding(horizontal = 16.dp)
private val Heading = Modifier.semantics { heading() }

/** One row's part of a card in a lazy list whose rows stay as they are. */
@Composable
internal fun CardSlice(modifier: Modifier, isFirst: Boolean, isLast: Boolean, content: @Composable () -> Unit) =
    CardSlice(
        modifier = modifier,
        above = { if (isFirst) 0f else it },
        below = { if (isLast) 0f else it },
        content = content,
    )

/**
 * A part of a card that is made of many, one below the other, as the rows in a lazy list. Together they look like one
 * card with one outline, also while some of them unfold.
 *
 * @param above how high all is that the card has above this part, in pixels, and [below] what it has below. They get
 *   how much is enough: beyond the corners it makes no difference.
 * @param share how much of the card as a whole is to be seen, from 0 to 1.
 */
@Composable
private fun CardSlice(
    above: Density.(enough: Float) -> Float,
    below: Density.(enough: Float) -> Float,
    modifier: Modifier = Modifier,
    share: () -> Float = { 1f },
    content: @Composable () -> Unit,
) {
    val colors = AppTheme.colors
    Column(
        modifier.fillMaxWidth().drawWithCache {
            val path = Path()
            val line = 1.dp.toPx()
            val enough = Corners.Card.toPx() * 2
            onDrawWithContent {
                val over = above(enough).coerceAtMost(enough)
                val under = below(enough).coerceAtMost(enough)
                val whole = over + size.height + under
                // A card that has nearly folded away has no room for its corners.
                val radius = Corners.Card.toPx().coerceAtMost(whole / 2)
                val fill = colors.card.copy(alpha = colors.card.alpha * share())
                val outline = colors.outline.copy(alpha = colors.outline.alpha * share())
                if (over >= radius && under >= radius) {
                    drawRect(fill)
                    drawContent()
                    drawRect(outline, size = Size(line, size.height))
                    drawRect(outline, Offset(size.width - line, 0f), Size(line, size.height))
                    return@onDrawWithContent
                }
                path.rewind()
                path.addRoundRect(RoundRect(0f, -over, size.width, size.height + under, CornerRadius(radius)))
                clipRect {
                    drawPath(path, fill)
                    clipPath(path) { this@onDrawWithContent.drawContent() }
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(line / 2, line / 2 - over),
                        size = Size(size.width - line, (whole - line).coerceAtLeast(0f)),
                        cornerRadius = CornerRadius((radius - line / 2).coerceAtLeast(0f)),
                        style = Stroke(line),
                    )
                }
            }
        },
    ) { content() }
}

/**
 * A row inside a [GroupedSection].
 *
 * @param title main text.
 * @param titleNote optional short remark after the title on the same line, smaller and in the secondary color.
 * @param subtitle optional second line.
 * @param icon optional leading icon, shown on a round accent-colored tile.
 * @param softIcon only tints that tile, for lists in which every row has one.
 * @param value optional trailing text in the secondary color, for example the current choice.
 * @param chevron show a trailing chevron to signal navigation.
 * @param titleColor overrides the title color, for example the accent for an action or red for a destructive one.
 * @param onClick makes the whole row tappable when not null.
 * @param onLongClick called on a long press, for example to copy the value.
 * @param clickLabel what a tap does and [longClickLabel] what a long press does, for screen readers. They read it after
 *   "double-tap to". A long press copies, where nothing is said about it.
 * @param titleAccessory optional small content right after the title, such as a help button.
 * @param help an explanation of the row, behind a "?" right after the title. Instead of [titleAccessory].
 * @param trailing optional slot placed after [value] and before the chevron.
 */
@Composable
fun GroupedRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    value: String? = null,
    chevron: Boolean = false,
    titleColor: Color = Color.Unspecified,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    softIcon: Boolean = false,
    titleNote: String? = null,
    onLongClick: (() -> Unit)? = null,
    titleAccessory: (@Composable () -> Unit)? = null,
    help: String? = null,
    clickLabel: String? = null,
    longClickLabel: String? = null,
) {
    val colors = AppTheme.colors
    val noteStyle = AppTheme.typography.subhead.toSpanStyle().copy(color = colors.secondaryLabel)
    val holdLabel = longClickLabel ?: stringResource(R.string.link_copy)
    val click = when {
        onLongClick != null && onClick != null -> Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onClickLabel = clickLabel,
            onLongClickLabel = holdLabel,
            onLongClick = onLongClick,
            onClick = onClick,
        )
        onLongClick != null -> Modifier.onHold(holdLabel, onLongClick)
        onClick != null ->
            Modifier.clickable(enabled = enabled, onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
        else -> Modifier.readAsOne()
    }
    // Not the row as a whole: its explanation may say why it is disabled, and works all the same.
    val dim = if (enabled) Modifier else Modifier.alpha(0.4f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(click)
            .heightIn(min = 44.dp)
            .padding(horizontal = RowInset, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            RoundIcon(icon, dim, soft = softIcon)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = buildAnnotatedString {
                        append(title)
                        if (titleNote != null) withStyle(noteStyle) { append("  $titleNote") }
                    },
                    style = AppTheme.typography.body,
                    color = titleColor.takeOrElse { colors.label },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).then(dim),
                )
                if (help != null) Explanation(title, help) else titleAccessory?.invoke()
            }
            if (subtitle != null) {
                Text(subtitle, style = AppTheme.typography.subhead, color = colors.secondaryLabel, modifier = dim)
            }
        }
        if (value != null) {
            Spacer(Modifier.width(12.dp))
            Text(value, style = AppTheme.typography.body, color = colors.secondaryLabel, maxLines = 1, modifier = dim)
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            Row(dim, verticalAlignment = Alignment.CenterVertically) { trailing() }
        }
        if (chevron) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = colors.tertiaryLabel,
                modifier = dim.size(15.dp),
            )
        }
    }
}

/**
 * A small text button for the header line of a [GroupedSection], in the accent color. Its touch area reaches
 * beyond the text, so it stays easy to hit.
 */
@Composable
fun HeaderButton(text: String, onClick: () -> Unit) = HeaderButton(text, clickLabel = null, onClick = onClick)

/** A [HeaderButton] whose [text] alone does not say what a tap does. Screen readers say [clickLabel], too. */
@Composable
fun HeaderButton(text: String, clickLabel: String?, onClick: () -> Unit) {
    Text(
        text = text,
        style = AppTheme.typography.subhead,
        color = AppTheme.colors.accent,
        modifier = Modifier
            .clip(RoundedCornerShape(Corners.Tag))
            .clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

/** A small icon button for the header line of a [GroupedSection], such as a chevron that folds the section. */
@Composable
fun HeaderIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = AppTheme.colors.accent,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * The chevron in the header line of a section that folds it away and back.
 *
 * @param about the name of what it folds, for screen readers.
 */
@Composable
fun FoldButton(isFolded: Boolean, about: String, onToggle: () -> Unit) = HeaderIconButton(
    icon = if (isFolded) AppIcons.ChevronDown else AppIcons.ChevronUp,
    contentDescription = stringResource(if (isFolded) R.string.section_show else R.string.section_hide, about),
    onClick = onToggle,
)

/** A "?" that unfolds a hint with [text] right next to it. It is about [title], the label that stands before it. */
@Composable
fun Explanation(title: String, text: String, modifier: Modifier = Modifier) {
    var isOpen by remember { mutableStateOf(false) }
    Box(modifier) {
        HelpButton(onClick = { isOpen = true }, about = title, quiet = true)
        Hint(isOpen, about = title, text = text, onDismiss = { isOpen = false })
    }
}

/** A [GroupedRow] with a trailing switch. Tapping anywhere on the row toggles it. */
@Composable
fun GroupedSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    titleAccessory: (@Composable () -> Unit)? = null,
    help: String? = null,
) {
    GroupedRow(
        title = title,
        modifier = modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        subtitle = subtitle,
        icon = icon,
        enabled = enabled,
        titleAccessory = titleAccessory,
        help = help,
        trailing = { AppSwitch(checked = checked, onCheckedChange = null, enabled = enabled) },
    )
}

/**
 * The app's switch. Off, it is an empty outlined track with a small dot. On, the track fills with the accent
 * and the dot grows as it slides across.
 *
 * @param onCheckedChange called on tap, or null when a parent (such as a row) handles the toggle.
 */
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = AppTheme.colors
    val position by glidingTo(if (checked) 1f else 0f)
    val toggle = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        )
    } else {
        Modifier
    }
    Canvas(modifier.then(toggle).size(width = 46.dp, height = 26.dp).alpha(if (enabled) 1f else 0.4f)) {
        val stroke = 1.5.dp.toPx()
        val radius = size.height / 2
        val corner = CornerRadius(radius)
        drawRoundRect(lerp(Color.Transparent, colors.accent, position), cornerRadius = corner)
        drawRoundRect(
            color = lerp(colors.tertiaryLabel, colors.accent, position),
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = corner,
            style = Stroke(stroke),
        )
        drawCircle(
            color = lerp(colors.secondaryLabel, colors.onAccent, position),
            radius = lerpFloat(6.dp.toPx(), 9.dp.toPx(), position),
            center = Offset(lerpFloat(radius, size.width - radius, position), radius),
        )
    }
}

@Preview
@Composable
private fun GroupedSectionPreview() {
    AppTheme {
        Box(Modifier.background(AppTheme.colors.background).padding(top = 16.dp)) {
            GroupedSection(header = "Appearance", help = "How it looks.", footer = "Changes apply right away.") {
                GroupedRow(title = "Theme", value = "System", chevron = true, onClick = {})
                GroupedRow(
                    title = "LAN Scanner",
                    subtitle = "Find devices",
                    icon = AppIcons.Lan,
                    trailing = { Badge("Soon") },
                )
                GroupedSwitchRow(title = "Animations", checked = true, onCheckedChange = {}, help = "Movement.")
                GroupedSwitchRow(title = "Monochrome", checked = false, onCheckedChange = {})
                GroupedRow(title = "Clear Cache", titleColor = AppTheme.colors.accent, onClick = {})
            }
        }
    }
}
