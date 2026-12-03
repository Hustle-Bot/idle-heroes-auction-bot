package io.github.hustlebot.ihauctionbot.app

import android.content.Context
import io.github.hustlebot.ihauctionbot.core.BuyoutApproval
import io.github.hustlebot.ihauctionbot.core.SearchRule
import io.github.hustlebot.ihauctionbot.core.SWIPE_RATIO_MAX
import io.github.hustlebot.ihauctionbot.core.SWIPE_RATIO_MIN
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalTime

/** Everything the player sets in the app. */
data class BotSettings(
    // C- hardly exists any more for 18 SG, so the default was 20–24 SG per copy,
    // and only auctions in their last 5 minutes (the more expensive ones end after 10 s to 4 min).
    // Default on a fresh install: first B- 10–60, then C- 10–20 (= filter values).
    // (Saved rules stay as they are – this only applies when no rules are saved.)
    val rules: List<SearchRule> = DEFAULT_RULES,
    /** How many copies to buy. 0 = no limit. */
    val goalCopies: Int = 0,
    /** Time of day to stop. null = no time. */
    val endAt: LocalTime? = null,
    /**
     * Spend at most this many SG (counted from the SG balance at the start). null = no limit.
     * Review before publishing (Nov 22): a fresh install starts with [DEFAULT_SG_BUDGET] (saved settings stay as they are).
     */
    val sgBudget: Int? = DEFAULT_SG_BUDGET,
    /** Keep the screen on while the bot is running (otherwise it cannot see the game). */
    val screenKeepOn: Boolean = true,
    /** Make the screen very dark while the bot is running (saves battery). */
    val screenDark: Boolean = false,
    /**
     * Power saving (default on): the screen is dimmed while the bot runs (like [screenDark]), and while the bot
     * only waits (waits of 5 s or more) it looks less often.
     */
    val powerSaving: Boolean = true,
    /**
     * Buyout (beta, default off): buy a copy outright when its "Buyout Price" is at most the rule's
     * [SearchRule.buyoutMax]. Off = the bot only bids (exactly as before).
     */
    val buyout: Boolean = false,
    /**
     * The IH button used to float over every app. On = only show it over Idle Heroes (and this app);
     * while the bot is running it is always visible anyway.
     */
    val buttonOnlyInGame: Boolean = true,
    /**
     * "When I touch the screen during a run". Field test 1.30 (Nov 12: the shield swallowed the bot's taps):
     * the default is now [Touch.NOTHING] – no shield. "Bot stops" and "Pocket mode" are still being tested.
     */
    val touch: Touch = Touch.NOTHING,
    /**
     * Flight recorder – every analysed screenshot of the last 3 minutes stays on the phone and goes into the
     * report (at the end of the run, when the bot is stuck and on special events). Default: off. Only works while
     * reports are on ([Variant.reportsOn]).
     */
    val flightRecorder: Boolean = false,
    /**
     * Review round 2 (Nov 23): Google's text recognition (ML Kit through Google Play services) as a second reader for
     * numbers the bot cannot read itself. Off = it is never set up, the bot reads every number itself (bidding does not
     * need it). Default: [Variant.MLKIT_DEFAULT]. Takes effect at the next start of the bot.
     */
    val mlKit: Boolean = Variant.MLKIT_DEFAULT,
)

/** What a touch during the run does (saved under its name). */
enum class Touch {
    /** No shield – touches reach the game as usual (default). */
    NOTHING,

    /** Shield: the first touch is swallowed and stops the bot (still being tested). */
    STOPPING,

    /** Pocket mode: all touches are swallowed (still being tested). */
    POCKET,
}

/** SG budget on a fresh install – so that a new player does not spend all Starry Gems by accident. */
const val DEFAULT_SG_BUDGET = 500

/** Suggestion for every new rule. */
val DEFAULT_RULE = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)

/**
 * Rules on a fresh install: the numbers are exactly the values for the game's filter.
 * A B- gives 300 CSG when retired, a C- 100 – so B- for 60 SG is as cheap as C- for 20 SG
 * and needs three times fewer bids (limit of 50).
 */
val DEFAULT_RULES: List<SearchRule> = listOf(
    SearchRule("B-", 10, 60, maxTimeLeftMin = 5),
    DEFAULT_RULE,
)

