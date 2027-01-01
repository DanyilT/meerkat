package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.danyt.meerkat.core.design.AppTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** The layers of the drawn phone, from the outside in, then the back. */
enum class PhoneLayer { Front, Board, Battery, Back }

/** The parts of the phone that can be tapped. Some appear in more than one place, such as the speaker. */
enum class PhonePart {
    Screen, FrontCamera, Earpiece, Chip, Memory, Storage, Modem, Wireless, Sensors, Network, Nfc, Vibration,
    Speaker, Usb, SimTray, Battery, BackCameras,
}

/** A back lens on the camera module: where it sits (0 to 1 across and down the module). */
@Immutable
data class LensSpot(val x: Float, val y: Float)

/**
 * What the drawing shows, worked out by the screen so the drawing needs no resources.
 *
 * @property labels the text on each part that has one; a part of the board without a label is not drawn.
 * @property batteryLevel the battery's charge from 0 to 1, drawn as a fill; null when unknown.
 * @property lenses the back cameras, placed where the device says they are, or in a plain grid.
 * @property frontCameras where the front camera shows on the screen, as fractions of the screen: the screen's
 *   cutouts, or empty for the usual place at the top centre.
 *
 * Compared by value, so a refresh that changes nothing drawn does not redraw the phone.
 */
@Immutable
data class PhoneModel(
    val labels: Map<PhonePart, String>,
    val batteryLevel: Float?,
    val lenses: List<LensSpot>,
    val hasFrontCamera: Boolean,
    val frontCameras: List<Rect> = emptyList(),
    val flash: Boolean,
    val hasEarpiece: Boolean,
    val hasSpeaker: Boolean,
    val hasSimTray: Boolean,
    val hasUsb: Boolean,
    val hasVibration: Boolean,
    val hasNfc: Boolean,
    val description: String,
)

/**
 * The phone, drawn at [depth]: 0 is the front, 1 the board inside, 2 the battery, 3 the back. Between two whole
 * numbers the upper layer lifts away and fades while the one below comes through, so sliding the depth shows the
 * phone opening up. Tapping a part of the layer in view calls [onSelect] with it. The [selected] part is outlined and
 * filled in the accent colour.
 */
@Composable
fun PhoneVisual(
    depth: () -> Float,
    model: PhoneModel,
    selected: PhonePart?,
    aspect: Float,
    onSelect: (PhonePart) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = PhoneHeight,
) {
    val colors = AppTheme.colors
    val palette = PartColors(
        accent = colors.accent,
        accentFaint = colors.accent.copy(alpha = 0.18f),
        surface = colors.card,
        fill = colors.fill,
        outline = colors.outline,
        dark = colors.label.copy(alpha = 0.85f),
        label = colors.label,
        faint = colors.secondaryLabel,
        warning = colors.destructive.copy(alpha = 0.3f),
    )
    val measurer = rememberTextMeasurer()
    val ratio = aspect.coerceIn(MIN_ASPECT, MAX_ASPECT)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = model.description }
            .pointerInput(model, ratio) {
                detectTapGestures { tap ->
                    val body = bodyRect(size.width.toFloat(), size.height.toFloat(), ratio)
                    val layer = PhoneLayer.entries[depth().roundToInt().coerceIn(0, PhoneLayer.entries.lastIndex)]
                    // The smallest part under the finger wins, so a camera can be picked on top of the screen.
                    val hit = (regions(layer, model) + frameRegions(model))
                        .map { (part, fraction) -> part to fraction.within(body).inflate(TOUCH_SLOP) }
                        .filter { (_, area) -> area.contains(tap) }
                        .minByOrNull { (_, area) -> area.width * area.height }
                    hit?.let { (part, _) -> onSelect(part) }
                }
            }
            .drawWithCache {
                val body = bodyRect(size.width, size.height, ratio)
                val caption = TextStyle(color = palette.label, textAlign = TextAlign.Center)
                // A layer's labels are measured when the layer is first drawn, then kept for this size and model,
                // so opening the screen measures only the front's and a slide never measures twice.
                val measured = HashMap<PhoneLayer, List<Pair<Rect, TextLayoutResult>>>()
                fun texts(layer: PhoneLayer) = measured.getOrPut(layer) {
                    regions(layer, model).mapNotNull { (part, fraction) ->
                        val text = model.labels[part] ?: return@mapNotNull null
                        val area = if (part == PhonePart.BackCameras) {
                            captionBelow(fraction.within(body), body)
                        } else {
                            fraction.within(body)
                        }
                        fit(measurer, text, area, caption, density)?.let { area to it }
                    }
                }
                onDrawBehind {
                    drawBody(body, palette)
                    val at = depth().coerceIn(0f, PhoneLayer.entries.lastIndex.toFloat())
                    // Lower layers first, so the upper one is drawn over the one coming through.
                    PhoneLayer.entries.reversed().forEach { layer ->
                        val distance = at - layer.ordinal
                        val alpha = (1f - abs(distance)).coerceIn(0f, 1f)
                        if (alpha <= 0f) return@forEach
                        // A layer above the one in view (distance > 0) lifts towards the viewer as it fades; the
                        // one below grows into place.
                        val lift = distance.coerceAtLeast(0f)
                        val scale = 1f + lift * LIFT_SCALE - (-distance).coerceAtLeast(0f) * SINK_SCALE
                        withTransform({
                            translate(top = -lift * body.height * LIFT_SHIFT)
                            scale(scale, scale, body.center)
                        }) {
                            withAlpha(alpha, body) {
                                drawLayer(layer, body, model, selected, palette, texts(layer))
                            }
                        }
                    }
                    drawFrame(body, model, selected, palette)
                }
            },
    ) {}
}

