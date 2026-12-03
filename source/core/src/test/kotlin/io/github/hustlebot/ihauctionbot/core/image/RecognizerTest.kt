package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.GameButton
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.Sorting
import io.github.hustlebot.ihauctionbot.core.UnreadableNumber
import io.github.hustlebot.ihauctionbot.core.Sign
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/** Checks recognition on all real screenshots (values read off by hand, see TestImages.kt). */
class RecognizerTest {

    @TestFactory
    fun `every screenshot is recognized correctly`(): List<DynamicTest> = Reading.allEntries.map { e ->
        DynamicTest.dynamicTest(e.name) {
            val s = Recognizer.recognize(TestImages.loadImage(e.name))
            assertEquals(e.place, s.place, "${e.name}: place")
            e.sg?.let { assertEquals(it, s.sg, "${e.name}: SG") }
            e.counter?.let { assertEquals(it, s.ongoingBids, "${e.name}: Bidding Items") }
            e.currentBidValue?.let { assertEquals(it, s.currentBidValue, "${e.name}: Current Bid") }
            e.confirmWindow?.let { assertEquals(it, s.confirmPrice, "${e.name}: Starry Gems spent") }
            e.bidField?.let { assertEquals(it, s.bidField, "${e.name}: bid field") }
            when (e.notice) {
                true -> {
                    assertNotNull(s.notice, "${e.name}: message missing")
                    assertEquals(e.messageShort, s.notice!!.short, "${e.name}: message short (limit) / long")
                }
                false -> assertNull(s.notice, "${e.name}: no message expected")
                null -> Unit
            }
            e.filterSelected?.let { w ->
                assertEquals(w, s.filterFields.filter { it.selected }.map { it.tier }, "${e.name}: selected filters")
            }
            if (e.rows.isNotEmpty() || e.place == Place.MARKET || e.place == Place.MY_BIDS) {
                assertEquals(e.rows.size, s.rows.size, "${e.name}: number of rows ${s.rows.map { it.topY }}")
                e.rows.zip(s.rows).forEachIndexed { i, (w, z) ->
                    val where = "${e.name} row ${i + 1}"
                    assertTrue(kotlin.math.abs(w.topY - z.topY) <= 3, "$where: top ${z.topY} instead of ${w.topY}")
                    assertEquals(w.covered, z.covered, "$where: covered (message on top)")
                    if (w.covered) {
                        // Nothing is read under the message – the bot uses what it remembered.
                        assertNull(z.price, "$where: covered, no price")
                        assertNull(z.id, "$where: covered, no ID")
                        return@forEachIndexed
                    }
                    assertEquals(w.price, z.price, "$where: price")
                    assertEquals(w.buyoutAmount, z.buyoutPrice, "$where: buyout")
                    assertEquals(w.stamp != null, z.hasTimeLeft, "$where: remaining time there?")
                    if (w.timeUnreadable) {
                        assertNull(z.timeLeftSec, "$where: remaining time counts as not readable (yet) – do not guess")
                    } else {
                        assertEquals(w.stamp?.let { timeInSec(it) }, z.timeLeftSec, "$where: remaining time")
                    }
                    assertEquals(w.stats, z.stats, "$where: stats")
                    assertEquals(w.sign, z.sign, "$where: icon")
                    assertEquals(w.cross, z.outbidCross, "$where: red cross")
                    w.tier?.let { assertEquals(it, z.tier, "$where: rank badge") }
                }
            }
        }
    }

    private fun timeInSec(t: String) = t.substring(0, 2).toInt() * 3600 + t.substring(2, 4).toInt() * 60 + t.substring(4, 6).toInt()

    /**
     * Nov 12: on the phone it said "My Biddings: counter not readable – counting by myself (6 own bids)". Here it says
     * "Bidding Items: 41" – the bot must read 41 (not count by itself). Per row: "Bidding Price" = price,
     * "Buyout Price" = buyout, all four with a clock (I am in front), no red X.
     */
    @Test
    fun `My Biddings - Bidding Items 41 read, Bidding Price and Buyout Price not swapped`() {
        DigitReader.clearCache()
        val s = Recognizer.recognize(TestImages.loadImage("my-bids-41"))
        assertEquals(Place.MY_BIDS, s.place)
        assertEquals(41, s.ongoingBids, "Bidding Items")
        assertEquals(listOf(50, 50, 51, 51), s.rows.map { it.price }, "Bidding Price")
        assertEquals(listOf(93, 103, 98, 95), s.rows.map { it.buyoutPrice }, "Buyout Price")
        assertEquals(List(4) { Sign.CLOCK }, s.rows.map { it.sign }, "clock = own bid in front")
        assertTrue(s.rows.none { it.outbidCross }, "no red X")
        assertEquals(emptyList<UnreadableNumber>(), s.unreadable, "nothing unreadable")
    }

