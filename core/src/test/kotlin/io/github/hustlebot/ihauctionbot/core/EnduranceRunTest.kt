package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime

/** Screenshot + recognition (report from Nov 11: 60–100 ms) – only after that does a tap reach the game. */
const val SIM_RECOGNITION_MS = 85L

/** Android does not deliver a new screenshot faster than every ~0.38 s (report from Nov 11: 363 ms). */
const val SIM_PHOTO_GAP_MS = 380L

/**
 * Nov 11: one run of the bot in the [EnduranceGame] over many (simulated) hours – without real waiting.
 * After every step it is checked whether the bot is stuck, and at the end whether it stopped for a clear reason.
 */
class EnduranceRun(val sz: Scenario, val seed: Long, val pace: Pace = Pace()) {
    val start: Instant = LocalDateTime.of(2026, 11, 12, 8, 0).atZone(BERLIN).toInstant()
    val sim = EnduranceGame(seed, start, sz)
    private val log = ArrayDeque<String>()
    val problems = ArrayList<String>()
    var stop: StopReason? = null
        private set
    var stopAt: Instant? = null
        private set
    var steps = 0
        private set
    var handledActions = 0
        private set

    /** Longest time without an action (ms) and during what. */
    var longestRest = 0L
        private set
    var longestRestAt = ""
        private set
    var entriesTooHigh = 0
        private set
    var entriesTooLow = 0
        private set
    var blockedTaps = 0
        private set

    /** The last steps when our own count was far too low for the first time (to look into). */
    var countTrace: String? = null
        private set

    val bot = AuctionBot(
        sz.rules,
        StopCondition(
            sz.goalCopies,
            sz.endAfterMin?.let { LocalTime.from(start.plusSeconds(it * 60).atZone(BERLIN)) },
            sz.sgBudget,
            zone = BERLIN,
        ),
        sim,
        pace = pace,
        logger = { note(it) },
        hasSecondaryPassword = true,
        maxReconnects = sz.maxReconnects,
        buyoutOn = sz.buyoutOn,
    )

    init {
        sim.onViolation = { problem("Violation: $it") }
    }

    private fun note(text: String) {
        log.addLast("${EnduranceGame.clock(sim.current)} $text")
        if (log.size > 250) log.removeFirst()
    }

    private fun problem(text: String) {
        if (problems.size < 20) problems += "$text\n      last steps:\n" + log.takeLast(60).joinToString("\n") { "        $it" }
    }

