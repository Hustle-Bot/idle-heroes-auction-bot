package io.github.hustlebot.ihauctionbot.app

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.BuyoutApproval
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.report.ReportJson
import io.github.hustlebot.ihauctionbot.core.report.ReportNames
import io.github.hustlebot.ihauctionbot.core.report.ReportText
import io.github.hustlebot.ihauctionbot.core.report.ImageBuffer
import io.github.hustlebot.ihauctionbot.core.report.FlightEntry
import io.github.hustlebot.ihauctionbot.core.report.FlightEventThrottle
import io.github.hustlebot.ihauctionbot.core.report.FlightRecorderNames
import io.github.hustlebot.ihauctionbot.core.report.FlightRecorderRules
import io.github.hustlebot.ihauctionbot.core.image.Image
import io.github.hustlebot.ihauctionbot.core.image.Rectangle
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Error reports.
 *
 * During the run it remembers the last [ReportNames.MAX_IMAGES] screenshots (half resolution) with what the
 * recognition found in them – NEVER screenshots with the secondary password window or shortly after the password input.
 * A report = info.txt (version, settings without secrets) + log.txt (since the start) + the screenshots.
 * It is written into the app's private storage (not backed up, at most [MAX_LOCAL] reports). Then it is handed to
 * [Variant.deliverReport] (it stays on the phone until the player shares it himself).
 *
 * Created: by hand (IH button / settings), automatically at the end of every run and when the bot is stuck
 * on the same screen for 45 seconds (at most every 10 minutes).
 *
 * Flight recorder ("see every run afterwards"): every analysed screenshot of the last 3 minutes
 * stays (half size, JPEG) in a ring buffer in the app's cache, plus one line per screenshot (what the bot saw and
 * did, see [FlightRecorderRules]). It goes into every report: as flightRecorder.csv and the screenshots
 * (at most 25 MB, newest screenshots first). Same privacy rules as the report screenshots.
 * Report because of special events ([flightEvent]) at most every 10 minutes, at the end of a run always
 * ([send] with always = true).
 *
 * Review before publishing (Nov 22), keeping data short: the flight recorder's screenshots in the cache are deleted
 * as soon as the report at the end of the run is built; reports and saved screenshots older than [KEEP_MS]
 * are deleted; "Delete reports, log and screenshots" in the settings removes everything at once ([deleteAll]).
 * Only screenshots that may be kept get here at all (game alone in front, see BotService).
 * Review round 3 (Nov 23): the log keeps no line older than 14 days ([BotState.logCleanup]); the flight
 * recorder's screenshots left behind by a crash are deleted ([deleteLeftovers]); saved screenshots are black outside the
 * game and under other windows ([Blackout]).
 */
object ReportSender {

    internal class RememberedImage(val stamp: LocalTime, val jpeg: ByteArray, val json: String)

    /** Field test 1.9: crop of an unreadable number in full resolution (for learnDigits/). */
    private class LearnImage(val name: String, val png: ByteArray)

    internal val buffer = ImageBuffer<RememberedImage>(ReportNames.MAX_IMAGES)
    private val learnBuffer = ImageBuffer<LearnImage>(ReportNames.MAX_LEARN_IMAGES)

    /** Which places (field + context) already have a learning image in this run – only one per place. */
    private val learnSpots = HashSet<String>()

    /** At most this many learning images from one screenshot (the crops are small, but the screenshot should move on quickly). */
    private const val LEARN_IMAGES_PER_PHOTO = 6
    private val shrinker = Executors.newSingleThreadExecutor()
    private val sender = Executors.newSingleThreadExecutor()

    /** Flight recorder: this many screenshots may wait to be packed – more: skip the screenshot (never slow down). */
    private const val MAX_WAITING = 3
    private val waiting = AtomicInteger(0)

    /** Reports being sent right now or waiting for it (automatic ones only when none is on its way). */
    private val openCount = AtomicInteger(0)

    // ---------------- Flight recorder ----------------

    /** Subfolder in the report (on the phone) with the flight recorder's screenshots. */
    internal const val FLIGHT_SUBFOLDER = "flightRecorder"
    private const val JPEG_QUALITY = 70

    @Volatile private var flightOn = false
    @Volatile private var flightFolder: File? = null
    @Volatile private var runStartMs = 0L

