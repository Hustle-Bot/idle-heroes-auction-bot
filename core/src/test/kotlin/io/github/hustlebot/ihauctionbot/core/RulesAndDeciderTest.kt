package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RulesAndDeciderTest {

    private val cMinus = SearchRule("C-", 16, 18)
    private val button = Spot(500, 900)

    private fun offer(
        price: Int,
        typeName: String = "C-",
        quantity: Int = 1,
        isOwn: Boolean = false,
        outbid: Boolean = false,
        nextOne: Int? = null,
    ) = Offer("a1", typeName, quantity, price, ownBid = isOwn, outbid = outbid, nextPrice = nextOne, bidButton = button)

    @Test
    fun `rule only fits on enabled rule with the same copy`() {
        assertTrue(cMinus.fitsType("C-"))
        assertTrue(cMinus.fitsType(" c- "))
        assertFalse(cMinus.fitsType("C"))
        assertFalse(cMinus.copy(active = false).fitsType("C-"))
        assertFalse(SearchRule("C-", 20, 18).fitsType("C-"), "min price above max price is invalid")
    }

    @Test
    fun `limits are included`() {
        assertTrue(cMinus.allowed(16.0))
        assertTrue(cMinus.allowed(18.0))
        assertFalse(cMinus.allowed(15.0))
        assertFalse(cMinus.allowed(18.5))
    }

    @Test
    fun `bids on a matching C- copy`() {
        // current price 16 → bid costs 17 → fits into 16–18
        val e = Decider.decide(offer(16), listOf(cMinus), canBid = true)
        assertInstanceOf(Decision.PlaceBid::class.java, e)
        assertEquals(17, (e as Decision.PlaceBid).price)
    }

    @Test
    fun `shown next price takes priority`() {
        val e = Decider.decide(offer(16, nextOne = 18), listOf(cMinus), canBid = true)
        assertEquals(18, (e as Decision.PlaceBid).price)
    }

    @Test
    fun `too cheap or too expensive is skipped`() {
        assertInstanceOf(Decision.Skip::class.java, Decider.decide(offer(13), listOf(cMinus), true))
        assertInstanceOf(Decision.Skip::class.java, Decider.decide(offer(19), listOf(cMinus), true))
    }

    @Test
    fun `Nov 9 - rule numbers are the filter values, bid up to max price plus 1`() {
        val bMinus = SearchRule("B-", 10, 60)
        assertEquals(61, bMinus.highestBid)
        // Row shows 60 → the bot bids 61.
        val e = Decider.decide(offer(60, typeName = "B-"), listOf(bMinus), true)
        assertEquals(61, (e as Decision.PlaceBid).price)
        // Outbid at 61 → bidding again would cost 62 → let go.
        val l = Decider.decide(offer(61, typeName = "B-", isOwn = true, outbid = true), listOf(bMinus), true)
        assertInstanceOf(Decision.LetGo::class.java, l)
        assertTrue(bMinus.bidAllowed(61))
        assertFalse(bMinus.bidAllowed(62))
        assertFalse(bMinus.bidAllowed(10), "bid is at least min price + 1")
    }

    @Test
    fun `other copy is skipped`() {
        val e = Decider.decide(offer(16, typeName = "C"), listOf(cMinus), true)
        assertInstanceOf(Decision.Skip::class.java, e)
    }

    @Test
    fun `example from the field - bid 18, outbid at 19, bidding again would be 20 - let go`() {
        // Filter 16–18: rows up to 18 SG, bid at most 19.
        val e = Decider.decide(offer(19, isOwn = true, outbid = true), listOf(cMinus), true)
        assertInstanceOf(Decision.LetGo::class.java, e)
        val remaining = Decider.decide(offer(18, isOwn = true, outbid = true), listOf(cMinus), true)
        assertEquals(19, (remaining as Decision.Rebid).price)
    }

    @Test
    fun `outbid and the new price quietFor fits - bid again for price plus 1`() {
        val e = Decider.decide(offer(17, isOwn = true, outbid = true), listOf(cMinus), true)
        assertInstanceOf(Decision.Rebid::class.java, e)
        assertEquals(18, (e as Decision.Rebid).price)
    }

    @Test
    fun `I am already in front - do nothing`() {
        val e = Decider.decide(offer(17, isOwn = true, outbid = false), listOf(cMinus), true)
        assertInstanceOf(Decision.Skip::class.java, e)
    }

    @Test
    fun `limit full - wait instead of bidding`() {
        val e = Decider.decide(offer(16), listOf(cMinus), canBid = false)
        assertInstanceOf(Decision.Wait::class.java, e)
    }

    @Test
    fun `price per copy with several copies`() {
        // 5 copies, bid 85 → 17 per copy
        val e = Decider.decide(offer(84, quantity = 5), listOf(cMinus), true)
        assertInstanceOf(Decision.PlaceBid::class.java, e)
        // 5 copies, bid 95 → 19 per copy
        assertInstanceOf(Decision.Skip::class.java, Decider.decide(offer(94, quantity = 5), listOf(cMinus), true))
    }

    @Test
    fun `several rules - the matching one counts`() {
        val rules = listOf(cMinus, SearchRule("C", 20, 24))
        assertInstanceOf(Decision.PlaceBid::class.java, Decider.decide(offer(21, typeName = "C"), rules, true))
        assertInstanceOf(Decision.Skip::class.java, Decider.decide(offer(21, typeName = "C-"), rules, true))
    }

    // Nov 8: only auctions that end soon
    private val short = SearchRule("C-", 20, 24, maxTimeLeftMin = 5)

    private fun withTime(price: Int, remainingSec: Int?, isOwn: Boolean = false, outbid: Boolean = false) =
        offer(price, isOwn = isOwn, outbid = outbid).copy(timeLeftSec = remainingSec)

    @Test
    fun `auction ends soon - the bot bids`() {
        val e = Decider.decide(withTime(21, 4 * 60), listOf(short), canBid = true)
        assertEquals(22, (e as Decision.PlaceBid).price)
        assertInstanceOf(Decision.PlaceBid::class.java, Decider.decide(withTime(21, 5 * 60), listOf(short), true), "exactly 5 min still counts")
    }

    @Test
    fun `auction quietFor runs for a long time - do not bid`() {
        val e = Decider.decide(withTime(17, 95 * 60), listOf(short.copy(minPrice = 10)), canBid = true)
        assertInstanceOf(Decision.Skip::class.java, e)
        assertTrue((e as Decision.Skip).reason.contains("1 h 35 min"))
    }

    @Test
    fun `remaining time not readable - do not bid with a time limit, but do without one`() {
        assertInstanceOf(Decision.Skip::class.java, Decider.decide(withTime(21, null), listOf(short), true))
        assertInstanceOf(Decision.PlaceBid::class.java, Decider.decide(withTime(21, null), listOf(short.copy(maxTimeLeftMin = null)), true))
    }

    @Test
    fun `outbid with a long remaining time - do not let go, just wait`() {
        val e = Decider.decide(withTime(21, 30 * 60, isOwn = true, outbid = true), listOf(short), true)
        assertInstanceOf(Decision.Skip::class.java, e)
        val later = Decider.decide(withTime(21, 60, isOwn = true, outbid = true), listOf(short), true)
        assertEquals(22, (later as Decision.Rebid).price)
    }

    @Test
    fun `time limit 0 is invalid`() {
        assertFalse(short.copy(maxTimeLeftMin = 0).valid)
        assertTrue(short.valid)
    }
}
