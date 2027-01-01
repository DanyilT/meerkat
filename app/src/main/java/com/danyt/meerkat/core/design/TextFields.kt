package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.danyt.meerkat.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

private val FieldShape = RoundedCornerShape(Corners.Field)

/**
 * Rounded, outlined text field with the label above it.
 *
 * @param label optional text shown above the field.
 * @param placeholder optional hint shown while the field is empty.
 * @param error when not null the field is outlined in red and this message is shown below it.
 * @param trailing optional content at the right end of the field, such as an [IconButton].
 * @param clearable show a button at the right end that empties the field, while it holds text.
 * @param onHelp when not null, a help button is shown at the right of the label.
 * @param transformInput optional filter applied to every edit. It gets the text before the edit and the text
 *   the keyboard asks for, and returns the text to show, or the old one to refuse the edit. The cursor stays behind
 *   the digit or letter it was at. Whoever gets [onValueChange] then has to take the text as it is: every rule about it
 *   belongs in here.
 */
@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    transformInput: ((old: String, new: String) -> String)? = null,
    clearable: Boolean = false,
    onHelp: (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    Column(modifier.dimmedUnless(enabled)) {
        if (label != null) {
            Row(Modifier.padding(start = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = AppTheme.typography.subhead,
                    color = colors.secondaryLabel,
                    // The field says it.
                    modifier = Modifier.weight(1f).onlyForTheEye(),
                )
                if (onHelp != null) HelpButton(onHelp)
            }
        }
        if (transformInput == null) {
            // The field keeps its own cursor position. When the text is replaced from outside, the cursor goes to the
            // end, where typing continues.
            var edited by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
            // Worked out on every pass instead of written back into state, which composition must not do.
            val field = if (edited.text == value) edited else TextFieldValue(value, TextRange(value.length))
            BasicTextField(
                value = field,
                onValueChange = { change ->
                    edited = change
                    if (change.text != value) onValueChange(change.text)
                },
                modifier = Modifier.fillMaxWidth().named(label).staysInSight().goesWithKeyboard(),
                enabled = enabled,
                singleLine = singleLine,
                textStyle = AppTheme.typography.body.copy(color = colors.label),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                visualTransformation = visualTransformation,
                decorationBox = { input ->
                    val onClear = { onValueChange("") }.takeIf { clearable && enabled }
                    FieldFrame(value.isEmpty(), placeholder, error != null, onClear, trailing, input)
                },
            )
        } else {
            TransformingField(
                label = label,
                value = value,
                onValueChange = onValueChange,
                transformInput = transformInput,
                enabled = enabled,
                singleLine = singleLine,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                frame = { isEmpty, clear, input ->
                    val onClear = clear.takeIf { clearable && enabled }
                    FieldFrame(isEmpty, placeholder, error != null, onClear, trailing, input)
                },
            )
        }
        UnfoldsWith(error) {
            Text(
                text = it,
                style = AppTheme.typography.caption,
                color = colors.destructive,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
        }
    }
}

/** Has a screen reader say what a field is for, together with what is in it. */
private fun Modifier.named(label: String?) =
    if (label == null) this else semantics { contentDescription = label }

/** What is around the text of a [TextField]: the outline, the placeholder, and the buttons at the right end. */
@Composable
private fun FieldFrame(
    isEmpty: Boolean,
    placeholder: String?,
    isWrong: Boolean,
    onClear: (() -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    input: @Composable () -> Unit,
) {
    val colors = AppTheme.colors
    val wrong by glidingTo(if (isWrong) 1f else 0f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.card, FieldShape)
            .border(lerp(1.dp, 1.5.dp, wrong), colors.outline.towards(colors.destructive, wrong), FieldShape)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (isEmpty && placeholder != null) {
                Text(
                    text = placeholder,
                    style = AppTheme.typography.body,
                    color = colors.tertiaryLabel,
                    maxLines = 1,
                )
            }
            input()
        }
        Unfolds(onClear != null && !isEmpty, sideways = true) {
            FieldButton(AppIcons.Close, stringResource(R.string.action_clear), onClick = { onClear?.invoke() })
        }
        if (trailing != null) trailing()
        if (trailing != null || onClear != null) Spacer(Modifier.width(4.dp))
    }
}