    /**
     * Nov 12: bidding list with the expanded IH panel (see [RowsNextToIhField]). The image counts as unknown
     * (tap nothing) – but the rows to the right of it are read correctly: top "Bidding Price" (price), below it
     * "Buyout Price" (buyout, "--" = null), never swapped. The images are NOT learned.
     */
    @Test
    fun `rows next to the IH panel - Bidding Price and Buyout Price never swapped`() {
        for ((name, expected) in RowsNextToIhField.allEntries) {
            DigitReader.clearCache()
            val b = TestImages.loadImage(name)
            assertEquals(Place.UNKNOWN, Recognizer.recognize(b).place, "$name: IH panel open – tap nothing")
            val topY = Recognizer.cardsTop(b, Recognizer.LIST_TOP_MARKET)
            assertEquals(expected.map { it.topY }, topY, "$name: rows")
            for ((w, t) in expected.zip(topY)) {
                val z = Recognizer.row(b, t)
                val where = "$name row $t"
                assertEquals(w.price, z.price, "$where: Bidding Price")
                assertEquals(w.buyoutAmount, z.buyoutPrice, "$where: Buyout Price")
                assertEquals(w.stamp?.let { timeInSec(it) }, z.timeLeftSec, "$where: remaining time")
                assertEquals(w.stats, z.stats, "$where: stats")
                assertEquals(Sign.NONE, z.sign, "$where: no own bid")
                assertEquals(false, z.outbidCross, "$where: no red X")
            }
        }
    }

    // Nov 9: sort order "Awakened Tier ↑", price fields in the filter, button in the sort window.
    @Test
    fun `label of the sort button`() {
        for (n in listOf("market-c-minus", "market-short-before-end", "market-after-bid", "list-end", "toast-lost")) {
            assertEquals(Sorting.RANK, Recognizer.recognize(TestImages.loadImage(n)).sorting, "$n: Awakened Tier")
        }
        assertEquals(Sorting.PRICE, Recognizer.recognize(TestImages.loadImage("market-unsorted")).sorting, "market-unsorted: Price")
        // Dec 1: "Buyout Price ↑" (two lines like "Awakened Tier ↑", but no letters at the top left) – BlueStacks on the PC,
        // C- copies, every row Bidding Price 19 / Buyout Price 21.
        val s = Recognizer.recognize(TestImages.loadImage("market-buyout-sorted"))
        assertEquals(Sorting.BUYOUT, s.sorting, "market-buyout-sorted: Buyout Price")
        assertEquals(Place.MARKET, s.place)
        assertTrue(s.rows.size >= 4, "rows: ${s.rows.size}")
        for (z in s.rows.filter { !it.covered }) {
            assertEquals(19, z.price, "row ${z.topY}: Bidding Price")
            assertEquals(21, z.buyoutPrice, "row ${z.topY}: Buyout Price")
        }
        assertNotNull(Recognizer.recognize(TestImages.loadImage("sort-window")).button(GameButton.SORT_BUYOUT_UP))
    }

    @Test
    fun `filter window - price fields and their digits`() {
        val s = Recognizer.recognize(TestImages.loadImage("filter-window"))
        assertEquals(2, s.filterMinDigitCount, "left says 10")
        assertEquals(2, s.filterMaxDigitCount, "right says 18")
        assertNotNull(s.button(GameButton.FILTER_MIN))
        assertNotNull(s.button(GameButton.FILTER_MAX))
        assertNotNull(Recognizer.recognize(TestImages.loadImage("sort-window")).button(GameButton.SORT_RANK_ASC))
    }

    // Nov 9: screenshot comes in portrait – still recognize it correctly, tap points in landscape.
    @Test
    fun `image rotated to portrait is recognized in both directions`() {
        val wide = TestImages.loadImage("market-c-minus")
        val normal = Recognizer.recognize(wide)
        for (d in listOf(90, 270)) {
            val portrait = wide.rotated(d)
            assertEquals(wide.heightPx, portrait.widthPx)
            val e = Orientation.recognize(portrait)
            assertEquals(Place.MARKET, e.screen.place, "rotated by $d")
            assertEquals((360 - d) % 360, e.rotation, "rotate back by ${(360 - d) % 360}")
            assertEquals(normal.rows.map { it.price }, e.screen.rows.map { it.price })
            assertEquals(normal.button(GameButton.FILTER), e.screen.button(GameButton.FILTER), "tap points apply to landscape")
        }
        assertEquals(0, Orientation.recognize(wide).rotation, "landscape stays landscape")
    }

