package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 22 (review before publishing): the bot respects the game's rate limit ("Operated too frequently. Please retry in N
 * second(s).") and does not refresh the list every ~1.2 s when there is nothing to do. Bidding must still work.
 */
class GameThrottleTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 22, 21, 0).atZone(BERLIN).toInstant()
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)

    /** "Operated too frequently" (width as on the real screenshots, no known position – covers no row). */
    private val tooOften = Message(1415)

    /** Lays a message over the fake game's images for a while (all screens). */
    class WithMessage(val game: GameFake) : ScreenReader {
        var notice: Message? = null
        var deadline: Instant = Instant.MIN

        /** Nov 23: only on these screens (null = on every screen, like a real toast). */
        var onlyOn: Set<Place>? = null

        /** Nov 23: the band covers the Bid button (as on the real images – then only the learned position is known). */
        var bidCovered = false

        /** This many images of the bidding list show our own row (clock) with this price (a misread or a wrong bid). */
        var priceWrong = 0
        var wrongPrice = 30

        fun show(m: Message, ms: Long) {
            notice = m
            deadline = game.current.plusMillis(ms)
        }

        override fun readScreen(): Screen {
            var b = game.readScreen()
            val m = notice
            if (m != null && game.current.isBefore(deadline) && b.place != Place.LOADING && b.place != Place.UNKNOWN && onlyOn?.contains(b.place) != false) {
                // Like the real band it may cover the Bid button (Nov 11: "Current Bid" above stays readable).
                b = b.copy(notice = m, buttons = if (bidCovered && b.place == Place.BID) b.buttons - GameButton.BID else b.buttons)
            }
            if (priceWrong > 0 && b.place == Place.MARKET && b.rows.any { it.sign == Sign.CLOCK }) {
                priceWrong--
                b = b.copy(rows = b.rows.map { if (it.sign == Sign.CLOCK) it.copy(price = wrongPrice) else it })
            }
            return b
        }
    }

    /** One step: carry out the action in the fake game, move the clock. Returns the result. */
    private fun step(bot: AuctionBot, game: GameFake, botActions: MutableList<Pair<Instant, String>>): Outcome {
        val e = bot.step(game.current)
        when (e) {
            is Outcome.Act -> {
                botActions += game.current to e.botAction.reason
                game.executeAction(e.botAction)
                val a = e.botAction
                if (a is Action.EnterText || a is Action.EnterPassword || (a is Action.Series && a.hasInputs)) bot.inputResult(game.lastInputOk)
                game.current = game.current.plusMillis(e.nextStepMs)
            }
            is Outcome.Wait -> game.current = game.current.plusMillis(e.ms)
            is Outcome.Unsure -> game.current = game.current.plusMillis(e.ms)
            is Outcome.Done -> Unit
            Outcome.Paused -> game.current = game.current.plusSeconds(1)
        }
        return e
    }

    /** Runs until filter and sort order are set and the bot is in the sorted list (ready to bid). */
    private fun untilReady(bot: AuctionBot, game: GameFake, botActions: MutableList<Pair<Instant, String>>) {
        repeat(200) {
            if (bot.filterTier == "C-" && game.sorting == Sorting.RANK && game.place == Place.MARKET) return
            step(bot, game, botActions)
        }
        error("filter/sort order not set: ${game.handledActions}")
    }

    @Test
    fun `operated too frequently over the list - no tap for 5 s, then the bot bids as before`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 1, 1)
        val shell = WithMessage(game)
        val log = ArrayList<String>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
        untilReady(bot, game, botActions)
        val t0 = game.current
        shell.show(tooOften, 3000)
        repeat(100) { if (game.bidPrices.isEmpty()) step(bot, game, botActions) }
        assertEquals(listOf(16), game.bidPrices, "bids on after the pause")
        val during = botActions.filter { !it.first.isBefore(t0) && it.first.isBefore(t0.plusSeconds(5)) }
        assertTrue(during.isEmpty(), "taps during the pause: $during")
        assertTrue(log.contains("Game says: operated too frequently – waiting 5 s (1 of 5 in a row)"), log.joinToString("\n"))
        assertEquals(1, bot.tooOftenMessages)
        assertEquals(0, bot.tooOftenInRow, "a bid went through – the count starts over")
    }

    @Test
    fun `operated too frequently again and again - pauses 5, 10, 20, 40 s, the 5th time in a row stops`() {
        val game = GameFake(start)
        game.row("C-", 15, 3000, 1, 1, 1) // nothing to bid (ends much later than 5 minutes)
        val shell = WithMessage(game)
        val log = ArrayList<String>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
        var e: Outcome = Outcome.Paused
        val pauses = ArrayList<Pair<Instant, Instant>>()
        for (i in 0 until 3000) {
            val before = botActions.size
            val t = game.current
            e = step(bot, game, botActions)
            if (e is Outcome.Done) break
            bot.tooOftenPauseUntil?.let { deadline -> if (pauses.lastOrNull()?.second != deadline) pauses += t to deadline }
            // The game refuses the first tap after a pause: the message comes right after it.
            val tapped = botActions.size > before
            if ((pauses.isEmpty() && botActions.size > 3) || (tapped && pauses.isNotEmpty() && bot.tooOftenPauseUntil == null)) {
                shell.show(tooOften, 3000)
            }
        }
        assertEquals(Outcome.Done(StopReason.TOO_OFTEN), e, log.takeLast(20).joinToString("\n"))
        for ((n, s) in listOf(5, 10, 20, 40).withIndex()) {
            assertTrue(log.contains("Game says: operated too frequently – waiting $s s (${n + 1} of 5 in a row)"), log.joinToString("\n"))
        }
        assertTrue(log.any { it.contains("5 times in a row despite pauses, stopping") })
        // Never a tap while a pause was running.
        for ((t, reason) in botActions) {
            assertTrue(pauses.none { (from, deadline) -> !t.isBefore(from) && t.isBefore(deadline) }, "tap during a pause at $t: $reason")
        }
    }

    @Test
    fun `operated too frequently - calm for 2 minutes starts over at 5 s, a bid starts the count over`() {
        val game = GameFake(start)
        game.row("C-", 15, 3000, 1, 1, 1)
        val shell = WithMessage(game)
        val log = ArrayList<String>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
        untilReady(bot, game, botActions)
        fun one(): String {
            shell.show(tooOften, 3000)
            val deadline = game.current.plusSeconds(4)
            while (game.current.isBefore(deadline)) step(bot, game, botActions)
            return log.last { it.startsWith("Game says") }
        }
        assertEquals("Game says: operated too frequently – waiting 5 s (1 of 5 in a row)", one())
        // Again 10 s after the pause: twice as long.
        val deadline1 = game.current.plusSeconds(12)
        while (game.current.isBefore(deadline1)) step(bot, game, botActions)
        assertEquals("Game says: operated too frequently – waiting 10 s (2 of 5 in a row)", one())
        // 2.5 minutes calm: starts over.
        val deadline2 = game.current.plusSeconds(160)
        while (game.current.isBefore(deadline2)) step(bot, game, botActions)
        assertEquals("Game says: operated too frequently – waiting 5 s (1 of 5 in a row)", one())
        // A copy to bid on appears: the bot bids → the count starts over (the pause length does not).
        val deadline3 = game.current.plusSeconds(8)
        while (game.current.isBefore(deadline3)) step(bot, game, botActions)
        game.row("C-", 12, 120, 2, 2, 2)
        repeat(200) { if (game.bidPrices.isEmpty()) step(bot, game, botActions) }
        assertEquals(listOf(13), game.bidPrices)
        assertEquals(0, bot.tooOftenInRow)
        assertEquals("Game says: operated too frequently – waiting 10 s (1 of 5 in a row)", one())
    }

    @Test
    fun `unknown message over the list - no tap for 3 s, then the bot bids through it`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 1, 1)
        val shell = WithMessage(game)
        val log = ArrayList<String>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
        untilReady(bot, game, botActions)
        val t0 = game.current
        shell.show(Message(1100), 20_000) // stays longer than the pause
        shell.onlyOn = setOf(Place.MARKET) // Nov 23: over the Bid window it would hold the Bid back (see the tests below)
        repeat(100) { if (game.bidPrices.isEmpty()) step(bot, game, botActions) }
        assertEquals(listOf(16), game.bidPrices)
        val firstOne = botActions.first { !it.first.isBefore(t0) }
        val ms = Duration.between(t0, firstOne.first).toMillis()
        assertTrue(ms in 3000..4000, "first tap ${ms} ms after the message: ${firstOne.second}")
        assertTrue(log.contains("Unknown message over the list (width 1100) – not tapping through it, waiting 3 s"), log.joinToString("\n"))
        assertEquals(0, bot.tooOftenMessages, "a single unknown message is not \"too frequently\"")
    }

    @Test
    fun `Bidding successful and Bid Failure - the bot taps the row through them right away, Bid only once the band is gone`() {
        // Nov 23 (review round 3): over the list as before (no pause, the row is tapped through the band); in the Bid window
        // the band lies over the Bid button – Bid only after it is gone (a real toast lasts 2–3 s).
        // Nov 26: 1332 = the same "Bidding successful" band, measured wider on a real phone (report 2026-11-26_09-40-07).
        for (m in listOf(Message(1224), Message(1332), Message(1542), Message(1530, yTop = 510, yBottom = 706))) {
            val game = GameFake(start)
            game.row("C-", 15, 200, 1, 1, 1)
            val shell = WithMessage(game)
            val botActions = ArrayList<Pair<Instant, String>>()
            val bot = AuctionBot(listOf(cMinus), StopCondition(), shell)
            untilReady(bot, game, botActions)
            shell.show(m, 2500)
            val e = step(bot, game, botActions)
            assertTrue(e is Outcome.Act && e.botAction.reason.startsWith("bid C-"), "$m: $e")
            repeat(100) { if (game.bidPrices.isEmpty()) step(bot, game, botActions) }
            assertEquals(listOf(16), game.bidPrices, "$m")
            val bid = botActions.single { it.second.startsWith("Bid for") }
            assertTrue(!bid.first.isBefore(shell.deadline), "$m: Bid only after the band was gone (${shell.deadline}): $bid")
            assertEquals(null, bot.tooOftenPauseUntil)
        }
    }

    @Test
    fun `Bidding successful measured 1224 to 1365 px wide is known - too frequently stays 1375 to 1455, no overlap`() {
        // Nov 26 (report 2026-11-26_09-40-07, app 1.49): the same band measured 1224, 1254, 1320 and 1332 px. At 1332 the bot
        // took it for an unknown message, then for "too frequently", and paused 60 s after almost every bid.
        for (b in listOf(1124, 1224, 1254, 1320, 1332, 1365)) {
            val m = Message(b)
            assertTrue(m.likeSuccess && m.known && !m.likeTooOften, "$b px: $m")
        }
        // Real "Operated too frequently" bands: 1398–1428 px (8 screenshots), with a margin on both sides.
        for (b in listOf(1375, 1398, 1415, 1428, 1455)) {
            val m = Message(b)
            assertTrue(m.likeTooOften && !m.likeSuccess && !m.known, "$b px: $m")
        }
        // In between and outside: unknown (pause, never tapped through).
        for (b in listOf(1000, 1370, 1460)) {
            val m = Message(b)
            assertTrue(!m.likeTooOften && !m.known, "$b px: $m")
        }
    }

    @Test
    fun `wider Bidding successful after every bid - no pauses, the bot keeps bidding`() {
        // Nov 26: after each of several bids the 1332 px band comes again. Before the fix: 3 s, then 10, 20, 40, 60 s pauses.
        val game = GameFake(start)
        for (i in 1..6) game.row("C-", 15, 200L + i, i, i, i)
        val shell = WithMessage(game)
        val log = ArrayList<String>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
        untilReady(bot, game, botActions)
        var seen = 0
        repeat(600) {
            if (game.bidPrices.size >= 6) return@repeat
            val before = game.bidPrices.size
            step(bot, game, botActions)
            if (game.bidPrices.size > seen) {
                seen = game.bidPrices.size
                if (seen > before) shell.show(Message(1332), 3000)
            }
        }
        assertEquals(6, game.bidPrices.size, log.takeLast(30).joinToString("\n"))
        assertEquals(0, bot.tooOftenMessages, log.filter { it.contains("message") }.joinToString("\n"))
        assertTrue(log.none { it.startsWith("Unknown message") }, log.filter { it.startsWith("Unknown") }.joinToString("\n"))
    }

    // ---------------- Nov 23 (review): unknown messages in the Bid and confirm window ----------------

    /** Bids once without any message (the bot learns where the Bid button is), then the next row is ready to bid. */
    private fun firstBidLearned(bot: AuctionBot, game: GameFake, botActions: MutableList<Pair<Instant, String>>) {
        untilReady(bot, game, botActions)
        repeat(200) { if (game.bidPrices.isEmpty() || game.place != Place.MARKET) step(bot, game, botActions) }
        assertEquals(listOf(16), game.bidPrices)
        assertNotNull(bot.bidButtonLearned)
    }

    @Test
    fun `unknown message over the Bid window - pause, never Bid under it (not even at the learned position), Bid once it is gone`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 200, 1, 1, 1)
        game.row("C-", 17, 210, 2, 2, 2)
        val shell = WithMessage(game)
        val log = ArrayList<String>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
        firstBidLearned(bot, game, botActions)
        // From now on for 8 s: an unknown band (1000 px – not "-7", not "Bidding successful", not "Bid Failure") over every
        // Bid window, exactly over the Bid button.
        shell.onlyOn = setOf(Place.BID)
        shell.bidCovered = true
        shell.show(Message(1000, yTop = 537, yBottom = 681), 8000)
        repeat(300) { if (game.bidPrices.size < 2) step(bot, game, botActions) }
        assertEquals(listOf(16, 18), game.bidPrices, log.takeLast(20).joinToString("\n"))
        val bid = botActions.last { it.second.startsWith("Bid for 18") }
        assertTrue(!bid.first.isBefore(shell.deadline), "Bid only after the message was gone (${shell.deadline}): $bid")
        assertTrue(botActions.none { it.second.contains("learned position") }, botActions.toString())
        assertTrue(log.contains("Unknown message over the Bid window (width 1000) – not tapping through it, waiting 3 s"), log.joinToString("\n"))
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
    }

    @Test
    fun `unknown message stays over the Bid window - never Bid under it, closed with the X after a while, no stop`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 200, 1, 1, 1)
        game.row("C-", 17, 210, 2, 2, 2)
        val shell = WithMessage(game)
        val log = ArrayList<String>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
        firstBidLearned(bot, game, botActions)
        shell.onlyOn = setOf(Place.BID)
        shell.bidCovered = true
        shell.show(Message(1000, yTop = 537, yBottom = 681), 600_000)
        val t0 = game.current
        var e: Outcome = Outcome.Paused
        while (Duration.between(t0, game.current).toSeconds() < 60 && e !is Outcome.Done) e = step(bot, game, botActions)
        assertTrue(e !is Outcome.Done, "$e – ${log.takeLast(10)}")
        assertEquals(listOf(16), game.bidPrices, "no Bid under the message")
        assertTrue(botActions.any { it.second == "close Bid window (unknown message)" }, botActions.toString())
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
        // Once the message is gone, the bot bids again (row 2 is locked for 60 s after the close).
        shell.deadline = game.current
        repeat(400) { if (game.bidPrices.size < 2) step(bot, game, botActions) }
        assertEquals(listOf(16, 18), game.bidPrices)
    }

    @Test
    fun `unknown message over the confirm window - never Confirm under it, Confirm once it is gone`() {
        val game = GameFake(start)
        game.row("C-", 15, 200, 1, 1, 1)
        val shell = WithMessage(game)
        val log = ArrayList<String>()
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
        untilReady(bot, game, botActions)
        shell.onlyOn = setOf(Place.CONFIRM)
        shell.show(Message(1000, yTop = 537, yBottom = 681), 9000)
        repeat(300) { if (game.bidPrices.isEmpty()) step(bot, game, botActions) }
        assertEquals(listOf(16), game.bidPrices, log.takeLast(20).joinToString("\n"))
        val confirm = botActions.single { it.second.startsWith("Confirm") }
        assertTrue(!confirm.first.isBefore(shell.deadline), "Confirm only after the message was gone: $confirm")
        assertTrue(log.contains("Unknown message over the confirm window (width 1000) – not tapping through it, waiting 3 s"), log.joinToString("\n"))
        assertTrue(game.topTapped.isEmpty(), "${game.topTapped}")
    }

    @Test
    fun `known messages in the Bid window - Bid Failure and Bidding successful - never Bid under them, no pause, X if they stay`() {
        // Nov 23 (review round 3: "any two-line band counts as Bid Failure"): before, Bid was tapped at its learned position
        // under these bands. Now never – the bot waits; a band that stays closes the window with the X (no pause, no stop).
        for (m in listOf(Message(1542, yTop = 470, yBottom = 700), Message(1224, yTop = 537, yBottom = 681))) {
            val game = GameFake(start)
            game.withConfirm = false
            game.row("C-", 15, 200, 1, 1, 1)
            game.row("C-", 17, 210, 2, 2, 2)
            val shell = WithMessage(game)
            val botActions = ArrayList<Pair<Instant, String>>()
            val log = ArrayList<String>()
            val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
            firstBidLearned(bot, game, botActions)
            shell.onlyOn = setOf(Place.BID)
            shell.bidCovered = true
            shell.show(m, 600_000)
            val t0 = game.current
            var e: Outcome = Outcome.Paused
            while (Duration.between(t0, game.current).toSeconds() < 40 && e !is Outcome.Done) e = step(bot, game, botActions)
            assertTrue(e !is Outcome.Done, "$m: $e")
            assertEquals(listOf(16), game.bidPrices, "$m: never Bid under the band: $botActions")
            assertTrue(botActions.none { it.second.contains("learned position") }, "$m: $botActions")
            assertTrue(botActions.any { it.second == "close Bid window (message over the Bid button)" }, "$m: $botActions")
            assertTrue(log.any { it.startsWith("A message has been lying over the Bid button for 10 s") }, "$m: " + log.joinToString("\n"))
            assertEquals(0, bot.tooOftenMessages, "$m")
            assertEquals(null, bot.tooOftenPauseUntil, "$m")
            assertTrue(game.topTapped.isEmpty(), "$m: ${game.topTapped}")
            // Band gone → the next Bid window is bid as usual (row 2 is locked for 60 s after the close).
            shell.deadline = game.current
            repeat(400) { if (game.bidPrices.size < 2) step(bot, game, botActions) }
            assertEquals(listOf(16, 18), game.bidPrices, "$m")
        }
    }

    // ---------------- Nov 26 (owner): Bid at the learned position through a message ----------------

    @Test
    fun `message over the Bid button, Buyout button visible below - Bid at the learned position, whatever the text says`() {
        // Owner 26.11.: "click by positions when bidding – the Buyout button is not covered, the price of the copy is known,
        // just bid; only for the Bid button". The tests above (no Buyout button, nothing visible of the Bid button) still wait.
        val bands = listOf(
            Message(1332, yTop = 537, yBottom = 681, text = "Bidding successful. Check it in My Biddings."),
            Message(1542, yTop = 470, yBottom = 700, text = "Bid Failure: You have lost the bid for an awakened hero at tier C-!"),
            Message(1224, yTop = 537, yBottom = 681), // no text read: width only
            Message(1000, yTop = 537, yBottom = 681, text = "Something the bot has never seen"),
        )
        for (m in bands) {
            val game = GameFake(start)
            game.withConfirm = false
            game.row("C-", 15, 200, 1, 1, 1, buyoutAmount = 60)
            game.row("C-", 17, 210, 2, 2, 2, buyoutAmount = 60)
            val shell = WithMessage(game)
            val log = ArrayList<String>()
            val botActions = ArrayList<Pair<Instant, String>>()
            val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
            firstBidLearned(bot, game, botActions)
            shell.onlyOn = setOf(Place.BID)
            shell.bidCovered = true
            shell.show(m, 8000)
            repeat(300) { if (game.bidPrices.size < 2) step(bot, game, botActions) }
            assertEquals(listOf(16, 18), game.bidPrices, "$m: " + log.takeLast(20).joinToString("\n"))
            val bid = botActions.last { it.second.startsWith("Bid for 18") }
            assertTrue(bid.first.isBefore(shell.deadline), "$m: Bid while the band was still there: $bid")
            assertTrue(bid.second.contains("learned position"), "$m: $bid")
            assertEquals(1, bot.bidThroughMessageTaps, "$m")
            assertTrue(botActions.none { it.second.contains("Buyout") }, "$m: never Buyout: $botActions")
            assertTrue(game.topTapped.isEmpty(), "$m: ${game.topTapped}")
        }
    }

    @Test
    fun `too frequently over the Bid window - never Bid at the learned position, even with the Buyout button visible`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 200, 1, 1, 1, buyoutAmount = 60)
        game.row("C-", 17, 210, 2, 2, 2, buyoutAmount = 60)
        val shell = WithMessage(game)
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell)
        firstBidLearned(bot, game, botActions)
        shell.onlyOn = setOf(Place.BID)
        shell.bidCovered = true
        shell.show(Message(1100, yTop = 537, yBottom = 681, text = "Operated too frequently. Please retry in 3 second(s)."), 4000)
        repeat(300) { if (game.bidPrices.size < 2) step(bot, game, botActions) }
        assertEquals(0, bot.bidThroughMessageTaps, botActions.toString())
        val bid = botActions.lastOrNull { it.second.startsWith("Bid for 18") }
        assertTrue(bid == null || !bid.first.isBefore(shell.deadline), "no Bid under \"too frequently\": $bid")
    }

    @Test
    fun `message text decides, not the width - key words, two at once or a few letters`() {
        assertEquals(MessageKind.SUCCESS, MessageKind.extract("Bidding successful. Check it in My Biddings."))
        assertEquals(MessageKind.SUCCESS, MessageKind.extract("Bidding  successful.\nCheck it in My Biddings"))
        assertEquals(MessageKind.FAILURE, MessageKind.extract("Bid Failure: You have lost the bid for an awakened Vesa at tier C-!"))
        assertEquals(MessageKind.TOO_OFTEN, MessageKind.extract("Operated too frequently. Please retry in 2 second(s)."))
        assertEquals(MessageKind.LIMIT, MessageKind.extract("Server status code:-7"))
        assertEquals(MessageKind.FOREIGN, MessageKind.extract("Lost connection, please try again"))
        assertEquals(MessageKind.FOREIGN, MessageKind.extract("Bidding successful – operated too frequently"), "two at once: never guess")
        assertEquals(null, MessageKind.extract("1?:"), "a few characters are no text")
        assertEquals(null, MessageKind.extract(null))
        // The text wins over the width (1332 px read as "successful" by text; 1224 px with a foreign text is unknown).
        assertTrue(Message(1415, text = "Bidding successful. Check it in My Biddings.").let { it.likeSuccess && !it.likeTooOften && it.known })
        assertTrue(Message(1224, text = "Operated too frequently. Please retry in 5 second(s).").let { it.likeTooOften && !it.likeSuccess })
        assertTrue(Message(1224, text = "Something new").let { !it.known && !it.likeTooOften && !it.knownInWindow })
        // Without text the width rules apply as before.
        assertTrue(Message(1224).likeSuccess && Message(1415).likeTooOften && Message(762).let { it.short && it.likeLimit && it.knownInWindow })
    }

    @Test
    fun `at most one reload of the list every 5 s, always - filter Confirm, refresh after the filter, sort order, rule change`() {
        // Nov 23 (review: "no lasting minimum gap between reloads"): two rules, the list shows a new rank only after a refresh,
        // it starts sorted by price, a copy that fits ends soon (before: no gap at all then).
        val game = GameFake(start)
        game.filterNeedsRefresh = true
        game.myBid("C-", 15, 40, 1, 1, 1)
        for (i in 2..4) game.row("C-", 14 + i, 3000L + i, i, i, i)
        for (i in 5..7) game.row("B-", 40 + i, 3000L + i, i, i, i)
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus, SearchRule("B-", 10, 60, maxTimeLeftMin = 5)), StopCondition(), game)
        val deadline = game.current.plusSeconds(300)
        while (game.current.isBefore(deadline)) step(bot, game, botActions)
        val reload = listOf("confirm filter", "round over – refresh", "sort by Awakened Tier", "– refresh")
        val queries = botActions.filter { (_, g) -> reload.any { g.startsWith(it) || g.endsWith(it) } }
        assertTrue(queries.count { it.second.startsWith("confirm filter") } >= 3, queries.toString())
        assertTrue(queries.any { it.second.startsWith("sort by") } && queries.any { it.second.startsWith("list still shows") }, queries.toString())
        val tooDense = queries.zipWithNext().filter { (a, b) -> Duration.between(a.first, b.first).toMillis() < 5000 }
        assertTrue(tooDense.isEmpty(), "reloads less than 5 s apart: $tooDense")
        assertEquals(0, bot.queryThrottled, "the flow waits by itself – the last safety net never has to step in")
    }

    @Test
    fun `nothing to bid - refresh at most every 5 s, growing to 15 s`() {
        val game = GameFake(start)
        for (i in 1..3) game.row("C-", 14 + i, 3000L + i, i, i, i) // end much later than 5 minutes
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        untilReady(bot, game, botActions)
        val deadline = game.current.plusSeconds(180)
        while (game.current.isBefore(deadline)) step(bot, game, botActions)
        val refresh = botActions.filter { it.second.contains("refresh") }.map { it.first }
        val distances = refresh.zipWithNext { a, b -> Duration.between(a, b).toMillis() }
        assertTrue(distances.size >= 8, "$distances")
        assertTrue(distances.all { it >= 5000 }, "never faster than every 5 s: $distances")
        assertTrue(distances.takeLast(3).all { it in 15_000..16_500 }, "then every 15 s: $distances")
        assertTrue(bot.idleWaited >= distances.size, "${bot.idleWaited}")
        assertTrue(game.bidPrices.isEmpty())
    }

    @Test
    fun `a copy that fits ends within a minute - refresh every 5 s, not faster, and an outbid visible row is bid again at once`() {
        val game = GameFake(start)
        // Our bid is in front on a copy that ends in 50 s – the bot must see at once if it is outbid.
        val myBidsImage = game.myBid("C-", 15, 50, 1, 1, 1)
        for (i in 2..3) game.row("C-", 14 + i, 3000L + i, i, i, i)
        val botActions = ArrayList<Pair<Instant, String>>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        untilReady(bot, game, botActions)
        val deadline = game.current.plusSeconds(30)
        while (game.current.isBefore(deadline)) step(bot, game, botActions)
        val refresh = botActions.filter { it.second.contains("refresh") }.map { it.first }
        val distances = refresh.zipWithNext { a, b -> Duration.between(a, b).toMillis() }
        assertTrue(distances.size >= 3, "$distances")
        // Nov 23 (review: "no lasting minimum gap"): before, every ~1.5–6 s; now at least 5 s, but not slower than needed.
        assertTrue(distances.all { it in 5000..7000 }, "$distances")
        assertEquals(0, bot.idleWaited, "this is not the idle wait (nothing to do)")
        // Someone outbids our bid while the bot waits for the next reload: the row is visible – it bids again at once.
        val t0 = game.current
        game.doOutbid(myBidsImage)
        while (game.bidPrices.isEmpty() && Duration.between(t0, game.current).toMillis() < 10_000) step(bot, game, botActions)
        assertEquals(listOf(17), game.bidPrices, botActions.takeLast(10).toString())
        val ms = Duration.between(t0, botActions.first { it.second.startsWith("re-bid") }.first).toMillis()
        assertTrue(ms < 1500, "re-bid only $ms ms after being outbid")
    }

    @Test
    fun `own bid shows a price above max price + 1 on two screenshots - stop, a single misread does not`() {
        for (wrong in listOf(1, Int.MAX_VALUE)) {
            val game = GameFake(start)
            game.row("C-", 15, 200, 1, 1, 1)
            val shell = WithMessage(game)
            val log = ArrayList<String>()
            val botActions = ArrayList<Pair<Instant, String>>()
            val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += it })
            var e: Outcome = Outcome.Paused
            for (i in 0 until 200) {
                val before = game.bidPrices.size
                e = step(bot, game, botActions)
                if (e is Outcome.Done) break
                if (before == 0 && game.bidPrices.size == 1) shell.priceWrong = wrong // right after the bid
                if (game.bidPrices.isNotEmpty() && shell.priceWrong == 0 && log.any { it.startsWith("Bid arrived") }) break
            }
            assertEquals(listOf(16), game.bidPrices)
            if (wrong > 1) {
                assertEquals(Outcome.Done(StopReason.BID_TOO_HIGH), e, log.joinToString("\n"))
                assertNotNull(log.firstOrNull { it.startsWith("SAFETY: our bid on 1-1-1 shows 30 SG") }, log.joinToString("\n"))
            } else {
                assertTrue(e !is Outcome.Done, "$e")
                assertTrue(log.any { it == "Bid arrived: clock on the row (1-1-1)" }, log.joinToString("\n"))
            }
        }
    }
}
