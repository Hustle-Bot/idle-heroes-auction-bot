package io.github.hustlebot.ihauctionbot.fakegame

import io.github.hustlebot.ihauctionbot.core.image.Image
import io.github.hustlebot.ihauctionbot.core.image.Recognizer
import io.github.hustlebot.ihauctionbot.core.image.Rectangle
import io.github.hustlebot.ihauctionbot.core.image.Font
import io.github.hustlebot.ihauctionbot.core.image.DigitReader
import kotlin.math.abs

/**
 * Nov 11 (test in the emulator): the fake game builds its images from the REAL screenshots (testimages/) –
 * cards, digits, clock, hammer, red X, messages. So the bot reads them exactly like the real game.
 * [Images] provides the screenshots (JVM: from the folder, Android: from the assets). Name without extension = "name.jpg",
 * otherwise the file (e.g. "digits/….png").
 */
fun interface Images {
    fun loadImage(name: String): Image
}

/** A piece cut out of a screenshot. [mask] = only these pixels are drawn (null = all). */
class Piece(val widthPx: Int, val heightPx: Int, val pixel: IntArray, val mask: BooleanArray? = null) {
    companion object {
        fun extract(b: Image, x0: Int, y0: Int, x1: Int, y1: Int, mask: ((Int, Int) -> Boolean)? = null): Piece {
            val br = x1 - x0
            val h = y1 - y0
            val px = IntArray(br * h) { i -> b.argb(x0 + i % br, y0 + i / br) }
            val m = mask?.let { f -> BooleanArray(br * h) { i -> f(x0 + i % br, y0 + i / br) } }
            return Piece(br, h, px, m)
        }
    }
}

/** A digit (or a colon): the piece and where it lies relative to the number. */
class SignImage(val piece: Piece, val edge: Int, val widthPx: Int, val dy: Int)

/** A font from real screenshots: digits, gap between two digits, colon if needed. */
class FontImage(val sign: Map<Char, SignImage>, val distance: Int) {
    fun can(text: String): Boolean = text.all { it in sign }
}

/**
 * All pieces the fake game builds its images from. Built once (takes a while) and then only used.
 * Positions in reference pixels (2712 × 1220, as in the recognizer).
 */
class Atlas(private val images: Images) {

    val market: Image = images.loadImage("market-c-minus")
    val myBidsImage: Image = images.loadImage("my-bids-49")
    val bidWindowImage: Image = images.loadImage("bid-window")
    val filter: Image = images.loadImage("filter-window")
    val sortWindowImage: Image = images.loadImage("sort-window")
    val load: Image = images.loadImage("loading-star")
    val confirmWindow: Image = images.loadImage("confirm-18")

    /** A card (row) without an icon: from market-c-minus, top edge 314. Crop [CARD_X0]..[CARD_X1], t-8..t+158. */
    val card: Piece = Piece.extract(market, CARD_X0, 314 - CARD_ABOVE, CARD_X1, 314 + CARD_BELOW)

    /** Background between the cards (15 lines from the gap below the first card), gets tiled. */
    val spacing: Piece = Piece.extract(market, CARD_X0, 474, CARD_X1, 489)
    val gapMine: Piece = Piece.extract(myBidsImage, CARD_X0, 374 + 160, CARD_X1, 374 + 175)

    /** Clock (I am in front) and hammer (outbid) on the right of the row: 100 × 100 around (2045, t + 76). */
    val clock: Piece = Piece.extract(myBidsImage, 1995, 374 + 26, 2095, 374 + 126)
    val hammer: Piece = Piece.extract(images.loadImage("market-after-bid"), 1995, 314 + 26, 2095, 314 + 126)

    /** Red X at the top right (My Biddings), from my-bids-50-crosses (row 477): x 2255..2332, t-14..t+46. */
    val cross: Piece = Piece.extract(images.loadImage("my-bids-50-crosses"), 2255, 477 - 14, 2332, 477 + 46)

    /** "Bidding successful …" (over the list) and "Server status code:-7" (in the Bid window). */
    val successMessage: Pair<Int, Piece> = band(images.loadImage("market-toast-success-1"))
    val limitMessage: Pair<Int, Piece> = band(images.loadImage("limit-50-status-7"))

    // ---------- Fonts ----------

    val price: FontImage
    val stamp: FontImage
    val stats: FontImage
    val current: FontImage
    val counter: FontImage

    /**
     * Nov 23 (review round 3): the font of the bid field (and of the filter's price fields) – only the digits that are on real
     * screenshots: 1 and 9 (bid-window "19"), 5 and 4 ("54"), 1, 0 and 8 (filter-window "10" / "18").
     */
    val fieldRect: FontImage