/**
 * The parts of the phone that can be picked, each of them once, from the front to the back. With each comes the layer
 * on which it is best seen, or null for the parts of the frame, as those are on every layer.
 */
internal fun partsOf(model: PhoneModel): Map<PhonePart, PhoneLayer?> = buildMap {
    PhoneLayer.entries.forEach { layer ->
        regions(layer, model).forEach { (part, _) ->
            // On the front there is only the hole for the sensors.
            val isBetterLater = part == PhonePart.Sensors && layer == PhoneLayer.Front
            if (part !in this && !isBetterLater) put(part, layer)
        }
    }
    frameRegions(model).forEach { (part, _) -> if (part !in this) put(part, null) }
}

/** How far down the drawing the middle of [part] is, from 0 to 1. Null when it cannot be seen on [layer]. */
internal fun placeOf(part: PhonePart, layer: PhoneLayer, model: PhoneModel): Float? {
    val (_, area) = (regions(layer, model) + frameRegions(model)).firstOrNull { it.first == part } ?: return null
    return (1f - BODY_HEIGHT) / 2 + area.center.y * BODY_HEIGHT
}

/** How high the drawing is. */
internal val PhoneHeight = 380.dp

/** Where each part of [layer] sits, as fractions of the body. A part may appear more than once. */
private fun regions(layer: PhoneLayer, model: PhoneModel): List<Pair<PhonePart, Rect>> = when (layer) {
    PhoneLayer.Front -> buildList {
        add(PhonePart.Screen to ScreenArea)
        if (model.hasFrontCamera) {
            if (model.frontCameras.isEmpty()) {
                add(PhonePart.FrontCamera to Rect(0.465f, 0.04f, 0.535f, 0.073f))
            } else {
                model.frontCameras.forEach { add(PhonePart.FrontCamera to it.within(ScreenArea)) }
            }
        }
        if (model.hasEarpiece) add(PhonePart.Earpiece to Rect(0.38f, 0.01f, 0.62f, 0.021f))
        // The light and proximity sensors usually sit by the earpiece.
        add(PhonePart.Sensors to Rect(0.66f, 0.008f, 0.7f, 0.024f))
    }
    PhoneLayer.Board -> listOfNotNull(
        PhonePart.Wireless to Rect(0.08f, 0.025f, 0.6f, 0.1f),
        PhonePart.Modem to Rect(0.63f, 0.025f, 0.93f, 0.14f),
        PhonePart.Chip to Rect(0.1f, 0.13f, 0.58f, 0.31f),
        PhonePart.Memory to Rect(0.63f, 0.17f, 0.93f, 0.31f),
        PhonePart.Storage to Rect(0.1f, 0.34f, 0.58f, 0.45f),
        PhonePart.Sensors to Rect(0.63f, 0.34f, 0.93f, 0.45f),
        // Between the board and the bottom parts: the network interfaces, and the NFC coil below them (without
        // NFC, the interfaces sit in the middle of the gap).
        PhonePart.Network to if (model.hasNfc) Rect(0.1f, 0.5f, 0.9f, 0.6f) else Rect(0.1f, 0.6f, 0.9f, 0.7f),
        (PhonePart.Nfc to Rect(0.22f, 0.63f, 0.78f, 0.81f)).takeIf { model.hasNfc },
        (PhonePart.Vibration to Rect(0.1f, 0.84f, 0.42f, 0.95f)).takeIf { model.hasVibration },
        (PhonePart.Speaker to Rect(0.58f, 0.84f, 0.9f, 0.95f)).takeIf { model.hasSpeaker },
    ).filter { (part, _) -> part in model.labels }
    PhoneLayer.Battery -> listOf(PhonePart.Battery to Rect(0.07f, 0.04f, 0.93f, 0.96f))
    PhoneLayer.Back -> if (model.lenses.isEmpty()) {
        emptyList()
    } else {
        // Square for three or more lenses, half as tall for one row.
        val height = if (model.lenses.size > 2) 0.2f else 0.12f
        listOf(PhonePart.BackCameras to Rect(0.08f, 0.04f, 0.5f, 0.04f + height))
    }
}

