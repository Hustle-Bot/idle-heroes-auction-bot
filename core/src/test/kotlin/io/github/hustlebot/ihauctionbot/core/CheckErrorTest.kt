package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 11 (independent review of the core): one test each for the review points that are not already in
 * [ReviewTest] – so that they do not come back.
 */
class CheckErrorTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 12, 9, 0).atZone(BERLIN).toInstant()
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)
    private val bidX = Spot(2105, 108)
    private val menu = mapOf(GameButton.MENU_BIDDER_MARKET to Spot(321, 427), GameButton.MENU_MY_BIDS to Spot(321, 488))

    /** Let the bot and the fake run; [deadline] ends earlier. Returns the last result. */
    private fun runSteps(
        bot: AuctionBot,
        game: GameFake,
        steps: Int,
        perStep: (Outcome) -> Unit = {},
        deadline: () -> Boolean = { false },
    ): Outcome {
        var e: Outcome = Outcome.Paused
        repeat(steps) {
            e = bot.step(game.current)
            perStep(e)
            when (val x = e) {
                is Outcome.Act -> {
                    game.executeAction(x.botAction)
                    val a = x.botAction
                    if (a is Action.EnterText || a is Action.EnterPassword || (a is Action.Series && a.hasInputs)) {
                        bot.inputResult(game.lastInputOk)
                    }
                    game.current = game.current.plusMillis(maxOf(x.nextStepMs, 380))
                }
                is Outcome.Wait -> game.current = game.current.plusMillis(maxOf(x.ms, 380))
                is Outcome.Unsure -> game.current = game.current.plusMillis(maxOf(x.ms, 380))
                is Outcome.Done -> return x
                Outcome.Paused -> game.current = game.current.plusSeconds(1)
            }
            if (deadline()) return e
        }
        return e
    }

    /** Let the bot run with fixed images (time moves on). */
    private fun runStepsWith(bot: AuctionBot, steps: Int, perStep: (Outcome, Instant) -> Unit = { _, _ -> }): Pair<Outcome, Instant> {
        var t = start
        var e: Outcome = Outcome.Paused
        repeat(steps) {
            e = bot.step(t)
            perStep(e, t)
            if (e is Outcome.Done) return e to t
            t = t.plusMillis(
                maxOf(
                    380L,
                    when (val x = e) {
                        is Outcome.Act -> x.nextStepMs
                        is Outcome.Wait -> x.ms
                        is Outcome.Unsure -> x.ms
                        else -> 1000
                    },
                ),
            )
        }
        return e to t
    }

    private fun tap(e: Outcome): Spot? = ((e as? Outcome.Act)?.botAction as? Action.Tap)?.point

    // ---------------- 1: "Bidding successful" in the closing window ----------------

    @Test
    fun `Bidding successful in the closing Bid window - bid counts, nothing tapped`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 100, 1, 1, 1)
        var afterBid = 0
        val reader = ScreenReader {
            if (afterBid > 0 && game.place == Place.MARKET) {
                afterBid--
                game.readScreen()
                Screen(Place.BID, notice = Message(1224, yTop = 537, yBottom = 681), buttons = mapOf(GameButton.CLOSE to bidX))
            } else {
                game.readScreen()
            }
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader, logger = { log += it })
        runSteps(bot, game, 80, perStep = { e ->
            if ((e as? Outcome.Act)?.botAction?.reason?.startsWith("Bid for") == true) afterBid = 4
        }) { game.bidPrices.isNotEmpty() && afterBid == 0 && game.place == Place.MARKET }
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
        assertEquals(1, bot.bids.placedBids, log.joinToString("\n"))
        assertTrue(log.any { it.contains("\"Bidding successful\" message in the Bid window") }, log.joinToString("\n"))
    }

    @Test
    fun `short message that does not look like -7 is never the limit - even if My Biddings is almost full`() {
        val game = GameFake(start)
        game.row("C-", 18, 280, 1, 2, 3)
        game.ongoingBids = 50
        game.gameLimit = 50
        game.messageWidth = 1100 // short (< 1350), but not in the form of the "-7" message
        val bidManager = BidManager()
        bidManager.myBidsRead(48, emptyList(), start) // almost full according to the counter
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, bids = bidManager)
        runSteps(bot, game, 120) { game.handledActions.any { it.startsWith("close Bid window") } }
        assertFalse(bot.bids.limitReported, "no -7")
        // Nov 11 22:05: other messages do not hold the bot up – the window is closed normally (after the waiting time).
        assertTrue(game.handledActions.any { it.startsWith("close Bid window") }, game.handledActions.joinToString("\n"))
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
    }

    // ---------------- 2: slow network after Confirm ----------------

    @Test
    fun `after Confirm the Bid window stays for 8 s - never tap the X at the top`() {
        val game = GameFake(start)
        game.row("C-", 15, 100, 1, 1, 1)
        var afterConfirm = 0
        val reader = ScreenReader {
            if (afterConfirm > 0 && game.place == Place.MARKET) {
                afterConfirm--
                game.readScreen()
                Screen(Place.BID, buttons = mapOf(GameButton.BID to Spot(1641, 690), GameButton.CLOSE to bidX))
            } else {
                game.readScreen()
            }
        }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        runSteps(bot, game, 120, perStep = { e ->
            if ((e as? Outcome.Act)?.botAction?.reason?.startsWith("Confirm") == true) afterConfirm = 20 // ~7.6 s of images
        }) { game.bidPrices.isNotEmpty() && afterConfirm == 0 && game.place == Place.MARKET }
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
        assertEquals(listOf(16), game.bidPrices)
    }

    @Test
    fun `Bid window never closes after Bid - stop after 20 s, never tap into empty space at the top`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 100, 1, 1, 1)
        game.bidHasNoEffect = true // the window simply stays open
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        var bidAt: Instant? = null
        var xAt: Instant? = null
        val e = runSteps(bot, game, 400, perStep = { r ->
            if ((r as? Outcome.Act)?.botAction?.reason?.startsWith("Bid for") == true && bidAt == null) bidAt = game.current
            if (tap(r) == bidX && xAt == null) xAt = game.current
        })
        // The X may only come after 10 s (here it closes the window – the fake obeys the X).
        assertTrue(xAt != null && Duration.between(bidAt, xAt).toMillis() >= 10_000, "X after ${Duration.between(bidAt, xAt ?: bidAt).toMillis()} ms")
        assertTrue(game.bidPrices.isEmpty(), "$e")
        assertTrue(game.topTapped.isEmpty())
    }

    @Test
    fun `Bid window stays open even after the X - stop with a reason, no endless X`() {
        val picture = Screen(Place.BID, currentBidValue = 15, buttons = mapOf(GameButton.BID to Spot(1641, 690), GameButton.CLOSE to bidX))
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { picture })
        var xe = 0
        val (e, at) = runStepsWith(bot, 400) { r, _ -> if (tap(r) == bidX) xe++ }
        assertEquals(Outcome.Done(StopReason.WINDOW_STUCK), e)
        assertTrue(Duration.between(start, at).seconds in 25..35, "${Duration.between(start, at).seconds} s")
        assertTrue(xe <= 20, "$xe times X")
    }

    // ---------------- 5: SG balance ----------------

    @Test
    fun `SG - first balance and higher balances only count after two equal readings, lower ones right away`() {
        val sequence = ArrayDeque(listOf(100, 100, 9999, 100, 5000, 5000, 40))
        val expected = listOf(null, 100, 100, 100, 100, 5000, 40)
        var sg = 0
        // My Biddings (without cleanup): the bot reads the SG balance there and goes back to the market.
        val bot = AuctionBot(listOf(cMinus), StopCondition(), {
            sg = sequence.removeFirst()
            Screen(Place.MY_BIDS, sg = sg, ongoingBids = 3, buttons = menu)
        })
        var t = start
        for (shouldBe in expected) {
            bot.step(t)
            assertEquals(shouldBe, bot.lastSgState, "after reading $sg")
            // Nov 12: images that look the same shortly after a tap count as old – gap larger than [Pace.oldImageMs].
            t = t.plusSeconds(7)
        }
    }

    @Test
    fun `SG - start SG for the budget only after two equal readings`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 2, 3)
        var firstOne = true
        val reader = ScreenReader {
            val b = game.readScreen()
            if (firstOne && b.place == Place.MARKET) {
                firstOne = false
                b.copy(sg = 99_999) // misread once (one digit too many)
            } else {
                b
            }
        }
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 100), reader)
        runSteps(bot, game, 60) { bot.startSg != null }
        assertEquals(10_000, bot.startSg)
    }

    // ---------------- 6: no endless waiting ----------------

    @Test
    fun `secondary password missing - stop with a reason after 5 minutes`() {
        val picture = Screen(Place.SECONDARY_PASSWORD, buttons = mapOf(GameButton.PASSWORD_FIELD to Spot(1356, 630), GameButton.PASSWORD_OK to Spot(1528, 804)))
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { picture }, hasSecondaryPassword = false)
        val (e, at) = runStepsWith(bot, 200)
        assertEquals(Outcome.Done(StopReason.SECONDARY_PASSWORD_MISSING), e)
        assertTrue(Duration.between(start, at).toMinutes() in 5..6)
        assertTrue(StopReason.SECONDARY_PASSWORD_MISSING.locks)
    }

    @Test
    fun `message over the list never goes away - stop after 3 minutes, never tapped at the top`() {
        val game = GameFake(start)
        game.row("C-", 15, 2000, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 60) { game.place == Place.MARKET && bot.filterTier != null }
        game.messageAlways = true
        val before = game.handledActions.size
        val fromPos = game.current
        val e = runSteps(bot, game, 2000)
        assertEquals(Outcome.Done(StopReason.MESSAGE_STALLED), e)
        assertTrue(Duration.between(fromPos, game.current).toMinutes() in 2..4)
        // Nov 11 22:05: the bot keeps working despite the message (refresh …) – but never at the top into the purchase bar.
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
        assertTrue(game.bidPrices.isEmpty(), "the copy only ends later – no bid")
        assertTrue(game.handledActions.drop(before).none { it.contains("Bid") }, game.handledActions.drop(before).toString())
    }

    @Test
    fun `message in My Biddings never goes away - stop after 3 minutes`() {
        val picture = Screen(Place.MY_BIDS, notice = Message(1224), ongoingBids = 3, sg = 500, buttons = menu)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { picture })
        val (e, at) = runStepsWith(bot, 400)
        assertEquals(Outcome.Done(StopReason.MESSAGE_STALLED), e)
        assertTrue(Duration.between(start, at).toMinutes() in 2..4)
    }

    @Test
    fun `SG balance never readable - stop with a reason after 5 minutes`() {
        val game = GameFake(start)
        game.sg = null
        game.row("C-", 15, 2000, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        val e = runSteps(bot, game, 1000)
        assertEquals(Outcome.Done(StopReason.SG_UNREADABLE), e)
        assertTrue(game.bidPrices.isEmpty())
    }

    // ---------------- 7: smaller points ----------------

    @Test
    fun `after pause and resume - no Bid on a window that what planned before the pause`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 200, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 80) { game.opened.isNotEmpty() }
        // Row tapped – now pause, and "Resume" while the Bid window is open.
        bot.paused = true
        assertEquals(Outcome.Paused, bot.step(game.current))
        bot.paused = false
        game.current = game.current.plusSeconds(30)
        val e = bot.step(game.current)
        assertFalse(e is Outcome.Act, "after resume look again first: $e")
        assertTrue(game.bidPrices.isEmpty())
    }

    @Test
    fun `My Biddings - row above with 0 s or unreadable remaining time - wait briefly, then carry on anyway`() {
        fun row(i: Int, id: Int, rest: Int?, x: Boolean) = Row(
            MY_FIRST_TOP + i * 181, 15, null, rest, true, listOf(id, id, id), if (x) Sign.NONE else Sign.CLOCK, x, 'C',
            Spot(1356, MY_FIRST_TOP + i * 181 + 60), crossPoint = if (x) Spot(2293, MY_FIRST_TOP + i * 181 + 14) else null,
        )
        for (topY in listOf<Int?>(0, null)) {
            val picture = Screen(
                Place.MY_BIDS, rows = listOf(row(0, 5, topY, false), row(1, 7, 200, true)), ongoingBids = 50, sg = 1000,
                buttons = menu,
            )
            val bidManager = BidManager()
            bidManager.limitMessage(start, sure = true)
            val bot = AuctionBot(listOf(cMinus), StopCondition(), { picture }, bids = bidManager)
            var firstTap: Instant? = null
            var waited = false
            runStepsWith(bot, 60) { r, t ->
                if (r is Outcome.Wait && r.reason.contains("may be about to end")) waited = true
                if (r is Outcome.Act && r.botAction.reason.startsWith("press red X") && firstTap == null) firstTap = t
            }
            assertTrue(waited, "remaining time $topY: wait first")
            assertTrue(firstTap != null, "remaining time $topY: then carry on anyway (not forever)")
        }
    }

    @Test
    fun `bid without a known end no longer counts after a day without a look`() {
        val bidManager = BidManager()
        bidManager.bidPlaced("1-1-1", "C-", 15, null, start)
        assertEquals(1, bidManager.frontOpen())
        assertTrue(bidManager.evaluate(start.plus(Duration.ofHours(23))).isEmpty())
        val texts = bidManager.evaluate(start.plus(Duration.ofHours(25)))
        assertEquals(0, bidManager.frontOpen(), texts.toString())
        assertEquals(0, bidManager.boughtCopies)
        assertNull(bidManager.bidAmount("1-1-1"))
    }
}