    /** Where the numbers in a row start (x absolute, y relative to the top edge), from market-c-minus row 314. */
    val priceStart: Pair<Int, Int>
    val timeStart: Pair<Int, Int>
    val valuesStart: List<Pair<Int, Int>>
    val currentStart: Pair<Int, Int>
    val counterStart: Pair<Int, Int>
    val fieldStart: Pair<Int, Int>

    init {
        val cMinus = market
        val rows = listOf(314 to listOf("18", "28", "013530"), 495 to listOf("17", "36", "013934"), 676 to listOf("18", "25", "020603"), 857 to listOf("16", "60", "021716"))
        val valuesText = mapOf(314 to listOf("1081", "1870", "8"), 495 to listOf("1454", "1142", "16"), 676 to listOf("1433", "889", "24"), 857 to listOf("1926", "709", "15"))
        val crosses = images.loadImage("my-bids-50-crosses")

        val p = Collector(Font.WHITE, 14)
        for ((t, texts) in rows) {
            p.collect(cMinus, Recognizer.priceField(t), texts[0], t)
            p.collect(cMinus, Recognizer.buyoutField(t), texts[1], t)
        }
        p.collect(crosses, Recognizer.priceField(477), "60", 477)
        p.collect(crosses, Recognizer.buyoutField(477), "91", 477)
        p.collect(crosses, Recognizer.priceField(658), "61", 658)
        p.collect(crosses, Recognizer.buyoutField(658), "124", 658)
        price = p.finished()
        priceStart = p.start(cMinus, Recognizer.priceField(314), 314)

        val z = Collector(Font.GREEN, 14, colon = true)
        for ((t, texts) in rows) z.collect(cMinus, Recognizer.timeField(t), texts[2], t)
        z.collect(images.loadImage("market-after-bid"), Recognizer.timeField(314), "013458", 314)
        stamp = z.finished()
        timeStart = z.start(cMinus, Recognizer.timeField(314), 314)

        val w = Collector(Font.RED, 16)
        for ((t, texts) in valuesText) for (i in 0..2) w.collect(cMinus, Recognizer.valueField(t, i), texts[i], t)
        stats = w.finished()
        valuesStart = (0..2).map { w.start(cMinus, Recognizer.valueField(314, it), 314) }

        val a = Collector(Font.BRIGHT, 14)
        a.collect(bidWindowImage, Recognizer.CURRENT_BID_FIELD, "18", 0)
        a.collect(images.loadImage("limit-50-status-7"), Recognizer.CURRENT_BID_FIELD, "62", 0)
        a.collect(images.loadImage("bid-window-b-without-buyout-1"), Recognizer.CURRENT_BID_FIELD, "53", 0)
        // Nov 11: the bot only bids when "Current Bid" is readable – so all digits: "Buyout Price"
        // in the Bid window (same font, gives 0 and 9) and crops from error reports (4 and 7).
        a.collect(bidWindowImage, BUYOUT_IN_WINDOW, "28", 0)
        a.collect(images.loadImage("limit-50-status-7"), BUYOUT_IN_WINDOW, "109", 0)
        for ((file, text) in listOf("19-33-55_040_current_54" to "54", "21-46-15_013_current_57" to "57", "19-39-28_049_current_56" to "56")) {
            val b = runCatching { images.loadImage("digits/$file.png") }.getOrNull() ?: continue
            a.collect(b, Rectangle(0, 0, b.widthPx, b.heightPx), text, 0)
        }
        current = a.finished()
        currentStart = a.start(bidWindowImage, Recognizer.CURRENT_BID_FIELD, 0)

        val fieldCollector = Collector(Font.FIELD, 14)
        fieldCollector.collect(bidWindowImage, Recognizer.BID_FIELD, "19", 0)
        fieldCollector.collect(images.loadImage("bid-window-b-without-buyout-1"), Recognizer.BID_FIELD, "54", 0)
        fieldCollector.collect(filter, FILTER_MIN_TEXT, "10", 0)
        fieldCollector.collect(filter, FILTER_MAX_TEXT, "18", 0)
        fieldRect = fieldCollector.finished()
        fieldStart = fieldCollector.start(bidWindowImage, Recognizer.BID_FIELD, 0)

        val c = Collector(Font.WHITE, 14)
        c.collect(myBidsImage, Recognizer.COUNTER_FIELD, "49", 0)
        c.collect(images.loadImage("my-bids-43"), Recognizer.COUNTER_FIELD, "43", 0)
        c.collect(crosses, Recognizer.COUNTER_FIELD, "50", 0)
        // Missing digits in the counter: from the price font (same typeface, similar size).
        counter = FontImage(price.sign + c.finished().sign, c.finished().distance)
        counterStart = c.start(myBidsImage, Recognizer.COUNTER_FIELD, 0)
    }

