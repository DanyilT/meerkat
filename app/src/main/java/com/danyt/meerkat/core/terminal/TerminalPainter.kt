package com.danyt.meerkat.core.terminal

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withTranslation
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A run of selected text: from a cell on one line to a cell (included) on the same or a later line. */
internal data class TerminalSelection(val fromLine: Long, val fromColumn: Int, val toLine: Long, val toColumn: Int) {
    /** The same selection with its start before its end. */
    fun ordered(): TerminalSelection {
        val backwards = toLine < fromLine || (toLine == fromLine && toColumn < fromColumn)
        return if (backwards) TerminalSelection(toLine, toColumn, fromLine, fromColumn) else this
    }

    /** Whether the cell is selected. Call it on an [ordered] selection. */
    fun contains(line: Long, column: Int): Boolean =
        (line > fromLine || (line == fromLine && column >= fromColumn)) &&
            (line < toLine || (line == toLine && column <= toColumn))
}

/**
 * What looks different in a row, apart from its own style.
 *
 * @property hosts the columns of what can be tapped there.
 * @property found what a search has found.
 */
internal class RowMarks(
    val selection: TerminalSelection?,
    val hosts: List<IntRange>,
    val found: List<SearchMark>,
)

/**
 * Draws a terminal's lines on a canvas, one cell after another on a fixed grid.
 *
 * The plain Android canvas is used rather than Compose's text, because a screen full of text is drawn again on
 * every change and needs no layout: each character's place is known.
 *
 * @param textSize in pixels.
 */
internal class TerminalPainter(textSize: Float, private val palette: TerminalPalette, private val density: Float) {
    private val regular = paint(textSize, Typeface.NORMAL)
    private val bold = paint(textSize, Typeface.BOLD)
    private val shapes = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Width and height of a cell. */
    val cellWidth: Float = regular.measureText("M")
    val cellHeight: Float
    private val baseline: Float

    init {
        val metrics = regular.fontMetrics
        // Whole pixels, so that rows do not blur.
        cellHeight = ceil((metrics.descent - metrics.ascent) * LINE_SPACING)
        baseline = ((cellHeight - (metrics.descent - metrics.ascent)) / 2 - metrics.ascent).roundToInt().toFloat()
    }

    // Which characters are as wide as their cell, so that they can be drawn together in one go.
    private val fits = HashMap<Int, Boolean>()
    private val run = StringBuilder()

