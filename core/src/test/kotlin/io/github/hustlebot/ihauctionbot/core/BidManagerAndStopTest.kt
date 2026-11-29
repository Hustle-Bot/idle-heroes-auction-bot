package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class BidManagerAndStopTest {

    private val t0: Instant = LocalDateTime.of(2026, 11, 8, 23, 0).atZone(BERLIN).toInstant()

    private fun row(id: String, price: Int, stamp: Int?, sign: Sign = Sign.NONE, cross: Boolean = false): Row {
        val w = id.split("-").map { it.toInt() }
        return Row(0, price, null, stamp, stamp != null, w, sign, cross, 'C', Spot(1, 1))
    }

    @Test
    fun `own count is only approximate - it never blocks bidding (Nov 9)`() {
        val v = BidManager()
        v.myBidsRead(48, emptyList(), t0)
        v.bidPlaced("1-2-3", "C-", 21, 120, t0)
        v.bidPlaced("1-2-4", "C-", 21, 120, t0)
        v.bidPlaced("1-2-5", "C-", 21, 120, t0)
        assertEquals(51, v.ongoing, "for display")
        assertTrue(v.canBid, "only \"-7\" from the game locks")
        assertFalse(v.limitReported)
    }

    @Test
    fun `Nov 11 - entries in My Biddings count - new bids, bidding again, dismissing, counter`() {
        val v = BidManager()
        assertEquals(0, v.records, "unknown at the start = 0")
        v.bidPlaced("1-1-1", "B-", 31, 200, t0)
        v.bidPlaced("2-2-2", "B-", 32, 200, t0)
        assertEquals(2, v.records)
        v.seen(row("1-1-1", 33, 190, Sign.HAMMER), t0.plusSeconds(10))
        v.bidPlaced("1-1-1", "B-", 34, 190, t0.plusSeconds(10))
        assertEquals(2, v.records, "bidding again on a copy that is already in there does not count")
        v.myBidsRead(47, emptyList(), t0.plusSeconds(20))
        assertEquals(47, v.records, "counter from My Biddings applies")
        v.dismissed("2-2-2")
        assertEquals(46, v.records, "X pressed – one entry less")
        v.bidPlaced("2-2-2", "B-", 40, 100, t0.plusSeconds(30))
        assertEquals(47, v.records, "dismissed and bid again – back in there")
        v.bidPlaced("3-3-3", "B-", 31, 100, t0.plusSeconds(31))
        v.bidNotArrived("3-3-3", wasNew = true)
        assertEquals(47, v.records, "not arrived does not count")
        // Auction end: 1-1-1 (ends after 190 s) and 2-2-2 (100 s after the re-bid) are out – −1 each.
        v.evaluate(t0.plusSeconds(1000))
        assertEquals(45, v.records, "finished auctions drop out of My Biddings")
        v.entriesCounted(12)
        assertEquals(12, v.records)
        v.myBidsRead(null, emptyList(), t0.plusSeconds(1001))
        assertEquals(12, v.records, "unreadable counter changes nothing")
    }

    @Test
    fun `Nov 11 - 30 bids, 5 of them outbid - quietFor 30, only X or auction end count down`() {
        val v = BidManager()
        for (i in 1..30) v.bidPlaced("$i-$i-$i", "B-", 31, 600 + i, t0)
        assertEquals(30, v.records)
        // 5 outbid: with a hammer in the bidding list, with a red X in My Biddings – the number stays.
        for (i in 1..3) v.seen(row("$i-$i-$i", 32, 590, Sign.HAMMER), t0.plusSeconds(10))
        for (i in 4..5) v.seen(row("$i-$i-$i", 32, 590, cross = true), t0.plusSeconds(10))
        assertEquals(30, v.records, "outbid does NOT lower the number")
        // Bidding again on two of them: already in there → no new row.
        v.bidPlaced("1-1-1", "B-", 33, 590, t0.plusSeconds(11))
        v.bidPlaced("4-4-4", "B-", 33, 590, t0.plusSeconds(11))
        assertEquals(30, v.records, "bidding again does not count")
        // A new copy: +1.
        v.bidPlaced("99-99-99", "B-", 31, 5000, t0.plusSeconds(12))
        assertEquals(31, v.records)
        // Two red X pressed: −2.
        v.dismissed("2-2-2")
        v.dismissed("5-5-5")
        assertEquals(29, v.records)
        // All first 30 auctions end: the 28 that were still in there drop out (the dismissed ones not twice).
        v.evaluate(t0.plusSeconds(700))
        assertEquals(1, v.records, "only the new copy is still in there")
    }

    @Test
    fun `after -7 locked until the waiting time from My Biddings - a counter alone lifts nothing`() {
        val v = BidManager()
        v.limitMessage(t0)
        assertFalse(v.canBid, "status -7 means: the game says full")
        assertNull(v.bidAgainFrom, "first check in My Biddings")
        v.myBidsRead(47, emptyList(), t0.plusSeconds(5))
        assertFalse(v.canBid, "counter does not lift the lock")
        v.limitWaitUntil(t0.plusSeconds(100))
        assertFalse(v.limitWaitTimeOver(t0.plusSeconds(99)))
        assertFalse(v.canBid)
        assertTrue(v.limitWaitTimeOver(t0.plusSeconds(100)))
        assertTrue(v.canBid)
        assertNull(v.bidAgainFrom)
        assertFalse(v.limitWaitTimeOver(t0.plusSeconds(200)), "only once")
    }

    @Test
    fun `lift false alarm, certain or uncertain, emergency exit after 6 minutes without waiting time`() {
        val v = BidManager()
        v.limitMessage(t0, sure = false)
        assertFalse(v.limitSure)
        v.liftLimit()
        assertTrue(v.canBid)
        v.limitMessage(t0)
        assertTrue(v.limitSure)
        // My Biddings did not work (no waiting time set) → emergency exit after 6 minutes.
        assertFalse(v.limitLockExpired(t0.plusSeconds(300)))
        assertTrue(v.limitLockExpired(t0.plusSeconds(361)))
        assertTrue(v.canBid)
        // With a waiting time set, the waiting time applies, not the emergency exit.
        v.limitMessage(t0)
        v.limitWaitUntil(t0.plusSeconds(500))
        assertFalse(v.limitLockExpired(t0.plusSeconds(400)))
        assertFalse(v.canBid)
    }

    @Test
    fun `next end of our own bids`() {
        val v = BidManager()
        assertNull(v.nextEnd(t0))
        v.bidPlaced("1-1-1", "C-", 21, 300, t0)
        v.bidPlaced("2-2-2", "C-", 21, 90, t0)
        v.bidPlaced("3-3-3", "C-", 21, null, t0)
        assertEquals(t0.plusSeconds(90), v.nextEnd(t0))
        assertEquals(t0.plusSeconds(300), v.nextEnd(t0.plusSeconds(95)), "already over does not count")
    }

    @Test
    fun `last in front after the end = bought, outbid = lost`() {
        val v = BidManager()
        v.bidPlaced("1-1-1", "C-", 22, 60, t0)
        v.bidPlaced("2-2-2", "C-", 23, 60, t0)
        v.seen(row("1-1-1", 22, 30, Sign.CLOCK), t0.plusSeconds(30))
        v.seen(row("2-2-2", 24, 30, Sign.HAMMER), t0.plusSeconds(30))
        assertTrue(v.evaluate(t0.plusSeconds(70)).isEmpty(), "decide only after the grace period")
        val texts = v.evaluate(t0.plusSeconds(85))
        assertEquals(2, texts.size)
        assertEquals(1, v.boughtCopies)
        assertEquals(22L, v.spentSg)
        assertEquals(1, v.lost)
        assertTrue(v.evaluate(t0.plusSeconds(200)).isEmpty(), "every auction counts only once")
    }

    @Test
    fun `red cross in My Biddings means outbid`() {
        val v = BidManager()
        v.bidPlaced("1-1-1", "C-", 22, 60, t0)
        v.myBidsRead(1, listOf(row("1-1-1", 23, 20, cross = true)), t0.plusSeconds(40))
        v.evaluate(t0.plusSeconds(100))
        assertEquals(0, v.boughtCopies)
        assertEquals(1, v.lost)
    }

    @Test
    fun `stop at number of copies`() {
        val s = StopCondition(goalCopies = 800)
        assertNull(s.inspect(799, t0, null))
        assertEquals(StopReason.GOAL_REACHED, s.inspect(800, t0, null))
    }

    @Test
    fun `end time before the start time means the next morning`() {
        val s = StopCondition(endAt = LocalTime.of(7, 0), zone = BERLIN)
        val end = s.endTime(t0)!!
        assertEquals(LocalDateTime.of(2026, 11, 9, 7, 0), end.atZone(BERLIN).toLocalDateTime())
        assertNull(s.inspect(0, end.minusSeconds(1), end))
        assertEquals(StopReason.TIME_REACHED, s.inspect(0, end, end))
    }

    @Test
    fun `end time on the same day`() {
        val s = StopCondition(endAt = LocalTime.of(23, 30), zone = BERLIN)
        val start = LocalDateTime.of(2026, 11, 8, 22, 0).atZone(BERLIN).toInstant()
        assertEquals(LocalDateTime.of(2026, 11, 8, 23, 30), s.endTime(start)!!.atZone(BERLIN).toLocalDateTime())
    }

    @Test
    fun `the end time is meant in the given time zone (on the phone the device's zone)`() {
        val start = LocalDateTime.of(2026, 11, 8, 22, 0).atZone(BERLIN).toInstant()
        val tokyo = ZoneId.of("Asia/Tokyo")
        val s = StopCondition(endAt = LocalTime.of(7, 0), zone = tokyo)
        assertEquals(LocalTime.of(7, 0), s.endTime(start)!!.atZone(tokyo).toLocalTime())
        assertEquals(ZoneId.systemDefault(), StopCondition().zone)
    }

    @Test
    fun `whichever comes first - copies or end time`() {
        val s = StopCondition(goalCopies = 800, endAt = LocalTime.of(7, 0), zone = BERLIN)
        val end = s.endTime(t0)
        val atNight = LocalDateTime.of(2026, 11, 9, 3, 0).atZone(BERLIN).toInstant()
        assertEquals(StopReason.GOAL_REACHED, s.inspect(800, atNight, end))
        val morning = LocalDateTime.of(2026, 11, 9, 7, 0).atZone(BERLIN).toInstant()
        assertEquals(StopReason.TIME_REACHED, s.inspect(500, morning, end))
    }

    @Test
    fun `without goal and without end time it keeps running`() {
        val s = StopCondition()
        assertNull(s.inspect(10_000, t0, s.endTime(t0)))
    }

    @Test
    fun `every stop locks the phone - only a stop by hand or from outside does not`() {
        // Nov 11: lock the phone on every stop (the bot runs unattended), except by hand.
        // Stops from outside (screen off, touched, emergency stop, game not in front): the app decides about those.
        val fromOutside = setOf(
            StopReason.BY_HAND, StopReason.SCREEN_OFF, StopReason.TOUCHED, StopReason.EMERGENCY_STOP, StopReason.GAME_NOT_IN_FRONT,
        )
        fromOutside.forEach { assertFalse(it.locks, "$it") }
        StopReason.entries.filter { it !in fromOutside }.forEach { assertTrue(it.locks, "$it does not lock") }
    }
}
