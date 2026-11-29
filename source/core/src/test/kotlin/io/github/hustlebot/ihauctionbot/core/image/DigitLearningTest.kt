package io.github.hustlebot.ihauctionbot.core.image

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Locale

/**
 * Learns the digits from real screenshots. Learned from:
 *  - the test images with learn = true (SG at the top right from all test images),
 *  - Nov 11: the crops from the error reports (testimages/digits, value in the file name),
 *  - Nov 11: "Buyout Price: 28 / 109" in the Bid window – same font as "Current Bid" (gives the 0 and 9).
 *  - Nov 29 (owner: a guild member has a Pixel 10, 2424 x 1080): every sample a second time from the same image shrunk
 *    to that size and stretched back the way the bot does it ([asSmallScreen]). Measured before: on such a screen
 *    all screens were recognized, but only 18 of 42 test images were read completely (digits unreadable, none wrong).
 *    These templates are chosen separately ([selected]), so the ones for the reference phone stay exactly as they were.
 */
object DigitLearning {
    class Probe(val sign: Char, val feature: FloatArray, val aspect: Float, val small: Boolean = false)

    /** Nov 29: size of the smaller screen the digits are also learned for (Pixel 10 and other phones 1080 pixels high). */
    const val SMALL_WIDTH = 2424
    const val SMALL_HEIGHT = ScreenSize.SMALL_HEIGHT

    private val smallCache = java.util.IdentityHashMap<Image, Image>()

    /** [src] shrunk to [w] x [h] with area averaging (the same filter as getScaledInstance with SCALE_AREA_AVERAGING). */
    fun areaAveraged(src: java.awt.image.BufferedImage, w: Int, h: Int) = java.awt.Toolkit.getDefaultToolkit()
        .createImage(java.awt.image.FilteredImageSource(src.source, java.awt.image.AreaAveragingScaleFilter(w, h)))

    /**
     * Nov 29: [b] (reference scale, a whole screenshot or a crop) as it would look on a 2424 x 1080 screen after the bot
     * stretched it back to the reference size: shrunk with area averaging (like the game drawing it smaller), then
     * stretched with nearest neighbour exactly like [Image.toReference].
     */
    fun asSmallScreen(b: Image): Image = synchronized(smallCache) {
        smallCache.getOrPut(b) {
            val w = maxOf(1, Math.round(b.widthPx * SMALL_WIDTH.toDouble() / Image.REF_WIDTH).toInt())
            val h = maxOf(1, Math.round(b.heightPx * SMALL_HEIGHT.toDouble() / Image.REF_HEIGHT).toInt())
            val src = java.awt.image.BufferedImage(b.widthPx, b.heightPx, java.awt.image.BufferedImage.TYPE_INT_RGB)
            src.setRGB(0, 0, b.widthPx, b.heightPx, b.pixel, 0, b.widthPx)
            val small = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
            small.createGraphics().apply {
                drawImage(areaAveraged(src, w, h), 0, 0, null)
                dispose()
            }
            val px = small.getRGB(0, 0, w, h, null, 0, w)
            val newOne = IntArray(b.widthPx * b.heightPx)
            for (y in 0 until b.heightPx) {
                val qy = (y.toLong() * h / b.heightPx).toInt()
                for (x in 0 until b.widthPx) newOne[y * b.widthPx + x] = px[qy * w + (x.toLong() * w / b.widthPx).toInt()]
            }
            Image(b.widthPx, b.heightPx, newOne)
        }
    }

    /** Nov 11: up to 12 templates per digit, as different as possible (before: 8 – too few for all variants). */
    const val PER_DIGIT = 12

    /** "Buyout Price: 28" in the Bid window – only the number after the colon (measured on bid-window.jpg). */
    val BUYOUT_IN_WINDOW = Rectangle(1440, 785, 1640, 845)

    /** Nov 23: inside of the two price fields in the filter window (white x 1023–1283 and 1430–1689, measured on filter-window.jpg). */
    val FILTER_MIN_TEXT = Rectangle(1024, 552, 1200, 618)
    val FILTER_MAX_TEXT = Rectangle(1431, 552, 1600, 618)

