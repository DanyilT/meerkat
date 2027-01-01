package com.danyt.meerkat.core.terminal

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.canType
import com.danyt.meerkat.core.design.glidingTo
import com.danyt.meerkat.core.design.leaving
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.design.unfolding
import com.danyt.meerkat.core.links.LinkMenu
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WordUse
import com.danyt.meerkat.core.links.selectedUse
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A terminal with everything needed to use it on a phone: the text, and under it a row of the keys phone keyboards
 * lack, with those the user has added. While text is selected, that row offers to copy it instead, or to go on with it
 * in another tool.
 *
 * @param onType gets what to send: characters and key sequences, with a carriage return for Enter.
 * @param onResize told when the number of columns or rows changes.
 * @param enabled whether there is a connection to type to. Without one the text can still be read and copied.
 * @param saved what the user has saved to type with one tap.
 * @param onLink goes on with a host in the text, in the way [linkUse] says, or opens a page in the browser.
 * @param moreKeys keys that change with what is typed, in a row of their own above the others. Where there is little
 *   height, as on a phone held sideways, they come first in the one row, and are told so.
 * @param moreKeysFor what they depend on. When it changes, their row goes back to its start, where the new ones are.
 * @param footer shown in place of the keys while not [enabled].
 */
@Composable
fun TerminalPane(
    terminal: LiveTerminal,
    state: TerminalViewState,
    onType: (String) -> Unit,
    onResize: (columns: Int, rows: Int) -> Unit,
    onLink: (ToolLink) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    saved: SavedCommands? = null,
    linkUse: LinkUse = LinkUse.Open,
    moreKeys: (@Composable RowScope.(inOneRow: Boolean) -> Unit)? = null,
    moreKeysFor: (inOneRow: Boolean) -> Any? = { null },
    footer: @Composable () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val news = rememberSpokenNews(terminal)
    val type = { text: String ->
        news?.typed(text)
        onType(text)
    }
    val currentOnType by rememberUpdatedState(type)
    // Ctrl and Alt from the key row. They wait for the next key, since a phone has no way to hold them.
    var held by remember { mutableStateOf(KeyModifiers()) }
    // Kept here, as the row of keys goes away while text is selected.
    val keys = remember { KeyRowState() }
    val typing = remember(terminal, state) {
        object : TerminalTyping {
            override fun text(text: String, modifiers: KeyModifiers) = send(typedSequence(text, withHeld(modifiers)))

            override fun key(key: TerminalKey, modifiers: KeyModifiers) =
                send(keySequence(key, withHeld(modifiers), terminal.applicationCursorKeys))

            private fun withHeld(modifiers: KeyModifiers): KeyModifiers {
                val all = modifiers.copy(
                    alt = modifiers.alt || held.alt,
                    control = modifiers.control || held.control,
                )
                held = KeyModifiers()
                return all
            }

            private fun send(text: String) {
                state.follow()
                currentOnType(text)
            }
        }
    }
    // Pasted text of several lines, until the user agreed to send it.
    var pasted by remember { mutableStateOf<String?>(null) }
    val paste = { text: String ->
        state.follow()
        type(pasteSequence(text, terminal.bracketedPaste))
    }
    val typeSaved = { command: SavedCommand ->
        if (!command.enters && runsLineByLine(command.text, terminal)) {
            // It was promised that nothing runs without a look at it.
            pasted = command.text
        } else {
            state.follow()
            type(pasteSequence(command.text, terminal.bracketedPaste) + if (command.enters) "\r" else "")
        }
    }
    val search = state.search
    val share = glidingTo(if (search.isOpen) 1f else 0f)
    val growth = remember(share) { SearchGrowth(share) }
    val canType = canType()
    val closeSearch = {
        // The keyboard stays for the terminal when it is open. Otherwise it would come up with the focus.
        if (enabled && search.hasFocus && canType()) focus.requestFocus()
        search.close()
    }
    Searches(search, terminal)
    val gliding = unfolding<Float>()
    LaunchedEffect(search.visit) { search.shown?.let { state.reveal(terminal, it.fromLine, gliding) } }
    BackHandler(enabled = search.isOpen) { closeSearch() }
    var showSaved by remember { mutableStateOf(false) }
    // The device or the domain that was tapped, which stays the last one while its menu fades away.
    var tapped by remember { mutableStateOf<TappedHost?>(null) }
    var isTappedOpen by remember { mutableStateOf(false) }
    val copy = rememberCopyText()
    DisposableEffect(state) { onDispose { state.marked = null } }
    // What can be done with the host that was selected. Not kept in the row for selected text, which goes away with the
    // selection while the menu still fades.
    var selected by remember { mutableStateOf<WordUse?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val follow = { link: ToolLink ->
        // What runs here begins at the end of the text.
        if (linkUse != LinkUse.Open && link !is ToolLink.Web) state.follow()
        onLink(link)
    }
    LaunchedEffect(saved) { saved?.load() }
    // A new connection is there to be typed to. Once it is over, the keyboard would only cover the text.
    LaunchedEffect(enabled) {
        if (enabled) {
            focus.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
            held = KeyModifiers()
            pasted = null
        }
    }

    var height by remember { mutableIntStateOf(0) }
    val inOneRow = height in 1 until with(LocalDensity.current) { LowHeight.roundToPx() }
    Column(modifier.onSizeChanged { height = it.height }) {
        // Or the first row would touch the line under the title.
        Box(Modifier.weight(1f).padding(top = 4.dp)) {
            TerminalView(
                terminal = terminal,
                state = state,
                typing = typing,
                onResize = onResize,
                focus = focus,
                onTapHost = {
                    tapped = it
                    isTappedOpen = true
                    state.marked = it.cells
                },
                enabled = enabled,
            )
            tapped?.let { (host, _, place) ->
                val size = with(LocalDensity.current) { place.size.toSize().toDpSize() }
                Box(Modifier.offset { place.topLeft }.size(size)) {
                    LinkMenu(
                        expanded = isTappedOpen,
                        links = host.use.tools,
                        onOpen = follow,
                        onDismiss = {
                            isTappedOpen = false
                            state.marked = null
                        },
                        onCopy = { copy(host.text) },
                        onOpenPage = host.use.page?.let { { follow(it) } },
                        heading = linkUse.heading,
                        atStart = true,
                    )
                }
            }
        }
        if (enabled && moreKeys != null && !inOneRow) {
            val scroll = rememberScrollState()
            LaunchedEffect(moreKeysFor(false)) { scroll.scrollTo(0) }
            // Always there, as the terminal would be laid out anew each time it came and went.
            KeyLine(MoreHeight, scroll) { moreKeys(false) }
        }
        Box(Modifier.align(Alignment.End).padding(end = 12.dp)) {
            val open = { link: ToolLink ->
                state.clearSelection()
                follow(link)
            }
            LinkMenu(
                expanded = choosing,
                links = selected?.tools.orEmpty(),
                onOpen = open,
                onDismiss = { choosing = false },
                onOpenPage = selected?.page?.let { { open(it) } },
                heading = linkUse.heading,
            )
        }
        val selectionRow = @Composable {
            SelectionRow(
                terminal = terminal,
                state = state,
                linkUse = linkUse,
                onUse = { use ->
                    if (use.tools.isEmpty()) {
                        state.clearSelection()
                        use.page?.let(follow)
                    } else {
                        selected = use
                        choosing = true
                    }
                },
            )
        }
        val below = when {
            // Over the search, and not in its place: see there.
            state.hasSelection && !search.isOpen -> Below.Selection
            enabled || search.isOpen -> Below.Keys
            else -> Below.Footer
        }
        // Of its new height at once, as the terminal is laid out anew for each other one.
        Swap(below, resizes = false) { shown ->
            when (shown) {
                Below.Selection -> selectionRow()
                Below.Keys -> KeysOrSearch(
                    search = search,
                    terminal = terminal,
                    growth = growth,
                    onClose = closeSearch,
                    selectionRow = selectionRow.takeIf { state.hasSelection },
                ) {
                    KeyRow(
                        state = keys,
                        onSearch = search::open,
                        growth = growth,
                        isSearching = search.isOpen,
                        moreKeys = moreKeys?.takeIf { inOneRow },
                        moreKeysFor = if (inOneRow) moreKeysFor(true) else null,
                        saved = saved,
                        onTypeSaved = typeSaved,
                        onShowSaved = { showSaved = true },
                        held = held,
                        onHold = { held = it },
                        typing = typing,
                        onPaste = { text ->
                            // Each line would run at once, and nobody could stop the rest.
                            if (runsLineByLine(text, terminal)) pasted = text else paste(text)
                        },
                    )
                }
                // Not on its way out: it is about how things are now, and would say that nothing is connected.
                Below.Footer -> if (!enabled) footer()
            }
        }
        // Also below the search, or nothing would say that the connection has ended.
        if (!enabled && search.isOpen) footer()
    }
    // Also when the connection has ended meanwhile: someone may be writing in it.
    if (showSaved && saved != null) {
        SavedCommandsSheet(
            saved = saved,
            onPick = { command ->
                showSaved = false
                if (enabled) {
                    typeSaved(command)
                    focus.requestFocus()
                    keyboard?.show()
                }
            },
            onDismiss = { showSaved = false },
        )
    }
    pasted?.let { text ->
        val lines = lineCount(text)
        ConfirmDialog(
            title = pluralStringResource(R.plurals.terminal_paste_title, lines, lines),
            message = stringResource(R.string.terminal_paste_message),
            confirmLabel = stringResource(R.string.action_paste),
            onConfirm = {
                pasted = null
                paste(text)
            },
            onDismiss = { pasted = null },
        )
    }
}

/** What a terminal does with a tool that fits a host in its text: [button] says it on a key, [heading] in a menu. */
enum class LinkUse(@param:StringRes val button: Int, @param:StringRes val heading: Int) {
    /** The tool opens on a screen of its own. */
    Open(R.string.link_open_in, R.string.link_open_in_section),

    /** It runs as a command, right here. */
    Run(R.string.link_run_in, R.string.link_run_in_section),

    /** The same, once what runs at the moment has ended. */
    RunNext(R.string.link_run_in, R.string.link_run_next_section),
}

/** What there is below the text of a terminal. */
private enum class Below { Selection, Keys, Footer }

private fun lineCount(text: String) = text.trimEnd('\r', '\n').lines().size

/**
 * Whether the program on the other side would run [text] line by line as it comes. One that has asked for pasted text
 * to be marked takes it as a whole and waits for Enter.
 */
private fun runsLineByLine(text: String, terminal: LiveTerminal) = lineCount(text) > 1 && !terminal.bracketedPaste

/**
 * The [keys], and a search field that grows out of the one for it and takes the place of all of them.
 *
 * @param selectionRow what to do with selected text, or null while none is selected. It comes over the field. In its
 *   place the field would lose the focus: the keyboard would close, the text be laid out anew, and nothing be selected
 *   any more.
 */
@Composable
private fun KeysOrSearch(
    search: TerminalSearch,
    terminal: LiveTerminal,
    growth: SearchGrowth,
    onClose: () -> Unit,
    selectionRow: (@Composable () -> Unit)?,
    keys: @Composable () -> Unit,
) {
    val covered = glidingTo(if (search.isOpen && selectionRow != null) 1f else 0f)
    val hasSearch by remember(growth) { derivedStateOf { growth.share > 0f } }
    val hasKeys by remember(growth) { derivedStateOf { growth.share < 1f } }
    Box(Modifier.fillMaxWidth().height(RowHeight).clipToBounds().onGloballyPositioned { growth.row = it }) {
        if (!search.isOpen || hasKeys) {
            val leaves = if (search.isOpen) Modifier.leaving() else Modifier
            // The field pushes them aside. They are gone before its own keys come.
            val aside = Modifier.graphicsLayer {
                alpha = (1f - growth.share * 2).coerceAtLeast(0f)
                if (growth.share > 0f) translationX = growth.pill().right - growth.start().right
            }
            Box(aside.onGloballyPositioned { growth.keys = it }.then(leaves)) { keys() }
        }
        if (search.isOpen || hasSearch) {
            val leaves = if (search.isOpen && selectionRow == null) Modifier else Modifier.leaving()
            Box(Modifier.graphicsLayer { alpha = 1f - covered.value }.then(leaves)) {
                SearchRow(search, terminal, growth, onClose)
            }
        }
        Swap(selectionRow.takeIf { search.isOpen }, key = { it != null }, resizes = false) { it?.invoke() }
    }
}

/** What to do with selected text: copy it, or go on with it in another tool, if it is a host or a web page. */
@Composable
private fun SelectionRow(
    terminal: LiveTerminal,
    state: TerminalViewState,
    linkUse: LinkUse,
    onUse: (WordUse) -> Unit,
) {
    val copy = rememberCopyText()
    val use = selectedUse(state.selectedText(terminal))
    KeyLine(RowHeight) {
        PillKey(
            onPress = {
                copy(state.selectedText(terminal))
                state.clearSelection()
            },
            text = stringResource(R.string.action_copy),
            active = true,
        )
        if (use != null) {
            val button = if (use.tools.isEmpty()) R.string.link_open_browser else linkUse.button
            PillKey(onPress = { onUse(use) }, text = stringResource(button))
        }
        PillKey(onPress = { state.selectAll(terminal) }, text = stringResource(R.string.action_select_all))
        PillKey(onPress = state::clearSelection, text = stringResource(R.string.action_cancel))
    }
}

/** How far the row of keys is scrolled, and whether the F keys are in it. */
@Stable
private class KeyRowState {
    val scroll = ScrollState(0)
    var showsFunctionKeys by mutableStateOf(false)
}

/** Keys that phone keyboards do not have, and the user's own, in a row that scrolls sideways. */
@Composable
private fun KeyRow(
    state: KeyRowState,
    onSearch: () -> Unit,
    growth: SearchGrowth,
    isSearching: Boolean,
    moreKeys: (@Composable RowScope.(inOneRow: Boolean) -> Unit)?,
    moreKeysFor: Any?,
    saved: SavedCommands?,
    onTypeSaved: (SavedCommand) -> Unit,
    onShowSaved: () -> Unit,
    held: KeyModifiers,
    onHold: (KeyModifiers) -> Unit,
    typing: TerminalTyping,
    onPaste: (String) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = state.scroll
    LaunchedEffect(moreKeysFor) { if (moreKeysFor != null) scroll.scrollTo(0) }
    val roomForToggle = with(LocalDensity.current) { ToggleRoom.roundToPx() }
    val toggleFunctionKeys = {
        state.showsFunctionKeys = !state.showsFunctionKeys
        if (state.showsFunctionKeys) {
            // They come behind the key that shows them, which moves to the left edge to make room.
            val before = scroll.maxValue
            scope.launch {
                snapshotFlow { scroll.maxValue }.first { it > before }
                scroll.animateScrollTo(before + scroll.viewportSize - roomForToggle)
            }
        }
    }
    KeyLine(RowHeight, scroll) {
        moreKeys?.invoke(this, true)
        // The field takes its place from the first moment on, and gives it back in the last one.
        val hides = Modifier.graphicsLayer { alpha = if (isSearching || growth.share > 0f) 0f else 1f }
        Box(hides.onGloballyPositioned { growth.key = it }) {
            PillKey(onSearch, stringResource(R.string.terminal_search), icon = AppIcons.Search)
        }
        if (saved != null) {
            val commands by saved.list.collectAsStateWithLifecycle()
            PillKey(onShowSaved, stringResource(R.string.saved_title), icon = AppIcons.Bookmark)
            commands.filter { it.isKey }.forEach { command ->
                PillKey({ onTypeSaved(command) }, command.label.take(MAX_KEY_LABEL))
            }
        }
        PillKey({ typing.key(TerminalKey.Escape) }, stringResource(R.string.terminal_key_escape))
        PillKey({ typing.key(TerminalKey.Tab) }, stringResource(R.string.terminal_key_tab))
        PillKey(
            onPress = { onHold(held.copy(control = !held.control)) },
            text = stringResource(R.string.terminal_key_control),
            active = held.control,
            toggle = true,
        )
        PillKey(
            onPress = { onHold(held.copy(alt = !held.alt)) },
            text = stringResource(R.string.terminal_key_alt),
            active = held.alt,
            toggle = true,
        )
        ArrowKeys.forEach { (key, icon, name) ->
            PillKey({ typing.key(key) }, stringResource(name), icon = icon, repeats = true)
        }
        // The signs that take several taps on most phone keyboards.
        SIGNS.forEach { sign -> PillKey({ typing.text(sign.toString()) }, sign.toString()) }
        PillKey({ typing.key(TerminalKey.Home) }, stringResource(R.string.terminal_key_home))
        PillKey({ typing.key(TerminalKey.End) }, stringResource(R.string.terminal_key_end))
        PillKey({ typing.key(TerminalKey.PageUp) }, stringResource(R.string.terminal_key_page_up), repeats = true)
        PillKey({ typing.key(TerminalKey.PageDown) }, stringResource(R.string.terminal_key_page_down), repeats = true)
        PillKey(
            onPress = {
                scope.launch {
                    val clip = clipboard.getClipEntry()?.clipData
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
                    if (!text.isNullOrEmpty()) onPaste(text.toString())
                }
            },
            text = stringResource(R.string.action_paste),
        )
        PillKey(
            onPress = toggleFunctionKeys,
            text = stringResource(R.string.terminal_key_functions),
            active = state.showsFunctionKeys,
            toggle = true,
        )
        if (state.showsFunctionKeys) FunctionKeys.forEach { key -> PillKey({ typing.key(key) }, key.name) }
    }
}

/** A row of keys that scrolls sideways. */
@Composable
private fun KeyLine(
    height: Dp,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            // Swiping the row from the screen's edge scrolls it, instead of going back and closing the keyboard.
            .systemGestureExclusion()
            .horizontalScroll(scroll)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * One key: a pill with [text] or [icon] on it.
 *
 * @param active filled with the accent colour, as for a key that is held.
 * @param toggle whether it stays [active] until pressed again, which a screen reader then says.
 * @param repeats whether holding it presses it again and again.
 */
@Composable
internal fun PillKey(
    onPress: () -> Unit,
    text: String,
    icon: ImageVector? = null,
    active: Boolean = false,
    toggle: Boolean = false,
    repeats: Boolean = false,
) {
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()
    val press by rememberUpdatedState(onPress)
    var down by remember { mutableStateOf(false) }
    val content = if (active) colors.onAccent else colors.label
    Box(
        modifier = Modifier
            .height(34.dp)
            .defaultMinSize(minWidth = 40.dp)
            .clip(CircleShape)
            .background(if (active) colors.accent else if (down) colors.outline else colors.fill)
            .border(1.dp, if (active) colors.accent else colors.outline, CircleShape)
            // Instead of the text that is on it, or a screen reader would find both.
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = text
                if (toggle) selected = active
                onClick {
                    press()
                    true
                }
            }
            // A click handler of its own, because holding an arrow key repeats it.
            .pointerInput(repeats) {
                awaitEachGesture {
                    awaitFirstDown()
                    down = true
                    var repeating: Job? = null
                    var repeated = false
                    if (repeats) {
                        repeating = scope.launch {
                            delay(REPEAT_AFTER_MILLIS)
                            while (true) {
                                repeated = true
                                press()
                                delay(REPEAT_EVERY_MILLIS)
                            }
                        }
                    }
                    try {
                        // Null when the finger moved on, to scroll the row.
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            up.consume()
                            if (!repeated) press()
                        }
                    } finally {
                        repeating?.cancel()
                        down = false
                    }
                }
            }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(KeyIconSize))
        } else {
            Text(
                text = text,
                style = AppTheme.typography.subhead,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = content,
                maxLines = 1,
            )
        }
    }
}

