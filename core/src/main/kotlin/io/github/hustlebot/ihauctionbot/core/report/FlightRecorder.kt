package io.github.hustlebot.ihauctionbot.core.report

import io.github.hustlebot.ihauctionbot.core.Action
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.Spot

/**
 * Nov 11 (wish: after every run "one can see where the bot taps and what it sees"): flight recorder.
 *
 * During a run the app keeps EVERY screenshot the bot evaluated from the last [FlightRecorderRules.MAX_AGE_MS]
 * (half size, JPEG, in the app's cache on the phone), plus one line per screenshot: time since the start, what
 * recognition saw and what the bot did in response (tap/swipe with points on the screen AND in
 * reference pixels, reason, waiting time). It goes into the error report: at the end of every run,
 * with the "bot is stuck" report and on special events (at most once in [FlightRecorderRules.EVENT_GAP_MS]).
 *
 * Privacy as with the report images: never a screenshot with the secondary password window or shortly after typing it –
 * such lines have no image.
 *
 * Only what works without Android is here (with tests): names, which images stay / go into a report, CSV, throttle.
 */

/** One line in the flight recorder. [file] = image name without extension (null = no image), [bytes] = size of image + JSON. */
data class FlightEntry(
    val timeMs: Long,
    val file: String?,
    val bytes: Long,
    val place: String,
    val botAction: String,
    val x: Int? = null,
    val y: Int? = null,
    val refX: Int? = null,
    val refY: Int? = null,
    val reason: String = "",
)

/** Names – only these files belong to the flight recorder in the report. */
object FlightRecorderNames {
    const val CSV = "flightRecorder.csv"
    private val IMAGE_PATTERN = Regex("^f_\\d{9}\\.(jpg|json)$")

    /** Name of an image (without extension), e.g. "f_000012750" = 12.75 s after the start. */
    fun imageBase(timeMs: Long): String = "f_" + timeMs.coerceIn(0, 999_999_999).toString().padStart(9, '0')

    /** An image or its JSON file (only in the report's subfolder for the flight recorder). */
    fun isImageFile(name: String): Boolean = IMAGE_PATTERN.matches(name)

    /** May this file go into the report folder itself? (the list – the images go into the subfolder.) */
    fun belongsTo(file: String): Boolean = file == CSV
}

object FlightRecorderRules {
    /** The images stay in the ring this long (3 minutes). */
    const val MAX_AGE_MS = 180_000L

    /** At most this much space on the phone. */
    const val MAX_RING_BYTES: Long = 40L * 1024 * 1024

    /** At most this much goes into one report (newest images first). */
    const val MAX_REPORT_BYTES: Long = 25L * 1024 * 1024

    /** A report because of a special event at most this often (the one at the end of a run always comes). */
    const val EVENT_GAP_MS = 600_000L

    /**
     * Nov 11 (review: far too much data per hour possible): reports because of an event or "bot is stuck"
     * only bring the last minute, at most this much.
     */
    const val SHORT_AGE_MS = 60_000L
    const val SHORT_MAX_BYTES: Long = 8L * 1024 * 1024

    /**
     * Which entries stay? Only those of the last [maxAgeMs] (measured from the newest) and together at most [maxBytes] –
     * the newest win. Result old → new.
     */
    fun keep(
        records: List<FlightEntry>,
        maxAgeMs: Long = MAX_AGE_MS,
        maxBytes: Long = MAX_RING_BYTES,
    ): List<FlightEntry> {
        if (records.isEmpty()) return emptyList()
        val sorted = records.sortedBy { it.timeMs }
        val newestTime = sorted.last().timeMs
        val keep = ArrayList<FlightEntry>()
        var sum = 0L
        for (e in sorted.asReversed()) {
            if (newestTime - e.timeMs > maxAgeMs) break
            if (sum + e.bytes > maxBytes) break
            sum += e.bytes
            keep += e
        }
        return keep.asReversed()
    }

    /**
     * Nov 11 (review): what goes into a report. [short] = report because of an event or "bot is stuck":
     * only the last minute, at most [SHORT_MAX_BYTES]; otherwise (end of run, by hand) the last 3 minutes, at most
     * [MAX_REPORT_BYTES]. [bound] = a further limit for the images in bytes (default: none). All lines of the period
     * stay in the list; images only the newest ones that still fit (with [bound] 0: none).
     */
    fun forReport(records: List<FlightEntry>, short: Boolean, bound: Long = Long.MAX_VALUE): List<FlightEntry> {
        val period = keep(records, if (short) SHORT_AGE_MS else MAX_AGE_MS, Long.MAX_VALUE)
        val maxBytes = minOf(if (short) SHORT_MAX_BYTES else MAX_REPORT_BYTES, bound.coerceAtLeast(0))
        val withImage = keep(period, Long.MAX_VALUE, maxBytes).filter { it.file != null }.mapTo(HashSet()) { it.timeMs }
        return period.map { if (it.file != null && it.timeMs !in withImage) it.copy(file = null, bytes = 0) else it }
    }

