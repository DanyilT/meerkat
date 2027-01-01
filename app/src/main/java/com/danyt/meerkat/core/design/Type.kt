package com.danyt.meerkat.core.design

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.settings.AppFont

/**
 * The app's type scale.
 *
 * @property raw for what another device or program has printed, and for keys. It has a fixed width, and is the same in
 *   every font.
 */
@Immutable
data class AppTypography(
    val largeTitle: TextStyle,
    val title: TextStyle,
    val headline: TextStyle,
    val body: TextStyle,
    val subhead: TextStyle,
    val caption: TextStyle,
    val raw: TextStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp),
)

/** The type scale in [font]. */
fun appTypography(font: AppFont = AppFont.System): AppTypography {
    fun style(size: Int, weight: FontWeight, lineHeight: Int) = TextStyle(
        fontFamily = font.family,
        fontSize = (size * font.scale).sp,
        fontWeight = weight,
        lineHeight = lineHeight.sp,
    )
    return AppTypography(
        largeTitle = style(34, FontWeight.Bold, lineHeight = 41),
        title = style(22, FontWeight.Normal, lineHeight = 28),
        headline = style(17, FontWeight.SemiBold, lineHeight = 22),
        body = style(17, FontWeight.Normal, lineHeight = 22),
        subhead = style(15, FontWeight.Normal, lineHeight = 20),
        caption = style(12, FontWeight.Normal, lineHeight = 16),
    )
}

/**
 * The sizes for a line in [style] that gets smaller where it does not fit, which is better than half of it. It never
 * gets smaller than [smallest]. With large text that is the size on the screen, or a narrow one would have no room.
 */
@Composable
internal fun sizesThatFit(style: TextStyle, smallest: Int = SMALLEST_TEXT, step: TextUnit = 0.5.sp): TextAutoSize {
    val density = LocalDensity.current
    return remember(style.fontSize, density, smallest, step) {
        val least = if (density.fontScale > 1) with(density) { smallest.dp.toSp() } else smallest.sp
        TextAutoSize.StepBased(minFontSize = least, maxFontSize = style.fontSize, stepSize = step)
    }
}

/**
 * For a name that may take two lines: it gets a little smaller than [usual] if one line is enough for it then. A long
 * word is broken anywhere, and its last letter would be alone in the second line.
 */
internal data class OneLineIfPossible(private val usual: TextUnit) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit =
        SIZES.map { usual * it }.firstOrNull { performLayout(constraints, text, it).lineCount == 1 } ?: usual

    private companion object {
        val SIZES = listOf(1f, 0.95f, 0.9f, 0.85f, 0.8f)
    }
}

private const val SMALLEST_TEXT = 12

private val AppFont.family: FontFamily
    get() = when (this) {
        AppFont.System -> FontFamily.Default
        AppFont.OpenDyslexic -> OpenDyslexic
        AppFont.Lexend -> Lexend
    }

/** Both are wider than the system's font: OpenDyslexic takes 1.7 times its room, and Lexend 1.1 times. */
private val AppFont.scale: Float
    get() = when (this) {
        AppFont.System -> 1f
        AppFont.OpenDyslexic -> 0.84f
        AppFont.Lexend -> 0.95f
    }

private val OpenDyslexic = FontFamily(
    Font(R.font.opendyslexic_regular),
    Font(R.font.opendyslexic_bold, FontWeight.Bold),
)

private val Lexend = FontFamily(
    Font(R.font.lexend_regular),
    Font(R.font.lexend_semibold, FontWeight.SemiBold),
    Font(R.font.lexend_bold, FontWeight.Bold),
)
