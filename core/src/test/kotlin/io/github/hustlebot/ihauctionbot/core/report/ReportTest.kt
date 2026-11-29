package io.github.hustlebot.ihauctionbot.core.report

import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.GameButton
import io.github.hustlebot.ihauctionbot.core.Message
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.SearchRule
import io.github.hustlebot.ihauctionbot.core.Sign
import io.github.hustlebot.ihauctionbot.core.Row
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.LocalTime

/** Nov 9: error reports – names, JSON, privacy, detecting a stuck bot. */
class ReportTest {

    @Test
    fun `folder and file names, only report files`() {
        val o = ReportNames.folder(LocalDateTime.of(2026, 11, 9, 17, 53, 20))
        assertEquals("Report-2026-11-09_17-53-20", o)
        assertTrue(ReportNames.isReportFolder(o))
        assertFalse(ReportNames.isReportFolder("../Report-2026-11-09_17-53-20"))
        assertFalse(ReportNames.isReportFolder("Other-2026-11-09_17-53-20"))
        val b = ReportNames.imageBase(3, LocalTime.of(17, 53, 7, 120_000_000))
        assertEquals("image_03_175307_120", b)
        assertTrue(ReportNames.belongsToReport("$b.jpg"))
        assertTrue(ReportNames.belongsToReport("$b.json"))
        assertTrue(ReportNames.belongsToReport("info.txt"))
        assertTrue(ReportNames.belongsToReport("log.txt"))
        for (foreign in listOf("secret.xml", "settings.xml", "log.alt.txt", "../info.txt", "image_03_175307_120.png", "image.jpg")) {
            assertFalse(ReportNames.belongsToReport(foreign), foreign)
        }
    }

    @Test
    fun `JSON for recognition - with rows, buttons and special characters clean`() {
        val s = Screen(
            Place.BID, sg = 5742, currentBidValue = 53, notice = Message(1100),
            buttons = mapOf(GameButton.BID to Spot(1641, 681), GameButton.CLOSE to Spot(2105, 108)),
            rows = listOf(Row(314, 53, null, 120, true, listOf(3151, null, 38), Sign.CLOCK, false, 'B', Spot(1356, 374))),
        )
        val j = ReportJson.screen(s, LocalTime.of(17, 53, 7), "Bid for 54 SG \"fast\"\n")
        assertTrue(j.startsWith("{") && j.endsWith("}"))
        assertTrue(j.contains("\"ort\":\"BID\""))
        assertTrue(j.contains("\"currentBidValue\":53"))
        assertTrue(j.contains("\"BID\":[1641,681]"))
        assertTrue(j.contains("\"message\":{\"width\":1100,\"short\":true}"))
        assertTrue(j.contains("\"values\":[3151,null,38]"))
        assertTrue(j.contains("\"sign\":\"CLOCK\""))
        assertTrue(j.contains("\\\"fast\\\"\\n"), "quotes and line break escaped")
        assertEquals(j.count { it == '{' }, j.count { it == '}' })
    }

    @Test
    fun `privacy - never the password window, never shortly after typing it`() {
        assertFalse(ReportPrivacy.imageAllowed(Place.SECONDARY_PASSWORD, 1_000_000, 0))
        assertFalse(ReportPrivacy.imageAllowed(Place.MARKET, 1_000, 1_000 + ReportPrivacy.AFTER_PASSWORD_MS))
        assertTrue(ReportPrivacy.imageAllowed(Place.MARKET, 70_000, 60_000))
        assertTrue(ReportPrivacy.imageAllowed(Place.BID, 70_000, 0))
    }

    @Test
    fun `stuck - 45 seconds without on action on the same screen, at most every 10 minutes`() {
        val h = Stall()
        h.start(0)
        assertFalse(h.inspect(1_000, Place.BID, false))
        assertFalse(h.inspect(40_000, Place.BID, false))
        assertTrue(h.inspect(47_000, Place.BID, false), "45 s without an action")
        assertFalse(h.inspect(100_000, Place.BID, false), "not again right away")
        assertFalse(h.inspect(300_000, Place.BID, false), "not again within 10 minutes")
        assertTrue(h.inspect(700_000, Place.BID, false), "again after 10 minutes")
    }

    @Test
    fun `stuck - on action, a different screen or waiting on purpose do not count`() {
        val h = Stall()
        h.start(0)
        h.inspect(1_000, Place.MARKET, false)
        h.acted(30_000)
        assertFalse(h.inspect(60_000, Place.MARKET, false), "tapped 30 s ago")
        assertFalse(h.inspect(70_000, Place.MY_BIDS, false), "different screen → clock starts over")
        assertFalse(h.inspect(110_000, Place.MY_BIDS, true), "waiting on purpose (e.g. 50 bids)")
        assertFalse(h.inspect(150_000, Place.MY_BIDS, false), "only 40 s since the waiting on purpose")
        assertTrue(h.inspect(160_000, Place.MY_BIDS, false))
    }

