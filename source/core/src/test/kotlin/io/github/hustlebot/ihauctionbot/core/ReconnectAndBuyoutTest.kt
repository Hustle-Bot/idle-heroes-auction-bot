package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 22 (overnight, owner's decisions): reconnect after "Lost connection" (wait ~60 s, Confirm, filter and sort again,
 * at most 5 times per run) and buyout ("Buyout Price" up to the rule's own maximum, switched off by default).
 */
class ReconnectAndBuyoutTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 22, 23, 0).atZone(BERLIN).toInstant()
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)
    private val cBuyout = cMinus.copy(buyoutMax = 30)

    /** Lets the bot run until [deadline] or [steps] steps. Records every result. */
    private fun runSteps(
        bot: AuctionBot,
        game: GameFake,
        steps: Int,
        results: MutableList<Outcome>? = null,
        deadline: (Outcome) -> Boolean = { false },
    ): Outcome {
        var e: Outcome = Outcome.Paused
        repeat(steps) {
            e = bot.step(game.current)
            results?.add(e)
            when (val x = e) {
                is Outcome.Act -> {
                    game.executeAction(x.botAction)
                    val a = x.botAction
                    if (a is Action.EnterText || a is Action.EnterPassword || (a is Action.Series && a.hasInputs)) {
                        bot.inputResult(game.lastInputOk)
                    }
                    game.current = game.current.plusMillis(x.nextStepMs)
                }
                is Outcome.Wait -> game.current = game.current.plusMillis(x.ms)
                is Outcome.Unsure -> game.current = game.current.plusMillis(x.ms)
                is Outcome.Done -> return x
                Outcome.Paused -> game.current = game.current.plusSeconds(1)
            }
            if (deadline(e)) return e
        }
        return e
    }

    // ---------------- Reconnect ----------------

    /** A market with copies to bid on: one new one every time the bot has bid. */
    private fun market(): GameFake {
        val game = GameFake(start)
        repeat(8) { game.row("C-", 12 + it % 5, 100L + it * 10, 1, 1, it + 1) }
        return game
    }

    @Test
    fun `lost connection - waits about 60 s, taps Confirm on the dialog, sets filter and sort again, bids on`() {
        val game = market()
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 200) { game.bidPrices.size >= 2 && game.place == Place.MARKET }
        assertEquals(2, game.bidPrices.size)
        assertEquals("C-", game.filter)
        assertEquals(Sorting.RANK, game.sorting)

        val gone = game.current
        game.place = Place.CONNECTION_LOST
        val before = game.handledActions.size
        runSteps(bot, game, 400) { game.confirmTappedAt.isNotEmpty() }
        assertEquals(1, game.confirmTappedAt.size, "Confirm tapped once")
        assertEquals(before + 1, game.handledActions.size, "nothing but Confirm: ${game.handledActions.drop(before)}")
        val waited = Duration.between(gone, game.confirmTappedAt.single()).toMillis()
        assertTrue(waited in 60_000..62_000, "waited $waited ms before Confirm")
        assertEquals(1, bot.reconnects)

        // The game reset filter and sort order (as after a new start) – the bot sets both again and bids on.
        assertEquals(null, game.filter)
        runSteps(bot, game, 300) { game.bidPrices.size >= 4 }
        assertEquals(4, game.bidPrices.size, "bids on after the reconnect: ${log.takeLast(15)}")
        assertEquals("C-", game.filter, "filter set again")
        assertEquals(Sorting.RANK, game.sorting, "sort order set again")
        assertTrue(game.tapsInForeign.isEmpty(), "${game.tapsInForeign}")
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
        assertTrue(log.any { it.contains("reconnect 1 of 5") }, "logged with the count")
    }

    @Test
    fun `lost connection - at most 5 reconnects per run, the 6th loss stops without a tap`() {
        val game = market()
        repeat(40) { game.row("C-", 12 + it % 5, 200L + it * 5, 2, 2, it + 1) }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        for (n in 1..5) {
            runSteps(bot, game, 300) { game.bidPrices.size >= n && game.place == Place.MARKET }
            game.place = Place.CONNECTION_LOST
            runSteps(bot, game, 400) { game.confirmTappedAt.size >= n }
            assertEquals(n, bot.reconnects)
        }
        runSteps(bot, game, 300) { game.bidPrices.size >= 6 && game.place == Place.MARKET }
        game.place = Place.CONNECTION_LOST
        val before = game.handledActions.size
        val e = runSteps(bot, game, 50)
        assertEquals(Outcome.Done(StopReason.CONNECTION_LOST), e)
        assertEquals(before, game.handledActions.size, "no tap on the 6th dialog")
        assertEquals(5, game.confirmTappedAt.size)
    }

    @Test
    fun `lost connection - after Confirm an unknown screen, taps nothing and stops after 3 minutes`() {
        val game = market()
        game.afterConfirm = Place.UNKNOWN
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 200) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        game.place = Place.CONNECTION_LOST
        val e = runSteps(bot, game, 2000)
        assertEquals(Outcome.Done(StopReason.CONNECTION_LOST), e)
        assertEquals(1, game.confirmTappedAt.size)
        assertTrue(game.tapsInForeign.isEmpty(), "tapped on the unknown screen: ${game.tapsInForeign}")
        val toPoint = Duration.between(game.confirmTappedAt.single(), game.current).toMillis()
        assertTrue(toPoint in 180_000..183_000, "stopped $toPoint ms after Confirm")
    }

    @Test
    fun `lost connection - Confirm button not recognized, no tap, stop`() {
        val game = market()
        game.connectionButton = false
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 200) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        game.place = Place.CONNECTION_LOST
        val before = game.handledActions.size
        val e = runSteps(bot, game, 1000)
        assertEquals(Outcome.Done(StopReason.CONNECTION_LOST), e)
        assertEquals(before, game.handledActions.size)
        assertEquals(0, bot.reconnects)
    }

    @Test
    fun `lost connection - the dialog goes away by itself, filter and sort are checked again, no tap on it`() {
        val game = market()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 200) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        game.place = Place.CONNECTION_LOST
        runSteps(bot, game, 20) // 10 s of the dialog
        game.place = Place.MARKET
        game.filter = null // the game reloaded the auction house
        game.sorting = Sorting.PRICE
        runSteps(bot, game, 300) { game.bidPrices.size >= 3 }
        assertEquals(0, game.confirmTappedAt.size)
        assertEquals(0, bot.reconnects, "not counted")
        assertEquals(3, game.bidPrices.size)
        assertEquals("C-", game.filter)
        assertEquals(Sorting.RANK, game.sorting)
    }

    // ---------------- Buyout ----------------

    @Test
    fun `buyout off (default) - Buyout is never tapped, bidding exactly as before`() {
        fun session(withBuyout: Boolean): Pair<List<String>, GameFake> {
            val game = GameFake(start)
            game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = if (withBuyout) 22 else null)
            game.row("C-", 12, 120, 1, 1, 2, buyoutAmount = if (withBuyout) 18 else null)
            game.row("C-", 17, 140, 1, 1, 3)
            // Rule WITH a buyout maximum – but buyout is switched off for the bot.
            val bot = AuctionBot(listOf(cBuyout), StopCondition(), game)
            runSteps(bot, game, 150) { game.bidPrices.size >= 3 && game.place == Place.MARKET }
            return game.handledActions.toList() to game
        }
        val (without, _) = session(false)
        val (withAction, game) = session(true)
        assertTrue(game.buyoutTapped.isEmpty())
        assertEquals(3, game.bidPrices.size)
        assertEquals(without, withAction, "the same actions with and without buyout prices")
    }

    @Test
    fun `buyout on - copy with buyout price at most the maximum is bought outright, counts as bought and toward the budget`() {
        val game = GameFake(start)
        game.sg = 1000
        val z = game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 120) { game.bought >= 1 && bot.buyoutBought >= 1 }
        assertEquals(listOf(z), game.buyoutTapped)
        assertEquals(1, game.bought)
        assertEquals(972, game.sg)
        assertEquals(1, bot.buyoutBought, log.takeLast(10).toString())
        assertEquals(1, bot.bids.boughtCopies)
        assertEquals(28L, bot.bids.spentSg)
        assertTrue(game.bidPrices.isEmpty(), "no bid on it")
        assertTrue(log.any { it.startsWith("Bought out") }, "$log")
    }

    @Test
    fun `buyout - above the maximum, too little SG or budget - not bought, bid normally`() {
        // Above the maximum.
        run {
            val game = GameFake(start)
            game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 31)
            val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, buyoutOn = true)
            runSteps(bot, game, 100) { game.bidPrices.isNotEmpty() }
            assertTrue(game.buyoutTapped.isEmpty())
            assertEquals(listOf(16), game.bidPrices)
        }
        // Too little SG for the buyout (enough for a bid).
        run {
            val game = GameFake(start)
            game.sg = 25
            game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
            val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, buyoutOn = true)
            runSteps(bot, game, 100) { game.bidPrices.isNotEmpty() }
            assertTrue(game.buyoutTapped.isEmpty())
            assertEquals(listOf(16), game.bidPrices)
        }
        // Budget: 30 SG – the first buyout (28) fits, the second one not any more.
        run {
            val game = GameFake(start)
            game.sg = 1000
            game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
            game.row("C-", 15, 110, 1, 1, 2, buyoutAmount = 25)
            val bot = AuctionBot(listOf(cBuyout), StopCondition(sgBudget = 30), game, buyoutOn = true)
            runSteps(bot, game, 300)
            assertEquals(1, game.buyoutTapped.size, "only one buyout fits into the budget")
            assertTrue(1000 - game.sg!! <= 30, "budget kept: ${1000 - game.sg!!}")
        }
    }

    @Test
    fun `buyout - window shows a different buyout price or a gray button - close with X, never Buyout or Bid from that window`() {
        for (fall in listOf("other price", "gray button", "not readable")) {
            val game = GameFake(start)
            game.sg = 1000
            game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
            when (fall) {
                "other price" -> game.buyoutDisplay = { it + 2 }
                "gray button" -> game.buyoutButtonYellow = false
                else -> game.buyoutDisplay = { null }
            }
            val log = ArrayList<String>()
            val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
            runSteps(bot, game, 200) { game.bidPrices.isNotEmpty() }
            assertTrue(game.buyoutTapped.isEmpty(), fall)
            // The buyout attempt is given up – afterwards the copy is bid on normally (a new opening of the window).
            assertEquals(listOf(16), game.bidPrices, "$fall: ${log.takeLast(12)}")
            assertTrue(log.any { it.startsWith("Buyout 1-1-1:") && it.contains("no buyout") }, "$fall: $log")
            assertTrue(game.handledActions.any { it.startsWith("close Bid window (buyout") }, "$fall: ${game.handledActions}")
        }
    }

    /**
     * Dec 3 (live test 1.69): after "Buyout Price" the real game asks "Starry Gems spent: 22 – Confirm purchasing directly?"
     * (same buttons as the confirm window of a bid). Confirm exactly once, nothing else; then it counts as bought.
     */
    @Test
    fun `buyout - the game's confirm window - Confirm once, nothing else tapped, counts as bought`() {
        val game = GameFake(start)
        game.sg = 1000
        game.afterBuyout = GameFake.AfterBuyout.CONFIRM
        game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 150) { bot.buyoutBought >= 1 }
        assertEquals(1, game.buyoutTapped.size)
        assertEquals(1, game.buyoutConfirmed)
        assertTrue(game.tapsAfterBuyout.isEmpty(), "${game.tapsAfterBuyout}")
        assertEquals(972, game.sg)
        assertEquals(1, bot.buyoutBought, log.takeLast(10).toString())
        assertTrue(game.handledActions.any { it == "Confirm buyout 28 SG (1-1-1)" }, "${game.handledActions}")
        assertTrue(game.bidPrices.isEmpty(), "no bid on it")
        // The bot goes on afterwards (no stop).
        val e = runSteps(bot, game, 50)
        assertTrue(e !is Outcome.Done, "$e")
    }

    @Test
    fun `buyout - confirm window shows another amount - closed with the red X, nothing bought, never Cancel`() {
        for (fall in listOf("more", "less")) {
            val game = GameFake(start)
            game.sg = 1000
            game.row("C-", 15, 3000, 1, 1, 1, buyoutAmount = 28) // too long for a bid
            game.buyoutAmountShown = if (fall == "more") { p -> p + 3 } else { p -> p - 6 }
            val log = ArrayList<String>()
            val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
            runSteps(bot, game, 300)
            assertEquals(1, game.buyoutTapped.size, fall)
            assertEquals(0, game.buyoutConfirmed, "$fall: ${log.takeLast(10)}")
            assertEquals(0, game.bought)
            assertEquals(1000, game.sg)
            assertEquals(0, bot.buyoutBought)
            assertTrue(game.handledActions.any { it.startsWith("close confirm window with X (buyout: shows") }, "$fall: ${game.handledActions}")
            assertTrue(log.any { it.startsWith("Buyout 1-1-1: confirm window – shows") }, "$fall: $log")
        }
    }

    @Test
    fun `buyout - confirm amount not readable - confirmed on a steady screenshot with the price from the Bid window`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
        game.buyoutAmountShown = { null }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 150) { bot.buyoutBought >= 1 }
        assertEquals(1, game.buyoutConfirmed)
        assertEquals(1, bot.buyoutBought)
        assertTrue(log.any { it.contains("not readable – trusting the Bid window (28 SG)") }, "$log")
    }

    /**
     * Dec 3 (live test 1.70): without a verified secondary password the game asks for it after "Buyout Price"; after
     * "Verify" it shows the Bid window again (nothing bought) – the bot taps "Buyout Price" once more, then Confirm.
     * (Variant: straight to the confirm window after "Verify".)
     */
    @Test
    fun `buyout - secondary password first - Verify, Buyout once more (or straight Confirm), bought once`() {
        for (direkt in listOf(false, true)) {
            val game = GameFake(start)
            game.sg = 1000
            game.passwordNeeded = true
            game.buyoutPasswordThenConfirm = direkt
            game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
            val log = ArrayList<String>()
            val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true, hasSecondaryPassword = true)
            runSteps(bot, game, 200) { bot.buyoutBought >= 1 }
            assertTrue(game.handledActions.contains("enter secondary password"))
            assertTrue(game.handledActions.contains("Verify"))
            assertEquals(if (direkt) 1 else 2, game.buyoutTapped.size, "direct=$direkt: ${log.takeLast(12)}")
            assertEquals(1, game.buyoutConfirmed)
            assertEquals(1, game.bought)
            assertEquals(972, game.sg)
            assertEquals(1, bot.buyoutBought, log.takeLast(12).toString())
            assertTrue(game.bidPrices.isEmpty())
        }
    }

    @Test
    fun `buyout - the password comes again and again - Buyout at most twice for that copy, never a loop`() {
        val game = GameFake(start)
        game.sg = 1000
        game.passwordNeeded = true
        game.passwordForgotten = true // the game asks again every time
        game.row("C-", 15, 3000, 1, 1, 1, buyoutAmount = 28)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true, hasSecondaryPassword = true)
        runSteps(bot, game, 600)
        assertTrue(game.buyoutTapped.size <= 2, "${game.buyoutTapped.size}: ${log.takeLast(12)}")
        assertEquals(0, game.buyoutConfirmed)
        assertEquals(0, game.bought)
    }

    @Test
    fun `buyout - Confirm has no effect - never tapped twice, closed with X after waiting, not counted`() {
        val game = GameFake(start)
        game.sg = 1000
        game.buyoutConfirmWorks = false
        game.row("C-", 15, 3000, 1, 1, 1, buyoutAmount = 28)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 400)
        assertEquals(1, game.buyoutTapped.size)
        assertEquals(1, game.buyoutConfirmed, log.takeLast(12).toString())
        assertTrue(game.handledActions.any { it.startsWith("close confirm window with X (buyout: still open after Confirm") }, "${game.handledActions}")
        assertEquals(0, bot.buyoutBought)
        assertTrue(log.any { it.contains("did not go through") }, "$log")
    }

    @Test
    fun `buyout - unknown screen after Buyout that stays, stops with its own reason, no tap`() {
        val game = GameFake(start)
        game.sg = 1000
        game.afterBuyout = GameFake.AfterBuyout.NOTHING
        game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, buyoutOn = true)
        runSteps(bot, game, 100) { game.buyoutTapped.isNotEmpty() }
        game.place = Place.UNKNOWN
        val before = game.handledActions.size
        val e = runSteps(bot, game, 100)
        assertEquals(Outcome.Done(StopReason.BUYOUT_UNKNOWN), e)
        assertEquals(before, game.handledActions.size)
    }

    @Test
    fun `buyout - never tapped twice for the same copy`() {
        val game = GameFake(start)
        game.sg = 1000
        game.afterBuyout = GameFake.AfterBuyout.NOTHING // Buyout has no effect, the window stays open
        game.row("C-", 15, 3000, 1, 1, 1, buyoutAmount = 28) // too long for a bid (rule: last 5 min)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 600)
        assertEquals(1, game.buyoutTapped.size, log.takeLast(20).toString())
        assertTrue(game.handledActions.any { it.startsWith("close Bid window (Buyout had no effect") }, "${game.handledActions.takeLast(10)}")
        assertEquals(0, bot.buyoutBought)
        assertEquals(0, bot.bids.boughtCopies)
    }

    @Test
    fun `buyout - SG did not drop (bought by someone else) - not counted`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 3000, 1, 1, 1, buyoutAmount = 28)
        game.afterBuyout = GameFake.AfterBuyout.BUY
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 100) { game.buyoutTapped.isNotEmpty() }
        game.sg = 1000 // the game gives nothing for it: someone else was faster
        runSteps(bot, game, 100)
        assertEquals(0, bot.buyoutBought)
        assertTrue(log.any { it.contains("did not go through") }, "$log")
    }

    /**
     * Dec 1 (owner: "buyouts as fast as possible, but smooth"): a rule whose max price is below the game's lowest price only
     * buys out – list sorted by "Buyout Price ↑", the cheapest first, never a bid (not even on copies ending soon), no
     * paging past a row above the maximum, and a refresh at the shortest allowed gap (5 s) instead of growing pauses.
     */
    @Test
    fun `buyout only - sorts by Buyout Price, buys the cheapest first, never bids, refreshes every 5 s instead of paging`() {
        val game = GameFake(start)
        game.sg = 1000
        // Copies ending soon at 12 SG: a normal rule would bid on them – this one must not.
        repeat(12) { game.row("C-", 12, 60L + it * 10, 1, 1, it + 1, buyoutAmount = 40 + it) }
        val billig1 = game.row("C-", 19, 140_000, 2, 2, 1, buyoutAmount = 21)
        val billig2 = game.row("C-", 19, 140_100, 2, 2, 2, buyoutAmount = 22)
        game.row("C-", 19, 140_200, 2, 2, 3, buyoutAmount = 26) // above the maximum
        val buyoutOnly = SearchRule("C-", 1, 1, buyoutMax = 25)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(buyoutOnly), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 400) { game.bought >= 2 }
        assertEquals(Sorting.BUYOUT, game.sorting, log.takeLast(10).toString())
        assertEquals(listOf(billig1, billig2), game.buyoutTapped, "cheapest first")
        assertEquals("25", game.filterMax, "filter max = buyout maximum")
        assertTrue(game.bidPrices.isEmpty(), "never bids: ${game.bidPrices}")

        // Nothing left at 25 SG or less: no copy opened, no bid, a refresh about every 5 s (not slower, not faster).
        val opened = game.opened.size
        val results = ArrayList<Outcome>()
        val t0 = game.current
        runSteps(bot, game, 3000, results) { Duration.between(t0, game.current).seconds >= 60 }
        val refresh = results.count { it is Outcome.Act && it.botAction.reason.contains("refresh") }
        assertTrue(refresh in 10..13, "refreshes in 60 s: $refresh")
        assertEquals(2, game.bought)
        assertEquals(opened, game.opened.size, "no further copy opened: ${game.opened.drop(opened)}")
        assertTrue(game.bidPrices.isEmpty(), "never bids: ${game.bidPrices}")
        assertTrue(results.none { it is Outcome.Act && it.botAction is Action.Swipe }, "no paging past dearer rows")

        // A new cheap copy appears: bought at once after the next refresh.
        val newOne = game.row("C-", 19, 140_300, 2, 2, 4, buyoutAmount = 23)
        val t1 = game.current
        runSteps(bot, game, 400) { game.bought >= 3 }
        assertEquals(newOne, game.buyoutTapped.last())
        assertTrue(Duration.between(t1, game.current).seconds <= 15, "bought within ${Duration.between(t1, game.current).seconds} s")
    }

    /**
     * Dec 1 (owner: "buy out for at most 1 SG above the normal price"): with [SearchRule.buyoutAboveBid] = 1 a copy is only
     * bought out when its buyout is at most 1 SG above the price in the row – otherwise the bot bids on it as usual.
     */
    @Test
    fun `buyout at most 1 SG above the bid - otherwise the bot bids`() {
        val rule = SearchRule("C-", 10, 24, maxTimeLeftMin = 5, buyoutMax = 25, buyoutAboveBid = 1)
        assertTrue(rule.buyoutCloseEnough(21, 20))
        assertTrue(rule.buyoutCloseEnough(20, 20))
        assertFalse(rule.buyoutCloseEnough(22, 20))
        assertFalse(rule.buyoutCloseEnough(21, null), "row price unreadable: no buyout")
        assertTrue(SearchRule("C-", 10, 24, buyoutMax = 25).buyoutCloseEnough(25, null), "without the limit as before")
        assertTrue(rule.copy(buyoutAboveBid = 0).valid)
        assertFalse(rule.copy(buyoutAboveBid = -1).valid)

        val game = GameFake(start)
        game.sg = 1000
        val nah = game.row("C-", 20, 100, 1, 1, 1, buyoutAmount = 21)
        val weit = game.row("C-", 15, 110, 1, 1, 2, buyoutAmount = 25)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(rule), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 300) { game.bought >= 1 && game.bidPrices.isNotEmpty() }
        assertEquals(listOf(nah), game.buyoutTapped, log.takeLast(10).toString())
        assertEquals(listOf(16), game.bidPrices, "the copy with a buyout 10 above the price is bid on")
        runSteps(bot, game, 200)
        assertTrue(weit !in game.buyoutTapped, "never bought out: ${game.buyoutTapped}")
        assertTrue(game.bidPrices.all { it <= rule.highestBid }, "${game.bidPrices}")
    }

    /** Dec 2 (live test): one log line per bid with the times "Bid" → confirm window → "Confirm". */
    @Test
    fun `timing line per bid - Bid, confirm window, Confirm`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 100, 1, 1, 1)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(SearchRule("C-", 10, 20, maxTimeLeftMin = 5)), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 200) { game.bidPrices.isNotEmpty() }
        runSteps(bot, game, 5)
        val row = log.firstOrNull { it.startsWith("⏱ Bid → confirm window ") }
        assertTrue(row != null && Regex("""confirm window \d+,\d s → Confirm \d+,\d s""").containsMatchIn(row), log.takeLast(15).toString())
    }

    /**
     * Dec 2/3 (live test 1.68, app log "waited: CONFIRM: Screenshot still shows the state before the last tap"): two copies
     * at the same price have the same Bid window and the same confirm window – the next bid's windows counted as the old
     * ones of the previous bid for 8 s. Two bids in a row: the second bid is as quick as the first, without those waits.
     */
    @Test
    fun `two bids in a row - the second copy's windows are not taken for the old ones`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 100, 1, 1, 1)
        game.row("C-", 15, 110, 1, 1, 2)
        game.confirmDisplay = { null } // like on BlueStacks: the amount in the confirm window is not readable
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(SearchRule("C-", 10, 20, maxTimeLeftMin = 5)), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 400) { game.bidPrices.size >= 2 }
        runSteps(bot, game, 5)
        assertEquals(listOf(16, 16), game.bidPrices, log.takeLast(20).toString())
        val times = log.filter { it.startsWith("⏱ Bid → confirm window ") }
        assertEquals(2, times.size, log.takeLast(20).toString())
        // The fake game is much faster than the real one: a short wait (screenshots in transit) may remain.
        val confirmSek = Regex("""→ Confirm (\d+),(\d+) s""").find(times[1])!!.groupValues.let { it[1].toInt() + it[2].toInt() / 10.0 }
        assertTrue(confirmSek < 1.0, times[1])
        val sec = log.filter { it.startsWith("Bid placed: ") }.map { z ->
            Regex("""⏱ (\d+),(\d+) s""").find(z)!!.groupValues.let { it[1].toInt() + it[2].toInt() / 10.0 }
        }
        assertEquals(2, sec.size, log.takeLast(20).toString())
        assertTrue(sec[1] <= 2.5, "second bid took ${sec[1]} s: " + log.takeLast(20))
    }

    /** Dec 1: a buyout rule that can also bid (max price 10 or more) keeps "Awakened Tier ↑" as before. */
    @Test
    fun `buyout with bidding - sort order stays Awakened Tier`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 100, 1, 1, 1, buyoutAmount = 28)
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, buyoutOn = true)
        runSteps(bot, game, 120) { game.bought >= 1 }
        assertEquals(Sorting.RANK, game.sorting)
    }

    @Test
    fun `buyout on - filter max goes up to the buyout maximum, copies above the rule max are only bought out, never bid on`() {
        val game = GameFake(start)
        game.sg = 1000
        val expensiveWithBuyout = game.row("C-", 25, 100, 1, 1, 1, buyoutAmount = 28)
        game.row("C-", 22, 110, 1, 1, 2) // above the rule max, no buyout → never opened
        game.row("C-", 15, 120, 1, 1, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, logger = { log += it }, buyoutOn = true)
        runSteps(bot, game, 300) { game.bought >= 1 && game.bidPrices.isNotEmpty() }
        assertEquals("30", game.filterMax, "filter max = buyout maximum")
        assertEquals("10", game.filterMin)
        assertEquals(listOf(expensiveWithBuyout), game.buyoutTapped)
        assertEquals(listOf(16), game.bidPrices, "only the copy within the rule is bid on")
        assertTrue(game.opened.none { it.first == listOf(1, 1, 2) }, "the 22 SG copy without buyout was opened: ${game.opened}")
        // Keep running: still no bid above 21 SG.
        runSteps(bot, game, 300)
        assertTrue(game.bidPrices.all { it <= cBuyout.highestBid }, "${game.bidPrices}")
    }

    @Test
    fun `wider filter for buyout - an unreadable row price never counts as fitting (no bid above the max price)`() {
        // Buyout maximum 30 > max price 20: the list also shows copies up to 30 – a row without a readable price is skipped.
        run {
            val game = GameFake(start)
            game.priceUnreadable = true
            game.row("C-", 25, 100, 1, 1, 1)
            game.row("C-", 15, 110, 1, 1, 2)
            val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, buyoutOn = true)
            runSteps(bot, game, 300)
            assertEquals("30", game.filterMax)
            assertTrue(game.opened.isEmpty(), "opened: ${game.opened}")
            assertTrue(game.bidPrices.isEmpty())
        }
        // The same without buyout (filter max = rule max): the filter guarantees the price – the 15 SG copy is bid on as before.
        for (bot in listOf<(GameFake) -> AuctionBot>(
            { AuctionBot(listOf(cBuyout), StopCondition(), it) }, // buyout off
            { AuctionBot(listOf(cMinus.copy(buyoutMax = 18)), StopCondition(), it, buyoutOn = true) }, // buyout max below max price
        )) {
            val game = GameFake(start)
            game.priceUnreadable = true
            game.row("C-", 25, 100, 1, 1, 1)
            game.row("C-", 15, 110, 1, 1, 2)
            runSteps(bot(game), game, 300) { game.bidPrices.isNotEmpty() }
            assertEquals("20", game.filterMax)
            assertEquals(listOf(16), game.bidPrices)
        }
    }

    @Test
    fun `buyout - never on a copy where our own bid is in front, even if the clock icon is not recognized`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 3000, 1, 1, 1, buyoutAmount = 28) // our bid is in front, but the row shows no icon
        val bidManager = BidManager()
        bidManager.bidPlaced("1-1-1", "C-", 15, 3000, start.minusSeconds(60))
        val bot = AuctionBot(listOf(cBuyout), StopCondition(), game, bids = bidManager, buyoutOn = true)
        runSteps(bot, game, 200)
        assertTrue(game.buyoutTapped.isEmpty(), "${game.handledActions.takeLast(10)}")
    }

    @Test
    fun `buyout - reaching the goal by buyouts stops the bot`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 3000, 1, 1, 1, buyoutAmount = 28)
        game.row("C-", 15, 3000, 1, 1, 2, buyoutAmount = 26)
        val bot = AuctionBot(listOf(cBuyout), StopCondition(goalCopies = 2), game, buyoutOn = true)
        val e = runSteps(bot, game, 300)
        assertEquals(Outcome.Done(StopReason.GOAL_REACHED), e)
        assertEquals(2, game.bought)
        assertEquals(946, game.sg)
    }
}
