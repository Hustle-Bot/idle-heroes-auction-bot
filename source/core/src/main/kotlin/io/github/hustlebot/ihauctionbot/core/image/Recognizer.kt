package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.FilterField
import io.github.hustlebot.ihauctionbot.core.COPY_TYPES
import io.github.hustlebot.ihauctionbot.core.GameButton
import io.github.hustlebot.ihauctionbot.core.Message
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.Sorting
import io.github.hustlebot.ihauctionbot.core.UnreadableNumber
import io.github.hustlebot.ihauctionbot.core.Sign
import io.github.hustlebot.ihauctionbot.core.Row
import kotlin.math.hypot

/**
 * Recognizes the Idle Heroes auction house on a screenshot.
 *
 * All numbers here are positions on the reference phone (a Motorola, 2712 × 1220) and were measured on real
 * screenshots from Nov 7/8 (folder testimages/). Other image sizes are converted.
 */
object Recognizer {

    // ---------- Colors ----------
    private val BAR = ColorRgb(157, 92, 75)
    private val TITLE = ColorRgb(243, 209, 101)
    private val YELLOW = ColorRgb(246, 201, 81)
    private val TAB_OFF = ColorRgb(236, 218, 194)
    private val ARROW = ColorRgb(254, 249, 154)
    private val REFRESH_MARKET = ColorRgb(149, 207, 66)
    private val REFRESH_MY = ColorRgb(172, 228, 78)
    private val X_BRIGHT = ColorRgb(250, 125, 53)
    private val X_DARK = ColorRgb(119, 32, 14)
    private val WINDOW_TITLE = ColorRgb(168, 108, 75)
    private val ORANGE = ColorRgb(255, 120, 67)
    private val X_SMALL = ColorRgb(251, 131, 56)
    private val FILTER_BACKGROUND = ColorRgb(31, 19, 13)
    private val SORT_BACKGROUND_1 = ColorRgb(35, 21, 14)
    private val SORT_BACKGROUND_2 = ColorRgb(41, 28, 21)
    private val SORT_BUTTON = ColorRgb(243, 235, 219)
    private val DIALOG_BEIGE = ColorRgb(226, 206, 173)

    // ---------- Buttons ----------
    private val MENU_AUCTION_MARKET = Spot(321, 342)
    private val MENU_BIDDER_MARKET = Spot(321, 427)
    private val MENU_MY_BIDS = Spot(321, 488)
    private val TAB_BID = Spot(935, 228)

    /** Column where the beige row cards are searched for. */
    private const val CARD_X = 2170
    private const val CARD_HEIGHT = 151
    internal const val LIST_TOP_MARKET = 300
    private const val LIST_TOP_MY = 365

    /** The filter fields (Awakened Tier) in the filter window. */
    private val FILTER_FIELDS: List<Pair<String, Spot>> = run {
        val line1 = listOf(873, 994, 1115, 1235, 1356, 1477, 1597, 1718, 1839)
        val names = COPY_TYPES
        names.mapIndexed { i, n -> n to if (i < 9) Spot(line1[i], 285) else Spot(line1[i - 9], 370) }
    }

    /**
     * [second]: Nov 11 – second text recognition (Google ML Kit in the app) for numbers our own reader cannot
     * read reliably (see [Reread]). [note]: what it read again (for the log).
     */
    fun recognize(original: Image, second: SecondReader? = null, note: (String) -> Unit = {}): Screen {
        val b = original.toReference()
        var result = recognizeReference(b)
        // Nov 26: also when a message band is visible – its text says what it is (Reread.readMessage).
        if (second != null && (result.unreadable.isNotEmpty() || result.place in REQUERY_AT || result.notice != null)) {
            result = Reread.augment(result, b, original, second, note)
        }
        return if (original === b) result else convert(result, original.widthPx, original.heightPx)
    }

    /** Here the bot also asks when our own reader was only just sure ("Current Bid", SG balance). */
    private val REQUERY_AT = setOf(Place.BID, Place.MARKET)

