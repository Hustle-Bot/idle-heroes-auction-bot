package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Action
import io.github.hustlebot.ihauctionbot.core.AuctionBot
import io.github.hustlebot.ihauctionbot.core.BERLIN
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.FilterField
import io.github.hustlebot.ihauctionbot.core.COPY_TYPES
import io.github.hustlebot.ihauctionbot.core.GameButton
import io.github.hustlebot.ihauctionbot.core.Message
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.Sorting
import io.github.hustlebot.ihauctionbot.core.StopCondition
import io.github.hustlebot.ihauctionbot.core.SearchRule
import io.github.hustlebot.ihauctionbot.core.Sign
import io.github.hustlebot.ihauctionbot.core.Row
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.LocalDateTime

/**
 * Nov 23 (review: "unknown messages in the Bid window are tapped through"): in the Bid and confirm window only "Bidding
 * successful", "Bid Failure" and "-7" are known; any other band pauses the bot, and Bid is never tapped under it. Checked on
 * the real screenshots of the Bid window (testimages/) – with their real messages and with a synthetic band on top.
 */
class WindowMessageImagesTest {

    private val current = LocalDateTime.of(2026, 11, 23, 21, 0).atZone(BERLIN).toInstant()

    private fun tapped(e: Outcome): Spot = ((e as Outcome.Act).botAction as Action.Tap).point

    @Test
    fun `every real Bid or confirm window with a message shows one the bot knows - none of them pauses the bot`() {
        val folder = listOf(File("../testimages"), File("testimages"), File("idle-heroes-bot/testimages")).firstOrNull { it.isDirectory }
            .also { org.junit.jupiter.api.Assumptions.assumeTrue(it != null, "test screenshots are not public – skipped") }!!
        val names = folder.listFiles()!!.filter { it.isFile }.map { it.nameWithoutExtension } +
            File(folder, "reports").listFiles()!!.map { "reports/" + it.nameWithoutExtension }
        val window = names.map { it to Recognizer.recognize(TestImages.loadImage(it)) }.filter { it.second.place == Place.BID || it.second.place == Place.CONFIRM }
        val withMessage = window.filter { it.second.notice != null }
        // The real ones: "-7" (limit-50-status-7) and "Bid Failure" over the Bid window (report 19-39-28, images 01 and 02).
        assertTrue(withMessage.map { it.first }.containsAll(listOf("limit-50-status-7", "reports/19-39-28_image_01", "reports/19-39-28_image_02")), "$withMessage")
        for ((name, b) in withMessage) {
            val m = b.notice!!
            assertTrue(m.knownInWindow && !m.likeTooOften, "$name: $m")
        }
        assertTrue(window.size >= 10, "${window.map { it.first }}")
    }

    @Test
    fun `-7 in the real Bid window - handled exactly as before (limit, close with X), no pause`() {
        val log = ArrayList<String>()
        val bot = AuctionBot(
            listOf(SearchRule("C-", 20, 24, maxTimeLeftMin = 5)), StopCondition(), { Recognizer.recognize(TestImages.loadImage("limit-50-status-7")) },
            logger = { log += it },
        )
        assertTrue(bot.step(current) is Outcome.Wait)
        assertEquals(Spot(2105, 108), tapped(bot.step(current.plusMillis(300))))
        assertTrue(bot.bids.limitReported)
        assertNull(bot.tooOftenPauseUntil)
        assertEquals(0, bot.tooOftenMessages)
        assertTrue(log.none { it.startsWith("Unknown message") }, log.joinToString("\n"))
    }

    /**
     * The flow of the real Bid window test (RealImagesBotTest: B- row for 53, rule up to 54): filter, row, then the real
     * Bid window – here with a synthetic unknown band (1000 px, over the Bid button) on some images.
     */
    @Test
    fun `real Bid window with on unknown band on top - pause, no tap while it is there, Bid for 54 once it is gone`() {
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
        val real = Recognizer.recognize(TestImages.loadImage("bid-window-b-without-buyout-1"))
        assertEquals(Place.BID, real.place)
        assertNull(real.notice)
        val bidPoint = real.button(GameButton.BID)
        assertNotNull(bidPoint)
        val foreign = real.copy(notice = Message(1000, yTop = 537, yBottom = 681), buttons = real.buttons - GameButton.BID)

        val sequence = ArrayDeque(listOf(market, filter, filter, market, market))
        var picture: Screen? = null
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus), StopCondition(), { picture ?: sequence.removeFirst() }, logger = { log += it })
        assertEquals(Spot(2180, 231), tapped(bot.step(current)), "filter")
        bot.step(current)
        bot.inputResult(true)
        assertEquals(Spot(1547, 1018), tapped(bot.step(current)), "Confirm")
        bot.step(current.plusSeconds(7))
        assertEquals("B-", bot.filterTier)
        assertEquals(Spot(1356, 374), tapped(bot.step(current.plusSeconds(7))), "tap row 53")

        // The real Bid window: first image, then the unknown band lies over it for 5 s (the pause is 3 s).
        picture = real
        assertTrue(bot.step(current.plusMillis(7500)) is Outcome.Wait)
        picture = foreign
        var t = current.plusMillis(7900)
        while (t.isBefore(current.plusMillis(12_900))) {
            val e = bot.step(t)
            assertTrue(e is Outcome.Wait, "$t: $e – ${log.takeLast(3)}")
            t = t.plusMillis(400)
        }
        assertTrue(log.contains("Unknown message over the Bid window (width 1000) – not tapping through it, waiting 3 s"), log.joinToString("\n"))
        // Gone: Bid for 54 at the button found on the real image.
        picture = real
        val e = bot.step(t)
        assertEquals(bidPoint, tapped(e), "$e – ${log.takeLast(3)}")
        // Nov 23 (review round 3): the real image shows "54" in the bid field – checked before the tap.
        assertEquals("Bid for 54 SG (bid field 54 checked)", (e as Outcome.Act).botAction.reason)
        assertEquals(1, bot.bidFieldChecked)
    }
}