    private fun paint(size: Float, style: Int) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, style)
        textSize = size
    }

    /**
     * Draws [line] with its top at [y].
     *
     * @param number the line's number, to look it up in the selection.
     * @param cursor the cursor if it is on this line, and [focused] whether typing goes here.
     */
    fun draw(
        canvas: Canvas,
        line: TerminalLine,
        number: Long,
        y: Float,
        inverse: Boolean,
        marks: RowMarks,
        cursor: TerminalCursor?,
        focused: Boolean,
        columns: Int,
    ) {
        val selection = marks.selection
        val length = maxOf(line.lengthOn(columns), (cursor?.column ?: -1) + 1)
        val block = cursor != null && focused && cursor.shape == CursorShape.Block
        // What is on the canvas already.
        val base = if (inverse) palette.text else palette.background
        fun isSelected(column: Int) = selection != null && selection.contains(number, column)
        fun isHost(column: Int) = marks.hosts.any { column in it }
        // By column, as there can be many of them in one row.
        val foundAt = arrayOfNulls<SearchMark>(if (marks.found.isEmpty()) 0 else length)
        marks.found.forEach { mark ->
            for (at in mark.columns.first..minOf(mark.columns.last, foundAt.lastIndex)) foundAt[at] = mark
        }
        var column = 0
        while (column < length) {
            val style = line.style(column)
            val onCursor = block && column == cursor?.column
            val selected = isSelected(column)
            val host = isHost(column)
            val found = foundAt.getOrNull(column)
            val isShown = found?.isShown == true
            // The match that is looked at stands out like the cursor.
            val isStrong = onCursor || isShown
            val plain = backgroundOf(style, inverse)
            val background = if (isStrong) palette.cursor else plain
            // Everything up to the next change of looks is drawn at once.
            var end = column + 1
            while (end < length) {
                val rest = line.code(end) == TerminalLine.WIDE_REST
                val sameLook = line.style(end) == style && isSelected(end) == selected && isHost(end) == host &&
                    foundAt.getOrNull(end) === found && !onCursor && !(block && end == cursor?.column)
                if (!sameLook && !rest) break
                end++
            }
            val left = column * cellWidth
            val right = end * cellWidth
            if (background != base) fill(canvas, left, y, right, y + cellHeight, background)
            if (selected || found != null && !isShown) {
                fill(canvas, left, y, right, y + cellHeight, palette.selection)
            }
            if (!style.hidden) {
                val own = foregroundOf(style, plain, inverse)
                val color = when {
                    // Text in the color of what is behind it is not meant to be seen.
                    own == plain -> background
                    isStrong -> palette.onCursor
                    host -> palette.link(background)
                    else -> own
                }
                drawText(canvas, line, column, end, y, style, color, isUnderlined = style.underline || host)
            }
            column = end
        }
        if (selection != null && line.length < columns) selectRest(canvas, line, number, y, selection, columns, length)
        if (cursor != null && !block) drawCursor(canvas, cursor, y, focused)
    }

    // A selected line without text, or the empty end of one, still shows that it is part of the selection.
    private fun selectRest(
        canvas: Canvas,
        line: TerminalLine,
        number: Long,
        y: Float,
        selection: TerminalSelection,
        columns: Int,
        drawn: Int,
    ) {
        if (number !in selection.fromLine..selection.toLine) return
        val from = maxOf(drawn, line.length, if (number == selection.fromLine) selection.fromColumn else 0)
        val to = if (number == selection.toLine) selection.toColumn + 1 else columns
        if (to > from) fill(canvas, from * cellWidth, y, to * cellWidth, y + cellHeight, palette.selection)
    }

    private fun backgroundOf(style: CellStyle, inverse: Boolean): Int {
        // Both kinds of "inverse" together cancel each other out.
        return if (style.inverse != inverse) {
            palette.resolve(style.foreground, palette.text)
        } else {
            palette.resolve(style.background, palette.background)
        }
    }

    private fun foregroundOf(style: CellStyle, background: Int, inverse: Boolean): Int {
        val color = if (style.inverse != inverse) {
            palette.resolve(style.background, palette.background)
        } else {
            palette.resolve(style.foreground, palette.text)
        }
        val readable = palette.readable(color, background)
        return if (style.faint) ColorUtils.blendARGB(readable, background, FAINT) else readable
    }

    private fun drawText(
        canvas: Canvas,
        line: TerminalLine,
        from: Int,
        to: Int,
        y: Float,
        style: CellStyle,
        color: Int,
        isUnderlined: Boolean,
    ) {
        val paint = if (style.bold) bold else regular
        paint.color = color
        // Boxes are always drawn with the regular one.
        regular.color = color
        paint.textSkewX = if (style.italic) ITALIC_SLANT else 0f
        run.clear()
        var runStart = from
        for (column in from until to) {
            val code = line.code(column)
            if (code == TerminalLine.BLANK || code == ' '.code) {
                run.append(' ')
                continue
            }
            if (code != TerminalLine.WIDE_REST && line.marks(column) == null && fits(code)) {
                run.appendCodePoint(code)
                continue
            }
            flush(canvas, runStart, y, paint)
            runStart = column + 1
            when (code) {
                TerminalLine.WIDE_REST -> Unit
                in Blocks -> drawBlock(canvas, code, column, y, color)
                in Boxes -> drawBox(canvas, code, column, y)
                else -> drawAlone(canvas, line, column, y, paint)
            }
        }
        flush(canvas, runStart, y, paint)
        if (isUnderlined) rule(canvas, from, to, y + baseline + UNDERLINE_GAP * density, color)
        if (style.strike) rule(canvas, from, to, y + baseline * STRIKE_HEIGHT, color)
    }

    private fun flush(canvas: Canvas, column: Int, y: Float, paint: Paint) {
        if (run.isNotBlank()) canvas.drawText(run, 0, run.length, column * cellWidth, y + baseline, paint)
        run.clear()
    }

    /** Draws a character that is not as wide as its cell, usually from another font: centered, or squeezed in. */
    private fun drawAlone(canvas: Canvas, line: TerminalLine, column: Int, y: Float, paint: Paint) {
        val code = line.code(column)
        val space = cellWidth * if (line.isWide(column)) 2 else 1
        val text = buildString {
            appendCodePoint(code)
            line.marks(column)?.let(::append)
        }
        val width = paint.measureText(text)
        val x = column * cellWidth
        if (width > space) {
            canvas.withTranslation(x, 0f) {
                scale(space / width, 1f)
                drawText(text, 0f, y + baseline, paint)
            }
        } else {
            canvas.drawText(text, x + (space - width) / 2, y + baseline, paint)
        }
    }

    /**
     * Fills the part of a cell that a block element stands for. Bars, pictures, and QR codes are made of them, where
     * the soft edges of letters would leave a fine line between two cells.
     */
    private fun drawBlock(canvas: Canvas, code: Int, column: Int, y: Float, color: Int) {
        /** Fills from one place to another, as parts of the cell from its top left. */
        fun part(left: Float, top: Float, right: Float, bottom: Float) {
            val x = column * cellWidth
            fill(
                canvas = canvas,
                left = x + left * cellWidth,
                top = y + top * cellHeight,
                right = x + right * cellWidth,
                bottom = y + bottom * cellHeight,
                color = color,
            )
        }
        when (code) {
            0x2580 -> part(0f, 0f, 1f, HALF)
            // The lower one to eight eighths, and the left seven to one.
            in 0x2581..0x2588 -> part(0f, 1f - (code - 0x2580) / EIGHTHS, 1f, 1f)
            in 0x2589..0x258F -> part(0f, 0f, (0x2590 - code) / EIGHTHS, 1f)
            0x2590 -> part(HALF, 0f, 1f, 1f)
            // Three kinds of shade: dots in the font, and here a fourth, a half, and three fourths of the colour.
            in 0x2591..0x2593 -> {
                val x = column * cellWidth
                val shade = ColorUtils.setAlphaComponent(color, (code - 0x2590) * SHADE)
                fill(canvas, x, y, x + cellWidth, y + cellHeight, shade)
            }
            0x2594 -> part(0f, 0f, 1f, 1 / EIGHTHS)
            0x2595 -> part(1f - 1 / EIGHTHS, 0f, 1f, 1f)
            else -> {
                val quarters = Quadrants[code - 0x2596]
                if (quarters and UPPER_LEFT != 0) part(0f, 0f, HALF, HALF)
                if (quarters and UPPER_RIGHT != 0) part(HALF, 0f, 1f, HALF)
                if (quarters and LOWER_LEFT != 0) part(0f, HALF, HALF, 1f)
                if (quarters and LOWER_RIGHT != 0) part(HALF, HALF, 1f, 1f)
            }
        }
    }

    /**
     * Draws a piece of a line or a corner. Those are made to touch their neighbours on all sides, so they
     * are stretched to fill the cell to the pixel, or there would be gaps.
     */
    private fun drawBox(canvas: Canvas, code: Int, column: Int, y: Float) {
        val text = String(Character.toChars(code))
        val left = (column * cellWidth).roundToInt().toFloat()
        val right = ((column + 1) * cellWidth).roundToInt().toFloat()
        val metrics = regular.fontMetrics
        canvas.withTranslation(left, y.roundToInt().toFloat()) {
            scale((right - left) / regular.measureText(text), cellHeight / (metrics.descent - metrics.ascent))
            drawText(text, 0f, -metrics.ascent, regular)
        }
    }

    private fun fits(code: Int): Boolean = fits.getOrPut(code) {
        val text = String(Character.toChars(code))
        code !in Boxes && abs(regular.measureText(text) - cellWidth) < WIDTH_TOLERANCE &&
            abs(bold.measureText(text) - cellWidth) < WIDTH_TOLERANCE
    }

    private fun drawCursor(canvas: Canvas, cursor: TerminalCursor, y: Float, focused: Boolean) {
        val left = cursor.column * cellWidth
        val thickness = CURSOR_THICKNESS * density
        val bottom = y + cellHeight
        when {
            !focused -> {
                shapes.style = Paint.Style.STROKE
                shapes.strokeWidth = density
                shapes.color = palette.cursor
                val inset = density / 2
                canvas.drawRect(left + inset, y + inset, left + cellWidth - inset, bottom - inset, shapes)
            }
            cursor.shape == CursorShape.Bar -> fill(canvas, left, y, left + thickness, bottom, palette.cursor)
            else -> fill(canvas, left, bottom - thickness, left + cellWidth, bottom, palette.cursor)
        }
    }

    private fun rule(canvas: Canvas, from: Int, to: Int, y: Float, color: Int) =
        fill(canvas, from * cellWidth, y, to * cellWidth, y + density.coerceAtLeast(1f), color)

    private fun fill(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        shapes.style = Paint.Style.FILL
        shapes.color = color
        // Whole pixels, or thin gaps would show between neighbouring cells.
        canvas.drawRect(
            left.roundToInt().toFloat(),
            top.roundToInt().toFloat(),
            right.roundToInt().toFloat(),
            bottom.roundToInt().toFloat(),
            shapes,
        )
    }

    private companion object {
        const val LINE_SPACING = 1.04f

        /** Box drawing characters and block elements. */
        val Boxes = 0x2500..0x259F
        val Blocks = 0x2580..0x259F
        const val HALF = 0.5f
        const val EIGHTHS = 8f
        const val SHADE = 0x40
        const val UPPER_LEFT = 1
        const val UPPER_RIGHT = 2
        const val LOWER_LEFT = 4
        const val LOWER_RIGHT = 8

        /** Which quarters each character from U+2596 to U+259F is made of. */
        val Quadrants = intArrayOf(
            LOWER_LEFT,
            LOWER_RIGHT,
            UPPER_LEFT,
            UPPER_LEFT or LOWER_LEFT or LOWER_RIGHT,
            UPPER_LEFT or LOWER_RIGHT,
            UPPER_LEFT or UPPER_RIGHT or LOWER_LEFT,
            UPPER_LEFT or UPPER_RIGHT or LOWER_RIGHT,
            UPPER_RIGHT,
            UPPER_RIGHT or LOWER_LEFT,
            UPPER_RIGHT or LOWER_LEFT or LOWER_RIGHT,
        )
        const val ITALIC_SLANT = -0.2f
        const val FAINT = 0.4f
        const val WIDTH_TOLERANCE = 0.05f
        const val UNDERLINE_GAP = 1.5f
        const val STRIKE_HEIGHT = 0.68f
        const val CURSOR_THICKNESS = 2f
    }
}
