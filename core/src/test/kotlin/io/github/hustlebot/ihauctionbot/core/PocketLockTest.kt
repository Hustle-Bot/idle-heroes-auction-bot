package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Nov 11: pocket mode – unlock only by holding for 3 s AND then tapping "Unlock" within 5 s. */
class PocketLockTest {

    private fun blocked() = PocketLock().apply { switchOn() }

    @Test
    fun `off - nothing happens, pressing the button changes nothing`() {
        val s = PocketLock()
        assertFalse(s.on)
        s.buttonPressed(0)
        s.inspect(10_000)
        assertEquals(PocketLock.State.OFF, s.condition)
        assertFalse(s.unlockTapped(10_000), "nothing to unlock")
    }

    @Test
    fun `hold 3 s, then tap Unlock within 5 s - unlocked`() {
        val s = blocked()
        s.buttonPressed(1_000)
        assertFalse(s.showsUnlock(3_999), "only after 3 seconds")
        assertTrue(s.showsUnlock(4_000), "after holding for 3 seconds Unlock appears")
        s.buttonReleased(4_200)
        assertTrue(s.showsUnlock(4_200), "released after 3 s – Unlock stays")
        assertTrue(s.unlockTapped(8_500))
        assertEquals(PocketLock.State.OFF, s.condition)
        assertFalse(s.on)
    }

    @Test
    fun `released after the time is up without a check in between - quietFor counts as held for 3 s`() {
        val s = blocked()
        s.buttonPressed(0)
        s.buttonReleased(3_500)
        assertEquals(PocketLock.State.ASKING, s.condition)
        assertTrue(s.unlockTapped(4_000))
    }

    @Test
    fun `held too briefly - stays locked, tapping Unlock does not help`() {
        val s = blocked()
        s.buttonPressed(0)
        s.buttonReleased(2_900)
        assertEquals(PocketLock.State.BLOCKED, s.condition)
        assertFalse(s.showsUnlock(10_000))
        assertFalse(s.unlockTapped(3_100))
        assertTrue(s.on)
    }

    @Test
    fun `Unlock too late (after 5 s) - locked again, start over`() {
        val s = blocked()
        s.buttonPressed(0)
        assertTrue(s.showsUnlock(3_000))
        s.buttonReleased(3_100)
        assertFalse(s.showsUnlock(8_001), "Unlock disappears after 5 seconds")
        assertFalse(s.unlockTapped(8_100))
        assertEquals(PocketLock.State.BLOCKED, s.condition)
        // Starting over works again.
        s.buttonPressed(10_000)
        s.inspect(13_000)
        assertTrue(s.unlockTapped(13_500))
    }

    @Test
    fun `only tapping Unlock (without holding) or only normal taps - stays locked`() {
        val s = blocked()
        assertFalse(s.unlockTapped(100))
        // Many short taps on the IH button (as in the pocket).
        var t = 0L
        repeat(50) {
            s.buttonPressed(t)
            s.buttonReleased(t + 200)
            t += 500
        }
        assertEquals(PocketLock.State.BLOCKED, s.condition)
        assertFalse(s.unlockTapped(t))
    }

    @Test
    fun `slipped while holding - does not count`() {
        val s = blocked()
        s.buttonPressed(0)
        s.buttonSlipped(1_000)
        assertFalse(s.showsUnlock(5_000))
        s.buttonReleased(5_000)
        assertEquals(PocketLock.State.BLOCKED, s.condition)
    }

    @Test
    fun `while Unlock is visible, pressing again changes nothing`() {
        val s = blocked()
        s.buttonPressed(0)
        s.inspect(3_000)
        s.buttonPressed(4_000)
        s.buttonReleased(4_100)
        assertEquals(PocketLock.State.ASKING, s.condition)
        assertTrue(s.unlockTapped(7_000))
    }

    @Test
    fun `turning on after unlocking - locked again`() {
        val s = blocked()
        s.buttonPressed(0)
        s.inspect(3_000)
        assertTrue(s.unlockTapped(3_500))
        s.switchOn()
        assertEquals(PocketLock.State.BLOCKED, s.condition)
        assertFalse(s.unlockTapped(3_600))
    }
}

/** Nov 11: open the shield briefly for the bot's gestures and then close it again safely. */
class ShieldPassthroughTest {

    @Test
    fun `one gesture - open, close, locked again`() {
        val d = ShieldPassthrough()
        val (id, nowOn) = d.openNow()
        assertTrue(nowOn)
        assertTrue(d.permeable)
        assertTrue(d.closer(id), "last gesture done → lock")
        assertFalse(d.permeable)
        assertFalse(d.closer(id), "twice (report + emergency) does no harm")
    }

    @Test
    fun `overlapping gestures - lock only when all are done`() {
        val d = ShieldPassthrough()
        val (a, aOpen) = d.openNow()
        val (b, bOpen) = d.openNow()
        assertTrue(aOpen)
        assertFalse(bOpen, "already open")
        assertFalse(d.closer(a), "b is still running")
        assertTrue(d.permeable)
        assertTrue(d.closer(b))
        assertFalse(d.permeable)
    }

    @Test
    fun `stuck gestures - lead time gets longer, stop after 5 times`() {
        val d = ShieldPassthrough()
        assertEquals(60L, d.leadMs)
        // Nov 12 (field test 1.30): after the gesture first 250 ms, longer when a tap got stuck.
        assertEquals(250L, d.afterRunMs)
        assertFalse(d.swallowed())
        assertEquals(120L, d.leadMs)
        assertEquals(500L, d.afterRunMs)
        assertFalse(d.swallowed())
        assertFalse(d.swallowed())
        assertEquals(ShieldPassthrough.MAX_LEAD_MS, d.leadMs)
        assertEquals(ShieldPassthrough.MAX_TRAILING_MS, d.afterRunMs)
        assertFalse(d.swallowed())
        assertTrue(d.swallowed(), "five times – the taps are not getting through")
    }

    @Test
    fun `forget - nothing open any more`() {
        val d = ShieldPassthrough()
        val (id, _) = d.openNow()
        d.forget()
        assertFalse(d.permeable)
        assertFalse(d.closer(id))
    }
}
