package io.github.hustlebot.ihauctionbot.core.image

import kotlin.math.abs

/**
 * A screenshot as pixels (ARGB, row by row).
 *
 * All positions in the recognition refer to the reference phone (a Motorola, 2712 × 1220, landscape).
 * If a screenshot has a different size, it is converted first with [toReference].
 */
class Image(val widthPx: Int, val heightPx: Int, val pixel: IntArray) {
    init {
        require(widthPx > 0 && heightPx > 0 && pixel.size == widthPx * heightPx) { "Image size does not match" }
    }

    fun argb(x: Int, y: Int): Int = pixel[y * widthPx + x]

    /** Color at a position; black outside the image. */
    fun colorValue(x: Int, y: Int): ColorRgb {
        if (x !in 0 until widthPx || y !in 0 until heightPx) return ColorRgb.BLACK
        val p = pixel[y * widthPx + x]
        return ColorRgb(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF)
    }

    /** Nov 11 (speed): red, green, blue as one number (0xRRGGBB, outside: 0 like black) – without a ColorRgb object. */
    fun rgb(x: Int, y: Int): Int {
        if (x !in 0 until widthPx || y !in 0 until heightPx) return 0
        return pixel[y * widthPx + x] and 0xFFFFFF
    }

    /** Nov 11 (speed): brightness like [ColorRgb.bright], without creating a ColorRgb object (outside: 0 like black). */
    fun bright(x: Int, y: Int): Int {
        if (x !in 0 until widthPx || y !in 0 until heightPx) return 0
        val p = pixel[y * widthPx + x]
        return ((p shr 16 and 0xFF) * 30 + (p shr 8 and 0xFF) * 59 + (p and 0xFF) * 11) / 100
    }

    /** The same image in reference size 2712 × 1220 (nearest neighbor – fast and good enough here). */
    fun toReference(): Image {
        if (widthPx == REF_WIDTH && heightPx == REF_HEIGHT) return this
        val newOne = IntArray(REF_WIDTH * REF_HEIGHT)
        for (y in 0 until REF_HEIGHT) {
            val qy = (y.toLong() * heightPx / REF_HEIGHT).toInt()
            for (x in 0 until REF_WIDTH) {
                val qx = (x.toLong() * widthPx / REF_WIDTH).toInt()
                newOne[y * REF_WIDTH + x] = pixel[qy * widthPx + qx]
            }
        }
        return Image(REF_WIDTH, REF_HEIGHT, newOne)
    }

    /**
     * Rotated by [degrees] (90, 180 or 270) clockwise. Nov 9: in case a screenshot
     * comes in portrait although the game runs in landscape.
     */
    fun rotated(degrees: Int): Image {
        val g = ((degrees % 360) + 360) % 360
        if (g == 0) return this
        val nb = if (g == 180) widthPx else heightPx
        val nh = if (g == 180) heightPx else widthPx
        val newOne = IntArray(nb * nh)
        for (y in 0 until heightPx) {
            for (x in 0 until widthPx) {
                val (nx, ny) = when (g) {
                    90 -> (heightPx - 1 - y) to x
                    180 -> (widthPx - 1 - x) to (heightPx - 1 - y)
                    else -> y to (widthPx - 1 - x) // 270
                }
                newOne[ny * nb + nx] = pixel[y * widthPx + x]
            }
        }
        return Image(nb, nh, newOne)
    }

    companion object {
        const val REF_WIDTH = 2712
        const val REF_HEIGHT = 1220
    }
}

/**
 * Nov 9: if a screenshot comes in portrait, it is rotated in both directions and the
 * direction in which the auction house is recognized is kept. The tap points then apply to the
 * landscape screen – exactly as Android expects the gestures.
 */
object Orientation {
    data class Outcome(val screen: io.github.hustlebot.ihauctionbot.core.Screen, val rotation: Int, val picture: Image)

    /** [lastOne]: last matching rotation (tried first). */
    fun recognize(raw: Image, lastOne: Int = 0, second: SecondReader? = null, note: (String) -> Unit = {}): Outcome {
        if (raw.widthPx >= raw.heightPx) return Outcome(Recognizer.recognize(raw, second, note), 0, raw)
        val order = if (lastOne == 90) listOf(90, 270) else listOf(270, 90)
        for (d in order) {
            val g = raw.rotated(d)
            val s = Recognizer.recognize(g, second, note)
            if (s.place != io.github.hustlebot.ihauctionbot.core.Place.UNKNOWN) return Outcome(s, d, g)
        }
        val g = raw.rotated(order.first())
        return Outcome(Recognizer.recognize(g), order.first(), g)
    }
}

/** A color (red, green, blue, 0–255 each). */
data class ColorRgb(val r: Int, val g: Int, val b: Int) {
    /** Brightness 0–255. */
    val bright: Int get() = (r * 30 + g * 59 + b * 11) / 100

    /** Is every primary color at most [tolerance] away from the other color? */
    fun near(o: ColorRgb, tolerance: Int = 30): Boolean =
        abs(r - o.r) <= tolerance && abs(g - o.g) <= tolerance && abs(b - o.b) <= tolerance

    override fun toString(): String = "($r,$g,$b)"

    companion object {
        val BLACK = ColorRgb(0, 0, 0)
    }
}