    private fun recognizeReference(b: Image): Screen {
        // Nov 9 (field test 1.8): the expanded panel of the IH button was in the screenshot and covered the menu –
        // then recognize NOTHING (otherwise the bot might tap the panel instead of the game).
        // Nov 11: loading screen (all dark, golden star in the middle) – just wait, tap nothing.
        // Check this first: otherwise the dark screenshot would look like the gray panel of the IH button (nothing is tapped there either).
        if (isLoading(b)) return Screen(Place.LOADING)
        if (ihFieldInImage(b)) return Screen.UNKNOWN
        // Connection lost (Nov 9): lies on top of everything, any background.
        // Nov 22 (reconnect): the yellow Confirm button in the middle is part of the check ([isConnectionLost]) – offer it.
        if (isConnectionLost(b)) return Screen(Place.CONNECTION_LOST, buttons = mapOf(GameButton.CONFIRM to CONNECTION_CONFIRM))
        // First the secondary password window: it lies on top of the (darkened) Bid window.
        if (isSecondaryPasswordWindow(b)) return Screen(
            Place.SECONDARY_PASSWORD,
            buttons = mapOf(GameButton.PASSWORD_FIELD to Spot(1356, 630), GameButton.PASSWORD_OK to Spot(1528, 804)),
        )
        if (isBidWindow(b)) return bidWindowTap(b)
        if (isConfirmWindow(b)) return confirmWindowTap(b)
        if (!isAuctionHouseTop(b)) return Screen.UNKNOWN
        if (isFilterWindow(b)) return filterWindow(b)
        // Nov 22 (rate limit): the real "Operated too frequently" messages lay over the sort window (report images
        // 20-42-45_image_08 … _10, 21-46-15_image_03 … _05) – so the message is looked for here too.
        if (isSortWindow(b)) return Screen(
            Place.SORT,
            notice = notice(b),
            buttons = mapOf(
                GameButton.SORT_PRICE_ASC to Spot(1734, 381), GameButton.SORT_RANK_ASC to Spot(1734, 499),
                // Dec 1: "Buyout Price ↑" (measured on the PC instance 2712 x 1220, tapped there twice by hand)
                GameButton.SORT_BUYOUT_UP to Spot(1734, 615),
            ),
        )
        val arrowMarket = b.colorValue(422, 427).near(ARROW, 40)
        val arrowMine = b.colorValue(422, 488).near(ARROW, 40)
        val tabLeftYellow = b.colorValue(935, 200).near(YELLOW, 30)
        val tabRightYellow = b.colorValue(1320, 200).near(YELLOW, 30)
        val menu = mapOf(
            GameButton.MENU_AUCTION_MARKET to MENU_AUCTION_MARKET,
            GameButton.MENU_BIDDER_MARKET to MENU_BIDDER_MARKET,
            GameButton.MENU_MY_BIDS to MENU_MY_BIDS,
        )
        return when {
            arrowMarket && tabLeftYellow && b.colorValue(1320, 200).near(TAB_OFF, 30) &&
                b.colorValue(1688, 231).near(REFRESH_MARKET, 40) -> {
                val notice = notice(b)
                // Nov 9 (field test 1.9): read the rows even with a message ("Bidding successful …") – only the ones
                // under the band count as covered. For those the bot uses its remembered values and keeps bidding.
                val list = rows(b, LIST_TOP_MARKET, notice)
                val sg = sg(b)
                Screen(
                    Place.MARKET,
                    rows = list,
                    sg = sg,
                    unreadable = unreadableRows(b, list) + listOfNotNull(if (sg == null) unreadable(b, SG_FIELD, Font.SG, "sg", "top", 18) else null),
                    notice = notice,
                    sorting = sorting(b),
                    swipePath = Spot(1356, 1080) to Spot(1356, 520),
                    buttons = menu + mapOf(
                        GameButton.REFRESH to Spot(1688, 231),
                        GameButton.SORT to Spot(1895, 231),
                        GameButton.FILTER to Spot(2180, 231),
                        GameButton.TAB_BID to TAB_BID,
                    ),
                )
            }
            // Nov 23: the rows of "Items on Display" are read too (same cards; the time is "Display Phase ends in") – the bidding
            // bot ignores them, a read-only driver records them. Rows under a message count as covered, as in the list.
            arrowMarket && tabRightYellow -> notice(b).let { notice ->
                Screen(
                    Place.MARKET_DISPLAY, rows = rows(b, LIST_TOP_MARKET, notice), notice = notice,
                    buttons = menu + (GameButton.TAB_BID to TAB_BID),
                )
            }
            arrowMine && tabLeftYellow && b.colorValue(1976, 231).near(REFRESH_MY, 40) -> {
                val notice = notice(b)
                val list = if (notice == null) rows(b, LIST_TOP_MY) else emptyList()
                val counter = DigitReader.number(b, COUNTER_FIELD, Font.WHITE)
                Screen(
                    Place.MY_BIDS,
                    rows = list,
                    sg = sg(b),
                    ongoingBids = counter,
                    noBids = counter == 0 && list.isEmpty(),
                    // Nov 11: also report unreadable prices/remaining times – then the second text recognition asks again
                    // (here, after "-7", the bot decides whether to bid again or press the X).
                    unreadable = listOfNotNull(if (counter == null) unreadable(b, COUNTER_FIELD, Font.WHITE, "counter", "my-bids") else null) +
                        unreadableRows(b, list),
                    notice = notice,
                    buttons = menu + (GameButton.REFRESH to Spot(1976, 231)),
                )
            }
            // Nov 22 (rate limit): also over the empty auction house while the list reloads (20-42-45_image_11, 21-46-15_image_06).
            else -> Screen(Place.AUCTION_HOUSE_OTHER, notice = notice(b), buttons = menu)
        }
    }

    /**
     * Is the expanded panel of the IH button in the screenshot? It is a neutral dark gray (#202124, almost opaque) –
     * a color the game (warm tones, even when darkened) does not have. A grid in the left half of the image is
     * checked; if a large part of it is in this gray, the panel is in the screenshot.
     */
    internal fun ihFieldInImage(b: Image): Boolean {
        var gray = 0
        for (y in 300..1100 step 100) for (x in 100..1300 step 100) {
            val f = b.colorValue(x, y)
            if (f.r in 25..70 && f.g in 25..70 && f.b in 25..75 &&
                maxOf(f.r, f.g, f.b) - minOf(f.r, f.g, f.b) <= 10
            ) gray++
        }
        return gray >= IH_FIELD_MIN_POINTS
    }

