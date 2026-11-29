package io.github.hustlebot.ihauctionbot.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import java.io.File
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Shared state for the floating button, the settings and the bot.
 * Plus the log (last lines in memory, everything in log.txt – review round 3: no line older than 14 days).
 */
object BotState {

    enum class Run { READY, RUNNING, PAUSE, STOPPED }

    @Volatile var session: Run = Run.READY
    @Volatile var bought: Int = 0
    /**
     * Only approximate (own count) – shown as "approx.". Counts the entries in My Biddings
     * (outbid ones count until their X has been tapped), shown as "approx. N/50 in My Biddings".
     */
    @Volatile var ongoingBids: Int = 0
    @Volatile var limit: Int = 50

    /** After "50 bids" (-7): from when bidding starts again, e.g. "14:03:25" (null = not known yet). */
    @Volatile var bidAgainFrom: String? = null
    @Volatile var goal: Int = 0
    @Volatile var endText: String = ""
    @Volatile var lastMessage: String = ""

    /** Why the bot stopped last time (stays in the panel, even while a report is being made). */
    @Volatile var stopReason: String? = null

    /**
     * Pocket mode wanted (IH panel or settings). The shield is only there while the bot is running
     * and the screen is on ([pocketModeActive]). Off again after unlocking or stopping.
     */
    @Volatile var pocketModeWanted: Boolean = false

    /** Is the shield over the screen right now (everything locked)? */
    @Volatile var pocketModeActive: Boolean = false

    /** Which rank is being searched for right now (e.g. "C-"). */
    @Volatile var searching: String? = null

    /** Special state for the display in the floating button. */
    enum class Hint {
        NORMAL, LIMIT, CLEANUP, UNKNOWN, SG_MISSING, SG_UNREADABLE, BUDGET, PASSWORD_MISSING, PASSWORD_WRONG, CONNECTION, HEAT,

        /** Review before publishing (Nov 22): another app or this app is in front – no screenshots, no taps. */
        GAME_MISSING,
    }

    /** Copies bought outright (buyout) in this run – part of [bought]. */
    @Volatile var buyoutBought: Int = 0

    /** How often the bot reconnected after "Lost connection" in this run. */
    @Volatile var reconnects: Int = 0

    /** E.g. " · 1 bought out · 2 reconnects" (empty while both are 0). */
    private fun extraText(): String =
        (if (buyoutBought > 0) " · $buyoutBought bought out" else "") +
            (if (reconnects > 0) " · $reconnects ${if (reconnects == 1) "reconnect" else "reconnects"}" else "")

    /** Battery temperature in °C (null = unknown) – for the "too hot" pause. */
    @Volatile var batteryTemp: Float? = null

    /** What the bot recognised last (e.g. the bidding list or "unknown"). */
    @Volatile var sees: String? = null

    /** Nothing recognised for at least 10 seconds (then a screenshot was saved). */
    @Volatile var unknownLong: Boolean = false

    /** SG budget (null = no limit) and how much of it is already committed. */
    @Volatile var sgBudget: Int? = null
    @Volatile var sgPlanned: Int? = null

    @Volatile var hint: Hint = Hint.NORMAL

    /** An extra status line from a [Variant] hook (null = none), shown in the IH panel below the status while the bot runs. */
    @Volatile var extraStatus: String? = null

    /**
     * Privacy review, round 2 (Nov 23): is this app's own screen open right now (SettingsActivity between onResume
     * and onPause)? The accessibility service recognises this app's window in the window list by it – without reading
     * any window.
     */
    @Volatile var appScreenOpen: Boolean = false

    private val rows = ArrayDeque<String>()
    private val observer = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var logFile: File? = null

    /** Review round 2 (Nov 23): log lines also go to Android's logcat – only in a debuggable build (emulator test). */
    @Volatile private var logcat = false

    // ---------------- Log file: at most 14 days (review round 3, Nov 23) ----------------
    //
    // The lines only carry the time of day. So log.txt is started anew every [LOG_PART_MS] (7 days, or at
    // [LOG_MAX_BYTES]); when it was started is in [LOG_START]. The old part becomes log.old.txt and is
    // deleted [LOG_PART_MS] after its last line. So no line in the log is older than 14 days. A log of an older
    // version (no start time known) is deleted once – the reports keep their own copy of the log.

    private const val LOG = "log.txt"
    private const val LOG_OLD = "log.old.txt"
    private const val LOG_START = "log.start"
    private const val LOG_PART_MS = 7L * 24 * 60 * 60 * 1000
    private const val LOG_MAX_BYTES = 2_000_000L

    /** Old parts are looked at this often while the app runs (and at every start). */
    private const val LOG_CHECK_MS = 60L * 60 * 1000

    /** Guards the log files (rotating and writing). */
    private val fileLock = Any()

    /** When log.txt was started (System.currentTimeMillis; 0 = not known). Only with synchronized(fileLock). */
    private var logBegin = 0L
    private var logChecked = 0L

