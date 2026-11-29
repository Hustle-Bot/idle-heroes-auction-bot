package io.github.hustlebot.ihauctionbot.fakegame

import io.github.hustlebot.ihauctionbot.core.image.Image
import io.github.hustlebot.ihauctionbot.core.image.Recognizer
import io.github.hustlebot.ihauctionbot.core.image.Rectangle

/** A row as the fake game shows it. */
data class RowImage(
    val stats: List<Int>,
    val price: Int,
    val remainingSec: Int,
    val sign: SignKind = SignKind.NONE,
    val cross: Boolean = false,
)

enum class SignKind { NONE, CLOCK, HAMMER }

/** Canvas in reference size (2712 × 1220); [clipTop] / [clipBottom] limit the drawing (list). */
class ImageCanvas(base: Image) {
    val widthPx = base.widthPx
    val heightPx = base.heightPx
    val pixel: IntArray = base.pixel.copyOf()
    var clipTop = 0
    var clipBottom = heightPx

    fun paint(s: Piece, x: Int, y: Int) {
        for (sy in 0 until s.heightPx) {
            val ty = y + sy
            if (ty < clipTop || ty >= clipBottom || ty < 0 || ty >= heightPx) continue
            for (sx in 0 until s.widthPx) {
                val tx = x + sx
                if (tx < 0 || tx >= widthPx) continue
                val i = sy * s.widthPx + sx
                if (s.mask != null && !s.mask[i]) continue
                pixel[ty * widthPx + tx] = s.pixel[i]
            }
        }
    }

    fun fill(x0: Int, y0: Int, x1: Int, y1: Int, colorValue: (Int, Int) -> Int) {
        for (y in maxOf(y0, clipTop, 0) until minOf(y1, clipBottom, heightPx)) {
            for (x in maxOf(x0, 0) until minOf(x1, widthPx)) pixel[y * widthPx + x] = colorValue(x, y)
        }
    }

    fun colorValue(x: Int, y: Int): Int = pixel[y.coerceIn(0, heightPx - 1) * widthPx + x.coerceIn(0, widthPx - 1)]

    fun asImage(): Image = Image(widthPx, heightPx, pixel.copyOf())
}

/**
 * Nov 11: builds the images of the fake game from the [Atlas] (real screenshot pieces). Positions as in the real game
 * (reference phone, a Motorola, 2712 × 1220).
 */
class ImageBuilder(val atlas: Atlas) {

    /** Bidding list: rows from top edge 314, every 181 pixels, pushed up by [offset]. */
    fun market(rows: List<RowImage>, offset: Int, notice: Boolean): Image {
        val l = ImageCanvas(atlas.market)
        list(l, atlas.spacing, rows, MARKET_FIRST, offset, MARKET_TOP)
        if (notice) l.paint(atlas.successMessage.second, 1356 - atlas.successMessage.second.widthPx / 2, atlas.successMessage.first)
        return l.asImage()
    }

    /** My Biddings: rows from top edge 374, counter "Bidding Items: N". */
    fun myBids(rows: List<RowImage>, offset: Int, counter: Int): Image {
        val l = ImageCanvas(atlas.myBidsImage)
        list(l, atlas.gapMine, rows, MY_FIRST, offset, MY_TOP)
        // Counter: paint over the old text (color to the left of it), new number.
        val f = Recognizer.COUNTER_FIELD
        val reason = l.colorValue(f.x0 - 4, (f.y0 + f.y1) / 2)
        l.fill(f.x0, f.y0, f.x1 + 30, f.y1) { _, _ -> reason }
        number(l, atlas.counter, counter.toString(), atlas.counterStart.first, atlas.counterStart.second)
        return l.asImage()
    }

    /** Bid window with "Current Bid: [current]" (null = do not draw the number) and the "-7" message if needed. */
    fun bidWindowImage(current: Int?, minus7: Boolean): Image {
        val l = ImageCanvas(atlas.bidWindowImage)
        val f = Recognizer.CURRENT_BID_FIELD
        val reason = l.colorValue(f.x1 + 4, (f.y0 + f.y1) / 2)
        l.fill(f.x0, f.y0, f.x1, f.y1) { _, _ -> reason }
        val text = current?.toString()
        if (text != null && atlas.current.can(text)) number(l, atlas.current, text, atlas.currentStart.first, atlas.currentStart.second)
        // Nov 23 (review round 3): the bid field shows Current Bid + 1, as in the game (the template still had "19"). Only
        // digits from real screenshots – a number with another digit leaves the field empty (the bot then bids as before).
        clearField(l, BID_FIELD_INNER)
        val fieldRect = current?.plus(1)?.toString()
        if (fieldRect != null && atlas.fieldRect.can(fieldRect)) number(l, atlas.fieldRect, fieldRect, atlas.fieldStart.first, atlas.fieldStart.second)
        if (minus7) l.paint(atlas.limitMessage.second, 1356 - atlas.limitMessage.second.widthPx / 2, atlas.limitMessage.first)
        return l.asImage()
    }

    /** Filter window; [min]/[max] = text in the price fields (null = leave the field empty, e.g. because Android draws it). */
    fun filter(min: String?, max: String?): Image {
        val l = ImageCanvas(atlas.filter)
        clearField(l, FILTER_MIN)
        clearField(l, FILTER_MAX)
        min?.let { fieldText(l, FILTER_MIN, it) }
        max?.let { fieldText(l, FILTER_MAX, it) }
        return l.asImage()
    }

