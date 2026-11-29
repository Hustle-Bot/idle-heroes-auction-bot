package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

class ReviewTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 11, 21, 0).atZone(BERLIN).toInstant()
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)

    /** Wrapper: after "Bid" it injects n images with the closing Bid window + success message. */
    class Wrapper(val game: GameFake) : ScreenReader {
        var inject = 0
        var withMessage = true
        override fun readScreen(): Screen {
            if (inject > 0 && game.place == Place.MARKET) {
                inject--
                game.readScreen() // advance the fake's time/state
                return Screen(
                    Place.BID,
                    notice = if (withMessage) Message(1224, yTop = 537, yBottom = 681) else null,
                    buttons = mapOf(GameButton.CLOSE to Spot(2105, 108)),
                )
            }
            return game.readScreen()
        }
    }

    private fun runSteps(bot: AuctionBot, game: GameFake, steps: Int, afterAction: (Action) -> Unit = {}, log: MutableList<String>) {
        repeat(steps) {
            val e = bot.step(game.current)
            when (e) {
                is Outcome.Act -> {
                    log += "${game.current} ACT ${e.botAction.reason}"
                    game.executeAction(e.botAction)
                    val a = e.botAction
                    if (a is Action.EnterText || a is Action.EnterPassword || (a is Action.Series && a.hasInputs)) {
                        bot.inputResult(game.lastInputOk)
                    }
                    afterAction(a)
                    game.current = game.current.plusMillis(e.nextStepMs)
                }
                is Outcome.Wait -> { log += "${game.current} WAIT ${e.reason}"; game.current = game.current.plusMillis(e.ms) }
                is Outcome.Unsure -> { log += "${game.current} UNSURE ${e.reason}"; game.current = game.current.plusMillis(e.ms) }
                is Outcome.Done -> { log += "DONE ${e.reason}"; return }
                Outcome.Paused -> game.current = game.current.plusSeconds(1)
            }
        }
    }

    @Test
    fun `success message in the closing Bid window - bot taps the X at the top`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 100, 1, 1, 1)
        game.row("C-", 16, 110, 2, 2, 2)
        val shell = Wrapper(game)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += "  log: $it" })
        runSteps(bot, game, 80, afterAction = { a -> if (a.reason.startsWith("Bid for")) shell.inject = 2 }, log = log)
        println(log.joinToString("\n"))
        assertTrue(game.topTapped.isEmpty(), "tapped at the top (window was already closed): ${game.topTapped}")
    }

    @Test
    fun `Bid window stays for 2,3 s after Bid (slow network) - bot taps the X at the top just before it closes`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 100, 1, 1, 1)
        val shell = Wrapper(game)
        shell.withMessage = false
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), shell, logger = { log += "  log: $it" })
        var bidAt: Instant? = null
        runSteps(bot, game, 40, afterAction = { a -> if (a.reason.startsWith("Bid for")) { shell.inject = 8; bidAt = game.current } }, log = log)
        println(log.take(30).joinToString("\n"))
        println("Bid at $bidAt")
        assertTrue(game.topTapped.isEmpty(), "tapped at the top: ${game.topTapped}")
    }

    @Test
    fun `Current Bid unreadable - blind bid above max price plus 1`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 100, 1, 1, 1)
        game.priceJumpInWindow = 10 // the opened copy really costs 25 (other copy / outdated price)
        game.currentBidDisplay = { null } // e.g. "25"/"30" with digits the reader does not know, ML Kit not available
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += "  log: $it" })
        runSteps(bot, game, 30, log = log)
        println(log.take(30).joinToString("\n"))
        assertTrue(game.bidPrices.all { it <= cMinus.highestBid }, "bids: ${game.bidPrices}")
    }

    /** Remaining time of the rows unreadable (hasTimeLeft, but timeLeftSec = null). */
    class WithoutTime(val game: GameFake) : ScreenReader {
        override fun readScreen(): Screen {
            val b = game.readScreen()
            if (b.place != Place.MARKET) return b
            return b.copy(rows = b.rows.map { it.copy(timeLeftSec = null) })
        }
    }

    /**
     * Nov 11 (implementing the review): the bot no longer bids at all without a readable remaining time ("never guess"). So
     * no bid without an end can come about that "goal planned" would wait for forever. The original review asked for
     * "stops" here – that matched the other approach (bid anyway, estimate the end). With "do not bid" the one auction
     * ends after 30 s, the list is empty afterwards, and the bot keeps looking for new ones (no silent waiting). So the
     * check is: no bid, no "goal planned". If the remaining times stay unreadable, it stops (next test).
     */
    @Test
    fun `rule without time limit, remaining time unreadable - goal 1 reached, bot quietFor waits forever`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 30, 1, 1, 1)
        val rule = SearchRule("C-", 10, 20) // without "only last X min"
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(rule), StopCondition(goalCopies = 1), WithoutTime(game), logger = { log += "  log: $it" })
        runSteps(bot, game, 3000, log = log)
        println(log.takeLast(8).joinToString("\n"))
        println("Time: ${game.current}, bids ${game.bidPrices}, bought ${bot.bids.boughtCopies}, in front ${bot.bids.frontOpen()}")
        assertTrue(game.bidPrices.isEmpty(), "never bid without a readable remaining time: ${game.bidPrices}")
        assertTrue(log.none { it.contains("Goal planned") }, "never wait for a bid without an end")
        assertTrue(bot.bids.openBids() == 0)
    }

    @Test
    fun `remaining times stay unreadable - stop with a reason after 10 minutes instead of forever`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 3600, 1, 1, 1)
        game.row("C-", 16, 3700, 2, 2, 2)
        val rule = SearchRule("C-", 10, 20)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(rule), StopCondition(goalCopies = 1), WithoutTime(game), logger = { log += "  log: $it" })
        runSteps(bot, game, 5000, log = log)
        assertTrue(game.bidPrices.isEmpty(), "${game.bidPrices}")
        assertTrue(log.any { it == "DONE TIME_LEFT_UNREADABLE" }, log.takeLast(5).joinToString("\n"))
        assertTrue(StopReason.TIME_LEFT_UNREADABLE.locks)
    }
}
