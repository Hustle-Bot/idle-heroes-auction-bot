package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Action
import io.github.hustlebot.ihauctionbot.core.AuctionBot
import io.github.hustlebot.ihauctionbot.core.BERLIN
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.StopCondition
import io.github.hustlebot.ihauctionbot.core.SearchRule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 22 (rate limit, review before publishing): the game's "Operated too frequently. Please retry in N second(s)." on the
 * real report screenshots – is it recognized (and nothing else as it), and does the bot wait instead of tapping?
 */
class TooOftenImagesTest {

    /** The real screenshots with "Operated too frequently" (report 20-42-45: "retry in 3/2/1/1 s", report 21-46-15 the same). */
    private val tooOften = mapOf(
        "reports/20-42-45_image_08" to Place.SORT,
        "reports/20-42-45_image_09" to Place.SORT,
        "reports/20-42-45_image_10" to Place.SORT,
        "reports/20-42-45_image_11" to Place.AUCTION_HOUSE_OTHER,
        "reports/21-46-15_image_03" to Place.SORT,
        "reports/21-46-15_image_04" to Place.SORT,
        "reports/21-46-15_image_05" to Place.SORT,
        "reports/21-46-15_image_06" to Place.AUCTION_HOUSE_OTHER,
    )

    /** "Bidding successful. Check it in My Biddings." (one line, 1152–1248 px). */
    private val success = listOf(
        "market-toast-success-1", "market-toast-success-2",
        "reports/19-33-55_image_01", "reports/19-33-55_image_02", "reports/19-39-28_image_05", "reports/19-39-28_image_06",
    )

    /** "Bid Failure: You have lost the bid …" (two lines) – over the list and over the Bid window. */
    private val failure = listOf(
        "toast-lost", "reports/19-39-28_image_01", "reports/19-39-28_image_02", "reports/19-39-28_image_14",
    )

    @Test
    fun `operated too frequently - recognized on all 8 real screenshots`() {
        for ((name, place) in tooOften) {
            val s = Recognizer.recognize(TestImages.loadImage(name))
            assertEquals(place, s.place, name)
            val m = s.notice
            assertTrue(m != null && m.likeTooOften, "$name: $m")
            assertFalse(m!!.likeSuccess || m.likeFailure || m.likeLimit || m.known, "$name: $m")
        }
    }

    @Test
    fun `success, Bid Failure and -7 are never taken for operated too frequently`() {
        for (name in success) {
            val m = Recognizer.recognize(TestImages.loadImage(name)).notice
            assertTrue(m != null && m.likeSuccess && m.known && !m.likeTooOften, "$name: $m")
        }
        for (name in failure) {
            val m = Recognizer.recognize(TestImages.loadImage(name)).notice
            assertTrue(m != null && m.likeFailure && m.known && !m.likeTooOften, "$name: $m")
        }
        val limit = Recognizer.recognize(TestImages.loadImage("limit-50-status-7")).notice
        assertTrue(limit != null && limit.likeLimit && !limit.likeTooOften, "$limit")
    }

    @Test
    fun `no other test image shows operated too frequently`() {
        val folder = listOf(File("../testimages"), File("testimages"), File("idle-heroes-bot/testimages")).firstOrNull { it.isDirectory }
            .also { org.junit.jupiter.api.Assumptions.assumeTrue(it != null, "test screenshots are not public – skipped") }!!
        val names = folder.listFiles()!!.filter { it.isFile }.map { it.nameWithoutExtension } +
            File(folder, "reports").listFiles()!!.map { "reports/" + it.nameWithoutExtension }
        val found = names.filter { Recognizer.recognize(TestImages.loadImage(it)).notice?.likeTooOften == true }.sorted()
        assertEquals(tooOften.keys.sorted(), found)
    }

    /**
     * The real sequence of report 20-42-45: sort window → "Awakened Tier ↑" → "retry in 3, 2, 1, 1 s" (the last over the
     * empty auction house) → sort window again. Before Nov 22 the bot tapped "Awakened Tier ↑" again and "Auction Market"
     * on the screenshots with the message. Now it taps nothing for 5 s, then chooses the sort order once more.
     */
    @Test
    fun `real screenshots - the bot taps nothing while the game says operated too frequently, then goes on`() {
        val start: Instant = LocalDateTime.of(2026, 11, 22, 20, 42).atZone(BERLIN).toInstant()
        var name = "reports/20-42-45_image_07"
        val log = ArrayList<String>()
        val bot = AuctionBot(
            listOf(SearchRule("B-", 10, 60, maxTimeLeftMin = 5)), StopCondition(), { Recognizer.recognize(TestImages.loadImage(name)) },
            logger = { log += it },
        )
        val rankUp = Spot(1734 / 2, 499 / 2) // the report images are half the size of the phone's screen
        fun tappedPoint(e: Outcome) = ((e as? Outcome.Act)?.botAction as? Action.Tap)?.point

        assertTrue(bot.step(start) is Outcome.Wait, "sort window is opening")
        assertEquals(rankUp, tappedPoint(bot.step(start.plusMillis(300))), "Awakened Tier ↑")
        // The game answers with the message: 3, 2, 1, 1 s (one screenshot per second), the last over the empty auction house.
        var t = start.plusMillis(1200)
        for (picture in listOf("08", "09", "10", "11")) {
            name = "reports/20-42-45_image_$picture"
            val e = bot.step(t)
            assertTrue(e is Outcome.Wait, "$name: $e")
            t = t.plusSeconds(1)
        }
        assertTrue(log.any { it == "Game says: operated too frequently – waiting 5 s (1 of 5 in a row)" }, log.joinToString("\n"))
        assertEquals(start.plusMillis(1200 + 5000), bot.tooOftenPauseUntil)
        // The sort window without the message, but the pause is not over yet: still nothing.
        name = "reports/20-42-45_image_07"
        while (t.isBefore(start.plusMillis(1200 + 5000))) {
            assertTrue(bot.step(t) is Outcome.Wait, "pause until ${bot.tooOftenPauseUntil}, now $t")
            t = t.plusMillis(400)
        }
        // After the pause (and once the screenshot no longer counts as old): "Awakened Tier ↑" once more.
        t = start.plusMillis(6500)
        assertEquals(rankUp, tappedPoint(bot.step(t)), log.joinToString("\n"))
        assertEquals(1, bot.tooOftenMessages)
        // The message comes right back → twice as long a pause.
        name = "reports/21-46-15_image_03"
        assertTrue(bot.step(t.plusSeconds(1)) is Outcome.Wait)
        assertTrue(log.any { it == "Game says: operated too frequently – waiting 10 s (2 of 5 in a row)" }, log.joinToString("\n"))
    }
}
