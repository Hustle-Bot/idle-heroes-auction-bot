package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.Sign
import io.github.hustlebot.ihauctionbot.core.Row
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.Random

/**
 * Nov 11:
 *  - Second text recognition (ML Kit) only for numbers our own reader cannot read – checked strictly.
 *  - Faster digit recognition: cache per area (same pixels = same result).
 */
class SecondReaderAndTempoTest {

    @BeforeEach
    fun clearAll() {
        Reread.clearCache()
        DigitReader.clearCache()
    }

    /** An image full of noise: every area is different (important for the cache). */
    private fun noise(widthPx: Int = Image.REF_WIDTH, heightPx: Int = Image.REF_HEIGHT): Image {
        val r = Random(7)
        return Image(widthPx, heightPx, IntArray(widthPx * heightPx) { 0xFF000000.toInt() or r.nextInt(0xFFFFFF) })
    }

    /** Simulated second reader: answers per area top edge (in the original image) and counts the questions. */
    private class FakeGame(val reply: (Rectangle) -> String?) : SecondReader {
        val asked = ArrayList<Rectangle>()
        override fun readScreen(picture: Image, area: Rectangle): String? {
            asked += area
            return reply(area)
        }
    }

    private fun row(topY: Int, price: Int?, buyoutAmount: Int? = null, rest: Int? = 600) =
        Row(topY, price, buyoutAmount, rest, true, listOf(topY, 1, 2), Sign.NONE, performTap = Spot(1356, topY + 60))

    private fun market(vararg z: Row, sg: Int? = 500, unreadable: List<io.github.hustlebot.ihauctionbot.core.UnreadableNumber>) =
        Screen(Place.MARKET, rows = z.toList(), sg = sg, unreadable = unreadable)

    // ---------------- Strict reading ----------------

    @Test
    fun `strict reading - only what looks exactly like the number`() {
        assertEquals(47, Reread.number("47", 1, 9_999_999))
        assertEquals(47, Reread.number(" 4 7 ", 1, 9_999_999))
        assertNull(Reread.number("47a", 1, 9_999_999))
        assertNull(Reread.number("O7", 1, 9_999_999), "letter O is not a 0")
        assertNull(Reread.number("0", 1, 9_999_999), "below the minimum")
        assertNull(Reread.number("", 1, 9))
        assertNull(Reread.number(null, 1, 9))
        assertEquals(12345, Reread.sg("12,345"))
        assertEquals(12345, Reread.sg("12345"))
        assertEquals(1234567, Reread.sg("1.234.567"))
        assertNull(Reread.sg("1,23"), "wrong thousands group")
        assertNull(Reread.sg("12,345 SG"))
        assertEquals(5730, Reread.timeLeft("01:35:30"))
        assertEquals(5730, Reread.timeLeft("1.35.30"))
        assertNull(Reread.timeLeft("01:75:30"), "75 minutes do not exist")
        assertNull(Reread.timeLeft("99:00:00"), "more than 48 hours")
        assertNull(Reread.timeLeft("01:35"))
        assertEquals(18, Reread.confirmWindow("Starry Gems spent: 18"))
        assertEquals(18, Reread.confirmWindow("18"))
        assertNull(Reread.confirmWindow("Starry Gems spent: 1B"))
        assertNull(Reread.confirmWindow("Join the bidding?"))
    }

    @Test
    fun `both readers - different means not readable`() {
        assertEquals(5, Reread.merge(null, 5))
        assertEquals(5, Reread.merge(5, null))
        assertEquals(5, Reread.merge(5, 5))
        assertNull(Reread.merge(5, 6))
        assertNull(Reread.merge(null, null))
    }

    // ---------------- Reading again with a simulated reader ----------------

    @Test
    fun `missing price - second opinion fills it in, learning image gets the value in its name`() {
        val picture = noise()
        val pr = Recognizer.priceField(495)
        val s = market(
            row(314, 30), row(495, null, buyoutAmount = 99),
            unreadable = listOf(Reread.unreadable("price", pr, "z495_495-1-2")),
        )
        val reader = FakeGame { "47" }
        val notes = ArrayList<String>()
        val newOne = Reread.augment(s, picture, picture, reader, { notes += it }, shortBy = { _, _, _ -> false })
        assertEquals(47, newOne.rows[1].price)
        assertEquals(30, newOne.rows[0].price, "readable row stays")
        assertEquals(1, reader.asked.size, "only the missing field")
        assertTrue(notes.single().contains("price"), notes.toString())
        assertTrue(newOne.unreadable.single().context.endsWith("_second-47"))
    }

