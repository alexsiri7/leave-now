package net.interstellarai.leavenow.devicetest

import android.graphics.Color
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tan

/** The colours of `docs/design/`, wide enough for either theme and for TfL's own shades. */
enum class Ink(private val hues: List<ClosedFloatingPointRange<Float>>, private val from: Float) {
    /** The user's position. */
    BLUE(listOf(210f..240f), from = 0.7f),

    /** A bus stop. */
    RED(listOf(0f..15f, 345f..360f), from = 0.4f),

    /** The DLR. */
    TEAL(listOf(170f..195f), from = 0.35f),
    ;

    fun matches(pixel: Int): Boolean {
        val (hue, saturation, value) = FloatArray(3).also { Color.colorToHSV(pixel, it) }
        return hues.any { hue in it } && saturation > 0.6f && value > from
    }
}

/** What a line looks like, apart from where it goes. */
data class LineStyle(
    val colour: Int,
    /** The part of its length that is drawn, which is less than 1 for dots and dashes. */
    val coverage: Double,
    /** The length of a dot or dash. A solid line has the longest that is told apart. */
    val runDp: Double,
    val thicknessDp: Double,
) {
    fun looksDifferentFrom(other: LineStyle) = contrast(colour, other.colour) > 40 ||
        abs(coverage - other.coverage) > 0.15 ||
        ratio(runDp, other.runDp) > 1.4 ||
        ratio(thicknessDp, other.thicknessDp) > 1.3

    private fun ratio(a: Double, b: Double) = max(a, b) / min(a, b)
}

/** A screenshot, or the [area] of it that shows a map. [density] is in pixels per dp. */
class Picture(private val pixels: IntArray, private val width: Int, private val density: Float, val area: Rect) {
    fun within(area: Rect) = Picture(pixels, width, density, Rect(area).apply { check(intersect(this@Picture.area)) })

    /** A map of streets has something in most places, unlike a blank one with a marker or a label. */
    fun isStreetMap(): Boolean {
        val cells = 8
        val detailed = (0 until cells * cells).count { isDetailed(cell(it % cells, it / cells, cells)) }
        return detailed > cells * cells / 2
    }

    private fun cell(column: Int, row: Int, cells: Int) = Rect(
        area.left + area.width() * column / cells,
        area.top + area.height() * row / cells,
        area.left + area.width() * (column + 1) / cells,
        area.top + area.height() * (row + 1) / cells,
    )

    private fun isDetailed(cell: Rect): Boolean {
        val middle = pixel(cell.centerX(), cell.centerY())
        val all = pixelsOf(cell)
        return all.count { contrast(it, middle) > 10 } >= 0.03 * all.size
    }

    /** From 0 for black to 1 for white. */
    fun medianBrightness(): Double {
        val all = pixelsOf(area)
        return DoubleArray(all.size) { brightness(all[it]) }.median()
    }

    /** The part of the pixels that changed since [before], which is of the same area. */
    fun changeSince(before: Picture): Double {
        val old = before.pixelsOf(before.area)
        val new = pixelsOf(area)
        return new.indices.count { contrast(old[it], new[it]) > 40 } / new.size.toDouble()
    }

    /** The middle of the largest round spot in [ink], which a line's badge is not. */
    fun spot(ink: Ink): Point? = blobs(ink).filter { it.isRound() }.maxByOrNull { it.size }?.middle

    /** The bounds of the largest thing in [ink], of any shape. */
    fun blob(ink: Ink): Rect? = blobs(ink).maxByOrNull { it.size }?.takeIf { it.isVisible() }?.bounds

    private class Blob(val bounds: Rect, val size: Int) {
        val middle get() = Point(bounds.centerX(), bounds.centerY())
    }

    private fun Blob.isVisible() = min(bounds.width(), bounds.height()) >= 4 * density

    private fun Blob.isRound(): Boolean {
        val shape = bounds.width().toDouble() / bounds.height()
        val filled = size.toDouble() / (bounds.width() * bounds.height())
        val widthDp = bounds.width() / density
        return shape in 5 / 6.0..6 / 5.0 && filled > 0.6 && widthDp in 8f..40f
    }

    private fun blobs(ink: Ink): List<Blob> {
        val left = BooleanArray(area.width() * area.height()) {
            ink.matches(pixel(area.left + it % area.width(), area.top + it / area.width()))
        }
        return left.indices.mapNotNull { start -> if (left[start]) takeBlob(left, start) else null }
    }

    /** Takes everything connected to [start] out of [left]. */
    private fun takeBlob(left: BooleanArray, start: Int): Blob {
        val columns = area.width()
        val bounds = Rect(columns, area.height(), 0, 0)
        val pending = ArrayDeque(listOf(start))
        var size = 0
        left[start] = false
        while (pending.isNotEmpty()) {
            val at = pending.removeLast()
            val x = at % columns
            val y = at / columns
            size++
            bounds.set(min(bounds.left, x), min(bounds.top, y), max(bounds.right, x + 1), max(bounds.bottom, y + 1))
            val neighbours = listOfNotNull(
                (at - 1).takeIf { x > 0 },
                (at + 1).takeIf { x < columns - 1 },
                (at - columns).takeIf { y > 0 },
                (at + columns).takeIf { y < area.height() - 1 },
            )
            for (next in neighbours) {
                if (left[next]) {
                    left[next] = false
                    pending += next
                }
            }
        }
        bounds.offset(area.left, area.top)
        return Blob(bounds, size)
    }