    /** This many grid points (out of 117) must be in the gray of the IH panel. */
    private const val IH_FIELD_MIN_POINTS = 20

    // ---------- Recognizing pages ----------

    private fun isAuctionHouseTop(b: Image): Boolean =
        b.colorValue(700, 60).near(BAR, 30) && b.colorValue(420, 62).near(TITLE, 35)

    /**
     * Bid window. Nov 9 (field test 1.7): recognized ONLY by parts it always has – red X at the top
     * right, brown title bar, plus the yellow "Bid" button or the beige area below it.
     * NOT by the "Buyout Price" button: it is GRAY when there is no buyout ("Buyout Price: --") –
     * recognition failed on the phone because of that, and the bot never tapped "Bid".
     * If the window is darkened (confirm or password window on top), the X does not match.
     */
    private fun isBidWindow(b: Image): Boolean {
        if (!b.colorValue(2085, 108).near(X_BRIGHT, 40) || !b.colorValue(2109, 108).near(X_DARK, 40)) return false
        val title = listOf(1000, 1500, 1900).count { b.colorValue(it, 110).near(WINDOW_TITLE, 35) }
        if (title < 2) return false
        return bidButton(b) != null || b.colorValue(1200, 880).near(DIALOG_BEIGE, 30)
    }

    /**
     * The yellow "Bid" button in the Bid window: search vertically for the yellow stripe (on the phone y ≈ 637–726).
     * The search is left of the label (x = 1560); the button must also be yellow on the left and right.
     * null = not found (then the bot does not tap it).
     */
    internal fun bidButton(b: Image): Spot? {
        var start = -1
        var bestStart = -1
        var bestEnd = -1
        for (y in BID_SEARCH_TOP..BID_SEARCH_BOTTOM) {
            val yellow = b.colorValue(1560, y).near(YELLOW, 40)
            if (yellow && start < 0) start = y
            if ((!yellow || y == BID_SEARCH_BOTTOM) && start >= 0) {
                val end = if (yellow) y + 1 else y
                if (end - start > bestEnd - bestStart) {
                    bestStart = start
                    bestEnd = end
                }
                start = -1
            }
        }
        if (bestEnd - bestStart < 30) return null
        val center = (bestStart + bestEnd) / 2
        if (!b.colorValue(1520, center).near(YELLOW, 40) || !b.colorValue(1760, center).near(YELLOW, 40)) return null
        return Spot(1641, center)
    }

    /** Area where the "Bid" button is (below it the Buyout button would start at y ≈ 887). */
    private const val BID_SEARCH_TOP = 560
    private const val BID_SEARCH_BOTTOM = 840

    /**
     * Nov 22 (buyout): the "Buyout Price" button below the Bid button (real screenshots: y ≈ 887–981, x ≈ 1488–1797).
     * It is YELLOW only when the copy can be bought out; without a buyout ("Buyout Price: --") it is gray – then null.
     * Strict: a yellow stripe of at least [BUYOUT_MIN_HEIGHT] px left of the label (x = 1512) inside its own search area,
     * and yellow on the left and right edge too.
     */
    internal fun buyoutButton(b: Image): Spot? {
        var start = -1
        var bestStart = -1
        var bestEnd = -1
        for (y in BUYOUT_SEARCH_TOP..BUYOUT_SEARCH_BOTTOM) {
            val yellow = b.colorValue(1512, y).near(YELLOW, 40)
            if (yellow && start < 0) start = y
            if ((!yellow || y == BUYOUT_SEARCH_BOTTOM) && start >= 0) {
                val end = if (yellow) y + 1 else y
                if (end - start > bestEnd - bestStart) {
                    bestStart = start
                    bestEnd = end
                }
                start = -1
            }
        }
        if (bestEnd - bestStart < BUYOUT_MIN_HEIGHT) return null
        val center = (bestStart + bestEnd) / 2
        if (!b.colorValue(1500, center).near(YELLOW, 40) || !b.colorValue(1780, center).near(YELLOW, 40)) return null
        return Spot(1641, center)
    }

    private const val BUYOUT_SEARCH_TOP = 860
    private const val BUYOUT_SEARCH_BOTTOM = 1010
    private const val BUYOUT_MIN_HEIGHT = 60

    /** Nov 22 (buyout): "Buyout Price: 28" – only the number after the colon (the colon ends at x ≈ 1462). */
    val BUYOUT_PRICE_FIELD = Rectangle(1464, 790, 1640, 845)

    private fun isConfirmWindow(b: Image): Boolean =
        b.colorValue(1060, 780).near(ORANGE, 40) && b.colorValue(1400, 780).near(YELLOW, 35) &&
            b.colorValue(1785, 301).near(X_SMALL, 40)

    private fun isFilterWindow(b: Image): Boolean =
        b.colorValue(1356, 600).near(FILTER_BACKGROUND, 25) && b.colorValue(1167, 1018).near(YELLOW, 35) &&
            b.colorValue(1440, 1000).near(YELLOW, 35)

