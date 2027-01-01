package com.danyt.meerkat.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The app's type scale.
 *
 * @property raw for what another device or program has printed, and for keys. It has a fixed width.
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

/** The type scale in the font of the device. */
fun appTypography(): AppTypography {
    fun style(size: Int, weight: FontWeight, lineHeight: Int) = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = size.sp,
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
