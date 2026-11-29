package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.UnreadableNumber

/**
 * Nov 11 ("please add text recognition too"): a second opinion for numbers that our own
 * digit reader cannot read reliably. In the app this is Google ML Kit (via Google Play services, not built
 * into the app). The core only knows this interface – the tests use simulated readers.
 */
fun interface SecondReader {
    /**
     * Text in the area [area] of [picture] (pixels of this image, full resolution).
     * null = not available, timed out or nothing found. Returns after ~400 ms at the latest.
     */
    fun readScreen(picture: Image, area: Rectangle): String?
}

/**
 * Nov 11: read missing numbers again with the [SecondReader] – ONLY the ones the bot needs right now and could not
 * read itself: price and remaining time of a row, SG at the top right, "Current Bid", amount in the confirm window,
 * counter and remaining times in My Biddings.
 *
 * Rules (the bot never guesses):
 *  - The text must look EXACTLY like the expected number ("47", "01:35:30", "12,345") – otherwise it does not count.
 *  - The number must make sense (e.g. price not above the buyout price, remaining time at most 48 hours).
 *  - If both readers have a number and they differ → counts as NOT readable.
 *  - For "Current Bid" and the SG balance the bot also asks when our own reader was only just sure.
 *  - At most [MAX_QUERIES] questions and [MAX_TIME_MS] per screenshot – the bot should not get slower.
 *  - Same pixels = same answer (cache), so nothing is asked twice.
 */
object Reread {
    const val MAX_QUERIES = 6
    const val MAX_TIME_MS = 900L

    /** From this distance on, one of our own digits counts as "just barely" (it is sure up to [DigitReader.THRESHOLD]). */
    const val TIGHT = 0.055f

    private const val INTERMEDIATE_SIZE = 512

    /** Nov 26: read the band's text this far inside its ends and its two bright lines (reference pixels). */
    private const val MESSAGE_EDGE_X = 20
    private const val MESSAGE_EDGE_Y = 6

