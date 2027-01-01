package com.danyt.meerkat.core.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.danyt.meerkat.core.design.AppColors
import com.danyt.meerkat.core.design.AppTheme

/**
 * The colours a terminal is drawn in, as ARGB integers: the app's own background, text, and accent, and a set of
 * named colours that go with them in the light and the dark theme.
 */
internal class TerminalPalette(colors: AppColors) {
    val background = colors.background.toArgb()
    val text = colors.label.toArgb()
    val cursor = colors.accent.toArgb()
    val onCursor = colors.onAccent.toArgb()

    /** Drawn over the background of selected text. */
    val selection = ColorUtils.setAlphaComponent(cursor, SELECTION_ALPHA)

    private val named = if (colors.isDark) DarkNamed else LightNamed

    // The same few pairs come up again and again, so each is worked out once.
    private val readable = HashMap<Long, Int>()

    /** The colour [color] (made by [TerminalColor]) stands for, or [default]. */
    fun resolve(color: Int, default: Int): Int {
        TerminalColor.exactRgb(color)?.let { return OPAQUE or it }
        val index = TerminalColor.paletteIndex(color) ?: return default
        return when {
            index < named.size -> named[index]
            index < FIRST_GREY -> {
                // A cube of 6 x 6 x 6 colours.
                val cube = index - named.size
                OPAQUE or (step(cube / 36) shl 16) or (step(cube / 6 % 6) shl 8) or step(cube % 6)
            }
            else -> {
                val grey = 8 + (index - FIRST_GREY) * 10
                OPAQUE or (grey shl 16) or (grey shl 8) or grey
            }
        }
    }

    /**
     * [color] made light or dark enough to read on [background]. Programs pick colours for a black screen, and
     * their yellow or white would vanish on a light one. Equal colours are left alone: that is text meant to be
     * hidden.
     */
    fun readable(color: Int, background: Int): Int {
        if (color == background) return color
        val key = color.toLong() shl 32 or (background.toLong() and 0xFFFFFFFFL)
        return readable.getOrPut(key) {
            if (readable.size > MAX_CACHED) readable.clear()
            val target = if (ColorUtils.calculateLuminance(background) < DARK_LIMIT) WHITE else BLACK
            var step = 0
            var result = color
            while (ColorUtils.calculateContrast(result, background) < MIN_CONTRAST && step < STEPS) {
                step++
                result = ColorUtils.blendARGB(color, target, step / STEPS.toFloat())
            }
            result
        }
    }

    /** The accent color for what can be tapped, as it can be read on [background]. */
    fun link(background: Int): Int =
        // It can be black or white like the text, and the text can be what the background is, in inverse video.
        readable(listOf(cursor, text, this.background).first { it != background }, background)

    private companion object {
        const val OPAQUE = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
        const val SELECTION_ALPHA = 0x59
        const val FIRST_GREY = 232
        const val MAX_CACHED = 512
        const val STEPS = 20

        /** The contrast the accessibility guidelines ask for in normal text. */
        const val MIN_CONTRAST = 4.5

        /** Below this brightness white stands out more than black. */
        const val DARK_LIMIT = 0.18

        fun step(value: Int) = if (value == 0) 0 else 55 + value * 40

        fun colors(vararg values: Long) = IntArray(values.size) { values[it].toInt() }

        // Black, red, green, yellow, blue, magenta, cyan, white, then the bright version of each. None is the exact
        // colour of the app's own text, or that text would count as hidden on a background of this colour.
        val DarkNamed = colors(
            0xFF2A2A30, 0xFFFF6369, 0xFF4CC38A, 0xFFE3B341, 0xFF6E9BFF, 0xFFC792EA, 0xFF4CC3D9, 0xFFC9C9D1,
            0xFF77777F, 0xFFFF9094, 0xFF7BDCAA, 0xFFF5D07A, 0xFF9DBBFF, 0xFFDDB8F7, 0xFF85DCEB, 0xFFFFFFFF,
        )
        val LightNamed = colors(
            0xFF1D1D22, 0xFFC4303A, 0xFF1B7F4B, 0xFF8A6100, 0xFF2F5FD0, 0xFF8E3FBF, 0xFF0F7487, 0xFFD3D3DA,
            0xFF5C5C66, 0xFFE5484D, 0xFF2FA36A, 0xFFB98300, 0xFF4A7CF0, 0xFFA75CE0, 0xFF1F9DB5, 0xFFFFFFFF,
        )
    }
}

/** The palette for the current theme and accent. */
@Composable
internal fun rememberTerminalPalette(): TerminalPalette {
    val colors = AppTheme.colors
    return remember(colors) { TerminalPalette(colors) }
}
