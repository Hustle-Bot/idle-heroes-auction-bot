package io.github.hustlebot.ihauctionbot.core.image

/** A rectangle in the image (right/bottom edge not included). */
data class Rectangle(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
    val widthPx: Int get() = x1 - x0
    val heightPx: Int get() = y1 - y0
}

/**
 * The fonts of the numbers in the game. Each has its own fill color – that is how the bot separates
 * the digits from the background.
 */
enum class Font {
    /** White with a black outline: prices in the list, "Bidding Items: 49". */
    WHITE,

    /** White on a dark bar: SG balance at the top right (a slightly different font than the prices). */
    SG,

    /** Light beige with a brown outline: "Current Bid: 18" in the Bid window. */
    BRIGHT,

    /** Green with a black outline: remaining time "01:35:30". */
    GREEN,

    /** Dark red: hero stats (attack, HP, speed) in the list. */
    RED,

    /** Brown: "Starry Gems spent: 18" in the confirm window. */
    BROWN,

    /**
     * Nov 23 (review round 3): thin brown digits on the white input fields – the bid field in the Bid window ("54" next to
     * "Current Bid: 53") and the price fields of the filter window (same font and size, ~25 px high).
     */
    FIELD,
    ;

    /** Does this pixel belong to the fill of a digit? */
    fun belongs(f: ColorRgb): Boolean = belongs(f.r, f.g, f.b)

    /** Nov 11 (speed): the same directly from the primary colors, without creating a ColorRgb object for every pixel. */
    fun belongs(r: Int, g: Int, b: Int): Boolean = when (this) {
        WHITE, SG -> r > 205 && g > 205 && b > 212 && maxOf(r, g, b) - minOf(r, g, b) < 35
        BRIGHT -> (r * 30 + g * 59 + b * 11) / 100 > 205 && r >= b
        GREEN -> g > 165 && g - r > 40 && g - b > 70
        RED -> r in 100..215 && g < 110 && b < 110 && r - g > 50
        BROWN -> (r * 30 + g * 59 + b * 11) / 100 < 125 && r > g && r - b > 40
        // Fill ~(140, 100, 72) with soft edges on pure white; the white of the field (≥ 240) never counts.
        FIELD -> (r * 30 + g * 59 + b * 11) / 100 < 200 && r > g && r - b > 25
    }
}

/** A connected blob (one digit or a punctuation mark). */
class Glyph(val x0: Int, val y0: Int, val x1: Int, val y1: Int, private val points: IntArray) {
    val widthPx: Int get() = x1 - x0 + 1
    val heightPx: Int get() = y1 - y0 + 1
    val count: Int get() = points.size / 2

    /** Feature for comparing: fill level in a 10 × 14 grid. */
    fun feature(): FloatArray {
        val counter = IntArray(GRID_W * GRID_H)
        var i = 0
        while (i < points.size) {
            val gx = ((points[i] - x0) * GRID_W / widthPx).coerceIn(0, GRID_W - 1)
            val gy = ((points[i + 1] - y0) * GRID_H / heightPx).coerceIn(0, GRID_H - 1)
            counter[gy * GRID_W + gx]++
            i += 2
        }
        val cell = (widthPx.toFloat() / GRID_W) * (heightPx.toFloat() / GRID_H)
        return FloatArray(counter.size) { (counter[it] / cell).coerceIn(0f, 1f) }
    }

    val aspect: Float get() = widthPx.toFloat() / heightPx

    companion object {
        const val GRID_W = 10
        const val GRID_H = 14
    }
}

/** A learned digit (from real game screenshots). */
class Template(val sign: Char, val aspect: Float, stats: String) {
    val feature: FloatArray = FloatArray(stats.length) { (stats[it] - '0') / 9f }
}

/** Result of reading a number. */
data class ReadValue(val text: String, val worst: Float)

/**
 * Reads numbers from an image area: separate the fill color, find blobs, compare each blob with
 * the learned digits. If a digit is not recognized reliably, null is returned –
 * the bot never guesses.
 */
