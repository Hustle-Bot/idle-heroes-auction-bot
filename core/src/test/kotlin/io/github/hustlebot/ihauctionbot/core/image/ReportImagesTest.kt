package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Place
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/**
 * Nov 11: "Image and number recognition should work 100 %." Checks the recognizer on ALL real images:
 * test images (full resolution) and all images from the error reports (half resolution).
 *
 * Rule as always: better "not readable" than wrong. In the report images (half resolution) the digits are
 * only half as large as on the phone – there the bot does not have to be able to read them, but must NEVER misread them.
 * Everything else (place, rows, badges, clock/hammer/X, message, sort order, filter) must be right there too.
 */
class ReportImagesTest {

    /** Counts per field: correct / not readable / wrong. */
    class Counting {
        val fields = LinkedHashMap<String, IntArray>()
        val errors = ArrayList<String>()

        fun structure(fieldRect: String, ok: Boolean, text: () -> String) {
            val z = fields.getOrPut(fieldRect) { IntArray(3) }
            if (ok) z[0]++ else { z[2]++; errors += "$fieldRect: ${text()}" }
        }

        fun number(fieldRect: String, shouldBe: Any?, actual: Any?, where: String) {
            val z = fields.getOrPut(fieldRect) { IntArray(3) }
            when (actual) {
                shouldBe -> z[0]++
                null -> z[1]++
                else -> { z[2]++; errors += "$fieldRect WRONG: $where – read $actual instead of $shouldBe" }
            }
        }

        val wrongOnes get() = errors.filter { " WRONG: " in it }
        val structureError get() = errors.filter { " WRONG: " !in it }
    }

    companion object {
        private fun timeInSec(t: String) = t.substring(0, 2).toInt() * 3600 + t.substring(2, 4).toInt() * 60 + t.substring(4, 6).toInt()

        /** Compares a recognition with what is really on the image. */
        fun inspect(e: Expected, s: Screen, z: Counting) {
            val n = e.name
            z.structure("place", e.place == s.place) { "$n: ${s.place} instead of ${e.place}" }
            if (e.place != s.place) return
            e.sg?.let { z.number("SG", it, s.sg, n) }
            e.counter?.let { z.number("Bidding Items", it, s.ongoingBids, n) }
            e.currentBidValue?.let { z.number("Current Bid", it, s.currentBidValue, n) }
            e.confirmWindow?.let { z.number("Starry Gems spent", it, s.confirmPrice, n) }
            // Nov 23 (review round 3): the bid field (half resolution: usually not readable, but never wrong).
            e.bidField?.let { z.number("bid field", it, s.bidField, n) }
            when (e.notice) {
                true -> z.structure("message", s.notice != null && s.notice!!.short == e.messageShort) { "$n: ${s.notice} (short expected: ${e.messageShort})" }
                false -> z.structure("message", s.notice == null) { "$n: ${s.notice} instead of none" }
                null -> {}
            }
            e.sorting?.let { shouldBe -> z.structure("sort order", shouldBe == s.sorting) { "$n: ${s.sorting} instead of $shouldBe" } }
            e.filterSelected?.let { shouldBe ->
                val actual = s.filterFields.filter { it.selected }.map { it.tier }
                z.structure("filter rank", shouldBe == actual) { "$n: $actual instead of $shouldBe" }
            }
            e.filterDigitCount?.let { shouldBe ->
                z.structure("filter price fields", shouldBe == (s.filterMinDigitCount to s.filterMaxDigitCount)) { "$n: ${s.filterMinDigitCount}/${s.filterMaxDigitCount} instead of $shouldBe" }
            }
            if (e.place != Place.MARKET && e.place != Place.MY_BIDS) return
            val sameAs = e.rows.size == s.rows.size && e.rows.zip(s.rows).all { (w, i) -> kotlin.math.abs(w.topY - i.topY) <= 3 }
            z.structure("rows found", sameAs) { "$n: ${s.rows.map { it.topY }} instead of ${e.rows.map { it.topY }}" }
            if (!sameAs) return
            for ((w, i) in e.rows.zip(s.rows)) {
                val where = "$n row ${w.topY}"
                z.structure("covered (message)", w.covered == i.covered) { "$where: ${i.covered} instead of ${w.covered}" }
                if (w.covered || i.covered) continue
                z.structure("rank badge", w.tier == null || w.tier == i.tier) { "$where: ${i.tier} instead of ${w.tier}" }
                z.structure("clock/hammer", w.sign == i.sign) { "$where: ${i.sign} instead of ${w.sign}" }
                z.structure("red X", w.cross == i.outbidCross) { "$where: ${i.outbidCross} instead of ${w.cross}" }
                if (w.stamp != "~") z.structure("remaining time there?", (w.stamp != null) == i.hasTimeLeft) { "$where: hasTimeLeft ${i.hasTimeLeft}" }
                z.number("price", w.price, i.price, where)
                z.number("buyout", w.buyoutAmount, i.buyoutPrice, where)
                if (w.stamp != null && w.stamp != "*" && w.stamp != "~" && !w.timeUnreadable) z.number("remaining time", timeInSec(w.stamp), i.timeLeftSec, where)
                for (k in 0..2) z.number("stats (row ID)", w.stats[k], i.stats[k], "$where stat ${k + 1}")
            }
        }

        fun table(title: String, z: Counting): String {
            val sb = StringBuilder("== $title ==\n")
            sb.append(String.format("%-22s %8s %10s %7s %6s\n", "field", "correct", "unreadable", "WRONG", "rate"))
            for ((f, w) in z.fields) {
                val n = w.sum()
                sb.append(String.format("%-22s %8d %10d %7d %5.0f%%\n", f, w[0], w[1], w[2], 100.0 * w[0] / n))
            }
            return sb.toString()
        }
    }

