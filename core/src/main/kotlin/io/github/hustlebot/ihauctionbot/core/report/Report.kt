package io.github.hustlebot.ihauctionbot.core.report

import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Json
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.SearchRule
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Error reports (Nov 9).
 *
 * So that one can look up later what the bot saw and did: version, settings WITHOUT
 * secrets, the log since the start and the last ~20 screenshots with what recognition found
 * in them. One folder Report-<date>/ per report, in the app's private storage.
 *
 * Privacy: never a screenshot while the secondary password window is open or shortly after the bot
 * entered the password. The password is never in the report.
 */
object ReportNames {
    const val INFO = "info.txt"
    const val LOG = "log.txt"

    /** At most this many screenshots per report. */
    const val MAX_IMAGES = 20

    /**
     * Nov 9 (field test 1.9): subfolder for learning images – full-resolution crops of numbers that were
     * there but not readable. The missing digits are learned from them.
     */
    const val LEARN_FOLDER = "learnDigits"

    /** At most this many learning images per report (only one per spot). */
    const val MAX_LEARN_IMAGES = 30

    private val FOLDER_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    private val IMAGE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmmss_SSS")
    private val FOLDER_PATTERN = Regex("^Report-\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}$")
    private val IMAGE_PATTERN = Regex("^image_\\d{2}_\\d{6}_\\d{3}\\.(jpg|json)$")
    private val LEARN_PATTERN = Regex("^$LEARN_FOLDER/[A-Za-z0-9_.+-]{1,140}\\.png$")

    /**
     * Review before publishing (Nov 22): subfolder for the screenshots the bot saved itself (diagnostics at the start,
     * unknown or unsure screens, an unknown window after "Buyout Price"). They used to go to the public gallery; now they
     * stay inside the app, and the newest of a run go into the report.
     */
    const val SAVED_FOLDER = "saved"

    /** The kinds of saved screenshots (beginning of the file name). */
    val SAVED_KINDS = setOf("diagnose", "unsure", "buyout")
    private val SAVED_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")
    private val SAVED_FILE = Regex("^(diagnose|unsure|buyout)_\\d{8}_\\d{6}_\\d{3}\\.png$")

    /** File name of a saved screenshot, e.g. "unsure_20261122_174501_250.png" (unknown kinds become "unsure"). */
    fun savedImage(kind: String, stamp: LocalDateTime): String =
        (if (kind in SAVED_KINDS) kind else "unsure") + "_" + SAVED_FORMAT.format(stamp) + ".png"

    /** Is [name] (without folder) the file name of a saved screenshot? */
    fun isSavedImage(name: String): Boolean = SAVED_FILE.matches(name)

    /** e.g. "Report-2026-11-09_17-53-20". */
    fun folder(stamp: LocalDateTime): String = "Report-" + FOLDER_FORMAT.format(stamp)

    fun isReportFolder(name: String): Boolean = FOLDER_PATTERN.matches(name)

    /** File name without extension for screenshot no. [num] (1, 2, …), e.g. "image_03_175307_120". */
    fun imageBase(num: Int, stamp: LocalTime): String {
        require(num in 0..99) { "Image number $num" }
        return "image_" + num.toString().padStart(2, '0') + "_" + IMAGE_FORMAT.format(stamp)
    }

    /** Only these files belong to a report – nothing else ever goes into it. */
    fun belongsToReport(file: String): Boolean =
        file == INFO || file == LOG || IMAGE_PATTERN.matches(file) ||
            (LEARN_PATTERN.matches(file) && ".." !in file) ||
            (file.startsWith("$SAVED_FOLDER/") && isSavedImage(file.removePrefix("$SAVED_FOLDER/")))