object DigitReader {
    /** From this distance on, a digit counts as not recognized. */
    const val THRESHOLD = 0.075f

    /**
     * Where the learned digits come from. Only replaceable for tests (Nov 11: cross-check – learn without the images
     * of an error report and check that its numbers are still never misread).
     */
    internal var templatesSource: (Font) -> List<Template> = { DigitTemplates.forFont(it) }

    /** All blobs of the font in the area, from left to right (small punctuation marks are already removed). */
    fun glyphs(picture: Image, area: Rectangle, font: Font, minHeight: Int = 14): List<Glyph> =
        decompose(picture, area, font, minHeight).glyphs

    /** A dropped blob (too small or too low for a digit): position and number of pixels. */
    class Leftover(val x0: Int, val x1: Int, val y0: Int, val y1: Int, val count: Int)

    /** The digit blobs and the dropped leftovers (without the piece cut off at the left edge). */
    class Decomposition(val glyphs: List<Glyph>, val leftovers: List<Leftover>)

    /**
     * Nov 11: "45" was read as "4" – the 5 had fallen apart into many small pieces (paler), which were each
     * dropped as "too small". Then a digit is missing and the number is WRONG instead of unreadable.
     * So: if dropped pieces lie next to or between the digits (at their height) that together make up at least
     * [LEFTOVERS_SHARE] of a digit, the number counts as not readable. The colons of the remaining time are much
     * smaller (measured on all real screenshots: at most ≈ 0.2 of a digit).
     */
    fun leftoversSuspicious(z: Decomposition): Boolean = leftoversShare(z) >= LEFTOVERS_SHARE

    /** Largest share (measured against one digit) that dropped pieces have in a gap next to the digits. */
    fun leftoversShare(z: Decomposition): Float {
        val gl = z.glyphs
        if (gl.isEmpty() || z.leftovers.isEmpty()) return 0f
        val digit = gl.map { it.count }.sorted()[gl.size / 2].toFloat()
        val widthPx = gl.maxOf { it.widthPx }
        val topY = gl.minOf { it.y0 }
        val bottom = gl.maxOf { it.y1 }
        // Gaps: left (one digit width), between every two digits, right (two digit widths)
        val bounds = ArrayList<IntArray>()
        bounds += intArrayOf(gl.first().x0 - widthPx, gl.first().x0 - 1)
        for (i in 0 until gl.size - 1) bounds += intArrayOf(gl[i].x1 + 1, gl[i + 1].x0 - 1)
        bounds += intArrayOf(gl.last().x1 + 1, gl.last().x1 + 2 * widthPx)
        var largestSoFar = 0f
        for (g in bounds) {
            var sum = 0
            for (r in z.leftovers) {
                val mx = (r.x0 + r.x1) / 2
                val my = (r.y0 + r.y1) / 2
                if (mx in g[0]..g[1] && my in topY..bottom) sum += r.count
            }
            if (sum / digit > largestSoFar) largestSoFar = sum / digit
        }
        return largestSoFar
    }

    /** From this share of a digit on, dropped pieces next to the digits count as a lost digit. */
    const val LEFTOVERS_SHARE = 0.35f

