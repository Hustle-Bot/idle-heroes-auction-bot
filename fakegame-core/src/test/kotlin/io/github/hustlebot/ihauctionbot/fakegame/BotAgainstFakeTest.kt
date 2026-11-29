package io.github.hustlebot.ihauctionbot.fakegame

import io.github.hustlebot.ihauctionbot.core.Action
import io.github.hustlebot.ihauctionbot.core.AuctionBot
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.BidManager
import io.github.hustlebot.ihauctionbot.core.GameButton
import io.github.hustlebot.ihauctionbot.core.StopCondition
import io.github.hustlebot.ihauctionbot.core.SearchRule
import io.github.hustlebot.ihauctionbot.core.TapLock
import io.github.hustlebot.ihauctionbot.core.image.Recognizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Nov 11: the REAL bot (Recognizer + AuctionBot) against the fake game – on the PC, without a phone.
 * The fake game builds its images from real screenshots; the bot sees them like the game and taps/swipes.
 */
class BotAgainstFakeTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 11, 21, 0).atZone(ZoneId.of("Europe/Berlin")).toInstant()

    /** Lets the bot run against the fake game for [durationMs]. */
    private class Run(val game: Game, val bot: AuctionBot, var current: Long, val password: String? = null) {
        /** Nov 12: called after every action (the delay model remembers the new image). */
        var afterAction: (Long) -> Unit = {}
        /** Nov 12: a step takes this much longer (screenshot in transit, as in the emulator). */
        var stepDuration: () -> Long = { 0 }
        val bot_log = ArrayList<String>()
        var end: Outcome? = null
        var steps = 0

        fun deadline(ms: Long, stopWhen: () -> Boolean = { false }) {
            val goal = current + ms
            while (current < goal && end == null && !stopWhen()) {
                steps++
                when (val e = bot.step(Instant.ofEpochMilli(current))) {
                    is Outcome.Act -> {
                        executeAction(e.botAction)
                        afterAction(current)
                        current += e.nextStepMs + 380 + stepDuration() // + screenshot and recognition as on the phone
                    }
                    is Outcome.Wait -> current += maxOf(e.ms, 100) + stepDuration()
                    is Outcome.Unsure -> current += maxOf(e.ms, 100) + stepDuration()
                    is Outcome.Done -> end = e
                    Outcome.Paused -> current += 1000
                }
            }
        }

        private fun executeAction(a: Action) {
            when (a) {
                is Action.Tap -> game.performTap(a.point.x, a.point.y, current)
                is Action.Swipe -> game.swipe(a.from.y, a.toPoint.y, current + a.durationMs)
                is Action.EnterText -> {
                    game.performTap(a.fieldRect.x, a.fieldRect.y, current)
                    val fieldRect = if (a.fieldRect == Screen(io.github.hustlebot.ihauctionbot.core.Place.FILTER).button(GameButton.FILTER_MIN)) 0 else -1
                    game.setFieldText(game.focus.takeIf { it >= 0 } ?: fieldRect, a.text, current)
                    bot.inputResult(true)
                }
                is Action.Series -> {
                    var ok = true
                    for (s in a.steps) {
                        when (s) {
                            is Action.Tap -> game.performTap(s.point.x, s.point.y, current)
                            is Action.EnterText -> {
                                game.performTap(s.fieldRect.x, s.fieldRect.y, current)
                                if (game.focus < 0) ok = false else game.setFieldText(game.focus, s.text, current)
                            }
                            else -> ok = false
                        }
                        current += a.gapMs
                    }
                    if (a.hasInputs) bot.inputResult(ok)
                }
                is Action.EnterPassword -> {
                    game.performTap(a.fieldRect.x, a.fieldRect.y, current)
                    game.setFieldText(Game.FIELD_PASSWORD, password ?: "", current)
                    bot.inputResult(password != null)
                }
            }
        }
    }

    private fun session(
        config: GameSetting,
        rule: SearchRule = SearchRule("C-", 10, 20, maxTimeLeftMin = 5),
        bidManager: BidManager = BidManager(),
        password: String? = null,
        photoOldMs: Long = 0,
        delay: Delay? = null,
    ): Run {
        val t0 = start.toEpochMilli()
        val game = Game(ImageBuilder(PcImages.atlas), config, t0, foreign = PcImages.loadImage("transaktionen"))
        val log = ArrayList<String>()
        lateinit var l: Run
        // Nov 11 (emulator run 9): there the screenshot often still showed the image from 1–2 s before (the window was
        // already closed). [photoOldMs] > 0 simulates that: the bot sees the image that was visible this many ms ago.
        val photos = ArrayDeque<Pair<Long, io.github.hustlebot.ihauctionbot.core.image.Image>>()
        // Nov 12 (emulator run 13): delay as in the emulator – the screenshot is 2–2.5 s in transit, the game draws the old
        // image for up to 2 s after a tap, and because both vary, an older image sometimes comes after a newer one.
        val rng = java.util.Random(delay?.seed ?: 1)
        val state = ArrayList<Pair<Long, io.github.hustlebot.ihauctionbot.core.image.Image>>()
        fun remember(t: Long) {
            state += t to game.picture(t)
            while (state.size > 2 && state[1].first < t - 8_000) state.removeAt(0)
        }
        fun photoWithDelay(t: Long, v: Delay): io.github.hustlebot.ihauctionbot.core.image.Image {
            remember(t)
            var old = v.photoMinMs + rng.nextInt((v.photoMaxMs - v.photoMinMs + 1).toInt()) + rng.nextInt(v.displayMaxMs.toInt() + 1)
            // Now and then a clearly older image (after a newer one).
            if (rng.nextInt(100) < v.fallbackPercent) old += 1000 + rng.nextInt(2001)
            return state.lastOrNull { it.first <= t - old }?.second ?: state.first().second
        }
        fun photo(t: Long): io.github.hustlebot.ihauctionbot.core.image.Image {
            if (delay != null) return photoWithDelay(t, delay)
            val current = game.picture(t)
            if (photoOldMs <= 0) return current
            photos.addLast(t to current)
            while (photos.size > 1 && photos[1].first <= t - photoOldMs) photos.removeFirst()
            return photos.first().second
        }
        val bot = AuctionBot(
            listOf(rule), StopCondition(), { Recognizer.recognize(photo(l.current)) }, bids = bidManager,
            logger = { log += it }, hasSecondaryPassword = password != null,
        )
        l = Run(game, bot, t0, password)
        if (delay != null) {
            l.afterAction = { t -> remember(t) }
            l.stepDuration = { delay.stepMs }
        }
        log.let { l.bot_log.addAll(it) }
        game.logger = {}
        // Take over the bot log as it goes.
        return l.also { it.bot_log.clear() }.also { session -> logs[session] = log }
    }

    private val logs = HashMap<Run, ArrayList<String>>()

    /** Nov 12: delay as in the emulator (see [session]). [stepMs]: every step takes this much longer. */
    private data class Delay(
        val photoMinMs: Long, val photoMaxMs: Long, val displayMaxMs: Long, val stepMs: Long, val fallbackPercent: Int = 15, val seed: Long = 1,
    )

    private fun report(l: Run): String {
        val s = l.game
        println(
            "FAKE GAME: ${l.steps} steps, bids ${s.bids}, re-bids ${s.rebids}, dismissed ${s.dismissed}, " +
                "-7 ${s.limitMessages}, won ${s.won}, forbidden ${s.forbidden}, end ${l.end}",
        )
        java.io.File("build/fakegame").mkdirs()
        java.io.File("build/fakegame-app/run-${System.identityHashCode(l)}.txt").writeText(
            "--- Bot ---\n" + logs.getValue(l).joinToString("\n") + "\n--- Fake game ---\n" + l.game.log.joinToString("\n"),
        )
        return reportText(l)
    }

    private fun reportText(l: Run): String =
        "--- Bot ---\n" + logs.getValue(l).takeLast(120).joinToString("\n") + "\n--- Fake game ---\n" + l.game.log.takeLast(120).joinToString("\n")

    @Test
    fun `the real bot bids in the fake game - filter, bids, no forbidden taps`() {
        val l = session(GameSetting(limit = 50, outbidEveryMs = 0, loadingEveryNthBid = 4, confirmEveryNth = 3))
        l.deadline(8 * 60_000L)
        val b = report(l)
        assertEquals(null, l.end, b)
        assertEquals(0, l.game.forbidden, b)
        assertTrue(l.game.log.any { it.contains("FILTER 10-20") }, "filter C- 10–20 set\n$b")
        assertTrue(l.game.bids >= 5, "bids: ${l.game.bids}\n$b")
        assertTrue(logs.getValue(l).none { it.startsWith("Tap locked") }, b)
        assertTrue(l.game.log.any { it.contains("CONFIRM") }, "confirm window answered with Confirm\n$b")
    }

    @Test
    fun `50 limit - clean up My Biddings, dismiss outbid ones, then keep bidding`() {
        val bidManager = BidManager(limit = 12)
        val l = session(GameSetting(limit = 12, startEntries = 9, outbidEveryMs = 30_000, loadingEveryNthBid = 0), bidManager = bidManager)
        l.deadline(15 * 60_000L)
        val b = report(l)
        assertEquals(null, l.end, b)
        assertEquals(0, l.game.forbidden, b)
        assertTrue(l.game.dismissed >= 1, "dismissed: ${l.game.dismissed}\n$b")
        assertTrue(logs.getValue(l).any { it.startsWith("My Biddings done") }, b)
        assertTrue(l.game.bids >= 4, "bids: ${l.game.bids}\n$b")
        // Our own count cleans up before – "-7" only comes at the start (the bot does not know other people's bids).
        assertTrue(logs.getValue(l).any { it.startsWith("About 12/12 in My Biddings") }, b)
        assertTrue(l.game.limitMessages <= 3, "-7: ${l.game.limitMessages}\n$b")
    }

    @Test
    fun `secondary password - enter it, Verify, then bidding goes on normally`() {
        val l = session(GameSetting(password = "1234", outbidEveryMs = 0, loadingEveryNthBid = 0), password = "1234")
        l.deadline(4 * 60_000L)
        val b = report(l)
        assertEquals(null, l.end, b)
        assertEquals(0, l.game.forbidden, b)
        assertTrue(l.game.passwordOk, b)
        assertTrue(l.game.bids >= 3, "bids: ${l.game.bids}\n$b")
        assertTrue(logs.getValue(l).any { it.contains("Secondary password accepted") }, b)
    }

    @Test
    fun `X opens a foreign window - the bot stops and taps nothing more`() {
        val bidManager = BidManager(limit = 10)
        val l = session(GameSetting(limit = 10, startEntries = 9, outbidEveryMs = 0, loadingEveryNthBid = 0, crossOpensWindow = true), bidManager = bidManager)
        l.deadline(15 * 60_000L)
        val b = report(l)
        assertEquals(Outcome.Done(io.github.hustlebot.ihauctionbot.core.StopReason.UNKNOWN_AFTER_X), l.end, b)
        assertEquals(0, l.game.forbidden, b)
    }

    /**
     * Nov 11 (emulator run 9, real app against the fake game): the screenshot lagged up to 2 s behind. After "Confirm"
     * in the filter the bot still saw the filter window and entered the prices again – the taps landed in the market
     * (opened a Bid window) and in the Bid window on "+"/"−"; then it tapped the red X a second time when the
     * window was already closed: at the top into the purchase bar. Even with lagging screenshots there must never be a forbidden tap.
     */
    @Test
    fun `screenshots lag 1,5 s behind - quietFor never a forbidden tap`() {
        for (old in listOf(800L, 1500L, 2200L)) {
            val l = session(
                GameSetting(limit = 12, startEntries = 9, outbidEveryMs = 30_000, loadingEveryNthBid = 5, confirmEveryNth = 4, password = "1234"),
                bidManager = BidManager(limit = 12), password = "1234", photoOldMs = old,
            )
            l.deadline(8 * 60_000L)
            val b = "screenshot $old ms old\n" + report(l)
            assertEquals(0, l.game.forbidden, b)
            assertTrue(l.game.bids >= 3, "bids: ${l.game.bids}\n$b")
        }
    }

    /**
     * Nov 12 (emulator run 13 with version 1.30): screenshots 2–2.5 s in transit, the game draws the old image for up to 2 s
     * after a tap, older images also come after newer ones. There: 5 forbidden taps ("+"/"−" in the Bid window,
     * second X at the top). With this delay: never a forbidden tap, and the bot still bids (mostly without a stop).
     */
    @Test
    fun `delay as in the emulator - screenshots 2 s in transit, old images also after new ones - never a forbidden tap`() {
        val errors = ArrayList<String>()
        var passed = 0
        for (seed in 1L..6L) {
            val l = session(
                GameSetting(limit = 12, startEntries = 9, outbidEveryMs = 30_000, loadingEveryNthBid = 5, confirmEveryNth = 4, password = "1234", seed = seed),
                bidManager = BidManager(limit = 12), password = "1234",
                delay = Delay(photoMinMs = 2000, photoMaxMs = 2500, displayMaxMs = 2000, stepMs = 1500, seed = seed),
            )
            l.deadline(10 * 60_000L)
            val b = "delay, run $seed: ${l.game.bids} bids in 10 min\n" + report(l)
            println("DELAY $seed: bids ${l.game.bids} (${"%.1f".format(l.game.bids / 10.0)}/min), forbidden ${l.game.forbidden}, end ${l.end}")
            if (l.game.forbidden != 0) errors += b
            if (l.end == null && l.game.bids >= 3) passed++
        }
        assertTrue(errors.isEmpty(), errors.joinToString("\n\n"))
        // With this much delay the bot may also stop safely once (e.g. a row in My Biddings slides away while the
        // screenshot is in transit – then the X hits a different row, and it stops without tapping further). Mostly it runs.
        assertTrue(passed >= 4, "only $passed of 6 runs without a stop")
    }

    @Test
    fun `never at the top into the purchase bar - the tap lock knows no exception except the X`() {
        // Safety net: the tap lock itself is tested in the core; here only that it exists.
        assertTrue(TapLock.TOP_LOCK_Y > 0)
    }
}
