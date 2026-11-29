package io.github.hustlebot.ihauctionbot.app

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.view.WindowManager
import io.github.hustlebot.ihauctionbot.core.image.Image
import io.github.hustlebot.ihauctionbot.core.image.ScreenSize
import java.util.Locale

/**
 * Checks for a run overnight: charger, battery optimization, Do Not Disturb, the screen's shape (review round 3) – only
 * warnings, never blockers.
 * Plus the limits for the battery during a run (too hot → pause, almost empty → stop).
 */
object NightCheck {

    /** Above this battery temperature the bot pauses (no taps) … */
    const val HOT_C = 45f

    /** … until it is below this again. */
    const val COOL_C = 40f

    /** Below this charge (and not charging) the bot stops and locks the screen. */
    const val BATTERY_MIN_PERCENT = 15

    /** Review before publishing (Nov 22): warning when no SG budget is set (before a start and in the IH panel). */
    const val NO_BUDGET_TEXT = "No SG budget – the bot may spend all your Starry Gems."

    /** Battery state: charge in percent, charging yes/no, temperature in °C (null = unknown). */
    data class Battery(val percent: Int?, val loading: Boolean, val tempC: Float?)

    /** Reads the battery state from Android's battery message (ACTION_BATTERY_CHANGED). */
    fun batteryFrom(i: Intent?): Battery {
        if (i == null) return Battery(null, false, null)
        val state = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (state >= 0 && scale > 0) state * 100 / scale else null
        val loading = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val tenths = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val temp = if (tenths != Int.MIN_VALUE) tenths / 10f else null
        return Battery(percent, loading, temp)
    }

    /** The current battery state (the battery message is "sticky": no receiver needed for one look). */
    fun battery(ctx: Context): Battery =
        batteryFrom(runCatching { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull())

    /** Does Android's battery optimization apply to this app (it may stop the app in the background)? */
    fun batteryOptimized(ctx: Context): Boolean = runCatching {
        !(ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
    }.getOrDefault(false)

    /** Is Do Not Disturb off (all notifications may pop up over the game)? */
    fun disturbAllowed(ctx: Context): Boolean = runCatching {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).currentInterruptionFilter ==
            NotificationManager.INTERRUPTION_FILTER_ALL
    }.getOrDefault(false)

    /**
     * Review round 3 (Nov 23): the screen's size in pixels (long side, short side) – the whole display, whatever window
     * the app has. null = not known.
     */
    fun screen(ctx: Context): Pair<Int, Int>? = runCatching {
        val r = requireNotNull(ctx.getSystemService(WindowManager::class.java)).maximumWindowMetrics.bounds
        maxOf(r.width(), r.height()) to minOf(r.width(), r.height())
    }.recoverCatching {
        // Fallback (e.g. a context without a window): the default display's real size.
        val p = android.graphics.Point()
        @Suppress("DEPRECATION")
        requireNotNull(ctx.getSystemService(android.hardware.display.DisplayManager::class.java))
            .getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealSize(p)
        maxOf(p.x, p.y) to minOf(p.x, p.y)
    }.getOrNull()?.takeIf { it.second > 0 }

    /** Is a screen of [long] x [short] pixels about the shape the bot is made for (2712 x 1220, 20:9)? */
    fun shapeMatches(long: Int, short: Int): Boolean = ScreenSize.shapeMatches(long, short)

    /** Nov 29: the hint for a screen of [long] x [short] pixels (null = the bot is made for it). */
    fun screenWarning(long: Int, short: Int): String? = when (ScreenSize.verdict(long, short)) {
        ScreenSize.Verdict.REFERENCE -> null
        ScreenSize.Verdict.SMALL_LEARNED ->
            "This screen is $long × $short. The bot learned the numbers for this size from shrunk screenshots, not on a " +
                "real phone of this size. Watch the first bids of a run."
        ScreenSize.Verdict.OTHER_SIZE ->
            "This screen is $long × $short. The bot reads numbers on ${Image.REF_WIDTH} × ${Image.REF_HEIGHT} and " +
                "2424 × ${ScreenSize.SMALL_HEIGHT} screens – on this size many numbers may be unreadable, and then " +
                "it does not bid. See prompt A in AI_PROMPT.md to adapt it."
        ScreenSize.Verdict.OTHER_SHAPE -> {
            val ninth = String.format(Locale.US, "%.1f", long * 9.0 / short)
            "This screen is $long × $short (about $ninth:9). The bot is made for ${Image.REF_WIDTH} × " +
                "${Image.REF_HEIGHT} (20:9) and stretches other sizes – it may misread prices or miss buttons. " +
                "Watch the first minutes of a run."
        }
    }

    /** Warnings before a start (empty = all good). Only hints – the bot starts anyway if the player wants. */
    fun warnings(ctx: Context): List<String> {
        val list = ArrayList<String>()
        // The most important one first: without a budget the bot may spend every Starry Gem.
        if (SettingsStore.load(ctx).sgBudget == null) list += NO_BUDGET_TEXT
        // Review round 3 (Nov 23): the bot is calibrated for 2712 x 1220 (20:9) and stretches other sizes to it.
        // Nov 29 (owner, Pixel 10): the number of pixels matters too, not only the shape – the digits are learned for
        // 2712 x 1220 and 2424 x 1080 only.
        screen(ctx)?.let { (long, short) -> screenWarning(long, short) }?.let { list += it }
        val battery = battery(ctx)
        if (!battery.loading) {
            list += "The phone is not charging" + (battery.percent?.let { " ($it %)" } ?: "") +
                ". Plug it in for a long run – below $BATTERY_MIN_PERCENT % the bot stops by itself."
        }
        if (batteryOptimized(ctx)) {
            list += "Battery optimization is on for this app – Android may stop it at night. " +
                "Tap \"Battery settings\" and allow it to run without limits."
        }
        if (disturbAllowed(ctx)) {
            list += "Tip: turn on Do Not Disturb, so that no notification covers the game."
        }
        return list
    }
}