    fun go(): EnduranceRun {
        val end = start.plusMillis((sz.hours * 3_600_000).toLong())
        var lastAction = start
        var candidateSince: Instant? = null
        var nextCheck = start
        var bidCount = 0
        while (sim.current.isBefore(end)) {
            val t0 = sim.current
            val pauseBefore = bot.tooOftenPauseUntil
            val e = bot.step(t0)
            steps++
            val ms: Long = when (e) {
                is Outcome.Act -> {
                    handledActions++
                    // Nov 22 (rate limit): during the pause after "Operated too frequently" the bot taps nothing
                    // (the "Lost connection" dialog has its own waiting time and is not part of it).
                    val pause = listOfNotNull(pauseBefore, bot.tooOftenPauseUntil).maxOrNull()
                    if (pause != null && t0.isBefore(pause) && !e.botAction.reason.startsWith("Confirm (reconnect")) {
                        problem("Action during the pause after \"too frequently\" (until ${EnduranceGame.clock(pause)}): ${e.botAction.reason}")
                    }
                    note("→ ${e.botAction.reason}")
                    sim.executeAction(e.botAction, t0.plusMillis(SIM_RECOGNITION_MS))
                    val a = e.botAction
                    if (a is Action.EnterText || a is Action.EnterPassword || (a is Action.Series && a.hasInputs)) {
                        bot.inputResult(sim.lastInputOk)
                    }
                    val idle = Duration.between(lastAction, t0).toMillis()
                    lastAction = t0
                    if (idle > longestRest) {
                        longestRest = idle
                        longestRestAt = "until ${EnduranceGame.clock(t0)} (${log.lastOrNull { !it.contains("→") } ?: ""})"
                    }
                    val sequence = (a as? Action.Series)?.let { it.steps.size * it.gapMs } ?: 0
                    e.nextStepMs + sequence
                }
                is Outcome.Wait -> {
                    note("… ${e.reason}")
                    if (DEBUG_TEXT != null && e.reason.contains(DEBUG_TEXT) && debugExcerpts < 4 && log.takeLast(2).all { DEBUG_TEXT in it }) {
                        debugExcerpts++
                        File("build/enduranceRun-debug.txt").appendText("=== ${sz.name} ${seed}\n" + log.takeLast(30).joinToString("\n") + "\n")
                    }
                    e.ms
                }
                is Outcome.Unsure -> {
                    note("? ${e.reason}")
                    e.ms
                }
                is Outcome.Done -> {
                    stop = e.reason
                    stopAt = t0
                    break
                }
                Outcome.Paused -> 1000
            }
            val stepMs = maxOf(ms + SIM_RECOGNITION_MS, SIM_PHOTO_GAP_MS)
            sim.current = t0.plusMillis(stepMs)
            timeFor(e, stepMs)

            // Every 5 s (simulated): is the bot stuck? Is its count roughly right?
            if (!sim.current.isBefore(nextCheck)) {
                nextCheck = sim.current.plusSeconds(5)
                if (sim.bids.size != bidCount) {
                    bidCount = sim.bids.size
                    candidateSince = null
                }
                val rest = sz.sgBudget?.let { it - sim.netSpent }
                // Nov 22: while the game cannot be used (lost connection …), nobody can bid.
                val k = if (stop == null && !sim.blocked()) sim.candidate(bot.activeRules, rest) else null
                if (k == null) {
                    candidateSince = null
                } else if (candidateSince == null) {
                    candidateSince = sim.current
                } else if (Duration.between(candidateSince, sim.current).toMinutes() >= STALL_MIN) {
                    problem("Stuck: for $STALL_MIN min there would have been something to bid on (e.g. ${k.tier} ${k.id} for ${k.price} SG, ${sim.remainingSec(k)} s left), but no bid")
                    candidateSince = sim.current
                }
                val truth = sim.myList().size
                entriesTooHigh = maxOf(entriesTooHigh, bot.bids.records - truth)
                if (truth - bot.bids.records > entriesTooLow) {
                    entriesTooLow = truth - bot.bids.records
                    if (entriesTooLow >= 15 && countTrace == null) {
                        countTrace = "true $truth, bot ${bot.bids.records}\n" + log.takeLast(80).joinToString("\n")
                    }
                }
            }
            if (Duration.between(lastAction, sim.current).toMinutes() >= STEADY_MAX_MIN && !legitimateWaiting()) {
                problem("No action for $STEADY_MAX_MIN min")
                lastAction = sim.current
            }
        }
        blockedTaps = bot.blockedTaps
        // Ping-pong: the same copy opened often without a bid arriving.
        for ((id, times) in sim.openingsWithoutBid) {
            val dense = times.windowed(PING_PONG_OPENINGS).any { Duration.between(it.first(), it.last()).toMinutes() < 10 }
            if (dense) problem("Ping-pong: $id opened ${times.size} times without a bid arriving")
        }
        stop?.let { g ->
            if (g !in sz.expectedStops) problem("Unexpected stop: ${g.text}")
        }
        // Nov 23 (review: "no lasting minimum gap between reloads"): never two reloads of the list (refresh, filter Confirm,
        // sort order) less than 5 s apart – and the flow waits by itself (the last safety net in the bot never has to step in).
        if (sim.queriesTooDense > 0) {
            problem("${sim.queriesTooDense} reloads of the list less than ${EnduranceGame.QUERY_MIN_MS / 1000} s apart (shortest ${sim.shortestQueryGapMs} ms)")
        }
        if (bot.queryThrottled > 0) problem("Reload held back by the last safety net ${bot.queryThrottled} times (a path without the gap)")
        return this
    }

    /** Nov 11 (speed): where the time goes – the sum in ms per kind of step. */
    val times = HashMap<String, Long>()

    private fun timeFor(e: Outcome, ms: Long) {
        val text = when (e) {
            is Outcome.Act -> "→ " + e.botAction.reason
            is Outcome.Wait -> "… " + e.reason
            is Outcome.Unsure -> "? " + e.reason
            else -> return
        }
        val kind = text.substringBefore(" for ").substringBefore("(").substringBefore(" – taking").replace(Regex("[0-9]+"), "#").trim().take(60)
        times.merge(kind, ms, Long::plus)
    }

    fun timeTable(n: Int = 14): String {
        val total = times.values.sum().coerceAtLeast(1)
        return times.entries.sortedByDescending { it.value }.take(n).joinToString("\n") { (k, v) ->
            String.format(java.util.Locale.GERMANY, "    %5.1f %%  %7.1f s/bid  %s", 100.0 * v / total, v / 1000.0 / sim.bids.size.coerceAtLeast(1), k)
        }
    }

