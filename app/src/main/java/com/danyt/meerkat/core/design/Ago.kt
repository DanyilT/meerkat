package com.danyt.meerkat.core.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.danyt.meerkat.R
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

/** The current time, updated every second while shown, or all [everyMillis], for "seen 5 s ago" texts. */
@Composable
fun rememberNow(everyMillis: Long = 1_000): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(everyMillis) {
        while (true) {
            delay(everyMillis)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** How long ago [at] was, such as "just now", "12 s ago", or "3 min ago". After an hour it is the time of day. */
@Composable
fun agoText(at: Long, now: Long): String {
    val seconds = ((now - at) / 1000).coerceAtLeast(0)
    return when {
        seconds < 2 -> stringResource(R.string.nearby_ago_now)
        seconds < 60 -> stringResource(R.string.nearby_ago_seconds, seconds)
        seconds < 3600 -> stringResource(R.string.nearby_ago_minutes, seconds / 60)
        else -> clockTime(at)
    }
}

/**
 * About how long ago [at] was, for results that stay: "just now", "5 min ago", "3 h ago", and after a day the date. It
 * moves on by itself.
 */
@Composable
fun roughAgoText(at: Long): String {
    val minutes = ((rememberNow(ROUGH_MILLIS) - at) / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> stringResource(R.string.nearby_ago_now)
        minutes < 60 -> stringResource(R.string.nearby_ago_minutes, minutes)
        minutes < 24 * 60 -> stringResource(R.string.ago_hours, minutes / 60)
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))
    }
}

private const val ROUGH_MILLIS = 10_000L

/** A time of day in the user's format, with seconds. */
fun clockTime(at: Long): String = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(at))