    @Test
    fun `image buffer - only the last ones`() {
        val p = ImageBuffer<Int>(3)
        for (i in 1..5) p.addition(i)
        assertEquals(listOf(3, 4, 5), p.allEntries())
        assertEquals(3, p.itemSize)
        p.clearAll()
        assertEquals(0, p.itemSize)
    }

    @Test
    fun `info - settings without secrets, only yes or no`() {
        fun info(extra: List<String>) = ReportText.info(
            stamp = LocalDateTime.of(2026, 11, 9, 17, 53, 20), reason = "by hand", version = "1.8", device = "motorola edge 60 fusion",
            android = "15", rules = listOf(SearchRule("B-", 10, 60, maxTimeLeftMin = 5)), goalCopies = 20, endAt = LocalTime.of(7, 0),
            sgBudget = 2000, screenKeepOn = true, screenDark = false, hasSecondaryPassword = true,
            state = "Running · 3 of 20 copies", extra = extra,
        )
        val t = info(emptyList())
        assertTrue(t.contains("App version: 1.8"))
        assertTrue(t.contains("Rule 1: B-: filter 10–60"))
        assertTrue(t.contains("SG budget: 2000 SG"))
        assertTrue(t.contains("Secondary password saved: yes"))
        assertTrue(t.trimEnd().endsWith("Status: Running · 3 of 20 copies"))
        // Nov 22: extra lines of the build go below the secondary password, in the "Settings:" part.
        val withAction = info(listOf("Extra saved: no"))
        assertTrue(withAction.contains("  Secondary password saved: yes\n  Extra saved: no\n\nStatus:"), withAction)
    }

    // Nov 9 (field test 1.9): learning images of unreadable numbers in the subfolder learnDigits/.
    @Test
    fun `learning images - safe names in the subfolder, nothing else`() {
        val n = ReportNames.learnImage(LocalTime.of(17, 53, 7, 120_000_000), "price", "z676_3074-3169-24", null)
        assertEquals("learnDigits/175307_120_price_z676_3074-3169-24.png", n)
        assertTrue(ReportNames.belongsToReport(n))
        val withExpectation = ReportNames.learnImage(LocalTime.of(9, 0), "currentBidValue", "bid-window", "47")
        assertTrue(withExpectation.endsWith("_currentBidValue_bid-window_expected-47.png"), withExpectation)
        // Dangerous characters are replaced – never a path upwards or into another folder.
        val malicious = ReportNames.learnImage(LocalTime.of(9, 0), "../x", "a/../../b c", "1/2")
        assertTrue(ReportNames.belongsToReport(malicious), malicious)
        assertFalse(malicious.removePrefix("learnDigits/").contains('/'), malicious)
        assertFalse(malicious.contains(".."), malicious)
        for (wrong in listOf("learnDigits/../info.txt", "learnDigits/x.jpg", "other/x.png", "learnDigits/a/b.png", "learnDigits/..png")) {
            assertFalse(ReportNames.belongsToReport(wrong), wrong)
        }
    }

    @Test
    fun `saved screenshots (no longer in the gallery) belong to the report, nothing else in their folder`() {
        val n = ReportNames.savedImage("buyout", java.time.LocalDateTime.of(2026, 11, 22, 17, 45, 1, 250_000_000))
        assertEquals("buyout_20261122_174501_250.png", n)
        assertTrue(ReportNames.isSavedImage(n))
        assertTrue(ReportNames.belongsToReport("saved/$n"))
        assertTrue(ReportNames.savedImage("../x", java.time.LocalDateTime.of(2026, 1, 2, 3, 4)).startsWith("unsure_"))
        assertFalse(ReportNames.belongsToReport(n), "only in its subfolder")
        for (wrong in listOf("saved/../info.txt", "saved/x.png", "saved/secret_20261122_174501_250.png",
            "saved/a/unsure_20261122_174501_250.png", "saved/unsure_20261122_174501_250.jpg")) {
            assertFalse(ReportNames.belongsToReport(wrong), wrong)
        }
    }

    @Test
    fun `JSON for recognition - covered rows and unreadable numbers`() {
        val s = Screen(
            Place.MARKET,
            rows = listOf(Row(495, null, null, null, false, listOf(null, null, null), Sign.NONE, false, null, Spot(1356, 555), covered = true)),
            notice = Message(1224, 537, 681),
            unreadable = listOf(io.github.hustlebot.ihauctionbot.core.UnreadableNumber("price", 1856, 700, 2010, 744, "z676_3074-3169-24")),
        )
        val j = ReportJson.screen(s, LocalTime.of(12, 0), null)
        assertTrue(j.contains("\"covered\":true"), j)
        assertTrue(j.contains("\"unreadable\":[{\"field\":\"price\",\"context\":\"z676_3074-3169-24\",\"area\":[1856,700,2010,744]}]"), j)
    }
}