    /** The lines in the ring (old → new); their screenshots in [flightFolder]. Only with synchronized(flightRing). */
    private val flightRing = ArrayList<FlightEntry>()
    private val flightBrake = FlightEventThrottle()

    /** Length of the log file at the start of the run – the report contains the log from here on. */
    @Volatile private var logStart = 0L

    /** At most this many reports stay on the phone. */
    private const val MAX_LOCAL = 5

    /** Reports and saved screenshots older than this are deleted (14 days). */
    const val KEEP_MS = 14L * 24 * 60 * 60 * 1000

    /** Folder in the cache with a report ZIP prepared for sharing (see ReportSharing). */
    const val SHARED_FOLDER = "shared"

    /** At most this many screenshots the bot saved itself ([ImageStore]) go into a report. */
    private const val MAX_SAVED = 3

    /** Counts the runs – the flight recorder of a run is only deleted if no new run has started in the meantime. */
    private val runNr = AtomicInteger(0)

    /**
     * A run begins. [flightRecorder] = setting "Flight recorder" (the ring is emptied). The flight recorder only records
     * when reports are switched on ([Variant.reportsOn]). Then the hook [Variant.runStarts] is called.
     */
    fun runStarts(ctx: Context, flightRecorder: Boolean) {
        val folder = File(ctx.applicationContext.cacheDir, FLIGHT_SUBFOLDER)
        val flight = flightRecorder && Variant.reportsOn(ctx)
        runNr.incrementAndGet()
        runStartMs = System.currentTimeMillis()
        flightFolder = folder
        flightOn = flight
        shrinker.execute {
            synchronized(flightRing) {
                flightRing.clear()
                runCatching { folder.deleteRecursively() }
                if (flight) folder.mkdirs()
            }
        }
        buffer.clearAll()
        learnBuffer.clearAll()
        synchronized(learnSpots) { learnSpots.clear() }
        logStart = BotState.logLength()
        Variant.runStarts(ctx.applicationContext, logStart)
    }

    /**
     * Field test 1.9: remember numbers that were there but not readable as small crops in FULL resolution –
     * from exactly the image the recognition saw ([seen], already rotated and in sRGB).
     * [expectedBid]: what the bot wants to bid right now – goes into the file name for "Current Bid" (bid − 1) and
     * for the amount in the confirm window, so that when learning it is clear which number should be there.
     */
    private fun rememberLearnImages(seen: Image, screenNow: Screen, expectedBid: Int?, black: List<Rectangle>) {
        var n = 0
        for (u in screenNow.unreadable) {
            if (n >= LEARN_IMAGES_PER_PHOTO) break
            val x0 = u.x0.coerceIn(0, seen.widthPx - 1)
            val y0 = u.y0.coerceIn(0, seen.heightPx - 1)
            val b = (u.x1.coerceIn(0, seen.widthPx) - x0)
            val h = (u.y1.coerceIn(0, seen.heightPx) - y0)
            if (b <= 0 || h <= 0) continue
            // Review round 3 (Nov 23): a number under another window (e.g. a chat head) is not kept as a learning image.
            if (Blackout.intersects(x0, y0, x0 + b, y0 + h, black)) continue
            val newOne = synchronized(learnSpots) { learnSpots.add(u.fieldRect + "|" + u.context) }
            if (!newOne) continue
            try {
                val crop = Bitmap.createBitmap(seen.pixel, y0 * seen.widthPx + x0, seen.widthPx, b, h, Bitmap.Config.ARGB_8888)
                val extract = ByteArrayOutputStream()
                crop.compress(Bitmap.CompressFormat.PNG, 100, extract)
                crop.recycle()
                val expected = when (u.fieldRect) {
                    "currentBidValue" -> expectedBid?.minus(1)
                    "confirm" -> expectedBid
                    else -> null
                }
                learnBuffer.addition(LearnImage(ReportNames.learnImage(LocalTime.now(), u.fieldRect, u.context, expected?.toString()), extract.toByteArray()))
                n++
            } catch (e: Exception) {
                // A missing learning image is no problem.
            }
        }
    }