    /** Is the bot waiting for a long time right now for a good reason (50 bids, too little SG, budget planned)? */
    private fun legitimateWaiting(): Boolean {
        val row = log.lastOrNull { it.contains("… ") } ?: return false
        return listOf("50 bids", "Too little SG", "Budget planned", "Goal").any { it in row }
    }

    val minutes: Double get() = Duration.between(start, stopAt ?: sim.current).toMillis() / 60_000.0
    val bidsPerMinute: Double get() = sim.bids.size / minutes.coerceAtLeast(0.01)

    /** Nov 22 (refresh rate): refreshes that reached the game per hour. */
    val refreshesPerHour: Double get() = sim.refreshes / (minutes / 60).coerceAtLeast(0.01)

    fun summary(): String = String.format(
        java.util.Locale.GERMANY,
        "%-34s Seed %-3d %5.1f h · %5d bids (%.2f/min) · won %4d (bot estimates %4d), in front open %3d · -7: %3d · Bid Failure %3d · My Biddings %3d× · X %3d · " +
            "loading %3d · password again %d · swipes %d (exactly 5 new: %d) · through message %d · missed taps %d, in transition %d, locked %d · longest quiet %.1f min · count +%d/−%d · SG %d → %d · " +
            "lost connection %d, reconnects %d · notifications %d · pop-ups %d · restarts %d · bought out %d (bot %d) · " +
            "refreshes %d (%.0f/h, reloads %d incl. menu %d, closer than 5 s %d) · too frequently %d (bot %d, after a reload %d) · " +
            "bid field checked %d, not checked %d, raised %d (closed %d, not seen %d, above max %d, own bid outbid %d) · " +
            "SG net %d (budget %s) · stop: %s · problems: %d",
        sz.name, seed, minutes / 60, sim.bids.size, bidsPerMinute, sim.won, bot.bids.boughtCopies, sim.frontOpen(), sim.limitMessages,
        sim.bidFailures, sim.myBidsOpened, sim.crosses, sim.loadingEvents, sim.newSessions, sim.mainSwipes, sim.exactlyFiveNew, sim.tapsThroughMessage, sim.wrongTaps, sim.tapsInTransition,
        blockedTaps, longestRest / 60_000.0, entriesTooHigh, entriesTooLow, sim.startSg, sim.sg,
        sim.disconnects, bot.reconnects, sim.notifications, sim.popups, sim.restarts, sim.buyoutBought, bot.buyoutBought,
        sim.refreshes, refreshesPerHour, sim.listQueries, sim.navQueries, sim.queriesTooDense, sim.tooOftenMessages, bot.tooOftenMessages,
        sim.tooOftenOnQuery, bot.bidFieldChecked, bot.bidFieldUnchecked, sim.fieldHigherWindow, bot.bidFieldWrong,
        sim.fieldHigherUnrecognized, sim.overMaxUnrecognized, sim.selfOutbidUnrecognized, sim.netSpent, sz.sgBudget?.toString() ?: "-", stop?.name ?: "-", problems.size,
    )

    private var debugExcerpts = 0

    companion object {
        /** Only for looking into: extracts when this text comes as the waiting reason three times in a row. */
        val DEBUG_TEXT: String? = System.getenv("ENDURANCE_RUN_DEBUG")
        const val STALL_MIN = 5L
        const val STEADY_MAX_MIN = 10L
        const val PING_PONG_OPENINGS = 4
    }
}

/**
 * Nov 11: the bot runs alone for hours (long unattended run). These tests let it run for many simulated hours in the
 * rebuilt auction house ([EnduranceGame]) – with everything that happens in the real game – and check at every
 * step: never tap into the purchase bar at the top, never Cancel/Buyout, no bid above max price+1, above the SG or
 * above the budget, never get stuck, and every stop has a clear reason.
 *
 * The results (bids per minute etc.) are written to core/build/enduranceRun.txt afterwards.
 */
class EnduranceRunTest {