    @Test
    fun `unsuitable answers do not count - price above buyout, letters, broken time`() {
        val picture = noise()
        val s = market(
            row(314, null, buyoutAmount = 40), row(495, null), row(676, 25, rest = null),
            unreadable = listOf(
                Reread.unreadable("price", Recognizer.priceField(314)),
                Reread.unreadable("price", Recognizer.priceField(495)),
                Reread.unreadable("time", Recognizer.timeField(676)),
            ),
        )
        val reader = FakeGame { r ->
            when (r.y0) {
                Recognizer.priceField(314).y0 -> "47" // above the buyout (40) → impossible
                Recognizer.priceField(495).y0 -> "4O" // letter
                else -> "01:99:00" // not a time
            }
        }
        val newOne = Reread.augment(s, picture, picture, reader, shortBy = { _, _, _ -> false })
        assertNull(newOne.rows[0].price)
        assertNull(newOne.rows[1].price)
        assertNull(newOne.rows[2].timeLeftSec)
    }

    @Test
    fun `read remaining time again - bidding list and My Biddings`() {
        val picture = noise()
        val zr = Recognizer.timeField(314)
        val s = market(row(314, 30, rest = null), unreadable = listOf(Reread.unreadable("time", zr)))
        val newOne = Reread.augment(s, picture, picture, FakeGame { "00:04:10" }, shortBy = { _, _, _ -> false })
        assertEquals(250, newOne.rows[0].timeLeftSec)
        // My Biddings: remaining times and counter.
        val myBidsImage = Screen(
            Place.MY_BIDS, rows = listOf(row(374, 30, rest = null)), ongoingBids = null,
            unreadable = listOf(Reread.unreadable("counter", Recognizer.COUNTER_FIELD)),
        )
        val reader = FakeGame { r -> if (r.y0 == Recognizer.COUNTER_FIELD.y0) "49" else "01:00:05" }
        val m = Reread.augment(myBidsImage, picture, picture, reader, shortBy = { _, _, _ -> false })
        assertEquals(49, m.ongoingBids)
        assertEquals(3605, m.rows[0].timeLeftSec)
    }

    @Test
    fun `read Current Bid and confirm amount again`() {
        val picture = noise()
        val bid = Screen(Place.BID, unreadable = listOf(Reread.unreadable("currentBidValue", Recognizer.CURRENT_BID_FIELD)))
        assertEquals(53, Reread.augment(bid, picture, picture, FakeGame { "53" }, shortBy = { _, _, _ -> false }).currentBidValue)
        val confirmScreen = Screen(Place.CONFIRM, unreadable = listOf(Reread.unreadable("confirm", Recognizer.CONFIRM_FIELD)))
        assertEquals(59, Reread.augment(confirmScreen, picture, picture, FakeGame { "Starry Gems spent: 59" }, shortBy = { _, _, _ -> false }).confirmPrice)
    }

    @Test
    fun `own reader just barely sure and second opinion different - counts as not readable`() {
        val picture = noise()
        // SG: own reader 1234 (just barely), second opinion 1284 → not readable.
        val s = market(row(314, 30), sg = 1234, unreadable = emptyList())
        val notes = ArrayList<String>()
        val newOne = Reread.augment(s, picture, picture, FakeGame { "1,284" }, { notes += it }, shortBy = { _, _, _ -> true })
        assertNull(newOne.sg)
        assertTrue(notes.any { it.contains("not readable") }, notes.toString())
        // Same number → stays.
        Reread.clearCache()
        assertEquals(1234, Reread.augment(s, picture, picture, FakeGame { "1,234" }, shortBy = { _, _, _ -> true }).sg)
        // Second opinion knows nothing → own value stays.
        Reread.clearCache()
        assertEquals(1234, Reread.augment(s, picture, picture, FakeGame { null }, shortBy = { _, _, _ -> true }).sg)
        // Current Bid the same way.
        Reread.clearCache()
        val bid = Screen(Place.BID, currentBidValue = 53)
        assertNull(Reread.augment(bid, picture, picture, FakeGame { "58" }, shortBy = { _, _, _ -> true }).currentBidValue)
    }