    /**
     * "Enter Secondary Password" (there is no phone screenshot of it – rebuilt from the confirm window): white
     * input field in the middle, yellow "Forgot Password" on the left (never tap!), yellow "Verify" on the right.
     * [stars] = this many dots in the field (null = leave the field empty, e.g. because Android draws it).
     */
    fun password(stars: Int?): Image {
        val l = ImageCanvas(atlas.confirmWindow)
        // Color the left (red) button yellow.
        l.fill(850, 720, 1330, 860) { x, y ->
            val p = l.colorValue(x, y)
            val r = p shr 16 and 0xFF
            val g = p shr 8 and 0xFF
            val b = p and 0xFF
            if (r > 220 && g in 80..160 && b < 110) YELLOW else p
        }
        val f = PASSWORD_FIELD
        l.fill(f.x0, f.y0, f.x1, f.y1) { _, _ -> WHITE }
        if (stars != null) {
            var x = f.x0 + 20
            repeat(stars) {
                l.fill(x, 622, x + 14, 638) { _, _ -> DARK }
                x += 26
            }
        }
        return l.asImage()
    }

    fun sortWindowImage(): Image = atlas.sortWindowImage
    fun load(): Image = atlas.load

    // ---------- Pieces ----------

    private fun list(l: ImageCanvas, spacing: Piece, rows: List<RowImage>, firstOne: Int, offset: Int, topY: Int) {
        l.clipTop = topY
        l.clipBottom = l.heightPx
        // List background: tile the gap stripes.
        var y = topY
        while (y < l.heightPx) {
            l.paint(spacing, Atlas.CARD_X0, y)
            y += spacing.heightPx
        }
        rows.forEachIndexed { i, z ->
            val t = firstOne + i * GAP - offset
            if (t + Atlas.CARD_BELOW < topY || t - Atlas.CARD_ABOVE >= l.heightPx) return@forEachIndexed
            row(l, z, t)
        }
        l.clipTop = 0
    }

    private fun row(l: ImageCanvas, z: RowImage, t: Int) {
        l.paint(atlas.card, Atlas.CARD_X0, t - Atlas.CARD_ABOVE)
        // Paint over the old numbers of the template (card color from the same height, x = 1530: the card is empty there).
        for (r in listOf(Recognizer.priceField(t), Recognizer.buyoutField(t), Recognizer.timeField(t)) + (0..2).map { Recognizer.valueField(t, it) }) {
            clearAll(l, r)
        }
        // Stats (attack, HP, speed) – the bot recognizes the copy by them.
        z.stats.forEachIndexed { i, w ->
            val (x, dy) = atlas.valuesStart[i]
            number(l, atlas.stats, w.toString(), x, t + dy)
        }
        number(l, atlas.price, z.price.toString(), atlas.priceStart.first, t + atlas.priceStart.second)
        val s = z.remainingSec.coerceAtLeast(0)
        val timeText = "%02d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
        number(l, atlas.stamp, timeText, atlas.timeStart.first, t + atlas.timeStart.second)
        when (z.sign) {
            SignKind.CLOCK -> l.paint(atlas.clock, 1995, t + 26)
            SignKind.HAMMER -> l.paint(atlas.hammer, 1995, t + 26)
            SignKind.NONE -> Unit
        }
        if (z.cross) l.paint(atlas.cross, 2255, t - 14)
    }

    private fun clearAll(l: ImageCanvas, r: Rectangle) {
        l.fill(r.x0 - 2, r.y0 - 2, r.x1 + 2, r.y1 + 2) { _, y -> l.colorValue(1530, y) }
    }

    /** Draw a number (or remaining time with colons) from the screenshot digits, starting on the left at [x], top edge [y]. */
    private fun number(l: ImageCanvas, font: FontImage, text: String, x: Int, y: Int) {
        var cx = x
        for (c in text) {
            val zb = font.sign[c] ?: continue
            l.paint(zb.piece, cx - zb.edge, y + zb.dy - zb.edge)
            cx += zb.widthPx + font.distance
        }
    }

    private fun clearField(l: ImageCanvas, f: Rectangle) {
        l.fill(f.x0, f.y0, f.x1, f.y1) { _, _ -> WHITE }
    }

    /** Text in the price field: dark blocks like digits (the recognizer only counts the blocks). */
    private fun fieldText(l: ImageCanvas, f: Rectangle, text: String) {
        var x = f.x0 + 14
        for (c in text) {
            l.fill(x, 562, x + 16, 608) { _, _ -> DARK }
            x += 26
        }
    }

    companion object {
        const val MARKET_FIRST = 314
        const val MARKET_TOP = 300
        const val MY_FIRST = 374
        const val MY_TOP = 365
        const val GAP = 181
        const val WHITE = 0xFFFFFFFF.toInt()
        const val DARK = 0xFF3A2A20.toInt()

        const val YELLOW = 0xFFF6C951.toInt()

        /** Input field in the secondary password window (the bot taps at (1356, 630)). */
        val PASSWORD_FIELD = Rectangle(1150, 598, 1562, 662)

        /** Buttons in the secondary password window: "Forgot Password" (left, forbidden) and "Verify" (right). */
        val PASSWORD_FORGOTTEN = Rectangle(850, 720, 1330, 860)
        val PASSWORD_OK = Rectangle(1380, 720, 1860, 860)

        /** Nov 23: the white inside of the bid field in the Bid window (measured on bid-window.jpg). */
        val BID_FIELD_INNER = Rectangle(1512, 518, 1772, 594)

        /** Inner areas of the price fields in the filter window (that is where the recognizer counts the characters). */
        val FILTER_MIN = Rectangle(1026, 550, 1280, 620)
        val FILTER_MAX = Rectangle(1433, 550, 1686, 620)
    }
}