    /**
     * Remember an analysed screenshot for the report and the flight recorder. Runs in the image thread (right after the
     * recognition); scaling down is fast, JPEG packing runs in its own thread – if [MAX_WAITING] screenshots are already
     * waiting there, this one is skipped (the line in the flight recorder stays).
     * [screenNow] = what the recognition saw in EXACTLY this screenshot (null = not read), [result] = what the bot then
     * wanted. [allowed] = false (secondary password, shortly after the input, not read): no screenshot, only the line.
     * Review round 3 (Nov 23): [black] = what is blacked out in the saved copy (outside the game, other windows over
     * it – in pixels of [picture]; [seen] is only given if the same rectangles fit it).
     */
    fun remember(
        picture: Bitmap?,
        screenNow: Screen?,
        allowed: Boolean,
        botDeed: String?,
        seen: Image? = null,
        expectedBid: Int? = null,
        result: Outcome? = null,
        black: List<Rectangle> = emptyList(),
    ) {
        val flight = flightOn && flightFolder != null
        val timeMs = (System.currentTimeMillis() - runStartMs).coerceAtLeast(0L)
        if (!allowed || picture == null || screenNow == null) {
            if (flight) shrinker.execute { flightAdd(FlightRecorderRules.row(timeMs, null, 0, screenNow, result)) }
            return
        }
        if (seen != null && screenNow.unreadable.isNotEmpty()) rememberLearnImages(seen, screenNow, expectedBid, black)
        if (waiting.incrementAndGet() > MAX_WAITING) {
            waiting.decrementAndGet()
            if (flight) shrinker.execute { flightAdd(FlightRecorderRules.row(timeMs, null, 0, screenNow, result)) }
            return
        }
        val small = try {
            val half = Bitmap.createScaledBitmap(picture, (picture.width / 2).coerceAtLeast(1), (picture.height / 2).coerceAtLeast(1), true)
            // Review round 3 (Nov 23): black out in the small copy (cheaper); no copy possible → no screenshot.
            val blackedOut = Blackout.bitmap(half, black, half.width.toFloat() / picture.width)
            if (blackedOut !== half && half !== picture) half.recycle()
            blackedOut ?: throw IllegalStateException("no memory to black out")
        } catch (e: Exception) {
            waiting.decrementAndGet()
            if (flight) shrinker.execute { flightAdd(FlightRecorderRules.row(timeMs, null, 0, screenNow, result)) }
            return
        }
        val stamp = LocalTime.now()
        val json = ReportJson.screen(screenNow, stamp, botDeed)
        shrinker.execute {
            try {
                val extract = ByteArrayOutputStream()
                small.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, extract)
                val jpeg = extract.toByteArray()
                buffer.addition(RememberedImage(stamp, jpeg, json))
                if (flight) flightImage(timeMs, jpeg, json, screenNow, result)
            } catch (e: Exception) {
                // A missing screenshot in the report is no problem.
            } finally {
                if (small !== picture) small.recycle()
                waiting.decrementAndGet()
            }
        }
    }

    /** Flight recorder: screenshot + JSON into the ring (only in the packing thread). */
    private fun flightImage(timeMs: Long, jpeg: ByteArray, json: String, screenNow: Screen, result: Outcome?) {
        val folder = flightFolder ?: return
        val base = FlightRecorderNames.imageBase(timeMs)
        val jsonBytes = json.toByteArray()
        val entry = try {
            File(folder, "$base.jpg").writeBytes(jpeg)
            File(folder, "$base.json").writeBytes(jsonBytes)
            FlightRecorderRules.row(timeMs, base, (jpeg.size + jsonBytes.size).toLong(), screenNow, result)
        } catch (e: IOException) {
            FlightRecorderRules.row(timeMs, null, 0, screenNow, result)
        }
        flightAdd(entry)
    }

    /** Flight recorder: add a line, delete old ones (older than 3 minutes, over 40 MB) with their screenshots (only in the packing thread). */
    private fun flightAdd(entry: FlightEntry) {
        val folder = flightFolder ?: return
        if (!flightOn) return
        synchronized(flightRing) {
            flightRing += entry
            val kept = FlightRecorderRules.keep(flightRing)
            if (kept.size == flightRing.size) return
            val keptTimes = kept.mapTo(HashSet()) { it.timeMs }
            for (old in flightRing) {
                if (old.timeMs in keptTimes) continue
                old.file?.let { b ->
                    File(folder, "$b.jpg").delete()
                    File(folder, "$b.json").delete()
                }
            }
            flightRing.clear()
            flightRing.addAll(kept)
        }
    }

    /**
     * Flight recorder: special event ("tap blocked", unknown screen, "-7" …) → report with flight recorder,
     * at most once in 10 minutes (and only if none is on its way right now).
     */
    fun flightEvent(ctx: Context, reason: String) {
        if (!flightOn) return
        val current = System.currentTimeMillis()
        if (!flightBrake.allowed(current)) return
        if (!send(ctx, "Flight recorder: $reason", automatic = true, flightShort = true)) flightBrake.takeBack(current)
    }

    /**
     * Copy the flight recorder into the report folder: the newest screenshots to flightRecorder/, plus flightRecorder.csv.
     * [short] (event, "bot stuck"): only the last minute, at most 8 MB; otherwise 3 minutes, at most 25 MB; and never more
     * than [Variant.flightCap] allows – after that only the list. First waits briefly until the packing
     * thread has written all screenshots remembered so far (so that the last screenshot before a stop is included).
     * Result: number of screenshots and their bytes.
     */
    private fun flightCopy(ctx: Context, folder: File, short: Boolean): Pair<Int, Long> {
        val source = flightFolder ?: return 0 to 0L
        if (!flightOn) return 0 to 0L
        runCatching { shrinker.submit {}.get(5, TimeUnit.SECONDS) }
        val goal = File(folder, FLIGHT_SUBFOLDER)
        val selection = synchronized(flightRing) {
            if (flightRing.isEmpty()) return 0 to 0L
            val bound = Variant.flightCap(ctx)
            goal.mkdirs()
            FlightRecorderRules.forReport(flightRing, short, bound).map { e ->
                val b = e.file ?: return@map e
                val ok = runCatching {
                    File(source, "$b.jpg").copyTo(File(goal, "$b.jpg"), overwrite = true)
                    File(source, "$b.json").copyTo(File(goal, "$b.json"), overwrite = true)
                }.isSuccess
                if (ok) e else e.copy(file = null, bytes = 0, reason = e.reason + " (screenshot missing)")
            }
        }
        File(folder, FlightRecorderNames.CSV).writeText(FlightRecorderRules.csv(selection))
        val withImage = selection.filter { it.file != null }
        return withImage.size to withImage.sumOf { it.bytes }
    }

    /**
     * Create a report (in the background) and hand it to [Variant.deliverReport].
     * [automatic]: quiet if one is already running.
     * Flight recorder: [always] = even if one is on its way right now – then this one comes afterwards
     * (report at the end of a run). true = the report comes (or is queued).
     * [flightShort]: report because of an event or "bot stuck": flight recorder only the last minute.
     * [flightClearAfter]: report at the end of a run – afterwards the flight recorder's screenshots in the cache are
     * deleted (they are in the report now), unless a new run has started in the meantime.
     * If reports are off ([Variant.reportsOn]), no report is created at all; by hand there is a note in the log.
     */
    fun send(
        ctx: Context,
        reason: String,
        automatic: Boolean,
        always: Boolean = false,
        flightShort: Boolean = false,
        flightClearAfter: Boolean = false,
    ): Boolean {
        if (!Variant.reportsOn(ctx)) {
            if (!automatic) BotState.log(Variant.REPORTS_OFF_TEXT)
            return false
        }
        if (openCount.incrementAndGet() > 1 && !always) {
            openCount.decrementAndGet()
            if (!automatic) BotState.log("A report is already being sent …")
            return false
        }
        val app = ctx.applicationContext
        val state = BotState.plainText().replace('\n', ' ')
        val num = runNr.get()
        try {
            sender.execute {
                try {
                    // First let the packing thread finish the screenshots remembered so far – so the last screenshots
                    // before a stop (e.g. an uncertain one) are in the report.
                    runCatching { shrinker.submit {}.get(5, TimeUnit.SECONDS) }
                    val images = buffer.allEntries()
                    val learnImages = learnBuffer.allEntries()
                    BotState.log(
                        "Creating report (${images.size} screenshots" + (if (learnImages.isNotEmpty()) ", ${learnImages.size} learning images" else "") + ", reason: $reason) …",
                    )
                    // Saved screenshots (full size) not in the short reports (event, "bot stuck") – less data.
                    val folder = writeLocal(app, reason, state, images, learnImages, withSaved = !flightShort)
                    val (flightImages, flightBytes) = runCatching { flightCopy(app, folder, flightShort) }.getOrDefault(0 to 0L)
                    if (flightClearAfter) flightClear(app, num)
                    // The finished report goes to the hook (here: it stays on the phone).
                    BotState.log(Variant.deliverReport(app, folder, reason, images.size + flightImages, flightImages, flightBytes))
                } catch (e: Exception) {
                    BotState.log("Report failed (${e.javaClass.simpleName})")
                } finally {
                    openCount.decrementAndGet()
                }
            }
        } catch (e: Exception) {
            openCount.decrementAndGet()
            return false
        }
        return true
    }

    private fun base(ctx: Context): File = File(ctx.noBackupFilesDir, "reports")

    /** Writes the report into the app's own storage (not into the backup). */
    private fun writeLocal(
        ctx: Context,
        reason: String,
        state: String,
        images: List<RememberedImage>,
        learnImages: List<LearnImage>,
        withSaved: Boolean,
    ): File {
        val base = base(ctx).apply { mkdirs() }
        cleanup(base)
        val folder = File(base, ReportNames.folder(LocalDateTime.now())).apply { mkdirs() }
        val config = SettingsStore.load(ctx)
        File(folder, ReportNames.INFO).writeText(
            ReportText.info(
                stamp = LocalDateTime.now(),
                reason = reason,
                version = AppInfo.version(ctx),
                device = "${Build.MANUFACTURER} ${Build.MODEL}",
                android = Build.VERSION.RELEASE ?: "?",
                // Nov 23: no max buyout where the build does not offer buyout (like the bot got them).
                rules = BuyoutApproval.rulesForRun(config.rules, Variant.BUYOUT_APPROVED),
                goalCopies = config.goalCopies,
                endAt = config.endAt,
                sgBudget = config.sgBudget,
                screenKeepOn = config.screenKeepOn,
                screenDark = config.screenDark,
                // Only yes/no – the values themselves never go into the report.
                hasSecondaryPassword = Secret.hasSecondaryPassword(ctx),
                state = state,
                extra = Variant.infoRows(ctx),
            ),
        )
        File(folder, ReportNames.LOG).writeText(BotState.logSince(logStart))
        images.forEachIndexed { i, b ->
            val name = ReportNames.imageBase(i + 1, b.stamp)
            File(folder, "$name.jpg").writeBytes(b.jpeg)
            File(folder, "$name.json").writeText(b.json)
        }
        // Review before publishing (Nov 22): the screenshots the bot saved itself in this run (no longer in the gallery).
        val saved = File(folder, ReportNames.SAVED_FOLDER)
        val since = maxOf(runStartMs, System.currentTimeMillis() - 24L * 60 * 60 * 1000)
        for (f in if (withSaved) ImageStore.newestFiles(ctx, since, MAX_SAVED) else emptyList()) {
            if (!ReportNames.belongsToReport(ReportNames.SAVED_FOLDER + "/" + f.name)) continue
            saved.mkdirs()
            runCatching { f.copyTo(File(saved, f.name), overwrite = true) }
        }
        // Field test 1.9: learning images into the subfolder learnDigits/ (names are already checked).
        for (l in learnImages) {
            if (!ReportNames.belongsToReport(l.name)) continue
            val f = File(folder, l.name)
            f.parentFile?.mkdirs()
            f.writeBytes(l.png)
        }
        return folder
    }

    /**
     * The newest report saved on the phone (folder), or null. Waits briefly for a report that is being written right
     * now. Only reports created by this app (folder names checked).
     */
    fun newestReport(ctx: Context): File? {
        runCatching { sender.submit {}.get(10, TimeUnit.SECONDS) }
        return (base(ctx.applicationContext).listFiles() ?: emptyArray())
            .filter { it.isDirectory && ReportNames.isReportFolder(it.name) }
            .maxByOrNull { it.name }
    }

    /** Clean up old reports (only the newest stay, none older than [KEEP_MS]). */
    private fun cleanup(base: File) {
        deleteTooOld(base)
        val oldOnes = (base.listFiles() ?: emptyArray())
            .filter { it.isDirectory && ReportNames.isReportFolder(it.name) }
            .sortedBy { it.name }
        oldOnes.dropLast(MAX_LOCAL - 1).forEach { it.deleteRecursively() }
        // Flight recorder (up to 25 MB per report): keep its screenshots only in the newest report left behind.
        oldOnes.takeLast(MAX_LOCAL - 1).dropLast(1).forEach {
            File(it, FLIGHT_SUBFOLDER).deleteRecursively()
            File(it, FlightRecorderNames.CSV).delete()
        }
    }

    /** Review before publishing (Nov 22): reports older than [KEEP_MS] are deleted. */
    private fun deleteTooOld(base: File) {
        val bound = System.currentTimeMillis() - KEEP_MS
        (base.listFiles() ?: emptyArray())
            .filter { it.isDirectory && ReportNames.isReportFolder(it.name) && it.lastModified() < bound }
            .forEach { it.deleteRecursively() }
    }

    /**
     * Review before publishing (Nov 22): the report at the end of the run is built – delete the flight recorder's
     * screenshots in the cache (only in the report thread; not if a new run has started since).
     */
    private fun flightClear(ctx: Context, num: Int) {
        if (runNr.get() != num) return
        runCatching {
            shrinker.submit {
                synchronized(flightRing) {
                    if (runNr.get() == num) {
                        flightRing.clear()
                        File(ctx.cacheDir, FLIGHT_SUBFOLDER).deleteRecursively()
                    }
                }
                Unit
            }.get(10, TimeUnit.SECONDS)
        }
    }

    /**
     * Review before publishing (Nov 22), when the app is opened: delete reports and saved screenshots older than
     * [KEEP_MS], and the report ZIP prepared for sharing last time (older than [sharedAgeMs] – the app it was
     * shared with may still be reading a fresh one). In the background.
     */
    fun deleteOld(ctx: Context, sharedAgeMs: Long) {
        val app = ctx.applicationContext
        // Review round 3 (Nov 23): plus the flight recorder's leftovers after a crash, and log lines older than 14 days.
        deleteLeftovers(app)
        sender.execute {
            runCatching { deleteTooOld(base(app)) }
            ImageStore.erase(app, System.currentTimeMillis() - KEEP_MS)
            runCatching { BotState.logCleanup() }
            val bound = System.currentTimeMillis() - sharedAgeMs
            (File(app.cacheDir, SHARED_FOLDER).listFiles() ?: emptyArray())
                .filter { it.lastModified() < bound }
                .forEach { runCatching { it.deleteRecursively() } }
        }
    }

    /**
     * Review round 3 (Nov 23): the flight recorder's screenshots in the cache (cache/flightRecorder) are normally deleted
     * at the end of a run. If the app crashed or was killed in the middle of a run, they stayed – they are deleted when
     * the service starts again or the app is opened. Only as long as no run has started in this app process (then the
     * folder belongs to that run).
     */
    fun deleteLeftovers(ctx: Context) {
        val folder = File(ctx.applicationContext.cacheDir, FLIGHT_SUBFOLDER)
        runCatching {
            shrinker.execute {
                synchronized(flightRing) {
                    if (runNr.get() == 0) runCatching { folder.deleteRecursively() }
                }
            }
        }
    }

    /**
     * Review before publishing (Nov 22): "Delete reports, log and screenshots" (settings, only while no run is active):
     * all reports on the phone, the flight recorder, the shared ZIP, the saved screenshots, the remembered screenshots
     * in memory and the log. [finished] comes in the report thread when everything is gone.
     */
    fun deleteAll(ctx: Context, finished: () -> Unit) {
        val app = ctx.applicationContext
        sender.execute {
            runCatching { shrinker.submit {}.get(5, TimeUnit.SECONDS) }
            synchronized(flightRing) {
                flightRing.clear()
                runCatching { File(app.cacheDir, FLIGHT_SUBFOLDER).deleteRecursively() }
            }
            buffer.clearAll()
            learnBuffer.clearAll()
            synchronized(learnSpots) { learnSpots.clear() }
            runCatching { base(app).deleteRecursively() }
            runCatching { File(app.cacheDir, SHARED_FOLDER).deleteRecursively() }
            ImageStore.erase(app)
            BotState.logDelete()
            finished()
        }
    }
}