    @Test
    fun `rotating four times by 90 degrees gives the same image`() {
        val b = TestImages.loadImage("filter-window")
        val r = b.rotated(90).rotated(90).rotated(90).rotated(90)
        assertTrue(b.pixel.contentEquals(r.pixel))
    }

    /**
     * Nov 9 (field test 1.7): the Bid window is recognized by fixed parts (red X, title bar,
     * Bid button) – NOT by the Buyout button (gray when there is no buyout). The Bid button is searched for.
     */
    @Test
    fun `Bid window - recognized with and without buyout, Bid button found`() {
        for (n in listOf("bid-window", "limit-50-status-7", "bid-window-b-without-buyout-1", "bid-window-b-without-buyout-2", "bid-window-b-without-buyout-3")) {
            val s = Recognizer.recognize(TestImages.loadImage(n))
            assertEquals(Place.BID, s.place, n)
            val bid = s.button(GameButton.BID)
            assertNotNull(bid, "$n: Bid button")
            assertEquals(1641, bid!!.x, n)
            assertTrue(bid.y in 637..726, "$n: Bid button y=${bid.y} is inside the yellow button")
            assertEquals(Spot(2105, 108), s.button(GameButton.CLOSE), n)
        }
        // The red X with the title bar alone is not enough: confirm/password windows darken the Bid window.
        for (n in listOf("confirm-17", "confirm-18")) assertEquals(Place.CONFIRM, Recognizer.recognize(TestImages.loadImage(n)).place, n)
    }

    @Test
    fun `Bid window - Buyout button gray or gone changes nothing, Bid button gone means no Bid button`() {
        val b = TestImages.loadImage("bid-window")
        fun paintedOver(x0: Int, y0: Int, x1: Int, y1: Int, argb: Int): Image {
            val px = b.pixel.copyOf()
            for (y in y0 until y1) for (x in x0 until x1) px[y * b.widthPx + x] = argb
            return Image(b.widthPx, b.heightPx, px)
        }
        val gray = paintedOver(1480, 880, 1800, 990, 0xFFB3B3B3.toInt())
        assertEquals(Place.BID, Recognizer.recognize(gray).place, "Buyout gray")
        assertNotNull(Recognizer.recognize(gray).button(GameButton.BID))
        val withoutBid = paintedOver(1480, 620, 1800, 740, 0xFFE2CEAD.toInt()) // beige like the area
        val s = Recognizer.recognize(withoutBid)
        assertEquals(Place.BID, s.place, "window stays recognized")
        assertNull(s.button(GameButton.BID), "no yellow button, no Bid button → the bot does not tap there")
        // Bidding list, filter and sort windows are never a Bid window.
        for (n in listOf("market-c-minus", "filter-window", "sort-window", "my-bids-49")) {
            assertTrue(Recognizer.recognize(TestImages.loadImage(n)).place != Place.BID, n)
        }
    }

    /**
     * Nov 9 (field test 1.8: "confirm shows 8 SG" with a real 59): if a digit is unknown, the rest must NOT be
     * read alone ("8" instead of "59") – then the whole amount is "not readable".
     */
    @Test
    fun `confirm amount - one unknown digit makes the whole amount unreadable`() {
        val b = TestImages.loadImage("confirm-18")
        assertEquals(18, Recognizer.confirmPrice(b))
        val gl = DigitReader.glyphs(b, Recognizer.CONFIRM_FIELD, Font.BROWN, minHeight = 16)
        val digitOne = gl[gl.size - 2] // the "1" of "18"
        val eight = gl.last()
        // Replace the "1" with a ring (like a "0" the bot has never seen).
        val px = b.pixel.copyOf()
        val back = 0xFFE2CEAD.toInt()
        val brown = 0xFF6E321E.toInt()
        val x0 = eight.x0 - 4 - eight.widthPx
        val x1 = eight.x0 - 5
        for (y in digitOne.y0 - 2..digitOne.y1 + 2) for (x in x0 - 2..x1 + 2) px[y * b.widthPx + x] = back
        for (y in digitOne.y0..digitOne.y1) for (x in x0..x1) {
            val edge = x - x0 < 4 || x1 - x < 4 || y - digitOne.y0 < 4 || digitOne.y1 - y < 4
            if (edge) px[y * b.widthPx + x] = brown
        }
        val picture = Image(b.widthPx, b.heightPx, px)
        assertEquals(gl.size, DigitReader.glyphs(picture, Recognizer.CONFIRM_FIELD, Font.BROWN, minHeight = 16).size, "ring = its own digit")
        assertNull(Recognizer.confirmPrice(picture), "not 8 – but unreadable")
        assertNull(Recognizer.recognize(picture).confirmPrice)
    }