/** The screen, as fractions of the body. */
private val ScreenArea = Rect(0.05f, 0.025f, 0.95f, 0.975f)

/** Parts on the frame, the same on every layer. */
private fun frameRegions(model: PhoneModel): List<Pair<PhonePart, Rect>> = listOfNotNull(
    (PhonePart.Usb to Rect(0.41f, 0.985f, 0.59f, 1.006f)).takeIf { model.hasUsb },
    (PhonePart.Speaker to Rect(0.66f, 0.988f, 0.86f, 1.004f)).takeIf { model.hasSpeaker },
    (PhonePart.SimTray to Rect(-0.014f, 0.2f, 0.008f, 0.3f)).takeIf { model.hasSimTray },
)

private fun DrawScope.drawBody(body: Rect, colors: PartColors) {
    val corner = CornerRadius(body.width * 0.16f)
    drawRoundRect(colors.surface, body.topLeft, body.size, corner)
    drawRoundRect(colors.outline, body.topLeft, body.size, corner, style = Stroke(2.dp.toPx()))
}

/** The frame: the buttons (drawn for the look only; Android does not say where they are), ports, and the slot. */
private fun DrawScope.drawFrame(body: Rect, model: PhoneModel, selected: PhonePart?, colors: PartColors) {
    val width = 3.dp.toPx()
    val corner = CornerRadius(width / 2)
    drawRoundRect(
        color = colors.outline,
        topLeft = Offset(body.right - 1f, body.top + body.height * 0.24f),
        size = Size(width, body.height * 0.07f),
        cornerRadius = corner,
    )
    drawRoundRect(
        color = colors.outline,
        topLeft = Offset(body.right - 1f, body.top + body.height * 0.34f),
        size = Size(width, body.height * 0.12f),
        cornerRadius = corner,
    )
    frameRegions(model).forEach { (part, fraction) ->
        val area = fraction.within(body)
        val tint = if (part == selected) colors.accent else colors.faint
        if (part == PhonePart.Speaker) {
            repeat(SPEAKER_HOLES) { hole ->
                val x = area.left + area.width * (hole + 0.5f) / SPEAKER_HOLES
                drawCircle(tint, area.height * 0.45f, Offset(x, area.center.y))
            }
        } else {
            drawRoundRect(tint, area.topLeft, area.size, CornerRadius(area.minDimension / 2))
        }
    }
}

private fun DrawScope.drawLayer(
    layer: PhoneLayer,
    body: Rect,
    model: PhoneModel,
    selected: PhonePart?,
    colors: PartColors,
    texts: List<Pair<Rect, TextLayoutResult>>,
) {
    when (layer) {
        PhoneLayer.Front -> drawFront(body, model, selected, colors)
        PhoneLayer.Board -> drawBoard(body, model, selected, colors)
        PhoneLayer.Battery -> drawBatteryLayer(body, model, selected, colors)
        PhoneLayer.Back -> drawBack(body, model, selected, colors)
    }
    texts.forEach { (area, text) ->
        drawText(text, topLeft = Offset(area.center.x - text.size.width / 2f, area.center.y - text.size.height / 2f))
    }
}

