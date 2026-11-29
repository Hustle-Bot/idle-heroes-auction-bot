package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Screen
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Nov 11: tool for checking – reads any number of images with the recognizer and writes one line (JSON) per image
 * with everything that was recognized. Only with EXCERPT_LIST=<file with image paths> and
 * EXCERPT_GOAL=<output file>; in a normal test run nothing happens.
 */
class RecognizerExcerptTest {

    @Test
    fun `write recognizer extract`() {
        val list = System.getenv("EXCERPT_LIST")
        val goal = System.getenv("EXCERPT_GOAL")
        assumeTrue(list != null && goal != null, "Only with EXCERPT_LIST and EXCERPT_GOAL")
        val extract = StringBuilder()
        for (path in File(list!!).readLines().filter { it.isNotBlank() }) {
            val img = ImageIO.read(File(path)) ?: error("Image $path not readable")
            val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
            DigitReader.clearCache()
            val s = Recognizer.recognize(Image(img.width, img.height, px))
            extract.append("{\"image\":\"").append(path).append("\",").append(json(s)).append("}\n")
        }
        File(goal!!).writeText(extract.toString())
    }

    companion object {
        fun json(s: Screen): String {
            fun n(v: Any?) = if (v == null) "null" else if (v is String || v is Char) "\"$v\"" else v.toString()
            val rows = s.rows.joinToString(",") { z ->
                "{\"top\":${z.topY},\"price\":${n(z.price)},\"buyout\":${n(z.buyoutPrice)},\"timeLeft\":${n(z.timeLeftSec)}," +
                    "\"hasTimeLeft\":${z.hasTimeLeft},\"values\":[${z.stats.joinToString(",") { n(it) }}],\"sign\":\"${z.sign}\"," +
                    "\"cross\":${z.outbidCross},\"crossPoint\":${z.crossPoint?.let { "[${it.x},${it.y}]" } ?: "null"}," +
                    "\"tier\":${n(z.tier)},\"covered\":${z.covered}}"
            }
            val unreadable = s.unreadable.joinToString(",") { "\"${it.fieldRect}@${it.context}\"" }
            val buttons = s.buttons.entries.joinToString(",") { "\"${it.key}\":[${it.value.x},${it.value.y}]" }
            val filter = s.filterFields.filter { it.selected }.joinToString(",") { "\"${it.tier}\"" }
            return "\"place\":\"${s.place}\",\"sg\":${n(s.sg)},\"ongoingBids\":${n(s.ongoingBids)},\"noBids\":${s.noBids}," +
                "\"currentBidValue\":${n(s.currentBidValue)},\"confirmPrice\":${n(s.confirmPrice)}," +
                "\"message\":${s.notice?.let { "{\"width\":${it.widthPx},\"short\":${it.short}}" } ?: "null"}," +
                "\"sorting\":\"${s.sorting}\",\"filterMinDigitCount\":${n(s.filterMinDigitCount)},\"filterMaxDigitCount\":${n(s.filterMaxDigitCount)}," +
                "\"filterSelected\":[$filter],\"buttons\":{$buttons},\"rows\":[$rows],\"unreadable\":[$unreadable]"
        }
    }
}