    /**
     * How the straight line between two points is drawn, or null when there is none. Looks along its middle, away
     * from what marks its ends, for what stands out from both sides.
     */
    fun lineStyle(from: PointF, to: PointF): LineStyle? {
        val length = hypot(to.x - from.x, to.y - from.y)
        val alongX = (to.x - from.x) / length
        val alongY = (to.y - from.y) / length
        val reach = (3 * density).roundToInt()
        val beside = 12 * density
        val drawn = ((length * 0.2f).toInt() until (length * 0.8f).toInt()).map { step ->
            fun across(offset: Float) = pixelOrNull(
                (from.x + alongX * step - alongY * offset).roundToInt(),
                (from.y + alongY * step + alongX * offset).roundToInt(),
            )
            val sides = listOf(across(-beside) ?: return null, across(beside) ?: return null)
            (-reach..reach).mapNotNull { across(it.toFloat()) }.filter { pixel ->
                sides.all { contrast(pixel, it) > 40 }
            }.let { ink -> Slice(ink.maxByOrNull { pixel -> sides.minOf { contrast(pixel, it) } }, ink.size) }
        }
        val fifth = drawn.size / 5
        if (fifth == 0 || drawn.chunked(fifth).take(5).any { part -> part.count { it.ink != null } < 0.2 * fifth }) {
            return null
        }
        val inks = drawn.mapNotNull { it.ink }
        return LineStyle(
            colour = Color.rgb(
                inks.map { Color.red(it).toDouble() }.median().toInt(),
                inks.map { Color.green(it).toDouble() }.median().toInt(),
                inks.map { Color.blue(it).toDouble() }.median().toInt(),
            ),
            coverage = inks.size.toDouble() / drawn.size,
            runDp = min(runs(drawn).median() / density, 48.0),
            thicknessDp = drawn.filter { it.ink != null }.map { it.thickness.toDouble() }.median() / density,
        )
    }

    /**
     * Where the marked walk ends on a line of time: a bar across the picture that has one colour up to there and
     * another beyond it. Null when there is no such bar.
     */
    fun markedWalkEnd(): Int? {
        val roundEnd = (8 * density).roundToInt()
        val columns = area.left + roundEnd until area.right - roundEnd
        val ends = (area.top until area.bottom).mapNotNull { y ->
            val walk = pixel(columns.first, y)
            val beyond = pixel(columns.last, y)
            val end = columns.first { it == columns.last || contrast(pixel(it, y), walk) > 40 }
            val rest = end + (4 * density).roundToInt()..columns.last
            end.toDouble().takeIf {
                contrast(walk, beyond) > 40 && rest.all { x -> contrast(pixel(x, y), beyond) <= 40 }
            }
        }
        return ends.takeIf { it.size >= 2 * density }?.median()?.roundToInt()
    }

    /** One step along a line. */
    private class Slice(val ink: Int?, val thickness: Int)

    private fun runs(drawn: List<Slice>): List<Double> {
        val runs = mutableListOf<Double>()
        var run = 0
        for (slice in drawn) {
            if (slice.ink != null) {
                run++
            } else if (run > 0) {
                runs += run.toDouble()
                run = 0
            }
        }
        if (run > 0) runs += run.toDouble()
        return runs
    }

    private fun pixel(x: Int, y: Int) = pixels[y * width + x]

    private fun pixelOrNull(x: Int, y: Int) = if (area.contains(x, y)) pixel(x, y) else null

    private fun pixelsOf(area: Rect) = IntArray(area.width() * area.height()) {
        pixel(area.left + it % area.width(), area.top + it / area.width())
    }
}

private fun contrast(a: Int, b: Int) = maxOf(
    abs(Color.red(a) - Color.red(b)),
    abs(Color.green(a) - Color.green(b)),
    abs(Color.blue(a) - Color.blue(b)),
)

private fun brightness(pixel: Int) =
    (0.2126 * Color.red(pixel) + 0.7152 * Color.green(pixel) + 0.0722 * Color.blue(pixel)) / 255

private fun DoubleArray.median(): Double = sortedArray().let { (it[(size - 1) / 2] + it[size / 2]) / 2 }

private fun List<Double>.median() = toDoubleArray().median()

data class Position(val latitude: Double, val longitude: Double)

/**
 * Where places are on a map with north up, from one place that is seen on it and how far apart longitudes are.
 * Web Mercator, as street maps use.
 */
class Projection(private val place: Position, private val at: Point, private val pixelsPerDegree: Double) {
    fun toScreen(other: Position) = PointF(
        (at.x + (other.longitude - place.longitude) * pixelsPerDegree).toFloat(),
        (at.y - (mercator(other.latitude) - mercator(place.latitude)) * pixelsPerDegree).toFloat(),
    )

    private fun mercator(latitude: Double) = Math.toDegrees(ln(tan(PI / 4 + Math.toRadians(latitude) / 2)))
}
