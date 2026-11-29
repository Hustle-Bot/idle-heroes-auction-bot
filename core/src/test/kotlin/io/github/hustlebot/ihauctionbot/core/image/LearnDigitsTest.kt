package io.github.hustlebot.ihauctionbot.core.image

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Nov 11: crops from the error reports from the phone (folder testimages/digits, full resolution) that the
 * bot could NOT read back then. The correct value is in the file name (read off by hand):
 * <report>_<nr>_<kind>_<value>.png – report: time of the error report, art: price, buyout, time, current,
 * confirm, value, counter.
 * Nov 12: "counter" = "Bidding Items: N" in My Biddings (crop exactly Recognizer.COUNTER_FIELD). On the phone
 * "49" was not readable: the 9 was one pixel row lower than on the JPG test images and therefore too similar to the 0.
 */
object LearnDigits {
    data class Probe(val file: String, val report: String, val kind: String, val figure: String, val picture: Image) {
        val font: Font
            get() = when (kind) {
                "price", "buyout", "counter" -> Font.WHITE
                "time" -> Font.GREEN
                "current" -> Font.BRIGHT
                "confirm" -> Font.BROWN
                "value" -> Font.RED
                // Nov 23 (review round 3): the bid field in the Bid window (crops "..._field_54.png").
                "field" -> Font.FIELD
                else -> error("unknown kind $kind")
            }
        val minHeight: Int get() = if (kind == "confirm" || kind == "value") 16 else 14

        /** The whole crop is the field. */
        val fieldRect: Rectangle get() = Rectangle(0, 0, picture.widthPx, picture.heightPx)
    }

    // Owner 29.11.: the screenshots are not published – without them, the tests that need them are skipped.
    private val folder: File by lazy {
        listOf(File("../testimages/digits"), File("testimages/digits"), File("idle-heroes-bot/testimages/digits"))
            .firstOrNull { it.isDirectory }.also { org.junit.jupiter.api.Assumptions.assumeTrue(it != null, "test screenshots are not public – skipped") }!!
    }

    val allEntries: List<Probe> by lazy {
        folder.listFiles { f -> f.name.endsWith(".png") }!!.sortedBy { it.name }.map { f ->
            val parts = f.nameWithoutExtension.split("_")
            val img = ImageIO.read(f)
            val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
            Probe(f.name, parts[0], parts[2], parts[3], Image(img.width, img.height, px))
        }
    }

    /** Reads a sample the way the recognizer reads the field (confirm: only the last blobs = the number). */
    fun readScreen(p: Probe): String? {
        if (p.kind == "confirm") {
            // The crop is exactly Recognizer.CONFIRM_FIELD – put it into an empty image at the same spot.
            val f = Recognizer.CONFIRM_FIELD
            val large = IntArray(2712 * 1220)
            for (y in 0 until p.picture.heightPx) for (x in 0 until p.picture.widthPx) {
                large[(f.y0 + y) * 2712 + f.x0 + x] = p.picture.pixel[y * p.picture.widthPx + x]
            }
            return Recognizer.confirmPrice(Image(2712, 1220, large))?.toString()
        }
        return DigitReader.readScreen(p.picture, p.fieldRect, p.font, p.minHeight)?.text
    }
}

class LearnDigitsTest {

    /** Nov 11: every number the bot could not read on the phone is now read correctly. */
    @Test
    fun `all crops from the error reports are read correctly`() {
        val wrong = LearnDigits.allEntries.mapNotNull { p ->
            DigitReader.clearCache()
            val readValue = LearnDigits.readScreen(p)
            if (readValue == p.figure) null else "${p.file}: read $readValue"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `diagnosis of the learning digits`() {
        assumeTrue(System.getenv("DIAGNOSE") == "1", "Only with DIAGNOSE=1")
        var good = 0
        for (p in LearnDigits.allEntries) {
            DigitReader.clearCache()
            val gl = DigitReader.glyphs(p.picture, p.fieldRect, p.font, p.minHeight)
            val parts = gl.map { g ->
                val v = DigitReader.compare(g, p.font)
                "${v?.first}(${"%.3f".format(v?.second ?: 9f)} ${g.widthPx}x${g.heightPx})"
            }
            val readValue = LearnDigits.readScreen(p)
            if (readValue == p.figure) good++
            println("${if (readValue == p.figure) "OK  " else "FAIL"} ${p.file} ${p.picture.widthPx}x${p.picture.heightPx} expected ${p.figure} read $readValue  ${parts.joinToString(" ")}")
        }
        println("Correct: $good of ${LearnDigits.allEntries.size}")
    }

    /** DIAG_IMAGE=<path> DIAG_FIELD=x0,y0,x1,y1 (reference) DIAG_FONT=RED DIAG_MINH=16 */
    @Test
    fun `diagnosis of a field`() {
        val path = System.getenv("DIAG_IMAGE")
        assumeTrue(path != null, "Only with DIAG_IMAGE")
        val img = ImageIO.read(File(path!!))
        val b = Image(img.width, img.height, img.getRGB(0, 0, img.width, img.height, null, 0, img.width)).toReference()
        val (x0, y0, x1, y1) = System.getenv("DIAG_FIELD")!!.split(",").map { it.trim().toInt() }
        val s = Font.valueOf(System.getenv("DIAG_FONT") ?: "WHITE")
        val r = Rectangle(x0, y0, x1, y1)
        val minH = System.getenv("DIAG_MINH")?.toInt() ?: 14
        for (g in DigitReader.glyphs(b, r, s, minH)) {
            val v = DigitReader.compare(g, s)
            println("Blob x${g.x0}-${g.x1} ${g.widthPx}x${g.heightPx} → ${v?.first} ${"%.3f".format(v?.second ?: 9f)}")
        }
        println("read: ${DigitReader.readScreen(b, r, s, minH)?.text}")
    }

    @Test
    fun `diagnosis of other fonts`() {
        assumeTrue(System.getenv("DIAGNOSE") == "1", "Only with DIAGNOSE=1")
        for (p in LearnDigits.allEntries.filter { it.kind == "current" || it.kind == "confirm" }) {
            var gl = DigitReader.glyphs(p.picture, p.fieldRect, p.font, p.minHeight)
            if (p.kind == "confirm") gl = gl.takeLast(p.figure.length)
            gl.forEachIndexed { i, g ->
                val row = Font.values().joinToString(" ") { s ->
                    val v = DigitTemplates.forFont(s)
                    if (v.isEmpty()) "$s:-" else {
                        val m = g.feature()
                        val best = v.groupBy { it.sign }.mapValues { (_, l) ->
                            l.minOf { t ->
                                var d = 0f
                                for (k in m.indices) { val e = m[k] - t.feature[k]; d += e * e }
                                d / m.size + 1.5f * (g.aspect - t.aspect) * (g.aspect - t.aspect)
                            }
                        }.entries.sortedBy { it.value }
                        "$s:${best[0].key}(${"%.3f".format(best[0].value)})/${best.getOrNull(1)?.key}(${"%.3f".format(best.getOrNull(1)?.value ?: 9f)})"
                    }
                }
                println("${p.file} should be ${p.figure[i]} ${g.widthPx}x${g.heightPx} side ${"%.2f".format(g.aspect)} → $row")
            }
        }
    }
}
