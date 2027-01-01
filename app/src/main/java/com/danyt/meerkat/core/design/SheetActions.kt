package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * Something that can be done with what a [DetailSheet] is about. It gets a button.
 *
 * @property text what the button says. Where there is only room for its [icon], the text comes up when that is held,
 *   and screen readers say it.
 * @property progress how far that is what the button stops, from 0 to 1, or null when it starts something.
 */
@Immutable
class SheetAction(
    val text: String,
    val icon: ImageVector,
    val progress: Float? = null,
    val onClick: () -> Unit,
)

/**
 * The buttons for [actions] next to each other. The first one is the main one, and filled.
 *
 * One or two have room for their texts. Of three the first one still has, as it is as wide as the other two together,
 * and those only show their icons. Four all show their icons. There is no room for more.
 */
@Composable
internal fun ActionRow(actions: List<SheetAction>, modifier: Modifier = Modifier) {
    val shown = actions.take(MAX_ACTIONS)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        shown.forEachIndexed { index, action ->
            val isDouble = shown.size == 3 && index == 0
            ActionButton(
                action = action,
                isMain = index == 0,
                saysText = shown.size < 3 || isDouble,
                modifier = Modifier.weight(if (isDouble) 2f else 1f),
            )
        }
    }
}

@Composable
private fun ActionButton(action: SheetAction, isMain: Boolean, saysText: Boolean, modifier: Modifier) {
    var isNamed by remember { mutableStateOf(false) }
    Box(modifier) {
        val fill = Modifier.fillMaxWidth()
        val icon = action.icon.takeUnless { saysText }
        val onHold = if (saysText) null else ({ isNamed = true })
        if (isMain && action.progress == null) {
            PrimaryButton(action.text, action.onClick, fill, icon = icon, onHold = onHold)
        } else {
            SecondaryButton(action.text, action.onClick, fill, progress = action.progress, icon = icon, onHold = onHold)
        }
        Hint(isNamed && !saysText, about = action.text, text = action.text, onDismiss = { isNamed = false })
    }
}

private const val MAX_ACTIONS = 4

@Preview
@Composable
private fun ActionRowPreview() {
    AppTheme {
        val all = listOf(
            SheetAction("Scan Ports", AppIcons.Ports) {},
            SheetAction("Open in Browser", AppIcons.Dns) {},
            SheetAction("Open SSH", AppIcons.Terminal) {},
            SheetAction("Save DNS Server", AppIcons.ServerAdd) {},
        )
        Column(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            (1..4).forEach { ActionRow(all.take(it)) }
            ActionRow(listOf(SheetAction("Stop", AppIcons.Stop, progress = 0.4f) {}) + all.drop(1).take(2))
        }
    }
}