    /**
     * Collect all samples; [withoutReport]: leave out the crops of this error report, [withoutImage]: leave out this test
     * image (both for the cross-check).
     */
    fun collect(withoutReport: String? = null, problems: MutableList<String> = ArrayList(), withoutImage: String? = null): Map<Font, List<Probe>> {
        val samples = HashMap<Font, MutableList<Probe>>()
        fun take(name: String, picture: Image, fieldRect: Rectangle, font: Font, text: String, minHeight: Int = 14, fromRight: Boolean = false) {
            for (small in listOf(false, true)) {
                var gl = DigitReader.glyphs(if (small) asSmallScreen(picture) else picture, fieldRect, font, minHeight)
                if (fromRight) gl = gl.takeLast(text.length)
                if (gl.size != text.length) {
                    problems += (if (small) "[$SMALL_WIDTH x $SMALL_HEIGHT] " else "") +
                        "$name $font '$text': ${gl.size} blobs instead of ${text.length} (heights ${gl.map { it.heightPx }})"
                    continue
                }
                gl.forEachIndexed { i, g -> samples.getOrPut(font) { ArrayList() } += Probe(text[i], g.feature(), g.aspect, small) }
            }
        }
        // SG at the top right does not matter for the decisions – so learn from all images (otherwise digits are missing).
        for (e in Reading.allEntries.filter { it.name != withoutImage }) {
            e.sg?.let { take(e.name, TestImages.loadImage(e.name), Recognizer.SG_FIELD, Font.SG, it.toString(), 18) }
        }
        for (e in Reading.allEntries.filter { it.learn && it.name != withoutImage }) {
            val b = TestImages.loadImage(e.name)
            e.counter?.let { take(e.name, b, Recognizer.COUNTER_FIELD, Font.WHITE, it.toString()) }
            e.currentBidValue?.let { take(e.name, b, Recognizer.CURRENT_BID_FIELD, Font.BRIGHT, it.toString()) }
            e.confirmWindow?.let { take(e.name, b, Recognizer.CONFIRM_FIELD, Font.BROWN, it.toString(), 16, fromRight = true) }
            e.bidField?.let { take(e.name, b, Recognizer.BID_FIELD, Font.FIELD, it.toString()) }
            for (z in e.rows.filter { !it.covered }) {
                take(e.name, b, Recognizer.priceField(z.topY), Font.WHITE, z.price.toString())
                z.buyoutAmount?.let { take(e.name, b, Recognizer.buyoutField(z.topY), Font.WHITE, it.toString()) }
                z.stamp?.let { take(e.name, b, Recognizer.timeField(z.topY), Font.GREEN, it) }
                z.stats.forEachIndexed { i, w -> take(e.name, b, Recognizer.valueField(z.topY, i), Font.RED, w.toString(), 16) }
            }
        }
        take("bid-window Buyout", TestImages.loadImage("bid-window"), BUYOUT_IN_WINDOW, Font.BRIGHT, "28")
        take("limit-50-status-7 Buyout", TestImages.loadImage("limit-50-status-7"), BUYOUT_IN_WINDOW, Font.BRIGHT, "109")
        // Nov 23 (review round 3): the price fields of the filter window have the same font as the bid field ("10" and "18"
        // on filter-window.jpg) – they give the 0 and the 8.
        if (withoutImage != "filter-window") {
            take("filter-window min", TestImages.loadImage("filter-window"), FILTER_MIN_TEXT, Font.FIELD, "10")
            take("filter-window max", TestImages.loadImage("filter-window"), FILTER_MAX_TEXT, Font.FIELD, "18")
        }
        for (p in LearnDigits.allEntries.filter { it.report != withoutReport }) {
            if (p.kind == "confirm") take(p.file, p.picture, p.fieldRect, Font.BROWN, p.figure, 16, fromRight = true)
            else take(p.file, p.picture, p.fieldRect, p.font, p.figure, p.minHeight)
        }
        return samples
    }

