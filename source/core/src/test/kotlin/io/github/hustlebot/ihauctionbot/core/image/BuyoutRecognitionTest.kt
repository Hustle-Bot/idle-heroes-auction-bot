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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

/**
 * Nov 22 (buyout): the "Buyout Price: N" field and the "Buyout Price" button in the Bid window, checked on the real
 * screenshots. With a buyout the button is yellow (y ≈ 887–981); without one it is gray and the field shows "--".
 */
class BuyoutRecognitionTest {

    @Test
    fun `Bid window with buyout - price 28 read, yellow Buyout button found below the Bid button`() {
        val b = Recognizer.recognize(TestImages.loadImage("bid-window"))
        assertEquals(Place.BID, b.place)
        assertEquals(28, b.buyoutPrice)
        assertNotNull(b.button(GameButton.BUYOUT_PRICE), "Buyout button")
        val button = b.button(GameButton.BUYOUT_PRICE)!!
        assertEquals(1641, button.x)
        assertTrue(button.y in 900..970, "Buyout button y=${button.y}")
        val bid = b.button(GameButton.BID)!!
        assertTrue(bid.y < 800 && button.y - bid.y > 150, "Bid ${bid.y}, Buyout ${button.y}")
        // The Current Bid field is unchanged.
        assertEquals(18, b.currentBidValue)
    }

    @Test
    fun `Bid window without buyout - gray button, no buyout price, Bid works as before`() {
        for (name in listOf("bid-window-b-without-buyout-1", "bid-window-b-without-buyout-2", "bid-window-b-without-buyout-3")) {
            val b = Recognizer.recognize(TestImages.loadImage(name))
            assertEquals(Place.BID, b.place, name)
            assertNull(b.button(GameButton.BUYOUT_PRICE), "$name: gray button is not offered")
            assertNull(b.buyoutPrice, "$name: \"--\" is not a price")
            assertNotNull(b.button(GameButton.BID), name)
        }
    }

    @Test
    fun `only Bid windows offer a Buyout button`() {
        for (name in listOf("market-c-minus", "confirm-17", "filter-window", "my-bids-43", "loading", "sort-window")) {
            val b = Recognizer.recognize(TestImages.loadImage(name))
            assertNull(b.button(GameButton.BUYOUT_PRICE), name)
        }
        // The "-7" screenshot is a Bid window of a copy WITH buyout: the button is yellow there (the toast lies over Bid).
        val limit = Recognizer.recognize(TestImages.loadImage("limit-50-status-7"))
        assertEquals(Place.BID, limit.place)
        assertNotNull(limit.button(GameButton.BUYOUT_PRICE))
    }

    // ---------- Nov 22: recognition + bot together on the real Bid windows ----------

    private val current = LocalDateTime.of(2026, 11, 22, 23, 0).atZone(BERLIN).toInstant()

    private fun tapped(e: Outcome): Spot = ((e as Outcome.Act).botAction as Action.Tap).point

    /**
     * Bidding list (synthetic: one row with [price] and buyout [buyoutAmount]) → filter → back in the list → the bot opens the row;
     * then the real screenshot [imageName] as the Bid window. Returns the row tap and the bot's results on the Bid window.
     */
    private fun session(rule: SearchRule, price: Int, buyoutAmount: Int?, tier: Char, imageName: String): Pair<Outcome.Act, List<Outcome>> {
        val row = Row(
            topY = 314, price = price, buyoutPrice = buyoutAmount, timeLeftSec = 120, hasTimeLeft = true,
            stats = listOf(3151, 2502, 38), sign = Sign.NONE, tier = tier, performTap = Spot(1356, 374),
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
            filterFields = COPY_TYPES.mapIndexed { i, n -> FilterField(n, Spot(800 + i * 100, 285), n == rule.copyTier) },
            filterMinDigitCount = rule.minPrice.toString().length, filterMaxDigitCount = rule.maxPrice.toString().length,
            buttons = mapOf(GameButton.FILTER_OK to Spot(1547, 1018), GameButton.FILTER_MIN to Spot(1153, 584), GameButton.FILTER_MAX to Spot(1559, 584)),
        )
        val sequence = ArrayDeque(listOf(market, filter, filter, market, market))
        var realImage: Screen? = null
        val bot = AuctionBot(listOf(rule), StopCondition(), { realImage ?: sequence.removeFirst() }, buyoutOn = true)
        assertEquals(Spot(2180, 231), tapped(bot.step(current)), "filter")
        bot.step(current)
        bot.inputResult(true)
        assertEquals(Spot(1547, 1018), tapped(bot.step(current)), "Confirm")
        bot.step(current.plusSeconds(7))
        assertEquals(rule.copyTier, bot.filterTier)
        val rowTapped = bot.step(current.plusSeconds(7)) as Outcome.Act
        assertEquals(Spot(1356, 374), (rowTapped.botAction as Action.Tap).point, "tap the row")
        realImage = Recognizer.recognize(TestImages.loadImage(imageName))
        val after = ArrayList<Outcome>()
        for (i in 0 until 12) {
            val e = bot.step(current.plusMillis(7500L + i * 400L))
            after += e
            if (e is Outcome.Act) break // after a tap the game would show something else
        }
        return rowTapped to after
    }

    @Test
    fun `real Bid window with buyout 28 - buyout on, maximum 30 - the bot taps the yellow Buyout button, never Bid`() {
        val (row, after) = session(SearchRule("C-", 10, 24, maxTimeLeftMin = 5, buyoutMax = 30), 18, 28, 'C', "bid-window")
        assertTrue(row.botAction.reason.startsWith("buyout"), row.botAction.reason)
        val tap = after.last() as Outcome.Act
        val p = tapped(tap)
        assertEquals(1641, p.x)
        assertTrue(p.y in 900..970, "Buyout button y=${p.y}")
        assertTrue(tap.botAction.reason.startsWith("Buyout for 28 SG"), tap.botAction.reason)
    }

    @Test
    fun `real Bid window with buyout 28 - maximum 27 - normal bid, the Buyout button is not touched`() {
        val (row, after) = session(SearchRule("C-", 10, 24, maxTimeLeftMin = 5, buyoutMax = 27), 18, 28, 'C', "bid-window")
        assertTrue(row.botAction.reason.startsWith("bid"), row.botAction.reason)
        val p = tapped(after.last())
        assertEquals(1641, p.x)
        assertTrue(p.y in 640..720, "Bid button y=${p.y}")
    }

    @Test
    fun `real Bid window without buyout (gray) - list said buyout - closed with the X, no Buyout, no Bid`() {
        for (name in listOf("bid-window-b-without-buyout-1", "bid-window-b-without-buyout-2", "bid-window-b-without-buyout-3")) {
            val (row, after) = session(SearchRule("B-", 10, 54, maxTimeLeftMin = 5, buyoutMax = 60), 53, 55, 'B', name)
            assertTrue(row.botAction.reason.startsWith("buyout"), row.botAction.reason)
            assertEquals(Spot(2105, 108), tapped(after.last()), "$name: red X – $after")
        }
    }
}
