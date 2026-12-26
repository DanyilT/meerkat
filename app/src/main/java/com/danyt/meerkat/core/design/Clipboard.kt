package com.danyt.meerkat.core.design

import android.content.ClipData
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import com.danyt.meerkat.R
import kotlinx.coroutines.launch

/**
 * Returns a function that copies text to the clipboard, with a short vibration as feedback. Meant for long
 * presses on values. Android 13 and newer also show their own "copied" notice. Of a very long text only the end is
 * copied, and a message says so.
 *
 * @param sensitive marks the text as secret, such as a password, so Android 13 and newer hide it in the
 *   "copied" notice and keyboard suggestions.
 */
@Composable
fun rememberCopyText(sensitive: Boolean = false): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return { text ->
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        if (text.length > MAX_COPY_LENGTH) Toast.makeText(context, R.string.copy_shortened, Toast.LENGTH_LONG).show()
        val clip = ClipData.newPlainText("Meerkat", text.takeLast(MAX_COPY_LENGTH))
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        scope.launch { clipboard.setClipEntry(ClipEntry(clip)) }
    }
}

/**
 * The longest text that is copied. Android refuses about a megabyte, and counts whatever else is on its way to it. A
 * character takes two bytes.
 */
const val MAX_COPY_LENGTH = 200_000

/** ClipDescription.EXTRA_IS_SENSITIVE, written out so it also compiles against older platforms. */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
