package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 11 (field test 1.13):
 *  - The bot tapped the "+" next to the Starry Gems at the top (purchase window!) → tap lock at the top.
 *  - After bidding a loading screen sometimes came → wait, tap nothing.
 *  - After the 2nd scroll 3 of 12 copies were skipped → swipe exactly 5 rows, align, check.
 */
class SafetyAndScrollingTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 11, 21, 0).atZone(BERLIN).toInstant()
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)

    private fun runSteps(
        bot: AuctionBot,
        game: GameFake,
        steps: Int,
        perStep: (Outcome) -> Unit = {},
        deadline: (Outcome) -> Boolean = { false },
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

    // ---------------- Tap lock ----------------

    private val bidWindow = Screen(
        Place.BID, currentBidValue = 15,
        buttons = mapOf(GameButton.BID to Spot(1641, 690), GameButton.CLOSE to Spot(2105, 108)),
    )

    @Test
    fun `tap lock - never in the top bar, except the red X of a steady window`() {
        val market = Screen(Place.MARKET)
        // The "+" next to the Starry Gems (top right) and the back arrow (top left).
        assertNotNull(TapLock.inspect(Action.Tap(Spot(2105, 108), "x"), market, placeSteady = true))
        assertNotNull(TapLock.inspect(Action.Tap(Spot(60, 60), "back"), market, placeSteady = true))
        // In the middle of the list: allowed.
        assertNull(TapLock.inspect(Action.Tap(Spot(1356, 374), "row"), market, placeSteady = false))
        // Buttons below the bar (refresh, filter): allowed.
        assertNull(TapLock.inspect(Action.Tap(Spot(2180, 231), "Filter"), market, placeSteady = false))
        // Red X in the Bid window: only if the window is already steady.
        assertNull(TapLock.inspect(Action.Tap(Spot(2105, 108), "X"), bidWindow, placeSteady = true))
        val why = TapLock.inspect(Action.Tap(Spot(2105, 108), "X"), bidWindow, placeSteady = false)
        assertTrue(why!!.contains("not steady"), why)
        // Another point at the top of the Bid window (not the X that was found): locked.
        assertNotNull(TapLock.inspect(Action.Tap(Spot(1950, 60), "+"), bidWindow, placeSteady = true))
        // Outside the screen: locked.
        assertNotNull(TapLock.inspect(Action.Tap(Spot(3000, 500), "x"), market, placeSteady = true))
    }

    @Test
    fun `tap lock - swipes, typing and sequences are checked too`() {
        val market = Screen(Place.MARKET)
        assertNull(TapLock.inspect(Action.Swipe(Spot(1356, 1020), Spot(1356, 245), 900, "further"), market, false))
        assertNotNull(TapLock.inspect(Action.Swipe(Spot(1356, 1020), Spot(1356, 100), 900, "too far"), market, false))
        // Nov 12 (emulator run 16): never start in the bottom gesture edge (otherwise "go home") and never above y 200.
        assertNotNull(TapLock.inspect(Action.Swipe(Spot(1356, 1150), Spot(1356, 245), 900, "at the bottom edge"), market, false))
        assertNotNull(TapLock.inspect(Action.Swipe(Spot(1356, 1020), Spot(1356, 180), 900, "too high"), market, false))
        assertNotNull(TapLock.inspect(Action.Swipe(Spot(1356, 120), Spot(1356, 700), 900, "from the top"), market, false))
        assertNotNull(TapLock.inspect(Action.EnterText(Spot(1153, 90), "10", "field"), market, false))
        val sequence = Action.Series(
            listOf(Action.Tap(Spot(800, 285), "C-"), Action.Tap(Spot(2300, 50), "+")), 150, "Filter",
        )
        assertNotNull(TapLock.inspect(sequence, Screen(Place.FILTER), true))
    }

    @Test
    fun `tap lock - converts smaller screenshots to the reference`() {
        // Half resolution (1356 × 610): y 70 → reference 140 (in the bar), y 80 → 160 (below it).
        val small = Screen(Place.MARKET, imageWidth = 1356, imageHeight = 610)
        assertNotNull(TapLock.inspect(Action.Tap(Spot(1000, 70), "x"), small, true))
        assertNull(TapLock.inspect(Action.Tap(Spot(1000, 80), "x"), small, true))
    }

    @Test
    fun `bot - a button wrongly recognized in the top bar is not tapped and shows up in the log`() {
        // The filter button was (wrongly) recognized at the top in the purchase bar.
        val reader = ScreenReader { Screen(Place.MARKET, sg = 500, buttons = mapOf(GameButton.FILTER to Spot(2180, 100))) }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader, logger = { log += it })
        val e = bot.step(start)
        assertTrue(e is Outcome.Wait, "$e")
        assertEquals(1, bot.blockedTaps)
        assertTrue(log.any { it.startsWith("Tap locked: open filter") && it.contains("top") }, log.joinToString("\n"))
    }

    @Test
    fun `regression plus tap - Bid window closes by itself after Confirm, bot does NOT tap the X at the top`() {
        // This is how it was on Nov 11: Confirm → on the next images still the (closing) Bid window → X tapped →
        // the window was already gone, underneath was the "+" next to the Starry Gems.
        val game = GameFake(start)
        game.withConfirm = true
        game.bidWindowAfterConfirmImages = 3
        game.row("C-", 15, 100, 1, 1, 1)
        game.row("C-", 16, 110, 2, 2, 2)
        game.row("C-", 17, 120, 3, 3, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 300) { game.bidPrices.size >= 3 && game.place == Place.MARKET }
        assertEquals(listOf(16, 17, 18), game.bidPrices)
        assertTrue(game.topTapped.isEmpty(), "tapped at the top: ${game.topTapped}")
        assertTrue(game.handledActions.none { it.startsWith("close Bid window") }, game.handledActions.joinToString("\n"))
    }

    @Test
    fun `Bid window really stays open after Confirm - close with X only after the waiting time and when steady`() {
        val game = GameFake(start)
        game.withConfirm = true
        game.bidWindowAfterConfirmImages = 1000 // never closes
        game.row("C-", 15, 100, 1, 1, 1)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        var confirmAt: Instant? = null
        var xAt: Instant? = null
        runSteps(bot, game, 300, perStep = { e ->
            if (e is Outcome.Act && e.botAction.reason.startsWith("Confirm")) confirmAt = game.current
            if (e is Outcome.Act && e.botAction.reason.startsWith("close Bid window")) xAt = game.current
        }) { xAt != null }
        assertNotNull(xAt, "closes in the end after all")
        assertTrue(java.time.Duration.between(confirmAt, xAt).toMillis() >= Pace().windowWaitMs)
    }

    // ---------------- Loading screen ----------------

    @Test
    fun `loading screen after on action - just wait up to 30 seconds, tap nothing`() {
        var n = 0
        val reader = ScreenReader {
            n++
            if (n == 1) Screen(Place.MARKET, sg = 500, buttons = mapOf(GameButton.FILTER to Spot(2180, 231))) else Screen.UNKNOWN
        }
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader, logger = { log += it })
        assertTrue(bot.step(start) is Outcome.Act, "open filter")
        var t = start.plusMillis(500)
        while (t.isBefore(start.plusMillis(29_500))) {
            val e = bot.step(t)
            assertTrue(e is Outcome.Wait, "$t: $e")
            t = t.plusMillis((e as Outcome.Wait).ms)
        }
        // After 30 seconds as before: "uncertain" (save the image), but still tap nothing.
        assertTrue(bot.step(start.plusSeconds(31)) is Outcome.Unsure)
    }

    // ---------------- Scrolling ----------------

    @Test
    fun `swipe distance and alignment - numbers`() {
        assertEquals(905, swipeReach(1038), "clean page: exactly 5 rows")
        assertEquals(853, swipeReach(986), "field test: last row at 986")
        assertEquals(181, swipeReach(100), "at least 1 row")
        assertEquals(905, swipeReach(2000), "at most 5 rows")
        assertNull(alignment(314))
        assertNull(alignment(330))
        assertNull(alignment(null))
        assertEquals(84, alignment(411), "field test 1.13: first row at 411 → bring back the half row above it")
        assertEquals(24 + 181, alignment(471), "swipe too short → one whole row more back")
        assertEquals(141, alignment(354))
    }

    /** Rows that were seen as a whole page (on the image on which the bot swipes on or stops). */
    private fun collectPages(game: GameFake, bot: AuctionBot, steps: Int): Pair<Set<List<Int?>>, List<Action.Swipe>> {
        val seen = HashSet<List<Int?>>()
        val swipes = ArrayList<Action.Swipe>()
        runSteps(bot, game, steps, perStep = { e ->
            if (e is Outcome.Act && (e.botAction.reason.startsWith("further down") || e.botAction.reason.contains("round over"))) {
                game.lastImage!!.rows.forEach { seen += it.stats }
            }
            if (e is Outcome.Act && e.botAction is Action.Swipe) swipes += e.botAction as Action.Swipe
        }) { it is Outcome.Act && it.botAction.reason.contains("round over") }
        return seen to swipes
    }

    private fun longList(game: GameFake, n: Int) {
        // I am in front everywhere (clock) – nothing to bid, the bot only swipes through the list.
        for (i in 1..n) game.row("C-", 10 + i % 10, 100L + i, i, i, i, sign = Sign.CLOCK)
    }

    @Test
    fun `scrolling - exactly 5 rows per swipe, no copy skipped`() {
        val game = GameFake(start)
        game.pixelExact = true
        // Nov 12: as on the reference phone – the list moves 1.14 times as far as the finger drags.
        game.swipeFactor = 1.14
        longList(game, 17)
        val log = ArrayList<String>()
        // Nov 11 (field test 1.20): the app already knows the ratio "moved / dragged" from the last run.
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it }, swipeRatioStart = 1.14)
        val (seen, swipes) = collectPages(game, bot, 400)
        assertEquals((1..17).map { listOf(it, it, it) }.toSet(), seen, "all 17 copies fully seen")
        val proceed = swipes.filter { it.reason == "further down" }
        // Nov 12 (field test 1.33): the big swipe leaves the last copy seen at the top (measure exactly) –
        // (905 − 221) / 1.14 ≈ 600 pixels of finger –, then a short swipe pushes the rest (5 new copies).
        val finger = proceed.first().from.y - proceed.first().toPoint.y
        assertTrue(finger in 595..605, "(905 − 221) / 1.14 = about 600 pixels of finger ($finger)")
        // Nov 12 (emulator run 16): no swipe starts in the bottom gesture edge, none reaches above y 200.
        assertTrue(swipes.all { maxOf(it.from.y, it.toPoint.y) <= 1020 && minOf(it.from.y, it.toPoint.y) >= 200 }, swipes.toString())
        assertTrue(proceed.all { it.holdMs > 0 }, "hold still at the end (no momentum)")
        // Nov 12 (review): the app's start value is first checked with a short measuring swipe – after that the
        // rest is pushed once. Nov 12 (field test 1.33): every page at most ONE short push, never look back.
        assertEquals("further down (measure first)", swipes.first { it.reason.startsWith("further down") }.reason)
        val secondIndex = swipes.indexOf(proceed.first())
        assertEquals(1, swipes.take(secondIndex).count { it.reason.startsWith("align the list") }, "first page: push the rest once")
        assertTrue(swipes.none { it.reason.startsWith("push the list back") }, "clean list: never look back")
        assertTrue(log.count { it.startsWith("Swiped: 5 new copies") } >= 2, log.joinToString("\n"))
    }

    @Test
    fun `scrolling - list keeps sliding with momentum - wait first, then align, nothing skipped`() {
        val game = GameFake(start)
        game.pixelExact = true
        game.swipeFactor = 1.1
        game.slideAfterImages = 1
        longList(game, 17)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        val (seen, swipes) = collectPages(game, bot, 600)
        assertEquals((1..17).map { listOf(it, it, it) }.toSet(), seen, "all 17 copies fully seen")
        assertTrue(swipes.any { it.reason.startsWith("align the list") }, "pushed on")
        // Nov 11 (field test 1.20: "scrolls clearly too far"): the bot notices that the list moves further than
        // dragged (1.1 times plus 40 pixels of momentum), and then drags the finger less: (905 − 221 − 40) / 1.1 ≈ 585
        // (Nov 12: the last copy seen stays at the top).
        val proceed = swipes.filter { it.reason == "further down" }
        assertTrue(proceed.isNotEmpty() && proceed.last().let { it.from.y - it.toPoint.y } in 540..620, proceed.map { it.from.y - it.toPoint.y }.toString())
        assertTrue(bot.swipeRatio in 1.1..1.25, "ratio ${bot.swipeRatio}")
    }

    @Test
    fun `scrolling - game swallows the start of the swipe - nothing skipped`() {
        val game = GameFake(start)
        game.pixelExact = true
        game.swipeDeadZone = 40
        longList(game, 17)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        val (seen, _) = collectPages(game, bot, 600)
        assertEquals((1..17).map { listOf(it, it, it) }.toSet(), seen)
    }

    @Test
    fun `scrolling - never tap a row while bidding as long as the list is quietFor sliding`() {
        val game = GameFake(start)
        game.pixelExact = true
        game.withConfirm = false
        game.slideAfterImages = 2
        game.slipPx = 20
        for (i in 1..12) game.row("C-", 10 + i % 8, 100L + i * 5, i, i, i)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 1500) { game.bidPrices.size >= 12 }
        assertTrue(game.tappedWhileSliding.isEmpty(), "tapped while sliding: ${game.tappedWhileSliding}")
        assertEquals(12, game.bidPrices.size, "bid on all 12 copies (none skipped)")
        assertTrue(game.topTapped.isEmpty())
    }
}