    fun init(ctx: Context) {
        if (logFile == null) {
            val file = File(ctx.applicationContext.filesDir, LOG)
            synchronized(fileLock) {
                logBegin = runCatching { File(file.parentFile, LOG_START).readText().trim().toLong() }.getOrDefault(0L)
                logFile = file
                logChecked = System.currentTimeMillis()
                runCatching { logCheck(file, logChecked) }
            }
        }
        logcat = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    fun log(text: String) {
        val row = "${LocalTime.now().truncatedTo(ChronoUnit.SECONDS)}  $text"
        synchronized(rows) {
            rows.addLast(row)
            while (rows.size > 300) rows.removeFirst()
        }
        if (logcat) Log.i("IHBot", text)
        logFile?.let { file ->
            runCatching {
                synchronized(fileLock) {
                    val current = System.currentTimeMillis()
                    if (current - logChecked !in 0L until LOG_CHECK_MS || file.length() > LOG_MAX_BYTES) {
                        logChecked = current
                        logCheck(file, current)
                    }
                    if (file.length() == 0L) {
                        // A new log file begins: remember when.
                        logBegin = current
                        File(file.parentFile, LOG_START).writeText(current.toString())
                    }
                    file.appendText(row + "\n")
                }
            }
        }
        lastMessage = text
        announce()
    }

    /**
     * Review round 3 (Nov 23): delete log lines older than 14 days (see above). Called when the app is opened
     * ([ReportSender.deleteOld]); also happens by itself at the start and about once an hour while the app writes.
     */
    fun logCleanup() {
        val file = logFile ?: return
        synchronized(fileLock) {
            logChecked = System.currentTimeMillis()
            logCheck(file, logChecked)
        }
    }

    /** Start the log anew if it is too old or too big; delete old parts. Only with synchronized(fileLock). */
    private fun logCheck(file: File, current: Long) {
        val folder = file.parentFile ?: return
        val old = File(folder, LOG_OLD)
        val start = logBegin
        if (start <= 0L) {
            // Written by an older version: the dates of its lines are not known – it goes (the reports keep theirs).
            file.delete()
            old.delete()
        } else if (file.length() > 0L && (current - start !in 0L until LOG_PART_MS || file.length() > LOG_MAX_BYTES)) {
            old.delete()
            if (!file.renameTo(old)) file.delete()
        }
        // The old part: its last line was written when it was last changed.
        if (old.exists() && current - old.lastModified() !in 0L until LOG_PART_MS) old.delete()
    }

    fun lastRows(count: Int = 80): List<String> = synchronized(rows) { rows.toList().takeLast(count) }

    /** Review before publishing (Nov 22): "Delete reports, log and screenshots" – the log file and the lines in memory. */
    fun logDelete() {
        synchronized(rows) { rows.clear() }
        logFile?.let { file ->
            synchronized(fileLock) {
                runCatching { file.delete() }
                runCatching { File(file.parentFile, LOG_OLD).delete() }
                runCatching { File(file.parentFile, LOG_START).delete() }
                // The next line starts a new log file (and sets its start time).
                logBegin = 0L
            }
        }
        lastMessage = ""
        announce()
    }

    /**
     * Review round 3 (Nov 23): the whole log (old part and current file, at most the last ~1.5 MB, starting at a full
     * line) – for "Share log only".
     */
    fun logWhole(): String {
        val file = logFile ?: return lastRows(300).joinToString("\n")
        return runCatching {
            val text = listOf(File(file.parentFile, LOG_OLD), file)
                .filter { it.isFile }
                .joinToString("") { it.readText() }
            if (text.length <= 1_500_000) text else text.takeLast(1_500_000).substringAfter('\n')
        }.getOrElse { lastRows(300).joinToString("\n") }
    }

    /** How long the log file is right now (bookmark for the error report). */
    fun logLength(): Long = logFile?.length() ?: 0L

    /**
     * The log from [position] on (error report). If the file was started anew in the meantime, all of it;
     * at most the last ~1.5 MB.
     */
    fun logSince(position: Long): String = logSection(position).first

    /**
     * Like [logSince], plus the position up to which it was read
     * (bookmark for the next part – so no line is missing and none comes twice).
     */
    fun logSection(position: Long): Pair<String, Long> {
        val file = logFile ?: return lastRows(300).joinToString("\n") to 0L
        return runCatching {
            val span = file.length()
            val fromPos = (if (position in 0..span) position else 0L).coerceAtLeast(span - 1_500_000)
            java.io.RandomAccessFile(file, "r").use { f ->
                f.seek(fromPos)
                val bytes = ByteArray((span - fromPos).toInt())
                f.readFully(bytes)
                String(bytes, Charsets.UTF_8) to span
            }
        }.getOrElse { lastRows(300).joinToString("\n") to (logFile?.length() ?: 0L) }
    }

    fun observe(f: () -> Unit) {
        observer += f
    }

    fun forgetState(f: () -> Unit) {
        observer -= f
    }

    /** Tells all displays that something has changed. */
    fun announce() {
        observer.forEach { runCatching { it() } }
    }

    /**
     * Status in simple words, e.g.
     * "Running · 3 of 20 copies · approx. 12/50 in My Biddings · looking for C-" or
     * "Waiting: 50 bids in My Biddings – bidding again from 14:03:25".
     */
    fun plainText(): String {
        val copies = if (goal > 0) "$bought of $goal copies" else "$bought copies bought"
        // The bot only counts the running bids approximately – hence "approx.".
        // It counts the entries in My Biddings (outbid ones count until their X has been tapped).
        val bids = "approx. $ongoingBids/$limit in My Biddings"
        val again = bidAgainFrom?.let { " – bidding again from $it" } ?: " – tidying up My Biddings"
        // Review before publishing (Nov 22): without a budget the bot may spend every Starry Gem – say so.
        val budget = sgBudget?.let { b -> " · ${number(sgPlanned ?: 0)} of ${number(b)} SG" } ?: WITHOUT_BUDGET
        val text = when (session) {
            Run.READY -> "Ready – tap Start in the auction house (Bidding Market)"
            Run.STOPPED -> when (hint) {
                Hint.PASSWORD_WRONG -> "Stopped: wrong secondary password? Please check it in the settings"
                Hint.CONNECTION -> "Lost connection to the game – bot stopped · $copies"
                else -> "Stopped" + (stopReason?.let { ": $it" } ?: "") + " · $copies"
            }
            Run.PAUSE -> "Paused · $copies · $bids$budget" + extraText()
            Run.RUNNING -> when {
                hint == Hint.HEAT -> "Paused: the phone is too hot (${batteryTempText()}) – bidding again below 40 °C · $copies"
                hint == Hint.GAME_MISSING -> "Waiting: Idle Heroes is not in front – no screenshots, no taps · $copies"
                hint == Hint.PASSWORD_MISSING -> "Waiting: please enter the secondary password in the settings"
                hint == Hint.UNKNOWN && unknownLong -> "I don't recognise the auction house – screenshot saved"
                hint == Hint.UNKNOWN -> "Unknown screen – please go to the auction house"
                hint == Hint.SG_MISSING -> "Waiting: not enough SG for a bid"
                hint == Hint.SG_UNREADABLE -> "Waiting: SG balance (top right) not readable – no bid"
                hint == Hint.BUDGET -> "Budget committed – waiting for running bids$budget"
                hint == Hint.CLEANUP -> "Tidying up My Biddings: rebidding or removing outbid ones · $bids"
                hint == Hint.LIMIT -> "Waiting: $limit bids in My Biddings$again · $copies"
                else -> "Running · $copies · $bids" + (searching?.let { " · looking for $it" } ?: "") + budget + extraText()
            }
        }
        val active = session == Run.RUNNING || session == Run.PAUSE
        // Pocket mode – at the very top, how to unlock.
        val pocket = if (pocketModeActive) "$POCKET_TEXT\n" else ""
        val seesLine = if (active) sees?.let { "\nSeeing: $it" } ?: "" else ""
        // Extra status line from a [Variant] hook (if any).
        val extra = if (active) extraStatus?.let { "\n$it" } ?: "" else ""
        return pocket + text + (if (active) endText else "") + seesLine + extra
    }

    /**
     * One status line in plain words for the main screen, e.g. "Running – bidding on B- (12 bids, 3 copies won)".
     * Special states (waiting, too hot, stopped …) as in [plainText].
     */
    fun shortText(): String {
        val result = "$ongoingBids bids, $bought ${if (bought == 1) "copy" else "copies"} won" + extraText()
        return when (session) {
            Run.READY -> "Ready – tap START, then open the Bidding Market in Idle Heroes"
            Run.PAUSE -> "Paused ($result)"
            Run.STOPPED -> "Stopped" + (stopReason?.let { ": $it" } ?: "") + " – $bought ${if (bought == 1) "copy" else "copies"} won"
            Run.RUNNING -> if (hint == Hint.NORMAL) {
                "Running – " + (searching?.let { "bidding on $it " } ?: "") + "($result)" + (if (sgBudget == null) WITHOUT_BUDGET else "")
            } else {
                plainText().lineSequence().first { it != POCKET_TEXT }
            }
        }
    }

    private fun batteryTempText(): String = batteryTemp?.let { String.format(java.util.Locale.US, "%.0f °C", it) } ?: "?"

    /** Status line in pocket mode. Field test 1.20: name all ways out. */
    const val POCKET_TEXT = "🎒 Pocket mode on – to unlock: hold IH for 2 s, or press the power button " +
        "(emergency stop: volume down 3 times quickly, or both volume keys briefly – don't hold)"

    /** In the status while running without an SG budget. */
    private const val WITHOUT_BUDGET = " · ⚠ no SG budget"

    private fun number(n: Int): String = String.format(java.util.Locale.US, "%,d", n)

    fun statusText(): String {
        val word = when (session) {
            Run.READY -> "Ready"
            Run.RUNNING -> "Running"
            Run.PAUSE -> "Paused"
            Run.STOPPED -> "Stopped"
        }
        val goalText = if (goal > 0) goal.toString() else "∞"
        return "$word · $bought/$goalText bought · approx. $ongoingBids/$limit in My Biddings$endText"
    }
}