    @Test
    fun `time limit and at most 6 questions per image`() {
        val picture = noise()
        val topY = (0 until 10).map { 314 + it * 60 }
        val s = market(
            *topY.map { row(it, null) }.toTypedArray(),
            unreadable = topY.map { Reread.unreadable("price", Recognizer.priceField(it)) },
        )
        val many = FakeGame { "20" }
        Reread.augment(s, picture, picture, many, shortBy = { _, _, _ -> false })
        assertEquals(Reread.MAX_QUERIES, many.asked.size)
        // Every question takes 500 ms (like a time limit of 400 ms on the phone) → after 900 ms no more questions.
        Reread.clearCache()
        var clock = 0L
        val slow = FakeGame { clock += 500; null }
        val newOne = Reread.augment(s, picture, picture, slow, clock = { clock }, shortBy = { _, _, _ -> false })
        assertEquals(2, slow.asked.size)
        assertTrue(newOne.rows.all { it.price == null }, "time up = not readable, nothing guessed")
    }

    @Test
    fun `second text recognition missing or broken - the bot keeps running normally`() {
        val picture = noise()
        val s = market(row(314, null), unreadable = listOf(Reread.unreadable("price", Recognizer.priceField(314))))
        val broken = SecondReader { _, _ -> throw IllegalStateException("ML Kit not installed") }
        val newOne = Reread.augment(s, picture, picture, broken, shortBy = { _, _, _ -> false })
        assertNull(newOne.rows[0].price)
    }

    @Test
    fun `same pixels - the second text recognition is not asked again`() {
        val picture = noise()
        val s = market(row(314, null), unreadable = listOf(Reread.unreadable("price", Recognizer.priceField(314))))
        val reader = FakeGame { "33" }
        repeat(3) { assertEquals(33, Reread.augment(s, picture, picture, reader, shortBy = { _, _, _ -> false }).rows[0].price) }
        assertEquals(1, reader.asked.size)
    }

    @Test
    fun `area comes from the image in full resolution`() {
        // Twice as large as the reference: the field is converted too.
        val large = noise(Image.REF_WIDTH * 2, Image.REF_HEIGHT * 2)
        val pr = Recognizer.priceField(314)
        val s = market(row(314, null), unreadable = listOf(Reread.unreadable("price", pr)))
        val reader = FakeGame { "12" }
        Reread.augment(s, noise(), large, reader, shortBy = { _, _, _ -> false })
        assertEquals(Rectangle(pr.x0 * 2, pr.y0 * 2, pr.x1 * 2, pr.y1 * 2), reader.asked.single())
    }

    @Test
    fun `real images - loading screen asks nothing, and without an answer everything stays as without a second reader`() {
        // Loading screen (dark, nothing known): nothing to read again.
        val counter = FakeGame { null }
        val dark = Image(Image.REF_WIDTH, Image.REF_HEIGHT, IntArray(Image.REF_WIDTH * Image.REF_HEIGHT) { 0xFF101018.toInt() })
        assertEquals(Place.UNKNOWN, Recognizer.recognize(dark, counter).place)
        assertTrue(counter.asked.isEmpty())
        for (name in listOf("market-c-minus", "bid-window", "confirm-18", "my-bids-43")) {
            val b = TestImages.loadImage(name)
            assertEquals(Recognizer.recognize(b), Recognizer.recognize(b, FakeGame { null }), name)
        }
    }

    // ---------------- Speed: cache ----------------

    @Test
    fun `cache - same result, second read comes from the cache`() {
        val b = TestImages.loadImage("market-rank-clock-1")
        val topY = Recognizer.cardsTop(b, 300)
        val fieldRect = Recognizer.priceField(topY.first())
        val newBefore = DigitReader.newlyRead
        val hitsBefore = DigitReader.hits
        val justNow = DigitReader.readScreen(b, fieldRect, Font.WHITE)
        val then = DigitReader.readScreen(b, fieldRect, Font.WHITE)
        assertEquals(justNow, then)
        assertEquals(newBefore + 1, DigitReader.newlyRead)
        assertEquals(hitsBefore + 1, DigitReader.hits)
        // A different pixel in the field → read again.
        val px = b.pixel.copyOf()
        px[(fieldRect.y0 + 5) * b.widthPx + fieldRect.x0 + 5] = 0xFF123456.toInt()
        DigitReader.readScreen(Image(b.widthPx, b.heightPx, px), fieldRect, Font.WHITE)
        assertEquals(newBefore + 2, DigitReader.newlyRead)
    }

    @Test
    fun `cache - whole recognition stays the same (with and without cache)`() {
        for (name in listOf("market-rank-clock-1", "market-c-minus", "my-bids-49", "bid-window", "market-toast-success-1")) {
            val b = TestImages.loadImage(name)
            DigitReader.clearCache()
            val without = Recognizer.recognize(b)
            val withAction = Recognizer.recognize(b)
            assertEquals(without, withAction, name)
        }
    }
}
