package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Action
import io.github.hustlebot.ihauctionbot.core.AuctionBot
import io.github.hustlebot.ihauctionbot.core.BERLIN
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.FilterField
import io.github.hustlebot.ihauctionbot.core.BidManager
import io.github.hustlebot.ihauctionbot.core.COPY_TYPES
import io.github.hustlebot.ihauctionbot.core.LONG_TAP_MS
import io.github.hustlebot.ihauctionbot.core.GameButton
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.Sorting
import io.github.hustlebot.ihauctionbot.core.StopCondition
import io.github.hustlebot.ihauctionbot.core.SearchRule
import io.github.hustlebot.ihauctionbot.core.Sign
import io.github.hustlebot.ihauctionbot.core.Row
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

/** Recognition + bot together on real screenshots: does the bot tap the right spots? */
class RealImagesBotTest {

    private val current = LocalDateTime.of(2026, 11, 8, 23, 0).atZone(BERLIN).toInstant()
    private val rule = SearchRule("C-", 20, 24, maxTimeLeftMin = 5)

    private fun tapped(e: Outcome): Spot = ((e as Outcome.Act).botAction as Action.Tap).point

    private fun input(e: Outcome): Action.EnterText = (e as Outcome.Act).botAction as Action.EnterText

    @Test
    fun `start - open filter, C- is selected, fill in price fields, confirm, sort order is already right`() {
        val images = ArrayDeque(
            listOf("market-short-before-end", "filter-window", "filter-window", "market-short-before-end", "market-short-before-end"),
        )
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage(images.removeFirst())) })
        assertEquals(Spot(2180, 231), tapped(bot.step(current)), "filter button")
        // Nov 9: price fields – left the min price, right the max price of the rule – in ONE sequence (speed).
        val sequence = (bot.step(current) as Outcome.Act).botAction as Action.Series
        val inputs = sequence.steps.filterIsInstance<Action.EnterText>()
        assertEquals(2, sequence.steps.size, "C- is already selected – only the two price fields")
        assertEquals(Spot(1153, 584), inputs[0].fieldRect)
        assertEquals("20", inputs[0].text)
        assertEquals(Spot(1559, 584), inputs[1].fieldRect)
        assertEquals("24", inputs[1].text)
        bot.inputResult(true)
        // Checked on the next image (C- selected, two characters per field) → Confirm.
        assertEquals(Spot(1547, 1018), tapped(bot.step(current)), "Confirm")
        // Nov 12: the test image of the list is the same as before the filter tap – so shortly afterwards it would count as old.
        val later = current.plusSeconds(7)
        bot.step(later) // list shows C (purple badge) → filter counts as set
        assertEquals("C-", bot.filterTier)
        // Sort order is already Awakened Tier ↑ → do not change it.
        // Nov 9 (field test 1.10/1.11): NOT to My Biddings (only after "-7") – carry on right away in the list.
        val after = bot.step(later)
        assertTrue(after is Outcome.Act, "$after")
        assertFalse((after as Outcome.Act).botAction.reason.startsWith("My Biddings"), after.botAction.reason)
        assertTrue(after.botAction.let { it !is Action.Tap || it.point != Spot(321, 488) }, "did not tap My Biddings")
    }

    @Test
    fun `list sorted by price - switch to Awakened Tier`() {
        val images = ArrayDeque(listOf("market-unsortiert", "sort-window", "sort-window"))
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage(images.removeFirst())) })
        // First it wants to set the filter; here only check the sort order: sort window → "Awakened Tier ↑".
        bot.step(current)
        // Nov 9 (field test 1.9: 4 taps needed): let it open fully first, then tap a bit longer.
        assertTrue(bot.step(current) is Outcome.Wait, "let the sort window open fully first")
        val e = bot.step(current.plusMillis(300))
        assertEquals(Spot(1734, 499), tapped(e), "Awakened Tier ↑")
        assertEquals(LONG_TAP_MS, ((e as Outcome.Act).botAction as Action.Tap).durationMs, "longer tap")
    }

    @Test
    fun `status -7 in the real Bid window - remember the limit and close with X`() {
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage("limit-50-status-7")) })
        // Nov 11: first image → do not tap the X at the top yet; on the second (window steady), yes.
        assertTrue(bot.step(current) is Outcome.Wait)
        assertEquals(Spot(2105, 108), tapped(bot.step(current.plusMillis(300))))
        assertTrue(bot.bids.limitReported)
    }

    /**
     * Nov 11 (emulator test, real app): after "Confirm" the screenshot still showed the filter window for 1–2 s. The bot entered
     * the prices again – the taps landed in the market and in the Bid window. Now: wait, tap nothing.
     */
    @Test
    fun `after Confirm the screenshot quietFor shows the filter window - tap nothing, wait`() {
        val images = ArrayDeque(
            listOf("market-short-before-end", "filter-window", "filter-window", "filter-window", "filter-window", "market-short-before-end"),
        )
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage(images.removeFirst())) })
        var t = current
        assertEquals(Spot(2180, 231), tapped(bot.step(t)), "filter button")
        assertTrue((bot.step(t) as Outcome.Act).botAction is Action.Series)
        bot.inputResult(true)
        assertEquals(Spot(1547, 1018), tapped(bot.step(t)), "Confirm")
        // The screenshot lags behind: the filter window twice more (0.9 s and 1.8 s after Confirm) – never tap.
        repeat(2) {
            t = t.plusMillis(900)
            val e = bot.step(t)
            assertTrue(e is Outcome.Wait, "$e")
        }
        t = current.plusSeconds(7) // the same list test image as before the filter tap – only after this does it not count as old
        bot.step(t) // list shows C → filter set
        assertEquals("C-", bot.filterTier)
    }

    @Test
    fun `foreign confirm window (real image) - red X, never Cancel`() {
        // Nov 9 (field test 1.8): the bot never taps "Cancel" (1182, 804).
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage("confirm-18")) })
        assertEquals(Spot(1806, 301), tapped(bot.step(current)))
    }

    @Test
    fun `market with expanded IH panel (real image) - tap nothing`() {
        // Nov 9 (field test 1.8): otherwise the bot took it for "other auction house page" and tapped into the menu on the left.
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage("market-with-ih-field")) })
        repeat(3) { assertTrue(bot.step(current) is Outcome.Unsure) }
    }

    @Test
    fun `other auction house page - back to the Auction Market`() {
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage("empfohlen")) })
        assertEquals(Spot(321, 342), tapped(bot.step(current)))
    }

    @Test
    fun `tab Items on Display - back to Items for Bidding`() {
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage("market-display")) })
        assertEquals(Spot(935, 228), tapped(bot.step(current)))
    }

    /**
     * Nov 9 (field test 1.7): B- row for 53 tapped, Bid window without buyout opened – the bot did
     * NOT tap "Bid" (window not recognized). Now: rule B- filter 10–54, Current Bid 53 ≤ 54
     * → "Bid" for 54 at the position where the button was found. Both images saved by the bot itself.
     */
    @Test
    fun `real Bid window without buyout - bot taps Bid for 54`() {
        for (name in listOf("bid-window-b-without-buyout-1", "bid-window-b-without-buyout-2", "bid-window-b-without-buyout-3")) {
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
            var realImage: Screen? = null
            val bot = AuctionBot(listOf(bMinus), StopCondition(), { realImage ?: sequence.removeFirst() })
            assertEquals(Spot(2180, 231), tapped(bot.step(current)), "$name: filter")
            val f = (bot.step(current) as Outcome.Act).botAction as Action.Series
            assertEquals(listOf("10", "54"), f.steps.filterIsInstance<Action.EnterText>().map { it.text })
            bot.inputResult(true)
            assertEquals(Spot(1547, 1018), tapped(bot.step(current)), "$name: Confirm")
            // Nov 12: the same list as before the filter tap – only after [Pace.oldImageMs] does it no longer count as old.
            bot.step(current.plusSeconds(7)) // filter checked (green B badges)
            assertEquals("B-", bot.filterTier)
            // Nov 9 (field test 1.10/1.11): no detour to My Biddings – the row right away.
            val rowTapped = bot.step(current.plusSeconds(7)) as Outcome.Act
            assertEquals(Spot(1356, 374), (rowTapped.botAction as Action.Tap).point, "$name: tap row 53")
            assertTrue(rowTapped.botAction.reason.contains("54 SG"), rowTapped.botAction.reason)

            // Now the real image from the phone.
            val real = Recognizer.recognize(TestImages.loadImage(name))
            realImage = real
            assertEquals(Place.BID, real.place, "$name: recognized as Bid window")
            assertEquals(53, real.currentBidValue, "$name: Current Bid")
            // Nov 11 (speed): at the very first Bid window the bot looks twice and remembers the position of the
            // button – after that it already taps on the first image.
            assertTrue(bot.step(current.plusMillis(7500)) is Outcome.Wait, "$name: first image – remember the position")
            val bid = tapped(bot.step(current.plusMillis(7900)))
            assertEquals(1641, bid.x, "$name: Bid button")
            assertTrue(bid.y in 640..720, "$name: Bid button y=${bid.y}")
            assertEquals(bid, bot.bidButtonLearned, "$name: position remembered")
        }
    }

    // ---------- Nov 11: cleaning up My Biddings after "-7" (real images) ----------

    /** Bot that just got "-7" and always sees the same real image. */
    private fun cleanupBot(picture: String, rule: SearchRule): AuctionBot {
        val bidManager = BidManager().apply { limitMessage(current, sure = true) }
        // Nov 11 (review): the bot only bids again on copies from its own bookkeeping – pretend the bot placed
        // the bids on the image itself in this run (outbid ones are then in there as outbid).
        val before = current.minusSeconds(60)
        for (z in Recognizer.recognize(TestImages.loadImage(picture)).rows) {
            val id = z.id ?: continue
            val price = z.price ?: continue
            bidManager.bidPlaced(id, rule.copyTier, if (z.outbidCross) price - 1 else price, z.timeLeftSec?.plus(60), before)
            bidManager.seen(z, current.minusSeconds(30))
        }
        return AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage(picture)) }, bids = bidManager)
    }

    /** The first action on a row (pushing up at the start is skipped – the image stays the same). */
    private fun firstActionInList(bot: AuctionBot): Action {
        var t = current
        repeat(20) {
            val e = bot.step(t)
            if (e is Outcome.Act && !e.botAction.reason.startsWith("push the list in My Biddings up")) return e.botAction
            t = t.plusMillis(
                when (e) {
                    is Outcome.Act -> e.nextStepMs
                    is Outcome.Wait -> e.ms
                    is Outcome.Unsure -> e.ms
                    else -> 500
                },
            )
        }
        error("no action")
    }

    // Example from the field: B- filter 10–59 (bid at most 60), without a remaining time limit.
    private val bMinus59 = SearchRule("B-", 10, 59)

    @Test
    fun `My Biddings real - 57 with X fits - tap the row and bid again for 58`() {
        val a = firstActionInList(cleanupBot("my-bids-50-gemischt", bMinus59))
        assertEquals(Spot(1356, 503), (a as Action.Tap).point, a.reason)
        assertTrue(a.reason.startsWith("re-bid in My Biddings: B- for 58 SG"), a.reason)
    }

    @Test
    fun `My Biddings real - 60 with X is too expensive (bid 61) - press exactly the red X`() {
        val a = firstActionInList(cleanupBot("my-bids-50-crosses", bMinus59))
        val p = (a as Action.Tap).point
        // On the reference screenshot the red X of the top row is around (2298, 495), radius a good 20 pixels.
        assertTrue(kotlin.math.hypot((p.x - 2298).toDouble(), (p.y - 495).toDouble()) < 12, "$p")
        assertTrue(a.reason.startsWith("press red X in My Biddings") && a.reason.contains("61 too expensive"), a.reason)
    }

    @Test
    fun `My Biddings real - with a remaining time limit of 5 min the 57 (3 min left) fits too`() {
        val a = firstActionInList(cleanupBot("my-bids-50-gemischt", bMinus59.copy(maxTimeLeftMin = 5)))
        assertEquals(Spot(1356, 503), (a as Action.Tap).point, a.reason)
    }

    /**
     * Nov 12: on the phone "counter not readable – counting by myself (6 own bids)". The real image shows
     * "Bidding Items: 41" – below 50 (and the limit message was not certain): the bot reads 41, does not clean up and
     * goes straight back to the Bidding Market to keep bidding.
     */
    @Test
    fun `My Biddings real - Bidding Items 41 - back to the Bidding Market and keep bidding`() {
        val bidManager = BidManager().apply { limitMessage(current, sure = false) }
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), { Recognizer.recognize(TestImages.loadImage("my-bids-41")) }, bids = bidManager)
        assertEquals(Spot(321, 427), tapped(bot.step(current)), "back to the Bidding Market")
        assertEquals(41, bidManager.gameCount, "counter read")
        assertEquals(41, bidManager.records, "not counted by itself")
        assertFalse(bidManager.limitReported, "no 50 limit")
    }

    @Test
    fun `loading screen real - just wait, tap nothing`() {
        val bot = AuctionBot(listOf(rule), StopCondition(), { Recognizer.recognize(TestImages.loadImage("loading-stern")) })
        var t = current
        repeat(10) {
            val e = bot.step(t)
            assertTrue(e is Outcome.Wait, "$e")
            t = t.plusMillis((e as Outcome.Wait).ms)
        }
    }

    @Test
    fun `letters are never read as digits`() {
        // "Current Bid:" in the Bid window – the same color as the number after it.
        assertNull(DigitReader.readScreen(TestImages.loadImage("bid-window"), Rectangle(1205, 422, 1430, 480), Font.BRIGHT))
        // "Bidding Items:" in My Biddings – white like the number.
        assertNull(DigitReader.readScreen(TestImages.loadImage("my-bids-49"), Rectangle(750, 312, 975, 360), Font.WHITE))
    }
}