    fun decompose(picture: Image, area: Rectangle, font: Font, minHeight: Int = 14): Decomposition {
        val x0 = area.x0.coerceIn(0, picture.widthPx)
        val x1 = area.x1.coerceIn(0, picture.widthPx)
        val y0 = area.y0.coerceIn(0, picture.heightPx)
        val y1 = area.y1.coerceIn(0, picture.heightPx)
        val b = x1 - x0
        val h = y1 - y0
        if (b <= 0 || h <= 0) return Decomposition(emptyList(), emptyList())
        val mask = BooleanArray(b * h)
        val imagePixel = picture.pixel
        for (y in 0 until h) {
            val base = (y0 + y) * picture.widthPx + x0
            for (x in 0 until b) {
                val p = imagePixel[base + x]
                mask[y * b + x] = font.belongs(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF)
            }
        }
        val visited = BooleanArray(b * h)
        val allEntries = ArrayList<Glyph>()
        val leftovers = ArrayList<Leftover>()
        val stack = IntArray(b * h)
        // Nov 11 (speed): collect the points of a blob in a fixed buffer (before: a list of individually
        // boxed numbers – a lot of memory work for nothing).
        var buffer = IntArray(512)
        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            var topY = 0
            stack[topY++] = start
            visited[start] = true
            var n = 0
            var minX = Int.MAX_VALUE
            var maxX = -1
            var minY = Int.MAX_VALUE
            var maxY = -1
            while (topY > 0) {
                val p = stack[--topY]
                val px = p % b
                val py = p / b
                if (n + 2 > buffer.size) buffer = buffer.copyOf(buffer.size * 2)
                buffer[n++] = x0 + px
                buffer[n++] = y0 + py
                if (px < minX) minX = px
                if (px > maxX) maxX = px
                if (py < minY) minY = py
                if (py > maxY) maxY = py
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = px + dx
                    val ny = py + dy
                    if (nx !in 0 until b || ny !in 0 until h) continue
                    val q = ny * b + nx
                    if (mask[q] && !visited[q]) {
                        visited[q] = true
                        stack[topY++] = q
                    }
                }
            }
            // Cut off at the left edge (usually a piece of the gem image in front of it) – drop it.
            if (minX == 0) continue
            if (n / 2 < 10) {
                leftovers += Leftover(x0 + minX, x0 + maxX, y0 + minY, y0 + maxY, n / 2)
                continue
            }
            allEntries += Glyph(x0 + minX, y0 + minY, x0 + maxX, y0 + maxY, buffer.copyOf(n))
        }
        if (allEntries.isEmpty()) return Decomposition(emptyList(), leftovers)
        val largest = allEntries.maxOf { it.heightPx }
        val (good, small) = allEntries.partition { it.heightPx >= minHeight && it.heightPx >= largest * 0.6 }
        for (g in small) leftovers += Leftover(g.x0, g.x1, g.y0, g.y1, g.count)
        return Decomposition(good.sortedBy { it.x0 }, leftovers)
    }

    /** Best matching digit and the distance to it. */
    fun compare(g: Glyph, font: Font): Pair<Char, Float>? {
        val templates = templatesSource(font)
        if (templates.isEmpty()) return null
        val best = distances(g, templates)
        // Best and second-best digit (for each digit the smallest distance to one of its templates)
        var firstValue = -1
        var secondBest = -1
        for (z in best.indices) {
            if (best[z] == Float.MAX_VALUE) continue
            if (firstValue < 0 || best[z] < best[firstValue]) {
                secondBest = firstValue
                firstValue = z
            } else if (secondBest < 0 || best[z] < best[secondBest]) {
                secondBest = z
            }
        }
        if (firstValue < 0) return null
        val sign = '0' + firstValue
        // Too similar to another digit (e.g. 6 and 8)? Then better "not recognized".
        if (secondBest >= 0 && best[firstValue] > 0.015f && best[secondBest] < best[firstValue] * 1.6f) {
            return sign to maxOf(best[firstValue], THRESHOLD + 0.001f)
        }
        return sign to best[firstValue]
    }

    /**
     * Smallest distance to each digit 0–9 (Float.MAX_VALUE = no template, or certainly not among the two best).
     * Nov 11 (speed, now up to 12 templates per digit): a template is not compared to the end as soon as it can
     * beat neither the best distance so far of the same digit nor the second best of all digits. The best and
     * second-best digit and their distances are exactly the same as with the full comparison – just faster.
     */
    private fun distances(g: Glyph, templates: List<Template>): FloatArray {
        val m = g.feature()
        val s = g.aspect
        val n = m.size
        val best = FloatArray(10) { Float.MAX_VALUE }
        var min1 = Float.MAX_VALUE
        var min2 = Float.MAX_VALUE
        for (v in templates) {
            val z = v.sign - '0'
            val ds = s - v.aspect
            val aspectPart = 1.5f * ds * ds
            val soFar = best[z]
            val barrier = minOf(soFar, min2)
            val bound = if (barrier == Float.MAX_VALUE) Float.MAX_VALUE else (barrier - aspectPart) * n
            if (bound <= 0f) continue
            val vm = v.feature
            var d = 0f
            var i = 0
            while (i < n) {
                val e = m[i] - vm[i]
                d += e * e
                if (d >= bound) break
                i++
            }
            if (i < n) continue
            val total = d / n + aspectPart
            if (total < soFar) {
                best[z] = total
                min1 = Float.MAX_VALUE
                min2 = Float.MAX_VALUE
                for (w in best) {
                    if (w < min1) { min2 = min1; min1 = w } else if (w < min2) min2 = w
                }
            }
        }
        return best
    }

    /** Reads all digits in the area. null if nothing is there or a digit is uncertain. */
    fun readScreen(picture: Image, area: Rectangle, font: Font, minHeight: Int = 14): ReadValue? =
        reading(picture, area, font, minHeight).readValue

    fun number(picture: Image, area: Rectangle, font: Font, minHeight: Int = 14): Int? =
        readScreen(picture, area, font, minHeight)?.text?.takeIf { it.length in 1..7 }?.toIntOrNull()

    /** A cut last digit must show at least this share of its width. */
    const val MIN_VISIBLE = 0.7f

    /** The cut last blob must end at most this many pixels before the right end of the area. */
    const val CLIP_EDGE = 8

    /**
     * Nov 25 (owner's error report 21:13, SG "149,808"): with six digits the SG balance at the top right reaches the
     * green "+" of the top bar, which covers ~2 px of the LAST digit. That 8 then looked like a 6 (distance 0.12), the
     * whole balance was unreadable and the bot never bid. Here the last blob may be cut at its right side: it is
     * compared only with the visible left part of the templates (at least [MIN_VISIBLE] of their width). Everything
     * else stays as strict as [number]: every other digit certain, no suspicious leftovers, the cut digit clearly better
     * than the second-best one – otherwise null (never a guess).
     */
    fun numberLastCutOff(picture: Image, area: Rectangle, font: Font, minHeight: Int = 14): Int? {
        val z = decompose(picture, area, font, minHeight)
        if (leftoversSuspicious(z)) return null
        val gl = z.glyphs
        if (gl.size !in 2..7) return null
        val lastOne = gl.last()
        if (area.x1 - 1 - lastOne.x1 > CLIP_EDGE) return null
        val text = StringBuilder()
        for (g in gl.dropLast(1)) {
            val (c, d) = compare(g, font) ?: return null
            if (d > THRESHOLD) return null
            text.append(c)
        }
        text.append(clipped(lastOne, font) ?: return null)
        return text.toString().toIntOrNull()
    }

    /** The digit of a blob cut at its right side – or null if not certain. */
    internal fun clipped(g: Glyph, font: Font): Char? {
        val templates = templatesSource(font)
        if (templates.isEmpty()) return null
        val m = g.feature()
        val best = FloatArray(10) { Float.MAX_VALUE }
        for (v in templates) {
            val visible = g.widthPx / (v.aspect * g.heightPx)
            if (visible < MIN_VISIBLE || visible > 1.05f) continue
            val d = leftPartDistance(m, v.feature, minOf(visible, 1f))
            val z = v.sign - '0'
            if (d < best[z]) best[z] = d
        }
        var firstValue = -1
        var secondBest = -1
        for (z in best.indices) {
            if (best[z] == Float.MAX_VALUE) continue
            if (firstValue < 0 || best[z] < best[firstValue]) {
                secondBest = firstValue
                firstValue = z
            } else if (secondBest < 0 || best[z] < best[secondBest]) {
                secondBest = z
            }
        }
        if (firstValue < 0 || best[firstValue] > THRESHOLD) return null
        if (secondBest >= 0 && best[secondBest] < best[firstValue] * 1.6f) return null
        return '0' + firstValue
    }

    /** Distance of a blob's grid to the left [share] of a template's grid (resampled to the full grid width). */
    private fun leftPartDistance(m: FloatArray, vm: FloatArray, share: Float): Float {
        val b = Glyph.GRID_W
        val h = Glyph.GRID_H
        var d = 0f
        for (y in 0 until h) for (x in 0 until b) {
            val a0 = x * share
            val a1 = (x + 1) * share
            var sum = 0f
            var weight = 0f
            var c = a0.toInt()
            while (c < b && c < a1) {
                val part = minOf(a1, (c + 1).toFloat()) - maxOf(a0, c.toFloat())
                if (part > 0f) {
                    sum += vm[y * b + c] * part
                    weight += part
                }
                c++
            }
            val e = m[y * b + x] - (if (weight > 0f) sum / weight else 0f)
            d += e * e
        }
        return d / (b * h)
    }

    /** Read digits from blobs already found (null = nothing there or a digit uncertain). */
    private fun readBlobs(gl: List<Glyph>, font: Font): ReadValue? {
        if (gl.isEmpty()) return null
        val text = StringBuilder()
        var worst = 0f
        for (g in gl) {
            val (z, d) = compare(g, font) ?: return null
            if (d > THRESHOLD) return null
            text.append(z)
            if (d > worst) worst = d
        }
        return ReadValue(text.toString(), worst)
    }

    // ---------------- Cache (Nov 11: "make digit recognition faster") ----------------

    /** What was read in an area: the number (or null) and how many font blobs were there. */
    class ReadOut(val readValue: ReadValue?, val blobs: Int)

    private const val INTERMEDIATE_SIZE = 2048
    private val interim = object : LinkedHashMap<Long, ReadOut>(INTERMEDIATE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ReadOut>?): Boolean = size > INTERMEDIATE_SIZE
    }

    /** For timing: this many times a result came from the cache or had to be read anew. */
    @Volatile var hits: Long = 0
        private set
    @Volatile var newlyRead: Long = 0
        private set

    /** For tests: clear the cache. */
    fun clearCache() = synchronized(interim) { interim.clear() }

    /**
     * Reads an area – with a cache: if the pixels are exactly the same as in an earlier screenshot
     * (price and stats of a row rarely change), the result from back then is returned without reading again.
     * Key = checksum over ALL pixels of the area (64 bit) plus size and font.
     */
    fun reading(picture: Image, area: Rectangle, font: Font, minHeight: Int = 14): ReadOut {
        val lookupKey = checksum(picture, area, font.ordinal, minHeight)
        synchronized(interim) {
            interim[lookupKey]?.let {
                hits++
                return it
            }
        }
        val z = decompose(picture, area, font, minHeight)
        val l = ReadOut(if (leftoversSuspicious(z)) null else readBlobs(z.glyphs, font), z.glyphs.size)
        synchronized(interim) {
            newlyRead++
            interim[lookupKey] = l
        }
        return l
    }

    /**
     * FNV-1a (64 bit) over size, [kind] (e.g. the font), [minHeight] and all pixels (without transparency)
     * of the area. Also used for the cache of the second text recognition ([Reread]).
     */
    internal fun checksum(picture: Image, area: Rectangle, kind: Int, minHeight: Int): Long {
        val x0 = area.x0.coerceIn(0, picture.widthPx)
        val x1 = area.x1.coerceIn(0, picture.widthPx)
        val y0 = area.y0.coerceIn(0, picture.heightPx)
        val y1 = area.y1.coerceIn(0, picture.heightPx)
        var h = -0x340d631b7bdddcdbL // FNV offset basis
        fun mix(v: Int) {
            h = (h xor (v.toLong() and 0xFFFFFFFFL)) * 0x100000001b3L
        }
        mix(x1 - x0)
        mix(y1 - y0)
        mix(kind)
        mix(minHeight)
        val px = picture.pixel
        for (y in y0 until y1) {
            val base = y * picture.widthPx
            for (x in x0 until x1) mix(px[base + x] and 0xFFFFFF)
        }
        return h
    }
}