    /** Answers per area (checksum of the pixels). "" = nothing read. */
    private val interim = object : LinkedHashMap<Long, String>(INTERMEDIATE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?): Boolean = size > INTERMEDIATE_SIZE
    }

    /** For tests. */
    fun clearCache() = synchronized(interim) { interim.clear() }

    // ---------------- Strict reading ----------------

    private val DIGITS_ONLY = Regex("^[0-9]{1,8}$")
    private val WITH_THOUSANDS = Regex("^[0-9]{1,3}([,.][0-9]{3})+$")
    private val TIME = Regex("^([0-9]{1,2})[:.]([0-9]{2})[:.]([0-9]{2})$")
    private val AMOUNT = Regex("^(?:.*spent)?\\s*[:;]?\\s*([0-9]{1,7})$", RegexOption.IGNORE_CASE)

    private fun clean(text: String?): String? = text?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }

    /** Digits only (spaces in between allowed), [from] to [deadline]. */
    fun number(text: String?, from: Int, deadline: Int): Int? {
        val t = clean(text)?.replace(" ", "") ?: return null
        if (!DIGITS_ONLY.matches(t)) return null
        return t.toLongOrNull()?.takeIf { it in from..deadline }?.toInt()
    }

    /** SG balance: "12345" or with thousands separator "12,345". */
    fun sg(text: String?): Int? {
        val t = clean(text)?.replace(" ", "") ?: return null
        val digits = when {
            DIGITS_ONLY.matches(t) -> t
            WITH_THOUSANDS.matches(t) -> t.replace(",", "").replace(".", "")
            else -> return null
        }
        return digits.toLongOrNull()?.takeIf { it in 0..99_999_999 }?.toInt()
    }

    /** Remaining time "01:35:30" (or "1.35.30") in seconds; at most 48 hours. */
    fun timeLeft(text: String?): Int? {
        val t = clean(text)?.replace(" ", "") ?: return null
        val m = TIME.matchEntire(t) ?: return null
        val (h, min, s) = m.destructured
        val hh = h.toInt()
        val mm = min.toInt()
        val ss = s.toInt()
        if (mm >= 60 || ss >= 60 || hh > 48) return null
        return hh * 3600 + mm * 60 + ss
    }

    /** Amount in the confirm window: "Starry Gems spent: 18" or just "18". */
    fun confirmWindow(text: String?): Int? {
        val t = clean(text) ?: return null
        val m = AMOUNT.matchEntire(t) ?: return null
        return m.groupValues[1].toIntOrNull()?.takeIf { it >= 1 }
    }

    /** Both readers together: both present and different → not readable (null). */
    fun merge(own: Int?, second: Int?): Int? = when {
        own == null -> second
        second == null -> own
        own == second -> own
        else -> null
    }

    // ---------------- Reading again ----------------

    /**
     * Fills in missing numbers in [s] (reference pixels, not yet converted). [ref] = image in reference size
     * (for our own reader), [original] = image in full resolution (the crop is taken from there).
     * [note]: what was read again (for the log). [shortBy]: was our own reader only just sure for this field?
     */
    fun augment(
        s: Screen,
        ref: Image,
        original: Image,
        second: SecondReader,
        note: (String) -> Unit = {},
        clock: () -> Long = System::currentTimeMillis,
        shortBy: (Rectangle, Font, Int) -> Boolean = { r, font, minHeight ->
            (DigitReader.readScreen(ref, r, font, minHeight)?.worst ?: 0f) > TIGHT
        },
    ): Screen {
        val start = clock()
        var ask = 0
        val unreadable = s.unreadable.toMutableList()

        fun question(r: Rectangle): String? {
            if (ask >= MAX_QUERIES || clock() - start > MAX_TIME_MS) return null
            val extract = inOriginal(r, original)
            if (extract.widthPx <= 0 || extract.heightPx <= 0) return null
            val lookupKey = DigitReader.checksum(original, extract, -7, 0)
            synchronized(interim) { interim[lookupKey] }?.let { return it.ifEmpty { null } }
            ask++
            val text = try {
                second.readScreen(original, extract)
            } catch (e: Exception) {
                null
            }
            synchronized(interim) { interim[lookupKey] = text ?: "" }
            return text
        }

        /** The learning image name gets the second opinion added (helps when learning the digit later). */
        fun remember(fieldRect: String, r: Rectangle, figure: Int) {
            val i = unreadable.indexOfFirst { it.fieldRect == fieldRect && it.x0 == r.x0 && it.y0 == r.y0 }
            if (i >= 0) unreadable[i] = unreadable[i].copy(context = unreadable[i].context + "_second-" + figure)
        }

        fun unreadablePresent(fieldRect: String, r: Rectangle): Boolean = s.unreadable.any { it.fieldRect == fieldRect && it.x0 == r.x0 && it.y0 == r.y0 }

        var newOne = s

        // 0. Nov 26 (owner: "recognize the message by what it says"): the text in a message band decides what the bot does
        // (keep going, pause, "-7", tap through in the Bid window) – read it first. Only the inside of the band (between its
        // two bright lines) is read. No answer → the size of the band decides as before.
        s.notice?.let { m ->
            if (m.text == null && m.xTo - m.xFrom >= 200 && m.yBottom - m.yTop >= 40) {
                val r = Rectangle(m.xFrom + MESSAGE_EDGE_X, m.yTop + MESSAGE_EDGE_Y, m.xTo - MESSAGE_EDGE_X, m.yBottom - MESSAGE_EDGE_Y)
                question(r)?.trim()?.takeIf { it.isNotEmpty() }?.let { text -> newOne = newOne.copy(notice = m.copy(text = text)) }
            }
        }

        // 1. What directly decides about a bid comes first.
        when (s.place) {
            Place.BID -> {
                val r = Recognizer.CURRENT_BID_FIELD
                val own = s.currentBidValue
                val requery = own != null && shortBy(r, Font.BRIGHT, 14)
                if (own == null && unreadablePresent("currentBidValue", r) || requery) {
                    val z = number(question(r), 1, 9_999_999)
                    val figure = merge(own, z)
                    if (own == null && figure != null) {
                        note("Second text recognition: Current Bid = $figure")
                        remember("currentBidValue", r, figure)
                    }
                    if (own != null && z != null && figure == null) note("Current Bid: own reader $own, second text recognition $z – counts as not readable")
                    newOne = newOne.copy(currentBidValue = figure)
                }
            }
            Place.CONFIRM -> {
                val r = Recognizer.CONFIRM_FIELD
                if (s.confirmPrice == null && unreadablePresent("confirm", r)) {
                    confirmWindow(question(r))?.let { figure ->
                        note("Second text recognition: amount in the confirm window = $figure SG")
                        remember("confirm", r, figure)
                        newOne = newOne.copy(confirmPrice = figure)
                    }
                }
            }
            Place.MY_BIDS -> {
                val r = Recognizer.COUNTER_FIELD
                if (s.ongoingBids == null && unreadablePresent("counter", r)) {
                    number(question(r), 0, 99)?.let { figure ->
                        note("Second text recognition: Bidding Items = $figure")
                        remember("counter", r, figure)
                        newOne = newOne.copy(ongoingBids = figure, noBids = figure == 0 && s.rows.isEmpty())
                    }
                }
            }
            else -> Unit
        }

        // 2. SG balance at the top right (bidding list).
        if (s.place == Place.MARKET) {
            val r = Recognizer.SG_FIELD
            val own = s.sg
            val requery = own != null && shortBy(r, Font.SG, 18)
            if (own == null && unreadablePresent("sg", r) || requery) {
                val z = sg(question(r))
                val figure = merge(own, z)
                if (own == null && figure != null) {
                    note("Second text recognition: SG balance = $figure")
                    remember("sg", r, figure)
                }
                if (own != null && z != null && figure == null) note("SG balance: own reader $own, second text recognition $z – counts as not readable")
                newOne = newOne.copy(sg = figure)
            }
        }

        // 3. Rows: price and remaining time (bidding list and My Biddings).
        if (s.place == Place.MARKET || s.place == Place.MY_BIDS) {
            val rows = newOne.rows.map { z ->
                if (z.covered) return@map z
                var row = z
                val pr = Recognizer.priceField(z.topY)
                // Nov 11: in My Biddings too (there the price decides between bidding again and dismissing).
                if (z.price == null && unreadablePresent("price", pr)) {
                    number(question(pr), 1, 9_999_999)?.takeIf { p -> z.buyoutPrice == null || p <= z.buyoutPrice }?.let { p ->
                        note("Second text recognition: price ${z.id ?: "?"} (row ${z.topY}) = $p SG")
                        remember("price", pr, p)
                        row = row.copy(price = p)
                    }
                }
                val zr = Recognizer.timeField(z.topY)
                val timeMissing = z.hasTimeLeft && z.timeLeftSec == null &&
                    (s.place == Place.MY_BIDS || unreadablePresent("time", zr))
                if (timeMissing) {
                    timeLeft(question(zr))?.let { sec ->
                        note("Second text recognition: remaining time ${z.id ?: "?"} (row ${z.topY}) = $sec s")
                        remember("time", zr, sec)
                        row = row.copy(timeLeftSec = sec)
                    }
                }
                row
            }
            newOne = newOne.copy(rows = rows)
        }

        return if (newOne === s) s else newOne.copy(unreadable = unreadable)
    }

    /** Reference rectangle → rectangle in the full-resolution image. */
    private fun inOriginal(r: Rectangle, b: Image): Rectangle = Rectangle(
        (r.x0 * b.widthPx / Image.REF_WIDTH).coerceIn(0, b.widthPx),
        (r.y0 * b.heightPx / Image.REF_HEIGHT).coerceIn(0, b.heightPx),
        ((r.x1 * b.widthPx + Image.REF_WIDTH - 1) / Image.REF_WIDTH).coerceIn(0, b.widthPx),
        ((r.y1 * b.heightPx + Image.REF_HEIGHT - 1) / Image.REF_HEIGHT).coerceIn(0, b.heightPx),
    )

    /** Helper for tests: a recognition field as UnreadableNumber (the way recognition reports it). */
    fun unreadable(fieldRect: String, r: Rectangle, context: String = ""): UnreadableNumber = UnreadableNumber(fieldRect, r.x0, r.y0, r.x1, r.y1, context)
}
