package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R

/**
 * One column of a [DataTable].
 *
 * @property title header text.
 * @property weight share of the table width, relative to the other columns.
 * @property alignEnd right-align the column, for numbers.
 * @property sortable whether tapping the header requests sorting by this column.
 */
@Immutable
data class DataColumn(
    val title: String,
    val weight: Float = 1f,
    val alignEnd: Boolean = false,
    val sortable: Boolean = false,
)

/** Which column a [DataTable] is sorted by, and in which direction. */
@Immutable
data class SortState(val columnIndex: Int, val ascending: Boolean = true)

/**
 * A simple table on a card: header row, then rows separated by hairlines.
 *
 * The table only displays data. To support sorting, mark columns as sortable, keep a [SortState], and pass
 * [rows] already sorted. Tapping a sortable header calls [onSortChange] with the new state: the same column
 * flips direction, a different column starts ascending.
 *
 * @param rows cell text per row, in the same order as [columns].
 * @param onRowLongClick called with a row's index on a long press, for example to copy the row.
 * @param sort current sort, shown as an arrow in the header.
 */
@Composable
fun DataTable(
    columns: List<DataColumn>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
    sort: SortState? = null,
    onSortChange: ((SortState) -> Unit)? = null,
    onRowLongClick: ((Int) -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val shape = RoundedCornerShape(TableRadius)
    Column(modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.outline, shape)) {
        TableRow(minHeight = 36) {
            columns.forEachIndexed { index, column ->
                val sorted = sort?.columnIndex == index
                val click = if (column.sortable && onSortChange != null) {
                    val sortLabel = stringResource(R.string.sort_by, column.title)
                    Modifier.clickable(role = Role.Button, onClickLabel = sortLabel) {
                        onSortChange(SortState(index, ascending = if (sorted) !sort.ascending else true))
                    }
                } else {
                    Modifier
                }
                Row(
                    modifier = Modifier.weight(column.weight).then(click).padding(vertical = 4.dp),
                    horizontalArrangement = if (column.alignEnd) Arrangement.End else Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = column.title,
                        style = AppTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = if (sorted) colors.accent else colors.secondaryLabel,
                        maxLines = 1,
                    )
                    if (sorted) {
                        Icon(
                            imageVector = if (sort.ascending) AppIcons.ChevronUp else AppIcons.ChevronDown,
                            contentDescription = stringResource(
                                if (sort.ascending) R.string.sort_ascending else R.string.sort_descending,
                            ),
                            tint = colors.accent,
                            modifier = Modifier.padding(start = 3.dp).size(11.dp),
                        )
                    }
                }
            }
        }
        rows.forEachIndexed { rowIndex, row ->
            Hairline()
            val press = if (onRowLongClick != null) {
                Modifier.combinedClickable(onLongClick = { onRowLongClick(rowIndex) }, onClick = {})
            } else {
                Modifier
            }
            TableRow(minHeight = 44, modifier = press) {
                columns.forEachIndexed { index, column ->
                    Text(
                        text = row.getOrElse(index) { "" },
                        style = AppTheme.typography.subhead,
                        color = colors.label,
                        textAlign = if (column.alignEnd) TextAlign.End else TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(column.weight),
                    )
                }
            }
        }
    }
}

/**
 * How wide each column of a table should be for what is in it, to be used as [dataTableItems]' widths: short ones as
 * wide as their longest text, and the rest shared by those that need more than their part.
 */
@Composable
fun rememberColumnWidths(columns: List<String>, rows: List<List<String>>): List<Float> {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = AppTheme.typography.subhead
    val density = LocalDensity.current
    val screen = LocalWindowSize.current.width
    return remember(columns, rows, style, density, screen) {
        if (columns.size < 2) return@remember columns.map { 1f }
        val natural = columns.mapIndexed { index, title ->
            // Letters differ in width, so the one with the most of them is not always the widest. The start of a very
            // long one is enough to see that it needs all the room there is.
            val longest = rows.asSequence().map { it.getOrElse(index) { "" }.take(MEASURED_CHARACTERS) }.distinct()
                .sortedByDescending { it.length }.take(MEASURED_TEXTS) + title
            // One pixel to spare, or rounding could break a word.
            longest.maxOf { measurer.measure(it, style, maxLines = 1).size.width } + 1f
        }
        val around = with(density) { (TableInset * 4 + ColumnGap * (columns.size - 1)).toPx() }
        fitColumns(natural, available = screen - around)
    }
}

/**
 * Shares [available] room among columns that would like to be [natural] wide: narrow ones get what they need, and the
 * others an equal part of the rest.
 */
internal fun fitColumns(natural: List<Float>, available: Float): List<Float> {
    val widths = natural.toMutableList()
    var room = available
    var open = natural.indices.toList()
    while (open.isNotEmpty()) {
        val share = (room / open.size).coerceAtLeast(1f)
        val (narrow, wide) = open.partition { natural[it] <= share }
        if (narrow.isEmpty() || wide.isEmpty()) {
            wide.forEach { widths[it] = share }
            break
        }
        room -= narrow.sumOf { natural[it].toDouble() }.toFloat()
        open = wide
    }
    return widths.map { it.coerceAtLeast(1f) }
}

/**
 * Adds a table to a lazy list one row at a time, looking like a [DataTable]. Use it for tables that can get long: only
 * the rows on the screen are drawn, so thousands of them scroll as easily as ten. Long texts wrap.
 *
 * @param key names the table among the list's items.
 * @param widths the columns' widths, relative to each other; see [rememberColumnWidths].
 * @param rawOutput whether the rows are lines another device printed. They are set close together in a fixed-width
 *   font, so they read as they did there.
 * @param onRowLongClick called with a row's index on a long press, for example to copy the row.
 * @param onLinkClick makes the last column say where a row leads, in the accent color, and is called with the index of
 *   a row that is tapped. A row where that column is empty leads nowhere.
 * @param rowKey what identifies a row, where rows can come in between: a finger on one then stays on that one.
 */