    /** Collects the digits of a font from screenshots with known text. */
    private class Collector(val font: Font, val minHeight: Int, val colon: Boolean = false) {
        val sign = HashMap<Char, SignImage>()
        val distances = ArrayList<Int>()

        fun collect(b: Image, fieldRect: Rectangle, text: String, topY: Int) {
            val gl = DigitReader.glyphs(b, fieldRect, font, minHeight)
            if (gl.size != text.length) return
            val line = gl.minOf { it.y0 }
            gl.forEachIndexed { i, g ->
                if (text[i] !in sign) sign[text[i]] = cut(b, g.x0, g.y0, g.x1, g.y1, g.y0 - line)
                if (i > 0) distances += g.x0 - gl[i - 1].x1 - 1
            }
            // Colon (remaining time "01:35:30"): between the 2nd and 3rd digit.
            if (colon && gl.size == 6 && ':' !in sign) {
                val l = gl[1]
                val r = gl[2]
                val x0 = l.x1 + 3
                val x1 = r.x0 - 3
                if (x1 > x0) {
                    val y0 = gl.minOf { it.y0 }
                    val y1 = gl.maxOf { it.y1 }
                    // Only the fill color inside the gap (otherwise edges of the neighboring digits would come along – the
                    // reader would see them as a "lost digit").
                    sign[':'] = cut(b, x0, y0, x1, y1, 0)
                }
            }
        }

        /** Cut out a digit: fill color only inside the blob, plus the dark border around it. */
        private fun cut(b: Image, x0: Int, y0: Int, x1: Int, y1: Int, dy: Int, colorOnly: Boolean = false): SignImage {
            val r = EDGE
            val reason = background(b, x0 - r, y0 - r, x1 + r, y1 + r)
            val s = Piece.extract(b, x0 - r, y0 - r, x1 + r + 1, y1 + r + 1) { x, y ->
                val f = b.colorValue(x, y)
                val filling = font.belongs(f)
                val inside = x in x0..x1 && y in y0..y1
                when {
                    filling -> inside || colorOnly
                    else -> distance(b.argb(x, y), reason) > 60
                }
            }
            return SignImage(s, r, x1 - x0 + 1, dy)
        }

        fun finished(): FontImage {
            val gap = distances.sorted().let { if (it.isEmpty()) 3 else it[it.size / 2] }
            return FontImage(HashMap(sign), gap)
        }

        /** Where the first digit starts in the screenshot (x absolute, y relative to [topY]). */
        fun start(b: Image, fieldRect: Rectangle, topY: Int): Pair<Int, Int> {
            val gl = DigitReader.glyphs(b, fieldRect, font, minHeight)
            return if (gl.isEmpty()) (fieldRect.x0 + 4) to (fieldRect.y0 + 4 - topY) else gl.first().x0 to (gl.minOf { it.y0 } - topY)
        }
    }

    /** Cut a message band out of a screenshot: (top edge, piece). */
    private fun band(b: Image): Pair<Int, Piece> {
        val m = Recognizer.notice(b) ?: error("no message in the image")
        val half = m.widthPx / 2 + 24
        val y0 = (m.yTop - 4).coerceAtLeast(0)
        val y1 = (m.yBottom + 5).coerceAtMost(b.heightPx)
        return y0 to Piece.extract(b, 1356 - half, y0, 1356 + half, y1)
    }

    companion object {
        /** "Buyout Price: 28" in the Bid window – only the number (as when learning the digits). */
        val BUYOUT_IN_WINDOW = Rectangle(1440, 785, 1640, 845)

        /** Nov 23: inside of the two price fields of the filter window (same font as the bid field; as when learning). */
        val FILTER_MIN_TEXT = Rectangle(1024, 552, 1200, 618)
        val FILTER_MAX_TEXT = Rectangle(1431, 552, 1600, 618)

        const val CARD_X0 = 750
        const val CARD_X1 = 2330
        const val CARD_ABOVE = 8
        const val CARD_BELOW = 158
        const val EDGE = 3

        /** Most common color at the edge of a crop (= background). */
        internal fun background(b: Image, x0: Int, y0: Int, x1: Int, y1: Int): Int {
            val counter = HashMap<Int, Int>()
            for (x in x0..x1) for (y in listOf(y0, y1)) counter.merge(coarse(b.argb(x, y)), 1, Int::plus)
            for (y in y0..y1) for (x in listOf(x0, x1)) counter.merge(coarse(b.argb(x, y)), 1, Int::plus)
            return counter.maxByOrNull { it.value }?.key ?: 0
        }

        private fun coarse(p: Int): Int = (p shr 16 and 0xF0 shl 16) or (p shr 8 and 0xF0 shl 8) or (p and 0xF0)

        internal fun distance(a: Int, b: Int): Int =
            abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) + abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) + abs((a and 0xFF) - (b and 0xFF))
    }
}
