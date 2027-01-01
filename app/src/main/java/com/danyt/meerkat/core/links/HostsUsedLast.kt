package com.danyt.meerkat.core.links

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ChoiceChips
import com.danyt.meerkat.core.design.TextField

/**
 * A [field] for a host, and the hosts used last below it for as long as it has the focus. A tap puts one of them into
 * the field, and nothing is started by that.
 *
 * @param value what the field holds, and [onPick] what changes it.
 * @param fits tells by the links that a host has whether this tool can do something with it.
 */
@Composable
fun WithHostsUsedLast(
    memory: HostMemory,
    value: String,
    onPick: (String) -> Unit,
    fits: (ToolLink) -> Boolean,
    modifier: Modifier = Modifier,
    field: @Composable () -> Unit,
) {
    val hosts by memory.hosts.collectAsStateWithLifecycle()
    val current by rememberUpdatedState(value)
    var isFocused by remember { mutableStateOf(false) }
    // What the field held when it got the focus. As long as it does, any other host can take its place.
    var before by remember { mutableStateOf("") }
    LaunchedEffect(memory, isFocused) { if (isFocused) memory.load() }
    val offered = if (isFocused) hostsToOffer(hosts, value, isTouched = value != before, fits) else emptyList()
    val last = remember { Last() }
    if (offered.isNotEmpty()) last.hosts = offered
    // The chips belong to it as well, or they would go away before somebody with a keyboard gets there.
    val watched = modifier.onFocusChanged {
        if (it.hasFocus && !isFocused) before = current
        isFocused = it.hasFocus
    }
    Column(watched.focusGroup()) {
        field()
        val animate = AppTheme.animationsEnabled
        AnimatedVisibility(
            visible = offered.isNotEmpty(),
            enter = if (animate) expandVertically(tween(UNFOLD_MILLIS)) + fadeIn() else EnterTransition.None,
            exit = if (animate) shrinkVertically(tween(UNFOLD_MILLIS)) + fadeOut() else ExitTransition.None,
        ) {
            ChoiceChips(
                options = last.hosts,
                selectedIndex = -1,
                onSelected = { onPick(last.hosts[it]) },
                modifier = Modifier.padding(top = 10.dp),
                singleLine = true,
            )
        }
    }
}

/** What was offered last, which is still to be seen while it goes away. */
private class Last(var hosts: List<String> = emptyList())

/**
 * Those of [hosts] to offer for a field with [text] in it: all others that fit while that is as it was, and otherwise
 * the ones that have it in them.
 */
internal fun hostsToOffer(
    hosts: List<String>,
    text: String,
    isTouched: Boolean,
    fits: (ToolLink) -> Boolean,
): List<String> {
    val typed = text.trim()
    return hosts.filter { host ->
        val isMeant = !isTouched || host.contains(typed, ignoreCase = true)
        isMeant && !host.equals(typed, ignoreCase = true) && typedLinks(host).any(fits)
    }
}

private const val UNFOLD_MILLIS = 200

@Preview(widthDp = 360)
@Composable
private fun HostsUsedLastPreview() {
    AppTheme {
        Column(Modifier.background(AppTheme.colors.background).padding(16.dp)) {
            TextField(value = "", onValueChange = {}, label = "Host", placeholder = "example.com")
            ChoiceChips(
                options = listOf("nas.lan", "example.com", "192.168.1.1", "web-1.example.com"),
                selectedIndex = -1,
                onSelected = {},
                modifier = Modifier.padding(top = 10.dp),
                singleLine = true,
            )
        }
    }
}
