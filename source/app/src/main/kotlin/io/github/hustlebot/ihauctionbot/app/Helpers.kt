package io.github.hustlebot.ihauctionbot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.content.pm.PackageManager
import android.os.Build
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.ScreenReader
import io.github.hustlebot.ihauctionbot.core.image.Orientation
import io.github.hustlebot.ihauctionbot.core.image.Image
import io.github.hustlebot.ihauctionbot.core.image.Recognizer
import io.github.hustlebot.ihauctionbot.core.image.Rectangle
import io.github.hustlebot.ihauctionbot.core.image.DigitReader
import io.github.hustlebot.ihauctionbot.core.image.SecondReader
import io.github.hustlebot.ihauctionbot.core.report.ReportNames
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Reads the newest screenshot with the recognition from the core (auction house, rows, prices, windows).
 * Without a screenshot it reports "unknown" – then the bot does not tap anywhere.
 *
 * [second] = second text recognition (Google ML Kit) for numbers the core cannot read. Review round 2 (Nov 23): set for
 * each run from the setting – null = the core reads every number itself.
 * Also: how long does the recognition take? About once a minute a "⏱ Recognition …" line goes into the log.
 */
class GameReader : ScreenReader {
    /** Second text recognition for this run (null = none). */
    @Volatile var second: SecondReader? = null

    /** The newest screenshot (already converted to sRGB). Review: only set it through [newImage]. */
    @Volatile var picture: Bitmap? = null
        private set

    /**
     * Review (privacy): number of the screenshot in [picture] – and of the screenshot [mostRecent] and [seen] come from.
     * If the bot does not read a screenshot at all (e.g. stop time reached), [mostRecent]/[seen] still belong to the one
     * before; then the new screenshot must not be saved with their permission (see [refreshed]).
     */
    @Volatile var imageNum: Long = 0
        private set
    @Volatile private var lastNumber: Long = -1

    /** New screenshot for the next step. Returns its number (only call from the image thread). */
    fun newImage(newOne: Bitmap?): Long {
        picture = newOne
        imageNum++
        return imageNum
    }

    /** Does [mostRecent] come from the screenshot with number [num]? */
    fun refreshed(num: Long): Boolean = num >= 0 && lastNumber == num

    /** What was recognised last (for the log and the display). */
    @Volatile var mostRecent: Screen? = null

    /** Exactly the image the recognition saw last (after rotating) – for the diagnostic image. */
    @Volatile var seen: Image? = null

    /** By how many degrees the screenshot had to be rotated (0 = landscape as expected). */
    @Volatile var rotation: Int = 0

    // ---------- Timing and second text recognition ----------

    /** How long the last recognition took (ms). */
    @Volatile var lastRecognitionMs: Long = 0
        private set
    private var sumMs = 0L
    private var maxMs = 0L
    private var count = 0
    private var secondAsked = 0
    private var hitsBefore = 0L
    private var newBefore = 0L
    private var lastTimeRow = System.currentTimeMillis()

    /** What the second text recognition read last (only new things go into the log). */
    private val reportedNotes = ArrayDeque<String>()

    private val countingSecond = SecondReader { b: Image, r: Rectangle ->
        second?.let { z ->
            secondAsked++
            z.readScreen(b, r)
        }
    }

    private fun note(text: String) {
        if (text in reportedNotes) return
        reportedNotes.addLast(text)
        while (reportedNotes.size > 40) reportedNotes.removeFirst()
        BotState.log(text)
    }

    override fun readScreen(): Screen {
        val num = imageNum
        val bm = picture ?: return Screen.UNKNOWN
        val start = System.nanoTime()
        val px = IntArray(bm.width * bm.height)
        bm.getPixels(px, 0, bm.width, 0, 0, bm.width, bm.height)
        // Without a second reader the core reads every number itself.
        val e = Orientation.recognize(Image(bm.width, bm.height, px), rotation, countingSecond.takeIf { second != null }, ::note)
        if (e.rotation != rotation) BotState.log("Screenshot comes in portrait – rotating it by ${e.rotation}°")
        rotation = e.rotation
        seen = e.picture
        mostRecent = e.screen
        lastNumber = num
        rememberTime((System.nanoTime() - start) / 1_000_000)
        return e.screen
    }

    private fun rememberTime(ms: Long) {
        lastRecognitionMs = ms
        sumMs += ms
        maxMs = maxOf(maxMs, ms)
        count++
        val current = System.currentTimeMillis()
        if (current - lastTimeRow < 60_000) return
        val hits = DigitReader.hits - hitsBefore
        val newOne = DigitReader.newlyRead - newBefore
        val share = if (hits + newOne > 0) hits * 100 / (hits + newOne) else 0
        BotState.log(
            "⏱ Recognition: avg ${sumMs / count} ms, longest $maxMs ms ($count screenshots) · " +
                "numbers from the cache: $share %" +
                (if (second != null) " · second text recognition asked $secondAsked times" else ""),
        )
        lastTimeRow = current
        sumMs = 0
        maxMs = 0
        count = 0
        secondAsked = 0
        hitsBefore = DigitReader.hits
        newBefore = DigitReader.newlyRead
    }
}

/** Facts about the installed app. */
object AppInfo {
    /** Version of the installed app, e.g. "1.42" ("?" if unknown). */
    fun version(ctx: Context): String = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0)).versionName
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }
    }.getOrNull() ?: "?"
}

/** Convert all screenshots to sRGB (some phones deliver Display P3 – the recognition knows sRGB colours). */
fun toSrgb(source: Bitmap): Bitmap {
    val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
    if (source.colorSpace == srgb && source.config == Bitmap.Config.ARGB_8888) return source
    val goal = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888, true, srgb)
    Canvas(goal).drawBitmap(source, 0f, 0f, null)
    return goal
}