    /**
     * Nov 9: "Enter Secondary Password". Same template as the confirm window
     * (buttons in the same places), but YELLOW on the left ("Forgot Password" instead of the orange "Cancel")
     * and a white input field in the middle. Derived from the PC screenshot – not yet checked on the phone.
     */
    private fun isSecondaryPasswordWindow(b: Image): Boolean {
        fun white(x: Int, y: Int) = b.colorValue(x, y).let { it.r > 238 && it.g > 238 && it.b > 238 }
        // Nov 11 (test against the fake game): once the password is typed, there are dots on the left of the field –
        // then not every spot is white any more. It is enough if the field is white in at least 3 of 5 spots
        // (before, all 3 spots had to be white: after typing, the bot no longer recognized the window and
        // never tapped "Verify").
        val whitePoints = listOf(1250, 1356, 1460, 1500, 1540).count { white(it, 630) }
        return b.colorValue(1060, 780).near(YELLOW, 35) && b.colorValue(1400, 780).near(YELLOW, 35) &&
            whitePoints >= 3 && white(1460, 630) &&
            b.colorValue(1356, 712).near(DIALOG_BEIGE, 30)
    }

    /**
     * Nov 9: "Lost connection with game server." – same window template as the confirm window,
     * but only ONE yellow button exactly in the middle (where the confirm and password windows have a
     * beige gap), beige to its left and right, and an empty beige stripe above.
     * Derived from a PC screenshot – not yet checked on the phone.
     */
    /**
     * Nov 11: loading screen. The whole screen is strongly darkened (90 % of the grid points darker than
     * [LOADING_BRIGHT_MAX]), and a golden star in a ring glows in the middle (at least [LOADING_GOLD_MIN] golden
     * pixels). Measured on the screenshot testimages/loading-star.jpg: brightness 46, ~7000 golden pixels; all other
     * screenshots: brightness from 122.
     */
    internal fun isLoading(b: Image): Boolean {
        val bright = ArrayList<Int>()
        for (y in 20 until b.heightPx step 40) for (x in 20 until b.widthPx step 40) bright += b.colorValue(x, y).bright
        bright.sort()
        if (bright[bright.size * 9 / 10] >= LOADING_BRIGHT_MAX) return false
        var gold = 0
        var brightDifferent = 0
        for (y in 460..770) for (x in 1200..1520) {
            val f = b.colorValue(x, y)
            if (f.r > 200 && f.g > 140 && f.b < 90 && f.r >= f.g) gold++
            else if (f.bright > 170) brightDifferent++
        }
        return gold >= LOADING_GOLD_MIN && brightDifferent <= LOADING_BRIGHT_OTHER_MAX
    }

    private const val LOADING_BRIGHT_MAX = 90

    /**
     * Nov 11 (error report 19:33): the "Starry Gem Exchange" window was just opening (small, rest darkened)
     * and was taken for the loading screen – it has golden borders in the middle. Measured on all real screenshots:
     * loading screen ≥ 4500 golden pixels and at most ≈ 9000 other bright ones; the window ≈ 1750 golden and ≈ 47000
     * other bright ones. So at least 3000 golden and at most 25000 other bright pixels in the middle.
     */
    private const val LOADING_GOLD_MIN = 3000
    private const val LOADING_BRIGHT_OTHER_MAX = 25000

    /** Nov 22: the yellow Confirm button of the "Lost connection" window (checked yellow in [isConnectionLost]). */
    val CONNECTION_CONFIRM = Spot(1356, 795)

    private fun isConnectionLost(b: Image): Boolean =
        b.colorValue(1356, 795).near(YELLOW, 40) && b.colorValue(1300, 795).near(YELLOW, 40) && b.colorValue(1412, 795).near(YELLOW, 40) &&
            b.colorValue(1090, 795).near(DIALOG_BEIGE, 35) && b.colorValue(1622, 795).near(DIALOG_BEIGE, 35) &&
            b.colorValue(1356, 680).near(DIALOG_BEIGE, 35) && b.colorValue(1200, 680).near(DIALOG_BEIGE, 35)

    /**
     * Label of the sort button: "Price ↑" is one line (text in the middle),
     * "Awakened Tier ↑" two lines (text at the top and bottom, middle almost empty).
     * Dec 1: "Buyout Price ↑" is two lines too – but its top line starts further right: "Awakened" has dark letters at
     * x 1800–1838, "Buyout" none (measured 0.104 against 0.0 dark share, testimages market-buyout-sorted).
     */
    private fun sorting(b: Image): Sorting {
        fun darkShare(y0: Int, y1: Int, x0: Int = 1800, x1: Int = 1935): Double {
            var n = 0
            var t = 0
            for (y in y0 until y1) for (x in x0 until x1 step 2) {
                val f = b.colorValue(x, y)
                t++
                if (f.r < 120 && f.g < 90 && f.b < 70) n++
            }
            return n.toDouble() / t
        }
        val topY = darkShare(200, 214)
        val center = darkShare(222, 240)
        val twoLines = topY > 0.04 && center < 0.10
        val topLeft = if (twoLines) darkShare(200, 226, 1800, 1838) else 0.0
        return when {
            twoLines && topLeft > 0.04 -> Sorting.RANK
            twoLines && topLeft < 0.01 -> Sorting.BUYOUT
            twoLines -> Sorting.UNKNOWN
            center > 0.15 && topY < 0.02 -> Sorting.PRICE
            else -> Sorting.UNKNOWN
        }
    }

