package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Action
import io.github.hustlebot.ihauctionbot.core.AuctionBot
import io.github.hustlebot.ihauctionbot.core.BERLIN
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.FilterField
import io.github.hustlebot.ihauctionbot.core.COPY_TYPES
import io.github.hustlebot.ihauctionbot.core.GameButton
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.Sorting
import io.github.hustlebot.ihauctionbot.core.StopCondition
import io.github.hustlebot.ihauctionbot.core.SearchRule
import io.github.hustlebot.ihauctionbot.core.Sign
import io.github.hustlebot.ihauctionbot.core.Row
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

/**
 * Nov 23 (review round 3: "the bot assumes the bid field holds Current Bid + 1"): the editable bid field of the Bid window
 * ("54" next to "Current Bid: 53") – read on the real screenshots, and what the bot does with it. For a field that is NOT
 * Current Bid + 1 there is no real screenshot, so those fields are put together from real digits of real screenshots
 * (bid field and filter price fields – same font).
 */
class BidFieldImagesTest {

    private val current = LocalDateTime.of(2026, 11, 23, 21, 0).atZone(BERLIN).toInstant()

    @AfterEach
    fun back() {
        DigitReader.templatesSource = { DigitTemplates.forFont(it) }
        DigitReader.clearCache()
    }

    @Test
    fun `real Bid windows - the bid field reads Current Bid + 1, nothing under the -7 band`() {
        for ((name, fieldRect) in listOf("bid-window" to 19, "bid-window-b-without-buyout-1" to 54, "bid-window-b-without-buyout-2" to 54, "bid-window-b-without-buyout-3" to 54)) {
            val s = Recognizer.recognize(TestImages.loadImage(name))
            assertEquals(fieldRect, s.bidField, name)
            assertEquals(fieldRect.toString(), s.bidFieldPattern, name)
            assertEquals(s.currentBidValue!! + 1, s.bidField, "$name: Current Bid + 1")
            assertTrue(s.unreadable.none { it.fieldRect == "bidField" }, "$name: ${s.unreadable}")
        }
        // The "-7" band lies over the field: nothing is read there (and no learning image).
        val minus7 = Recognizer.recognize(TestImages.loadImage("limit-50-status-7"))
        assertNull(minus7.bidField)
        assertNull(minus7.bidFieldPattern)
        assertTrue(minus7.unreadable.none { it.fieldRect == "bidField" }, "${minus7.unreadable}")
    }

    /**
     * The real digits of the field font: on the real screenshots the same digit is at most 0.001 away from its template, the
     * nearest OTHER digit at least 0.2 ([Recognizer.FIELD_THRESHOLD] = 0.03 lies in between). Left out one at a time, a digit is
     * never read as another one – so the digits not learned yet (2, 3, 6, 7) show as '?', not as a wrong number.
     */
    @Test
    fun `cross-check - a digit of the bid field that what not learned is never read as another one`() {
        val samples = listOf(
            Triple(TestImages.loadImage("bid-window"), Recognizer.BID_FIELD, "19"),
            Triple(TestImages.loadImage("bid-window-b-without-buyout-1"), Recognizer.BID_FIELD, "54"),
            Triple(TestImages.loadImage("filter-window"), DigitLearning.FILTER_MIN_TEXT, "10"),
            Triple(TestImages.loadImage("filter-window"), DigitLearning.FILTER_MAX_TEXT, "18"),
        )
        val allEntries = DigitTemplates.forFont(Font.FIELD)
        assertEquals("014589", allEntries.map { it.sign }.distinct().joinToString(""), "learned digits of the field font")
        for (gone in "014589") {
            DigitReader.templatesSource = { s -> if (s == Font.FIELD) allEntries.filter { it.sign != gone } else DigitTemplates.forFont(s) }
            for ((picture, fieldRect, text) in samples) {
                val gl = DigitReader.glyphs(picture, fieldRect, Font.FIELD)
                assertEquals(text.length, gl.size, "$text: blobs")
                gl.forEachIndexed { i, g ->
                    val (digit, distance) = DigitReader.compare(g, Font.FIELD)!!
                    if (text[i] == gone) {
                        assertTrue(distance > 0.15f, "without $gone: '${text[i]}' of $text is $digit at $distance – too close")
                    } else {
                        assertEquals(text[i], digit, "without $gone: $text")
                        assertTrue(distance < 0.005f, "without $gone: '${text[i]}' of $text at $distance")
                    }
                }
            }
            // The real Bid windows: the left-out digit shows as '?', the others stay.
            assertEquals("19".map { if (it == gone) '?' else it }.joinToString(""), Recognizer.bidFieldPattern(TestImages.loadImage("bid-window")), "without $gone")
            assertEquals("54".map { if (it == gone) '?' else it }.joinToString(""), Recognizer.bidFieldPattern(TestImages.loadImage("bid-window-b-without-buyout-1")), "without $gone")
        }
    }