/**
 * The input of a [TextField] that changes what is typed, such as one that adds the dots of an address.
 *
 * It is Compose's newer text field. The older one starts the keyboard anew whenever the text is not what the keyboard
 * asked for, and a key that is typed in that moment gets lost. The newer one does not, but keeps the text itself, so
 * [FieldSync] keeps it in step with [value].
 *
 * @param frame draws what is around the text. It gets whether there is none, what empties the field, and the text.
 */
@Composable
private fun TransformingField(
    label: String?,
    value: String,
    onValueChange: (String) -> Unit,
    transformInput: (old: String, new: String) -> String,
    enabled: Boolean,
    singleLine: Boolean,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    frame: @Composable (isEmpty: Boolean, clear: () -> Unit, input: @Composable () -> Unit) -> Unit,
) {
    val colors = AppTheme.colors
    val field = remember { TextFieldState(value) }
    val sync = remember { FieldSync(value) }
    val transform by rememberUpdatedState(transformInput)
    val report by rememberUpdatedState(onValueChange)
    val owners by rememberUpdatedState(value)
    val tell = { text: String -> if (sync.tell(text)) report(text) }
    LaunchedEffect(value) { if (sync.take(value)) field.setTextAndPlaceCursorAtEnd(value) }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collectLatest { text ->
            tell(text)
            delay(SETTLED_MILLIS)
            if (sync.settle(owners)) field.setTextAndPlaceCursorAtEnd(owners)
        }
    }
    val transformation = remember { transformation { old, new -> transform(old, new) } }
    val action = keyboardActions.forKey(keyboardOptions.imeAction)
    BasicTextField(
        state = field,
        modifier = Modifier.fillMaxWidth().named(label).staysInSight().goesWithKeyboard(),
        enabled = enabled,
        inputTransformation = transformation,
        textStyle = AppTheme.typography.body.copy(color = colors.label),
        keyboardOptions = keyboardOptions,
        onKeyboardAction = action?.let { run ->
            KeyboardActionHandler { performDefault ->
                // At once, so that the action goes by what is in the field now.
                tell(field.text.toString())
                run(
                    object : KeyboardActionScope {
                        override fun defaultKeyboardAction(imeAction: ImeAction) = performDefault()
                    },
                )
            }
        },
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.Default,
        cursorBrush = SolidColor(colors.accent),
        decorator = { input -> frame(field.text.isEmpty(), field::clearText, input) },
    )
}

/** Lets [transform] decide what an edit leads to; see [TextField]. */
internal fun transformation(transform: (old: String, new: String) -> String) = InputTransformation {
    val old = originalText.toString()
    val asked = asCharSequence().toString()
    // Moving the cursor or selecting text comes by here too, and is nobody's business.
    if (asked == old) return@InputTransformation
    val text = transform(old, asked)
    if (text == asked) return@InputTransformation
    if (text == old && asked.length >= old.length) {
        // Refused, as if the key had never been pressed.
        revertAllChanges()
        return@InputTransformation
    }
    // Separators come and go around the cursor, so its place is counted without them. When only a separator was deleted
    // it is there again, and the cursor in front of it, where deleting goes on.
    val cursor = if (selection.max == asked.length) {
        text.length
    } else {
        text.indexBehind(asked.take(selection.max).count(Char::isLetterOrDigit))
    }
    if (text == old) revertAllChanges() else replace(0, length, text)
    selection = TextRange(cursor)
}

/** The place right behind the first [count] digits and letters. */
private fun String.indexBehind(count: Int): Int {
    if (count == 0) return 0
    var left = count
    forEachIndexed { index, char -> if (char.isLetterOrDigit() && --left == 0) return index + 1 }
    return length
}

