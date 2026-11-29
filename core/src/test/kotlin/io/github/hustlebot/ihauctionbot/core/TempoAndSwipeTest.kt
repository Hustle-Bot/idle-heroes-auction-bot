package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 11 (field test 1.20): "corrects nicely, but scrolls clearly too far", "the bot should just keep bidding,
 * no matter which message comes – except the error message (-7). And just remember where the individual buttons are."
 *
 * A) After every swipe the bot measures how far the list really moved, and then drags shorter/longer to match.
 * B) Messages (except -7) do not hold up bidding: rows from the last clear image, the Bid button at the remembered
 *    position. Never at the top into the purchase bar.
 * C) If the price of a row is not readable, but the max price is set and checked in the game's filter, the row is
 *    not skipped – the bot only bids if "Current Bid" in the Bid window is readable and small enough.
 */
class TempoAndSwipeTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 12, 9, 0).atZone(BERLIN).toInstant()
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)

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

    /** Long list in which I am in front everywhere (clock) – the bot only swipes through. */
    private fun longList(game: GameFake, n: Int) {
        for (i in 1..n) game.row("C-", 10 + i % 10, 100L + i, i, i, i, sign = Sign.CLOCK)
    }

    // ---------------- A) Measuring swipes ----------------

    @Test
    fun `A - list moves 1,2 to 1,4 times as far - exactly 5 new copies from the third swipe at the latest`() {
        for (factor in listOf(1.2, 1.3, 1.4)) {
            val game = GameFake(start)
            game.pixelExact = true
            game.swipeFactor = factor
            longList(game, 42)
            val log = ArrayList<String>()
            val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
            val seen = HashSet<List<Int?>>()
            val swipes = ArrayList<Action.Swipe>()
            runSteps(bot, game, 900, perStep = { e ->
                if (e is Outcome.Act && (e.botAction.reason.startsWith("further down") || e.botAction.reason.contains("round over"))) {
                    game.lastImage!!.rows.forEach { seen += it.stats }
                }
                if (e is Outcome.Act && e.botAction is Action.Swipe) swipes += e.botAction as Action.Swipe
            }) { game.handledActions.any { it.contains("round over") } }
            assertEquals((1..42).map { listOf(it, it, it) }.toSet(), seen, "$factor: all 42 copies fully seen")
            assertEquals(factor, bot.swipeRatio, 0.03, "$factor: ratio learned")
            val swiped = log.filter { it.startsWith("Swiped:") && !it.contains("end of list") }
            // The first big swipe only measures (2 rows), the second fine-tunes the ratio – after that every one fits.
            assertTrue(swiped.size >= 6, swiped.joinToString("\n"))
            assertTrue(
                swiped.drop(2).all { it.startsWith("Swiped: 5 new copies") },
                "$factor:\n" + swiped.joinToString("\n"),
            )
            // Nov 12 (field test 1.33): the big swipe leaves the last copy seen at the top (measure exactly),
            // then ONE short push – from the third big swipe on, never look back.
            val large = swipes.withIndex().filter { it.value.reason.startsWith("further down") }.map { it.index }
            assertTrue(large.size >= 6, "$factor: ${large.size} big swipes")
            val report = "$factor: " + swipes.map { "${it.reason} ${it.from.y - it.toPoint.y}" }.joinToString("\n")
            assertTrue(swipes.drop(large[2]).none { it.reason.startsWith("push the list back") }, report)
            assertTrue(pushPerPage(swipes).drop(2).all { it <= 1 }, report)
            // Log for the user: what was wanted and what the list really did.
            assertTrue(log.any { it.startsWith("Swipe: wanted") && it.contains("moved") }, log.joinToString("\n"))
        }
    }

    /**
     * Nov 12 (review: "safety first"): the app's start value counts as ONE measurement – the first big swipe
     * of every run is a short measuring swipe (checks the start value), after that at most one push on the first
     * page, and from then on every swipe fits exactly (before: no measuring at all – an outdated start value was never noticed).
     */
    @Test
    fun `A - ratio passed in by the app - first a short measuring swipe, after that every swipe fits`() {
        val game = GameFake(start)
        game.pixelExact = true
        game.swipeFactor = 1.3
        longList(game, 26)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it }, swipeRatioStart = 1.3)
        val swipes = ArrayList<Action.Swipe>()
        runSteps(bot, game, 400, perStep = { e ->
            if (e is Outcome.Act && e.botAction is Action.Swipe) swipes += e.botAction as Action.Swipe
        }) { game.handledActions.any { it.contains("round over") } }
        val text = swipes.map { "${it.reason} ${it.from.y - it.toPoint.y}" }.joinToString("\n")
        val proceed = swipes.filter { it.reason.startsWith("further down") }
        assertEquals("further down (measure first)", proceed.first().reason, text)
        assertEquals(278, proceed.first().let { it.from.y - it.toPoint.y }, "2 rows: 362 / 1.3 = 278 pixels of finger travel")
        assertTrue(proceed.size >= 4, text)
        // Nov 12 (field test 1.33): the last copy seen stays at the top – (905 − 221) / 1.3 ≈ 526 pixels.
        assertTrue(proceed.drop(1).all { it.reason == "further down" && it.from.y - it.toPoint.y in 524..528 }, "(905 − 221) / 1.3 ≈ 526:\n$text")
        // Every page: exactly one short push, never look back.
        assertTrue(pushPerPage(swipes).all { it <= 1 }, text)
        assertTrue(swipes.none { it.reason.startsWith("push the list back") }, text)
        val swiped = log.filter { it.startsWith("Swiped:") && !it.contains("end of list") }
        assertTrue(swiped.size >= 4 && swiped.all { it.startsWith("Swiped: 5 new copies") }, log.joinToString("\n"))
    }

    /** Pages after the big swipes: how often each page was pushed on (without the first page with the measuring swipe). */
    private fun pushPerPage(swipes: List<Action.Swipe>): List<Int> {
        val pages = ArrayList<Int>()
        for (w in swipes) {
            if (w.reason.startsWith("further down")) pages += 0 else if (pages.isNotEmpty()) pages[pages.size - 1]++
        }
        return pages.drop(1)
    }

    @Test
    fun `A - field test 1,31 - list visibly slides on after every swipe - look back and push once, nothing missing`() {
        // Nov 12 (field test 1.31, report 14:44): after every big swipe "list is still sliding" (3–4 images), then
        // push back, push on and often back once more – mostly only 4 new copies, 4–5 s per page.
        // Measured: long swipes (0.9 s) move the list 1.14 times as far as dragged, short ones (0.4 s) about 1.3 times.
        // Simulated: 1.05 times while dragging (short 1.0 times) and then visibly 3 × 25 pixels of sliding on.
        val game = GameFake(start)
        game.pixelExact = true
        game.swipeFactor = 1.05
        game.swipeFactorShort = 1.0
        game.slideAfterImages = 3
        game.slipPx = 25
        game.slipMinPull = 150
        longList(game, 82)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it }, swipeRatioStart = 1.14)
        val seen = HashSet<List<Int?>>()
        val swipes = ArrayList<Action.Swipe>()
        runSteps(bot, game, 3000, perStep = { e ->
            if (e is Outcome.Act && (e.botAction.reason.startsWith("further down") || e.botAction.reason.contains("round over"))) {
                game.lastImage!!.rows.forEach { seen += it.stats }
            }
            if (e is Outcome.Act && e.botAction is Action.Swipe) swipes += e.botAction as Action.Swipe
        }) { game.handledActions.any { it.contains("round over") } }
        val toPoint = pushPerPage(swipes)
        val swiped = log.filter { it.startsWith("Swiped:") && !it.contains("end of list") }
        val report = "pushes per page: $toPoint · " + swiped.count { it.startsWith("Swiped: 5 new") } + " of " +
            swiped.size + " pages with 5 new copies\n" + swipes.joinToString("\n") { "${it.reason} ${it.from.y - it.toPoint.y}" }
        assertEquals((1..82).map { listOf(it, it, it) }.toSet(), seen, "all 82 copies fully seen\n$report")
        // Nov 12 (review of 1.31): after sliding on the bot always looks back (better safe than sorry). With the
        // own ratio of the short swipes ONE push is enough after that: at most 2 swipes per page (before: 3).
        val after = toPoint.drop(4).dropLast(1)
        assertTrue(after.size >= 8 && after.all { it <= 2 }, report)
        assertTrue(swiped.drop(4).count { it.startsWith("Swiped: 5 new") } >= swiped.drop(4).size * 0.8, report)
    }

    @Test
    fun `A - the app's start value is limited to sensible bounds`() {
        val empty = ScreenReader { Screen.UNKNOWN }
        assertEquals(1.0, AuctionBot(listOf(cMinus), StopCondition(), empty).swipeRatio, 0.0001)
        assertEquals(SWIPE_RATIO_MAX, AuctionBot(listOf(cMinus), StopCondition(), empty, swipeRatioStart = 9.0).swipeRatio, 0.0001)
        assertEquals(SWIPE_RATIO_MIN, AuctionBot(listOf(cMinus), StopCondition(), empty, swipeRatioStart = 0.1).swipeRatio, 0.0001)
    }

    // ---------------- Budget used up (Nov 12, field test 1.31) ----------------

    @Test
    fun `budget used up - say it once, do not page on, check every 25 s, keep bidding with returned SG`() {
        // Field test 1.31: budget 2500, 2473 SG were tied up in bids, the next copy cost ≥ 43 SG. The bot rightly did not
        // bid any more, but did not say so and kept paging for minutes – the user thought it was stuck.
        val game = GameFake(start)
        game.pixelExact = true
        game.withConfirm = false
        // Every copy costs 16, all end within the next 5 minutes. Budget 45: after 2 bids 13 SG are still free – that
        // is not enough for any copy any more, but for the lowest price of the rule (11).
        // Nov 23: the copies end a bit later (from 3.5 minutes on), so our bid is outbid below while its auction is still running
        // (before, the fake game gave back the SG of an auction that was already over – and counted as bought).
        for (i in 1..12) game.row("C-", 15, 200L + i * 15, i, i, i)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 45), game, logger = { log += it })
        runSteps(bot, game, 600) { log.any { it.startsWith("SG budget used up") } }
        val bids = game.bidPrices.toList()
        assertEquals(listOf(16, 16), bids, log.joinToString("\n"))
        assertTrue(bot.budgetPlanned, "hint at the IH button (budget)")
        assertEquals(16, bot.moneyMissingForSg)
        assertTrue(log.single { it.startsWith("SG budget used up") }.contains("32 of 45 SG are tied up in bids"), log.joinToString("\n"))

        // For 2 minutes: do not page on any more, only check at the top every ~25 s (refresh), no bid.
        val actionsBefore = game.handledActions.size
        val fromPos = game.current
        runSteps(bot, game, 600) { java.time.Duration.between(fromPos, game.current).toSeconds() >= 120 }
        val after = game.handledActions.drop(actionsBefore)
        assertTrue(after.none { it.startsWith("further down") }, after.toString())
        assertTrue(after.count { it.contains("refresh") } in 3..6, after.toString())
        assertEquals(bids, game.bidPrices, "no new bid")
        assertEquals(1, log.count { it.startsWith("SG budget used up") }, "said only once")

        // One of our own bids gets outbid → the SG come back → the bot keeps bidding.
        game.doOutbid(game.lists["C-"]!!.first { it.sign == Sign.CLOCK })
        runSteps(bot, game, 300) { game.bidPrices.size > bids.size }
        assertTrue(log.any { it.startsWith("SG back") }, log.takeLast(20).joinToString("\n"))
        assertTrue(game.bidPrices.size > bids.size, "bid again")
        assertTrue(game.topTapped.isEmpty())
    }

    @Test
    fun `budget tied up in long bids - keep waiting for hours while they are in front, bid on when SG come back`() {
        // Owner 25.11.: "limit 5000, 50 bids for 5000, only 2 win, the other 48 are outbid and give the SG back – the bot
        // must not have stopped before". Before, it stopped after 70 minutes of waiting although its bids were still in front.
        val game = GameFake(start)
        game.pixelExact = true
        game.withConfirm = false
        for (i in 1..12) game.row("C-", 15, 4 * 3600L + i * 15, i, i, i)   // every auction runs for 4 more hours
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus.copy(maxTimeLeftMin = 300)), StopCondition(sgBudget = 45), game, logger = { log += it })
        runSteps(bot, game, 600) { log.any { it.startsWith("SG budget used up") } }
        val bids = game.bidPrices.toList()
        assertEquals(listOf(16, 16), bids, log.joinToString("\n"))
        // 2 hours with both bids in front: no stop, no new bid.
        val fromPos = game.current
        val e = runSteps(bot, game, 5000) { java.time.Duration.between(fromPos, game.current).toMinutes() >= 120 }
        assertTrue(e !is Outcome.Done, "still running after 2 h: $e – ${log.takeLast(5)}")
        assertTrue(log.none { it.contains("has not been enough for any copy") }, log.takeLast(10).joinToString("\n"))
        assertEquals(bids, game.bidPrices, "no new bid while the money is tied up")
        // Now one is outbid → its SG come back → the bot bids again.
        game.doOutbid(game.lists["C-"]!!.first { it.sign == Sign.CLOCK })
        runSteps(bot, game, 300) { game.bidPrices.size > bids.size }
        assertTrue(game.bidPrices.size > bids.size, "bid again: ${log.takeLast(10)}")
    }

    @Test
    fun `budget used up with two rules - say it once, do not page on for the other rule either`() {
        // Nov 12 (review): with 2 rules the bot switched the rule after 2 empty rounds, forgot the waiting for money,
        // paged through the whole other list and reported it again – the 70 minutes never ran out.
        val game = GameFake(start)
        game.pixelExact = true
        game.withConfirm = false
        for (i in 1..12) game.row("C-", 15, 60L + i * 15, i, i, i)
        for (i in 1..12) game.row("B-", 40, 60L + i * 15, 100 + i, 100 + i, 100 + i)
        val log = ArrayList<String>()
        val rules = listOf(cMinus, SearchRule("B-", 10, 60, maxTimeLeftMin = 5))
        val bot = AuctionBot(rules, StopCondition(sgBudget = 45), game, logger = { log += it })
        runSteps(bot, game, 600) { log.any { it.startsWith("SG budget used up") } }
        val actionsBefore = game.handledActions.size
        val fromPos = game.current
        runSteps(bot, game, 1500) { java.time.Duration.between(fromPos, game.current).toSeconds() >= 240 }
        val after = game.handledActions.drop(actionsBefore)
        assertTrue(after.any { it.startsWith("open filter for B-") }, "also looks at the other rule: $after")
        assertTrue(after.none { it.startsWith("further down") }, after.toString())
        assertEquals(1, log.count { it.startsWith("SG budget used up") }, log.joinToString("\n"))
        assertEquals(listOf(16, 16), game.bidPrices)
    }

    @Test
    fun `budget used up and none of our own bids in front any more - stop with a reason, lock the phone`() {
        val game = GameFake(start)
        game.pixelExact = true
        game.withConfirm = false
        for (i in 1..6) game.row("C-", 15, 60L + i * 15, i, i, i)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 45), game, logger = { log += it })
        runSteps(bot, game, 600) { log.any { it.startsWith("SG budget used up") } }
        // All auctions end (won) – nothing can come back any more.
        game.current = game.current.plusSeconds(300)
        val fromPos = game.current
        val e = runSteps(bot, game, 600)
        // Nov 12 (review): only when that stays so for 60 s (a misread image ends nothing).
        assertTrue(java.time.Duration.between(fromPos, game.current).toSeconds() >= 60, "${java.time.Duration.between(fromPos, game.current)}")
        assertEquals(Outcome.Done(StopReason.BUDGET_REACHED), e, log.takeLast(15).joinToString("\n"))
        assertTrue(log.any { it.contains("None of our own bids in front") }, log.takeLast(15).joinToString("\n"))
        assertTrue(StopReason.BUDGET_REACHED.locks)
    }

    // ---------------- Field test 1.33 (Nov 12) ----------------

    @Test
    fun `field test 1,33 - 18 SG free, every copy costs 44 to 58 - wait right away on the first image, do not page`() {
        // Report 17:12: 2482 of 2500 SG were tied up in bids, every visible copy cost 50–58. The bot still kept paging
        // (it only noticed at the end of a whole round – and the rounds were long).
        val game = GameFake(start)
        game.pixelExact = true
        game.withConfirm = false
        game.row("B-", 50, 70, 1, 1, 1) // these two are still affordable (51 each)
        game.row("B-", 50, 80, 2, 2, 2)
        for (i in 3..15) game.row("B-", 44 + (i * 3) % 15, 80L + i * 15, i, i, i)
        val log = ArrayList<String>()
        val bMinus = SearchRule("B-", 10, 58, maxTimeLeftMin = 5)
        val bot = AuctionBot(listOf(bMinus), StopCondition(sgBudget = 120), game, logger = { log += it })
        runSteps(bot, game, 600) { java.time.Duration.between(start, game.current).toSeconds() >= 120 }
        assertEquals(listOf(51, 51), game.bidPrices, log.joinToString("\n") + "\n" + game.handledActions.joinToString("\n"))
        assertEquals(1, log.count { it.startsWith("SG budget used up: 102 of 120 SG are tied up in bids") }, log.joinToString("\n"))
        assertTrue(bot.budgetPlanned, "hint at the IH button")
        // At most the (short) measuring swipe that came before the message – never page on after that.
        val fromPos = log.indexOfFirst { it.startsWith("SG budget used up") }
        assertTrue(fromPos >= 0 && log.drop(fromPos).none { it.startsWith("Swiped") }, log.joinToString("\n"))
        assertTrue(game.handledActions.count { it.startsWith("further down") } <= 1, game.handledActions.toString())
    }

    @Test
    fun `field test 1,33 - a message over row 2 every few seconds - no waiting while checking, nothing missing`() {
        val game = GameFake(start)
        game.pixelExact = true
        game.swipeFactor = 1.14
        longList(game, 42)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, swipeRatioStart = 1.14)
        val seen = HashSet<List<Int?>>()
        var checkWait = 0
        runSteps(bot, game, 3000, perStep = { e ->
            // Every 4 seconds a message comes for 2.5 seconds (as in the report 17:12).
            game.messageAlways = java.time.Duration.between(start, game.current).toMillis() % 4000 < 2500
            game.lastImage?.rows?.forEach { z -> if (!z.covered && z.stats.all { it != null }) seen += z.stats }
            if (e is Outcome.Wait && e.reason.contains("waiting briefly to check")) checkWait++
        }) { game.handledActions.any { it.contains("round over") } }
        assertEquals((1..42).map { listOf(it, it, it) }.toSet(), seen, "all 42 copies fully seen")
        assertEquals(0, checkWait, "did not wait for the message while checking after the swipe")
    }

    @Test
    fun `field test 1,33 - one swipe slides 250 pixels too far - ratio stays, nothing missing`() {
        // Report 17:12: "wanted 905, moved 1283" – such outliers shifted the ratio (0.93 … 1.24).
        val game = GameFake(start)
        game.pixelExact = true
        game.swipeFactor = 1.14
        longList(game, 42)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it }, swipeRatioStart = 1.14)
        val seen = HashSet<List<Int?>>()
        var largeCount = 0
        runSteps(bot, game, 3000, perStep = { e ->
            if (e is Outcome.Act && e.botAction.reason == "further down" && ++largeCount == 4) game.nextSwipeExtra = 250
            game.lastImage?.rows?.forEach { z -> if (z.stats.all { it != null }) seen += z.stats }
        }) { game.handledActions.any { it.contains("round over") } }
        assertEquals((1..42).map { listOf(it, it, it) }.toSet(), seen, "all 42 copies seen")
        assertTrue(log.any { it.contains("does not fit the ratio") }, log.filter { it.startsWith("Swipe:") }.joinToString("\n"))
        assertEquals(1.14, bot.swipeRatio, 0.03, log.filter { it.startsWith("Swipe:") }.joinToString("\n"))
    }

    // ---------------- B) Keep bidding despite a message ----------------

    @Test
    fun `B - -7 is recognized even if Bidding successful came with every bid before`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.successMessageMs = 3000
        game.gameLimit = 3
        for (i in 1..6) game.row("C-", 10 + i, 60L + i * 20, i, i, i)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 400) { bot.bids.limitReported }
        assertTrue(bot.bids.limitReported, log.joinToString("\n"))
        assertEquals(3, game.bidPrices.size, "${game.bidPrices}")
        assertTrue(game.bidPrices.all { it <= 21 })
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
    }

    @Test
    fun `B - message over the Bid button - never Bid under it (not at the remembered position either), never at the top`() {
        // Nov 23 (review round 3): before, the bot tapped Bid at the remembered position under the band. Now it waits until
        // the band is gone; a band that stays closes the window with the X.
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 60, 1, 1, 1)
        game.row("C-", 16, 300, 2, 2, 2) // only bid once the first copy is bid on (ends later)
        game.row("C-", 17, 280, 3, 3, 3)
        // From the second Bid window on, a foreign message lies exactly over the Bid button (as on the reference screenshots):
        // "Current Bid" stays readable, the button is not recognized.
        val band = Message(1542, yTop = 600, yBottom = 760)
        val reader = ScreenReader {
            val b = game.readScreen()
            if (b.place == Place.BID && game.opened.size >= 2) b.copy(notice = band, buttons = b.buttons - GameButton.BID) else b
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus.copy(maxTimeLeftMin = 10)), StopCondition(), reader, logger = { log += it })
        val bidTaps = ArrayList<String>()
        runSteps(bot, game, 300, perStep = { e ->
            if (e is Outcome.Act && e.botAction.reason.startsWith("Bid for")) bidTaps += e.botAction.reason
        })
        assertEquals(listOf(16), game.bidPrices, log.joinToString("\n"))
        assertEquals(Spot(1641, 690), bot.bidButtonLearned)
        assertEquals(1, bidTaps.size, bidTaps.toString())
        assertTrue(bidTaps.none { it.contains("learned position") }, bidTaps.toString())
        assertTrue(log.any { it.startsWith("A message has been lying over the Bid button") }, log.joinToString("\n"))
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
    }

    @Test
    fun `B - Bid button under a message, position never seen - do not tap blindly`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 60, 1, 1, 1)
        val band = Message(1542, yTop = 600, yBottom = 760)
        val reader = ScreenReader {
            val b = game.readScreen()
            if (b.place == Place.BID) b.copy(notice = band, buttons = b.buttons - GameButton.BID) else b
        }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        val bidTaps = ArrayList<String>()
        runSteps(bot, game, 120, perStep = { e ->
            if (e is Outcome.Act && e.botAction.reason.startsWith("Bid for")) bidTaps += e.botAction.reason
        })
        assertTrue(bidTaps.isEmpty(), bidTaps.toString())
        assertTrue(game.bidPrices.isEmpty())
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
    }

    // ---------------- C) Price of the row not readable ----------------

    /** Reader with which no price in the bidding list is readable. */
    private fun withoutPrice(game: GameFake) = ScreenReader {
        val b = game.readScreen()
        if (b.place == Place.MARKET) b.copy(rows = b.rows.map { it.copy(price = null) }) else b
    }

    @Test
    fun `C - price not readable, max price checked in the filter - bid anyway, never above max price+1`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 60, 1, 1, 1)
        game.row("C-", 20, 90, 2, 2, 2)
        game.row("C-", 25, 120, 3, 3, 3) // too expensive – the game's filter (up to 20) does not show it at all
        val bot = AuctionBot(listOf(cMinus), StopCondition(), withoutPrice(game))
        runSteps(bot, game, 300) { game.bidPrices.size >= 2 }
        assertEquals(setOf(16, 21), game.bidPrices.toSet())
        assertTrue(game.bidPrices.all { it <= 21 }, "never above max price+1")
        assertTrue(game.topTapped.isEmpty())
    }

    @Test
    fun `C - price not readable and price fields do not work - skip the row`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.inputWorks = false // the filter max price cannot be set → the game shows too expensive ones too
        game.row("C-", 15, 60, 1, 1, 1)
        game.row("C-", 26, 90, 2, 2, 2)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), withoutPrice(game))
        runSteps(bot, game, 200)
        assertEquals(false, bot.priceFieldsWork)
        assertTrue(game.bidPrices.isEmpty(), "never bid without a readable price and without a filter max price: ${game.bidPrices}")
        assertTrue(game.opened.isEmpty(), "not even opened")
    }
}