    /** Per digit up to [PER_DIGIT] samples, as different as possible (always add the one that is furthest away). */
    fun selection(group: List<Probe>, count: Int = PER_DIGIT): List<Probe> {
        if (group.size <= count) return group
        val selected = arrayListOf(group.first())
        while (selected.size < count) {
            selected += group.filter { it !in selected }.maxBy { p -> selected.minOf { distance(p, it) } }
        }
        return selected
    }

    private fun distance(a: Probe, b: Probe): Float {
        var d = 0f
        for (i in a.feature.indices) {
            val e = a.feature[i] - b.feature[i]
            d += e * e
        }
        return d / a.feature.size + 1.5f * (a.aspect - b.aspect) * (a.aspect - b.aspect)
    }

    /** A template exactly as it is written in DigitTemplates.kt (values 0–9, aspect ratio to 3 digits). */
    fun valuesText(p: Probe) = p.feature.joinToString("") { ((it * 9f) + 0.5f).toInt().coerceIn(0, 9).toString() }
    fun aspectText(p: Probe) = String.format(Locale.ROOT, "%.3f", p.aspect)

    /**
     * The templates of one font: per digit up to [PER_DIGIT] from the reference screenshots, then (Nov 29) up to
     * [PER_DIGIT] from their 2424 x 1080 versions – chosen separately, so the small screen does not push out templates
     * of the reference phone.
     */
    fun selected(samples: List<Probe>): List<Probe> = samples.groupBy { it.sign }.toSortedMap().flatMap { (_, g) ->
        selection(g.filter { !it.small }) + selection(g.filter { it.small })
    }

    fun templates(samples: Map<Font, List<Probe>>): Map<Font, List<Template>> = Font.values().associateWith { s ->
        selected(samples[s].orEmpty()).map { Template(it.sign, aspectText(it).toFloat(), valuesText(it)) }
    }
}

class DigitLearningTest {

    @AfterEach
    fun back() {
        DigitReader.templatesSource = { DigitTemplates.forFont(it) }
        DigitReader.clearCache()
    }

    /** Rewrites DigitTemplates.kt. Only with LEARN=1 (`LEARN=1 gradle :core:test --tests '*DigitLearning*'`). */
    @Test
    fun `learn digits`() {
        assumeTrue(System.getenv("LEARN") == "1", "Only with LEARN=1")
        val problems = ArrayList<String>()
        val samples = DigitLearning.collect(problems = problems)
        problems.forEach { println("PROBLEM: $it") }

        val code = StringBuilder()
        code.append("package io.github.hustlebot.ihauctionbot.core.image\n\n")
        code.append("// Generated automatically by DigitLearningTest (LEARN=1) from the screenshots in testimages/\n")
        code.append("// (and, Nov 29, from the same screenshots at 2424 x 1080 - Pixel 10 size).\n")
        code.append("// Do not edit by hand – let it learn again.\n")
        code.append("internal object DigitTemplates {\n")
        code.append("    fun for(font: Font): List<Template> = when (font) {\n")
        for (s in Font.values()) code.append("        Font.$s -> ${s.name.lowercase(Locale.ROOT)}\n")
        code.append("    }\n\n")
        for (s in Font.values()) {
            code.append("    private val ${s.name.lowercase(Locale.ROOT)}: List<Template> = listOf(\n")
            for (p in DigitLearning.selected(samples[s].orEmpty())) {
                code.append("        Template('${p.sign}', ${DigitLearning.aspectText(p)}f, \"${DigitLearning.valuesText(p)}\"),\n")
            }
            code.append("    )\n\n")
        }
        code.setLength(code.length - 1)
        code.append("}\n")
        val goal = File("src/main/kotlin/io/github/hustlebot/ihauctionbot/core/image/DigitTemplates.kt")
        goal.writeText(code.toString())
        println("Written: ${goal.absolutePath}")
        for (s in Font.values()) {
            println("$s: " + samples[s].orEmpty().groupBy { it.sign }.toSortedMap().map { "${it.key}×${it.value.size}" })
        }
    }

