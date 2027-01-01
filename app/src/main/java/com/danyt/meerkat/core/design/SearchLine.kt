package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The line above a list that can be searched: [content], such as the parts of the list there are to choose from, and a
 * button. A search field grows out of that and takes the place of the rest. The same button closes it again.
 *
 * @param isOpen whether there is the field, and [onToggle] what changes that.
 * @param state what the field holds.
 * @param takesFocus is asked once when the field comes, whether the user wants to type into it now.
 * @param label what the button and the field are for, and [closeLabel] what the button does when there is the field.
 */
@Composable
fun SearchLine(
    isOpen: Boolean,
    onToggle: () -> Unit,
    state: TextFieldState,
    label: String,
    closeLabel: String,
    modifier: Modifier = Modifier,
    takesFocus: () -> Boolean = { true },
    content: @Composable () -> Unit,
) {
    val share = glidingTo(if (isOpen) 1f else 0f)
    val hasField by remember { derivedStateOf { share.value > 0f } }
    val hasContent by remember { derivedStateOf { share.value < 1f } }
    val focus = LocalFocusManager.current
    Row(
        // As high with the field as without it, so what is below stays where it is.
        modifier = modifier.fillMaxWidth().heightIn(min = 46.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(start = 16.dp), contentAlignment = Alignment.CenterStart) {
            if (!isOpen || hasContent) {
                val leaves = if (isOpen) Modifier.leaving() else Modifier
                Box(Modifier.pushedAside { share.value }.then(leaves)) { content() }
            }
            if (isOpen || hasField) {
                val field = remember { FocusRequester() }
                // Also when it is opened again before it has gone.
                LaunchedEffect(isOpen) { if (isOpen && takesFocus()) field.requestFocus() }
                SearchField(
                    state = state,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .grown { share.value }
                        .then(if (isOpen) Modifier else Modifier.leaving())
                        .focusRequester(field),
                    placeholder = label,
                    hasFrame = false,
                )
            }
        }
        IconButton(
            icon = if (isOpen) AppIcons.Close else AppIcons.Search,
            contentDescription = if (isOpen) closeLabel else label,
            onClick = {
                // Now, and not only when the field has gone.
                if (isOpen) focus.clearFocus()
                onToggle()
            },
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

/** Leaves room at the right for what takes the [share] of the width, from 0 to 1, and fades as that comes in. */
private fun Modifier.pushedAside(share: () -> Float): Modifier = this
    .graphicsLayer { alpha = 1f - share() }
    .layout { measurable, constraints ->
        val room = (constraints.maxWidth * (1f - share())).roundToInt()
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = room))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

/** A field that has grown to the [share] of its width. Its frame has, and what is in it is laid out as it will be. */
@Composable
private fun Modifier.grown(share: () -> Float): Modifier = this
    .graphicsLayer {
        alpha = (share() * 3).coerceAtMost(1f)
        clip = share() < 1f
        shape = CircleShape
    }
    .searchFrame()
    .layout { measurable, constraints ->
        val whole = measurable.measure(constraints.copy(minWidth = constraints.maxWidth))
        val least = whole.height.coerceAtMost(whole.width)
        val width = least + ((whole.width - least) * share()).roundToInt()
        layout(width, whole.height) { whole.place(0, 0) }
    }

@Preview(widthDp = 360)
@Composable
private fun SearchLinePreview() {
    AppTheme {
        var isOpen by remember { mutableStateOf(false) }
        Box(Modifier.background(AppTheme.colors.background).padding(vertical = 16.dp)) {
            SearchLine(isOpen, { isOpen = !isOpen }, remember { TextFieldState() }, "Search devices", "Close search") {
                ChoiceChips(listOf("All 14", "Web 8", "SSH 5", "Files 4", "Print 1"), 0, {}, singleLine = true)
            }
        }
    }
}
