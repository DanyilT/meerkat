package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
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
 * @param subtitle a line below the name, such as what kind of thing it is.
 * @param figures up to three labels and values, side by side.
 * @param actions buttons next to each other. Give each of them the same weight.
 */
@Composable
fun DetailSheet(
    title: String,
    icon: ImageVector,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    figures: List<Pair<String, String>> = emptyList(),
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BottomSheet(
        onDismiss = onDismiss,
        opensHalfWay = true,
        name = title,
        pinned = { DetailHeader(title, icon, subtitle) },
    ) {
        Spacer(Modifier.height(4.dp))
        if (figures.isNotEmpty()) StatRow(figures, Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp))
        if (actions != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                content = actions,
            )
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun DetailHeader(title: String, icon: ImageVector, subtitle: String?) {
    val colors = AppTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        RoundIcon(icon, size = 46.dp)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = AppTheme.typography.title.copy(fontWeight = FontWeight.SemiBold),
                color = colors.label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Text(subtitle, style = AppTheme.typography.subhead, color = colors.secondaryLabel)
            }
        }
    }
}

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
fun FactRow(label: String, value: String) {
    val colors = AppTheme.colors
    val copy = rememberCopyText()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onLongClickLabel = stringResource(R.string.link_copy),
                onLongClick = { copy(value) },
                onClick = {},
            )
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
            DetailHeader("Meerkat Home", AppIcons.Wifi, "Connected · Wi-Fi 7 · WPA3")
            StatRow(
                listOf("Signal" to "-44 dBm", "Speed" to "1201 Mbit/s", "Channel" to "36"),
                Modifier.padding(horizontal = 16.dp).padding(bottom = 20.dp),
            )
            FactSection("Radio", listOf("Band" to "5 GHz", "Security" to "WPA3 Personal\nWPA2 Personal"))
        }
    }
}
