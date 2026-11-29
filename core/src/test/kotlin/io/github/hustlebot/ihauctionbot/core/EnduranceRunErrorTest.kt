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
 * Nov 11: one short test for every bug the long run ([EnduranceRunTest]) found – so that it does not
 * come back.
 */
class EnduranceRunErrorTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 12, 8, 0).atZone(BERLIN).toInstant()
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)
    private val bid = Spot(1641, 690)
    private val bidX = Spot(2105, 108)

    /** Run the bot and the fake [steps] times (as in AuctionBotTest). [afterTap] may "push in" an image. */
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

    private fun tapPoint(e: Outcome): Spot? = ((e as? Outcome.Act)?.botAction as? Action.Tap)?.point

    // ---------------- "+" tap ----------------

    @Test
    fun `after -7 the Bid window closes slowly - no second X at the top (it would hit the plus)`() {
        val game = GameFake(start)
        game.row("C-", 18, 280, 1, 2, 3)
        game.ongoingBids = 50
        game.gameLimit = 50
        // After the X the game still shows the Bid window (with the message) for one image – it is closing.
        var tryAgain: Screen? = null
        val reader = ScreenReader { tryAgain?.also { tryAgain = null } ?: game.readScreen() }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        val xAt = ArrayList<Instant>()
        var toX = 0
        runSteps(bot, game, 400, perStep = { e ->
            if (xAt.isNotEmpty()) toX++
            if (tapPoint(e) == bidX) {
                xAt += game.current
                if (xAt.size == 1) tryAgain = game.lastImage
            }
        }) { toX >= 6 }
        assertTrue(toX >= 6, "X was tapped")
        assertEquals(1, xAt.size, "exactly one X")
        assertTrue(game.topTapped.isEmpty(), "never into empty space at the top: ${game.topTapped}")
    }

    @Test
    fun `confirm window closes slowly after the X - no X again, no unnecessary stop`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 2, 3)
        game.confirmDisplay = { 99 } // shows too much → X instead of Confirm
        var tryAgain: Screen? = null
        val reader = ScreenReader { tryAgain?.let { b -> tryAgain = null; b } ?: game.readScreen() }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        val confirmX = Spot(1806, 301)
        var xe = 0
        val e = runSteps(bot, game, 120, perStep = { r ->
            if (tapPoint(r) == confirmX) {
                xe++
                tryAgain = game.lastImage // window still visible for one image
            }
        }) { xe >= 1 && game.place == Place.MARKET }
        assertFalse(e is Outcome.Done, "no stop: $e")
        assertEquals(1, xe, "the confirm X only once")
        assertTrue(game.bidPrices.isEmpty())
    }

    // ---------------- Bid above the max price / the SG ----------------

    @Test
    fun `Current Bid not readable and copy is at the max price - never bid blindly`() {
        val game = GameFake(start)
        game.row("C-", 20, 200, 1, 2, 3) // bid would be 21 = highest bid – if the price jumps, it would be too much
        game.withConfirm = false
        game.currentBidDisplay = { null }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 80) { game.opened.isNotEmpty() && game.place == Place.MARKET }
        assertTrue(game.bidPrices.isEmpty(), "did not bid blindly")
        assertTrue(log.any { it.contains("never bid blindly") }, log.joinToString("\n"))
    }

    @Test
    fun `Current Bid never readable, even with plenty of room - never bid blindly, lock the row`() {
        // Nov 11 (review): earlier the bot bid blindly when there was enough room. But if the list moved, maybe
        // a much more expensive copy opened (review: 26 instead of at most 21) – so never blindly any more.
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 2, 3)
        game.withConfirm = false
        game.currentBidDisplay = { null }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 80) { game.opened.isNotEmpty() && game.place == Place.MARKET }
        assertTrue(game.bidPrices.isEmpty(), "${game.bidPrices}")
        assertTrue(game.handledActions.any { it.startsWith("close Bid window (Current Bid not readable)") }, game.handledActions.joinToString("\n"))
    }

    @Test
    fun `Current Bid only readable on the second image - read again, then bid with the value read`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 2, 3)
        game.withConfirm = false
        var readValue = 0
        game.currentBidDisplay = { if (++readValue == 1) null else it }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        val waitAction = ArrayList<String>()
        runSteps(bot, game, 80, perStep = { if (it is Outcome.Wait) waitAction += it.reason }) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(16), game.bidPrices)
        assertTrue(waitAction.any { it.contains("Current Bid not readable – looking again") }, waitAction.joinToString("\n"))
    }

    @Test
    fun `reason to close seen - a later badly read image does not turn it into a bid`() {
        val game = GameFake(start)
        game.sg = 13
        game.row("C-", 12, 200, 1, 2, 3)
        game.priceJumpInWindow = 1 // 13 in the window → bid 14, but only 13 SG
        game.withConfirm = false
        var readValue = 0
        game.currentBidDisplay = { if (++readValue == 1) it else 1 } // misread afterwards ("1")
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 40) { game.opened.isNotEmpty() && game.place == Place.MARKET }
        assertTrue(game.bidPrices.isEmpty(), "no bid above the SG: ${game.bidPrices}")
        assertTrue(game.handledActions.any { it.startsWith("close Bid window (too little SG)") }, game.handledActions.joinToString("\n"))
    }

    // ---------------- Own bid outbid ----------------

    @Test
    fun `own copy without a recognized icon - do not bid again, only with a hammer`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 2, 3, sign = Sign.NONE)
        val bidManager = BidManager()
        bidManager.bidPlaced("1-2-3", "C-", 14, 200, start.minusSeconds(60))
        bidManager.seen(Row(314, 15, null, 200, true, listOf(1, 2, 3), Sign.HAMMER, performTap = Spot(1356, 374)), start.minusSeconds(30))
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, bids = bidManager)
        runSteps(bot, game, 60)
        assertTrue(game.opened.isEmpty(), "not opened without an icon")
        game.lists.getValue("C-")[0].sign = Sign.HAMMER
        runSteps(bot, game, 60) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(16), game.bidPrices, "with hammer: bid again")
    }

    @Test
    fun `Current Bid much higher than in the list - other copy, do not bid, but do not lock the row`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 2, 3)
        game.priceJumpInWindow = 3 // 18 instead of 15: probably a different copy
        game.withConfirm = false
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 40) { game.opened.isNotEmpty() && game.place == Place.MARKET }
        assertTrue(game.bidPrices.isEmpty())
        assertTrue(log.any { it.contains("different copy") }, log.joinToString("\n"))
        game.priceJumpInWindow = 0
        runSteps(bot, game, 60) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(19), game.bidPrices, "opened again right after (not locked for 60 s)")
        assertTrue(Duration.between(start, game.current).seconds < 60)
    }

    @Test
    fun `bookkeeping - is one of our own auctions in My Biddings about to end`() {
        val bidManager = BidManager()
        bidManager.bidPlaced("1-1-1", "C-", 15, 3, start)
        bidManager.bidPlaced("2-2-2", "C-", 15, 600, start)
        assertTrue(bidManager.endsSimultaneously(start), "ends in 3 s")
        assertFalse(bidManager.endsSimultaneously(start.plusSeconds(10)), "already over")
        bidManager.dismissed("1-1-1")
        assertFalse(bidManager.endsSimultaneously(start), "dismissed – no longer in My Biddings")
    }

    @Test
    fun `My Biddings - an auction above the row is about to end - wait first, then tap`() {
        fun row(i: Int, id: Int, rest: Int, x: Boolean) = Row(
            MY_FIRST_TOP + i * 181, 15, null, rest, true, listOf(id, id, id), if (x) Sign.NONE else Sign.CLOCK, x, 'C',
            Spot(1356, MY_FIRST_TOP + i * 181 + 60), crossPoint = if (x) Spot(2293, MY_FIRST_TOP + i * 181 + 14) else null,
        )
        val picture = Screen(
            Place.MY_BIDS, rows = listOf(row(0, 5, 2, false), row(1, 7, 200, true)), ongoingBids = 50, sg = 1000,
            buttons = mapOf(GameButton.MENU_BIDDER_MARKET to Spot(321, 427), GameButton.MENU_MY_BIDS to Spot(321, 488)),
        )
        val bidManager = BidManager()
        bidManager.limitMessage(start, sure = true)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { picture }, bids = bidManager)
        var t = start
        val results = (1..12).map { bot.step(t).also { t = t.plusMillis(400) } }
        val tapped = results.mapNotNull { tapPoint(it) }
        assertFalse(tapped.any { it == picture.rows[1].performTap || it == picture.rows[1].crossPoint }, "nothing on the row below: $tapped")
        assertTrue(results.any { it is Outcome.Wait && it.reason.contains("an auction is about to end") }, results.joinToString("\n"))
    }

    // ---------------- Counting in My Biddings ----------------

    @Test
    fun `My Biddings scrolled, counter unreadable - 3 visible rows are NOT all bids`() {
        fun row(topY: Int, i: Int) = Row(topY, 33, null, 600, true, listOf(i, i, i), Sign.CLOCK, false, 'C', Spot(1356, topY + 60))
        val menu = mapOf(GameButton.MENU_BIDDER_MARKET to Spot(321, 427), GameButton.MENU_MY_BIDS to Spot(321, 488))
        val bidManager = BidManager()
        val bot = AuctionBot(
            listOf(cMinus), StopCondition(),
            { Screen(Place.MY_BIDS, rows = listOf(row(450, 1), row(631, 2), row(812, 3)), ongoingBids = null, sg = 100, buttons = menu) },
            bids = bidManager,
        )
        bot.step(start)
        assertNull(bidManager.gameCount, "list is not at the very top – the rows are not all of them")
    }

    // ---------------- Waiting unnecessarily / stop ----------------

    @Test
    fun `too little SG and none of our own bids in front - stop after 10 minutes instead of waiting forever`() {
        val game = GameFake(start)
        game.sg = 5
        game.row("C-", 15, 20_000, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        val e = runSteps(bot, game, 400) { false }
        assertEquals(Outcome.Done(StopReason.SG_ALL), e)
        assertTrue(StopReason.SG_ALL.locks, "screen off")
        assertTrue(Duration.between(start, game.current).toMinutes() in 10..12)
    }

    @Test
    fun `too little SG, but one of our own bids is in front - keep waiting (SG can come back)`() {
        val game = GameFake(start)
        game.sg = 5
        game.row("C-", 15, 20_000, 1, 2, 3)
        val bidManager = BidManager()
        bidManager.bidPlaced("9-9-9", "C-", 15, 7200, start)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, bids = bidManager)
        val e = runSteps(bot, game, 60) { Duration.between(start, game.current).toMinutes() >= 15 }
        assertFalse(e is Outcome.Done, "$e")
        assertTrue(bot.tooLittleSg)
    }

    @Test
    fun `goal - bought plus leading copies are already enough - no new bid`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 2, 3)
        val bidManager = BidManager()
        bidManager.bidPlaced("8-8-8", "C-", 15, 3600, start)
        bidManager.bidPlaced("9-9-9", "C-", 15, 3600, start)
        val bot = AuctionBot(listOf(cMinus), StopCondition(goalCopies = 2), game, bids = bidManager)
        val waitAction = ArrayList<String>()
        runSteps(bot, game, 80, perStep = { if (it is Outcome.Wait) waitAction += it.reason })
        assertTrue(game.opened.isEmpty(), "nothing opened")
        assertTrue(bot.goalPlanned)
        assertTrue(waitAction.any { it.startsWith("Goal planned") }, waitAction.distinct().joinToString("\n"))
    }

    @Test
    fun `SG check - seen in front, but the SG came back - counts as lost`() {
        val bidManager = BidManager()
        bidManager.bidPlaced("1-1-1", "C-", 20, 60, start)
        bidManager.bidPlaced("2-2-2", "C-", 30, 60, start)
        // Start 1000 SG, both "in front" → 950 expected. But there are 970: the 20 SG of 1-1-1 came back.
        val texts = bidManager.evaluate(start.plusSeconds(100), sgNow = 970, startSg = 1000)
        assertEquals(1, bidManager.boughtCopies, texts.joinToString("\n"))
        assertEquals(1, bidManager.lost)
        assertTrue(texts.any { it.contains("1-1-1") && it.contains("came back") }, texts.joinToString("\n"))
    }

    @Test
    fun `SG check - unsuitable SG balance is not used, wait briefly without a reliable balance`() {
        val bidManager = BidManager()
        bidManager.bidPlaced("1-1-1", "C-", 20, 60, start)
        assertTrue(bidManager.evaluate(start.plusSeconds(85), reconcileWait = true).isEmpty(), "no reliable SG balance yet – wait")
        // Far too many SG (misread, SG bought …) → do not use, as before: in front = bought.
        bidManager.evaluate(start.plusSeconds(90), sgNow = 50_000, startSg = 1000)
        assertEquals(1, bidManager.boughtCopies)
    }

    // ---------------- Price fields ----------------

    @Test
    fun `price fields - one hiccup after successful inputs does not turn them off for good`() {
        val game = GameFake(start)
        val log = ArrayList<String>()
        var dropout = false
        val bot = AuctionBot(
            listOf(cMinus, SearchRule("B-", 10, 60, maxTimeLeftMin = 5)), StopCondition(), game,
            logger = { t ->
                log += t
                if (t.startsWith("Filter set to C-") && !dropout) {
                    dropout = true
                    game.inputWorks = false // at the next filter the input fails once
                }
                if (t.contains("input did not work this time")) game.inputWorks = true
            },
        )
        runSteps(bot, game, 400) { log.any { it.startsWith("Filter set to B-") } }
        assertTrue(log.any { it.contains("input did not work this time") }, log.joinToString("\n"))
        assertEquals(true, bot.priceFieldsWork)
        assertEquals("60", game.filterMax, "B- with its own max price, not with 20 from C-")
    }

    // Nov 23 (coordinator): price fields given up were never tried again – a rank's list could be lost for the rest of the night.

    @Test
    fun `price fields given up - tried again after 10, 20 and 40 minutes, then they work again`() {
        val game = GameFake(start)
        game.inputWorks = false // from the start: typing into the price fields does not work
        for (i in 1..3) game.row("C-", 15, 9000L + i, i, i, i) // nothing to bid (ends much later than 5 minutes)
        val log = ArrayList<Pair<Instant, String>>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += game.current to it })
        val fromPos = game.current
        runSteps(bot, game, 20_000, perStep = { e -> (e as? Outcome.Act)?.let { botActions += game.current to it.botAction.reason } }) {
            if (log.count { it.second.startsWith("Price fields still cannot be filled in") } == 3) game.inputWorks = true
            log.any { it.second.startsWith("Price fields work again") }
        }
        fun min(t: Instant) = Duration.between(fromPos, t).toMillis() / 60_000.0
        val gaveUp = log.filter { it.second.startsWith("Price fields in the filter cannot be filled in") }.map { min(it.first) }
        val attempt = log.filter { it.second.startsWith("Price fields: trying them again") }.map { min(it.first) }
        assertEquals(1, gaveUp.size, log.joinToString("\n"))
        assertEquals(4, attempt.size, "$attempt")
        // Given up at the start; then 10, 20, 40, 40 minutes after each failed try (a few seconds for the filter itself).
        val distances = listOf(attempt[0] - gaveUp[0]) + attempt.zipWithNext { a, b -> b - a }
        for ((actual, shouldBe) in distances.zip(listOf(10.0, 20.0, 40.0, 40.0))) assertTrue(actual in shouldBe..shouldBe + 0.5, "$distances")
        assertEquals(true, bot.priceFieldsWork)
        assertEquals("20", game.filterMax)
        assertEquals(4, bot.priceFieldsRetryAttempts)
        // Every try is a filter with Confirm – never less than 5 s after the reload before.
        val reload = botActions.filter { (_, g) -> g.startsWith("confirm filter") || g.endsWith("– refresh") }.map { it.first }
        assertTrue(reload.zipWithNext().all { (a, b) -> Duration.between(a, b).toMillis() >= 5000 })
        assertEquals(0, bot.queryThrottled)
    }

    @Test
    fun `price fields given up while the filter holds the other rule's prices - tried again sooner, at most every 2 minutes`() {
        // C- 10–20 and B- 30–60 do not overlap: with B-'s prices in the game's filter, the C- list is empty.
        val game = GameFake(start)
        for (i in 1..3) game.row("C-", 15, 9000L + i, i, i, i)
        for (i in 4..6) game.row("B-", 40, 9000L + i, i, i, i)
        val log = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus, SearchRule("B-", 30, 60, maxTimeLeftMin = 5)), StopCondition(), game, logger = { log += game.current to it })
        runSteps(bot, game, 2000) { log.any { it.second.startsWith("Filter set to B-") } }
        assertEquals("60", game.filterMax)
        // From now on typing fails – at the next filter (C-) the price fields are given up; the game's filter keeps 30–60.
        game.inputWorks = false
        runSteps(bot, game, 2000) { log.any { it.second.contains("cannot be filled in") } }
        val gaveUp = log.last().first
        runSteps(bot, game, 5000) { Duration.between(gaveUp, game.current).toMinutes() >= 7 }
        val urgent = log.filter { it.second.startsWith("Price fields: trying them again now") }.map { it.first }
        assertTrue(urgent.size in 2..4, log.takeLast(30).joinToString("\n"))
        assertTrue(urgent.zipWithNext().all { (a, b) -> Duration.between(a, b).toSeconds() >= 120 }, "$urgent")
        assertTrue(log.any { it.second.contains("the game's filter holds 30–60, C- needs 10–20") }, log.joinToString("\n"))
        // Typing works again: well before the regular try (10, 20 min) the C- list is back.
        game.inputWorks = true
        val again = game.current
        runSteps(bot, game, 5000) { log.any { it.second.startsWith("Price fields work again") } }
        assertTrue(Duration.between(again, game.current).toSeconds() <= 180, "${Duration.between(again, game.current)}")
        assertEquals(true, bot.priceFieldsWork)
    }
}