private fun DrawScope.drawFront(body: Rect, model: PhoneModel, selected: PhonePart?, colors: PartColors) {
    regions(PhoneLayer.Front, model).forEach { (part, fraction) ->
        val area = fraction.within(body)
        val tint = if (part == selected) colors.accent else colors.dark
        when (part) {
            PhonePart.Screen -> box(area, part == selected, colors, CornerRadius(body.width * 0.11f))
            // A punch hole is round, a pair of lenses a pill, a notch a wider pill at the edge.
            PhonePart.FrontCamera -> drawRoundRect(tint, area.topLeft, area.size, CornerRadius(area.minDimension / 2))
            PhonePart.Earpiece -> drawRoundRect(
                color = if (part == selected) colors.accent else colors.faint,
                topLeft = area.topLeft,
                size = area.size,
                cornerRadius = CornerRadius(area.height / 2),
            )
            else -> drawCircle(
                color = if (part == selected) colors.accent else colors.outline,
                radius = area.minDimension / 2,
                center = area.center,
            )
        }
    }
}

private fun DrawScope.drawBoard(body: Rect, model: PhoneModel, selected: PhonePart?, colors: PartColors) {
    // The main board at the top, under the chip and its neighbours.
    val board = Rect(
        body.left + body.width * 0.05f,
        body.top + body.height * 0.015f,
        body.right - body.width * 0.05f,
        body.top + body.height * 0.47f,
    )
    drawRoundRect(colors.fill.copy(alpha = 0.5f), board.topLeft, board.size, CornerRadius(12.dp.toPx()))
    regions(PhoneLayer.Board, model).forEach { (part, fraction) ->
        val area = fraction.within(body)
        val chosen = part == selected
        if (part == PhonePart.Nfc) {
            // The NFC coil: a few rings.
            repeat(COIL_RINGS) { ring ->
                val inset = ring * 5.dp.toPx()
                drawRoundRect(
                    color = if (chosen) colors.accent else colors.faint,
                    topLeft = Offset(area.left + inset, area.top + inset),
                    size = Size(area.width - 2 * inset, area.height - 2 * inset),
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(if (chosen) 2.dp.toPx() else 1.5.dp.toPx()),
                )
            }
        } else {
            box(area, chosen, colors, CornerRadius(8.dp.toPx()))
        }
    }
}

private fun DrawScope.drawBatteryLayer(body: Rect, model: PhoneModel, selected: PhonePart?, colors: PartColors) {
    regions(PhoneLayer.Battery, model).forEach { (part, fraction) ->
        val area = fraction.within(body)
        val chosen = part == selected
        val corner = CornerRadius(16.dp.toPx())
        drawRoundRect(colors.fill, area.topLeft, area.size, corner)
        // The charge fills the battery from the bottom.
        model.batteryLevel?.let { level ->
            val fill = area.height * level.coerceIn(0f, 1f)
            val tint = if (level < LOW_BATTERY) colors.warning else colors.accentFaint
            drawRoundRect(tint, Offset(area.left, area.bottom - fill), Size(area.width, fill), corner)
        }
        drawRoundRect(
            color = if (chosen) colors.accent else colors.outline,
            topLeft = area.topLeft,
            size = area.size,
            cornerRadius = corner,
            style = Stroke(if (chosen) 2.5.dp.toPx() else 1.dp.toPx()),
        )
    }
}

private fun DrawScope.drawBack(body: Rect, model: PhoneModel, selected: PhonePart?, colors: PartColors) {
    regions(PhoneLayer.Back, model).forEach { (part, fraction) ->
        val module = fraction.within(body)
        box(module, part == selected, colors, CornerRadius(module.width * 0.22f))
        val radius = module.width * if (model.lenses.size > 1) 0.14f else 0.2f
        val inner = module.deflate(radius + 3.dp.toPx())
        model.lenses.forEach { lens ->
            val center = Offset(inner.left + inner.width * lens.x, inner.top + inner.height * lens.y)
            drawCircle(colors.dark, radius, center)
            drawCircle(colors.outline, radius * 0.55f, center, style = Stroke(1.5.dp.toPx()))
        }
        if (model.flash) {
            val spot = Offset(module.right - module.width * 0.1f, module.bottom - module.width * 0.1f)
            drawCircle(FlashColor, module.width * 0.05f, spot)
        }
    }
}

