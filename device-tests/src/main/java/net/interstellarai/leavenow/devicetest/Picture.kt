package net.interstellarai.leavenow.devicetest

import android.graphics.Color
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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

    /** Whether something on it, of any shape, is in the red that marks a bus stop. */
    fun showsStop(): Boolean = redThings().any { min(it.width(), it.height()) >= 4 * density }

    /** How large each is, and where on this area. */
    private fun redThings(): List<Rect> {
        val left = BooleanArray(area.width() * area.height()) {
            isRed(pixel(area.left + it % area.width(), area.top + it / area.width()))
        }
        return left.indices.mapNotNull { start -> if (left[start]) takeConnected(left, start) else null }
    }

    /** Wide enough for either theme and for TfL's own shades. */
    private fun isRed(pixel: Int): Boolean {
        val (hue, saturation, value) = FloatArray(3).also { Color.colorToHSV(pixel, it) }
        return (hue <= 15 || hue >= 345) && saturation > 0.6f && value > 0.4f
    }

    /** Takes everything connected to [start] out of [left], and returns its bounds. */
    private fun takeConnected(left: BooleanArray, start: Int): Rect {
        val columns = area.width()
        val bounds = Rect(columns, area.height(), 0, 0)
        val pending = ArrayDeque(listOf(start))
        left[start] = false
        while (pending.isNotEmpty()) {
            val at = pending.removeLast()
            val x = at % columns
            val y = at / columns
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
        return bounds
    }

    private fun pixel(x: Int, y: Int) = pixels[y * width + x]

    private fun pixelsOf(area: Rect) = IntArray(area.width() * area.height()) {
        pixel(area.left + it % area.width(), area.top + it / area.width())
    }
}

private fun contrast(a: Int, b: Int) = maxOf(
    abs(Color.red(a) - Color.red(b)),
    abs(Color.green(a) - Color.green(b)),
    abs(Color.blue(a) - Color.blue(b)),
)