    /** How many characters are in a white price field? (Combine columns with dark points into blocks) */
    private fun fieldDigitCount(b: Image, x0: Int, x1: Int): Int? {
        if (b.colorValue(x1 - 6, 585).bright < 200) return null // no white field
        var blocks = 0
        var within = false
        for (x in x0 until x1) {
            var dark = false
            for (y in 556 until 614) if (b.colorValue(x, y).bright < 170) { dark = true; break }
            if (dark && !within) blocks++
            within = dark
        }
        return blocks
    }

    private fun isSortWindow(b: Image): Boolean =
        b.colorValue(1560, 300).near(SORT_BACKGROUND_1, 25) && b.colorValue(1900, 1040).near(SORT_BACKGROUND_2, 25) &&
            b.colorValue(1600, 700).near(SORT_BUTTON, 25)

    private fun bidWindowTap(b: Image): Screen {
        val current = DigitReader.number(b, CURRENT_BID_FIELD, Font.BRIGHT)
        val pattern = bidFieldPattern(b)
        val fieldRect = pattern?.takeIf { '?' !in it }?.toIntOrNull()
        return Screen(
            Place.BID,
            notice = notice(b),
            currentBidValue = current,
            // Nov 22 (buyout): "Buyout Price: N" (null when "--" or not readable).
            buyoutPrice = DigitReader.number(b, BUYOUT_PRICE_FIELD, Font.BRIGHT),
            // Nov 23 (review round 3): the number in the bid field – the amount "Bid" really bids.
            bidField = fieldRect,
            bidFieldPattern = pattern,
            // Nov 9: only offer the "Bid" button if it was really found.
            // Nov 22: the "Buyout Price" button only when it is yellow on this screenshot.
            buttons = listOfNotNull(
                bidButton(b)?.let { GameButton.BID to it },
                buyoutButton(b)?.let { GameButton.BUYOUT_PRICE to it },
                GameButton.CLOSE to Spot(2105, 108),
            ).toMap(),
            // Nov 23: an unreadable bid field goes into the learning images too (digits 2, 3, 6, 7 are not learned yet);
            // "Current Bid" in the name says what should be in the field (one more).
            unreadable = listOfNotNull(
                if (current == null) unreadable(b, CURRENT_BID_FIELD, Font.BRIGHT, "currentBidValue", "bid-window") else null,
                if (fieldRect == null && fieldWhite(b)) unreadable(b, BID_FIELD, Font.FIELD, "bidField", "bid-window_current-${current ?: "x"}") else null,
            ),
        )
    }

    /** "Current Bid: 53" – only the number after the colon. */
    val CURRENT_BID_FIELD = Rectangle(1438, 422, 1600, 480)

    /**
     * Nov 23 (review round 3: "the bot assumes the field holds Current Bid + 1"): the editable bid field between "−" and "+"
     * (white inside x 1512–1771, y 518–593 on the real screenshots; the number is left-aligned from x ≈ 1517, ~25 px high),
     * digit by digit – a learned digit where it is certain (distance at most [FIELD_THRESHOLD]), '?' for a digit that is there
     * but not learned yet (2, 3, 6, 7 – on the real images the nearest other digit is ≥ 0.2 away, the same digit ≤ 0.001).
     * Example "5?" for 53. So a raised field is often seen even when the whole
     * number is not readable ("58" instead of "53"). null = no white field (a message band lies over it), nothing in it, or
     * a piece of a digit lies next to the digits (lost digit) – the bot never guesses.
     */
    internal fun bidFieldPattern(b: Image): String? {
        if (!fieldWhite(b)) return null
        val z = DigitReader.decompose(b, BID_FIELD, Font.FIELD)
        if (z.glyphs.isEmpty() || z.glyphs.size > 7 || DigitReader.leftoversSuspicious(z)) return null
        // Narrower than a "1" (7–8 px): not a digit (e.g. a text cursor) – then nothing in the field counts.
        if (z.glyphs.any { it.widthPx < FIELD_MIN_WIDTH }) return null
        return z.glyphs.joinToString("") { g ->
            val (digit, distance) = DigitReader.compare(g, Font.FIELD) ?: ('?' to 1f)
            if (distance <= FIELD_THRESHOLD) digit.toString() else "?"
        }
    }

    /** Nov 23: a digit in the bid field counts only this close to a learned one (stricter than [DigitReader.THRESHOLD]). */
    const val FIELD_THRESHOLD = 0.03f
    private const val FIELD_MIN_WIDTH = 5

    /** Only the inside of the bid field (without its brown border). */
    val BID_FIELD = Rectangle(1513, 522, 1700, 592)

    /**
     * The bid field is white around the number (above and below it, and on the right where even a 7-digit number does
     * not reach). A message band over the window darkens it – then nothing in it is read.
     */
    private fun fieldWhite(b: Image): Boolean = FIELD_WHITE.all { (x, y) -> b.colorValue(x, y).bright > 235 }

    private val FIELD_WHITE = listOf(Spot(1516, 528), Spot(1600, 530), Spot(1700, 586), Spot(1560, 586), Spot(1755, 557))

