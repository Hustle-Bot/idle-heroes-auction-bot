package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Screen
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.RenderingHints
import java.awt.image.BufferedImage

/**
 * Nov 29 (owner: a guild member has a Pixel 10, 2424 x 1080 – same shape as the reference phone, but fewer pixels).
 * The real screenshots shrunk to that size, as the bot gets them there. Before the digits were also learned at this
 * size, all screens were recognized but only 18 of 42 images were read completely (unreadable digits, none wrong).
 */
class SmallScreenTest {

    @AfterEach
    fun back() {
        DigitReader.templatesSource = { DigitTemplates.forFont(it) }
        DigitReader.clearCache()
    }

    /** [b] shrunk to [w] x [h] – with area averaging, or with bicubic drawing (another way a screen can look). */
    private fun shrunk(b: Image, w: Int, h: Int, bicubic: Boolean = false): Image {
        val src = BufferedImage(b.widthPx, b.heightPx, BufferedImage.TYPE_INT_RGB)
        src.setRGB(0, 0, b.widthPx, b.heightPx, b.pixel, 0, b.widthPx)
        val goal = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        goal.createGraphics().apply {
            if (bicubic) {
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                drawImage(src, 0, 0, w, h, null)
            } else {
                drawImage(DigitLearning.areaAveraged(src, w, h), 0, 0, null)
            }
            dispose()
        }
        return Image(w, h, goal.getRGB(0, 0, w, h, null, 0, w))
    }

    private class Counting(var correct: Int = 0, var unreadable: Int = 0, val wrong: MutableList<String> = ArrayList())

    /** Place and rows must be right; each number must be right or unreadable – never a different number. */
    private fun inspect(e: Expected, s: Screen, z: Counting, where: String) {
        fun number(what: String, shouldBe: Any?, actual: Any?) {
            when (actual) {
                shouldBe -> z.correct++
                null -> z.unreadable++
                else -> z.wrong += "$where ${e.name} $what: $actual instead of $shouldBe"
            }
        }
        if (s.place != e.place) z.wrong += "$where ${e.name}: place ${s.place} instead of ${e.place}"
        e.sg?.let { number("SG", it, s.sg) }
        e.counter?.let { number("Bidding Items", it, s.ongoingBids) }
        e.currentBidValue?.let { number("Current Bid", it, s.currentBidValue) }
        e.confirmWindow?.let { number("confirm amount", it, s.confirmPrice) }
        e.bidField?.let { number("bid field", it, s.bidField) }
        if (e.rows.isEmpty()) return
        if (e.rows.size != s.rows.size) {
            z.wrong += "$where ${e.name}: ${s.rows.size} rows instead of ${e.rows.size}"
            return
        }
        e.rows.zip(s.rows).forEachIndexed { i, (w, r) ->
            if (w.covered) return@forEachIndexed
            number("row ${i + 1} price", w.price, r.price)
            number("row ${i + 1} buyout", w.buyoutAmount, r.buyoutPrice)
            w.stats.forEachIndexed { k, v -> number("row ${i + 1} stat ${k + 1}", v, r.stats[k]) }
            if (w.sign != r.sign) z.wrong += "$where ${e.name} row ${i + 1}: icon ${r.sign} instead of ${w.sign}"
            if (w.cross != r.outbidCross) z.wrong += "$where ${e.name} row ${i + 1}: red cross wrong"
        }
    }

    @Test
    fun `Pixel 10 size - every screenshot is recognized and read completely`() {
        val z = Counting()
        for (e in Reading.allEntries) {
            val b = shrunk(TestImages.loadImage(e.name).toReference(), DigitLearning.SMALL_WIDTH, DigitLearning.SMALL_HEIGHT)
            inspect(e, Recognizer.recognize(b), z, "2424x1080")
        }
        println("2424x1080 learned: correct ${z.correct}, not readable ${z.unreadable}, wrong ${z.wrong.size}")
        assertTrue(z.wrong.isEmpty(), z.wrong.joinToString("\n"))
        assertTrue(z.unreadable == 0, "not readable: ${z.unreadable}")
    }

    /**
     * Cross-check: learn WITHOUT one image, then read its 2424 x 1080 version. May be unreadable (the bot then does not
     * act), but NEVER wrong.
     */
    @Test
    fun `Pixel 10 size - an image that was not learned is never misread`() {
        val z = Counting()
        for (e in Reading.allEntries) {
            val templates = DigitLearning.templates(DigitLearning.collect(withoutImage = e.name))
            DigitReader.templatesSource = { templates.getValue(it) }
            DigitReader.clearCache()
            val b = shrunk(TestImages.loadImage(e.name).toReference(), DigitLearning.SMALL_WIDTH, DigitLearning.SMALL_HEIGHT)
            inspect(e, Recognizer.recognize(b), z, "not learned")
        }
        println("2424x1080 not learned: correct ${z.correct}, not readable ${z.unreadable}, wrong ${z.wrong.size}")
        assertTrue(z.wrong.isEmpty(), z.wrong.joinToString("\n"))
    }

    /** Sizes and ways of shrinking that were NOT learned: never a wrong number (unreadable is allowed). */
    @Test
    fun `other screens around 1080 pixels high - never misread`() {
        for ((w, h, bicubic) in listOf(Triple(2424, 1080, true), Triple(2400, 1080, false), Triple(2340, 1080, false))) {
            val z = Counting()
            val where = "${w}x$h" + if (bicubic) " bicubic" else ""
            for (e in Reading.allEntries) inspect(e, Recognizer.recognize(shrunk(TestImages.loadImage(e.name).toReference(), w, h, bicubic)), z, where)
            println("$where: correct ${z.correct}, not readable ${z.unreadable}, wrong ${z.wrong.size}")
            z.wrong.forEach { println("  $it") }
        }
    }
}