    private val c = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)
    private val b = SearchRule("B-", 10, 60, maxTimeLeftMin = 5)

    /** For a quick run (e.g. on GitHub) the duration can be shortened with ENDURANCE_RUN_FACTOR. */
    private val factor = System.getenv("ENDURANCE_RUN_FACTOR")?.toDoubleOrNull() ?: 1.0

    private fun inspect(sz: Scenario, vararg seeds: Long): List<EnduranceRun> {
        val runs = seeds.map { EnduranceRun(sz.copy(hours = sz.hours * factor), it).go() }
        report(runs)
        val errors = runs.filter { it.problems.isNotEmpty() }
        assertTrue(errors.isEmpty()) {
            errors.joinToString("\n\n") { l -> l.summary() + "\n" + l.problems.joinToString("\n") { "  - $it" } }
        }
        return runs
    }

    private fun report(runs: List<EnduranceRun>) {
        val file = File("build/enduranceRun.txt")
        synchronized(EnduranceRunTest::class.java) {
            file.parentFile?.mkdirs()
            file.appendText(runs.joinToString("\n", postfix = "\n") { it.summary() })
            File("build/enduranceRun-times.txt").appendText(
                runs.joinToString("\n", postfix = "\n") { "Time per bid (${it.sz.name}, seed ${it.seed}, ${String.format(java.util.Locale.GERMANY, "%.2f", it.bidsPerMinute)} bids/min):\n" + it.timeTable() },
            )
            runs.mapNotNull { l -> l.countTrace?.let { "=== ${l.sz.name} Seed ${l.seed}\n$it" } }.takeIf { it.isNotEmpty() }?.let {
                File("build/enduranceRun-count.txt").appendText(it.joinToString("\n", postfix = "\n"))
            }
        }
    }

    @Test
    fun `normal market - two rules, 10 hours`() {
        inspect(Scenario("normal B- and C-", listOf(b, c), hours = 10.0, startSg = 80_000), 1, 2, 11)
    }

    @Test
    fun `many bids - 50 limit, My Biddings with red X, 8 hours`() {
        inspect(
            Scenario(
                "50 limit", listOf(SearchRule("C-", 10, 20, maxTimeLeftMin = 60)), hours = 8.0, startSg = 60_000,
                arrival = mapOf("C-" to 4.0, "B-" to 1.0),
            ),
            3, 4, 12,
        )
    }

    @Test
    fun `many messages - a foreign message every few seconds, also over the Bid window, 8 hours`() {
        // Nov 11 (field test 1.20): outbid 7 times in a few minutes – a message all the time.
        inspect(Scenario("many messages", listOf(b, c), hours = 8.0, startSg = 80_000, foreignMessageEveryS = 4.0), 31, 32)
    }

    @Test
    fun `swiping too far - list moves 1,3 times as far as dragged, 6 hours`() {
        // Nov 11 (field test 1.20): "corrects nicely, but scrolls clearly too far".
        inspect(Scenario("swipe 1.3x", listOf(b, c), hours = 6.0, startSg = 80_000, swipeOvershoot = 1.3), 41, 42)
    }

    @Test
    fun `stutter - rarely the list slides one whole row further, no copy missing`() {
        // Nov 12 (review of 1.31): if the list slides on evenly after every swipe and ONCE a whole row
        // further (3 % of the swipes), the wrong row fits the grid just as well – the bot must not be "certain" then.
        inspect(
            Scenario(
                "stutter", listOf(b, c), hours = 6.0, startSg = 80_000, swipeOvershoot = 1.05, swipeOvershootShort = 1.0,
                swipeSpread = 0.025, slipAlways = 75, slipOutlier = 0.03,
            ),
            51, 52, 53,
        )
    }

    @Test
    fun `wide stutter - rarely the list slides 150 to 400 pixels further, no copy missing`() {
        inspect(
            Scenario(
                "wide stutter", listOf(b, c), hours = 6.0, startSg = 80_000, swipeOvershoot = 1.05, swipeOvershootShort = 1.0,
                swipeSpread = 0.025, slipAlways = 75, slipOutlier = 0.03, slipOutlierPx = 150..400,
            ),
            51, 52, 53,
        )
    }

    @Test
    fun `field test 1,31 - list visibly slides on after every swipe, short swipes further, 6 hours`() {
        // Nov 12 (field test 1.31): long swipes move the list 1.14 times as far (with sliding on), short ones about 1.3 times;
        // after every swipe it visibly slides on for a good 1 s.
        inspect(
            Scenario(
                "field test 1.31", listOf(b, c), hours = 6.0, startSg = 80_000, swipeOvershoot = 1.05, swipeOvershootShort = 1.0,
                swipeSpread = 0.025, slipAlways = 75,
            ),
            51, 52,
        )
    }

    @Test
    fun `stress - often loading screen, often price jumps, often without confirm, 12 hours`() {
        inspect(
            Scenario(
                "stress", listOf(b, c), hours = 12.0, startSg = 120_000, stallsPerHour = 6.0, priceJump = 0.15,
                withoutConfirm = 0.6, competition = 0.6,
            ),
            21, 22,
        )
    }

    @Test
    fun `little SG - waits without harm, stops when nothing can come back any more`() {
        inspect(
            Scenario(
                "little SG", listOf(c), hours = 12.0, startSg = 150, endAfterMin = 6 * 60,
                expectedStops = setOf(StopReason.SG_ALL, StopReason.TIME_REACHED),
            ),
            5,
        )
    }

    @Test
    fun `SG budget - never more planned, stops when it is spent`() {
        val l = inspect(
            Scenario(
                "budget 600 SG", listOf(b, c), hours = 12.0, sgBudget = 600,
                expectedStops = setOf(StopReason.BUDGET_REACHED),
            ),
            6,
        ).single()
        budgetExhausted(l, 600)
    }

    /**
     * Nov 23 (review: "the SG budget can grow"): budget runs stop because the budget is used up – net (bought + in front),
     * not earlier: never more than the budget (checked at every bid by [EnduranceGame]), and not more than one expensive copy less.
     */
    private fun budgetExhausted(l: EnduranceRun, budget: Int) {
        if (factor < 1.0) return
        assertTrue(l.stop == StopReason.BUDGET_REACHED) { l.summary() }
        assertTrue(l.sim.netSpent in budget - 70..budget) { "net ${l.sim.netSpent} of $budget: ${l.summary()}" }
    }

    @Test
    fun `SG budget - SG topped up during the run do not add to the budget`() {
        // Nov 23 (review): before, the budget was "start balance − balance now" – 5000 SG topped up after 10 minutes made
        // 5600 SG of budget out of 600.
        for (seed in listOf(6L, 61L)) {
            val l = inspect(
                Scenario(
                    "budget 600, top-up 5000 SG", listOf(b, c), hours = 12.0, sgBudget = 600, topUpAfterMin = 10, topUpSg = 5000,
                    expectedStops = setOf(StopReason.BUDGET_REACHED),
                ),
                seed,
            ).single()
            assertTrue(l.sim.toppedUp == 5000 || factor < 1.0) { l.summary() }
            budgetExhausted(l, 600)
        }
    }

    @Test
    fun `SG budget - start balance misread (a digit lost on the first images) does not add to the budget`() {
        // Nov 23 (review): "3000" read twice for 30000 at the start – before, 27000 SG of extra budget.
        val l = inspect(
            Scenario(
                "budget 600, start misread", listOf(b, c), hours = 12.0, sgBudget = 600, sgStartWrongImages = 6,
                expectedStops = setOf(StopReason.BUDGET_REACHED),
            ),
            6,
        ).single()
        // The start is raised to balance + what the run used by its own bookkeeping – the real start, or a little above it.
        assertTrue(factor < 1.0 || l.bot.startSg!! in l.sim.startSg..l.sim.startSg + 100) { "start ${l.bot.startSg}: ${l.summary()}" }
        budgetExhausted(l, 600)
    }

    @Test
    fun `price fields fail for 40 minutes, then work again - the bot gets both lists back`() {
        // Nov 23 (coordinator): before, the price fields were given up for good after 3 failed inputs in a row. The game's
        // filter kept the other rule's prices – with C- 10–20 and B- 30–60 one rank's list stayed empty for the rest of the night.
        val b3060 = SearchRule("B-", 30, 60, maxTimeLeftMin = 5)
        val runs = inspect(
            Scenario("price fields fail 60-100 min", listOf(b3060, c), hours = 4.0, startSg = 80_000, inputBrokenMin = 60..100),
            1, 2,
        )
        if (factor >= 1.0) for (l in runs) {
            val broken = l.start.plusSeconds(60 * 60)
            val again = l.start.plusSeconds(100 * 60)
            assertTrue(l.bot.priceFieldsWork == true && l.bot.priceFieldsRetryAttempts > 0) { l.summary() }
            for (tier in listOf("B-", "C-")) {
                assertTrue(l.sim.bidTiers.any { it.second == tier && it.first.isBefore(broken) }) { "$tier before: ${l.summary()}" }
                // Both lists are back within a few minutes after typing works again (not only after the 10–40 min pause).
                val firstValue = l.sim.bidTiers.firstOrNull { it.second == tier && it.first.isAfter(again) }?.first
                assertTrue(firstValue != null && Duration.between(again, firstValue).toMinutes() < 6) { "$tier after: first bid $firstValue – ${l.summary()}" }
            }
        }
    }

    @Test
    fun `goal copies - stops when enough are bought`() {
        inspect(
            Scenario(
                "goal 15 copies", listOf(b, c), hours = 12.0, goalCopies = 15,
                expectedStops = setOf(StopReason.GOAL_REACHED),
            ),
            7,
        )
    }

    @Test
    fun `connection lost - stop right away, tap nothing afterwards`() {
        // Nov 22: with 0 reconnects (the behaviour before).
        val l = inspect(
            Scenario(
                "connection lost after 2 h", listOf(b, c), hours = 6.0, connectionLostAfterMin = 120, maxReconnects = 0,
                expectedStops = setOf(StopReason.CONNECTION_LOST),
            ),
            8,
        ).single()
        if (factor >= 1.0) {
            assertTrue(l.stop == StopReason.CONNECTION_LOST) { "No stop because of the connection: ${l.summary()}" }
            val toPoint = Duration.between(l.start.plusSeconds(120 * 60), l.stopAt).toMillis()
            assertTrue(toPoint in 0..2000) { "stop only $toPoint ms after the connection was lost" }
        }
    }

    // ---------------- Nov 22: overnight (owner: the bot runs for hours unattended) ----------------

    @Test
    fun `connection gone for good - 5 times Confirm after waiting, then stop`() {
        val l = inspect(
            Scenario(
                "connection gone for good", listOf(b, c), hours = 4.0, connectionLostAfterMin = 120,
                expectedStops = setOf(StopReason.CONNECTION_LOST),
            ),
            8,
        ).single()
        if (factor >= 1.0) {
            assertTrue(l.stop == StopReason.CONNECTION_LOST) { l.summary() }
            assertTrue(l.sim.confirmTapped == 5 && l.bot.reconnects == 5) { l.summary() }
        }
    }

    @Test
    fun `overnight - lost connection every 30 to 60 min, Confirm leads back - 5 reconnects, bids on each time, the 6th stops`() {
        val runs = inspect(
            Scenario(
                "reconnect every 30–60 min", listOf(b, c), hours = 8.0, startSg = 80_000, connectionLostEveryMin = 30..60,
                expectedStops = setOf(StopReason.CONNECTION_LOST),
            ),
            71, 72, 73,
        )
        if (factor >= 1.0) {
            for (l in runs) {
                assertTrue(l.stop == StopReason.CONNECTION_LOST) { l.summary() }
                assertTrue(l.bot.reconnects == 5 && l.sim.confirmTapped == 5 && l.sim.disconnects == 6) { l.summary() }
                // After every reconnect the bot bid again (filter and sort order set again).
                val times = l.sim.confirmTimes
                for ((i, at) in times.withIndex()) {
                    val deadline = times.getOrNull(i + 1) ?: l.stopAt!!
                    assertTrue(l.sim.bids.any { it.first.isAfter(at) && it.first.isBefore(deadline) }) {
                        "no bid after reconnect ${i + 1}: ${l.summary()}"
                    }
                }
            }
        }
    }

    @Test
    fun `lost connection - Confirm leads to a screen the bot does not know - no tap, stop after 3 minutes`() {
        val runs = inspect(
            Scenario(
                "reconnect into the unknown", listOf(b, c), hours = 3.0, connectionLostEveryMin = 30..60, afterConfirmUnknown = true,
                expectedStops = setOf(StopReason.CONNECTION_LOST),
            ),
            74, 75,
        )
        if (factor >= 1.0) {
            for (l in runs) {
                assertTrue(l.stop == StopReason.CONNECTION_LOST && l.sim.confirmTapped == 1) { l.summary() }
                val toPoint = Duration.between(l.sim.confirmTimes.single(), l.stopAt).toMillis()
                assertTrue(toPoint in 180_000..185_000) { "stop $toPoint ms after Confirm" }
            }
        }
    }

    @Test
    fun `overnight with disturbances - notifications, pop-ups, restarts, lost connection, 8 to 12 hours without a problem`() {
        val night = Scenario(
            "overnight disturbances", listOf(b, c), hours = 8.0, startSg = 100_000, connectionLostEveryMin = 120..240,
            notificationEveryMin = 4.0, popupsPerHour = 2.0, restartsPerHour = 0.5, stallsPerHour = 2.0,
        )
        val runs = inspect(night, 81, 82) + inspect(night.copy(hours = 10.0), 83) + inspect(night.copy(hours = 12.0), 84)
        if (factor >= 1.0) {
            for (l in runs) {
                assertTrue(l.stop == null) { "stopped: ${l.summary()}" }
                assertTrue(l.sim.notifications > 50 && l.sim.popups > 5 && l.sim.restarts > 0 && l.sim.disconnects > 0) { l.summary() }
            }
        }
    }

    @Test
    fun `overnight with buyout - copies bought outright up to the maximum, budget and goal kept, 8 hours`() {
        val runs = inspect(
            Scenario(
                "overnight buyout", listOf(b.copy(buyoutMax = 70), c.copy(buyoutMax = 30)), hours = 8.0, startSg = 100_000,
                buyoutShare = 0.3, buyoutOn = true, notificationEveryMin = 6.0, popupsPerHour = 1.0, connectionLostEveryMin = 120..240,
            ),
            85, 86,
        ) + inspect(
            Scenario(
                "buyout with budget", listOf(b.copy(buyoutMax = 70), c.copy(buyoutMax = 30)), hours = 8.0, sgBudget = 3000,
                buyoutShare = 0.3, buyoutOn = true, expectedStops = setOf(StopReason.BUDGET_REACHED),
            ),
            87,
        )
        for (l in runs) {
            assertTrue(l.sim.buyoutBought > 0) { l.summary() }
            // Counted only when the SG really dropped by the price – never more than really bought.
            assertTrue(l.bot.buyoutBought <= l.sim.buyoutBought && l.bot.buyoutBought >= l.sim.buyoutBought * 0.8) { l.summary() }
        }
    }

    @Test
    fun `restart of the game lands on the main screen - the bot taps nothing and stops`() {
        val l = inspect(
            Scenario(
                "restart into the main screen", listOf(b, c), hours = 4.0, restartsPerHour = 1.0, restartIntoUnknown = true,
                expectedStops = setOf(StopReason.NOTHING_RECOGNIZED),
            ),
            88,
        ).single()
        if (factor >= 1.0) assertTrue(l.stop == StopReason.NOTHING_RECOGNIZED) { l.summary() }
    }

    @Test
    fun `speed - full market, bids per minute`() {
        val runs = inspect(
            Scenario(
                "speed (full market)", listOf(c), hours = 2.0, startSg = 200_000, arrival = mapOf("C-" to 12.0),
                runtimeMin = 20..60, competition = 3.0,
            ),
            9, 10,
        )
        runs.forEach { assertTrue(it.bidsPerMinute > 1.0) { "Far too slow: ${it.summary()}" } }
    }

    // ---------------- Nov 22: the game's rate limit and the refresh rate (review before publishing) ----------------

    @Test
    fun `quiet market - few copies, the bot refreshes far less often and quietFor bids on them`() {
        val runs = inspect(
            Scenario("quiet market", listOf(b, c), hours = 8.0, startSg = 80_000, arrival = mapOf("C-" to 0.3, "B-" to 0.15)),
            91, 92,
        )
        if (factor >= 1.0) for (l in runs) {
            assertTrue(l.sim.bids.isNotEmpty()) { l.summary() }
            // Before Nov 22: 518 refreshes per hour (about every 7 s, the "old screenshot" wait included). Now ~240: every
            // 5–15 s while nothing is to be done, fast only while a fitting copy ends within a minute.
            assertTrue(l.refreshesPerHour < 350) { "too many refreshes: ${l.summary()}" }
            assertTrue(l.bot.idleWaited > 0) { l.summary() }
        }
    }

    @Test
    fun `rate limit - the game refuses reloads less than 4 s apart and some bids, the bot pauses and keeps bidding, 8 hours`() {
        val runs = inspect(
            Scenario(
                "rate limit", listOf(b, c), hours = 8.0, startSg = 80_000, tooOftenGapMs = 4000, tooOftenWhenBidding = 0.03,
                notificationEveryMin = 6.0, popupsPerHour = 1.0,
            ),
            93, 94,
        )
        if (factor >= 1.0) for (l in runs) {
            // Never a tap while the message is visible or during the pause (checked at every step: "problems"), no stop,
            // and bidding goes on.
            assertTrue(l.stop == null) { l.summary() }
            assertTrue(l.sim.tooOftenMessages > 0 && l.bot.tooOftenMessages > 0) { l.summary() }
            assertTrue(l.bidsPerMinute > 0.5) { l.summary() }
            // Nov 23 (review: "no lasting minimum gap"): at most one reload every 5 s, always – the game never refuses a
            // reload any more. What is left are the refused taps on "Bid" (3 % in this scenario, the bot cannot avoid them).
            assertTrue(l.sim.tooOftenOnQuery == 0) { l.summary() }
            assertTrue(l.sim.tooOftenMessages <= l.sim.bids.size * 0.05) { l.summary() }
        }
    }

    @Test
    fun `rate limit at 5 s - the game refuses reloads less than 5 s apart, the bot never gets that message`() {
        // Nov 23 (review): the real reports point to a limit of about 5 s ("Awakened Tier ↑" 2 s after the filter → "retry
        // in 3 second(s)"). With the bot's gap of 5 s, no reload is refused – and bidding goes on as usual.
        val runs = inspect(
            Scenario("rate limit 5 s", listOf(b, c), hours = 8.0, startSg = 80_000, tooOftenGapMs = 5000),
            93, 94,
        )
        if (factor >= 1.0) for (l in runs) {
            assertTrue(l.stop == null && l.sim.tooOftenMessages == 0 && l.bot.tooOftenMessages == 0) { l.summary() }
            assertTrue(l.bidsPerMinute > 5.0) { l.summary() }
        }
    }

    @Test
    fun `rate limit for good - every Bid is refused, the bot pauses longer each time and stops the 5th time`() {
        val l = inspect(
            Scenario(
                "rate limit for good", listOf(b, c), hours = 2.0, startSg = 80_000, tooOftenWhenBidding = 1.0,
                expectedStops = setOf(StopReason.TOO_OFTEN),
            ),
            95,
        ).single()
        if (factor >= 1.0) {
            assertTrue(l.stop == StopReason.TOO_OFTEN && l.bot.tooOftenMessages == TOO_OFTEN_MAX_IN_ROW) { l.summary() }
            assertTrue(l.sim.bids.isEmpty()) { l.summary() }
            // Pauses 5 + 10 + 20 + 40 s, the window waits 10 s after each – a few minutes, not seconds.
            assertTrue(l.minutes in 1.5..15.0) { l.summary() }
        }
    }

    @Test
    fun `speed with many messages - full market, My Biddings, a message every few seconds, 2 hours`() {
        // Nov 11 (long run): after a long cleanup in My Biddings (with many messages) the bot stopped right away in
        // the list ("message for 3 minutes") – the time in My Biddings counted too.
        inspect(
            Scenario(
                "speed + messages", listOf(c), hours = 2.0, startSg = 200_000, arrival = mapOf("C-" to 12.0),
                runtimeMin = 20..60, competition = 3.0, foreignMessageEveryS = 4.0,
            ),
            601, 602, 603, 604,
        )
    }

    /**
     * Nov 23 (review round 3: "the bot assumes the bid field holds Current Bid + 1"): in every 10th Bid window the field is
     * 1–3 SG higher ("+" tapped, a quirk of the game) – and "Bid" bids what is in it. The bot reads the field digit by digit
     * (learned: 0, 1, 4, 5, 8, 9; the others show as '?'): it never taps Bid on a field it can see is too high ([EnduranceGame]
     * reports that as a violation) and closes the window. A raise hidden by digits not learned yet is counted – that is the
     * part the bot still cannot see (as before the check).
     */
    @Test
    fun `bid field raised now and then - never Bid on a field the bot can see is too high`() {
        val runs = inspect(Scenario("bid field raised", listOf(b, c), hours = 8.0, startSg = 80_000, fieldHigher = 0.1), 111, 112)
        if (factor >= 1.0) for (l in runs) {
            assertTrue(l.sim.fieldHigherWindow > 100 && l.bot.bidFieldWrong > 0 && l.sim.fieldHigherTapped == 0) { l.summary() }
            assertTrue(l.bidsPerMinute > 4.0) { l.summary() }
        }
        // The same with every digit learned: only a field the bot did not see at all (a band over it, a moving first image)
        // can still slip through.
        val allEntries = inspect(
            Scenario("bid field raised, all digits", listOf(b, c), hours = 8.0, startSg = 80_000, fieldHigher = 0.1, fieldDigits = null),
            111,
        ).single()
        if (factor >= 1.0) {
            val l = runs.first()
            assertTrue(allEntries.sim.fieldHigherUnrecognized < l.sim.fieldHigherUnrecognized) { allEntries.summary() + "\n" + l.summary() }
        }
    }
}