    private fun confirmWindowTap(b: Image): Screen {
        val amount = confirmPrice(b)
        return Screen(
            Place.CONFIRM,
            confirmPrice = amount,
            buttons = mapOf(
                GameButton.CONFIRM to Spot(1528, 804),
                // Nov 9: "Cancel" (1182, 804) is never tapped – the window is closed with the red X.
                GameButton.CLOSE to Spot(1806, 301),
            ),
            // Learning image: the whole line "Starry Gems spent: 18" (the number is centered, shifted depending on its length).
            unreadable = listOfNotNull(
                if (amount == null) unreadable(b, CONFIRM_FIELD, Font.BROWN, "confirm", "confirm-window", 16) else null,
            ),
        )
    }

    /** "Bidding Items: 49" in My Biddings – only the number. */
    val COUNTER_FIELD = Rectangle(985, 312, 1080, 360)

    /**
     * "Starry Gems spent: 18" – the number is on the right, after the colon there is a gap (≈ 20 px),
     * between the digits only ≈ 4 px. The number = all blobs on the far right that are close together.
     * EACH of them must be recognized reliably, otherwise the number counts as not readable.
     * Nov 9 (field test 1.8): before, reading simply stopped at an unknown digit – 59 became 8,
     * the bot thought the bid was wrong and tapped Cancel (three times in a row).
     */
    internal fun confirmPrice(b: Image): Int? {
        val decomposed = DigitReader.decompose(b, CONFIRM_FIELD, Font.BROWN, minHeight = 16)
        val gl = decomposed.glyphs
        if (gl.isEmpty()) return null
        val number = ArrayList<Glyph>()
        for (g in gl.asReversed()) {
            val rightEdge = number.lastOrNull()
            if (rightEdge != null && rightEdge.x0 - g.x1 > DIGIT_GAP) break
            number += g
            if (number.size > 4) return null
        }
        // Nov 11: is there a broken-up piece next to/between the digits (lost digit)? Then not readable.
        if (DigitReader.leftoversSuspicious(DigitReader.Decomposition(number.asReversed(), decomposed.leftovers))) return null
        val text = StringBuilder()
        for (g in number.asReversed()) {
            val (z, d) = DigitReader.compare(g, Font.BROWN) ?: return null
            if (d > DigitReader.THRESHOLD) return null
            text.append(z)
        }
        return text.toString().toIntOrNull()
    }

    /** Area with "Starry Gems spent: 18" in the confirm window. */
    val CONFIRM_FIELD = Rectangle(1080, 596, 1700, 646)

    /** Largest gap between two digits of the same number (confirm window: ≈ 4 px; before the number ≈ 20 px). */
    private const val DIGIT_GAP = 12

    private fun filterWindow(b: Image): Screen {
        // Nov 11: the yellow border is only ≈ 5 px high (on the phone y-36 … y-32) – before, exactly ONE line
        // (y-36, the top border line) was checked; on the half-size report screenshot it missed. Now one
        // yellow point in y-38 … y-30 is enough (unselected fields have no yellow anywhere there, measured y-44 … y-28).
        fun yellowEdge(x: Int, y: Int) = (y - 38..y - 30).any { isYellowEdge(b.colorValue(x, it)) }
        val fields = FILTER_FIELDS.map { (name, p) ->
            FilterField(name, p, yellowEdge(p.x, p.y) && yellowEdge(p.x - 30, p.y))
        }
        return Screen(
            Place.FILTER,
            filterFields = fields,
            filterMinDigitCount = fieldDigitCount(b, 1025, 1282),
            filterMaxDigitCount = fieldDigitCount(b, 1433, 1688),
            buttons = mapOf(
                GameButton.FILTER_OK to Spot(1547, 1018),
                GameButton.FILTER_MIN to Spot(1153, 584),
                GameButton.FILTER_MAX to Spot(1559, 584),
            ),
        )
    }

    private fun isYellowEdge(f: ColorRgb) = f.r > 200 && f.g > 160 && f.b < 120

    // ---------- Message (dark band in the middle) ----------

    /**
     * Searches for the dark message band: one thin bright line at the top and one at the bottom,
     * equally wide, center at y ≈ 609.
     */
    fun notice(b: Image): Message? {
        data class Line(val y: Int, val from: Int, val deadline: Int)

        fun line(y: Int): Line? {
            var bestFrom = -1
            var bestTo = -1
            var from = -1
            var x = 520
            var spacing = 0
            var lastOne = -1
            while (x <= 2200) {
                val c = b.bright(x, y)
                val ok = c > b.bright(x, y - 4) + 45 && c > b.bright(x, y + 4) + 45
                if (ok) {
                    if (from < 0) from = x
                    lastOne = x
                    spacing = 0
                } else if (from >= 0) {
                    spacing += 6
                    if (spacing > 36) {
                        if (lastOne - from > bestTo - bestFrom) {
                            bestFrom = from; bestTo = lastOne
                        }
                        from = -1
                    }
                }
                x += 6
            }
            if (from >= 0 && lastOne - from > bestTo - bestFrom) {
                bestFrom = from; bestTo = lastOne
            }
            return if (bestTo - bestFrom >= 400) Line(y, bestFrom, bestTo) else null
        }

        var topY: Line? = null
        for (y in 470..560) {
            val l = line(y) ?: continue
            if (topY == null || l.deadline - l.from > topY.deadline - topY.from) topY = l
        }
        topY ?: return null
        var bottom: Line? = null
        for (y in 660..750) {
            val l = line(y) ?: continue
            if (bottom == null || l.deadline - l.from > bottom.deadline - bottom.from) bottom = l
        }
        bottom ?: return null
        val center = (topY.y + bottom.y) / 2
        if (center !in 585..635) return null
        if (kotlin.math.abs((topY.deadline - topY.from) - (bottom.deadline - bottom.from)) > 250) return null
        return Message(
            maxOf(topY.deadline - topY.from, bottom.deadline - bottom.from), yTop = topY.y, yBottom = bottom.y,
            // Nov 26: where the band is, so its text can be read (Reread).
            xFrom = minOf(topY.from, bottom.from), xTo = maxOf(topY.deadline, bottom.deadline),
        )
    }

