package io.github.hustlebot.ihauctionbot.fakegame

import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Sign
import io.github.hustlebot.ihauctionbot.core.image.Image
import io.github.hustlebot.ihauctionbot.core.image.Recognizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.imageio.ImageIO

/** Loads the real test images on the PC. */
object PcImages : Images {
    // Owner 29.11.: the screenshots are not published – without the folder, a test that needs one is skipped.
    private val folder = listOf(File("../testimages"), File("testimages"), File("idle-heroes-bot/testimages")).firstOrNull { it.isDirectory }
    private val cache = HashMap<String, Image>()
    override fun loadImage(name: String): Image = synchronized(cache) {
        cache.getOrPut(name) {
            org.junit.jupiter.api.Assumptions.assumeTrue(folder != null, "test screenshots are not public – skipped")
            val img = ImageIO.read(File(folder, if ('.' in name) name else "$name.jpg")) ?: error("Image $name missing")
            Image(img.width, img.height, img.getRGB(0, 0, img.width, img.height, null, 0, img.width))
        }
    }

    val atlas: Atlas by lazy { Atlas(this) }

    fun saveSettings(b: Image, name: String) {
        val img = java.awt.image.BufferedImage(b.widthPx, b.heightPx, java.awt.image.BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, b.widthPx, b.heightPx, b.pixel, 0, b.widthPx)
        File("build/fakegame").mkdirs()
        ImageIO.write(img, "png", File("build/fakegame-app/$name.png"))
    }
}

/** Nov 11: does the real recognizer read the fake game's images the way they are meant? */
class FakeImagesTest {
    private val builder = ImageBuilder(PcImages.atlas)

    @Test
    fun `bidding list - rows with stats, price, remaining time, clock and hammer are read correctly`() {
        val rows = listOf(
            RowImage(listOf(1013, 2007, 11), 15, 125),
            RowImage(listOf(1026, 2014, 12), 19, 3599, SignKind.CLOCK),
            RowImage(listOf(1039, 2021, 13), 20, 61, SignKind.HAMMER),
            RowImage(listOf(1468, 2793, 24), 17, 7384),
            RowImage(listOf(1555, 2580, 9), 12, 4),
            RowImage(listOf(1600, 2600, 30), 18, 400),
        )
        val picture = builder.market(rows, 0, notice = false)
        PcImages.saveSettings(picture, "market")
        val s = Recognizer.recognize(picture)
        assertEquals(Place.MARKET, s.place)
        assertEquals(5, s.rows.size, s.rows.joinToString("\n") { it.text() })
        s.rows.zip(rows).forEach { (z, w) ->
            assertEquals(w.stats.joinToString("-"), z.id, z.text())
            assertEquals(w.price, z.price, z.text())
            assertEquals(w.remainingSec, z.timeLeftSec, z.text())
            val expected = when (w.sign) {
                SignKind.CLOCK -> Sign.CLOCK
                SignKind.HAMMER -> Sign.HAMMER
                SignKind.NONE -> Sign.NONE
            }
            assertEquals(expected, z.sign, z.text())
            assertEquals('C', z.tier)
        }
        assertEquals(null, s.notice)
        // Scrolled: half rows at the top and bottom, still correct.
        val g = Recognizer.recognize(builder.market(rows, 250, notice = false))
        assertTrue(g.rows.isNotEmpty())
        assertTrue(g.rows.all { z -> rows.any { it.stats.joinToString("-") == z.id && it.price == z.price } }, g.rows.joinToString { it.text() })
        // With the "Bidding successful" message.
        val m = Recognizer.recognize(builder.market(rows, 0, notice = true))
        PcImages.saveSettings(builder.market(rows, 0, notice = true), "market-message")
        assertNotNull(m.notice)
        assertTrue(m.notice!!.likeSuccess, "${m.notice}")
    }