    const val CSV_HEADER = "time_ms,file,place,action,x,y,ref_x,ref_y,reason"

    /** flightRecorder.csv (old → new). Fields with a comma/quote are put in "…", line breaks removed. */
    fun csv(records: List<FlightEntry>): String = buildString {
        append(CSV_HEADER).append('\n')
        for (e in records.sortedBy { it.timeMs }) {
            append(
                listOf(
                    e.timeMs.toString(),
                    e.file?.let { "$it.jpg" } ?: "",
                    e.place,
                    e.botAction,
                    e.x?.toString() ?: "",
                    e.y?.toString() ?: "",
                    e.refX?.toString() ?: "",
                    e.refY?.toString() ?: "",
                    e.reason,
                ).joinToString(",") { fieldRect(it) },
            ).append('\n')
        }
    }

    private fun fieldRect(t: String): String {
        val singleLine = t.replace(Regex("[\\r\\n]+"), " ")
        return if (singleLine.any { it == ',' || it == '"' }) "\"" + singleLine.replace("\"", "\"\"") + "\"" else singleLine
    }

    /**
     * The line for an evaluated screenshot: place ([screenNow] = what recognition saw in EXACTLY this screenshot, null = not
     * read) and what the core wanted to do in response ([result], null = no result, e.g. an error in recognition).
     * Points are given on the screen (x/y) and in reference pixels 2712 × 1220 (ref_x/ref_y). For a swipe the target is
     * in the reason, for a sequence all steps. The secondary password is never in it (the core does not even know it).
     */
    fun row(timeMs: Long, file: String?, bytes: Long, screenNow: Screen?, result: Outcome?): FlightEntry {
        val place = screenNow?.place?.name ?: "NOT_READ"
        fun ref(p: Spot): Spot? = screenNow?.toReference(p)
        fun withAction(botAction: String, p: Spot?, reason: String) = FlightEntry(
            timeMs = timeMs, file = file, bytes = bytes, place = place, botAction = botAction,
            x = p?.x, y = p?.y, refX = p?.let { ref(it) }?.x, refY = p?.let { ref(it) }?.y, reason = reason,
        )
        fun pointText(p: Spot): String = "${p.x}/${p.y}" + (ref(p)?.let { " (ref ${it.x}/${it.y})" } ?: "")
        return when (result) {
            null -> withAction("NO_RESULT", null, "")
            is Outcome.Act -> {
                val proceed = " · next in ${result.nextStepMs} ms"
                when (val a = result.botAction) {
                    is Action.Tap -> withAction("TAP", a.point, a.reason + " · ${a.durationMs} ms" + proceed)
                    is Action.Swipe -> withAction(
                        "SWIPE",
                        a.from,
                        "to ${pointText(a.toPoint)} in ${a.durationMs} ms" + (if (a.holdMs > 0) " + ${a.holdMs} ms hold" else "") +
                            " · " + a.reason + proceed,
                    )
                    is Action.EnterText -> withAction("ENTER", a.fieldRect, a.reason + proceed)
                    is Action.EnterPassword -> withAction("SECONDARY_PASSWORD", a.fieldRect, a.reason + proceed)
                    is Action.Series -> withAction(
                        "SEQUENCE",
                        a.steps.firstNotNullOfOrNull { s -> (s as? Action.Tap)?.point ?: (s as? Action.EnterText)?.fieldRect },
                        a.reason + ": " + a.steps.joinToString(" | ") { s ->
                            when (s) {
                                is Action.Tap -> "Tap ${pointText(s.point)} ${s.reason}"
                                is Action.EnterText -> "Type ${pointText(s.fieldRect)} ${s.reason}"
                                else -> s.reason
                            }
                        } + proceed,
                    )
                }
            }
            is Outcome.Wait -> withAction("WAIT", null, "${result.reason} · ${result.ms} ms")
            is Outcome.Unsure -> withAction("UNSURE", null, "${result.reason} · ${result.ms} ms")
            is Outcome.Done -> withAction("STOP", null, result.reason.text)
            Outcome.Paused -> withAction("PAUSE", null, "")
        }
    }
}

/**
 * A report because of a special event ("tap locked", unknown screen, "-7" …) at most once in
 * [gapMs]. The report at the end of a run always comes (does not ask here). Safe for several threads.
 */
class FlightEventThrottle(val gapMs: Long = FlightRecorderRules.EVENT_GAP_MS) {
    private var lastValue: Long? = null

    /** true = send a report now (and not again for [gapMs] from now on). */
    @Synchronized
    fun allowed(nowMs: Long): Boolean {
        lastValue?.let { if (nowMs - it in 0 until gapMs) return false }
        lastValue = nowMs
        return true
    }

    /** The report did not even start (e.g. another one already on its way): do not count this attempt. */
    @Synchronized
    fun takeBack(nowMs: Long) {
        if (lastValue == nowMs) lastValue = null
    }
}
