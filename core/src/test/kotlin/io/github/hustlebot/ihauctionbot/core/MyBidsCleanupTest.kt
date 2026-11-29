package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 11: after "-7" (50 bids) the bot cleans up My Biddings. Outbid bids (red X at the top right) keep counting
 * in the game until the X is pressed. If the price still fits the rule → bid again, otherwise → press X.
 * Rows with a clock stay. The whole list from top to bottom, then back to the Bidding Market.
 */
class MyBidsCleanupTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 11, 21, 0).atZone(BERLIN).toInstant()

    /** As in the field example: B- filter 10–59 → bid at most 60, without a remaining time limit. */
    private val bMinus59 = SearchRule("B-", 10, 59)

    /** Actions on an image on which nothing could be tapped (loading screen, foreign window). */
    private val forbidden = ArrayList<String>()

    private fun runSteps(bot: AuctionBot, game: GameFake, steps: Int, deadline: (Outcome) -> Boolean = { false }): Outcome {
        var e: Outcome = Outcome.Paused
        repeat(steps) {
            e = bot.step(game.current)
            val seen = game.lastImage?.place
            when (val x = e) {
                is Outcome.Act -> {
                    if (seen == Place.LOADING || seen == Place.UNKNOWN) forbidden += "${x.botAction.reason} (on $seen)"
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

    /**
     * 10 bids in My Biddings (game limit 10 here), sorted by price:
     * 50 clock, 55 clock, 57 X, 58 clock, 58 clock, 59 X, 60 X, 61 X, 61 X, 62 X. In the bidding list a new copy for 30.
     */
    private fun fullList(game: GameFake): Map<Int, GameFake.SimRow> {
        game.withConfirm = false
        game.filter = "B"
        game.gameLimit = 10
        game.row("B-", 30, 250, 99, 99, 99)
        val m = LinkedHashMap<Int, GameFake.SimRow>()
        fun g(num: Int, price: Int, x: Boolean, rest: Long = 3000) {
            m[num] = game.myBid("B-", price, rest, 1000 + num, 2000 + num, num, outbid = x, inBidderList = false)
        }
        g(1, 50, false)
        g(2, 55, false)
        g(3, 57, true, rest = 188)
        g(4, 58, false)
        g(5, 58, false)
        g(6, 59, true)
        g(7, 60, true, rest = 697)
        g(8, 61, true)
        g(9, 61, true)
        g(10, 62, true)
        return m
    }

    @Test
    fun `after -7 - whole list from top to bottom, bid again on 57, dismiss 60 and 61, clock stays, then keep bidding`() {
        val game = GameFake(start)
        val m = fullList(game)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 10)), logger = { log += it })

        runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")

        // The limit came with the new bid (30 → 31) – only after that (and only once) My Biddings.
        assertTrue(log.any { it.contains("50 bids reached") }, everything)
        assertEquals(1, game.handledActions.count { it.startsWith("My Biddings") }, everything)
        // 57 → 58 and 59 → 60 bid again (bid ≤ 60), the expensive ones dismissed with X, clock rows never touched.
        assertEquals(listOf(58, 60, 31), game.bidPrices, everything)
        assertEquals(listOf(m[7], m[8], m[9], m[10]).map { it!!.stats }, game.dismissed.map { it.stats }, everything)
        assertEquals(game.dismissed, game.crossPressed, "every X exactly once")
        val touchedItems = game.opened.map { it.first } + game.crossPressed.map { it.stats }
        for (num in listOf(1, 2, 4, 5)) assertFalse(m[num]!!.stats in touchedItems, "clock row $num stays")
        assertTrue(log.any { it == "My Biddings: outbid at 57 → bid again with 58" }, everything)
        assertTrue(log.any { it.startsWith("My Biddings: outbid at 60 → dismissed (61 too expensive") }, everything)
        assertTrue(log.any { it.startsWith("My Biddings: outbid at 61 → dismissed (62 too expensive") }, everything)
        assertTrue(log.any { it.startsWith("My Biddings done: 2 bid again, 4 dismissed") }, everything)
        // Nothing tapped next to it, never at the top into the purchase bar, never on a loading image.
        assertTrue(game.wrongTapsMine.isEmpty(), everything)
        assertTrue(game.topTapped.isEmpty(), everything)
        assertTrue(forbidden.isEmpty(), forbidden.toString())
        // Back in the Bidding Market and bidding on; the limit is lifted.
        assertFalse(bot.cleansUp)
        assertFalse(bot.bids.limitReported)
        assertTrue(game.handledActions.contains("back to the Bidding Market"), everything)
        assertTrue(game.handledActions.any { it.startsWith("push the list in My Biddings further") }, "the list was scrolled through")
    }

    @Test
    fun `list is further down when opened - first all the way up, then everything`() {
        val game = GameFake(start)
        val m = fullList(game)
        game.offsetMineOnOpen = 900 // then the 57 (X) is not visible
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertTrue(game.handledActions.any { it.startsWith("push the list in My Biddings up") }, everything)
        assertTrue(log.any { it == "My Biddings: outbid at 57 → bid again with 58" }, "the row above too\n$everything")
        assertEquals(listOf(m[7], m[8], m[9], m[10]).map { it!!.stats }, game.dismissed.map { it.stats }, everything)
    }

    @Test
    fun `list slides too far when pushing on - one row back, no row left out`() {
        val game = GameFake(start)
        val m = fullList(game)
        game.swipeFactorMine = 1.5
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertTrue(log.any { it.contains("slid further than expected") }, everything)
        assertEquals(listOf(58, 60, 31), game.bidPrices, everything)
        assertEquals(listOf(m[7], m[8], m[9], m[10]).map { it!!.stats }, game.dismissed.map { it.stats }, everything)
    }

    @Test
    fun `a number is read one way, then another - wait briefly, then clean up anyway`() {
        val game = GameFake(start)
        val m = fullList(game)
        var n = 0
        val reader = ScreenReader {
            game.readScreen().let { b ->
                if (b.place != Place.MY_BIDS) return@let b
                n++
                // The bot reads the clock row with value 1 alternately as 1 and 7.
                b.copy(rows = b.rows.map { z -> if (z.stats[2] == 1 && n % 2 == 0) z.copy(stats = listOf(z.stats[0], z.stats[1], 7)) else z })
            }
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), reader, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        runSteps(bot, game, 3000) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(listOf(m[7], m[8], m[9], m[10]).map { it!!.stats }, game.dismissed.map { it.stats }, everything)
        assertTrue(game.bidPrices.contains(31), everything)
    }

    @Test
    fun `after the X two rows are missing (on auction ended at the same time) - no reason to stop`() {
        val game = GameFake(start)
        val m = fullList(game)
        var once = false
        val reader = ScreenReader {
            game.readScreen().let { b ->
                // Right after the first X another row is missing (auction over).
                if (b.place == Place.MY_BIDS && game.crossPressed.size == 1 && !once && b.rows.size >= 3) {
                    once = true
                    b.copy(rows = b.rows.dropLast(1))
                } else {
                    b
                }
            }
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), reader, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        val e = runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertFalse(e is Outcome.Done, everything)
        assertEquals(listOf(m[7], m[8], m[9], m[10]).map { it!!.stats }, game.dismissed.map { it.stats }, everything)
    }

    @Test
    fun `X opens on unknown window - tap nothing more, stop with a request for a screenshot`() {
        val game = GameFake(start)
        fullList(game)
        game.crossOpensWindow = true
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        val e = runSteps(bot, game, 1500)
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(Outcome.Done(StopReason.UNKNOWN_AFTER_X), e, everything)
        assertEquals("Unknown window after X in My Biddings – please save a report and check the GUIDE", StopReason.UNKNOWN_AFTER_X.text)
        assertEquals(1, game.crossPressed.size, everything)
        assertTrue(game.handledActions.last().startsWith("press red X in My Biddings"), "nothing after the X: $everything")
        assertTrue(game.tapsInForeign.isEmpty(), everything)
        assertTrue(forbidden.isEmpty(), forbidden.toString())
        // After that the bot stays stopped.
        assertEquals(Outcome.Done(StopReason.UNKNOWN_AFTER_X), bot.step(game.current))
    }

    @Test
    fun `X opens the Bid window of another row (list moved) - close it, never bid there, clean up on`() {
        // Nov 23 (emulator runs 21 and 24): the list re-sorted just before the tap – the X landed on a row in front.
        val game = GameFake(start)
        val m = fullList(game)
        game.crossOpensBidding = 1
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        val e = runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertFalse(e is Outcome.Done, everything)
        assertEquals(1, game.bidInsteadOfCross.size, everything)
        val foreign = game.bidInsteadOfCross.single()
        assertEquals(m[1]!!.stats, foreign.stats, everything)
        // Closed with its X, no bid in it (the row in front keeps its price), nothing at the top except that X.
        assertEquals(1, game.handledActions.count { it.startsWith("close Bid window (opened by the X in My Biddings") }, everything)
        assertEquals(50, foreign.price, everything)
        assertTrue(log.any { it.startsWith("My Biddings: the list moved before the red X") }, everything)
        // The clean-up goes on as without the slip: same bids, same rows dismissed, then bidding on.
        assertEquals(listOf(58, 60, 31), game.bidPrices, everything)
        assertEquals(listOf(m[7], m[8], m[9], m[10]).map { it!!.stats }, game.dismissed.map { it.stats }, everything)
        assertTrue(game.topTapped.isEmpty(), everything)
        assertTrue(game.wrongTapsMine.isEmpty(), everything)
        assertTrue(forbidden.isEmpty(), forbidden.toString())
    }

    @Test
    fun `after closing that Bid window old screenshots quietFor show it - its X is not tapped a second time`() {
        // Nov 23 (fake-game test with 2 s delay): the X of the window was tapped again on an old screenshot – into the
        // top bar of My Biddings. Old screenshots of the closed window are now waited out.
        val game = GameFake(start)
        val m = fullList(game)
        game.crossOpensBidding = 1
        game.oldBidAfterClose = 4
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        val e = runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertFalse(e is Outcome.Done, everything)
        assertEquals(1, game.handledActions.count { it.startsWith("close Bid window (opened by the X in My Biddings") }, everything)
        assertTrue(log.any { it.startsWith("My Biddings: the list moved before the red X") }, everything)
        assertTrue(game.topTapped.isEmpty(), "never into the top bar: ${game.topTapped}\n$everything")
        assertEquals(listOf(m[7], m[8], m[9], m[10]).map { it!!.stats }, game.dismissed.map { it.stats }, everything)
        assertTrue(forbidden.isEmpty(), forbidden.toString())
    }

    @Test
    fun `X keeps opening Bid windows of other rows - close twice, the third time stop as before`() {
        val game = GameFake(start)
        fullList(game)
        game.crossOpensBidding = 99
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        val e = runSteps(bot, game, 1500)
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(Outcome.Done(StopReason.UNKNOWN_AFTER_X), e, everything)
        assertEquals(MAX_BID_AFTER_CROSS + 1, game.bidInsteadOfCross.size, everything)
        assertEquals(MAX_BID_AFTER_CROSS, game.handledActions.count { it.startsWith("close Bid window (opened by the X in My Biddings") }, everything)
        // Never "Bid" in such a window, nothing after the last X, never at the top into the purchase bar.
        assertTrue(game.bidInsteadOfCross.all { it.price == 50 }, everything)
        assertTrue(game.handledActions.last().startsWith("press red X in My Biddings"), "nothing after the last X: $everything")
        assertTrue(game.topTapped.isEmpty(), everything)
        assertTrue(forbidden.isEmpty(), forbidden.toString())
    }

    @Test
    fun `bidding again gets -7 itself - then this row is dismissed`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.gameLimit = 4
        game.rebidNeedsSpace = true
        game.row("B-", 30, 250, 99, 99, 99)
        val x = game.myBid("B-", 57, 600, 1, 1, 1, outbid = true, inBidderList = false)
        for (i in 2..4) game.myBid("B-", 58, 3000, i, i, i, inBidderList = false)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 4)), logger = { log += it })
        runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(listOf(x), game.dismissed, everything)
        assertTrue(log.any { it.contains("bidding again did not work") && it.contains("dismissed") }, everything)
        assertEquals(listOf(31), game.bidPrices, "bidding again did not go through, then the new bid")
        assertTrue(forbidden.isEmpty(), forbidden.toString())
    }

    @Test
    fun `price in the Bid window went up while bidding again - window closed, dismiss the row`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.gameLimit = 4
        game.row("B-", 30, 250, 99, 99, 99)
        val x = game.myBid("B-", 57, 600, 1, 1, 1, outbid = true, inBidderList = false)
        for (i in 2..4) game.myBid("B-", 58, 3000, i, i, i, inBidderList = false)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 4)), logger = { log += it })
        runSteps(bot, game, 400) { bot.bids.limitReported }
        game.priceJumpInWindow = 5 // someone bids while the window opens: 62 > 59
        runSteps(bot, game, 1500) { game.dismissed.isNotEmpty() }
        // Nov 11 (long run): a jump of more than 2 SG counts as "a different copy opened" – after that as normal.
        game.priceJumpInWindow = 0
        runSteps(bot, game, 1500) { game.bidPrices.isNotEmpty() }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(listOf(x), game.dismissed, everything)
        assertTrue(game.handledActions.any { it.startsWith("close Bid window (too expensive)") }, everything)
        assertTrue(log.any { it.contains("dismissed (too expensive)") }, everything)
        assertEquals(listOf(31), game.bidPrices, "then the new bid (30 + 1)")
    }

    @Test
    fun `rule with a remaining time limit - outbid, but ends too late - dismiss instead of bidding again`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.gameLimit = 3
        game.row("B-", 30, 250, 99, 99, 99)
        val x = game.myBid("B-", 57, 697, 1, 1, 1, outbid = true, inBidderList = false) // 00:11:37
        game.myBid("B-", 58, 3000, 2, 2, 2, inBidderList = false)
        game.myBid("B-", 58, 3000, 3, 3, 3, inBidderList = false)
        val log = ArrayList<String>()
        val rule = SearchRule("B-", 10, 59, maxTimeLeftMin = 5)
        val bot = AuctionBot(listOf(rule), StopCondition(), game, bids = game.known(BidManager(limit = 3)), logger = { log += it })
        runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(listOf(x), game.dismissed, everything)
        assertTrue(log.any { it.contains("dismissed (remaining time 11 min") && it.contains("only last 5 min") }, everything)
    }

    @Test
    fun `only bid again, nothing dismissed - no slot freed, wait until the earliest end`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.gameLimit = 3
        game.row("B-", 30, 250, 99, 99, 99)
        game.myBid("B-", 57, 600, 1, 1, 1, outbid = true, inBidderList = false)
        game.myBid("B-", 58, 100, 2, 2, 2, inBidderList = false)
        game.myBid("B-", 58, 3000, 3, 3, 3, inBidderList = false)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 3)), logger = { log += it })
        runSteps(bot, game, 1500) { bot.bids.bidAgainFrom != null && game.place == Place.MARKET }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(listOf(58), game.bidPrices, everything)
        assertTrue(game.dismissed.isEmpty(), everything)
        val fromPos = bot.bids.bidAgainFrom
        assertNotNull(fromPos, everything)
        // Earliest end: copy 2 after 100 s, plus 5 s.
        assertTrue(!fromPos!!.isBefore(start.plusSeconds(104)) && !fromPos.isAfter(start.plusSeconds(105)), "$fromPos\n$everything")
        assertTrue(log.any { it.startsWith("My Biddings done: 1 bid again, 0 dismissed") && it.contains("no slot freed") }, everything)
    }

    @Test
    fun `price in My Biddings not readable - do not guess, dismiss`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.gameLimit = 3
        game.row("B-", 30, 250, 99, 99, 99)
        val x = game.myBid("B-", 57, 600, 1, 1, 1, outbid = true, inBidderList = false)
        game.myBid("B-", 58, 3000, 2, 2, 2, inBidderList = false)
        game.myBid("B-", 58, 3000, 3, 3, 3, inBidderList = false)
        val reader = ScreenReader {
            game.readScreen().let { b ->
                if (b.place == Place.MY_BIDS) b.copy(rows = b.rows.map { if (it.outbidCross) it.copy(price = null) else it }) else b
            }
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), reader, bids = game.known(BidManager(limit = 3)), logger = { log += it })
        runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(listOf(x), game.dismissed, everything)
        assertTrue(log.any { it.contains("dismissed (price not readable") }, everything)
        assertEquals(listOf(31), game.bidPrices, "nothing bid again")
    }

    @Test
    fun `copy not from our own bookkeeping - never bid again, outbid ones only dismissed`() {
        // Nov 11 (review): earlier the rule with the same rank letter applied to unknown copies. But the badge
        // only shows the letter (B), not whether B-, B or B+ – after a restart a B+ could have been bid on again
        // under the B- rule. Now: unknown → never bid again; outbid → only the X.
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.gameLimit = 3
        game.row("B-", 30, 250, 99, 99, 99)
        // 57 would fit the B- rule – still do not bid again, the bot does not know the copy.
        val x = game.myBid("B-", 57, 600, 1, 1, 1, outbid = true, inBidderList = false)
        game.myBid("B-", 58, 3000, 2, 2, 2, inBidderList = false)
        game.myBid("B-", 58, 3000, 3, 3, 3, inBidderList = false)
        val log = ArrayList<String>()
        val bot = AuctionBot(
            listOf(bMinus59, SearchRule("B", 10, 80)), StopCondition(), game, bids = BidManager(limit = 3), logger = { log += it },
        )
        runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(listOf(x), game.dismissed, everything)
        assertTrue(log.any { it.contains("dismissed (no matching rule (copy not from our own bookkeeping))") }, everything)
        assertFalse(game.bidPrices.contains(58), "not bid again: ${game.bidPrices}")
    }

    @Test
    fun `X does not work - press at most twice, then leave the row`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.gameLimit = 3
        game.crossHasNoEffect = true
        game.row("B-", 30, 250, 99, 99, 99)
        game.myBid("B-", 65, 600, 1, 1, 1, outbid = true, inBidderList = false)
        game.myBid("B-", 58, 3000, 2, 2, 2, inBidderList = false)
        game.myBid("B-", 58, 3000, 3, 3, 3, inBidderList = false)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 3)), logger = { log += it })
        runSteps(bot, game, 1500) { bot.bids.bidAgainFrom != null && game.place == Place.MARKET }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertEquals(MAX_CROSS_ATTEMPTS, game.crossPressed.size, everything)
        assertTrue(log.any { it.contains("the X does not work") }, everything)
        assertTrue(log.any { it.startsWith("My Biddings done: 0 bid again, 0 dismissed") && it.contains("no slot freed") }, everything)
    }

    @Test
    fun `without -7 - no My Biddings in the first minutes, even with outbid bids`() {
        // Nov 26: a regular check every 4 minutes can be switched on (Pace.myBidsCheckMs, off by default; see below).
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.row("B-", 30, 250, 99, 99, 99)
        game.row("B-", 31, 260, 98, 98, 98)
        game.myBid("B-", 57, 600, 1, 1, 1, outbid = true, inBidderList = false)
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game)
        runSteps(bot, game, 600) { java.time.Duration.between(start, game.current).toMinutes() >= 3 }
        assertTrue(game.bidPrices.isNotEmpty())
        assertTrue(game.handledActions.none { it.startsWith("My Biddings") || it.contains("in My Biddings") }, game.handledActions.toString())
        assertTrue(game.crossPressed.isEmpty())
    }

    @Test
    fun `regular check after 4 minutes - outbid bid with room left is bid again, a too expensive one is dismissed`() {
        // Nov 26 (owner): "I was outbid – the bot must bid again while it is under the max price, otherwise dismiss it with
        // the red X; it should scroll down My Biddings". Before, My Biddings was only opened at 50 bids.
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.row("B-", 30, 250, 99, 99, 99)
        val toPoint = game.myBid("B-", 57, 900, 1, 1, 1, outbid = true, inBidderList = false)
        val gone = game.myBid("B-", 61, 900, 2, 2, 2, outbid = true, inBidderList = false)
        game.myBid("B-", 50, 900, 3, 3, 3, inBidderList = false)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 50)), logger = { log += it }, pace = Pace(myBidsCheckMs = 240_000))
        runSteps(bot, game, 6000) { log.any { it.startsWith("My Biddings done") } }
        runSteps(bot, game, 20)
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        val pendingCheck = log.indexOfFirst { it.startsWith("Checking My Biddings (every 4 min") }
        assertTrue(pendingCheck >= 0, everything)
        assertTrue(log.any { it.startsWith("My Biddings done: 1 bid again, 1 dismissed") && it.contains("room again, bidding on") }, everything)
        assertTrue(58 in game.bidPrices, "outbid at 57 → bid again with 58: ${game.bidPrices}\n$everything")
        assertEquals(listOf(gone), game.dismissed, everything)
        assertFalse(toPoint in game.dismissed)
        assertTrue(forbidden.isEmpty(), forbidden.toString())
    }

    @Test
    fun `outbid copy quietFor shows the clock in My Biddings - refresh once, then bid again`() {
        // Nov 26 (owner): "if it sees I was outbid and My Biddings does not show it yet, refresh My Biddings".
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.row("B-", 30, 250, 99, 99, 99)
        game.myBid("B-", 57, 900, 1, 1, 1, outbid = true, inBidderList = false)
        game.myBid("B-", 50, 900, 3, 3, 3, inBidderList = false)
        // My Biddings is not up to date until it is refreshed: copy 1-1-1 still shows the clock there.
        val reader = ScreenReader {
            val b = game.readScreen()
            if (b.place == Place.MY_BIDS && game.handledActions.none { it.startsWith("refresh My Biddings") }) {
                b.copy(rows = b.rows.map { if (it.id == "1-1-1") it.copy(sign = Sign.CLOCK, outbidCross = false, crossPoint = null) else it })
            } else {
                b
            }
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), reader, bids = game.known(BidManager(limit = 50)), logger = { log += it }, pace = Pace(myBidsCheckMs = 240_000))
        runSteps(bot, game, 6000) { log.any { it.startsWith("My Biddings done") } }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertTrue(log.any { it.startsWith("My Biddings: 1 copies outbid in the Bidding Market still show the clock here (1-1-1)") }, everything)
        assertEquals(1, game.handledActions.count { it.startsWith("refresh My Biddings") }, "refreshed exactly once\n$everything")
        assertTrue(58 in game.bidPrices, "bid again after the refresh: ${game.bidPrices}\n$everything")
        assertTrue(forbidden.isEmpty(), forbidden.toString())
    }

    // ---------------- Nov 11: own count (about 50 in My Biddings) ----------------

    @Test
    fun `own count - at about 50 in My Biddings clean up right away, without waiting for -7`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        // The game never reports "-7" here (limit 50) – the bot counts by itself: limit 3.
        for (i in 1..4) game.row("B-", 29 + i, 200L + i * 10, 90 + i, 90 + i, 90 + i)
        val x = game.myBid("B-", 70, 600, 1, 1, 1, outbid = true, inBidderList = false)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 3)), logger = { log += it })
        runSteps(bot, game, 1500) { bot.bids.bidAgainFrom != null || game.bidPrices.size >= 4 }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertTrue(log.any { it.startsWith("About 3/3 in My Biddings – cleaning up there") }, everything)
        assertTrue(game.handledActions.none { it.contains("(limit)") }, "no -7: $everything")
        assertEquals(listOf(x), game.dismissed, everything)
        // After that the counter shows 3 (our own three) – still full: wait instead of starting a fourth copy.
        assertEquals(listOf(31, 32, 33), game.bidPrices, everything)
        assertTrue(log.any { it.contains("1 dismissed · approx. 3/3 – no slot freed") }, everything)
        assertEquals(1, game.handledActions.count { it.startsWith("My Biddings") }, "at most one pass\n$everything")
    }

    @Test
    fun `own count too high (auctions already over) - short look, quietFor room, keep bidding`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.row("B-", 30, 250, 99, 99, 99)
        game.myBid("B-", 58, 3000, 1, 1, 1, inBidderList = false)
        val bidManager = game.known(BidManager(limit = 10)).apply { entriesCounted(10) }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = bidManager, logger = { log += it })
        runSteps(bot, game, 1500) { game.bidPrices.isNotEmpty() }
        runSteps(bot, game, 3) // the bot counts the bid as soon as the list is back
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertTrue(log.any { it.contains("still room, no cleanup needed") }, everything)
        assertEquals(listOf(31), game.bidPrices, everything)
        assertEquals(2, bidManager.records, "counter (1) + new bid")
        assertTrue(game.handledActions.none { it.startsWith("push the list in My Biddings") }, "no pass needed\n$everything")
    }

    @Test
    fun `own count - nothing free and full - one pass, then wait about 2 minutes, never in a circle`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.row("B-", 30, 1000, 99, 99, 99)
        for (i in 1..3) game.myBid("B-", 58, 3000, i, i, i, inBidderList = false)
        val bidManager = game.known(BidManager(limit = 3)).apply { entriesCounted(3) }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = bidManager, logger = { log += it })
        val openArea = ArrayList<Instant>()
        var before = 0
        runSteps(bot, game, 4000) {
            val n = game.handledActions.count { h -> h.startsWith("My Biddings") }
            if (n > before) openArea += game.current
            before = n
            java.time.Duration.between(start, game.current).toMinutes() >= 7
        }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertTrue(game.bidPrices.isEmpty(), "full – no new bid\n$everything")
        assertTrue(openArea.size in 2..5, "a few passes, not all the time: $openArea\n$everything")
        openArea.zipWithNext().forEach { (a, b) ->
            assertTrue(java.time.Duration.between(a, b).toSeconds() >= 110, "at least ~2 minutes apart: $a → $b")
        }
        assertTrue(log.any { it.contains("no slot freed") && it.contains("bidding again from") }, everything)
        assertTrue(game.crossPressed.isEmpty() && game.opened.isEmpty(), "clock rows never touched")
    }

    @Test
    fun `loading screen after bidding - just wait, tap nothing`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.filter = "B"
        game.loadingAfterBidding = 4
        game.row("B-", 30, 250, 99, 99, 99)
        game.row("B-", 31, 260, 98, 98, 98)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 400) { game.bidPrices.size >= 2 }
        assertEquals(listOf(31, 32), game.bidPrices)
        assertTrue(forbidden.isEmpty(), forbidden.toString())
        assertTrue(log.any { it.startsWith("Loading screen (golden star)") }, log.joinToString("\n"))
    }

    @Test
    fun `loading screen does not go away - never tap, uncertain after one minute`() {
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), { Screen(Place.LOADING) }, logger = { log += it })
        var t = start
        var unsure = false
        repeat(200) {
            val e = bot.step(t)
            assertFalse(e is Outcome.Act, "$e")
            if (e is Outcome.Unsure) unsure = true
            t = t.plusMillis(
                when (e) {
                    is Outcome.Wait -> e.ms
                    is Outcome.Unsure -> e.ms
                    else -> 1000
                },
            )
        }
        assertTrue(unsure, "after one minute the image counts as uncertain (the app saves it)")
        assertEquals(1, log.count { it.startsWith("Loading screen (golden star)") })
    }

    @Test
    fun `X point comes from recognition - if it is missing, nothing is pressed`() {
        val bidManager = BidManager(limit = 4).apply { limitMessage(start, sure = true) }
        val menu = mapOf(GameButton.MENU_BIDDER_MARKET to Spot(321, 427), GameButton.MENU_MY_BIDS to Spot(321, 488))
        // Row with X, but without an X point found (and too expensive → would have to be dismissed).
        val z = Row(374, 70, null, 600, true, listOf(1, 1, 1), Sign.NONE, true, 'B', Spot(1356, 434))
        val log = ArrayList<String>()
        val bot = AuctionBot(
            listOf(bMinus59), StopCondition(),
            { Screen(Place.MY_BIDS, rows = listOf(z), ongoingBids = 4, sg = 1000, buttons = menu) },
            bids = bidManager, logger = { log += it },
        )
        var t = start
        val tapped = ArrayList<Action>()
        repeat(30) {
            when (val e = bot.step(t)) {
                is Outcome.Act -> tapped += e.botAction
                else -> Unit
            }
            t = t.plusMillis(500)
        }
        assertTrue(tapped.none { it is Action.Tap && it.point.x > 2000 }, tapped.toString())
        assertTrue(log.any { it.contains("red X at") && it.contains("not found exactly") }, log.joinToString("\n"))
        assertNull(tapped.filterIsInstance<Action.Tap>().firstOrNull { it.reason.startsWith("press red X") })
    }

    @Test
    fun `field test 1,33 - list moves 1,2 times as far - no pushing back with the learned ratio`() {
        // Nov 12 (field test 1.33): while cleaning up, almost after every push "slid further than expected – one
        // row back". The list in My Biddings moves further than the finger drags, like the bidding list.
        val game = GameFake(start)
        val m = fullList(game)
        game.swipeFactorMine = 1.2
        val log = ArrayList<String>()
        val bot = AuctionBot(
            listOf(bMinus59), StopCondition(), game, bids = game.known(BidManager(limit = 10)), logger = { log += it },
            swipeRatioStart = 1.2,
        )
        runSteps(bot, game, 1500) { game.bidPrices.contains(31) }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertTrue(game.handledActions.any { it.startsWith("push the list in My Biddings further") }, everything)
        assertTrue(log.none { it.contains("slid further than expected") }, everything)
        // Still every row seen: the same result as without pushing back.
        assertEquals(listOf(58, 60, 31), game.bidPrices, everything)
        assertEquals(listOf(m[7], m[8], m[9], m[10]).map { it!!.stats }, game.dismissed.map { it.stats }, everything)
        assertTrue(game.topTapped.isEmpty(), everything)
    }

    @Test
    fun `field test 1,33 - auction ends in seconds - no red X (the game does not accept it)`() {
        // Nov 12 (field test 1.33): "the X does not work" on three rows – all shortly before or after the end of their auction.
        val game = GameFake(start)
        val m = fullList(game)
        val endsSimultaneously = m[8]!!.stats
        val reader = ScreenReader {
            game.readScreen().let { b ->
                if (b.place != Place.MY_BIDS) b else b.copy(rows = b.rows.map { z -> if (z.stats == endsSimultaneously) z.copy(timeLeftSec = 8) else z })
            }
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), reader, bids = game.known(BidManager(limit = 10)), logger = { log += it })
        var e: Outcome = Outcome.Paused
        repeat(1500) {
            e = bot.step(game.current)
            when (val x = e) {
                is Outcome.Act -> {
                    game.executeAction(x.botAction)
                    val a = x.botAction
                    if (a is Action.EnterText || a is Action.EnterPassword || (a is Action.Series && a.hasInputs)) bot.inputResult(game.lastInputOk)
                    game.current = game.current.plusMillis(maxOf(x.nextStepMs, 380))
                }
                is Outcome.Wait -> game.current = game.current.plusMillis(maxOf(x.ms, 380))
                is Outcome.Unsure -> game.current = game.current.plusMillis(maxOf(x.ms, 380))
                else -> game.current = game.current.plusSeconds(1)
            }
            if (game.bidPrices.contains(31)) return@repeat
        }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        assertTrue(game.crossPressed.none { it.stats == endsSimultaneously }, everything)
        assertTrue(log.any { it.contains("about to end – no X") }, everything)
        // The other expensive rows keep being dismissed.
        assertTrue(game.crossPressed.any { it.stats == m[9]!!.stats }, everything)
    }

    @Test
    fun `counter 47 - do not clean up, keep bidding right away - clean up only at 50, no back and forth without a bid`() {
        // Nov 12 (rule): "If it says 49 or less there, it can go back to the auction house and keep bidding. If
        // it says 50, it must first wait until others run out or I get outbid."
        val game = GameFake(start)
        game.withConfirm = false
        game.ongoingBids = 47
        for (i in 1..8) game.row("B-", 30 + i, 60L + i * 30, 100 + i, 100 + i, 100 + i)
        val bidManager = BidManager()
        bidManager.myBidsRead(50, emptyList(), start) // full according to our own count
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus59), StopCondition(), game, bids = bidManager, logger = { log += it })
        runSteps(bot, game, 1500) { log.any { it.contains("cleaning up:") } || java.time.Duration.between(start, game.current).toMinutes() >= 6 }
        val everything = log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n")
        // First look: 47 → no cleanup, straight back and keep bidding.
        assertTrue(log.any { it.contains("47 bids running") && it.contains("no cleanup needed") }, everything)
        // Then 3 bids (47 → 50), then My Biddings again: now 50 → clean up.
        assertEquals(3, game.bidPrices.size, everything)
        assertTrue(log.any { it.contains("50 bids running") && it.contains("cleaning up:") }, everything)
        // Never twice in a row in My Biddings without a bid in between.
        assertEquals(2, game.handledActions.count { it.startsWith("My Biddings") }, everything)
    }
}