private data class ArrowKey(val key: TerminalKey, val icon: ImageVector, @param:StringRes val name: Int)

private val ArrowKeys = listOf(
    ArrowKey(TerminalKey.Left, AppIcons.ChevronLeft, R.string.terminal_key_left),
    ArrowKey(TerminalKey.Down, AppIcons.ChevronDown, R.string.terminal_key_down),
    ArrowKey(TerminalKey.Up, AppIcons.ChevronUp, R.string.terminal_key_up),
    ArrowKey(TerminalKey.Right, AppIcons.ChevronRight, R.string.terminal_key_right),
)

private val FunctionKeys = TerminalKey.entries.filter { it in TerminalKey.F1..TerminalKey.F12 }
private const val SIGNS = "/-|~"
private val RowHeight = 48.dp
private val MoreHeight = 42.dp

/** The key for the F keys, with the margins on both sides of it. */
private val ToggleRoom = 68.dp

/** With less than this for everything, two rows of keys would leave next to nothing for the text. */
private val LowHeight = 210.dp
private const val MAX_KEY_LABEL = 16
private const val REPEAT_AFTER_MILLIS = 400L
private const val REPEAT_EVERY_MILLIS = 60L

@Preview(widthDp = 360, heightDp = 420)
@Composable
private fun TerminalPanePreview() {
    AppTheme {
        val terminal = remember {
            LiveTerminal(40, 12).apply {
                show("switch> show vlan\r\n\r\n\u001B[1mVLAN Name       Status\u001B[0m\r\n")
                show("1    default    \u001B[32mactive\u001B[0m\r\n20   guests     \u001B[31msuspended\u001B[0m\r\n")
                show("\r\nswitch> ")
            }
        }
        TerminalPane(
            terminal = terminal,
            state = remember { TerminalViewState(TerminalViewState.DEFAULT_TEXT_SIZE) },
            onType = {},
            onResize = { _, _ -> },
            onLink = {},
            modifier = Modifier.background(AppTheme.colors.background),
        )
    }
}
