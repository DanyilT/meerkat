package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Centered placeholder for a screen or list with nothing to show.
 *
 * @param icon optional large icon above the title.
 * @param message optional supporting line below the title.
 * @param action optional slot for a button below the text.
 * @param fills for one that has a list to itself: it takes most of the height, and more where it needs that, as on a
 * phone held sideways.
 */
@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    message: String? = null,
    action: (@Composable () -> Unit)? = null,
    fills: Boolean = false,
) {
    val colors = AppTheme.colors
    val height = if (fills) with(LocalDensity.current) { (LocalWindowSize.current.height * FILLED).toDp() } else 0.dp
    Column(
        modifier = modifier.fillMaxWidth().heightIn(min = height).padding(horizontal = 40.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = colors.tertiaryLabel, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(16.dp))
        }
        Text(title, style = AppTheme.typography.title, color = colors.label, textAlign = TextAlign.Center)
        if (message != null) {
            Spacer(Modifier.height(6.dp))
            Text(message, style = AppTheme.typography.body, color = colors.secondaryLabel, textAlign = TextAlign.Center)
        }
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            action()
        }
    }
}

/** What is left of the window's height for a list, about, less some room below. */
private const val FILLED = 0.55f

/**
 * Indeterminate spinner for work in progress. Its place is there at once, but it is not seen before a moment has
 * passed: most of what an app waits for is done by then, and a spinner that only flashes makes it look slower than it
 * is.
 *
 * @param label optional text below the spinner, for example "Scanning".
 */
@Composable
fun LoadingIndicator(modifier: Modifier = Modifier, label: String? = null) {
    val colors = AppTheme.colors
    val isPreview = LocalInspectionMode.current
    var isShown by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(SPINNER_AFTER_MILLIS)
        isShown = true
    }
    val shade by glidingTo(if (isShown) 1f else 0f)
    Column(modifier.graphicsLayer { alpha = shade }, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(
            modifier = Modifier.size(26.dp),
            color = colors.secondaryLabel,
            trackColor = colors.fill,
            strokeWidth = 3.dp,
        )
        if (label != null) {
            Spacer(Modifier.height(10.dp))
            Text(label, style = AppTheme.typography.subhead, color = colors.secondaryLabel)
        }
    }
}

private const val SPINNER_AFTER_MILLIS = 250L

@Preview
@Composable
private fun EmptyStatePreview() {
    AppTheme {
        Column(Modifier.background(AppTheme.colors.background), horizontalAlignment = Alignment.CenterHorizontally) {
            EmptyState(
                title = "No Devices",
                icon = AppIcons.Lan,
                message = "Run a scan to find devices on your network.",
                action = { PrimaryButton("Start Scan", onClick = {}) },
            )
            LoadingIndicator(Modifier.padding(24.dp), label = "Scanning")
        }
    }
}
