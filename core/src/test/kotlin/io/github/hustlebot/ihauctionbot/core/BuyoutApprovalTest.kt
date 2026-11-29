package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Nov 23: buyout only where the build offers it (the public app does not, until it is tested in the real game). */
class BuyoutApprovalTest {

    @Test
    fun `buyout only if the build offers it and the player switched it on`() {
        assertTrue(BuyoutApproval.effective(released = true, switchedOn = true))
        assertFalse(BuyoutApproval.effective(released = true, switchedOn = false))
        assertFalse(BuyoutApproval.effective(released = false, switchedOn = true), "saved or restored setting does not count")
        assertFalse(BuyoutApproval.effective(released = false, switchedOn = false))
    }

    @Test
    fun `the bot gets the rules without max buyout where the build does not offer it - the saved rules stay`() {
        val saved = listOf(SearchRule("C-", 10, 20, buyoutMax = 30), SearchRule("B", 30, 40))
        assertEquals(saved, BuyoutApproval.rulesForRun(saved, released = true))
        val session = BuyoutApproval.rulesForRun(saved, released = false)
        assertEquals(listOf(null, null), session.map { it.buyoutMax })
        assertEquals(saved.map { it.copy(buyoutMax = null) }, session, "everything else unchanged")
        assertEquals(30, saved[0].buyoutMax, "the saved rule keeps its max buyout")
        assertFalse(session[0].toString().contains("buyout"), "nothing about buyout in the log")
    }

    @Test
    fun `the rule text shows the max buyout only where the build offers buyout`() {
        assertEquals(" · buyout up to 15 SG", BuyoutApproval.ruleText(15, released = true))
        assertEquals("", BuyoutApproval.ruleText(null, released = true))
        assertEquals("", BuyoutApproval.ruleText(15, released = false), "kept in the settings, but not shown")
    }
}