fun LazyListScope.dataTableItems(
    key: String,
    columns: List<String>,
    rows: List<List<String>>,
    widths: List<Float>,
    modifier: Modifier = Modifier,
    rawOutput: Boolean = false,
    onRowLongClick: ((Int) -> Unit)? = null,
    onLinkClick: ((Int) -> Unit)? = null,
    rowKey: (Int) -> Any = { it },
) {
    item(key = "$key-header") {
        TableSlice(modifier, first = true, last = rows.isEmpty()) {
            TableRow(minHeight = 36) {
                columns.forEachIndexed { column, title ->
                    Text(
                        text = title,
                        style = AppTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = AppTheme.colors.secondaryLabel,
                        maxLines = 1,
                        modifier = Modifier.weight(widths[column]),
                    )
                }
            }
        }
    }
    items(count = rows.size, key = { "$key-${rowKey(it)}" }, contentType = { key }) { index ->
        TableSlice(modifier, first = false, last = index == rows.lastIndex) {
            if (!rawOutput || index == 0) Hairline()
            val link = onLinkClick?.takeIf { rows[index].getOrNull(columns.lastIndex)?.isNotEmpty() == true }
            val press = when {
                onRowLongClick != null -> Modifier.combinedClickable(
                    role = if (link != null) Role.Button else null,
                    onLongClick = { onRowLongClick(index) },
                    onClick = { link?.invoke(index) },
                )
                link != null -> Modifier.clickable(role = Role.Button) { link(index) }
                else -> Modifier
            }
            val edges = when {
                !rawOutput -> Modifier.padding(vertical = 10.dp)
                else -> Modifier.padding(
                    top = if (index == 0) 8.dp else 0.dp,
                    bottom = if (index == rows.lastIndex) 10.dp else 0.dp,
                )
            }
            val height = when {
                rawOutput -> 16
                onLinkClick != null -> 28
                else -> 24
            }
            TableRow(height, press.then(edges)) {
                columns.indices.forEach { column ->
                    val leads = onLinkClick != null && column == columns.lastIndex
                    Text(
                        text = rows[index].getOrElse(column) { "" },
                        style = if (rawOutput) AppTheme.typography.caption else AppTheme.typography.subhead,
                        fontFamily = if (rawOutput) FontFamily.Monospace else null,
                        color = if (leads) AppTheme.colors.accent else AppTheme.colors.label,
                        modifier = Modifier.weight(widths[column]),
                    )
                }
            }
        }
    }
}

/** One row's part of the card a table sits on. Together the slices look like one card with one outline. */
@Composable
private fun TableSlice(modifier: Modifier, first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val colors = AppTheme.colors
    val shape = RoundedCornerShape(
        topStart = if (first) TableRadius else 0.dp,
        topEnd = if (first) TableRadius else 0.dp,
        bottomStart = if (last) TableRadius else 0.dp,
        bottomEnd = if (last) TableRadius else 0.dp,
    )
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.card)
            .drawWithContent {
                drawContent()
                // The whole card's outline, of which only the part on this slice is seen.
                val radius = TableRadius.toPx()
                val width = 1.dp.toPx()
                val top = if (first) width / 2 else -radius * 2
                val bottom = if (last) size.height - width / 2 else size.height + radius * 2
                drawRoundRect(
                    color = colors.outline,
                    topLeft = Offset(width / 2, top),
                    size = Size(size.width - width, bottom - top),
                    cornerRadius = CornerRadius(radius - width / 2),
                    style = Stroke(width),
                )
            },
    ) { content() }
}

private val TableRadius = 22.dp

/** The space left and right of a row's text, and between its columns. */
private val TableInset = 16.dp
private val ColumnGap = 12.dp

private const val MEASURED_CHARACTERS = 200
private const val MEASURED_TEXTS = 8

@Composable
private fun TableRow(minHeight: Int, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = minHeight.dp).padding(horizontal = TableInset),
        horizontalArrangement = Arrangement.spacedBy(ColumnGap),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Preview
@Composable
private fun DataTablePreview() {
    AppTheme {
        var sort by remember { mutableStateOf(SortState(0)) }
        val data = listOf(listOf("22", "ssh", "3 ms"), listOf("80", "http", "5 ms"), listOf("443", "https", "4 ms"))
        val rows = if (sort.ascending) data else data.reversed()
        Box(Modifier.background(AppTheme.colors.background).padding(16.dp)) {
            DataTable(
                columns = listOf(
                    DataColumn("Port", sortable = true),
                    DataColumn("Service", weight = 2f),
                    DataColumn("Latency", alignEnd = true),
                ),
                rows = rows,
                sort = sort,
                onSortChange = { sort = it },
            )
        }
    }
}

@Preview(widthDp = 360)
@Composable
private fun DataTableItemsPreview() {
    AppTheme {
        val columns = listOf("Time", "Direction", "Data")
        val rows = listOf(
            listOf("12:00:01", "Sent", "HEAD / HTTP/1.0"),
            listOf("12:00:02", "Received", "A longer line that wraps instead of being cut off at the edge"),
        )
        val widths = rememberColumnWidths(columns, rows)
        LazyColumn(Modifier.background(AppTheme.colors.background).padding(16.dp)) {
            dataTableItems("table", columns, rows, widths)
            item { Box(Modifier.padding(8.dp)) }
            val output = listOf(listOf("$ uptime"), listOf("up 12 days"))
            dataTableItems("raw", listOf("Output"), output, widths = listOf(1f), rawOutput = true)
        }
    }
}
