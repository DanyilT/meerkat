package com.danyt.meerkat.feature.tools

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.net.ConnectProblem

/** The side padding of a tool's form, matching grouped sections. */
internal val ToolInset = Modifier.padding(horizontal = 16.dp)

/** A row of labelled figures, such as "Sent 10 · Received 9 · Loss 10 %". */
@Composable
internal fun StatRow(stats: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.forEach { (label, value) ->
            Column(
                Modifier
                    .weight(1f)
                    .background(colors.fill, RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(label, style = AppTheme.typography.caption, color = colors.secondaryLabel, maxLines = 1)
                Text(
                    text = value,
                    style = AppTheme.typography.headline,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.label,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Why a connection could not be made, in words. */
internal val ConnectProblem.message: Int
    get() = when (this) {
        ConnectProblem.UnknownHost -> R.string.tool_unknown_host
        ConnectProblem.Refused -> R.string.tool_connect_refused
        ConnectProblem.Timeout -> R.string.tool_connect_timeout
        ConnectProblem.NoRoute -> R.string.tool_ping_no_route
        ConnectProblem.Failed -> R.string.tool_failed
    }

/** An exact number of bytes, such as "1,024 bytes". */
internal fun Resources.bytes(count: Long): String =
    getQuantityString(R.plurals.byte_count, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), "%,d".format(count))

/** A round-trip time as "12.3 ms", with fewer decimals for longer times. */
internal fun Resources.millis(millis: Double): String = getString(
    R.string.tool_millis,
    when {
        millis < 10 -> "%.2f".format(millis)
        millis < 100 -> "%.1f".format(millis)
        else -> "%.0f".format(millis)
    },
)