    // ---------------- Bid windows with another number in the field (real digits, put together) ----------------

    /** A real digit: where it is on which screenshot (x range, top edge of the digit). */
    private class Digit(val picture: String, val x0: Int, val x1: Int, val topY: Int)

    private val digits = mapOf(
        '5' to Digit("bid-window-b-without-buyout-1", 1520, 1535, 542),
        '4' to Digit("bid-window-b-without-buyout-1", 1539, 1560, 542),
        '1' to Digit("bid-window", 1517, 1524, 543),
        '9' to Digit("bid-window", 1529, 1546, 543),
        '0' to Digit("filter-window", 1040, 1059, 572),
        '8' to Digit("filter-window", 1447, 1464, 571),
    )

    /**
     * The real Bid window bid-window-b-without-buyout-1 (Current Bid 53) with [text] in the bid field, made of the real digits
     * above; 'S' = a mirrored 5 (a digit shape the bot has not learned, like 2, 3, 6, 7).
     */
    private fun withField(text: String): Image {
        val base = TestImages.loadImage("bid-window-b-without-buyout-1")
        val px = base.pixel.copyOf()
        for (y in 524..590) for (x in 1514..1700) px[y * base.widthPx + x] = 0xFFFFFFFF.toInt()
        var x = 1520
        for (c in text) {
            val z = digits[if (c == 'S') '5' else c]!!
            val q = TestImages.loadImage(z.picture)
            val widthPx = z.x1 - z.x0 + 1
            for (dy in -3..28) for (dx in 0 until widthPx) {
                val qx = if (c == 'S') z.x1 - dx else z.x0 + dx
                px[(542 + dy) * base.widthPx + x + dx] = q.pixel[(z.topY + dy) * q.widthPx + qx]
            }
            x += widthPx + 4
        }
        return Image(base.widthPx, base.heightPx, px)
    }

    @Test
    fun `put-together fields are read like the real ones - learned digits, '?' for a shape not learned`() {
        for ((text, pattern) in listOf("54" to "54", "55" to "55", "59" to "59", "540" to "540", "45" to "45", "5S" to "5?", "S4" to "?4")) {
            val s = Recognizer.recognize(withField(text))
            assertEquals(Place.BID, s.place, text)
            assertEquals(53, s.currentBidValue, text)
            assertEquals(pattern, s.bidFieldPattern, text)
            assertEquals(pattern.takeIf { '?' !in it }?.toInt(), s.bidField, text)
        }
    }

