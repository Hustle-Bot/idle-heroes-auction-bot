package io.github.hustlebot.ihauctionbot.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import io.github.hustlebot.ihauctionbot.core.AuctionBot
import java.io.File

/**
 * This app ("oss") has no internet access. Reports and the flight recorder stay in the app's private storage; the
 * player can share a report himself (Settings → Reports → "Share latest report", Android's share sheet).
 *
 * Small hooks the shared code calls (battery settings, IH panel, run start/step/end, reports). Here they do exactly
 * what is written below – most of them nothing.
 */
object Variant {

    // ---------------- Text recognition ----------------

    /**
     * Review round 2 (Nov 23): Google's text recognition (ML Kit through Google Play services) as a second reader for
     * numbers – off unless the player turns it on (Advanced settings). Off, it is never set up; the bot reads every
     * number itself.
     */
    const val MLKIT_DEFAULT = false

    // ---------------- Buyout ----------------

    /**
     * Nov 23: buying out was not offered while it was untested. Dec 3: tested in the real game (the game's "Confirm
     * purchasing directly?" window is confirmed) – this app offers it too: the "Buyout (beta)" switch (off by default) and
     * the rules' "Max buyout (SG)" field. The bot only buys out when the player switched it on and a rule has a max buyout.
     */
    const val BUYOUT_APPROVED = true

    // ---------------- Battery ----------------

    /**
     * "Battery settings": Android's list of apps with battery optimization (there the player can exempt this app),
     * otherwise the battery saver settings. The app does not ask for any extra permission for this.
     */
    fun batterySettings(act: Activity) {
        val ways = listOf(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        for (w in ways) if (runCatching { act.startActivity(w) }.isSuccess) return
    }

    // ---------------- IH button, panel and main screen ----------------

    /** Why the IH button must stay on screen right now (text for the player); null = nothing holds it (always here). */
    fun buttonLock(): String? = null

    /** Extra button in the floating IH panel ([collapse] closes the panel); null = none. */
    fun panelButton(ctx: Context, collapse: () -> Unit): View? = null

    /** Notice in the floating IH panel (shown while the bot is not running); null = none. */
    fun panelHint(): String? = null

    /** Notice at the top of the main screen; null = none. */
    fun bannerText(): String? = null

    /** [f] is called when something these hooks report changes (here: never). */
    fun observe(f: () -> Unit) = Unit

    fun forgetState(f: () -> Unit) = Unit

    /** Data note in the "Before you use IH Auction Bot" text. */
    const val DATA_TEXT = "This app has no internet access: nothing leaves your phone unless you share a report yourself."

    // ---------------- Privacy ----------------

    /**
     * The secondary password window is open or the password is about to be typed: nothing may take a screenshot for
     * [ms] milliseconds. (The bot's own screenshots are protected by BotService/ReportPrivacy; here nothing else
     * takes any.)
     */
    fun passwordProtection(ms: Long) = Unit

    // ---------------- Runs ----------------

    /** A run begins; its log starts at [logStart] (bookmark in the log file). */
    fun runStarts(ctx: Context, logStart: Long) = Unit

    /** After every step of a running bot (main thread, must be cheap). [place] = what was recognised last. */
    fun afterStep(ctx: Context, bot: AuctionBot, place: String?) = Unit

    /** The run is over (the report at the end of the run comes anyway). */
    fun runEnd() = Unit

    // ---------------- Reports: only on the phone ----------------

    /** Text of the report button in the floating IH panel. */
    const val REPORT_BUTTON = "📝  Save report"

    /** Reports are always saved locally (at most a few, see ReportSender). */
    fun reportsOn(ctx: Context): Boolean = true

    const val REPORTS_OFF_TEXT = "Reports are off."

    /** Extra lines for info.txt (never a secret value): none. */
    fun infoRows(ctx: Context): List<String> = emptyList()

    /** At most this many bytes of flight recorder screenshots in the next report, besides the usual limits: no extra limit. */
    fun flightCap(ctx: Context): Long = Long.MAX_VALUE

    /** A finished report stays on the phone. Returns the text for the log. */
    fun deliverReport(ctx: Context, folder: File, reason: String, images: Int, flightImages: Int, flightBytes: Long): String =
        "Report saved on the phone (${folder.name}" + (if (flightImages > 0) ", flight recorder: $flightImages screenshots" else "") +
            ") – share it under Settings → Reports if you need help."
}
