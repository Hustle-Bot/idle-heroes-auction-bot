package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 23: another driver ([Driver]) inside the bidding bot's safety frame – the frame stays: tap lock, stale screenshots,
 * reload gap, unknown screens; the driver's own lock sees every action (also the bot's own reconnect Confirm).
 */
class DriverTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 23, 20, 0).atZone(BERLIN).toInstant()

    /** Shows the screens one after the other (the last one stays). */
    private class Reader(vararg screens: Screen) : ScreenReader {
        val queue = ArrayDeque(screens.toList())
        var current: Screen = queue.first()
        override fun readScreen(): Screen {
            if (queue.isNotEmpty()) current = queue.removeFirst()
            return current
        }
    }

    /** A driver that taps what [plan] says and records what it was asked. */
    private class Probe(
        val plan: (Screen) -> Outcome,
        val knows: (Screen) -> Outcome? = { null },
        val forbids: (Action) -> String? = { null },
    ) : Driver {
        override val name = "probe"
        val seen = ArrayList<Place>()
        val blockedAsked = ArrayList<Action>()
        var newOne = 0
        override fun act(picture: Screen, current: Instant, steady: Boolean): Outcome {
            seen += picture.place
            return plan(picture)
        }
        override fun unknown(picture: Screen, current: Instant, steady: Boolean): Outcome? = knows(picture)
        override fun lock(botAction: Action, picture: Screen): String? {
            blockedAsked += botAction
            return forbids(botAction)
        }
        override fun restart() {
            newOne++
        }
    }

    private val market = Screen(
        Place.MARKET,
        buttons = mapOf(GameButton.REFRESH to Spot(1688, 231), GameButton.FILTER to Spot(2180, 231)),
        sorting = Sorting.RANK,
    )

    private fun bot(reader: ScreenReader, driver: Driver?, rules: List<SearchRule> = emptyList(), reconnect: Int = 0, log: MutableList<String> = ArrayList()) =
        AuctionBot(rules, StopCondition(), reader, logger = { log += it }, maxReconnects = reconnect, driver = driver)

    @Test
    fun `without a driver nothing changes - no rule means stop`() {
        val e = bot(Reader(market), null).step(start)
        assertEquals(Outcome.Done(StopReason.NO_RULE), e)
    }

    @Test
    fun `with a driver no rule is needed - the driver decides and its tap goes out`() {
        val log = ArrayList<String>()
        val probe = Probe({ Outcome.Act(Action.Tap(Spot(400, 600), "probe tap"), 500) })
        val e = bot(Reader(market), probe, log = log).step(start)
        assertEquals(Outcome.Act(Action.Tap(Spot(400, 600), "probe tap"), 500), e)
        assertEquals(listOf(Place.MARKET), probe.seen)
        assertEquals(1, probe.blockedAsked.size, "the driver's lock saw the tap")
        assertTrue(log.any { it.contains("Start: probe") }, log.toString())
    }

    @Test
    fun `the tap lock stays - a driver tap into the top bar is held back`() {
        val probe = Probe({ Outcome.Act(Action.Tap(Spot(2400, 60), "into the purchase bar"), 500) })
        val e = bot(Reader(market), probe).step(start)
        assertTrue(e is Outcome.Wait && e.reason.contains("Tap locked"), "$e")
    }

    @Test
    fun `the driver's own lock refuses - the bot stops and taps nothing`() {
        val probe = Probe(
            plan = { Outcome.Act(Action.Tap(Spot(1641, 682), "Bid"), 500) },
            forbids = { if (it.reason == "Bid") "read-only mode" else null },
        )
        val b = bot(Reader(market), probe)
        assertEquals(Outcome.Done(StopReason.DRIVER_LOCK), b.step(start))
        assertEquals(Outcome.Done(StopReason.DRIVER_LOCK), b.step(start.plusSeconds(1)))
        assertEquals(1, b.blockedTaps)
    }

    @Test
    fun `the lock also sees the bot's own paths - Confirm after Lost connection`() {
        val gone = Screen(Place.CONNECTION_LOST, buttons = mapOf(GameButton.CONFIRM to Spot(1356, 760)))
        val probe = Probe(plan = { Outcome.Wait("look", 1000) }, forbids = { if (it.reason.startsWith("Confirm")) "no Confirm" else null })
        val b = bot(Reader(gone), probe, reconnect = 5)
        var t = start
        var e: Outcome = Outcome.Paused
        repeat(200) {
            e = b.step(t)
            if (e is Outcome.Done) return@repeat
            t = t.plusMillis((e as? Outcome.Wait)?.ms ?: 1000)
        }
        assertEquals(Outcome.Done(StopReason.DRIVER_LOCK), e)
        assertTrue(probe.seen.isEmpty(), "the driver itself was never asked on that dialog")
    }

    @Test
    fun `stale screenshot - after the driver's tap the same picture is not acted on`() {
        val probe = Probe({ Outcome.Act(Action.Tap(Spot(400, 600), "probe tap"), 500) })
        val b = bot(Reader(market, market), probe)
        assertTrue(b.step(start) is Outcome.Act)
        val e = b.step(start.plusMillis(700))
        assertTrue(e is Outcome.Wait && e.reason.contains("before the last tap"), "$e")
        assertEquals(1, probe.seen.size, "the driver was not asked on the old picture")
    }

    @Test
    fun `reload gap - a second refresh within 5 s is held back`() {
        val market2 = market.copy(rows = listOf(Row(314, 12, null, 100, true, listOf(1, 2, 3), Sign.NONE, performTap = Spot(1356, 374))))
        val probe = Probe({ Outcome.Act(Action.Tap(it.button(GameButton.REFRESH)!!, "refresh"), 500) })
        val b = bot(Reader(market, market2), probe)
        assertTrue(b.step(start) is Outcome.Act)
        val e = b.step(start.plusMillis(1500))
        assertTrue(e is Outcome.Wait && e.reason.contains("too early"), "$e")
    }

    @Test
    fun `unknown screen - the driver may know it, otherwise tap nothing as before`() {
        val foreign = Screen.UNKNOWN
        val knows = Probe(plan = { Outcome.Wait("x", 1000) }, knows = { Outcome.Act(Action.Tap(Spot(80, 640), "close"), 500) })
        assertEquals(Outcome.Act(Action.Tap(Spot(80, 640), "close"), 500), bot(Reader(foreign), knows).step(start))

        val doesNotKnow = Probe(plan = { Outcome.Wait("x", 1000) })
        val e = bot(Reader(foreign), doesNotKnow).step(start)
        assertTrue(e is Outcome.Unsure, "$e")
        assertTrue(doesNotKnow.seen.isEmpty())
        assertTrue(doesNotKnow.blockedAsked.isEmpty())
    }

    @Test
    fun `long loading screen - the driver is told to start again`() {
        val load = Screen(Place.LOADING)
        val probe = Probe({ Outcome.Wait("look", 1000) })
        val reader = Reader(*Array(80) { load }, market)
        val b = bot(reader, probe)
        var t = start
        repeat(81) {
            val e = b.step(t)
            t = t.plusMillis(((e as? Outcome.Wait)?.ms ?: (e as? Outcome.Unsure)?.ms ?: 1000).coerceAtLeast(1000))
        }
        assertEquals(1, probe.newOne)
        assertNull(probe.seen.firstOrNull { it != Place.MARKET })
    }
}