    /**
     * The flow of the real Bid window test (B- row for 53, rule up to 54): filter, row, then the real Bid window with [fieldRect]
     * in the bid field. Returns the bot's action on the first steady screenshot of the window, and the log.
     */
    private fun bidWindowWith(fieldRect: String): Triple<Outcome, AuctionBot, List<String>> {
        val bMinus = SearchRule("B-", 10, 54, maxTimeLeftMin = 5)
        val row = Row(
            topY = 314, price = 53, buyoutPrice = null, timeLeftSec = 120, hasTimeLeft = true,
            stats = listOf(3151, 2502, 38), sign = Sign.NONE, tier = 'B', performTap = Spot(1356, 374),
        )
        val menu = mapOf(
            GameButton.MENU_AUCTION_MARKET to Spot(321, 342), GameButton.MENU_BIDDER_MARKET to Spot(321, 427),
            GameButton.MENU_MY_BIDS to Spot(321, 488),
        )
        val market = Screen(
            Place.MARKET, rows = listOf(row), sg = 5742, sorting = Sorting.RANK,
            buttons = menu + mapOf(GameButton.REFRESH to Spot(1688, 231), GameButton.SORT to Spot(1895, 231), GameButton.FILTER to Spot(2180, 231)),
            swipePath = Spot(1356, 1080) to Spot(1356, 520),
        )
        val filter = Screen(
            Place.FILTER,
            filterFields = COPY_TYPES.mapIndexed { i, n -> FilterField(n, Spot(800 + i * 100, 285), n == "B-") },
            filterMinDigitCount = 2, filterMaxDigitCount = 2,
            buttons = mapOf(GameButton.FILTER_OK to Spot(1547, 1018), GameButton.FILTER_MIN to Spot(1153, 584), GameButton.FILTER_MAX to Spot(1559, 584)),
        )
        val sequence = ArrayDeque(listOf(market, filter, filter, market, market))
        var picture: Screen? = null
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus), StopCondition(), { picture ?: sequence.removeFirst() }, logger = { log += it })
        bot.step(current)
        bot.step(current)
        bot.inputResult(true)
        bot.step(current)
        bot.step(current.plusSeconds(7))
        assertEquals("B-", bot.filterTier)
        val rowTapped = bot.step(current.plusSeconds(7)) as Outcome.Act
        assertEquals(Spot(1356, 374), (rowTapped.botAction as Action.Tap).point, "tap row 53")
        picture = Recognizer.recognize(withField(fieldRect))
        // First image of the window: never decided on (still opening) – then the steady one.
        assertTrue(bot.step(current.plusMillis(7500)) is Outcome.Wait, fieldRect)
        return Triple(bot.step(current.plusMillis(7900)), bot, log)
    }

    @Test
    fun `bid field higher than Current Bid + 1 - never tap Bid, close the window with the X, never + or −`() {
        // "55"/"59": one tap on "+" or more; "540": a digit more; "?5": a digit not learned and a learned one that does not fit.
        for (fieldRect in listOf("55", "59", "540", "S5")) {
            val (e, bot, log) = bidWindowWith(fieldRect)
            val tap = (e as Outcome.Act).botAction as Action.Tap
            assertEquals(Spot(2105, 108), tap.point, "$fieldRect: the red X – ${tap.reason}")
            assertTrue(tap.reason.startsWith("close Bid window (bid field "), "$fieldRect: ${tap.reason}")
            assertEquals(1, bot.bidFieldWrong, fieldRect)
            assertTrue(log.any { it.startsWith("Bid field shows ") && it.contains("instead of 54 SG (Current Bid 53") && it.contains("never correcting") }, "$fieldRect: $log")
            assertTrue(log.any { it.startsWith("Row 3151-2502-38: not opening again") }, "$fieldRect: $log")
        }
    }

    @Test
    fun `bid field Current Bid + 1, only partly readable or lower - Bid as before, and the log says so`() {
        for ((fieldRect, text) in listOf(
            "54" to "Bid for 54 SG (bid field 54 checked)",
            "5S" to "Bid for 54 SG (bid field \"5?\" fits, not fully readable)",
            "S4" to "Bid for 54 SG (bid field \"?4\" fits, not fully readable)",
            "45" to "Bid for 54 SG (bid field 45 SG, lower)",
        )) {
            val (e, bot, log) = bidWindowWith(fieldRect)
            val tap = (e as Outcome.Act).botAction as Action.Tap
            assertEquals(text, tap.reason, fieldRect)
            assertEquals(1641, tap.point.x, "$fieldRect: the Bid button")
            assertEquals(0, bot.bidFieldWrong, fieldRect)
            assertEquals(if (fieldRect == "54") 1 else 0, bot.bidFieldChecked, fieldRect)
            if (fieldRect == "45") assertTrue(log.any { it.startsWith("Bid field shows 45 SG, Current Bid 53 – lower than 54 SG") }, "$log")
        }
    }
}