    // ---------- Rows ----------

    private fun isCard(f: ColorRgb) = f.r > 215 && f.g > 195 && f.b > 165 && f.r - f.b in 25..70

    /** Top edges (inner side) of all fully visible cards. */
    fun cardsTop(b: Image, listTop: Int): List<Int> {
        val topY = ArrayList<Int>()
        var start = -1
        for (y in listTop until b.heightPx) {
            val card = isCard(b.colorValue(CARD_X, y))
            if (card && start < 0) start = y
            if ((!card || y == b.heightPx - 1) && start >= 0) {
                val end = if (card) y + 1 else y
                val h = end - start
                if (h >= 140) {
                    // Cut off at the top (scrolled): count from the bottom.
                    val t = if (h < CARD_HEIGHT - 2 && start <= listTop + 3) end - CARD_HEIGHT else start
                    topY += t
                }
                start = -1
            }
        }
        return topY
    }

    fun priceField(t: Int) = Rectangle(1856, t + 24, 2010, t + 68)
    fun buyoutField(t: Int) = Rectangle(1856, t + 81, 2010, t + 125)
    fun timeField(t: Int) = Rectangle(1265, t + 82, 1450, t + 126)
    fun valueField(t: Int, num: Int) = when (num) {
        0 -> Rectangle(1052, t + 12, 1160, t + 48)
        1 -> Rectangle(1052, t + 56, 1160, t + 92)
        else -> Rectangle(1052, t + 101, 1160, t + 137)
    }
    val SG_FIELD = Rectangle(1880, 30, 2052, 95)

    /**
     * All fully visible rows. If a message lies over the list, the rows under it count as covered
     * (without numbers – the bot uses what it remembered instead).
     */
    private fun rows(b: Image, listTop: Int, notice: Message? = null): List<Row> =
        cardsTop(b, listTop).map { t -> if (notice?.covered(t) == true) coveredRow(t) else row(b, t) }

    /** Nov 9 (field test 1.9): row under the message – nothing on it is reliably readable. Tapping still works. */
    private fun coveredRow(t: Int) = Row(
        topY = t, price = null, buyoutPrice = null, timeLeftSec = null, hasTimeLeft = false,
        stats = listOf(null, null, null), sign = Sign.NONE, performTap = Spot(1356, t + 60), covered = true,
    )

    /**
     * Nov 9 (field test 1.9: the price "47" was not read, the copy was skipped): numbers that ARE there
     * (blobs in the font color) but could not be read – for the learning images in the error report.
     */
    private fun unreadableRows(b: Image, rows: List<Row>): List<UnreadableNumber> {
        val list = ArrayList<UnreadableNumber>()
        for (z in rows) {
            if (z.covered) continue
            val k = "z${z.topY}_" + (z.id ?: "unknown")
            if (z.price == null) unreadable(b, priceField(z.topY), Font.WHITE, "price", k)?.let { list += it }
            if (z.buyoutPrice == null) unreadable(b, buyoutField(z.topY), Font.WHITE, "buyout", k, minStrokes = 2)?.let { list += it }
            if (z.hasTimeLeft && z.timeLeftSec == null) unreadable(b, timeField(z.topY), Font.GREEN, "time", k)?.let { list += it }
            z.stats.forEachIndexed { i, w ->
                if (w == null) unreadable(b, valueField(z.topY, i), Font.RED, "value${i + 1}", k, 16)?.let { list += it }
            }
        }
        return list
    }

    /**
     * Report a field as "unreadable" – but only if it really contains digit blobs ([minStrokes] of them;
     * "--" for the buyout are small dashes and do not count).
     */
    private fun unreadable(b: Image, r: Rectangle, font: Font, fieldRect: String, context: String, minHeight: Int = 14, minStrokes: Int = 1): UnreadableNumber? {
        val gl = DigitReader.glyphs(b, r, font, minHeight)
        if (gl.size < minStrokes) return null
        return UnreadableNumber(fieldRect, r.x0, r.y0, r.x1, r.y1, context)
    }

