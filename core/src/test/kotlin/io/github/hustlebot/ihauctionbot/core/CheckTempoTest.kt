package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 12 (independent review of the speed changes from Nov 11: swiping measures along, bidding on through messages):
 * one test each for the two bugs the review found – so that they do not come back.
 */
class CheckTempoTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 12, 9, 0).atZone(BERLIN).toInstant()
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)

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

    // ---------------- 1. Swiping: the end of the list is not a measurement ----------------

    /**
     * Short list (9 copies): from the top the list can only move 703 instead of 905 pixels (78 %). Earlier that did not count as
     * the end of the list (only below 60 %), but as a measurement: after two rounds the ratio was 0.84 instead of 1.00. When
     * new auctions came in afterwards, the finger dragged too far, the estimate from the row grid was "certainly" one row
     * off – and on EVERY page a copy was missing (6, 12, 18, 24), although the log said "5 new copies".
     */
    @Test
    fun `end of the list does not distort the swipe ratio - no copy missing afterwards`() {
        val game = GameFake(start)
        game.pixelExact = true
        game.swipeFactor = 1.0 // the game moves the list exactly as far as the finger
        for (i in 1..9) game.row("C-", 15, 10_000L + i, i, i, i, sign = Sign.CLOCK)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        var rounds = 0
        runSteps(bot, game, 600, perStep = { e ->
            if (e is Outcome.Act && e.botAction.reason.contains("round over")) rounds++
        }) { rounds >= 2 }
        val afterTwoRounds = bot.swipeRatio
        assertEquals(1.0, afterTwoRounds, 0.05, log.filter { it.startsWith("Swipe:") }.joinToString("\n"))
        assertTrue(log.any { it.startsWith("Swipe: list was at its end") }, "measurement at the end of the list taken back")

        // New auctions come in (the list gets long): now every copy must be fully visible once.
        for (i in 10..30) game.row("C-", 15, 10_000L + i, i, i, i, sign = Sign.CLOCK)
        val seen = HashSet<List<Int?>>()
        runSteps(bot, game, 600, perStep = { e ->
            if (e is Outcome.Act && (e.botAction.reason.startsWith("further down") || e.botAction.reason.contains("round over"))) {
                game.lastImage!!.rows.forEach { seen += it.stats }
            }
        }) { game.handledActions.count { it.contains("round over") } >= 3 }
        val missing = (1..30).map { listOf(it, it, it) }.filter { it !in seen }
        assertTrue(
            missing.isEmpty(),
            "ratio $afterTwoRounds; never seen: $missing\n" +
                log.filter { it.startsWith("Swipe:") || it.startsWith("Swiped") || it.startsWith("List") }.joinToString("\n"),
        )
    }

    /**
     * The app passes in the ratio from the last run (1.0), but today the list moves 1.2 times as far. Earlier
     * the start value counted as two measurements: the estimate from the row grid was "certain" right away – and was one row
     * off, a copy was missing on EVERY page. Now a short measuring swipe checks the start value first.
     */
    @Test
    fun `outdated start value from the app - no copy is skipped`() {
        val game = GameFake(start)
        game.pixelExact = true
        game.swipeFactor = 1.2
        for (i in 1..40) game.row("C-", 15, 10_000L + i, i, i, i, sign = Sign.CLOCK)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it }, swipeRatioStart = 1.0)
        val seen = HashSet<List<Int?>>()
        runSteps(bot, game, 900, perStep = { e ->
            if (e is Outcome.Act && (e.botAction.reason.startsWith("further down") || e.botAction.reason.contains("round over"))) {
                game.lastImage!!.rows.forEach { seen += it.stats }
            }
        }) { game.handledActions.any { it.contains("round over") } }
        assertTrue(game.handledActions.any { it.contains("round over") }, "got to the end of the list")
        val missing = (1..40).map { listOf(it, it, it) }.filter { it !in seen }
        assertTrue(
            missing.isEmpty(),
            "ratio ${bot.swipeRatio}; never seen: $missing\n" +
                log.filter { it.startsWith("Swipe:") || it.startsWith("Swiped") || it.startsWith("List") }.joinToString("\n"),
        )
    }

    // ---------------- 2. SG display comes ~2 s late ----------------

    /** Like the real game (report Nov 11): the SG balance at the top right only shows a new value [lagMs] later. */
    private fun sgDelayed(game: GameFake, lagMs: Long) = object : ScreenReader {
        val history = ArrayList<Pair<Instant, Int?>>()
        override fun readScreen(): Screen {
            val b = game.readScreen()
            if (history.lastOrNull()?.second != game.sg) history += game.current to game.sg
            val old = history.lastOrNull { !it.first.isAfter(game.current.minusMillis(lagMs)) }?.second ?: history.first().second
            return if (b.sg != null) b.copy(sg = old) else b
        }
    }

    private fun budgetRun(budget: Int, viaMessage: Boolean): List<Int> {
        val game = GameFake(start)
        game.sg = 1000
        game.withConfirm = false // as usual on the phone: right back to the list after "Bid"
        game.successMessageMs = 3500 // "Bidding successful" lies over the list for 3–4 s
        game.row("C-", 15, 100, 1, 1, 1)
        game.row("C-", 15, 120, 2, 2, 2)
        val bot = AuctionBot(
            listOf(cMinus), StopCondition(sgBudget = budget), sgDelayed(game, 2000), viaMessageTap = viaMessage,
        )
        runSteps(bot, game, 200)
        return game.bidPrices.toList()
    }

    /**
     * Budget 30, bids of 16 each: only ONE bid fits. Earlier the bot waited until "Bidding successful" was gone (3–4 s) –
     * by then the SG balance was already right. Since it bids on through the message, it calculated with the old SG balance and bid
     * once more right away: 32 SG with a budget of 30.
     */
    @Test
    fun `budget - SG display comes later - bidding on through the message does not exceed the budget`() {
        assertEquals(listOf(16), budgetRun(30, viaMessage = false), "wait for the message")
        assertEquals(listOf(16), budgetRun(30, viaMessage = true), "bid on through the message")
        // If two bids fit into the budget, two come (the lock does not hold anything up permanently).
        assertEquals(listOf(16, 16), budgetRun(40, viaMessage = true), "budget 40: two bids")
    }

    // ---------------- 3. "Bidding successful" in the Bid window: never the X ----------------

    /**
     * A Bid window with "Bidding successful" over it, without the bot wanting to bid right now (e.g. after pause → resume):
     * the window is closing by itself. Earlier the bot tapped the X at the top on a steady image of it ("no bid
     * open") – if the window closes at that moment, the tap hits the "+" underneath. Now: just wait (limited).
     */
    @Test
    fun `Bidding successful in the Bid window without our own bid - never the X, stop after 30 s`() {
        var current = start
        val window = Screen(
            Place.BID, currentBidValue = 15, notice = Message(1224, yTop = 540, yBottom = 690),
            buttons = mapOf(GameButton.BID to Spot(1641, 690), GameButton.CLOSE to Spot(2105, 108)),
        )
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { window })
        val tapPoint = ArrayList<String>()
        var e: Outcome = Outcome.Paused
        for (i in 1..300) {
            e = bot.step(current)
            if (e is Outcome.Act) tapPoint += e.botAction.reason
            if (e is Outcome.Done) break
            current = current.plusMillis(380)
        }
        assertTrue(tapPoint.isEmpty(), "tap nothing while \"Bidding successful\" lies over it: $tapPoint")
        assertEquals(Outcome.Done(StopReason.WINDOW_STUCK), e, "never wait forever")
    }

    // ---------------- 4. Price of the row not readable: "Current Bid" the same twice ----------------

    /**
     * Price in the row not readable, game filter checked up to 20 – then there is no row the bot can compare "Current
     * Bid" with. Here the price has meanwhile risen to 120, and on the first steady image a digit got lost ("12").
     * Earlier the bot bid right away (the game then bids 121 – far above 21). Now "Current Bid" must be read the same
     * on two steady images in a row.
     */
    @Test
    fun `price of the row not readable - Current Bid must be read the same twice`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 60, 1, 1, 1)
        game.priceJumpInWindow = 105 // the Bid window shows 120
        var images = 0
        game.currentBidDisplay = { p ->
            images++
            when (images) {
                1 -> null // first image: not readable yet
                2 -> 12 // a digit got lost
                else -> p
            }
        }
        val reader = ScreenReader {
            val b = game.readScreen()
            if (b.place == Place.MARKET) b.copy(rows = b.rows.map { it.copy(price = null) }) else b
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader, logger = { log += it })
        runSteps(bot, game, 120) { game.bidPrices.isNotEmpty() }
        assertTrue(game.bidPrices.isEmpty(), "never bid above max price+1: ${game.bidPrices}\n" + log.joinToString("\n"))
        assertTrue(game.opened.isNotEmpty(), "the row was opened")
    }

    // ---------------- 5a. After the swipe an image without rows ----------------

    /**
     * After a swipe two images show the bidding list without a single row (loading more), and the list slides another
     * 200 pixels in that time. Earlier two empty images counted as "list stands still" – the check after the swipe
     * was skipped, and a copy was skipped. Now: empty images do not count, afterwards the position counts as uncertain.
     */
    @Test
    fun `empty images after the swipe - the check stays, no copy is skipped`() {
        val game = GameFake(start)
        game.pixelExact = true
        for (i in 1..30) game.row("C-", 15, 10_000L + i, i, i, i, sign = Sign.CLOCK)
        var largeCount = 0
        var empty = 0
        val reader = ScreenReader {
            val b = game.readScreen()
            if (empty > 0 && b.place == Place.MARKET) {
                empty--
                b.copy(rows = emptyList())
            } else {
                b
            }
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader, logger = { log += it })
        val seen = HashSet<List<Int?>>()
        runSteps(bot, game, 900, perStep = { e ->
            if (e is Outcome.Act && (e.botAction.reason.startsWith("further down") || e.botAction.reason.contains("round over"))) {
                game.lastImage!!.rows.forEach { seen += it.stats }
            }
            if (e is Outcome.Act && e.botAction is Action.Swipe) {
                // Only on the 3rd big swipe: the list slides another 2 × 100 pixels while 2 images show no row.
                val large = e.botAction.reason.startsWith("further down")
                if (large) largeCount++
                if (large && largeCount == 3) {
                    game.slideAfterImages = 2
                    game.slipPx = 100
                    empty = 2
                } else {
                    game.slideAfterImages = 0
                }
            }
        }) { game.handledActions.any { it.contains("round over") } }
        val missing = (1..30).map { listOf(it, it, it) }.filter { it !in seen }
        assertTrue(
            missing.isEmpty(),
            "never seen: $missing\n" + log.filter { it.startsWith("Swipe:") || it.startsWith("Swiped") || it.startsWith("List") }.joinToString("\n"),
        )
    }

    // ---------------- 5b. Auction about to end: not the X ----------------

    /**
     * The copy ends in 3 seconds; in the Bid window the price is too high (the bot wants to close it). When the auction ends,
     * the window may close by itself – a tap on the X at the top would then hit the "+". Now the bot waits until
     * [Pace.windowClosedWaitMs] after the end, only then it closes (limited, no stop needed).
     */
    @Test
    fun `auction about to end - do not close the Bid window with the X at the top`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 10_000, 9, 9, 9, sign = Sign.CLOCK) // so that the list is not empty
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 60) // set filter and sort order
        game.priceJumpInWindow = 10 // 25 in the Bid window – too expensive
        game.row("C-", 15, 3, 1, 1, 1)
        val end = game.current.plusSeconds(3)
        val xAt = ArrayList<Instant>()
        val e = runSteps(bot, game, 200, perStep = { x ->
            if (x is Outcome.Act && x.botAction.reason.startsWith("close Bid window")) xAt += game.current
        }) { xAt.isNotEmpty() && game.place == Place.MARKET }
        assertTrue(game.opened.any { it.first == listOf(1, 1, 1) }, "the row was opened\n" + log.joinToString("\n"))
        assertTrue(game.bidPrices.isEmpty())
        assertTrue(xAt.isNotEmpty(), "closed afterwards after all (do not wait forever)\n" + log.joinToString("\n"))
        assertTrue(
            xAt.all { !it.isBefore(end.plusMillis(Pace().windowClosedWaitMs)) },
            "X only ${Pace().windowClosedWaitMs / 1000} s after the end: X at $xAt, end $end",
        )
        assertTrue(e !is Outcome.Done, "no stop: $e")
    }
}