/**
 * Earlier default rules that were never changed by hand (they were only saved along when the settings were opened).
 * They are switched to the new defaults – rules the player made themselves stay.
 */
private val OLD_DEFAULTS: List<List<SearchRule>> = listOf(
    listOf(SearchRule("B-", 55, 66, maxTimeLeftMin = 5), SearchRule("C-", 20, 24, maxTimeLeftMin = 5)),
    listOf(SearchRule("C-", 20, 24, maxTimeLeftMin = 5)),
)

/** A rule as text, e.g. "C- · filter 10–20 · bid at most 21 SG · only last 5 min · buyout up to 15 SG" */
fun ruleText(r: SearchRule): String =
    "${r.copyTier} · filter ${r.minPrice}–${r.maxPrice} · bid at most ${r.highestBid} SG · " +
        (r.maxTimeLeftMin?.let { "only last $it min" } ?: "any time left") +
        // Nov 23: the max buyout only where the build offers buyout.
        BuyoutApproval.ruleText(r.buyoutMax, Variant.BUYOUT_APPROVED, r.buyoutAboveBid)

/** Saves the settings on the phone. */
object SettingsStore {
    private const val FILE = "settings"

    fun load(ctx: Context): BotSettings {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val defaults = BotSettings()
        val readValue = try {
            val json = p.getString("rules", null)
            if (json == null) {
                defaults.rules
            } else {
                val list = JSONArray(json)
                (0 until list.length()).map { i ->
                    val o = list.getJSONObject(i)
                    SearchRule(
                        o.getString("copy"), o.getInt("min"), o.getInt("max"), o.optBoolean("active", true),
                        maxTimeLeftMin = if (o.has("timeLeftMin")) o.getInt("timeLeftMin") else null,
                        buyoutMax = if (o.has("buyoutMax")) o.getInt("buyoutMax").takeIf { it > 0 } else null,
                        buyoutAboveBid = if (o.has("buyoutAboveBid")) o.getInt("buyoutAboveBid").takeIf { it >= 0 } else null,
                    )
                }
            }
        } catch (e: Exception) {
            defaults.rules
        }
        val rules = if (readValue in OLD_DEFAULTS) defaults.rules else readValue
        val end = p.getString("endAt", "")
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        return BotSettings(
            rules = rules,
            goalCopies = p.getInt("goalCopies", 0),
            endAt = end,
            // Missing (fresh install) → the default budget; a saved 0 (= "no limit") stays.
            sgBudget = if (p.contains("sgBudget")) p.getInt("sgBudget", 0).takeIf { it > 0 } else defaults.sgBudget,
            screenKeepOn = p.getBoolean("keepOn", true),
            screenDark = p.getBoolean("dark", false),
            powerSaving = p.getBoolean("powerSave", true),
            // Missing in older installs → off.
            buyout = p.getBoolean("buyout", false),
            buttonOnlyInGame = p.getBoolean("buttonOnlyInGame", true),
            // Field test 1.30 (Nov 12): new key – if it is missing (all earlier installs), "Nothing – no shield"
            // applies once; the old value "pocketModeAuto" no longer counts.
            touch = p.getString("touch", null)
                ?.let { n -> Touch.entries.firstOrNull { it.name == n } } ?: Touch.NOTHING,
            flightRecorder = p.getBoolean("flightRecorder", false),
            // Missing (all earlier installs) → the default of this app.
            mlKit = p.getBoolean("mlKit", Variant.MLKIT_DEFAULT),
        )
    }

    fun saveSettings(ctx: Context, e: BotSettings) {
        val list = JSONArray()
        e.rules.forEach {
            list.put(
                JSONObject()
                    .put("copy", it.copyTier)
                    .put("min", it.minPrice)
                    .put("max", it.maxPrice)
                    .put("active", it.active)
                    .apply { it.maxTimeLeftMin?.let { m -> put("timeLeftMin", m) } }
                    .apply { it.buyoutMax?.let { m -> put("buyoutMax", m) } }
                    .apply { it.buyoutAboveBid?.let { m -> put("buyoutAboveBid", m) } },
            )
        }
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("rules", list.toString())
            .putInt("goalCopies", e.goalCopies)
            .putString("endAt", e.endAt?.toString() ?: "")
            .putInt("sgBudget", e.sgBudget ?: 0)
            .putBoolean("keepOn", e.screenKeepOn)
            .putBoolean("dark", e.screenDark)
            .putBoolean("powerSave", e.powerSaving)
            .putBoolean("buyout", e.buyout)
            .putBoolean("buttonOnlyInGame", e.buttonOnlyInGame)
            .putString("touch", e.touch.name)
            .putBoolean("flightRecorder", e.flightRecorder)
            .putBoolean("mlKit", e.mlKit)
            .apply()
    }
}