    fun row(b: Image, t: Int): Row {
        // Nov 11 (speed): find the blobs of the remaining time only ONCE (before: twice) – and from the cache.
        val timeReading = DigitReader.reading(b, timeField(t), Font.GREEN)
        val stamp = timeReading.readValue?.text
        val timeLeft = if (stamp != null && stamp.length == 6) {
            val h = stamp.substring(0, 2).toInt()
            val m = stamp.substring(2, 4).toInt()
            val s = stamp.substring(4, 6).toInt()
            if (m < 60 && s < 60) h * 3600 + m * 60 + s else null
        } else null
        val crossCenter = crossPoint(b, t)
        return Row(
            topY = t,
            price = DigitReader.number(b, priceField(t), Font.WHITE),
            buyoutPrice = DigitReader.number(b, buyoutField(t), Font.WHITE),
            timeLeftSec = timeLeft,
            hasTimeLeft = timeReading.blobs > 0,
            stats = (0..2).map { DigitReader.number(b, valueField(t, it), Font.RED, minHeight = 16) },
            sign = sign(b, t),
            outbidCross = crossCenter != null,
            tier = tier(b, t),
            performTap = Spot(1356, t + 60),
            crossPoint = crossCenter,
        )
    }

    /** Clock (I am in front) or hammer (outbid) on the right of the row. */
    fun sign(b: Image, t: Int): Sign {
        val cx = 2045
        val cy = t + 76
        var n = 0
        var ring = 0
        // Nov 11 (speed): read pixels directly instead of creating a ColorRgb object for each (same result).
        for (y in cy - 45..cy + 45) for (x in cx - 45..cx + 45) {
            val p = b.rgb(x, y)
            val r = p shr 16 and 0xFF
            val g = p shr 8 and 0xFF
            val bl = p and 0xFF
            if ((r * 30 + g * 59 + bl * 11) / 100 < 175 && r >= g && g >= bl - 10) {
                n++
                val d = hypot((x - cx).toDouble(), (y - cy).toDouble())
                if (d in 24.0..38.0) ring++
            }
        }
        if (n < 400) return Sign.NONE
        return if (ring.toFloat() / n >= 0.40f) Sign.CLOCK else Sign.HAMMER
    }

    /** Red cross at the top right of the card (My Biddings: outbid). */
    fun cross(b: Image, t: Int): Boolean = crossPoint(b, t) != null

    /**
     * Nov 11: center of the red X at the top right of the card (to dismiss it) – the center of the red area.
     * null = no X. On the reference screenshots it is at about (2298, top edge + 19). If the center is not where
     * the X has to be, it counts as NOT found (then nothing is tapped either).
     */
    fun crossPoint(b: Image, t: Int): Spot? {
        var red = 0
        var sx = 0L
        var sy = 0L
        for (y in t - 12..t + 45) for (x in 2262..2325) {
            val p = b.rgb(x, y)
            if ((p shr 16 and 0xFF) > 200 && (p shr 8 and 0xFF) < 100 && (p and 0xFF) < 90) {
                red++
                sx += x
                sy += y
            }
        }
        if (red < 40) return null
        val center = Spot((sx / red).toInt(), (sy / red).toInt())
        if (center.x !in CROSS_X_MIN..CROSS_X_MAX || center.y - t !in CROSS_DY_MIN..CROSS_DY_MAX) return null
        return center
    }

    /** Where the center of the red X may be (reference; x absolute, y relative to the top edge of the card). */
    private const val CROSS_X_MIN = 2275
    private const val CROSS_X_MAX = 2320
    private const val CROSS_DY_MIN = 0
    private const val CROSS_DY_MAX = 38

    /** Letter of the rank badge on the hero image, by its color: purple = C, green = B, red = A. */
    fun tier(b: Image, t: Int): Char? {
        var purple = 0
        var green = 0
        var red = 0
        for (y in t + 64..t + 88) for (x in 794..818) {
            val f = b.colorValue(x, y)
            when {
                f.b > f.g + 40 && f.r > f.g + 20 -> purple++
                f.g > f.r + 60 && f.g > f.b + 60 -> green++
                f.r > f.g + 90 && f.r > f.b + 70 -> red++
            }
        }
        val max = maxOf(purple, green, red)
        if (max < 60) return null
        return when (max) {
            purple -> 'C'
            green -> 'B'
            else -> 'A'
        }
    }

    /** Nov 25: six digits reach the green "+", which cuts the last one – then read it from its visible part. */
    fun sg(b: Image): Int? = DigitReader.number(b, SG_FIELD, Font.SG, minHeight = 18)
        ?: DigitReader.numberLastCutOff(b, SG_FIELD, Font.SG, minHeight = 18)

    // ---------- Converting to the real image size ----------

    private fun convert(s: Screen, widthPx: Int, heightPx: Int): Screen {
        fun p(q: Spot) = Spot(q.x * widthPx / Image.REF_WIDTH, q.y * heightPx / Image.REF_HEIGHT)
        return s.copy(
            imageWidth = widthPx,
            imageHeight = heightPx,
            rows = s.rows.map { it.copy(performTap = p(it.performTap), crossPoint = it.crossPoint?.let { k -> p(k) }) },
            buttons = s.buttons.mapValues { p(it.value) },
            filterFields = s.filterFields.map { it.copy(point = p(it.point)) },
            swipePath = s.swipePath?.let { (a, c) -> p(a) to p(c) },
            unreadable = s.unreadable.map {
                val a = p(Spot(it.x0, it.y0))
                val c = p(Spot(it.x1, it.y1))
                it.copy(x0 = a.x, y0 = a.y, x1 = c.x, y1 = c.y)
            },
        )
    }
}