    /**
     * Name of a learning image in the report, e.g. "learnDigits/175307_120_price_z676_3074-3169-24.png" or with the
     * expected value "…_currentBidValue_bid-window_expected-47.png". Only simple characters, so that the path is safe.
     */
    fun learnImage(stamp: LocalTime, fieldRect: String, context: String, expected: String?): String {
        fun clean(t: String) = t.replace(Regex("[^A-Za-z0-9_.+-]"), "-").replace(Regex("\\.{2,}"), ".").trim('.', '-')
        val parts = listOfNotNull(
            IMAGE_FORMAT.format(stamp), clean(fieldRect).ifEmpty { "number" }, clean(context).takeIf { it.isNotEmpty() },
            expected?.let { "expected-" + clean(it) },
        )
        return "$LEARN_FOLDER/" + parts.joinToString("_").take(140) + ".png"
    }
}

/** What recognition found on a screenshot, as JSON (one file next to every report screenshot). */
object ReportJson {

    fun screen(s: Screen, stamp: LocalTime, botDeed: String?): String = buildString {
        fun t(x: String) = Json.text(x)
        fun n(x: Int?) = x?.toString() ?: "null"
        append("{")
        append("\"time\":").append(t(stamp.toString()))
        append(",\"place\":").append(t(s.place.name))
        append(",\"placeText\":").append(t(s.place.text))
        append(",\"sg\":").append(n(s.sg))
        append(",\"ongoingBids\":").append(n(s.ongoingBids))
        append(",\"currentBidValue\":").append(n(s.currentBidValue))
        append(",\"confirmPrice\":").append(n(s.confirmPrice))
        // Nov 22 (buyout): "Buyout Price: N" in the Bid window.
        append(",\"buyoutPrice\":").append(n(s.buyoutPrice))
        // Nov 23 (review round 3): the number in the bid field of the Bid window (what "Bid" really bids).
        append(",\"bidField\":").append(n(s.bidField))
        append(",\"bidFieldPattern\":").append(s.bidFieldPattern?.let { t(it) } ?: "null")
        // Nov 26: plus the text read in the band and what it was taken for (only when there is a text).
        append(",\"message\":").append(
            s.notice?.let { m ->
                "{\"width\":${m.widthPx},\"short\":${m.short}" +
                    (m.text?.let { ",\"text\":${t(it)},\"kind\":${m.kind?.let { a -> t(a.name) } ?: "null"}" } ?: "") + "}"
            } ?: "null",
        )
        append(",\"sorting\":").append(t(s.sorting.name))
        append(",\"filterMinDigitCount\":").append(n(s.filterMinDigitCount))
        append(",\"filterMaxDigitCount\":").append(n(s.filterMaxDigitCount))
        append(",\"buttons\":{")
        append(s.buttons.entries.sortedBy { it.key.name }.joinToString(",") { (k, p) -> "${t(k.name)}:[${p.x},${p.y}]" })
        append("}")
        append(",\"filterSelected\":[")
        append(s.filterFields.filter { it.selected }.joinToString(",") { t(it.tier) })
        append("]")
        append(",\"rows\":[")
        append(
            s.rows.joinToString(",") { z ->
                "{\"top\":${z.topY},\"covered\":${z.covered},\"id\":${z.id?.let { t(it) } ?: "null"},\"price\":${n(z.price)},\"buyout\":${n(z.buyoutPrice)}," +
                    "\"timeLeftSec\":${n(z.timeLeftSec)},\"hasTimeLeft\":${z.hasTimeLeft}," +
                    "\"values\":[${z.stats.joinToString(",") { n(it) }}],\"sign\":${t(z.sign.name)}," +
                    "\"cross\":${z.outbidCross},\"tier\":${z.tier?.let { t(it.toString()) } ?: "null"}," +
                    "\"tap\":[${z.performTap.x},${z.performTap.y}]}"
            },
        )
        append("]")
        append(",\"unreadable\":[")
        append(s.unreadable.joinToString(",") { u -> "{\"field\":${t(u.fieldRect)},\"context\":${t(u.context)},\"area\":[${u.x0},${u.y0},${u.x1},${u.y1}]}" })
        append("]")
        append(",\"botDeed\":").append(botDeed?.let { t(it) } ?: "null")
        append("}")
    }
}

