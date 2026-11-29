package io.github.hustlebot.ihauctionbot.core.report

import io.github.hustlebot.ihauctionbot.core.Action
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.StopReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Nov 11: flight recorder – every run recorded (images + what the bot did). */
class FlightRecorderTest {

    private fun e(ms: Long, bytes: Long = 100_000, picture: Boolean = true) =
        FlightEntry(ms, if (picture) FlightRecorderNames.imageBase(ms) else null, if (picture) bytes else 0, "MARKET", "WAIT")

    @Test
    fun `ring - only the last 3 minutes, newest win, order old to new`() {
        val allEntries = (0L..400_000L step 400).map { e(it) }
        val b = FlightRecorderRules.keep(allEntries)
        assertEquals(400_000L, b.last().timeMs)
        assertTrue(b.first().timeMs >= 400_000L - FlightRecorderRules.MAX_AGE_MS)
        assertEquals(b.sortedBy { it.timeMs }, b)
        // 40 MB limit: at 1 MB per image at most 40 images.
        val large = (0L..60_000L step 400).map { e(it, bytes = 1024L * 1024) }
        val g = FlightRecorderRules.keep(large)
        assertEquals(40, g.size)
        assertEquals(60_000L, g.last().timeMs)
    }

    @Test
    fun `report - short only the last minute up to 8 MB, otherwise 3 minutes up to 25 MB, a further limit only the list`() {
        val allEntries = (0L..180_000L step 400).map { e(it, bytes = 100_000) }
        val short = FlightRecorderRules.forReport(allEntries, short = true)
        assertTrue(short.first().timeMs >= 180_000L - FlightRecorderRules.SHORT_AGE_MS)
        assertTrue(short.sumOf { it.bytes } <= FlightRecorderRules.SHORT_MAX_BYTES)
        val long = FlightRecorderRules.forReport(allEntries, short = false)
        assertEquals(allEntries.size, long.size, "all lines of the 3 minutes")
        assertTrue(long.sumOf { it.bytes } <= FlightRecorderRules.MAX_REPORT_BYTES)
        assertEquals(180_000L, long.last { it.file != null }.timeMs, "the newest images")
        assertTrue(long.first().file == null, "the oldest only as a line")
        assertEquals(long, FlightRecorderRules.forReport(allEntries, short = false, bound = Long.MAX_VALUE))
        // A further limit: only what fits – 0: only the list.
        val little = FlightRecorderRules.forReport(allEntries, short = false, bound = 1_000_000)
        assertTrue(little.sumOf { it.bytes } <= 1_000_000)
        val nothing = FlightRecorderRules.forReport(allEntries, short = false, bound = 0)
        assertTrue(nothing.all { it.file == null && it.bytes == 0L })
        assertEquals(allEntries.size, nothing.size)
    }

    @Test
    fun `names - only the CSV in the report folder, the images in the subfolder`() {
        assertEquals("f_000012750", FlightRecorderNames.imageBase(12_750))
        assertTrue(FlightRecorderNames.belongsTo(FlightRecorderNames.CSV))
        assertFalse(FlightRecorderNames.belongsTo("f_000012750.jpg"), "images only in the subfolder")
        assertTrue(FlightRecorderNames.isImageFile("f_000012750.jpg"))
        assertTrue(FlightRecorderNames.isImageFile("f_000012750.json"))
        for (wrong in listOf("../f_000012750.jpg", "f_12750.jpg", "f_000012750.png", "secret.properties")) {
            assertFalse(FlightRecorderNames.isImageFile(wrong), wrong)
            assertFalse(FlightRecorderNames.belongsTo(wrong), wrong)
        }
    }

    @Test
    fun `CSV - header, lines old to new, comma and quotes safe`() {
        val csv = FlightRecorderRules.csv(
            listOf(
                FlightEntry(800, null, 0, "SECONDARY_PASSWORD", "WAIT", reason = "privacy: no image"),
                FlightEntry(400, "f_000000400", 10, "MARKET", "TAP", 100, 200, 200, 400, "row \"B-\", 61 SG\nnew"),
            ),
        )
        val rows = csv.trimEnd().lines()
        assertEquals(FlightRecorderRules.CSV_HEADER, rows[0])
        assertEquals("400,f_000000400.jpg,MARKET,TAP,100,200,200,400,\"row \"\"B-\"\", 61 SG new\"", rows[1])
        assertEquals("800,,SECONDARY_PASSWORD,WAIT,,,,,privacy: no image", rows[2])
    }

    @Test
    fun `line - points on the screen and in reference pixels, swipe with target, never a password`() {
        val half = Screen(Place.MARKET, imageWidth = 1356, imageHeight = 610)
        val t = FlightRecorderRules.row(1000, "f_000001000", 5, half, Outcome.Act(Action.Tap(Spot(678, 305), "bid on row 1"), 450))
        assertEquals("TAP", t.botAction)
        assertEquals(678, t.x)
        assertEquals(1356, t.refX)
        assertEquals(610, t.refY)
        assertTrue(t.reason.contains("bid on row 1") && t.reason.contains("450 ms"))

        val w = FlightRecorderRules.row(
            2000, null, 0, half,
            Outcome.Act(Action.Swipe(Spot(678, 540), Spot(678, 260), 900, "further down", holdMs = 250), 1250),
        )
        assertEquals("SWIPE", w.botAction)
        assertTrue(w.reason.contains("678/260 (ref 1356/520)"), w.reason)

        val pw = FlightRecorderRules.row(3000, null, 0, Screen(Place.SECONDARY_PASSWORD), Outcome.Act(Action.EnterPassword(Spot(1356, 630), "enter secondary password"), 300))
        assertEquals("SECONDARY_PASSWORD", pw.botAction)
        assertNull(pw.file)

        val waitAction = FlightRecorderRules.row(4000, null, 0, null, Outcome.Wait("message over the list", 300))
        assertEquals("NOT_READ", waitAction.place)
        assertEquals("message over the list · 300 ms", waitAction.reason)
        assertEquals("STOP", FlightRecorderRules.row(5000, null, 0, null, Outcome.Done(StopReason.TIME_REACHED)).botAction)
        assertEquals("NO_RESULT", FlightRecorderRules.row(6000, null, 0, null, null).botAction)
    }

    @Test
    fun `events - at most once in 10 minutes, ones that did not start do not count`() {
        val b = FlightEventThrottle()
        assertTrue(b.allowed(0))
        assertFalse(b.allowed(60_000))
        assertFalse(b.allowed(599_999))
        assertTrue(b.allowed(600_000))
        b.takeBack(600_000)
        assertTrue(b.allowed(600_001), "the last one did not even start")
    }
}