/**
 * Review before publishing (Nov 22): the player's consent to what the accessibility service does (prominent
 * disclosure, see SettingsActivity). Until it is stored, the service stays idle: no screenshots, no taps, no IH
 * button. [VERSION] goes up if the text changes a lot; then the player is asked again.
 *
 * Review round 2 (Nov 23): kept in its own file [FILE] that is NOT in the backup (res/xml/backup_rules*.xml) – a consent
 * restored on another phone must not count there. Older versions kept it in the settings file (part of the backup); it
 * is moved once ([migrate]).
 */
object Consent {
    private const val FILE = "consent"
    private const val KEY = "consentVersion"
    private const val FIRST_START = "firstStartHint"

    /** Old place (settings file, in the backup) – only read once to move the consent. */
    private const val OLD_FILE = "settings"
    private const val MOVED = "moved"

    const val VERSION = 1

    fun given(ctx: Context): Boolean {
        migrate(ctx)
        return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(KEY, 0) >= VERSION
    }

    fun give(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt(KEY, VERSION).putBoolean(MOVED, true).apply()
    }

    /**
     * Once: a consent an older version stored in the settings file moves here – but only if the app was already used on
     * THIS phone (its log file exists; files are not in the backup). A consent that only came back with a backup of the
     * settings does not count. The old value is removed from the settings file either way.
     */
    @Synchronized
    private fun migrate(ctx: Context) {
        val newOne = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (newOne.getBoolean(MOVED, false)) return
        val old = ctx.getSharedPreferences(OLD_FILE, Context.MODE_PRIVATE)
        val version = old.getInt(KEY, 0)
        val folder = ctx.applicationContext.filesDir
        val usedHere = File(folder, "log.txt").exists() || File(folder, "log.old.txt").exists()
        val e = newOne.edit().putBoolean(MOVED, true)
        if (version > 0 && usedHere && newOne.getInt(KEY, 0) < version) e.putInt(KEY, version)
        e.commit()
        if (old.contains(KEY) || old.contains(FIRST_START)) old.edit().remove(KEY).remove(FIRST_START).apply()
    }

    /** Was the note already shown once on the first start of the app (whatever the answer was)? */
    fun firstStartShown(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(FIRST_START, false)

    fun rememberFirstStart(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(FIRST_START, true).apply()
    }
}

/**
 * Which app is Idle Heroes (package name) – the accessibility service learns it by itself during the first run.
 * Review before publishing (Nov 22): only an app on the allow-list of the accessibility config is ever learned.
 * Own file, so that saving the settings never overwrites it.
 */
object GameStore {
    private const val FILE = "button"
    private const val KEY = "gamePackage"

    fun load(ctx: Context): String? =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)?.takeIf { it.isNotBlank() }

    fun saveSettings(ctx: Context, pkg: String?) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, pkg ?: "").apply()
    }
}

/**
 * Scrolling (field test: "scrolls clearly too far"): what the bot has learned about this phone and should know again
 * right away in the next run – how far the list really moves per swipe pixel. Then even the first swipe hits exactly
 * 5 new copies. Own file, so that neither saving the settings nor the end of a run deletes it.
 */
object LearnStore {
    private const val FILE = "learnedValues"
    private const val SWIPE = "swipeRatio"

    /** Learned swipe ratio, or null (nothing learned yet / unusable value). */
    fun swipeRatio(ctx: Context): Double? {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!p.contains(SWIPE)) return null
        val w = runCatching { p.getFloat(SWIPE, 1f).toDouble() }.getOrNull() ?: return null
        return w.takeIf { it.isFinite() && it in SWIPE_RATIO_MIN..SWIPE_RATIO_MAX }
    }

    fun rememberSwipeRatio(ctx: Context, figure: Double) {
        if (!figure.isFinite()) return
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putFloat(SWIPE, figure.coerceIn(SWIPE_RATIO_MIN, SWIPE_RATIO_MAX).toFloat())
            .apply()
    }
}