/** What to do for the keyboard's action key when it is [action]. */
private fun KeyboardActions.forKey(action: ImeAction): (KeyboardActionScope.() -> Unit)? = when (action) {
    ImeAction.Done -> onDone
    ImeAction.Go -> onGo
    ImeAction.Next -> onNext
    ImeAction.Previous -> onPrevious
    ImeAction.Search -> onSearch
    ImeAction.Send -> onSend
    else -> null
}

/**
 * Keeps a field that holds its own text in step with its owner, such as a view model.
 *
 * The owner is told every change and gives it back as the field's new value, only a moment later. More may have been
 * typed by then, which its older text must not undo. So this remembers what the owner was told, to tell such an echo
 * from a text the owner sets itself, as when the user taps a button that fills in the field.
 *
 * @param initial the text both begin with.
 */
internal class FieldSync(initial: String) {
    /** What the owner was told and has not given back yet. */
    private val told = ArrayDeque<String>()

    /** What the owner has, or will have once it has taken what it was told. */
    private var owners = initial

    /** The field holds [text] now. True when the owner has to be told. */
    fun tell(text: String): Boolean {
        if (text == owners) return false
        owners = text
        told.addLast(text)
        return true
    }

    /** The owner has [value] now. True when that is news, and the field has to take it over. */
    fun take(value: String): Boolean {
        val echo = told.indexOf(value)
        if (echo >= 0) {
            repeat(echo + 1) { told.removeFirst() }
            return false
        }
        return settle(value)
    }

    /**
     * Nothing was typed for a while, and the owner still has [value]. What it was told and has not given back by now,
     * it has not taken, or has changed again right away. True when the field has to take over [value].
     */
    fun settle(value: String): Boolean {
        told.clear()
        val isNews = value != owners
        owners = value
        return isNews
    }
}

/** Longer than an owner ever takes to answer. */
private const val SETTLED_MILLIS = 500L

/**
 * Puts the cursor into the field with [focus], and opens the keyboard. It belongs inside the sheet or dialog with that
 * field: Android ignores both until the window of the sheet is in front, so it waits for that.
 */
@Composable
fun FocusWhenOpen(focus: FocusRequester) {
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focus) {
        snapshotFlow { window.isWindowFocused }.first { it }
        focus.requestFocus()
        keyboard?.show()
    }
}

/**
 * A [TextField] for something secret. It shows dots, and a button at its right end shows the text instead. The keyboard
 * is told not to learn what is typed.
 *
 * @param onDone called for the action key of the keyboard, which shows [imeAction]. Without it the keyboard closes.
 */
@Composable
fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    error: String? = null,
    imeAction: ImeAction = ImeAction.Done,
    onDone: (() -> Unit)? = null,
) {
    var shown by remember { mutableStateOf(false) }
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        error = error,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false,
            imeAction = imeAction,
        ),
        // "Next" is not among them: without an action of its own it goes on to the next field.
        keyboardActions = onDone?.let { done -> KeyboardActions(onDone = { done() }, onGo = { done() }) }
            ?: KeyboardActions.Default,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = {
            FieldButton(
                icon = if (shown) AppIcons.EyeOff else AppIcons.Eye,
                contentDescription = stringResource(if (shown) R.string.password_hide else R.string.password_show),
                onClick = { shown = !shown },
            )
        },
    )
}

/**
 * An icon button that sits inside a [TextField], such as clear or a fill-in. Narrower than [IconButton] so
 * several fit side by side, but as tall as the field, so it stays easy to hit.
 */
@Composable
fun FieldButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FieldButton(contentDescription, onClick, modifier) {
        Icon(icon, contentDescription = null, tint = AppTheme.colors.accent, modifier = Modifier.size(22.dp))
    }
}

/** A [FieldButton] that shows any small [content] instead of an icon, such as an emoji or a word. */
@Composable
fun FieldButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .height(48.dp)
            .widthIn(min = 36.dp)
            .clip(RoundedCornerShape(Corners.Touch))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/**
 * A small "?" button that opens an explanation. Sits next to a label or a line of text.
 *
 * @param about what it explains, for screen readers.
 * @param quiet draws it like secondary text, for a list in which many rows have one.
 */
