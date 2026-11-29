package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Nov 9: "Turn IH off completely" needs a second tap (without an extra window). */
class DoubleTapTest {

    @Test
    fun `first tap only asks, second tap in time carries it out`() {
        val z = DoubleTap(5_000)
        assertFalse(z.waits(0))
        assertFalse(z.performTap(1_000), "first tap: only ask")
        assertTrue(z.waits(1_000))
        assertTrue(z.waits(6_000))
        assertTrue(z.performTap(3_000), "second tap after 2 s: carry it out")
        assertFalse(z.waits(3_000), "then start over")
        assertFalse(z.performTap(3_500), "next tap asks again")
    }

    @Test
    fun `too late - counts as a first tap again`() {
        val z = DoubleTap(5_000)
        z.performTap(0)
        assertFalse(z.waits(5_001))
        assertFalse(z.performTap(5_001), "after more than 5 s: only ask again")
        assertTrue(z.performTap(6_000))
    }

    @Test
    fun `cancel - nothing happens on the next tap`() {
        val z = DoubleTap(5_000)
        z.performTap(0)
        z.cancel()
        assertFalse(z.waits(100))
        assertFalse(z.performTap(200))
    }

    @Test
    fun `clock jumps back - never carry it out by accident`() {
        val z = DoubleTap(5_000)
        z.performTap(10_000)
        assertFalse(z.waits(9_000))
        assertFalse(z.performTap(9_000))
    }
}