    @TestFactory
    fun `report images - place, rows, badges, icons, message are right, no number wrong`(): List<DynamicTest> =
        ReportReading.allEntries.map { e ->
            DynamicTest.dynamicTest(e.name) {
                DigitReader.clearCache()
                val z = Counting()
                inspect(e, Recognizer.recognize(TestImages.loadImage(e.name)), z)
                assertTrue(z.errors.isEmpty(), z.errors.joinToString("\n"))
            }
        }

    /**
     * Nov 11: "The bot skips most Aspens." Aspen = dark knight with a purple faction sign and
     * glowing purple eyes. Every Aspen row on the full-resolution images must be found and read COMPLETELY
     * (stats = row ID, badge, price, buyout, remaining time, clock). Plus other dark hero images.
     */
    @Test
    fun `Aspen and other dark hero images - every row found and read completely`() {
        val aspen = mapOf(
            "market-rank-bids" to listOf(314, 676), "market-toast-success-2" to listOf(314),
            "market-rank-clock-1" to listOf(476), "market-rank-clock-2" to listOf(314, 857),
            "my-bids-50-crosses" to listOf(658, 839), "market-aspen-58" to listOf(423),
            // other dark images: blue skin / dark hair (2413-2651-39), skull faction (2025-4446-30)
            "market-aspen-58#dark" to listOf(967), "market-rank-clock-1#dark" to listOf(295),
        )
        var n = 0
        for ((lookupKey, topY) in aspen) {
            val name = lookupKey.substringBefore('#')
            val e = Reading.allEntries.first { it.name == name }
            DigitReader.clearCache()
            val s = Recognizer.recognize(TestImages.loadImage(name))
            for (t in topY) {
                val w = e.rows.first { it.topY == t }
                val z = s.rows.firstOrNull { kotlin.math.abs(it.topY - t) <= 3 }
                    ?: error("$name: row $t (${w.stats}) not found – found ${s.rows.map { it.topY }}")
                val where = "$name row $t"
                assertEquals(w.stats.joinToString("-"), z.id, "$where: row ID")
                assertEquals(w.tier, z.tier, "$where: rank badge")
                assertEquals(w.price, z.price, "$where: price")
                assertEquals(w.buyoutAmount, z.buyoutPrice, "$where: buyout")
                assertEquals(w.stamp?.let { timeInSec(it) }, z.timeLeftSec, "$where: remaining time")
                assertEquals(w.sign, z.sign, "$where: clock/hammer")
                assertEquals(w.cross, z.outbidCross, "$where: red X")
                n++
            }
        }
        // On the half-size report images: every Aspen row found, badge right (numbers: never wrong – see above).
        val aspenIds = setOf("3267-3360-33", "3074-3169-24", "2258-3337-37", "2468-2911-29", "2782-2587-27", "2906-2692-31",
            "2272-2844-45", "2060-2048-17", "3534-3170-25", "886-1354-14")
        for (e in ReportReading.allEntries) {
            val rows = e.rows.filter { !it.covered && it.stats.joinToString("-") in aspenIds }
            if (rows.isEmpty()) continue
            DigitReader.clearCache()
            val s = Recognizer.recognize(TestImages.loadImage(e.name))
            for (w in rows) {
                val z = s.rows.firstOrNull { kotlin.math.abs(it.topY - w.topY) <= 3 } ?: error("${e.name}: Aspen row ${w.topY} not found")
                assertEquals(w.tier, z.tier, "${e.name} row ${w.topY}: rank badge")
                assertEquals(w.sign, z.sign, "${e.name} row ${w.topY}: clock/hammer")
                n++
            }
        }
        assertTrue(n >= 30, "only $n Aspen rows checked")
    }