    @Test
    fun `expanded IH panel in the image - image counts as unknown (bot does not tap)`() {
        // Nov 12: plus two new images from the phone with the expanded IH panel.
        val withField = listOf("market-with-ih-field", "market-ih-field-14-copies", "market-ih-field-61-copies")
        for (n in withField) assertTrue(Recognizer.ihFieldInImage(TestImages.loadImage(n).toReference()), n)
        // Nov 11: the loading screen is so dark that it looks like the gray IH panel. So it is recognized
        // as "game loading" BEFORE that – the bot taps nothing there either.
        assertEquals(Place.LOADING, Recognizer.recognize(TestImages.loadImage("loading-star")).place)
        for (e in Reading.allEntries.filter { it.name !in withField && it.name != "loading-star" }) {
            assertTrue(!Recognizer.ihFieldInImage(TestImages.loadImage(e.name).toReference()), e.name)
        }
    }

    @Test
    fun `no real image is taken for the secondary password window`() {
        for (e in Reading.allEntries) {
            val place = Recognizer.recognize(TestImages.loadImage(e.name)).place
            assertTrue(place != Place.SECONDARY_PASSWORD, e.name)
            assertTrue(place != Place.CONNECTION_LOST, "${e.name}: not 'connection lost'")
        }
    }

    @Test
    fun `unknown image size is converted`() {
        val b = TestImages.loadImage("market-c-minus")
        // Shrink to half size (like another phone) – place and prices must still be right.
        val k = Image(b.widthPx / 2, b.heightPx / 2, IntArray(b.widthPx / 2 * (b.heightPx / 2)) { i ->
            val x = i % (b.widthPx / 2)
            val y = i / (b.widthPx / 2)
            b.argb(x * 2, y * 2)
        })
        val s = Recognizer.recognize(k)
        assertEquals(Place.MARKET, s.place)
        assertEquals(5, s.rows.size)
        // Tap points are converted to the small size.
        assertTrue(s.rows.first().performTap.x < 700)
    }

    /**
     * Nov 9 (field test 1.9): a number that is there but cannot be read (here: a digit
     * painted over) comes out as "unreadable" with its position and copy – for the learning images in the error report.
     * "--" (no buyout) and numbers that were read do not show up there.
     */
    /**
     * Nov 11: the red X at the top right of outbid rows in My Biddings – its center is found (that is where the bot
     * taps to dismiss), even if the image has a different size. Rows with a clock have none.
     */
    @Test
    fun `red X in My Biddings - center found, also at half image size`() {
        val b = TestImages.loadImage("my-bids-50-crosses")
        val s = Recognizer.recognize(b)
        assertEquals(4, s.rows.count { it.crossPoint != null })
        for (z in s.rows) {
            val k = z.crossPoint!!
            assertTrue(k.x in 2285..2305, "x ${k.x}")
            assertTrue(k.y - z.topY in 8..28, "y ${k.y} at top edge ${z.topY}")
        }
        assertTrue(Recognizer.recognize(TestImages.loadImage("my-bids-50-mixed")).rows.drop(1).all { it.crossPoint == null })
        val half = Image(b.widthPx / 2, b.heightPx / 2, IntArray(b.widthPx / 2 * (b.heightPx / 2)) { i ->
            b.argb((i % (b.widthPx / 2)) * 2, (i / (b.widthPx / 2)) * 2)
        })
        val h = Recognizer.recognize(half)
        assertEquals(Place.MY_BIDS, h.place)
        val k = h.rows.first().crossPoint
        assertNotNull(k)
        assertTrue(kotlin.math.abs(k!!.x - s.rows.first().crossPoint!!.x / 2) <= 3, "$k")
        assertTrue(kotlin.math.abs(k.y - s.rows.first().crossPoint!!.y / 2) <= 3, "$k")
    }

    @Test
    fun `unreadable numbers are reported for learning images`() {
        val b = TestImages.loadImage("market-rank-bids")
        assertTrue(Recognizer.recognize(b).unreadable.isEmpty(), "everything readable")
        val px = b.pixel.copyOf()
        // Replace the "7" in the price 47 of the third row with a white block (not a digit).
        for (y in 709..730) for (x in 1880..1893) px[y * b.widthPx + x] = 0xFFFFFFFF.toInt()
        val s = Recognizer.recognize(Image(b.widthPx, b.heightPx, px))
        assertNull(s.rows[2].price)
        val u = s.unreadable.single()
        assertEquals("price", u.fieldRect)
        assertEquals("z676_3074-3169-24", u.context)
        val r = Recognizer.priceField(676)
        assertEquals(listOf(r.x0, r.y0, r.x1, r.y1), listOf(u.x0, u.y0, u.x1, u.y1))
        // No buyout ("--") is not an unreadable number.
        assertTrue(Recognizer.recognize(TestImages.loadImage("market-unsorted")).unreadable.none { it.fieldRect == "buyout" })
    }
}
