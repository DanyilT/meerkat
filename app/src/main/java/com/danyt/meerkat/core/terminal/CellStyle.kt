package com.danyt.meerkat.core.terminal

/**
 * How one cell looks: its colours and attributes, packed into a Long so a line of cells is just two arrays.
 *
 * Colours are kept as the program named them (default, a palette number, or an exact colour) and turned into
 * real ones when drawn, so a theme change recolours everything on the screen.
 */
@JvmInline
value class CellStyle(val bits: Long) {
    /** The text colour, as one of the values made by [TerminalColor]. */
    val foreground: Int get() = (bits and COLOR_MASK).toInt()

    /** The colour behind the text, as one of the values made by [TerminalColor]. */
    val background: Int get() = (bits shr BACKGROUND_SHIFT and COLOR_MASK).toInt()

    val bold: Boolean get() = has(BOLD)
    val faint: Boolean get() = has(FAINT)
    val italic: Boolean get() = has(ITALIC)
    val underline: Boolean get() = has(UNDERLINE)
    val blink: Boolean get() = has(BLINK)
    val inverse: Boolean get() = has(INVERSE)
    val hidden: Boolean get() = has(HIDDEN)
    val strike: Boolean get() = has(STRIKE)

    /** This style with [flag] (one of the constants here) switched on or off. */
    internal fun with(flag: Long, on: Boolean) = CellStyle(if (on) bits or flag else bits and flag.inv())

    internal fun withForeground(color: Int) = CellStyle(bits and COLOR_MASK.inv() or color.toLong())

    internal fun withBackground(color: Int) =
        CellStyle(bits and (COLOR_MASK shl BACKGROUND_SHIFT).inv() or (color.toLong() shl BACKGROUND_SHIFT))

    /** What an erased cell keeps of the current style: the background colour only. */
    internal fun erased() = CellStyle(bits and (COLOR_MASK shl BACKGROUND_SHIFT))

    private fun has(flag: Long) = bits and flag != 0L

    companion object {
        /** Default colours, no attributes. */
        val Plain = CellStyle(0)

        private const val COLOR_MASK = 0x3FFFFFFL
        private const val BACKGROUND_SHIFT = 26
        internal const val BOLD = 1L shl 52
        internal const val FAINT = 1L shl 53
        internal const val ITALIC = 1L shl 54
        internal const val UNDERLINE = 1L shl 55
        internal const val BLINK = 1L shl 56
        internal const val INVERSE = 1L shl 57
        internal const val HIDDEN = 1L shl 58
        internal const val STRIKE = 1L shl 59
    }
}

/** Colours as a program names them: the default, one of 256 palette entries, or an exact RGB value. */
object TerminalColor {
    const val DEFAULT = 0
    private const val PALETTE = 0x1000000
    private const val EXACT = 0x2000000

    /** Entry [index] (0 to 255) of the palette. The first 16 are the named colours, such as red. */
    fun palette(index: Int): Int = PALETTE or (index and 0xFF)

    /** An exact colour. */
    fun exact(red: Int, green: Int, blue: Int): Int =
        EXACT or ((red and 0xFF) shl 16) or ((green and 0xFF) shl 8) or (blue and 0xFF)

    /** The palette entry [color] stands for, or null when it is not a palette colour. */
    fun paletteIndex(color: Int): Int? = if (color and PALETTE != 0) color and 0xFF else null

    /** The RGB value of an exact colour (0xRRGGBB), or null when [color] is not one. */
    fun exactRgb(color: Int): Int? = if (color and EXACT != 0) color and 0xFFFFFF else null
}