    /** With TEMPO=1: how long does the whole recognition take per image (without cache)? */
    @Test
    fun `measure recognition speed`() {
        assumeTrue(System.getenv("TEMPO") == "1", "Only with TEMPO=1")
        val images = (Reading.allEntries.filter { it.place == Place.MARKET || it.place == Place.MY_BIDS }).map { TestImages.loadImage(it.name) }
        repeat(3) { for (b in images) { DigitReader.clearCache(); Recognizer.recognize(b) } } // warm up
        val measurements = (1..25).map {
            val t0 = System.nanoTime()
            for (b in images) { DigitReader.clearCache(); Recognizer.recognize(b) }
            (System.nanoTime() - t0) / 1e6 / images.size
        }.sorted()
        println("TEMPO: ${images.size} list images, median %.2f ms per image (min %.2f)".format(measurements[12], measurements[0]))
    }

    /** With ACCURACY=1: how large are dropped pieces next to the digits on real images? (for LEFTOVERS_SHARE) */
    @Test
    fun `measure leftovers next to the digits`() {
        assumeTrue(System.getenv("ACCURACY") == "1", "Only with ACCURACY=1")
        val stats = ArrayList<Pair<Float, String>>()
        fun measure(b: Image, r: Rectangle, s: Font, minH: Int, shouldBe: String, where: String) {
            val z = DigitReader.decompose(b, r, s, minH)
            if (z.glyphs.isEmpty()) return
            val without = z.glyphs.joinToString("") { g -> DigitReader.compare(g, s)?.first?.toString() ?: "?" }
            stats += DigitReader.leftoversShare(z) to "$where $s should be $shouldBe blobs $without"
        }
        for (e in Reading.allEntries + ReportReading.allEntries) {
            val b = TestImages.loadImage(e.name).toReference()
            e.sg?.let { measure(b, Recognizer.SG_FIELD, Font.SG, 18, it.toString(), e.name) }
            e.currentBidValue?.let { measure(b, Recognizer.CURRENT_BID_FIELD, Font.BRIGHT, 14, it.toString(), e.name) }
            for (w in e.rows.filter { !it.covered }) {
                val where = "${e.name} z${w.topY}"
                measure(b, Recognizer.priceField(w.topY), Font.WHITE, 14, w.price.toString(), where)
                w.buyoutAmount?.let { measure(b, Recognizer.buyoutField(w.topY), Font.WHITE, 14, it.toString(), where) }
                w.stamp?.let { measure(b, Recognizer.timeField(w.topY), Font.GREEN, 14, it, where) }
                for (k in 0..2) measure(b, Recognizer.valueField(w.topY, k), Font.RED, 16, w.stats[k].toString(), where)
            }
        }
        for (p in LearnDigits.allEntries.filter { it.kind != "confirm" }) measure(p.picture, p.fieldRect, p.font, p.minHeight, p.figure, p.file)
        println("== Leftovers: ${stats.size} fields, the largest shares ==")
        val (half, full) = stats.partition { it.second.startsWith("reports/") }
        println("-- full resolution (${full.size} fields) --")
        full.sortedByDescending { it.first }.take(12).forEach { println("%.3f %s".format(it.first, it.second)) }
        println("-- half resolution (${half.size} fields) --")
        half.sortedByDescending { it.first }.take(6).forEach { println("%.3f %s".format(it.first, it.second)) }
    }

    /** With ACCURACY=1: table correct / not readable / wrong per field and image source. */
    @Test
    fun `accuracy per field`() {
        assumeTrue(System.getenv("ACCURACY") == "1", "Only with ACCURACY=1")
        val sources = listOf(
            "test images full, used for learning" to Reading.allEntries.filter { it.learn },
            "test images full, NOT learned" to Reading.allEntries.filter { !it.learn },
            "report images half resolution" to ReportReading.allEntries,
        )
        val extract = StringBuilder()
        for ((title, list) in sources) {
            val z = Counting()
            for (e in list) {
                DigitReader.clearCache()
                inspect(e, Recognizer.recognize(TestImages.loadImage(e.name)), z)
            }
            extract.append(table(title, z))
            z.errors.forEach { extract.append("  ").append(it).append('\n') }
        }
        val z = Counting()
        for (p in LearnDigits.allEntries) {
            DigitReader.clearCache()
            z.number("crop ${p.kind}", p.figure, LearnDigits.readScreen(p), p.file)
        }
        extract.append(table("learning digit crops full (error reports)", z))
        z.wrongOnes.forEach { extract.append("  ").append(it).append('\n') }
        println(extract)
    }
}