/**
 * Saves screenshots the bot was unsure about (diagnostics at the start, nothing recognised for 10 s, unsure, an unknown
 * window after "Buyout Price").
 *
 * Review before publishing (Nov 22): no longer in the public gallery (Pictures/IdleHeroesBot) – only inside the app
 * (noBackupFilesDir/images: not in the backup, no other app can read it), at most [MAX_FILES] files and [MAX_BYTES].
 * The newest of a run go into the next report (folder saved/, see [ReportSender]). They are deleted after
 * 14 days and with "Delete reports, log and screenshots" in the settings. The caller only passes screenshots that may
 * be kept (game alone in front, never the password window).
 */
object ImageStore {
    private const val FOLDER = "images"
    private const val GAP_MS = 30_000L
    private const val MAX_FILES = 12
    private const val MAX_BYTES = 40L * 1024 * 1024
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var mostRecent = 0L

    private fun folder(ctx: Context): File = File(ctx.applicationContext.noBackupFilesDir, FOLDER)

    /**
     * Saves [picture] in the app. Review round 3 (Nov 23): [black] = what is blacked out first (outside the game, other
     * apps' overlays – see [Blackout]); [picture] itself is not changed.
     */
    fun saveUnsure(
        ctx: Context,
        picture: Bitmap,
        reason: String,
        buyoutAmount: Boolean = false,
        prefix: String = "unsure",
        black: List<Rectangle> = emptyList(),
    ) {
        val current = System.currentTimeMillis()
        if (!buyoutAmount && current - mostRecent < GAP_MS) return
        mostRecent = current
        val app = ctx.applicationContext
        worker.execute {
            var extract: Bitmap? = null
            try {
                extract = Blackout.bitmap(picture, black) ?: return@execute
                val dir = folder(app).apply { mkdirs() }
                val name = ReportNames.savedImage(prefix, LocalDateTime.now())
                File(dir, name).outputStream().buffered().use { extract.compress(Bitmap.CompressFormat.PNG, 100, it) }
                limit(dir)
                BotState.log("Screenshot saved in the app: $name ($reason) – it goes into the next report")
            } catch (e: Exception) {
                BotState.log("Saving the screenshot failed: ${e.message}")
            } finally {
                if (extract != null && extract !== picture) extract.recycle()
            }
        }
    }

    /** Only the newest [MAX_FILES] files, together at most [MAX_BYTES] (only in the worker thread). */
    private fun limit(dir: File) {
        val files = files(dir).sortedByDescending { it.lastModified() }
        var sum = 0L
        files.forEachIndexed { i, f ->
            sum += f.length()
            if (i >= MAX_FILES || sum > MAX_BYTES) f.delete()
        }
    }

    private fun files(dir: File): List<File> =
        (dir.listFiles() ?: emptyArray()).filter { it.isFile && ReportNames.isSavedImage(it.name) }

    /**
     * For a report: the newest saved screenshots since [sinceMs] (System.currentTimeMillis), at most [count]. Waits
     * briefly for a screenshot that is being written right now.
     */
    fun newestFiles(ctx: Context, sinceMs: Long, count: Int): List<File> {
        runCatching { worker.submit {}.get(5, TimeUnit.SECONDS) }
        return files(folder(ctx)).filter { it.lastModified() >= sinceMs }.sortedByDescending { it.lastModified() }.take(count)
    }

    /** Delete saved screenshots older than [beforeMs] (System.currentTimeMillis); 0 = all. */
    fun erase(ctx: Context, beforeMs: Long = 0L) {
        val app = ctx.applicationContext
        runCatching {
            worker.submit {
                files(folder(app)).filter { beforeMs <= 0L || it.lastModified() < beforeMs }.forEach { it.delete() }
                Unit
            }.get(10, TimeUnit.SECONDS)
        }
    }
}

/**
 * Review round 3 (Nov 23): before a screenshot is SAVED (report, flight recorder, saved screenshots, learning images),
 * everything outside the game and every other window over it (another app's chat head, bubble or caller-ID strip, the
 * status bar) is painted black – the rectangles come from the window list
 * ([io.github.hustlebot.ihauctionbot.core.GameInFront.blackOut]). Only the saved copy: what the bot reads is not changed.
 */
object Blackout {

    /**
     * A copy of [picture] with [rectangles] black ([factor] = size of [picture] compared to the screenshot the rectangles belong
     * to, e.g. 0.5 for the half size in reports). Nothing to black out → [picture] itself. null = no copy possible (memory)
     * → do not save.
     */
    fun bitmap(picture: Bitmap, rectangles: List<Rectangle>, factor: Float = 1f): Bitmap? {
        if (rectangles.isEmpty()) return picture
        val copyTier = runCatching { picture.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull() ?: return null
        val c = Canvas(copyTier)
        val colorValue = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        for (r in rectangles) {
            // Rounded outwards: never a pixel of the window left over at the edge.
            c.drawRect(
                floor(r.x0 * factor),
                floor(r.y0 * factor),
                ceil(r.x1 * factor),
                ceil(r.y1 * factor),
                colorValue,
            )
        }
        return copyTier
    }

    /** Does the area [x0, y0, x1, y1) touch one of [rectangles]? (A learning image there is not kept.) */
    fun intersects(x0: Int, y0: Int, x1: Int, y1: Int, rectangles: List<Rectangle>): Boolean =
        rectangles.any { it.x0 < x1 && x0 < it.x1 && it.y0 < y1 && y0 < it.y1 }
}