/** Privacy for report screenshots (Nov 9): never the secondary password window, never shortly after typing it. */
object ReportPrivacy {
    /** No screenshots are taken for this long after the password was entered. */
    const val AFTER_PASSWORD_MS = 60_000L

    fun imageAllowed(place: Place?, nowMs: Long, noImagesUntilMs: Long): Boolean =
        place != Place.SECONDARY_PASSWORD && nowMs >= noImagesUntilMs
}

/**
 * Is the bot stuck? (Nov 9): no action on the same screen for [boundMs], although it is not
 * waiting on purpose (e.g. 50 bids, budget planned, pause). Then at most one automatic report
 * every [gapMs].
 */
class Stall(val boundMs: Long = 45_000, val gapMs: Long = 600_000) {
    private var since: Long? = null
    private var place: Place? = null
    private var lastReport: Long? = null

    /** A new run starts (the gap between two reports is kept). */
    fun start(nowMs: Long) {
        since = nowMs
        place = null
    }

    /** The bot tapped/swiped/typed. */
    fun acted(nowMs: Long) {
        since = nowMs
    }

    /** true = send an automatic report now. */
    fun inspect(nowMs: Long, seen: Place?, waitsOnPurpose: Boolean): Boolean {
        if (waitsOnPurpose || seen != place) {
            place = seen
            since = nowMs
            return false
        }
        val s = since ?: return false
        if (nowMs - s < boundMs) return false
        lastReport?.let { if (nowMs - it < gapMs) return false }
        lastReport = nowMs
        since = nowMs
        return true
    }
}

/** The last [max] entries (the oldest drop out). Safe for several threads. */
class ImageBuffer<T>(val max: Int = ReportNames.MAX_IMAGES) {
    private val list = ArrayDeque<T>()

    @Synchronized
    fun addition(t: T) {
        list.addLast(t)
        while (list.size > max) list.removeFirst()
    }

    @Synchronized
    fun allEntries(): List<T> = list.toList()

    @Synchronized
    fun clearAll() = list.clear()

    @get:Synchronized
    val itemSize: Int get() = list.size
}

/** Text for info.txt – ONLY yes/no for the password, never the value itself. */
object ReportText {

    fun info(
        stamp: LocalDateTime,
        reason: String,
        version: String,
        device: String,
        android: String,
        rules: List<SearchRule>,
        goalCopies: Int,
        endAt: LocalTime?,
        sgBudget: Int?,
        screenKeepOn: Boolean,
        screenDark: Boolean,
        hasSecondaryPassword: Boolean,
        state: String,
        /** More lines for "Settings:" from a hook of the app (never a secret value, only yes/no). */
        extra: List<String> = emptyList(),
    ): String = buildString {
        appendLine("Error report from $stamp")
        appendLine("Reason: $reason")
        appendLine("App version: $version")
        appendLine("Phone: $device, Android $android")
        appendLine()
        appendLine("Settings:")
        if (rules.isEmpty()) appendLine("  (no rule)")
        rules.forEachIndexed { i, r -> appendLine("  Rule ${i + 1}: $r") }
        appendLine("  Goal: " + if (goalCopies > 0) "$goalCopies copies" else "no limit")
        appendLine("  End at: " + (endAt?.toString() ?: "no time"))
        appendLine("  SG budget: " + (sgBudget?.let { "$it SG" } ?: "no limit"))
        appendLine("  Keep screen on: " + yesNo(screenKeepOn) + ", dark: " + yesNo(screenDark))
        appendLine("  Secondary password saved: " + yesNo(hasSecondaryPassword))
        extra.forEach { appendLine("  $it") }
        appendLine()
        appendLine("Status: $state")
    }

    private fun yesNo(b: Boolean) = if (b) "yes" else "no"
}