/** A part drawn as a soft box, outlined and filled in the accent colour when chosen. */
private fun DrawScope.box(area: Rect, chosen: Boolean, colors: PartColors, corner: CornerRadius) {
    drawRoundRect(if (chosen) colors.accentFaint else colors.fill, area.topLeft, area.size, corner)
    drawRoundRect(
        color = if (chosen) colors.accent else colors.outline,
        topLeft = area.topLeft,
        size = area.size,
        cornerRadius = corner,
        style = Stroke(if (chosen) 2.5.dp.toPx() else 1.dp.toPx()),
    )
}

/** Draws [block] at [alpha] as one layer, so overlapping parts fade together. */
private fun DrawScope.withAlpha(alpha: Float, bounds: Rect, block: DrawScope.() -> Unit) {
    if (alpha >= 1f) {
        block()
        return
    }
    drawIntoCanvas { canvas ->
        canvas.saveLayer(bounds.inflate(bounds.width), Paint().apply { this.alpha = alpha })
        block()
        canvas.restore()
    }
}

/**
 * Lays out [text] to fit [area]: the type shrinks until every word fits on its line and all lines fit. Null when
 * even the smallest size does not fit.
 */
private fun fit(measurer: TextMeasurer, text: String, area: Rect, style: TextStyle, density: Float): TextLayoutResult? {
    val padding = 3 * density
    val maxWidth = (area.width - padding * 2).toInt()
    val maxHeight = area.height - padding * 2
    if (maxWidth <= 0 || maxHeight <= 0) return null
    val words = text.split(' ', '\n').filter { it.isNotEmpty() }
    // Some devices do not say what a part is called.
    if (words.isEmpty()) return null
    LABEL_SIZES.forEach { size ->
        val sized = style.copy(fontSize = size.sp)
        if (words.maxOf { measurer.measure(it, sized).size.width } > maxWidth) return@forEach
        val layout = measurer.measure(text, sized, constraints = Constraints(maxWidth = maxWidth), maxLines = 3)
        if (layout.size.height <= maxHeight && !layout.hasVisualOverflow) return layout
    }
    return null
}

/** The space under the camera module, for its caption. */
private fun captionBelow(module: Rect, body: Rect): Rect =
    Rect(body.left, module.bottom + 4f, body.right, module.bottom + module.height * 0.9f + 24f)

/** The phone's body, centred in the canvas, as tall as fits and as wide as [ratio] makes it. */
private fun bodyRect(width: Float, height: Float, ratio: Float): Rect {
    val bodyHeight = height * BODY_HEIGHT
    val bodyWidth = (bodyHeight / ratio).coerceAtMost(width * 0.9f)
    return Rect(Offset((width - bodyWidth) / 2, (height - bodyHeight) / 2), Size(bodyWidth, bodyHeight))
}

/** A rectangle given as fractions of the phone body, placed on the actual [body]. */
private fun Rect.within(body: Rect): Rect = Rect(
    body.left + left * body.width,
    body.top + top * body.height,
    body.left + right * body.width,
    body.top + bottom * body.height,
)

/** The colours the drawing uses, taken from the theme. */
private class PartColors(
    val accent: Color,
    val accentFaint: Color,
    val surface: Color,
    val fill: Color,
    val outline: Color,
    val dark: Color,
    val label: Color,
    val faint: Color,
    val warning: Color,
)

/** A camera flash's warm white-yellow, the same in both themes. */
private val FlashColor = Color(0xFFF2D27A)

/** Type sizes for the part labels, largest first. */
private val LABEL_SIZES = listOf(12, 11, 10, 9, 8)

/** How much of the drawing's height the phone takes. */
private const val BODY_HEIGHT = 0.94f

private const val MIN_ASPECT = 1.8f
private const val MAX_ASPECT = 2.4f
private const val LOW_BATTERY = 0.2f
private const val LIFT_SCALE = 0.08f
private const val LIFT_SHIFT = 0.06f
private const val SINK_SCALE = 0.04f
private const val TOUCH_SLOP = 6f
private const val SPEAKER_HOLES = 5
private const val COIL_RINGS = 3
