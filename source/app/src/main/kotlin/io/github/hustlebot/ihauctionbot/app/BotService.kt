package io.github.hustlebot.ihauctionbot.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import io.github.hustlebot.ihauctionbot.core.Action
import io.github.hustlebot.ihauctionbot.core.AuctionBot
import io.github.hustlebot.ihauctionbot.core.Screen
import io.github.hustlebot.ihauctionbot.core.BuyoutApproval
import io.github.hustlebot.ihauctionbot.core.Outcome
import io.github.hustlebot.ihauctionbot.core.WindowAssignment
import io.github.hustlebot.ihauctionbot.core.ButtonVisibility
import io.github.hustlebot.ihauctionbot.core.Driver
import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Spot
import io.github.hustlebot.ihauctionbot.core.ShieldPassthrough
import io.github.hustlebot.ihauctionbot.core.GameInFront
import io.github.hustlebot.ihauctionbot.core.StopCondition
import io.github.hustlebot.ihauctionbot.core.StopReason
import io.github.hustlebot.ihauctionbot.core.report.ReportPrivacy
import io.github.hustlebot.ihauctionbot.core.report.Stall
import io.github.hustlebot.ihauctionbot.core.image.Image
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * The accessibility service. It
 *  - shows the floating button over the game (only over Idle Heroes, see [ButtonVisibility]),
 *  - takes a screenshot on every step and asks the bot what to do,
 *  - taps/swipes for the bot,
 *  - turns the screen off at the end (goal or time reached).
 *
 * Review before publishing (Nov 22): it does nothing at all until the player agreed in the app ([Consent]). Android
 * sends it events only from the allowed game apps (allow-list, packageNames in res/xml/accessibility_service.xml); which app
 * is in front is polled ([foregroundPace]). Screenshots are only kept while the game is alone in front, the volume keys
 * are only looked at during a run.
 *
 * Privacy review, round 2 (Nov 23): which app is in front is decided WITHOUT reading any window: the game's windows are
 * learned from the game's own events, this app's screen tells by itself ([BotState.appScreenOpen]), every other
 * app window counts as another app ([WindowAssignment]). Gestures, text input and screenshots only while a recent check
 * (at most [FRONT_FRESH_MS] old) says the game is in front – otherwise nothing (fail closed).
 *
 * Review round 3 (Nov 23): the window list is also looked at right before every gesture ([frontNow]); a gesture whose
 * point lies under another window (another app's chat head, bubble or caller-ID strip, a notification, the keyboard) is
 * skipped. Saved screenshots are black outside the game and under every other window ([Blackout]). The game's window
 * ids are only kept in memory.
 */
class BotService : AccessibilityService() {

    companion object {
        /** Is the accessibility service running right now? (for the display in the settings) */
        @Volatile
        var instance: BotService? = null
            private set

        /** This long after the last window event, check which app is in front. */
        private const val FOREGROUND_PAUSE_MS = 150L

        /** Review: if no answer to a screenshot comes for this long, carry on anyway. */
        private const val PHOTO_EMERGENCY_MS = 20_000L

        /** Review: the watchdog checks this often whether the steps are still running … */
        private const val WATCHDOG_MS = 15_000L

        /** … and kicks them off again if no step came for this long and none is scheduled. */
        private const val STANDSTILL_MS = 90_000L

        /** Review: if a gesture's path lies on the IH button, wait this long until it lets taps through. */
        private const val BUTTON_LEAD_MS = ShieldPassthrough.START_LEAD_MS

        /** Another app than Idle Heroes in front: the bot stops this long after Idle Heroes was last seen in front … */
        private const val FOREIGN_FRONT_MS = 2_000L

        /** … but at least this long after the other app was first noticed (a brief switch does not stop it). */
        private const val FOREIGN_MIN_MS = 1_000L

        /** Review before publishing (Nov 22): which app is in front is checked this often during a run … */
        private const val FRONT_PACE_RUN_MS = 1_000L

        /** … and this often while no bot runs but the IH button is shown only over the game. */
        private const val FRONT_PACE_STEADY_MS = 2_500L

        /**
         * A result of that check counts this long (after that: not known). Review round 3 (Nov 23): gestures check again
         * right before they go out – this stays the outer limit (screenshots, text input).
         */
        private const val FRONT_FRESH_MS = 3_000L

        /**
         * Review round 2 (Nov 23): an app window that just appeared is judged after [WindowAssignment.NEW_MS] (the game's
         * event for it may still come) – check again this soon.
         */
        private const val NEW_WINDOW_AGAIN_MS = WindowAssignment.NEW_MS + 50L

        /** Review round 2 (Nov 23): not known what is in front – the next step looks again this soon (no screenshot until then). */
        private const val UNCLEAR_WAIT_MS = 250L

        /** … and after this long a line in the log and the panel says why the bot waits. */
        private const val UNCLEAR_REPORT_MS = 5_000L

        /** System windows thicker than this (dp) cover the game (notification shade, heads-up); bars do not. */
        private const val COVERING_FROM_DP = 64

        /** After a crash or an update in the middle of a run: lock the screen only if the last step was at most this long ago. */
        private const val LOCK_AFTER_STEP_MS = 120_000L

        /** Review round 3 (Nov 23): file in which older versions saved the game's window ids – deleted at the start. */
        private const val OLD_WINDOW_FILE = "window"

        /** The time of the last step is saved at most this often. */
        private const val STEP_REMEMBER_MS = 20_000L

        /** The visible frame of the shield: wait this long after hiding it before a screenshot. */
        private const val FRAME_GONE_MS = 120L

        /** Field test 1.20: hold the IH button this long to end pocket mode. */
        private const val POCKET_HOLD_MS = 2_000L

        /** Emergency stop: both volume keys count as "together" if at most this far apart. */
        private const val EMERGENCY_STOP_MS = 500L

        /**
         * Review (if Android's accessibility shortcut is set up, "both keys together" may never arrive):
         * emergency stop also with volume down 3 times within this time.
         */
        private const val QUIETER_3X_MS = 2_000L

        /** Review: if a finger is on the IH button, check this often whether the gesture may go out now … */
        private const val BUTTON_WAIT_MS = 100L

        /** … but a touch whose release never came counts at most this long. */
        private const val BUTTON_HELD_MAX_MS = 10_000L

        /** Review: this many gestures cancelled in a row (touch in between) → stop in pocket mode. */
        private const val MAX_ABORTED = 5

        /**
         * Shield guard: if the main thread does not respond for this long, the app is killed (then the shield is surely
         * gone). Review: 30 s – queries to Android (windows, fields) may take up to 5 s each.
         */
        // Final check: 15 s instead of 30 s – while the main thread hangs, the emergency exits do not work.
        // The slow query "which app is in front" now runs in its own thread.
        private const val MAIN_STALLED_MS = 15_000L

        /** Shield guard: if no step came for this long (and none is scheduled), the shield is removed. */
        private const val LOOP_STILL_MS = 20_000L

        /** Power saving: waits of at least this long … */
        private const val POWER_SAVING_FROM_MS = 5_000L

        /** … are stretched to this (fewer screenshots while the bot only waits, e.g. for 50 bids or the budget). */
        private const val POWER_SAVING_WAIT_MS = 15_000L

        /** Set up the crash guard only once per app process. */
        @Volatile private var crashWatchPresent = false

        private const val POCKET_ON_TEXT =
            "🎒 Pocket mode on – touches are swallowed. Way out: hold the IH button for 2 s, power button, " +
                "volume down 3 times or both volume keys briefly together (don't hold)"
        private const val STOP_ON_TEXT = "Shield on: touching the screen stops the bot (the IH button works normally)"
    }

    private val main = Handler(Looper.getMainLooper())
    private val imageWorker = Executors.newSingleThreadExecutor()
    /** Reads the screenshots (core recognition). */
    private val reader = GameReader()

    /**
     * Review round 2 (Nov 23): the second text recognition (Google ML Kit) for numbers the core cannot read – only created
     * when the setting is on at a start (null = never set up).
     */
    private var mlKit: MlKitReader? = null

    /**
     * Review: text only into fields of Idle Heroes. Review before publishing (Nov 22): only into the allowed game apps
     * (allow-list) – never "the app that is in front". Review round 2 (Nov 23): only windows known to be the game's are
     * read at all.
     */
    private val textInput by lazy { TextInput(this, main, { gamePackages }, { mapping.isGame(it) }) }
    private var window: FloatingWindow? = null
    private var bot: AuctionBot? = null
    private val stepTask = Runnable { step() }
    private var rememberedStartSg: Int? = null

    /** Scrolling: swipe ratio this run started with (only what the run learned on top is remembered). */
    private var swipeStart: Double? = null

    // Diagnostics (the bot once did nothing).
    @Volatile private var diagnoseSaved = false
    @Volatile private var lastDiagnosisRow = 0L
    @Volatile private var unknownSince: Long? = null
    @Volatile private var unknownImageSaved = false

    /** After a password input, save no screenshots for one minute (privacy). */
    @Volatile private var noImagesUntil = 0L

    /**
     * Review (privacy): may a screenshot with this screen be saved? [place] must come from EXACTLY the screenshot in
     * question (see [GameReader.refreshed]) – null (not read) means no.
     */
    private fun imagesAllowed(place: Place?): Boolean =
        place != null && ReportPrivacy.imageAllowed(place, System.currentTimeMillis(), noImagesUntil)

    /** Review: when a step last ran (for the watchdog). */
    private var lastStepAt = 0L

    /**
     * Review ("bot stood still forever after Pause → Resume"): watchdog. If a run is active but no step came for
     * [STANDSTILL_MS] and none is scheduled, the next step is kicked off (with a log line).
     * Nothing can run twice: whatever is on its way (screenshot, gesture, text) has its own emergency times, which are
     * much shorter.
     */
    private val watchdog: Runnable = object : Runnable {
        override fun run() {
            if (bot == null || !runActive()) return
            val quietFor = System.currentTimeMillis() - lastStepAt
            if (quietFor > STANDSTILL_MS && !main.hasCallbacks(stepTask)) {
                BotState.log("The bot stood still for ${quietFor / 1000} s (no step scheduled) – continuing now")
                lastStepAt = System.currentTimeMillis()
                schedule(0)
            }
            main.postDelayed(this, WATCHDOG_MS)
        }
    }

    /**
     * Field test ("Screenshot failed (error 3)"): Android only allows screenshots of the accessibility service
     * with a minimum interval. The bot waits at least this long between two screenshots.
     */
    private val minPhotoGapMs = 380L
    @Volatile private var lastPhotoAt = 0L
    @Volatile private var tooFastReported = false

    /** How long the last screenshot + recognition took (for the log: where does the time go?). */
    @Volatile private var lastPhotoDurationMs = 0L

    /** Is the bot stuck? Then send an error report automatically. */
    private val stall = Stall()

    // ---------------- IH button only over Idle Heroes (version 1.11) ----------------

    /** Decides when the IH button is visible (rules and tests in the core). */
    private var buttonVisibility: ButtonVisibility? = null

    /**
     * Was Idle Heroes (an allowed game app) in front in this run? Only from then on the bot stops when another app comes
     * to the front, and only then a shield is put up.
     */
    @Volatile private var gameChecked = false

    /** Window events often come in bursts – only check shortly afterwards what is in front. */
    private val foregroundTask = Runnable { checkForeground() }

    /**
     * Review before publishing (Nov 22): the allowed game apps (allow-list) – packageNames of the accessibility config
     * (res/xml/accessibility_service.xml; the debug build adds the fake game). Android sends events only from these apps,
     * text goes only into them, and screenshots are only kept while one of them is alone in front.
     */
    @Volatile private var gamePackages: Set<String> = setOf(GameInFront.IDLE_HEROES)

    /** For the settings (START opens the game): the allowed game apps. */
    val gameApps: Set<String> get() = gamePackages

    /** Did the player agree in the app ([Consent])? Until then the service does nothing. */
    private var agreed = false

    /** Last result of "which app is in front?" and when (SystemClock.uptimeMillis). */
    @Volatile private var frontSituation = GameInFront.Situation.UNCLEAR
    @Volatile private var frontSituationAt = 0L

    /** May a screenshot taken now be kept (game alone in front)? Last result and when (SystemClock.uptimeMillis). */
    @Volatile private var lastRelease = false
    @Volatile private var lastReleaseAt = 0L

    /** When Idle Heroes was last seen in front in this run (System.currentTimeMillis, 0 = not yet). */
    private var gameLastInFront = 0L

    /**
     * Privacy review, round 2 (Nov 23): which app windows are the game's (learned from its own events) or this app's –
     * every other one is another app. No window is ever asked which app it belongs to.
     */
    private val mapping = WindowAssignment()

    /** Since when it is not known what is in front during a run (SystemClock.uptimeMillis, 0 = known). */
    private var unclearSince = 0L

    /** System windows thicker than this (pixels) cover the game. */
    private val coveringPx by lazy { (COVERING_FROM_DP * resources.displayMetrics.density).toInt() }

    /** Is the bot waiting right now because Idle Heroes is not in front (logged once)? */
    private var waitsForGame = false

    /** When the time of the last step was saved last (for the screen lock after a crash). */
    private var stepRememberedAt = 0L

    /** Is the key filter (volume keys) on right now? null = not set yet. */
    private var keyFilterOn: Boolean? = null

    /**
     * Review before publishing (Nov 22): Android only sends events of the game apps, so whether another app came to
     * the front is checked by a light timer: every second during a run, every 2.5 s while the IH button is shown only
     * over the game, otherwise not at all (the game's own events say when it comes to the front).
     */
    private val foregroundPace: Runnable = object : Runnable {
        override fun run() {
            val ms = paceMs()
            if (ms <= 0L) return
            checkForeground()
            main.postDelayed(this, ms)
        }
    }

    /**
     * Review: "which app is in front?" asks Android for the window list – that can take a moment. So it runs in its own
     * thread; the result arrives in the main thread. (Review round 2, Nov 23: no window's content is asked any more.)
     */
    private val foregroundThread = Executors.newSingleThreadExecutor()
    private var foregroundInFlight = false
    private var foregroundAgain = false

    /** During a run it is not checked what is in front (does not disturb the bot) – once afterwards. */
    private var foregroundOutdated = false

    /** Bot, pause or a [Variant] hook ([Variant.observe]) changed → check the button again (in the main thread). */
    private val stateChanged: () -> Unit = { main.post { checkButton() } }

    // ---------------- Shield during the run ----------------

    /**
     * The transparent shield over the whole screen (null = none right now). Field test 1.20 ("could not get back into
     * the phone"): it is ONLY there while the bot is really running (not when paused, never after a stop), and it
     * remembers nothing – after a restart of the app or the phone there is never a shield.
     *  - Normal ("touch stops the bot"): the first touch from outside is swallowed, then the bot stops
     *    and the shield is gone right away.
     *  - Pocket mode: touches are swallowed. Way out: hold the IH button for 2 s, power button (stops the bot), both
     *    volume keys briefly together (emergency stop), or Idle Heroes is no longer in front.
     * The IH button always lies on top and stays usable.
     */
    private var shield: PocketShield? = null

    /** Is the current shield in pocket mode (swallows everything)? Otherwise a touch stops the bot. */
    private var shieldPocket = false

    /**
     * Field test 1.30 (the shield swallowed the bot's taps): is the shield "a touch stops the bot" used in this run?
     * Only with the setting "Bot stops" (still being tested) – the default is no shield.
     */
    private var touchStops = false

    /** No more shield in this run (the shield failed, or the shield guard removed it). */
    private var shieldBlocked = false

    /** Is the screen on? */
    @Volatile private var screenOn = true

    /** Field test 1.20: pocket mode – hold the IH button for [POCKET_HOLD_MS], then it is off. */
    private val pocketUnlock = Runnable { pocketUnlocked() }

    /** Since when another app than Idle Heroes is in front (0 = not), and whether pocket mode was on then. */
    private var foreignInFrontSince = 0L
    private var foreignWasPocket = false
    private val foregroundGuard = Runnable { fetchForeground { evaluateForeground(it) } }

    /** Is this app in front right now (settings)? Then there is no shield – the player is using it. */
    private var ownAppInFront = false

    // Shield guard (own thread, also runs when the main thread hangs). Times in SystemClock.uptimeMillis.
    /** Since when the shield is there (0 = none). */
    @Volatile private var shieldSince = 0L

    /** When the main thread last reported "I'm alive" (heartbeat, while the shield is there). */
    @Volatile private var mainAlive = 0L

    /** When a step last ran – and when the next one is scheduled. */
    @Volatile private var stepRan = 0L
    @Volatile private var stepPlanned = 0L

    /** End of the run according to the time limit (System.currentTimeMillis, 0 = no limit). */
    @Volatile private var runEndMs = 0L
    private var shieldGuard: Thread? = null
    private val heartbeat: Runnable = object : Runnable {
        override fun run() {
            mainAlive = SystemClock.uptimeMillis()
            if (shield != null) main.postDelayed(this, 1_000)
        }
    }

    /** Emergency stop: when the volume keys were last pressed (time of the key event). */
    private var volumeDownPressed = Long.MIN_VALUE / 2
    private var volumeUpPressed = Long.MIN_VALUE / 2

    /** The last (at most 3) presses of volume down – for "volume down 3 times". */
    private val volumeDownQueue = ArrayDeque<Long>()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    screenOff()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> screenOn = true
            }
            // Review: also check the IH button again (it is gone on the lock screen). Review before publishing (Nov 22):
            // and once what is in front (the light timer pauses while the screen is off).
            main.post {
                checkButton()
                if (screenOn) checkForeground()
            }
        }
    }

    // ---------------- Overnight checks: battery (see NightCheck) ----------------

    /** Too hot: no screenshots, no taps until the battery is cool again (main thread only). */
    private var heatPause = false

    /** Power saving for this run (setting "Power saving"). */
    private var powerSaving = false

    /** Battery messages from Android (charge, charging, temperature) – checked in the main thread. */
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            val battery = NightCheck.batteryFrom(i)
            main.post { batteryCheck(battery) }
        }
    }

    /**
     * During a run: below [NightCheck.BATTERY_MIN_PERCENT] % and not charging → stop and lock the screen; hotter than
     * [NightCheck.HOT_C] °C → pause bidding (no taps) until it is below [NightCheck.COOL_C] °C again.
     */
    private fun batteryCheck(battery: NightCheck.Battery) {
        BotState.batteryTemp = battery.tempC
        if (!runActive()) {
            heatPause = false
            return
        }
        val percent = battery.percent
        if (percent != null && percent < NightCheck.BATTERY_MIN_PERCENT && !battery.loading) {
            BotState.log("Battery at $percent % and not charging – stopping the bot")
            bot?.stopByHand()
            finish(StopReason.BATTERY_LOW)
            return
        }
        val t = battery.tempC ?: return
        val degrees = String.format(java.util.Locale.US, "%.1f °C", t)
        if (!heatPause && t > NightCheck.HOT_C) {
            heatPause = true
            BotState.log("The phone is too hot ($degrees) – bidding paused (no taps) until it is below ${NightCheck.COOL_C.toInt()} °C")
            BotState.announce()
        } else if (heatPause && t < NightCheck.COOL_C) {
            heatPause = false
            BotState.log("The phone has cooled down ($degrees) – bidding again")
            val b = bot
            if (b != null && BotState.session == BotState.Run.RUNNING) {
                b.paused = false
                if (main.hasCallbacks(stepTask)) schedule(0)
            }
            BotState.announce()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // Review round 2 (Nov 23): moves a consent of an older version once – before anything is logged (see Consent).
        Consent.given(this)
        BotState.init(this)
        crashWatchSetup()
        // Encrypt a secondary password saved in plain text by an older version (once).
        runCatching { Secret.migrate(this) }
        // Review before publishing (Nov 22): the allow-list of game apps = packageNames of the accessibility config.
        gamePackages = runCatching { serviceInfo?.packageNames?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() }
            .getOrNull()?.takeIf { it.isNotEmpty() } ?: setOf(GameInFront.IDLE_HEROES)
        // The volume keys are only looked at during a run.
        keyFilter(false)
        // Review before publishing (Nov 22): without the player's consent (shown in the app before the accessibility
        // settings) the service stays idle: no IH button, no screenshots, no taps.
        if (!Consent.given(this)) {
            BotState.log("Accessibility service connected – it does nothing until you agree in the app")
            BotState.announce()
            runCatching {
                Toast.makeText(this, "IH Auction Bot: open the app and tap \"Agree\" first – until then it does nothing.", Toast.LENGTH_LONG).show()
            }
            return
        }
        activate()
    }

    /** The player agreed in the app (or the emulator test did): from now on the service works. */
    fun consentChanged() {
        if (Looper.myLooper() == Looper.getMainLooper()) checkConsent() else main.post { checkConsent() }
    }

    private fun checkConsent() {
        if (agreed || instance !== this || !Consent.given(this)) return
        activate()
    }

    /** Everything the service does – only after the consent ([Consent]). */
    private fun activate() {
        if (agreed) return
        agreed = true
        BotState.log("Accessibility service connected")
        // Review round 3 (Nov 23): the game's window ids are no longer saved (whether the phone had restarted in between
        // could only be guessed) – they are learned again from the game's events. The file of older versions goes.
        runCatching { deleteSharedPreferences(OLD_WINDOW_FILE) }
        // Leftovers of the flight recorder from before (crash in the middle of a run).
        ReportSender.deleteLeftovers(this)
        buttonVisibility = ButtonVisibility(
            ownPackage = packageName,
            gamePackage = GameStore.load(this),
            onlyInGame = SettingsStore.load(this).buttonOnlyInGame,
            allowedGames = gamePackages,
        )
        window = FloatingWindow(this).also { it.showWindow() }
        // Pocket mode: notice when the screen goes off/on.
        screenOn = runCatching { (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive }.getOrDefault(true)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(screenReceiver, filter)
        }.onFailure { BotState.log("Pocket mode: screen events not available (${it.message})") }
        // Overnight checks: battery charge and temperature (a system message, delivered at once and on every change).
        runCatching {
            val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(batteryReceiver, batteryFilter, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(batteryReceiver, batteryFilter)
        }.onFailure { BotState.log("Battery messages not available (${it.message})") }
        BotState.observe(stateChanged)
        Variant.observe(stateChanged)
        main.post(foregroundTask)
        schedulePace()
        // Review: if a run was still active when (re)connecting, the app crashed in the middle of the run or was killed
        // by Android. The bot is off now, the shield gone, the game unprotected – so lock the screen once.
        // Review before publishing (Nov 22): only if the last step was less than 2 minutes ago AND Idle Heroes is in
        // front – not after a reboot or an update hours later.
        // Review round 3 (Nov 23): the game's window is no longer remembered across the restart, so right after it the
        // game is not known yet. The screen is locked as soon as Idle Heroes is seen in front again (its next event),
        // but only until 2 minutes after the last step – if it is not seen by then, the screen is not locked.
        if (RunStore.restartWithOpenRun(this)) {
            val latest = RunStore.lastStep(this)
            val beforeMs = System.currentTimeMillis() - latest
            if (beforeMs !in 0L..LOCK_AFTER_STEP_MS) {
                BotState.log("A run was still open (last step more than 2 min ago) – the bot is off, the screen is not locked")
            } else {
                crashLockUntil = latest + LOCK_AFTER_STEP_MS
                BotState.log(
                    "The app was killed in the middle of a run (crash or Android) – the bot is off; the screen is locked " +
                        "as soon as Idle Heroes is seen in front (for about ${(LOCK_AFTER_STEP_MS - beforeMs).coerceAtLeast(0L) / 1000} s)",
                )
                main.postDelayed(crashLockExpiry, (crashLockUntil - System.currentTimeMillis()).coerceAtLeast(0L))
            }
        }
    }

    /**
     * Review round 3 (Nov 23): after a crash in the middle of a run, lock the screen until this time
     * (System.currentTimeMillis) as soon as Idle Heroes is seen in front – 0 = nothing pending.
     */
    private var crashLockUntil = 0L

    /** The time for the lock after a crash is over without Idle Heroes being seen in front. */
    private val crashLockExpiry = Runnable {
        if (crashLockUntil != 0L) {
            crashLockUntil = 0L
            BotState.log("The app was killed in the middle of a run – the bot is off (Idle Heroes was not seen in front, the screen is not locked)")
        }
    }

    /** Idle Heroes is in front (main thread): lock the screen once if a crash in the middle of a run asked for it. */
    private fun crashLockCheck() {
        val deadline = crashLockUntil
        if (deadline == 0L) return
        crashLockUntil = 0L
        main.removeCallbacks(crashLockExpiry)
        if (System.currentTimeMillis() > deadline || runActive() || phoneLocked()) return
        BotState.log("The app was killed in the middle of a run (crash or Android) – Idle Heroes is in front, locking the screen")
        BotState.lastMessage = "The bot was killed in the middle of a run – screen locked"
        BotState.announce()
        main.postDelayed({
            if (!runActive()) {
                val ok = performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                BotState.log(if (ok) "Screen turned off" else "Turning the screen off failed")
            }
        }, 500)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Only window changes matter (which app is in front?) – otherwise do nothing. Review before publishing (Nov 22):
        // Android only sends them from the allowed game apps (packageNames); nothing at all without the consent.
        if (!agreed) return
        val e = event ?: return
        // Privacy review, round 2 (Nov 23): the window an event of the game comes from is the game's – that is how the
        // service knows the game's windows without asking any window what it is. Only the window id and the event's app
        // are used (and only apps of the allow-list count).
        // Review round 3 (Nov 23): only in memory – the window ids are no longer saved.
        val newOne = mapping.learn(e.windowId, e.packageName?.toString(), gamePackages)
        val typeName = e.eventType
        if (!newOne && typeName != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && typeName != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        main.removeCallbacks(foregroundTask)
        main.postDelayed(foregroundTask, FOREGROUND_PAUSE_MS)
    }

    /** Pocket mode safety: if the accessibility service is interrupted, pocket mode is off. */
    override fun onInterrupt() {
        pocketOff("accessibility service interrupted")
    }

    /**
     * Emergency stop: both volume keys briefly together (the second at most [EMERGENCY_STOP_MS] after the first) →
     * bot stops, shield gone, pocket mode off. Pressing the second key already counts – don't hold (holding for 3 s
     * otherwise turns on Android's accessibility shortcut, e.g. TalkBack). Review: if this shortcut is set up, Android
     * may swallow "both together" – that is why volume down 3 times within [QUIETER_3X_MS] works too.
     * The keys still work completely normally: no key is ever swallowed here (always false).
     *
     * Review before publishing (Nov 22): Android only sends keys while a run is active (the key filter is switched on
     * only then, see [keyFilter]). Only the two volume keys are looked at; every other key is ignored right away.
     * No key is ever logged – only the line "Emergency stop: …".
     */
    override fun onKeyEvent(event: KeyEvent?): Boolean {
        val e = event ?: return false
        val code = e.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_DOWN && code != KeyEvent.KEYCODE_VOLUME_UP) return false
        if (!agreed || (!runActive() && shield == null)) return false
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount != 0) return false
        val stamp = e.eventTime
        when (code) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                volumeDownPressed = stamp
                volumeDownQueue.addLast(stamp)
                while (volumeDownQueue.size > 3) volumeDownQueue.removeFirst()
                if (stamp - volumeUpPressed in 0L..EMERGENCY_STOP_MS) {
                    emergencyStop("both volume keys")
                } else if (volumeDownQueue.size == 3 && stamp - volumeDownQueue.first() in 0L..QUIETER_3X_MS) {
                    emergencyStop("volume down 3 times")
                }
            }
            KeyEvent.KEYCODE_VOLUME_UP -> {
                volumeUpPressed = stamp
                if (stamp - volumeDownPressed in 0L..EMERGENCY_STOP_MS) emergencyStop("both volume keys")
            }
        }
        return false
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        main.removeCallbacks(stepTask)
        main.removeCallbacks(foregroundTask)
        main.removeCallbacks(watchdog)
        main.removeCallbacks(foregroundGuard)
        main.removeCallbacks(foregroundPace)
        main.removeCallbacks(crashLockExpiry)
        crashLockUntil = 0L
        agreed = false
        runCatching { foregroundThread.shutdown() }
        // Review: if the accessibility service is turned off in the middle of a run (settings), that is not a crash –
        // do not lock when it is turned on again. (The starting SG stays saved for the budget.)
        if (runActive()) RunStore.dontReportRestart(this)
        // Always remove the shield too (the shield guard also ends as soon as instance is no longer this service).
        BotState.pocketModeWanted = false
        shieldGone()
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(batteryReceiver) }
        BotState.forgetState(stateChanged)
        Variant.forgetState(stateChanged)
        bot?.stopByHand()
        bot = null
        window?.detach()
        window = null
        instance = null
        if (BotState.session == BotState.Run.RUNNING || BotState.session == BotState.Run.PAUSE) {
            BotState.session = BotState.Run.STOPPED
        }
    }

    // ---------------- IH button: when visible? ----------------

    private fun runActive(): Boolean = BotState.session == BotState.Run.RUNNING || BotState.session == BotState.Run.PAUSE

    /** Does a [Variant] hook hold the IH button right now ([Variant.buttonLock])? */
    private fun buttonLocked(): Boolean = Variant.buttonLock() != null

    /** Is the bot running (also paused) or does a hook hold the button? Then the button is always visible. */
    private fun buttonMustStay(): Boolean = runActive() || buttonLocked()

    /** Show or put away the button – depending on what is in front. Only call from the main thread. */
    private fun checkButton() {
        // Review before publishing (Nov 22): volume keys only during a run; the light timer only while needed.
        keyFilter(runActive())
        schedulePace()
        val sightView = buttonVisibility
        if (sightView == null) {
            shieldCheck()
            return
        }
        val kept = buttonMustStay()
        if (!kept && foregroundOutdated) {
            // Run just ended (or the hook let go of the button): first check what is in front now (this checks here again).
            foregroundOutdated = false
            main.removeCallbacks(foregroundTask)
            main.post(foregroundTask)
        }
        // "Hide" also works while the bot is running (it is stopped first) – just not
        // while a hook holds the button ([Variant.buttonLock]).
        // In pocket mode the IH button always stays (for unlocking).
        // Review: on the lock screen it is gone (otherwise "Start" could be tapped there) – unless the
        // bot is running (stopping always works).
        val blockedWithoutRun = !kept && shield == null && phoneLocked()
        window?.visibilityState(!blockedWithoutRun && sightView.visible(kept || shield != null), hideAllowed = !buttonLocked())
        shieldCheck()
    }

    // ---------------- Shield (field test 1.20: "safe pocket mode") ----------------

    private fun phoneLocked(): Boolean =
        runCatching { (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked }.getOrDefault(false)

    /**
     * Shield there or gone? Only there if the bot is really running (not paused), the screen is on and the phone is not
     * locked, no other app is in front and the IH button lies safely above the shield (otherwise there is none). Normal
     * or pocket mode depending on [BotState.pocketModeWanted]. Only call from the main thread.
     */
    private fun shieldCheck() {
        val f = window
        val s = shield
        if (f == null || !f.isShown || bot == null || BotState.session != BotState.Run.RUNNING || shieldBlocked ||
            !screenOn || foreignInFrontSince != 0L || ownAppInFront || phoneLocked()
        ) {
            if (s != null) shieldGone()
            return
        }
        val pocket = BotState.pocketModeWanted
        // Field test 1.30: without pocket mode there is only a shield if "Bot stops" is set.
        if (!pocket && !touchStops) {
            if (s != null) shieldGone()
            return
        }
        if (s != null) {
            if (pocket != shieldPocket) {
                shieldPocket = pocket
                s.hint(pocket)
                BotState.pocketModeActive = pocket
                if (pocket) f.collapse()
                BotState.log(if (pocket) POCKET_ON_TEXT else STOP_ON_TEXT)
                BotState.announce()
            }
            return
        }
        // Review before publishing (Nov 22): a new shield only once Idle Heroes is confirmed in front in this run.
        if (!gameChecked || frontSituationFresh() != GameInFront.Situation.GAME) return
        // Review: if a gesture of the bot is on its way without a shield right now, no new shield – its finger could
        // otherwise land on the fresh shield and stop the bot. As soon as it is over, this is checked again.
        if (gesturesInFlight > 0) return
        val newOne = PocketShield(this, gestureStalled = { shieldGestureStalled() }, touched = { shieldTouched() })
        newOne.hint(pocket)
        if (!newOne.showWindow()) {
            shieldBlocked = true
            BotState.pocketModeWanted = false
            BotState.lastMessage = "Shield could not be turned on"
            BotState.announce()
            return
        }
        // The IH button must lie visibly and usably ABOVE the shield – if that fails, there is no shield.
        if (!f.overShield()) {
            runCatching { newOne.detach() }
            shieldBlocked = true
            BotState.pocketModeWanted = false
            BotState.log("IH button could not be placed above the shield – no shield in this run")
            recreateButton()
            return
        }
        shield = newOne
        shieldPocket = pocket
        val current = SystemClock.uptimeMillis()
        mainAlive = current
        shieldSince = current
        main.removeCallbacks(heartbeat)
        main.post(heartbeat)
        startShieldGuard()
        BotState.pocketModeActive = pocket
        if (pocket) f.collapse()
        BotState.log(if (pocket) POCKET_ON_TEXT else STOP_ON_TEXT)
        BotState.announce()
    }

    private fun shieldGone() {
        val s = shield ?: return
        shield = null
        shieldSince = 0L
        main.removeCallbacks(pocketUnlock)
        main.removeCallbacks(heartbeat)
        runCatching { s.detach() }
        BotState.pocketModeActive = false
        BotState.log(if (shieldPocket) "🎒 Pocket mode off – shield removed" else "Shield removed")
        BotState.announce()
    }

    /** The IH button is no longer there (e.g. it could not be brought to the front): create it anew. */
    private fun recreateButton() {
        runCatching { window?.detach() }
        window = runCatching { FloatingWindow(this).also { it.showWindow() } }
            .onFailure { BotState.log("IH button could not be created anew: ${it.message}") }
            .getOrNull()
    }

    /** Pocket mode off (the shield stays while the bot is running – then a touch stops the bot). */
    private fun pocketOff(why: String) {
        if (!BotState.pocketModeWanted && !(shield != null && shieldPocket)) return
        BotState.pocketModeWanted = false
        BotState.log("🎒 Pocket mode off ($why)")
        shieldCheck()
    }

    /** Pocket mode safety: shield gone right away and not again in this run (shield guard). */
    private fun shieldEmergencyStop(why: String) {
        shieldBlocked = true
        BotState.pocketModeWanted = false
        if (shield != null) BotState.log("Shield guard: shield removed – $why")
        shieldGone()
    }

    /**
     * Field test 1.20: screen off (power button) → pocket mode off for good, shield gone, and a running bot stops
     * (without the screen it sees nothing). None of this comes back by itself when the screen is turned on.
     */
    private fun screenOff() {
        val wasPocket = BotState.pocketModeWanted
        BotState.pocketModeWanted = false
        shieldGone()
        if (runActive()) {
            BotState.log("Screen turned off" + (if (wasPocket) " – pocket mode off" else "") + " – stopping the bot")
            bot?.stopByHand()
            finish(StopReason.SCREEN_OFF)
        }
    }

    /** Emergency stop ([how]: both volume keys or volume down 3 times): bot stops (without locking), shield gone, pocket mode off. */
    private fun emergencyStop(how: String) {
        volumeDownPressed = Long.MIN_VALUE / 2
        volumeUpPressed = Long.MIN_VALUE / 2
        volumeDownQueue.clear()
        if (!runActive() && shield == null && !BotState.pocketModeWanted) return
        BotState.log("Emergency stop: $how – shield removed, pocket mode off")
        BotState.pocketModeWanted = false
        shieldGone()
        if (runActive()) {
            bot?.stopByHand()
            finish(StopReason.EMERGENCY_STOP)
        }
    }

    /**
     * Nov 23: only for the emulator test (TestControl exists in the debug build only, main thread): the same emergency
     * stop as the volume keys. The emulator does not pass the keys to the accessibility service – the key path itself
     * needs a phone test.
     */
    fun emergencyStopTest() = emergencyStop("test control")

    /**
     * Normal mode: someone touched the screen (not the bot). The touch was swallowed; now the bot stops
     * (without locking – the player is there after all), and the shield is gone right away.
     */
    private fun shieldTouched() {
        if (shield == null || shieldPocket) return
        shieldGone()
        if (runActive()) {
            BotState.log("Screen touched – stopping the bot")
            bot?.stopByHand()
            finish(StopReason.TOUCHED)
        }
    }

    /**
     * Pocket mode safety: guard in its own thread – independent of the core and the main thread.
     *  - If the main thread does not respond for [MAIN_STALLED_MS] while the shield is there: kill the app (then Android
     *    surely removes the shield; when the accessibility service restarts, the screen is locked once).
     *  - If no step came for [LOOP_STILL_MS] (and none is scheduled), or the end time passed 1 minute ago:
     *    shield gone and not again in this run.
     */
    private fun startShieldGuard() {
        if (shieldGuard?.isAlive == true) return
        val service = this
        val t = Thread(Runnable {
            while (instance === service) {
                try {
                    Thread.sleep(1_000)
                } catch (e: InterruptedException) {
                    return@Runnable
                }
                if (shieldSince == 0L) continue
                val current = SystemClock.uptimeMillis()
                val mute = current - mainAlive
                if (mute > MAIN_STALLED_MS) {
                    runCatching { BotState.log("Shield guard: the app has not responded for ${mute / 1000} s – killing it so that the shield is gone") }
                    android.os.Process.killProcess(android.os.Process.myPid())
                    return@Runnable
                }
                val quietFor = current - maxOf(stepRan, stepPlanned) > LOOP_STILL_MS
                val end = runEndMs
                val afterEnd = end > 0L && System.currentTimeMillis() > end + 60_000L
                if (quietFor || afterEnd) {
                    main.post {
                        shieldEmergencyStop(if (quietFor) "the bot has not made a step for ${LOOP_STILL_MS / 1000} s" else "the end time passed 1 minute ago")
                    }
                }
            }
        }, "IH-ShieldGuard")
        t.isDaemon = true
        shieldGuard = t
        t.start()
    }

    /**
     * Pocket mode safety: if the app crashes, first remove the shield (in the main thread this works right away; in
     * another thread Android removes it together with the killed app), then carry on as always (Android kills the app).
     */
    private fun crashWatchSetup() {
        if (crashWatchPresent) return
        crashWatchPresent = true
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, errors ->
            val d = instance
            if (d != null && d.shieldSince != 0L) {
                // Review: if there was a shield, do NOT take the normal path – Android's crash dialog can wait for
                // minutes, and the shield would lie on top of it. Remove the shield right away (only works in the main
                // thread), then kill the app – then Android removes everything else too. (Android still logs the crash.)
                runCatching { if (Looper.myLooper() == Looper.getMainLooper()) d.shieldGoneNow() }
                runCatching { BotState.log("Crash (${errors.javaClass.simpleName}) – shield removed, killing the app") }
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }
            runCatching { BotState.log("Crash (${errors.javaClass.simpleName})") }
            if (before != null) {
                before.uncaughtException(thread, errors)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }
        }
    }

    /**
     * Only for the crash: shield gone IMMEDIATELY (removeViewImmediate), without log and display. Only when the windows
     * are really gone does the shield count as gone – otherwise the shield guard kills the app.
     */
    private fun shieldGoneNow() {
        val s = shield ?: return
        if (s.removeNow()) {
            shield = null
            shieldSince = 0L
        }
    }

    /** For the IH button: is the pocket mode shield there right now (a normal tap does nothing, only holding for 2 s)? */
    fun pocketBlocked(): Boolean = shield != null && shieldPocket

    /** IH panel: "🎒 Pocket mode" tapped (on/off, as long as it is not locking yet). */
    fun togglePocketMode() {
        if (pocketBlocked()) return // locked – off only via the ways out
        setPocketMode(!BotState.pocketModeWanted)
    }

    /** Settings / IH panel: pocket mode for this run yes/no. Takes effect while the bot is running. */
    fun setPocketMode(on: Boolean) {
        if (!on && pocketBlocked()) return // locked – off only via the ways out
        BotState.pocketModeWanted = on
        BotState.log(
            if (!on) "🎒 Pocket mode off" else if (runActive()) "🎒 Pocket mode is turning on" else "🎒 Pocket mode: turns on at the start",
        )
        main.post { shieldCheck() }
        BotState.announce()
    }

    /** IH button pressed in pocket mode: after [POCKET_HOLD_MS] pocket mode is off (unless released before). */
    fun pocketButtonPressed() {
        main.removeCallbacks(pocketUnlock)
        main.postDelayed(pocketUnlock, POCKET_HOLD_MS)
    }

    fun pocketButtonSlipped() {
        main.removeCallbacks(pocketUnlock)
    }

    fun pocketButtonReleased() {
        main.removeCallbacks(pocketUnlock)
    }

    private fun pocketUnlocked() {
        if (!pocketBlocked()) return
        pocketOff("IH button held for 2 s")
        window?.expand()
    }

    /** A gesture of the bot got stuck on the shield: longer lead time; too often → stop the bot. */
    private fun shieldGestureStalled() {
        // Field test 1.30: this tap did NOT arrive in the game – remember it (e.g. then write no text).
        gestureStayedStalled = true
        val s = shield ?: return
        val tooOften = s.passThrough.swallowed()
        BotState.log(
            "🎒 Shield: a tap of the bot got stuck on the shield (#${s.passThrough.swallowed}) – " +
                "now waiting ${s.passThrough.leadMs} ms before it taps",
        )
        if (tooOften && runActive()) {
            bot?.stopByHand()
            finish(StopReason.POCKET_MODE_TIPS)
        }
    }

    /**
     * "If Idle Heroes is not open, the bot turns itself off": if another app is in front during the run (not Idle
     * Heroes, no system window, not this app), the shield is gone IMMEDIATELY (the phone has to work there) and pocket
     * mode is off. If it stays like that, the bot stops about [FOREIGN_FRONT_MS] after Idle Heroes was last seen in front
     * (at least [FOREIGN_MIN_MS] after the other app was noticed). The screen is only locked if pocket mode was on –
     * otherwise the player is using the phone right now.
     * Review before publishing (Nov 22): [situation] comes from polling the window list (Android no longer sends events of
     * other apps). Review round 2 (Nov 23): the other app's name is not even known (no window is asked what it is).
     */
    private fun gameInFrontGuard(situation: GameInFront.Situation) {
        main.removeCallbacks(foregroundGuard)
        if (BotState.session != BotState.Run.RUNNING) {
            foreignInFrontSince = 0L
            ownAppInFront = false
            return
        }
        if (situation == GameInFront.Situation.UNCLEAR) {
            // Review: Android said nothing just now – if the check is running, look again soon.
            if (foreignInFrontSince != 0L) main.postDelayed(foregroundGuard, 500)
            return
        }
        // This app in front (settings from the IH panel): no shield while it is in front – and no stop.
        val ownApp = situation == GameInFront.Situation.OWN_APP
        if (ownApp != ownAppInFront) {
            ownAppInFront = ownApp
            shieldCheck()
        }
        if (situation != GameInFront.Situation.FOREIGN) {
            if (foreignInFrontSince != 0L) {
                foreignInFrontSince = 0L
                BotState.log("Idle Heroes is in front again – the bot carries on")
                shieldCheck()
            }
            return
        }
        // Only once Idle Heroes was in front in THIS run – starting in the settings and then opening the game must work.
        if (!gameChecked) return
        val current = System.currentTimeMillis()
        if (foreignInFrontSince == 0L) {
            foreignInFrontSince = current
            foreignWasPocket = BotState.pocketModeWanted || pocketBlocked()
            BotState.pocketModeWanted = false
            shieldGone()
            BotState.log("Another app is in front – shield removed; if it stays like that, the bot stops in about ${FOREIGN_FRONT_MS / 1000} s")
        }
        val remaining = GameInFront.stopAt(foreignInFrontSince, gameLastInFront, FOREIGN_FRONT_MS, FOREIGN_MIN_MS) - current
        if (remaining > 0) {
            main.postDelayed(foregroundGuard, remaining)
            return
        }
        foreignInFrontSince = 0L
        bot?.stopByHand()
        finish(
            StopReason.GAME_NOT_IN_FRONT,
            forceLocks = foreignWasPocket,
            text = "Idle Heroes was no longer in front (another app) – bot stopped",
        )
    }

    private fun checkForeground() {
        if (buttonVisibility == null) return
        // Review: query in its own thread; if one is already running, exactly once more afterwards.
        if (foregroundInFlight) {
            foregroundAgain = true
            return
        }
        foregroundInFlight = true
        fetchForeground { glance ->
            foregroundInFlight = false
            evaluateForeground(glance)
            if (foregroundAgain) {
                foregroundAgain = false
                checkForeground()
            }
        }
    }

    /**
     * Result of "what is in front?" (main thread) – from the regular check or the one right after a screenshot.
     * Review round 2 (Nov 23): an app window that just appeared is not judged yet ([Glance.unknown]) – then look again
     * shortly (the game's event for it may still come).
     */
    private fun evaluateForeground(glance: Glance) {
        val sightView = buttonVisibility ?: return
        frontSituation = glance.situation
        frontSituationAt = SystemClock.uptimeMillis()
        if (glance.unknown && !main.hasCallbacks(foregroundTask)) main.postDelayed(foregroundTask, NEW_WINDOW_AGAIN_MS)
        if (glance.situation == GameInFront.Situation.GAME) {
            gameInFrontSeen(sightView, glance.pkg)
            crashLockCheck()
        }
        if (buttonMustStay()) {
            // Bot running (or a hook holds the button): the button stays anyway – just check again once later.
            foregroundOutdated = true
            // But check whether Idle Heroes is still in front (otherwise the bot stops, see [gameInFrontGuard]).
            if (BotState.session == BotState.Run.RUNNING || foreignInFrontSince != 0L) gameInFrontGuard(glance.situation)
            checkButton()
            return
        }
        sightView.foregroundSeen(glance.pkg)
        checkButton()
    }

    /**
     * An allowed game app is in front: during a run that confirms the game for this run (shield, stop when leaving it);
     * the app is remembered for the settings ("Idle Heroes recognised") – only ever an app of the allow-list.
     */
    private fun gameInFrontSeen(sightView: ButtonVisibility, pkg: String?) {
        if (BotState.session == BotState.Run.RUNNING) {
            gameLastInFront = System.currentTimeMillis()
            gameChecked = true
        }
        if (pkg != null && sightView.learn(pkg)) {
            GameStore.saveSettings(this, pkg)
            BotState.log("IH button: Idle Heroes is the app \"$pkg\"")
        }
    }

    /** The last result of "which app is in front?", if it is recent – otherwise [GameInFront.Situation.UNCLEAR]. */
    private fun frontSituationFresh(): GameInFront.Situation =
        if (SystemClock.uptimeMillis() - frontSituationAt <= FRONT_FRESH_MS) frontSituation else GameInFront.Situation.UNCLEAR

    /** How often to check which app is in front right now (0 = not now). */
    private fun paceMs(): Long {
        val f = window
        return when {
            !agreed || !screenOn -> 0L
            buttonMustStay() -> FRONT_PACE_RUN_MS
            f != null && f.isVisible && buttonVisibility?.onlyInGame == true -> FRONT_PACE_STEADY_MS
            else -> 0L
        }
    }

    private fun schedulePace() {
        val ms = paceMs()
        if (ms > 0L && !main.hasCallbacks(foregroundPace)) main.postDelayed(foregroundPace, ms)
    }

    /** Review: check in its own thread which app is in front; [proceed] gets the result in the main thread. */
    private fun fetchForeground(proceed: (Glance) -> Unit) {
        try {
            foregroundThread.execute {
                val glance = runCatching { lookAround() }.getOrElse { Glance(GameInFront.Situation.UNCLEAR, null, false, false) }
                main.post { proceed(glance) }
            }
        } catch (e: Exception) {
            // The accessibility service is shutting down – then it does not matter.
        }
    }

    /**
     * What Android's window list says: which app is in front ([situation], [pkg] = the game's app, this app,
     * [GameInFront.FOREIGN_APP] or null – never another app's name), may a screenshot taken now be kept ([free]), and did an
     * app window appear just now that is not judged yet ([unknown]). Review round 3 (Nov 23): [list] = the windows
     * themselves (kind, position, size – null = Android gave none), to black out overlays and to skip taps under them.
     */
    private class Glance(
        val situation: GameInFront.Situation,
        val pkg: String?,
        val free: Boolean,
        val unknown: Boolean,
        val list: List<GameInFront.Window>? = null,
    )

    /**
     * Review before publishing (Nov 22): look at the windows (any thread). Review round 2 (Nov 23): only the window
     * list's own data – no window is asked which app it belongs to (see [WindowAssignment]).
     */
    private fun lookAround(): Glance {
        val list = windowList()
        if (list == null) {
            // No window list: nothing is known – no screenshot is kept, no gesture goes out (fail closed).
            rememberRelease(false)
            return Glance(GameInFront.Situation.UNCLEAR, null, free = false, unknown = false)
        }
        val free = GameInFront.imageFree(list, gamePackages, coveringPx)
        rememberRelease(free)
        return Glance(
            situation = GameInFront.situation(list, gamePackages, packageName),
            pkg = GameInFront.frontApp(list)?.pkg,
            free = free,
            unknown = list.any { it.kind == GameInFront.Kind.APP && it.pkg == null },
            list = list,
        )
    }

    /**
     * Review round 3 (Nov 23): "which app is in front?" right now, in the main thread – right before every gesture (the
     * window list is cheap; text input asks it in the main thread too). The result counts like the regular check (the
     * 3 s rule stays the outer limit); everything else (shield, stop when leaving the game) follows right afterwards as
     * usual. Failed → not known (fail closed).
     */
    private fun frontNow(): Glance {
        val glance = runCatching { lookAround() }.getOrElse { Glance(GameInFront.Situation.UNCLEAR, null, free = false, unknown = false) }
        frontSituation = glance.situation
        frontSituationAt = SystemClock.uptimeMillis()
        main.post { evaluateForeground(glance) }
        return glance
    }

    private fun rememberRelease(free: Boolean) {
        lastRelease = free
        lastReleaseAt = SystemClock.uptimeMillis()
    }

    /**
     * The windows on the screen as the core needs them (null = Android gave none). Review round 2 (Nov 23): only kind,
     * id, layer, size and active/focused from the list itself; which app an app window belongs to comes from
     * [mapping] (the game's events, this app's own screen) – never from the window.
     */
    private fun windowList(): List<GameInFront.Window>? {
        val allEntries = runCatching { windows }.getOrNull()
        if (allEntries.isNullOrEmpty()) return null
        val r = Rect()
        val raw = allEntries.map { w ->
            val kind = when (w.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> GameInFront.Kind.APP
                AccessibilityWindowInfo.TYPE_SYSTEM -> GameInFront.Kind.SYSTEM
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> GameInFront.Kind.KEYBOARD
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> GameInFront.Kind.OVERLAY
                else -> GameInFront.Kind.OTHER
            }
            r.setEmpty()
            runCatching { w.getBoundsInScreen(r) }
            GameInFront.Window(
                kind = kind,
                active = w.isActive,
                focus = w.isFocused,
                overlayLayer = w.layer,
                widthPx = r.width(),
                heightPx = r.height(),
                id = w.id,
                // Review round 3 (Nov 23): where the window lies (to black out overlays, to skip taps under them).
                leftEdge = r.left,
                topY = r.top,
            )
        }
        return mapping.classify(raw, BotState.appScreenOpen, packageName, SystemClock.uptimeMillis())
    }

    /**
     * Review before publishing (Nov 22): the volume keys are only looked at while a run is active – the key filter
     * (flagRequestFilterKeyEvents) is switched on at the start and off again afterwards.
     */
    private fun keyFilter(on: Boolean) {
        if (keyFilterOn == on) return
        val info = runCatching { serviceInfo }.getOrNull() ?: return
        info.flags = if (on) {
            info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        } else {
            info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        }
        if (runCatching { serviceInfo = info }.isSuccess) keyFilterOn = on
        if (!on) {
            volumeDownPressed = Long.MIN_VALUE / 2
            volumeUpPressed = Long.MIN_VALUE / 2
            volumeDownQueue.clear()
        }
    }

    /**
     * "✕ Hide" tapped on the panel. If the bot is running, it is stopped cleanly first (the button already asked
     * for two taps for that). Does not work while a hook holds the button ([Variant.buttonLock], with its text).
     */
    fun hideTheButton() {
        val sightView = buttonVisibility ?: return
        Variant.buttonLock()?.let { reason ->
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
            return
        }
        if (runActive()) {
            BotState.log("\"Hide\" tapped – stopping the bot first")
            stoppingByHand()
        }
        if (!sightView.hide(buttonMustStay())) {
            Toast.makeText(this, "While the bot is running, the IH button stays", Toast.LENGTH_LONG).show()
            return
        }
        BotState.log("IH button hidden – it comes back when Idle Heroes comes to the front or the app is opened")
        Toast.makeText(
            this,
            "IH button hidden. It comes back when you open Idle Heroes – or the app \"IH Auction Bot\".",
            Toast.LENGTH_LONG,
        ).show()
        checkButton()
    }

    /**
     * "Turn IH off completely" – the accessibility service turns itself off, the button is gone completely.
     * If the bot is running, it is stopped cleanly first (run ended, report is sent). Back on:
     * phone settings → Accessibility → IH Auction Bot.
     */
    fun switchOffCompletely() {
        val wasRunning = runActive()
        if (wasRunning) {
            BotState.log("\"Turn IH off completely\" – stopping the bot first")
            stoppingByHand()
        }
        BotState.log("IH turned off completely. To turn it back on: phone settings → Accessibility → IH Auction Bot")
        Toast.makeText(
            this,
            "IH is completely off. To turn it back on: phone settings → Accessibility → IH Auction Bot.",
            Toast.LENGTH_LONG,
        ).show()
        window?.detach()
        window = null
        // Wait briefly so that the stop is cleanly through (run saved, report on its way).
        main.postDelayed({
            runCatching { disableSelf() }.onFailure {
                // Failed (should never happen): show the button again, so that the player is not left without a button.
                BotState.log("Turning off failed: ${it.message}")
                if (window == null && instance === this) window = FloatingWindow(this).also { f -> f.showWindow() }
            }
        }, if (wasRunning) 1500L else 200L)
    }

    /** The app (settings) was opened: show the hidden button again. */
    fun appOpened() {
        buttonVisibility?.appOpened()
        main.post(foregroundTask)
        // Button off the screen? Bring it back when the app is opened.
        main.post { window?.screenChanged() }
    }

    /** Review round 2 (Nov 23): the app's screen was left ([BotState.appScreenOpen] is off) – look what is in front now. */
    fun appLeft() {
        main.post(foregroundTask)
    }

    /** Emergency button in the settings – IH button back to its starting position. */
    fun restoreButton() {
        main.post { window?.backToCorner() }
    }

    /** After rotating (portrait ↔ landscape) keep the IH button on the screen. */
    override fun onConfigurationChanged(newOne: android.content.res.Configuration) {
        super.onConfigurationChanged(newOne)
        main.post { window?.screenChanged() }
    }

    /** Setting "Show the IH button only in Idle Heroes" changed. */
    fun buttonSettingChanged(onlyInGame: Boolean) {
        buttonVisibility?.onlyInGame = onlyInGame
        main.post { checkButton() }
    }

    /** Forget the learned game (settings). */
    fun forgetGame() {
        buttonVisibility?.forget()
        GameStore.saveSettings(this, null)
        BotState.log("IH button: learned game forgotten – the button is visible everywhere until the bot runs again")
        main.post { checkButton() }
    }

    /** For the settings: which app has been learned as Idle Heroes (null = none yet). */
    val learnedGame: String? get() = buttonVisibility?.gamePackage

    // ---------------- Control from the floating button ----------------

    /**
     * The exact screenshot the recognition saw last (rotated, full resolution) – Nov 23: for a [Driver] that saves parts of
     * it (hook, see [startUp]). null = none yet.
     */
    val seenImage: Image? get() = reader.seen

    /** Nov 27: what the recognition made of [seenImage] (read only, for a build's hook after a step). null = nothing yet. */
    val lastSeen: Screen? get() = reader.mostRecent

    /**
     * Nov 23 (hook for a [Driver] that saves crops): was Idle Heroes alone in front at the last, fresh check? Like the
     * report screenshots – nothing is kept otherwise (fail closed).
     */
    val gameAloneInFront: Boolean get() = lastRelease && SystemClock.uptimeMillis() - lastReleaseAt <= FRONT_FRESH_MS

    /**
     * Starts the bot. Nov 23 (neutral hook): [driver] = another driver inside the same safety frame instead of the bidding
     * flow (see [Driver]; only the maintainer's private build passes one) – then no search rule is needed, and after "Lost
     * connection" the driver decides ([Driver.maxReconnects], 0 = stop; its lock sees the Confirm). Without one:
     * exactly as before.
     */
    fun startUp(driver: Driver? = null) {
        if (BotState.session == BotState.Run.RUNNING || BotState.session == BotState.Run.PAUSE) return
        // Review before publishing (Nov 22): nothing without the player's consent.
        if (!agreed) {
            BotState.log("Open the app and agree first – until then the bot does nothing")
            BotState.announce()
            return
        }
        val config = SettingsStore.load(this)
        if (driver == null && config.rules.none { it.active && it.valid }) {
            BotState.log("No search rule turned on – please create one in the settings")
            BotState.lastMessage = "No rule turned on – please create a rule in the settings"
            BotState.announce()
            return
        }
        // If a run was not ended with Stop (app crashed/restarted),
        // it continues with the same starting SG – otherwise a new run begins.
        val openStart = RunStore.openRunStartSg(this)
        if (openStart != null && config.sgBudget != null) BotState.log("Run continues – SG at the start was $openStart")
        // Scrolling: how far the list moves per swipe pixel on this phone – from the last runs.
        val swipeLearned = LearnStore.swipeRatio(this)
        swipeStart = swipeLearned
        if (swipeLearned != null) BotState.log("Swiping: learned ratio ${"%.2f".format(swipeLearned)} from earlier runs")
        // Review round 2 (Nov 23): Google's text recognition only with the setting on – otherwise it is not set up at all
        // (and closed if an earlier run used it); the core reads every number itself.
        if (config.mlKit) {
            reader.second = mlKit ?: MlKitReader(applicationContext).also { mlKit = it }
        } else {
            reader.second = null
            mlKit?.release()
            mlKit = null
        }
        val newOne = AuctionBot(
            // Nov 23: where the build does not offer buyout, the bot gets the rules without max buyout (only this copy).
            rules = BuyoutApproval.rulesForRun(config.rules, Variant.BUYOUT_APPROVED),
            stop = StopCondition(config.goalCopies.takeIf { it > 0 }, config.endAt, config.sgBudget),
            reader = reader,
            logger = BotState::log,
            hasSecondaryPassword = Secret.hasSecondaryPassword(this),
            startSg = openStart,
            swipeRatioStart = swipeLearned,
            // Overnight: after "Lost connection" tap Confirm and carry on – at most 5 times per run.
            // Nov 23: with another driver ([Driver]) as often as it allows (0 = stop; its lock sees the Confirm).
            maxReconnects = driver?.maxReconnects ?: 5,
            // Buyout (beta): only with the setting on and only for rules with a max buyout.
            // Nov 23: and only where the build offers it – the public app never buys out (not tested in the game yet),
            // whatever the saved or restored settings say. Never with another driver ([Driver]).
            buyoutOn = BuyoutApproval.effective(Variant.BUYOUT_APPROVED, config.buyout) && driver == null,
            driver = driver,
        )
        RunStore.started(this, openStart)
        rememberedStartSg = openStart
        BotState.sgBudget = config.sgBudget
        BotState.sgPlanned = null
        bot = newOne
        BotState.goal = config.goalCopies
        BotState.bought = 0
        BotState.buyoutBought = 0
        BotState.reconnects = 0
        BotState.ongoingBids = 0
        BotState.stopReason = null
        BotState.bidAgainFrom = null
        BotState.limit = newOne.bids.limit
        BotState.endText = config.endAt?.let { " · ends $it" } ?: ""
        BotState.hint = BotState.Hint.NORMAL
        BotState.searching = newOne.currentRule?.copyTier
        BotState.session = BotState.Run.RUNNING
        // Power saving: the screen is dimmed like with "very dark screen".
        powerSaving = config.powerSaving
        heatPause = false
        window?.screen(keepOn = config.screenKeepOn, dark = config.screenDark || config.powerSaving)
        diagnoseSaved = false
        gameChecked = false
        gameLastInFront = 0L
        waitsForGame = false
        stepRememberedAt = 0L
        unknownSince = null
        unknownImageSaved = false
        tooFastReported = false
        // Flight recorder (every screenshot of the last 3 minutes, see ReportSender) – apply the setting.
        // This also calls the hook Variant.runStarts.
        ReportSender.runStarts(this, config.flightRecorder)
        flightBlockedTaps = 0
        flightLimit = false
        flightUnknown = false
        stall.start(System.currentTimeMillis())
        // Close the open panel after the start, so that it does not cover anything.
        window?.collapse()
        BotState.log(if (driver != null) "Bot started: ${driver.name} (no bidding)" else "Bot started")
        // Overnight checks: only notes (the bot runs anyway). The battery limits apply right away.
        NightCheck.warnings(this).forEach { BotState.log("Note: $it") }
        // Review before publishing (Nov 22): started without an SG budget (e.g. from the IH button) – say so in the panel
        // too (the status line shows "⚠ no SG budget" for the whole run).
        if (config.sgBudget == null && driver == null) {
            BotState.lastMessage = "⚠ " + NightCheck.NO_BUDGET_TEXT
            BotState.announce()
        }
        main.post { batteryCheck(NightCheck.battery(this)) }
        // Pocket mode at the start (setting "When I touch the screen: pocket mode") – or requested before in the
        // IH panel. Field test 1.30: "Bot stops" only if set that way – the default is no shield.
        foreignInFrontSince = 0L
        ownAppInFront = false
        unclearSince = 0L
        abortedInRow = 0
        shieldBlocked = false
        runEndMs = 0L
        stepRan = SystemClock.uptimeMillis()
        stepPlanned = stepRan
        if (config.touch == Touch.POCKET) BotState.pocketModeWanted = true
        touchStops = config.touch == Touch.STOPPING
        shieldCheck()
        // Review round 2 (Nov 23): look what is in front right now, before the first step – the step only takes a
        // screenshot once a fresh check says the game is in front (until then it looks again every 250 ms).
        checkForeground()
        main.removeCallbacks(stepTask)
        main.post(stepTask)
        // Review: watchdog on (kicks off the steps if they ever stand still).
        lastStepAt = System.currentTimeMillis()
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WATCHDOG_MS)
        // Emergency stop with the volume keys from now on; check right away which app is in front.
        keyFilter(true)
        schedulePace()
        main.post(foregroundTask)
    }

    fun togglePause() {
        val b = bot ?: return
        when (BotState.session) {
            BotState.Run.RUNNING -> {
                b.paused = true
                BotState.session = BotState.Run.PAUSE
                BotState.log("Paused")
            }
            BotState.Run.PAUSE -> {
                b.paused = false
                BotState.session = BotState.Run.RUNNING
                BotState.log("Resumed")
                // Field test 1.8: the panel covered the left menu – close it when resuming.
                window?.collapse()
                // Review: if the next step is waiting (pause checks every second), go on right away.
                // If something is on its way right now (screenshot, gesture), it schedules by itself – then kick off nothing twice.
                if (main.hasCallbacks(stepTask)) schedule(0)
            }
            else -> Unit
        }
    }

    fun stoppingByHand() {
        val b = bot ?: return
        if (BotState.session != BotState.Run.RUNNING && BotState.session != BotState.Run.PAUSE) return
        b.stopByHand()
        finish(StopReason.BY_HAND)
    }

    fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Error report by hand (button in the IH panel). */
    fun sendReport() {
        ReportSender.send(this, "by hand (IH button)", automatic = false)
    }

    // ---------------- One step ----------------

    private fun schedule(ms: Long) {
        // Shield guard: when the next step is scheduled.
        stepPlanned = SystemClock.uptimeMillis() + ms
        main.removeCallbacks(stepTask)
        main.postDelayed(stepTask, ms)
    }

    private fun step() {
        val b = bot ?: return
        lastStepAt = System.currentTimeMillis()
        stepRan = SystemClock.uptimeMillis()
        // Review before publishing (Nov 22): for the screen lock after a crash – when the bot last made a step.
        if (runActive() && lastStepAt - stepRememberedAt >= STEP_REMEMBER_MS) {
            stepRememberedAt = lastStepAt
            RunStore.rememberStep(this, lastStepAt)
        }
        when (BotState.session) {
            BotState.Run.PAUSE -> {
                // Also check during the pause whether the stop time has been reached.
                process(b, synchronized(b) { b.step(Instant.now()) }, null)
                return
            }
            BotState.Run.RUNNING -> if (heatPause) {
                // Too hot: no screenshot, no tap – only check the stop conditions (like in the pause).
                b.paused = true
                process(b, synchronized(b) { b.step(Instant.now()) }, null)
                return
            }
            else -> return
        }
        // Keep the minimum interval between two screenshots (otherwise Android refuses: error 3).
        val remaining = minPhotoGapMs - (System.currentTimeMillis() - lastPhotoAt)
        if (remaining > 0) {
            schedule(remaining)
            return
        }
        // Review before publishing (Nov 22): while another app or this app is in front, the bot takes no screenshot at
        // all and taps nothing – it waits until Idle Heroes is back (checked every second; it stops after about 2 s
        // once the game had been in front in this run, see [gameInFrontGuard]).
        // Review round 2 (Nov 23, fail closed): a screenshot only if a recent check (at most 3 s old) says the game is in
        // front. Not known (no check yet, the check is late, a window just appeared): ask again right away and look again
        // in [UNCLEAR_WAIT_MS] – normally the answer is there long before, so the bot carries on as usual.
        val situation = frontSituationFresh()
        if (situation == GameInFront.Situation.UNCLEAR) {
            checkForeground()
            val current = SystemClock.uptimeMillis()
            if (unclearSince == 0L) unclearSince = current
            if (current - unclearSince >= UNCLEAR_REPORT_MS && !waitsForGame) {
                waitsForGame = true
                BotState.log("Not clear which app is in front – the bot waits (no screenshots, no taps)")
                BotState.hint = BotState.Hint.GAME_MISSING
                BotState.announce()
            }
            schedule(UNCLEAR_WAIT_MS)
            return
        }
        unclearSince = 0L
        if (situation != GameInFront.Situation.GAME) {
            if (!waitsForGame) {
                waitsForGame = true
                BotState.log(
                    when {
                        situation == GameInFront.Situation.OWN_APP ->
                            "This app is in front – the bot waits (no screenshots, no taps) until Idle Heroes is back"
                        // Review round 2 (Nov 23): the game's window is only known once it has sent an event (e.g. the
                        // service was turned on while the game was already open).
                        !mapping.gameKnown() ->
                            "Idle Heroes is not in front or not recognised yet – the bot waits (no screenshots, no taps). " +
                                "Open Idle Heroes; if it is already open, switch to another app and back once"
                        else ->
                            "Another app is in front – the bot waits (no screenshots, no taps) until Idle Heroes (Google Play) is in front"
                    },
                )
            }
            BotState.hint = BotState.Hint.GAME_MISSING
            BotState.announce()
            // Waiting on purpose – not "stuck" (no automatic report because of the wait).
            stall.inspect(System.currentTimeMillis(), reader.mostRecent?.place, waitsOnPurpose = true)
            schedule(1000)
            return
        }
        if (waitsForGame) {
            waitsForGame = false
            if (BotState.hint == BotState.Hint.GAME_MISSING) BotState.hint = BotState.Hint.NORMAL
        }
        // If the panel of the IH button is open, hide it briefly for the screenshot (it could cover something).
        // Field test 1.8 (the panel was still in the screenshot): wait longer until it is really gone.
        // Review before publishing (Nov 22): the same for the visible frame of the shield (a shorter wait).
        val hidden = window?.hideForPhoto() == true
        val frameGone = shield?.hideForPhoto() == true
        when {
            hidden -> main.postDelayed({ photo(b) }, 200)
            frameGone -> main.postDelayed({ photo(b) }, FRAME_GONE_MS)
            else -> photo(b)
        }
    }

    /** After a screenshot: the IH panel and the shield's frame are visible again. */
    private fun afterPhoto() {
        window?.showAfterPhoto()
        shield?.showAfterPhoto()
    }

    private fun photo(b: AuctionBot) {
        val photoStart = System.currentTimeMillis()
        lastPhotoAt = photoStart
        // Review before publishing (Nov 22): a screenshot is only kept if Idle Heroes was alone in front right before it
        // (last check) AND right after it (checked below).
        val freeBefore = lastRelease && SystemClock.uptimeMillis() - lastReleaseAt <= FRONT_FRESH_MS
        // Review: whichever comes first – Android's answer or the emergency time – schedules the next step; the other
        // is only cleaned up. So the bot never stands still, and two steps never run side by side.
        val done = AtomicBoolean(false)
        val emergency = Runnable {
            if (!done.compareAndSet(false, true)) return@Runnable
            afterPhoto()
            BotState.log("Screenshot: no answer from Android – trying again")
            if (bot === b) schedule(1500)
        }
        main.postDelayed(emergency, PHOTO_EMERGENCY_MS)
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                if (done.get()) {
                    runCatching { screenshot.hardwareBuffer.close() }
                    return
                }
                // Review before publishing (Nov 22): what is on the screen right after the screenshot – may it be kept, and
                // is Idle Heroes still in front? (Review round 2, Nov 23: only the window list, no window is asked anything.)
                val glance = runCatching { lookAround() }.getOrNull()
                val free = freeBefore && glance?.free == true
                main.post {
                    afterPhoto()
                    if (glance != null) evaluateForeground(glance)
                }
                var colorSpaceName = "?"
                val picture: Bitmap? = try {
                    colorSpaceName = screenshot.colorSpace.name
                    val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                    val copyTier = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    hw?.recycle()
                    // Convert to sRGB – the recognition is tuned to sRGB colours.
                    copyTier?.let { k -> toSrgb(k).also { if (it !== k) k.recycle() } }
                } catch (e: Exception) {
                    BotState.log("Converting the screenshot failed: ${e.message}")
                    null
                } finally {
                    screenshot.hardwareBuffer.close()
                }
                // Recognising and deciding in the background (analysing the screenshot takes a while),
                // tapping/swiping then in the main thread.
                var imageNum = -1L
                val result = if (bot === b && BotState.session == BotState.Run.RUNNING) {
                    try {
                        b.hasSecondaryPassword = Secret.hasSecondaryPassword(this@BotService)
                        synchronized(b) {
                            imageNum = reader.newImage(picture)
                            b.step(Instant.now())
                        }
                    } catch (e: Exception) {
                        BotState.log("Recognition error: ${e.message}")
                        null
                    }
                } else null
                lastPhotoDurationMs = System.currentTimeMillis() - photoStart
                // Review (privacy): only what the recognition saw in EXACTLY this screenshot counts. If the bot did not
                // read the screenshot at all (e.g. stop time reached), it is not saved either – otherwise it could be
                // saved with the permission of the screenshot before (e.g. a secondary password window).
                val screenNow = reader.mostRecent.takeIf { reader.refreshed(imageNum) }
                // Review round 3 (Nov 23): what is black in every saved copy – everything outside the game and every other
                // window over it (another app's chat head, bubble or caller-ID strip, the status bar). null = it cannot
                // be said (e.g. the screenshot does not fit the window list) → nothing of this screenshot is kept.
                val black = if (free && picture != null) {
                    glance?.list?.let { GameInFront.blackOut(it, gamePackages, picture.width, picture.height) }
                } else {
                    null
                }
                // Review before publishing (Nov 22): and only while Idle Heroes is alone in front (no other app, no
                // notification shade, no keyboard, never this app).
                val allowed = imagesAllowed(screenNow?.place) && free && black != null
                // The image the recognition saw: the same pixels unless it had to be rotated – then the rectangles do not
                // fit it, and it is only kept if there is nothing to black out.
                val seen = reader.seen?.takeIf { g ->
                    allowed && picture != null && (black.isNullOrEmpty() || (g.widthPx == picture.width && g.heightPx == picture.height))
                }
                // Remember for the error report – never with the secondary password window, never shortly after the input.
                // Flight recorder: EVERY analysed screenshot – without permission only the line, without the screenshot.
                if (bot === b && imageNum >= 0) {
                    // Field test 1.9: plus learning images of unreadable numbers from exactly the screenshot seen.
                    ReportSender.remember(
                        picture, screenNow, allowed, result?.let { describe(it) },
                        seen, b.expectedBid, result, black.orEmpty(),
                    )
                }
                diagnose(picture, colorSpaceName, screenNow, allowed, seen, black.orEmpty())
                main.post {
                    if (!done.compareAndSet(false, true)) return@post
                    main.removeCallbacks(emergency)
                    if (bot !== b) return@post
                    // Review ("bot stood still forever after Pause → Resume"): if the pause came while the screenshot was
                    // on its way, keep checking every second during the pause (otherwise nobody would schedule anything).
                    if (BotState.session == BotState.Run.PAUSE) {
                        schedule(1000)
                        return@post
                    }
                    if (BotState.session != BotState.Run.RUNNING) return@post
                    if (result == null) {
                        schedule(1500)
                        return@post
                    }
                    process(b, result, picture.takeIf { allowed }, black.orEmpty())
                }
            }

            override fun onFailure(errors: Int) {
                main.post {
                    if (!done.compareAndSet(false, true)) return@post
                    main.removeCallbacks(emergency)
                    afterPhoto()
                    if (bot !== b) return@post
                    if (errors == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                        // Too fast in a row – wait briefly and try again (only logged once).
                        if (!tooFastReported) BotState.log("Screenshots too fast in a row – waiting briefly")
                        tooFastReported = true
                        schedule(minPhotoGapMs)
                        return@post
                    }
                    BotState.log("Screenshot failed (error $errors)")
                    schedule(1500)
                }
            }
        }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, imageWorker, callback)
        } catch (e: Exception) {
            // Review: should never happen – then like an error from Android (continue in 1.5 s).
            BotState.log("Screenshot failed: ${e.message}")
            if (done.compareAndSet(false, true)) {
                main.removeCallbacks(emergency)
                afterPhoto()
                if (bot === b) schedule(1500)
            }
        }
    }

    /** What the bot did with this screenshot – short, for the error report. */
    private fun describe(e: Outcome): String = when (e) {
        is Outcome.Act -> "Act: ${e.botAction.reason} (next in ${e.nextStepMs} ms)"
        is Outcome.Wait -> "Wait: ${e.reason} (${e.ms} ms)"
        is Outcome.Unsure -> "Unsure: ${e.reason} (${e.ms} ms)"
        is Outcome.Done -> "Done: ${e.reason.text}"
        Outcome.Paused -> "Paused"
    }

    /**
     * What does the bot see? At the start ONE diagnostic image (exactly what the recognition sees),
     * about every 3 seconds a line in the log, and the last recognised screen for the IH button.
     * Never while the secondary password window is open. Review before publishing (Nov 22): saved only inside the app
     * ([ImageStore]), and only if the game was alone in front ([allowed]).
     */
    private fun diagnose(
        picture: Bitmap?,
        colorSpaceName: String,
        s: Screen?,
        allowed: Boolean,
        seen: io.github.hustlebot.ihauctionbot.core.image.Image?,
        black: List<io.github.hustlebot.ihauctionbot.core.image.Rectangle>,
    ) {
        // Review: [s] comes from exactly this screenshot (null = not read), [allowed] = the screenshot may be saved.
        // Review round 3 (Nov 23): [seen] = the image the recognition saw, only if it may be saved with [black]
        // blacked out (null = not).
        BotState.sees = (s ?: reader.mostRecent)?.place?.text
        val current = System.currentTimeMillis()
        if (s == null || picture == null) return
        if (current - lastDiagnosisRow >= 3000) {
            lastDiagnosisRow = current
            BotState.log(
                "Screenshot ${picture.width}×${picture.height}, colour space $colorSpaceName → sRGB" +
                    (if (reader.rotation != 0) ", rotated ${reader.rotation}°" else "") +
                    ", recognised: ${s.place.text}, rows: ${s.rows.size}" + (s.sg?.let { ", SG $it" } ?: "") +
                    // Where does the time go? Screenshot + recognition of this step.
                    ", ⏱ screenshot+recognition $lastPhotoDurationMs ms (recognition ${reader.lastRecognitionMs} ms)",
            )
        }
        if (!allowed) return
        if (!diagnoseSaved && seen != null) {
            diagnoseSaved = true
            ImageStore.saveUnsure(this, asBitmap(seen), "diagnostics at the start", buyoutAmount = true, prefix = "diagnose", black = black)
        }
        if (s.place == Place.UNKNOWN) {
            val since = unknownSince ?: current.also { unknownSince = it }
            if (current - since >= 10_000 && !unknownImageSaved && seen != null) {
                unknownImageSaved = true
                ImageStore.saveUnsure(this, asBitmap(seen), "nothing recognised for 10 seconds", buyoutAmount = true, black = black)
            }
            BotState.unknownLong = current - since >= 10_000
        } else {
            unknownSince = null
            unknownImageSaved = false
            BotState.unknownLong = false
        }
    }

    private fun asBitmap(b: io.github.hustlebot.ihauctionbot.core.image.Image): Bitmap =
        Bitmap.createBitmap(b.pixel, b.widthPx, b.heightPx, Bitmap.Config.ARGB_8888)

    private fun process(
        b: AuctionBot,
        result: Outcome,
        picture: Bitmap?,
        black: List<io.github.hustlebot.ihauctionbot.core.image.Rectangle> = emptyList(),
    ) {
        // Privacy: while the secondary password window is open, no screenshot may be taken or kept.
        if (reader.mostRecent?.place == Place.SECONDARY_PASSWORD) Variant.passwordProtection(3_000)
        BotState.bought = b.bids.boughtCopies
        BotState.buyoutBought = b.buyoutBought
        BotState.reconnects = b.reconnects
        BotState.ongoingBids = b.bids.records
        BotState.searching = b.currentRule?.copyTier
        BotState.sgPlanned = b.sgPlanned
        b.startSg?.let { s ->
            if (s != rememberedStartSg) {
                rememberedStartSg = s
                RunStore.rememberStartSg(this, s)
            }
        }
        // Say clearly in the floating button what the bot is waiting for right now.
        BotState.hint = when {
            heatPause && result !is Outcome.Done -> BotState.Hint.HEAT
            result is Outcome.Done && result.reason == StopReason.SECONDARY_PASSWORD_WRONG -> BotState.Hint.PASSWORD_WRONG
            result is Outcome.Done && result.reason == StopReason.CONNECTION_LOST -> BotState.Hint.CONNECTION
            b.passwordMissing -> BotState.Hint.PASSWORD_MISSING
            result is Outcome.Unsure && reader.mostRecent?.place == Place.UNKNOWN -> BotState.Hint.UNKNOWN
            b.sgUnreadable -> BotState.Hint.SG_UNREADABLE
            b.tooLittleSg -> BotState.Hint.SG_MISSING
            b.budgetPlanned -> BotState.Hint.BUDGET
            // "50 bids" only if the game reported it ("-7") – the own count is only approximate.
            // Tidy up My Biddings (after "-7" or at about 50 according to the own count).
            b.cleansUp -> BotState.Hint.CLEANUP
            b.bids.limitReported -> BotState.Hint.LIMIT
            else -> BotState.Hint.NORMAL
        }
        // Times in the device's time zone.
        BotState.bidAgainFrom = b.bids.bidAgainFrom?.let { DateTimeFormatter.ofPattern("HH:mm:ss").format(it.atZone(ZoneId.systemDefault())) }
        b.endTime?.let { BotState.endText = " · ends " + DateTimeFormatter.ofPattern("HH:mm").format(it.atZone(ZoneId.systemDefault())) }
        // Shield guard: if the end time passed 1 minute ago, the shield surely goes away.
        runEndMs = b.endTime?.toEpochMilli() ?: 0L

        // Is the bot stuck (45 s without action on the same screen, without a good reason)? → report.
        val nowMs = System.currentTimeMillis()
        if (result is Outcome.Act) stall.acted(nowMs)
        val deliberate = BotState.session == BotState.Run.PAUSE || BotState.hint in setOf(
            BotState.Hint.LIMIT, BotState.Hint.BUDGET, BotState.Hint.SG_MISSING, BotState.Hint.PASSWORD_MISSING,
            BotState.Hint.CLEANUP,
        )
        if (result !is Outcome.Done && stall.inspect(nowMs, reader.mostRecent?.place, deliberate)) {
            ReportSender.send(
                this,
                "Bot stuck for 45 s on: ${reader.mostRecent?.place?.text ?: "?"} – ${BotState.lastMessage}",
                automatic = true,
                // Review (mobile data): flight recorder only the last minute.
                flightShort = true,
            )
        }
        when (result) {
            // Review: the next step is only scheduled when the gesture is really over – and the core's waiting time
            // counts from the moment it started (in pocket mode a bit later than otherwise).
            is Outcome.Act -> carryOut(b, result.botAction) { startedAt -> schedule(afterGesture(startedAt, result.nextStepMs)) }
            is Outcome.Wait -> {
                BotState.lastMessage = result.reason
                // Power saving: while the bot only waits (5 s or more), it looks less often – no screenshots in between.
                schedule(if (powerSaving && result.ms >= POWER_SAVING_FROM_MS) maxOf(result.ms, POWER_SAVING_WAIT_MS) else result.ms)
            }
            is Outcome.Unsure -> {
                BotState.lastMessage = result.reason
                // Screenshots with the secondary password window are never saved.
                // Review: [picture] is only set if exactly this screenshot may be saved.
                // Buyout: an unknown window after "Buyout Price" – this screenshot must be kept (saved in the app right away,
                // report at the stop right after), so that the window can be learned.
                val buyoutWindow = result.reason.startsWith("Buyout:")
                if (picture != null && imagesAllowed(reader.mostRecent?.place)) {
                    ImageStore.saveUnsure(
                        this, picture, result.reason, buyoutAmount = buyoutWindow, prefix = if (buyoutWindow) "buyout" else "unsure",
                        // Review round 3 (Nov 23): outside the game and other apps' overlays black.
                        black = black,
                    )
                }
                schedule(result.ms)
            }
            is Outcome.Done -> finish(result.reason)
            Outcome.Paused -> schedule(if (heatPause) 5_000 else 1000)
        }
        // Hook after a step (cheap, never slows the bot down; here it does nothing).
        if (result !is Outcome.Done && bot === b) Variant.afterStep(this, b, reader.mostRecent?.place?.text)
        if (result !is Outcome.Done && bot === b) flightEvents(b)
        BotState.announce()
    }

    // Flight recorder: state at the last step – an event is when any of it changes.
    private var flightBlockedTaps = 0
    private var flightLimit = false
    private var flightUnknown = false

    /**
     * Flight recorder: special events → report with flight recorder (at most every 10 minutes, see
     * [ReportSender.flightEvent]): "tap blocked", 10 s unknown screen, the game reports 50 bids ("-7").
     * (Stops – also "unknown window after X" and pocket mode – send the report at the end of the run anyway.)
     */
    private fun flightEvents(b: AuctionBot) {
        val blocked = b.blockedTaps
        val limit = b.bids.limitReported
        val unknown = BotState.unknownLong
        val occurrence = when {
            blocked > flightBlockedTaps -> "tap blocked"
            limit && !flightLimit -> "the game reports 50 bids (-7)"
            unknown && !flightUnknown -> "10 s unknown screen"
            else -> null
        }
        flightBlockedTaps = blocked
        flightLimit = limit
        flightUnknown = unknown
        occurrence?.let { ReportSender.flightEvent(this, it) }
    }

    /**
     * Review: how long until the next step? The core counts [ms] from the moment the gesture starts.
     * [startedAt] = 0: there was no gesture (or it failed) – then [ms] from now.
     */
    private fun afterGesture(startedAt: Long, ms: Long): Long =
        if (startedAt <= 0L) ms else (startedAt + ms - System.currentTimeMillis()).coerceAtLeast(0L)

    /**
     * Carries out an action and then calls [proceed] – review: only when it is really over (for text inputs,
     * when the text is in). [proceed] gets when the gesture started (0 = count from now).
     */
    private fun carryOut(b: AuctionBot, botAction: Action, proceed: (startedAt: Long) -> Unit) {
        when (botAction) {
            // Field test 1.9: the duration comes from the core (a bit longer in the sort window).
            is Action.Tap -> performTap(b, botAction.point, botAction.durationMs, botAction.reason, proceed)
            is Action.Swipe -> {
                if (botAction.holdMs > 0) {
                    swipeAndHold(b, botAction, proceed)
                } else {
                    swipe(b, botAction.from, botAction.toPoint, botAction.durationMs, botAction.reason, proceed)
                }
            }
            // Tap the price field and write the number into it.
            // Review: the field is only searched once the tap on the field is finished.
            is Action.EnterText -> performTap(b, botAction.fieldRect, 60L, botAction.reason) { startedAt ->
                if (startedAt <= 0L) {
                    // The field was not tapped (stop, pause, failed) – then write nothing either.
                    if (bot === b) b.inputResult(false)
                    proceed(0L)
                    return@performTap
                }
                textInput.writeOut(botAction.text, verify = true, stillAllowed = { mayGesture(b) }, tapped = botAction.fieldRect) { ok ->
                    BotState.log("${botAction.reason}: " + if (ok) "entered" else "failed")
                    if (bot === b) b.inputResult(ok)
                    proceed(0L)
                }
            }
            // Speed: several actions without a screenshot in between (filter: rank + both price fields).
            is Action.Series -> executeSequence(b, botAction, 0, true) { proceed(0L) }
            // Secondary password – only comes from private storage, never appears in the log.
            is Action.EnterPassword -> {
                val pw = Secret.secondaryPassword(this)
                if (pw == null) {
                    b.inputResult(false)
                    proceed(0L)
                    return
                }
                noImagesUntil = System.currentTimeMillis() + ReportPrivacy.AFTER_PASSWORD_MS
                // Privacy: no screenshot briefly before typing, so the digits are never in a screenshot.
                Variant.passwordProtection(5_000)
                performTap(b, botAction.fieldRect, 60L, botAction.reason) { startedAt ->
                    if (startedAt <= 0L) {
                        if (bot === b) b.inputResult(false)
                        proceed(0L)
                        return@performTap
                    }
                    // Review: the blocking times from now on (in pocket mode the tap came a bit later).
                    noImagesUntil = System.currentTimeMillis() + ReportPrivacy.AFTER_PASSWORD_MS
                    Variant.passwordProtection(5_000)
                    textInput.writeOut(pw, verify = false, password = true, stillAllowed = { mayGesture(b) }, tapped = botAction.fieldRect) { ok ->
                        BotState.log("Secondary password " + if (ok) "entered" else "could not be entered")
                        if (bot === b) b.inputResult(ok)
                        proceed(0L)
                    }
                }
            }
        }
    }

    /**
     * An [Action.Series] one after another: tap, then a pause of [Action.Series.gapMs]; input = tap the field,
     * write the text, then pause. At the end tell the bot whether ALL inputs worked, and continue.
     * If the bot is stopped or paused on the way, the sequence is cancelled.
     * Review: the pause counts from the end of each gesture.
     */
    private fun executeSequence(b: AuctionBot, sequence: Action.Series, i: Int, allOk: Boolean, proceed: () -> Unit) {
        if (bot !== b) return
        if (BotState.session != BotState.Run.RUNNING) {
            // Pause/stop in the middle of the sequence: skip the rest, the next step checks the screenshot again.
            if (sequence.hasInputs) b.inputResult(false)
            proceed()
            return
        }
        if (i >= sequence.steps.size) {
            if (sequence.hasInputs) b.inputResult(allOk)
            proceed()
            return
        }
        when (val s = sequence.steps[i]) {
            is Action.Tap -> performTap(b, s.point, s.durationMs, s.reason) { _ ->
                main.postDelayed({ executeSequence(b, sequence, i + 1, allOk, proceed) }, sequence.gapMs)
            }
            is Action.EnterText -> performTap(b, s.fieldRect, 60L, s.reason) { startedAt ->
                if (startedAt <= 0L) {
                    main.postDelayed({ executeSequence(b, sequence, i + 1, false, proceed) }, sequence.gapMs)
                    return@performTap
                }
                textInput.writeOut(s.text, verify = true, stillAllowed = { mayGesture(b) }, tapped = s.fieldRect) { ok ->
                    BotState.log("${s.reason}: " + if (ok) "entered" else "failed")
                    main.postDelayed({ executeSequence(b, sequence, i + 1, allOk && ok, proceed) }, sequence.gapMs)
                }
            }
            // Other actions do not belong in a sequence (the core does not allow them at all).
            else -> executeSequence(b, sequence, i + 1, false, proceed)
        }
    }

    /** Area of a gesture in screen pixels (for the hole in the shield and the IH button). */
    private fun area(a: Spot, c: Spot): Rect =
        Rect(minOf(a.x, c.x), minOf(a.y, c.y), maxOf(a.x, c.x) + 1, maxOf(a.y, c.y) + 1)

    /**
     * Android's callback for a gesture: completed or cancelled – both mean "over". [finished] gets whether it was
     * cancelled (review: a real touch cancels a gesture of the bot).
     */
    private fun callback(finished: (aborted: Boolean) -> Unit) = object : GestureResultCallback() {
        override fun onCompleted(d: GestureDescription?) = finished(false)
        override fun onCancelled(d: GestureDescription?) = finished(true)
    }

    /** A tap at [p] (finger down for [duration] ms). [after] as in [performGesture]. */
    private fun performTap(b: AuctionBot, p: Spot, duration: Long, reason: String, after: (startedAt: Long) -> Unit) {
        val x = p.x.toFloat()
        val y = p.y.toFloat()
        performGesture(b, area(p, p), listOf(x to y), duration, reason, { finished ->
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, duration))
                .build()
            dispatchGesture(g, callback(finished), null)
        }, after)
    }

    /** A swipe from [from] to [toPoint] in [duration] ms. */
    private fun swipe(b: AuctionBot, from: Spot, toPoint: Spot, duration: Long, reason: String, after: (startedAt: Long) -> Unit) {
        val fromX = from.x.toFloat()
        val fromY = from.y.toFloat()
        performGesture(b, area(from, toPoint), listOf(fromX to fromY), duration, reason, { finished ->
            val path = Path().apply {
                moveTo(fromX, fromY)
                lineTo(toPoint.x.toFloat(), toPoint.y.toFloat())
            }
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
            dispatchGesture(g, callback(finished), null)
        }, after)
    }

    /**
     * Scrolling ("always exactly 5 new copies"): drag slowly and at the end hold the finger still for
     * [Action.Swipe.holdMs] before it is released – then the list has no momentum and stops exactly.
     * Android: first stroke with "will continue", then a still stroke at the same position.
     * Holding still belongs to the same gesture and is still sent after a stop – the finger has to come up.
     */
    private fun swipeAndHold(b: AuctionBot, a: Action.Swipe, after: (startedAt: Long) -> Unit) {
        val fromX = a.from.x.toFloat()
        val fromY = a.from.y.toFloat()
        val toX = a.toPoint.x.toFloat()
        val toY = a.toPoint.y.toFloat()
        performGesture(b, area(a.from, a.toPoint), listOf(fromX to fromY), a.durationMs + a.holdMs, a.reason, { finished ->
            val stroke = GestureDescription.StrokeDescription(
                Path().apply {
                    moveTo(fromX, fromY)
                    lineTo(toX, toY)
                },
                0,
                a.durationMs,
                true,
            )
            dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) {
                        try {
                            val hold = stroke.continueStroke(Path().apply { moveTo(toX, toY) }, 0, a.holdMs, false)
                            val ok2 = dispatchGesture(GestureDescription.Builder().addStroke(hold).build(), callback(finished), null)
                            if (!ok2) {
                                BotState.log("Holding still after the swipe failed: ${a.reason}")
                                finished(false)
                            }
                        } catch (e: Exception) {
                            BotState.log("Holding still after the swipe failed: ${e.message}")
                            finished(false)
                        }
                    }

                    override fun onCancelled(g: GestureDescription?) = finished(true)
                },
                null,
            )
        }, after)
    }

    /**
     * May the bot send a gesture (or type text) right now? (Never after a stop or during the pause.) Review before
     * publishing (Nov 22): also never while another app or this app is in front – the tap or the text would land there.
     * Review round 2 (Nov 23, fail closed): ONLY while a recent check (at most [FRONT_FRESH_MS] old) says the game is in
     * front – not when it is unclear. (The check runs every second during a run and after every screenshot; review round
     * 3: and right before every gesture, see [frontNow].)
     */
    private fun mayGesture(b: AuctionBot): Boolean =
        bot === b && BotState.session == BotState.Run.RUNNING && gameSurelyInFront()

    private fun gameSurelyInFront(): Boolean = foreignInFrontSince == 0L && frontSituationFresh() == GameInFront.Situation.GAME

    /** Review round 2 (Nov 23): a gesture of the running bot was skipped only because the game was not confirmed in front – say so. */
    private fun gestureNotInFront(b: AuctionBot, reason: String) {
        if (bot === b && BotState.session == BotState.Run.RUNNING && !gameSurelyInFront()) {
            BotState.log("Gesture skipped – Idle Heroes is not confirmed in front right now ($reason)")
        }
    }

    // ---------------- Review: gestures and real touches ----------------

    /** How many gestures of the bot are on their way right now (from scheduling until "over"). While some are on their way, no new shield comes. */
    private var gesturesInFlight = 0

    /** Since when a finger is on the IH window (SystemClock.uptimeMillis, 0 = none). */
    @Volatile private var buttonTouchedSince = 0L

    /** Field test 1.30: did the current gesture get stuck on the shield (so it did not arrive in the game)? */
    private var gestureStayedStalled = false

    /** Gestures in a row that Android cancelled (a real touch came in between). */
    private var abortedInRow = 0

    /**
     * From the IH window: finger down (true) or released (false). Android cancels a real touch as soon as the bot
     * sends a gesture – that is why the bot waits while a finger is on the IH button or the panel (holding IH for 2 s,
     * tapping "Stop" …).
     */
    fun buttonTouched(on: Boolean) {
        buttonTouchedSince = if (on) SystemClock.uptimeMillis() else 0L
    }

    private fun buttonHeld(): Boolean {
        val since = buttonTouchedSince
        return since != 0L && SystemClock.uptimeMillis() - since < BUTTON_HELD_MAX_MS
    }

    /** A gesture is over: cancelled (real touch in between) or completed. In pocket mode: too often → stop. */
    private fun gestureOver(aborted: Boolean, reason: String) {
        if (!aborted) {
            abortedInRow = 0
            return
        }
        abortedInRow++
        BotState.log("Gesture cancelled – a touch came in between (#$abortedInRow in a row): $reason")
        if (abortedInRow >= MAX_ABORTED && pocketBlocked() && runActive()) {
            BotState.log("🎒 Pocket mode: $MAX_ABORTED gestures cancelled in a row – stopping the bot")
            bot?.stopByHand()
            finish(StopReason.POCKET_MODE_TIPS)
        }
    }

    /**
     * Review: EVERY gesture of the bot goes through here.
     *  - If a finger is on the IH window, it waits (every [BUTTON_WAIT_MS]) – otherwise Android would cancel the touch.
     *  - If the path ([area]) lies on the IH button, the button lets all taps through for the gesture.
     *  - Shield: it opens (if possible only a strip around the path) and closes again afterwards.
     *  - Right before sending it is checked again whether the bot is still running – after a stop no gesture goes out.
     *  - [sendIntent] sends the gesture to Android (true = accepted) and calls "done(aborted)" when Android reports.
     *  - [after] comes EXACTLY ONCE when everything is over (also on errors, at the latest after the emergency time),
     *    with the time the gesture started (0 = not at all).
     */
    private fun performGesture(
        b: AuctionBot,
        area: Rect,
        startPoints: List<Pair<Float, Float>>,
        durationMs: Long,
        reason: String,
        sendIntent: (finished: (aborted: Boolean) -> Unit) -> Boolean,
        after: (startedAt: Long) -> Unit,
    ) {
        var over = false
        var startedAt = 0L
        var buttonPermeable = false
        var emergency: Runnable? = null
        gesturesInFlight++
        fun end() {
            if (over) return
            over = true
            gesturesInFlight = (gesturesInFlight - 1).coerceAtLeast(0)
            emergency?.let { main.removeCallbacks(it) }
            if (buttonPermeable) window?.showAfterGesture()
            after(startedAt)
            // Was a shield waiting for no gesture to be on its way any more? (see [shieldCheck])
            if (gesturesInFlight == 0 && shield == null) shieldCheck()
        }
        emergency = Runnable {
            BotState.log("No answer from Android for the gesture – carrying on anyway ($reason)")
            end()
        }.also { main.postDelayed(it, ShieldPassthrough.MAX_LEAD_MS + BUTTON_LEAD_MS + durationMs + ShieldPassthrough.EMERGENCY_MS) }
        lateinit var go: (openDone: () -> Unit) -> Unit
        go = go@{ openDone ->
            if (over || !mayGesture(b)) {
                if (!over) gestureNotInFront(b, reason)
                openDone()
                end()
                return@go
            }
            // The finger only came onto the IH window during the lead time: do NOT send the gesture, close the shield
            // again right away and skip the gesture (final check: before, the open strip stayed open for up to 2.4 s).
            // The core sees in the next screenshot that nothing happened, and plans again.
            if (buttonHeld()) {
                BotState.log("Finger on the IH button – gesture skipped ($reason)")
                openDone()
                end()
                return@go
            }
            // Review round 3 (Nov 23): look at the window list once more right before the gesture (not only once a
            // second): is the game still in front, and is no other window on top where the finger goes down (another
            // app's chat head, bubble or caller-ID strip, a notification, the keyboard)? Otherwise skip it – the core
            // sees in the next screenshot that nothing happened. Which app such a window belongs to is never asked.
            val glance = frontNow()
            if (!mayGesture(b)) {
                gestureNotInFront(b, reason)
                openDone()
                end()
                return@go
            }
            val list = glance.list
            if (list == null || startPoints.any { (x, y) -> !GameInFront.pointFree(list, gamePackages, x.toInt(), y.toInt()) }) {
                BotState.log("Tap skipped – another window is on top ($reason)")
                openDone()
                end()
                return@go
            }
            startedAt = System.currentTimeMillis()
            gestureStayedStalled = false
            val accepted = try {
                sendIntent { aborted ->
                    openDone()
                    gestureOver(aborted, reason)
                    // Field test 1.30 (the tap on the max price field got stuck on the shield, the text ended up in the
                    // min price field): if the gesture did not arrive in the game (cancelled or stuck on the shield),
                    // it counts as "did not happen" – then, for example, no text is written either.
                    if (aborted || gestureStayedStalled) startedAt = 0L
                    end()
                }
            } catch (e: Exception) {
                BotState.log("Gesture failed: ${e.message} ($reason)")
                false
            }
            if (!accepted) {
                BotState.log("Tap failed: $reason")
                startedAt = 0L
                openDone()
                end()
            }
        }
        fun begin() {
            if (over) return
            if (!mayGesture(b)) {
                gestureNotInFront(b, reason)
                end()
                return
            }
            // If a finger is on the IH window: wait first, then open the shield/IH button.
            if (buttonHeld()) {
                main.postDelayed({ begin() }, BUTTON_WAIT_MS)
                return
            }
            buttonPermeable = window?.hideForGesture(area) == true
            val s = shield
            when {
                s != null -> s.letThrough(area, startPoints, durationMs, reader.mostRecent?.imageWidth ?: 0, go)
                // Without a shield: if the IH button has just switched to "pass-through", wait briefly until Android has it.
                buttonPermeable -> main.postDelayed({ go {} }, BUTTON_LEAD_MS)
                else -> go {}
            }
        }
        begin()
    }

    /**
     * End the run. Review: [forceLocks] = lock the screen even if [reason] does not say so
     * (e.g. pocket mode: Idle Heroes no longer in front); [text] = what shows in the IH panel and in the log.
     */
    private fun finish(reason: StopReason, forceLocks: Boolean = false, text: String = reason.text) {
        main.removeCallbacks(stepTask)
        main.removeCallbacks(watchdog)
        main.removeCallbacks(foregroundGuard)
        foreignInFrontSince = 0L
        if (BotState.session == BotState.Run.STOPPED) return
        BotState.session = BotState.Run.STOPPED
        heatPause = false
        waitsForGame = false
        // Review before publishing (Nov 22): the volume keys are no longer looked at.
        keyFilter(false)
        // Review: no more gestures from now on. Whatever is still waiting to pass the shield is dropped, and the shield is
        // closed again right away. (Gestures without a shield check right before sending whether the bot is still running.)
        shield?.cancelGestures()
        val locks = reason.locks || forceLocks
        RunStore.ended(this)
        // Scrolling: if the run learned how far the list moves, remember it for the next run.
        runCatching {
            val w = bot?.swipeRatio
            val old = swipeStart
            if (w != null && (if (old == null) w != 1.0 else kotlin.math.abs(w - old) > 1e-6)) {
                LearnStore.rememberSwipeRatio(this, w)
                BotState.log("Swiping: ratio ${"%.2f".format(w)} remembered for the next run")
            }
        }
        if (reason == StopReason.SECONDARY_PASSWORD_WRONG) BotState.hint = BotState.Hint.PASSWORD_WRONG
        if (reason == StopReason.CONNECTION_LOST) BotState.hint = BotState.Hint.CONNECTION
        BotState.lastMessage = text
        BotState.stopReason = text
        // Field test 1.20 ("could not get back into the phone"): after EVERY stop the shield is gone right away and
        // pocket mode is off – it never stays beyond a stop.
        BotState.pocketModeWanted = false
        shieldGone()
        Variant.runEnd()
        BotState.log("Stopped: $text. Bought: ${BotState.bought} copies")
        window?.screen(keepOn = false, dark = false)
        BotState.announce()
        // After every run automatically an error report (log + latest screenshots).
        // Flight recorder: this report always comes – if one is running right now, afterwards.
        // Review before publishing (Nov 22): afterwards the flight recorder's screenshots in the cache are deleted.
        ReportSender.send(this, "Run ended: $text", automatic = true, always = true, flightClearAfter = true)
        if (locks) {
            // Wait briefly so that the message can still be seen – then screen off (not shut down).
            main.postDelayed({
                // Review: if a new run was started in the meantime (so the player is there), do not lock.
                if (runActive()) {
                    BotState.log("Screen stays on – a new run is already active")
                } else {
                    val ok = performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                    BotState.log(if (ok) "Screen turned off" else "Turning the screen off failed")
                }
            }, 3000)
        }
    }
}
