package io.github.hustlebot.ihauctionbot.app

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.hustlebot.ihauctionbot.core.image.Image
import io.github.hustlebot.ihauctionbot.core.image.Rectangle
import io.github.hustlebot.ihauctionbot.core.image.SecondReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Second opinion with Google ML Kit – only for numbers the bot's own digit reader cannot read
 * (the core decides which: [io.github.hustlebot.ihauctionbot.core.image.Reread]).
 *
 * ML Kit comes through Google Play services (not built into the app – the app stays small). If it is not there (yet),
 * this is logged ONCE and the bot keeps reading on its own; it is tried again after 5 minutes.
 * Runs in the bot's image thread (never in the main thread) and waits at most [TIME_MS] for an answer.
 *
 * Review round 2 (Nov 23): only used while the setting "Google text recognition" is on ([BotSettings.mlKit]) – BotService
 * creates this object only then, and Google's client is only set up on the first number it is asked for. Off, nothing of
 * ML Kit is set up; the bot reads every number itself.
 *
 * Review round 3 (Nov 23): the public build removes ML Kit's start-up provider (MlKitInitProvider, see
 * src/oss/AndroidManifest.xml), which otherwise set ML Kit up at every start of the app. So ML Kit is set up here
 * ([startUp]), right before Google's client – only when the setting is on.
 */
class MlKitReader(private val ctx: Context) : SecondReader {

    companion object {
        /** Wait at most this long for an answer. */
        const val TIME_MS = 400L

        /** After an error (not installed) do not ask again for this long. */
        private const val PAUSE_AFTER_ERROR_MS = 5 * 60_000L

        /** ML Kit needs text at least ~16 pixels high – small crops are scaled up. */
        private const val MIN_HEIGHT = 64

        @Volatile private var started = false

        /**
         * Set ML Kit up once per app process. (If the start-up provider did it already – a build that keeps it – Google
         * does nothing or says so; either way the client below works or reports why not.)
         */
        @Synchronized
        private fun startUp(ctx: Context) {
            if (started) return
            runCatching { MlKit.initialize(ctx.applicationContext) }
            started = true
        }
    }

    private val recognizerLazy: Lazy<TextRecognizer?> = lazy {
        try {
            startUp(ctx)
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        } catch (e: Throwable) {
            notThere(e)
            null
        }
    }
    private val recognizer: TextRecognizer? by recognizerLazy

    /** The setting was turned off: close Google's client (if it was set up at all). This object is not used again. */
    fun release() {
        if (recognizerLazy.isInitialized()) runCatching { recognizerLazy.value?.close() }
    }

    @Volatile private var blockedUntil = 0L
    @Volatile private var reported = false
    @Volatile private var alreadyWorked = false

    private fun notThere(e: Throwable) {
        blockedUntil = System.currentTimeMillis() + PAUSE_AFTER_ERROR_MS
        if (!reported) {
            reported = true
            BotState.log("Second text recognition (Google ML Kit) not available – the bot keeps reading on its own (${e.javaClass.simpleName})")
        }
    }

    override fun readScreen(picture: Image, area: Rectangle): String? {
        if (System.currentTimeMillis() < blockedUntil) return null
        val e = recognizer ?: return null
        val x0 = area.x0.coerceIn(0, picture.widthPx)
        val y0 = area.y0.coerceIn(0, picture.heightPx)
        val b = area.x1.coerceIn(0, picture.widthPx) - x0
        val h = area.y1.coerceIn(0, picture.heightPx) - y0
        if (b <= 0 || h <= 0) return null
        var crop: Bitmap? = null
        var large: Bitmap? = null
        return try {
            val px = IntArray(b * h)
            for (y in 0 until h) {
                val q = (y0 + y) * picture.widthPx + x0
                for (x in 0 until b) px[y * b + x] = picture.pixel[q + x] or 0xFF000000.toInt()
            }
            crop = Bitmap.createBitmap(px, b, h, Bitmap.Config.ARGB_8888)
            val factor = if (h < MIN_HEIGHT) (MIN_HEIGHT + h - 1) / h else 1
            large = if (factor > 1) Bitmap.createScaledBitmap(crop, b * factor, h * factor, true) else crop
            val text = Tasks.await(e.process(InputImage.fromBitmap(large, 0)), TIME_MS, TimeUnit.MILLISECONDS)
            if (!alreadyWorked) {
                alreadyWorked = true
                BotState.log("Second text recognition (Google ML Kit) is ready")
            }
            text.text.trim().takeIf { it.isNotEmpty() }
        } catch (t: TimeoutException) {
            null // too slow – this field stays "not readable"
        } catch (t: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (t: Exception) {
            notThere(t)
            null
        } finally {
            if (large != null && large !== crop) large.recycle()
            crop?.recycle()
        }
    }
}