    /** The saved templates are exactly the ones learned from the images (nobody forgot to learn again). */
    @Test
    fun `DigitTemplates match the learning images`() {
        val newOne = DigitLearning.templates(DigitLearning.collect())
        for (s in Font.values()) {
            val old = DigitTemplates.forFont(s).map { "${it.sign}${it.aspect}" }
            assertEquals(newOne.getValue(s).map { "${it.sign}${it.aspect}" }, old, "$s: let DigitTemplates.kt learn again (LEARN=1)")
        }
    }

    /**
     * Nov 11: cross-check. Learn without the crops of ONE error report and then read exactly those: they may
     * be unreadable (then the bot asks again), but NEVER wrong.
     */
    @Test
    fun `cross-check - numbers of an error report that was not learned are never misread`() {
        val reports = LearnDigits.allEntries.map { it.report }.distinct()
        val rows = ArrayList<String>()
        val wrong = ArrayList<String>()
        for (b in reports) {
            val templates = DigitLearning.templates(DigitLearning.collect(withoutReport = b))
            DigitReader.templatesSource = { templates.getValue(it) }
            DigitReader.clearCache()
            var correct = 0
            var unreadable = 0
            val samples = LearnDigits.allEntries.filter { it.report == b }
            for (p in samples) {
                when (LearnDigits.readScreen(p)) {
                    p.figure -> correct++
                    null -> unreadable++
                    else -> wrong += "${p.file}: ${LearnDigits.readScreen(p)}"
                }
            }
            rows += "report $b not learned: ${samples.size} numbers, correct $correct, not readable $unreadable"
        }
        println(rows.joinToString("\n"))
        assertTrue(wrong.isEmpty(), "Misread:\n" + wrong.joinToString("\n"))
    }

    /**
     * Nov 12: cross-check for the new images from the phone (PNG, full resolution) – learn without the image and then
     * read it: counter "Bidding Items", SG, price (Bidding Price), buyout (Buyout Price), remaining time and stats are
     * correct or not readable, but NEVER wrong.
     */
    @Test
    fun `cross-check - new phone images are never misread without learning`() {
        val wrong = ArrayList<String>()
        val rows = ArrayList<String>()
        for (name in listOf("my-bids-41")) {
            val templates = DigitLearning.templates(DigitLearning.collect(withoutImage = name))
            DigitReader.templatesSource = { templates.getValue(it) }
            DigitReader.clearCache()
            val e = Reading.allEntries.first { it.name == name }
            val s = Recognizer.recognize(TestImages.loadImage(name))
            var correct = 0
            var unreadable = 0
            fun inspect(what: String, shouldBe: Any?, actual: Any?) {
                when (actual) {
                    shouldBe -> correct++
                    null -> unreadable++
                    else -> wrong += "$name $what: $actual instead of $shouldBe"
                }
            }
            inspect("Bidding Items", e.counter, s.ongoingBids)
            inspect("SG", e.sg, s.sg)
            for (w in e.rows) {
                val z = s.rows.firstOrNull { kotlin.math.abs(it.topY - w.topY) <= 3 } ?: continue
                inspect("row ${w.topY} price", w.price, z.price)
                inspect("row ${w.topY} buyout", w.buyoutAmount, z.buyoutPrice)
                val sec = w.stamp?.let { it.substring(0, 2).toInt() * 3600 + it.substring(2, 4).toInt() * 60 + it.substring(4, 6).toInt() }
                inspect("row ${w.topY} remaining time", sec, z.timeLeftSec)
                w.stats.forEachIndexed { i, figure -> inspect("row ${w.topY} stat ${i + 1}", figure, z.stats[i]) }
            }
            rows += "$name not learned: correct $correct, not readable $unreadable"
        }
        println(rows.joinToString("\n"))
        assertTrue(wrong.isEmpty(), "Misread:\n" + wrong.joinToString("\n"))
    }
}