@Composable
fun HelpButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    about: String? = null,
    quiet: Boolean = false,
) {
    Box(
        modifier = modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Help,
            contentDescription = if (about == null) {
                stringResource(R.string.action_help)
            } else {
                stringResource(R.string.action_help_about, about)
            },
            tint = if (quiet) AppTheme.colors.secondaryLabel else AppTheme.colors.accent,
            modifier = Modifier.size(if (quiet) 18.dp else 20.dp),
        )
    }
}

/**
 * Compact search field with a magnifier icon and a clear button once there is text. Its keyboard has the signs that
 * addresses are made of, and corrects nothing.
 *
 * @param state holds the text, so that no key gets lost, however fast somebody types.
 * @param hasFrame false for one that lies in a [searchFrame] of its own, which can have another size.
 * @param onSearch called with the keyboard's search key.
 * @param trailing stands at the end of it, in place of the button that clears it.
 * @param iconTint for an icon that is still on its way from looking like something else.
 */
@Composable
fun SearchField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String = stringResource(R.string.search),
    hasFrame: Boolean = true,
    onSearch: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    iconTint: Color = AppTheme.colors.secondaryLabel,
) {
    val colors = AppTheme.colors
    val clearLabel = stringResource(R.string.search_clear)
    BasicTextField(
        state = state,
        modifier = modifier.fillMaxWidth().goesWithKeyboard(),
        textStyle = AppTheme.typography.body.copy(color = colors.label),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Search,
        ),
        onKeyboardAction = { performDefault -> onSearch?.invoke() ?: performDefault() },
        lineLimits = TextFieldLineLimits.SingleLine,
        cursorBrush = SolidColor(colors.accent),
        decorator = { innerTextField ->
            Row(
                modifier = (if (hasFrame) Modifier.searchFrame() else Modifier)
                    .heightIn(min = SearchFieldMinHeight)
                    .padding(horizontal = SearchFieldPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AppIcons.Search,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(SearchIconSize),
                )
                Spacer(Modifier.width(7.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (state.text.isEmpty()) {
                        val style = AppTheme.typography.body
                        Text(
                            text = placeholder,
                            style = style,
                            color = colors.secondaryLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            autoSize = sizesThatFit(style),
                        )
                    }
                    innerTextField()
                }
                trailing?.invoke()
                Unfolds(trailing == null && state.text.isNotEmpty(), sideways = true) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { state.clearText() }
                            .semantics { contentDescription = clearLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier.size(18.dp).background(colors.tertiaryLabel, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = null,
                                tint = colors.background,
                                modifier = Modifier.size(10.dp),
                            )
                        }
                    }
                }
            }
        },
    )
}

/** What a [SearchField] lies in. */
@Composable
internal fun Modifier.searchFrame(): Modifier =
    background(AppTheme.colors.card, CircleShape).border(1.dp, AppTheme.colors.outline, CircleShape)

private val SearchFieldMinHeight = 42.dp

/** Where the icon of a [SearchField] stands, and how large it is. */
internal val SearchFieldPadding = 13.dp
internal val SearchIconSize = 18.dp

/** How high a [SearchField] is, for a list that something floats over. */
@Composable
internal fun searchFieldHeight(): Dp {
    val line = AppTheme.typography.body.lineHeight
    return maxOf(SearchFieldMinHeight, with(LocalDensity.current) { line.toDp() })
}

@Preview
@Composable
private fun TextFieldsPreview() {
    AppTheme {
        var text by remember { mutableStateOf("192.168.1.0/24") }
        Column(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SearchField(remember { TextFieldState() })
            SearchField(remember { TextFieldState("router") })
            TextField(value = text, onValueChange = { text = it }, label = "Target")
            TextField(value = "", onValueChange = {}, label = "Host", placeholder = "example.com")
            TextField(value = "10.0.0.999", onValueChange = {}, label = "Address", error = "Not a valid IP address")
            PasswordField(value = "secret", onValueChange = {}, label = "Password")
        }
    }
}