    @Test
    fun `My Biddings - counter, clock, red X in the right place`() {
        val rows = listOf(
            RowImage(listOf(1013, 2007, 11), 15, 125, SignKind.CLOCK),
            RowImage(listOf(1026, 2014, 12), 21, 900, cross = true),
            RowImage(listOf(1039, 2021, 13), 26, 61, cross = true),
            RowImage(listOf(1468, 2793, 24), 27, 7384, SignKind.CLOCK),
        )
        for (n in listOf(0, 7, 12, 38, 49, 50)) {
            val picture = builder.myBids(rows, 0, n)
            if (n == 50) PcImages.saveSettings(picture, "my")
            val s = Recognizer.recognize(picture)
            assertEquals(Place.MY_BIDS, s.place)
            assertEquals(n, s.ongoingBids, "counter $n")
            assertEquals(4, s.rows.size)
            s.rows.zip(rows).forEach { (z, w) ->
                assertEquals(w.stats.joinToString("-"), z.id)
                assertEquals(w.price, z.price)
                assertEquals(w.cross, z.outbidCross, z.text())
                if (w.cross) assertNotNull(z.crossPoint)
                assertEquals(if (w.sign == SignKind.CLOCK) Sign.CLOCK else Sign.NONE, z.sign)
            }
        }
    }

    @Test
    fun `Bid window, -7, filter, sorting, loading`() {
        val b = Recognizer.recognize(builder.bidWindowImage(18, minus7 = false))
        assertEquals(Place.BID, b.place)
        assertEquals(18, b.currentBidValue)
        assertNotNull(b.button(io.github.hustlebot.ihauctionbot.core.GameButton.BID))
        assertEquals(null, b.notice)
        // Nov 11: all digits are there – every price is readable (the bot only bids with a readable "Current Bid").
        for (price in listOf(10, 14, 17, 19, 20, 21, 23, 47, 59, 60, 99, 109)) {
            assertEquals(price, Recognizer.recognize(builder.bidWindowImage(price, minus7 = false)).currentBidValue, "Current Bid $price")
        }
        // Nov 23 (review round 3): the bid field shows Current Bid + 1 – drawn from the real digits 0, 1, 4, 5, 8, 9 and read
        // back exactly; with another digit the field stays empty (nothing read, the bot bids as before).
        assertEquals(19, b.bidField)
        for ((price, fieldRect) in listOf(10 to 11, 13 to 14, 17 to 18, 18 to 19, 40 to 41, 53 to 54, 58 to 59, 99 to 100, 20 to null, 52 to null)) {
            val s = Recognizer.recognize(builder.bidWindowImage(price, minus7 = false))
            assertEquals(fieldRect, s.bidField, "bid field at Current Bid $price")
            assertEquals(fieldRect?.toString(), s.bidFieldPattern, "bid field at Current Bid $price")
        }
        val m = Recognizer.recognize(builder.bidWindowImage(16, minus7 = true))
        assertTrue(m.notice?.short == true && m.notice!!.likeLimit, "${m.notice}")
        val f = Recognizer.recognize(builder.filter("10", "20"))
        assertEquals(Place.FILTER, f.place)
        assertEquals(2, f.filterMinDigitCount)
        assertEquals(2, f.filterMaxDigitCount)
        assertEquals(8, Recognizer.recognize(builder.filter("10", "99999999")).filterMaxDigitCount)
        assertEquals(Place.SORT, Recognizer.recognize(builder.sortWindowImage()).place)
        val pw = Recognizer.recognize(builder.password(0))
        PcImages.saveSettings(builder.password(4), "password")
        assertEquals(Place.SECONDARY_PASSWORD, pw.place)
        assertEquals(Place.SECONDARY_PASSWORD, Recognizer.recognize(builder.password(null)).place)
        // Nov 11: still the secondary password window with a typed password (dots in the field).
        for (n in 1..8) assertEquals(Place.SECONDARY_PASSWORD, Recognizer.recognize(builder.password(n)).place, "$n chars")
        val ok = pw.button(io.github.hustlebot.ihauctionbot.core.GameButton.PASSWORD_OK)!!
        assertTrue(ok.x in ImageBuilder.PASSWORD_OK.x0..ImageBuilder.PASSWORD_OK.x1 && ok.y in ImageBuilder.PASSWORD_OK.y0..ImageBuilder.PASSWORD_OK.y1, "$ok")
        val fieldRect = pw.button(io.github.hustlebot.ihauctionbot.core.GameButton.PASSWORD_FIELD)!!
        assertTrue(fieldRect.x in ImageBuilder.PASSWORD_FIELD.x0..ImageBuilder.PASSWORD_FIELD.x1 && fieldRect.y in ImageBuilder.PASSWORD_FIELD.y0..ImageBuilder.PASSWORD_FIELD.y1, "$fieldRect")
        assertEquals(Place.LOADING, Recognizer.recognize(builder.load()).place)
    }
}
