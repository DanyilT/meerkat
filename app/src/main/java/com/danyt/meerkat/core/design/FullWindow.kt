package com.danyt.meerkat.core.design

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.danyt.meerkat.R
import java.util.UUID

/**
 * A window over the whole screen, for a sheet or a question. Its content keeps clear of the system bars by itself.
 *
 * It is what Compose's own Dialog is, but for one thing: whether an open keyboard stays with the screen below is
 * settled before this window is there. With a Dialog that can only be said afterwards, and the keyboard is gone for a
 * moment.
 *
 * @param onBack called for the back gesture, unless the content takes care of that.
 * @param leavesKeyboard whether an open keyboard stays open behind this window, for the field that it was opened for.
 *   Nothing can be typed in here then. This can change while the window is there.
 * @param isBare leaves out what Android does for a dialog, which fades in and darkens the screen behind it.
 */
@Composable
internal fun FullWindow(
    onBack: () -> Unit,
    leavesKeyboard: Boolean,
    isBare: Boolean = false,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val composition = rememberCompositionContext()
    val currentContent by rememberUpdatedState(content)
    val id = rememberSaveable { UUID.randomUUID().toString() }
    // Or the bar would come back for this window, and the screen below would move down.
    val hidesBar = HiddenStatusBar.isHidden
    val window = remember(view, density) {
        FullDialog(view, id, isBare).apply {
            update(onBack, leavesKeyboard, hidesBar)
            setContent(composition) { Box(Modifier.semantics { dialog() }) { currentContent() } }
        }
    }
    DisposableEffect(window) {
        window.show()
        onDispose {
            window.dismiss()
            window.disposeComposition()
        }
    }
    SideEffect { window.update(onBack, leavesKeyboard, hidesBar) }
}

/** @param below the view that the window belongs to. */
private class FullDialog(
    private val below: View,
    id: String,
    isBare: Boolean,
) : ComponentDialog(ContextThemeWrapper(below.context, R.style.ThemeOverlay_Meerkat_Window)) {
    private val root = WindowContent(context, checkNotNull(window))
    private var onBack: () -> Unit = {}
    private var hidesBar = false

    init {
        val window = root.window
        window.requestFeature(Window.FEATURE_NO_TITLE)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION") // For Android 10 and older.
        window.addFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
        )
        window.attributes = window.attributes.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsSides = 0
                fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (isBare) {
            window.setDimAmount(0f)
            window.setWindowAnimations(0)
        }
        root.setTag(androidx.compose.ui.R.id.compose_view_saveable_id_tag, "Dialog:$id")
        root.setViewTreeLifecycleOwner(below.findViewTreeLifecycleOwner())
        root.setViewTreeViewModelStoreOwner(below.findViewTreeViewModelStoreOwner())
        root.setViewTreeSavedStateRegistryOwner(below.findViewTreeSavedStateRegistryOwner())
        // For screen readers, which would say the name of the app otherwise. What it is about the content says.
        setTitle("")
        setContentView(root)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        // The content makes room for the keyboard. Before Android 12 it only hears of it when the window would, too.
        window.setSoftInputMode(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            },
        )
        setCanceledOnTouchOutside(false)
        onBackPressedDispatcher.addCallback(this) { onBack() }
    }

    fun setContent(parent: CompositionContext, content: @Composable () -> Unit) = root.setContent(parent, content)

    fun disposeComposition() = root.disposeComposition()

    fun update(onBack: () -> Unit, leavesKeyboard: Boolean, hidesBar: Boolean) {
        this.onBack = onBack
        if (hidesBar != this.hidesBar) root.window.setStatusBarHidden(hidesBar)
        this.hidesBar = hidesBar
        setFlag(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM, leavesKeyboard)
        // What nobody else is to see on the screen is not to be seen through this window either.
        val flags = (below.rootView.layoutParams as? WindowManager.LayoutParams)?.flags ?: 0
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        setFlag(secure, flags and secure != 0)
    }

    private fun setFlag(flag: Int, isOn: Boolean) = root.window.setFlags(if (isOn) flag else 0, flag)

    /** Only the composition takes the window away. Android would do that by itself when Escape is pressed. */
    override fun cancel() = Unit

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val closes = keyCode == KeyEvent.KEYCODE_ESCAPE && event.isTracking && !event.isCanceled
        if (closes) onBack()
        return closes || super.onKeyUp(keyCode, event)
    }
}

/** The one view in such a window. What is in it finds the window through its parent, as in a Dialog. */
@SuppressLint("ViewConstructor") // Never made from a layout file.
private class WindowContent(context: Context, override val window: Window) :
    AbstractComposeView(context), DialogWindowProvider {
    private var content: @Composable () -> Unit by mutableStateOf({})

    fun setContent(parent: CompositionContext, content: @Composable () -> Unit) {
        setParentCompositionContext(parent)
        this.content = content
        createComposition()
    }

    @Composable
    override fun Content() = content()
}
