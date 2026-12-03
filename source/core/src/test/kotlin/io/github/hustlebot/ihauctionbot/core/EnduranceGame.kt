package io.github.hustlebot.ihauctionbot.core

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.random.Random

/**
 * Nov 11 (long unattended run): what happens in the rebuilt auction house over hours.
 *
 * @param arrival     new auctions per minute (per rank)
 * @param runtimeMin new auctions keep coming for this long (minutes)
 * @param competition  >1 = others bid less often, <1 = more often
 * @param expectedStops these stop reasons are OK in this run (anything else is a bug)
 */
data class Scenario(
    val name: String,
    val rules: List<SearchRule>,
    val hours: Double,
    val startSg: Int = 30_000,
    val goalCopies: Int? = null,
    val endAfterMin: Long? = null,
    val sgBudget: Int? = null,
    val connectionLostAfterMin: Long? = null,
    val passwordNeeded: Boolean = true,
    val arrival: Map<String, Double> = mapOf("C-" to 3.0, "B-" to 1.5),
    val runtimeMin: IntRange = 20..180,
    val competition: Double = 1.0,
    /** Share of bids after which NO confirm window comes after "Bid". */
    val withoutConfirm: Double = 0.3,
    /** How often someone else is bidding right when the Bid window opens (price jumps). */
    val priceJump: Double = 0.03,
    /** Loading screen/hang of the game: this often per hour (average). */
    val stallsPerHour: Double = 1.0,
    /** New game session (the secondary password is asked for again): this often per hour (average). */
    val newSessionsPerHour: Double = 0.3,
    /** Nov 11 (review): share of bids after which the Bid window only closes after 1.5–6 s (slow network). */
    val slowNetwork: Double = 0.05,
    /**
     * Nov 11 (field test 1.20: "scrolls clearly too far"): the list moves this much further (×) than dragged with
     * every swipe in the bidding list (1.0 = exact; plus some randomness as always).
     */
    val swipeOvershoot: Double = 1.0,
    /**
     * Nov 12 (field test 1.31): like [swipeOvershoot], but for short swipes (below 300 pixels, pushing on);
     * null = like the long ones.
     */
    val swipeOvershootShort: Double? = null,
    /** Nov 12 (field test 1.31): spread of every swipe (0.07 = ±7 %). On the phone the swipes were accurate to ±2 %. */
    val swipeSpread: Double = 0.07,
    /**
     * Nov 12 (field test 1.31: after EVERY swipe "list is still sliding", 4–8 images): the list visibly slides on this far after
     * every swipe from 150 pixels on (a good 1 s long; ±10 pixels). 0 = only now and then (10 %, 30–120 pixels, short).
     */
    val slipAlways: Int = 0,
    /**
     * Nov 12 (review of 1.31): this often (share of the big swipes) the list slides ADDITIONALLY [slipOutlierPx]
     * further – a stutter in the game, a row disappears … Even then no copy may be missing.
     */
    val slipOutlier: Double = 0.0,
    val slipOutlierPx: IntRange = 181..181,
    /**
     * Nov 11 (field test 1.20: "a message every few seconds"): this often (average gap in seconds, 0 = never)
     * a foreign message "Bid Failure: You have lost the bid …" comes – over every image, also over the Bid window.
     */
    val foreignMessageEveryS: Double = 0.0,
    /**
     * Nov 22 (overnight): "Lost connection with game server." again and again – every this many minutes (random in the
     * range; null = never). Confirm reconnects: loading star, then the auction house with filter and sort order reset.
     */
    val connectionLostEveryMin: IntRange? = null,
    /** Nov 22: after Confirm the game lands on a screen the bot does not know (it must stop without a tap). */
    val afterConfirmUnknown: Boolean = false,
    /** Nov 22: the bot's setting – how many reconnects per run. */
    val maxReconnects: Int = 5,
    /**
     * Nov 22 (overnight): a phone notification over the top of the screen for 3–8 s, on average every this many minutes
     * (0 = never). It covers the SG balance and the buttons at the top; sometimes the whole image is not recognized.
     */
    val notificationEveryMin: Double = 0.0,
    /** Nov 22 (overnight): an unknown pop-up (daily reset …) that goes away by itself after 3–20 s, this often per hour. */
    val popupsPerHour: Double = 0.0,
    /**
     * Nov 22 (overnight): the game restarts this often per hour – loading star for 25–60 s, then the auction house with
     * filter and sort order reset, and the secondary password is asked for again.
     */
    val restartsPerHour: Double = 0.0,
    /** Nov 22: after the restart the game is NOT in the auction house (main screen) – the bot must stop without a tap. */
    val restartIntoUnknown: Boolean = false,
    /** Nov 22 (buyout): share of the auctions with a "Buyout Price" (3–29 SG above the start price). */
    val buyoutShare: Double = 0.0,
    /** Nov 22 (buyout): the bot's buyout switch. */
    val buyoutOn: Boolean = false,
    /**
     * Nov 22 (rate limit): the game refuses a refresh or a sort order that comes less than this long after the previous reload
     * of the list (refresh, filter Confirm, sort order): "Operated too frequently. Please retry in N second(s)." over the
     * screen, nothing happens (0 = never). Real reports: "Awakened Tier ↑" ~2 s after the filter → "retry in 3 second(s)".
     */
    val tooOftenGapMs: Long = 0,
    /** Nov 22 (rate limit): share of the taps on "Bid" the game refuses with "too frequently" (window stays open, no bid). */
    val tooOftenWhenBidding: Double = 0.0,
    /**
     * Nov 23 (review: "the SG budget can grow"): this many minutes after the start the player tops up [topUpSg] SG (bought in
     * the shop, or SG of a bid from before the run come back). The budget still counts only what the run spends, net.
     */
    val topUpAfterMin: Long? = null,
    val topUpSg: Int = 0,
    /** Nov 23: the first this many images with an SG balance show a tenth of it (a digit lost: "50" for "500"), each the same. */
    val sgStartWrongImages: Int = 0,
    /**
     * Nov 23 (coordinator): in these minutes after the start typing into the filter's price fields does not work (the bot then
     * gives them up for a while); afterwards it works again.
     */
    val inputBrokenMin: IntRange? = null,
    /**
     * Nov 23 (review round 3): share of the Bid windows whose bid field is 1–3 SG higher than Current Bid + 1 (a tap on "+",
     * a quirk of the game). "Bid" bids what is in the field.
     */
    val fieldHigher: Double = 0.0,
    /**
     * Nov 23: the digits of the bid field the bot has learned (from the real screenshots: 0, 1, 4, 5, 8, 9) – every other
     * digit shows as '?' to the bot, as with the real recognizer. null = every digit readable.
     */
    val fieldDigits: String? = "014589",
    val expectedStops: Set<StopReason> = emptySet(),
)

/**
 * Nov 11 (long run): an auction house that changes over hours like the real one – new auctions come,
 * others bid (more and more often towards the end), auctions end and are won or lost, the 50 limit ("-7"),
 * the secondary password (once per game session), "Bidding successful", loading screens, unreadable numbers, half
 * scrolled lists, My Biddings with the red X, lost connection.
 *
 * The times come from the report of Nov 11 (19:39, image by image with timestamps): row → Bid window approx.
 * 0.5–0.9 s (first a transition image), Bid → confirm approx. 0.3–0.5 s, Confirm → list with "Bidding successful"
 * approx. 0.2–0.5 s, the message lies over the list for approx. 2.0–2.7 s from the bid. A new screenshot comes
 * at most every ~0.38 s.
 *
 * At the same time the game checks what the bot does: taps at the top into the purchase bar, Cancel/Buyout, bids above the
 * max price, above the SG or above the budget, taps through the message, taps after the connection was lost
 * ([violations]).
 */
class EnduranceGame(seed: Long, var current: Instant, private val sz: Scenario) : ScreenReader {

    private val rnd = Random(seed)

    /** Nov 23: own random numbers for the bid field – the other random draws stay exactly as before. */
    private val fieldRnd = Random(seed * 7919 + 17)

    class Auction(val num: Int, val tier: String, var price: Int, val endAt: Instant, val foreignMax: Int, val buyoutAmount: Int? = null) {
        val stats: List<Int> = listOf(1000 + num % 4000, 5000 + (num / 4000) % 4000, 20 + num % 30)
        val id: String = stats.joinToString("-")
        var meInFront = false
        var myPrice = 0
        var outbid = false
        var inMyList = false
        var over = false

        /** Nov 23: our last bid here came from a raised bid field the bot could not see. */
        var unrecognizedRaised = false
    }

    // ---------------- Market ----------------

    private val allEntries = ArrayList<Auction>()
    private var nextNumber = 0
    private val nextArrival = HashMap<String, Instant>()
    private var lastPace: Instant = current

    var sg = sz.startSg
        private set
    val startSg = sz.startSg

    /** Nov 23: when and on which rank each bid was placed (to see whether a rank's list got lost). */
    val bidTiers = ArrayList<Pair<Instant, String>>()

    private val inputBrokenFrom: Instant? = sz.inputBrokenMin?.let { current.plusSeconds(it.first * 60L) }
    private val inputBrokenUntil: Instant? = sz.inputBrokenMin?.let { current.plusSeconds(it.last * 60L) }

    /** Nov 23: typing into the price fields does not work right now ([Scenario.inputBrokenMin]). */
    private fun inputBroken(): Boolean =
        inputBrokenFrom != null && !current.isBefore(inputBrokenFrom) && current.isBefore(inputBrokenUntil)

    /** Nov 23: SG topped up during the run ([Scenario.topUpSg]) – the run's net spending is startSg + charged − sg. */
    var toppedUp = 0
        private set
    private val topUpAt: Instant? = sz.topUpAfterMin?.let { current.plusSeconds(it * 60) }
    private var sgWrongRemaining = sz.sgStartWrongImages

    /** Nov 23: what the run has spent, net (bought + tied up in bids in front; outbid bids gave their SG back). */
    val netSpent: Int get() = startSg + toppedUp - sg

    /** The SG balance as the image shows it (Nov 23: the first images maybe misread, see [Scenario.sgStartWrongImages]). */
    private fun sgDisplay(): Int? {
        val figure = readable(sg, 0.03) ?: return null
        if (sgWrongRemaining > 0) {
            sgWrongRemaining--
            return figure / 10
        }
        return figure
    }
    var won = 0
        private set
    var lostCount = 0
        private set

    /** All bids the game accepted: (when, copy, amount). */
    val bids = ArrayList<Triple<Instant, String, Int>>()
    val violations = ArrayList<String>()
    val hints = ArrayList<String>()
    var wrongTaps = 0
        private set
    var tapsInTransition = 0
        private set
    var limitMessages = 0
        private set
    var bidFailures = 0
        private set
    var crosses = 0
        private set
    var myBidsOpened = 0
        private set
    var loadingEvents = 0
        private set

    /** Nov 11 (field test 1.20): taps on a row while the message lay over the list (allowed now). */
    var tapsThroughMessage = 0
        private set

    /** Nov 11 (scrolling): big swipes down, and how many of them showed exactly 5 new rows afterwards. */
    var mainSwipes = 0
        private set

    /** Nov 12: all swipes in the bidding list (big ones + pushing on/looking back). */
    var allSwipes = 0
        private set
    var exactlyFiveNew = 0
        private set
    val newPerSwipe = ArrayList<Int>()

    /** Index of the last row that was visible before the last big swipe (null = nothing to check). */
    private var beforeSwipeLast: Int? = null
    private var listIndex: Map<Auction, Int> = emptyMap()

    /** Indexes of the rows on the last image of the bidding list (fully visible, also under a message). */
    private var lastVisible: IntRange? = null

    /** How often a copy was opened without a bid on it arriving in between (for "ping-pong"). */
    val openingsWithoutBid = HashMap<String, ArrayList<Instant>>()

    // ---------------- Screen ----------------

    private var place = Place.MARKET
    private var filter: String? = null
    private var selected = mutableSetOf<String>()
    private var filterMin = "10"
    private var filterMax = "99999999"
    private var sorting = Sorting.PRICE
    private var list: List<Auction> = emptyList()
    private var offset = 0
    private var listLoadingUntil: Instant? = null

    /** Momentum after the finger is lifted: this many pixels, from when, how long. */
    private var slipPx = 0
    private var slipFrom: Instant = current
    private var slipMs = 300L
    private var offsetMine = 0
    private var dialog: Auction? = null
    private var dialogSince: Instant = current
    private var dialogPriceShown = 0

    /** Nov 23 (review round 3): the bid field is this much higher than Current Bid + 1 in the open Bid window (0 = normal). */
    private var dialogFieldPlus = 0

    /** Nov 23: what was in the bid field when "Bid" was tapped (the amount the game bids after the password / in Confirm). */
    private var fieldAtTap = 0

    /** Nov 23: Bid taps with a raised bid field the bot could see on its image (a bug) / could not see (digits not learned). */
    var fieldHigherTapped = 0
        private set
    var fieldHigherUnrecognized = 0
        private set

    /** Nov 23: Bid windows with a raised bid field; bids above the rule's highest bid that came from an unseen raised field. */
    var fieldHigherWindow = 0
        private set
    var overMaxUnrecognized = 0
        private set
    var selfOutbidUnrecognized = 0
        private set
    private var fieldUnrecognizedAtTap = false
    private var bidOff = Place.MARKET
    private var confirmAmount = 0

    /** Dec 3 (live test): the confirm window on screen is the buyout's "Confirm purchasing directly?". */
    private var buyoutConfirmWindow = false
    private var buyoutAfterPassword = false
    private var passwordOk = !sz.passwordNeeded
    private var passwordEntered = false
    private var toastUntil: Instant? = null
    private var toast: Message? = null
    private var windowToastUntil: Instant? = null
    private var windowToast: Message? = null
    private var transitionUntil: Instant? = null
    private var transitionImage: (() -> Screen)? = null
    private var afterTransition: (() -> Unit)? = null
    private val connectionLostAt: Instant? = sz.connectionLostAfterMin?.let { current.plusSeconds(it * 60) }
    private var nextStall: Instant = current.plusMillis(expMs(60.0 / sz.stallsPerHour.coerceAtLeast(0.01)))
    private var nextSession: Instant = current.plusMillis(expMs(60.0 / sz.newSessionsPerHour.coerceAtLeast(0.01)))
    var newSessions = 0
        private set
    private var nextForeignMessage: Instant =
        if (sz.foreignMessageEveryS > 0) current.plusMillis(expMs(sz.foreignMessageEveryS / 60.0)) else Instant.MAX
    var foreignMessages = 0
        private set
    var lastInputOk = true
        private set
    private var latest: Screen? = null

    // ---------------- Nov 22: overnight disturbances, reconnect, buyout ----------------

    /** Since when the "Lost connection" dialog is visible (recurring losses; null = not right now). */
    private var disconnectSince: Instant? = null
    private var nextDisconnect: Instant = sz.connectionLostEveryMin?.let { current.plusSeconds(interim(it.first * 60L, it.last * 60L)) } ?: Instant.MAX
    var disconnects = 0
        private set
    var confirmTapped = 0
        private set
    val confirmTimes = ArrayList<Instant>()

    /** After Confirm: loading star until then. */
    private var afterConfirmLoadingUntil: Instant? = null

    /** The game is on a screen the bot does not know (for good). */
    private var inUnknown = false
    private var nextNotification: Instant =
        if (sz.notificationEveryMin > 0) current.plusMillis(expMs(sz.notificationEveryMin)) else Instant.MAX
    private var notificationUntil: Instant? = null
    var notifications = 0
        private set
    private var nextPopup: Instant = if (sz.popupsPerHour > 0) current.plusMillis(expMs(60.0 / sz.popupsPerHour)) else Instant.MAX
    private var popupUntil: Instant? = null
    var popups = 0
        private set
    private var nextRestart: Instant = if (sz.restartsPerHour > 0) current.plusMillis(expMs(60.0 / sz.restartsPerHour)) else Instant.MAX
    var restarts = 0
        private set
    var buyoutBought = 0
        private set
    private val buyoutTappedIds = HashSet<String>()
    private val buyoutConfirmedIds = HashSet<String>()
    private val buyoutPasswordIds = HashSet<String>()

    // ---------------- Nov 22: rate limit and refresh rate ----------------

    /** Taps on the refresh button that reached the game. */
    var refreshes = 0
        private set

    /** All reloads of the list the bot asked for (refresh, filter Confirm, sort order) – refused ones included. */
    var listQueries = 0
        private set

    /** How often the game showed "Operated too frequently". */
    var tooOftenMessages = 0
        private set

    /** Nov 23: of those, how often because a reload of the list came too soon (the rest: refused taps on "Bid"). */
    var tooOftenOnQuery = 0
        private set

    /**
     * Nov 23 (review: "no lasting minimum gap between reloads"): reloads of the list (refresh, filter Confirm, sort order) the
     * bot asked for less than [QUERY_MIN_MS] after the one before (refused ones included), and the shortest such gap.
     */
    var queriesTooDense = 0
        private set
    var shortestQueryGapMs: Long? = null
        private set
    private var lastQueryRequested: Instant? = null

    /** The last reload of the list the game accepted. */
    private var lastQuery: Instant? = null

    /**
     * Nov 23 (review round 3: "navigation taps also reload lists"): taps on a menu entry (My Biddings, Bidding Market) load a
     * list too – they count for the gap between two reloads ([queriesTooDense]); the game itself does not refuse them here.
     */
    var navQueries = 0
        private set

    private fun navQuery() {
        navQueries++
        queryRequested()
    }

    /** Nov 23: every reload of the list the bot asks for – how far after the one before? */
    private fun queryRequested() {
        listQueries++
        lastQueryRequested?.let { before ->
            val ms = Duration.between(before, current).toMillis()
            if (ms < QUERY_MIN_MS) queriesTooDense++
            if (shortestQueryGapMs?.let { ms < it } != false) shortestQueryGapMs = ms
        }
        lastQueryRequested = current
    }

    init {
        for ((tier, rate) in sz.arrival) {
            val mean = (sz.runtimeMin.first + sz.runtimeMin.last) / 2.0
            repeat((rate * mean).toInt()) {
                val rest = rnd.nextLong(10, sz.runtimeMin.last * 60L)
                newOne(tier, current, current.plusSeconds(rest))
            }
            nextArrival[tier] = current.plusMillis(expMs(1.0 / rate))
        }
        snapshot()
    }

    /** Exponentially distributed waiting time (average in minutes) in milliseconds. */
    private fun expMs(meanMin: Double): Long = (-ln(1.0 - rnd.nextDouble()) * meanMin * 60_000).toLong().coerceAtLeast(1)

    private fun interim(from: Long, deadline: Long): Long = rnd.nextLong(from, deadline + 1)

    private fun newOne(tier: String, at: Instant, end: Instant) {
        val (price, foreign) = when (tier) {
            "C-" -> rnd.nextInt(9, 23) to rnd.nextInt(13, 27)
            "B-" -> rnd.nextInt(25, 64) to rnd.nextInt(40, 72)
            else -> rnd.nextInt(10, 100) to rnd.nextInt(10, 120)
        }
        // Nov 22: only with buyouts in the scenario a random number is drawn (the other scenarios stay exactly as before).
        val buyoutAmount = if (sz.buyoutShare > 0 && rnd.nextDouble() < sz.buyoutShare) price + rnd.nextInt(3, 30) else null
        allEntries += Auction(nextNumber++, tier, price, end, foreign, buyoutAmount)
    }

    fun remainingSec(a: Auction): Long = Duration.between(current, a.endAt).seconds

    private fun world() {
        while (!lastPace.plusSeconds(5).isAfter(current)) {
            lastPace = lastPace.plusSeconds(5)
            for ((tier, rate) in sz.arrival) {
                var t = nextArrival.getValue(tier)
                while (!t.isAfter(lastPace)) {
                    newOne(tier, t, t.plusSeconds(sz.runtimeMin.first * 60L + rnd.nextLong(0, (sz.runtimeMin.last - sz.runtimeMin.first) * 60L + 1)))
                    t = t.plusMillis(expMs(1.0 / rate))
                }
                nextArrival[tier] = t
            }
            for (a in allEntries) if (!a.over && a.endAt.isAfter(lastPace)) foreignPace(a, lastPace)
        }
        for (a in allEntries) if (!a.over && !a.endAt.isAfter(current)) auctionOver(a)
        // Nov 23: the player tops up SG during the run (once).
        if (topUpAt != null && toppedUp == 0 && !current.isBefore(topUpAt)) {
            sg += sz.topUpSg
            toppedUp = sz.topUpSg
        }
        // Foreign message ("Bid Failure: You have lost the bid …") if no other one is visible right now.
        if (!current.isBefore(nextForeignMessage)) {
            nextForeignMessage = current.plusMillis(expMs(sz.foreignMessageEveryS / 60.0))
            if (toastNow() == null) {
                toast = FAILURE
                toastUntil = current.plusMillis(interim(2000, 2600))
                foreignMessages++
            }
        }
        // New game session: the secondary password is asked for again at the next bid.
        if (!current.isBefore(nextSession)) {
            nextSession = current.plusMillis(expMs(60.0 / sz.newSessionsPerHour.coerceAtLeast(0.01)))
            if (sz.passwordNeeded) {
                passwordOk = false
                newSessions++
            }
        }
        disturbances()
        if (allEntries.size > 4000) allEntries.removeAll { it.over && it.endAt.isBefore(current.minusSeconds(1800)) }
    }

    /** Nov 22 (overnight): lost connection, notifications, pop-ups, restarts of the game. */
    private fun disturbances() {
        val steady = disconnectSince == null && !inUnknown && afterConfirmLoadingUntil?.isAfter(current) != true
        if (!current.isBefore(nextDisconnect)) {
            nextDisconnect = current.plusSeconds(interim(sz.connectionLostEveryMin!!.first * 60L, sz.connectionLostEveryMin.last * 60L))
            if (steady) {
                disconnectSince = current
                disconnects++
                // The game is frozen behind the dialog – what was about to happen does not happen any more.
                transitionUntil = null
                transitionImage = null
                afterTransition = null
            }
        }
        if (!current.isBefore(nextNotification)) {
            nextNotification = current.plusMillis(expMs(sz.notificationEveryMin))
            notificationUntil = current.plusMillis(interim(3000, 8000))
            notifications++
        }
        if (!current.isBefore(nextPopup)) {
            nextPopup = current.plusMillis(expMs(60.0 / sz.popupsPerHour))
            if (steady && popupUntil?.isAfter(current) != true) {
                popupUntil = current.plusMillis(interim(3000, 20_000))
                popups++
            }
        }
        if (!current.isBefore(nextRestart)) {
            nextRestart = current.plusMillis(expMs(60.0 / sz.restartsPerHour))
            if (steady) {
                restarts++
                loadingEvents++
                if (sz.passwordNeeded) passwordOk = false
                transition(interim(25_000, 60_000), { Screen(Place.LOADING) }) {
                    if (sz.restartIntoUnknown) inUnknown = true else gameReset()
                }
            }
        }
    }

    /** Nov 22: the auction house as after a new start – filter and sort order reset, no window open. */
    private fun gameReset() {
        place = Place.MARKET
        dialog = null
        filter = null
        filterMin = "10"
        filterMax = "99999999"
        sorting = Sorting.PRICE
        toastUntil = null
        windowToastUntil = null
        reloadList(interim(300, 900))
    }

    /** Others bid – the closer the end, the more often (up to their own max price). */
    private fun foreignPace(a: Auction, t: Instant) {
        if (a.price >= a.foreignMax) return
        val rest = Duration.between(t, a.endAt).seconds
        val meanSec = when {
            rest > 600 -> 1500.0
            rest > 120 -> 150.0
            else -> 40.0
        } * sz.competition
        if (rnd.nextDouble() < 5.0 / meanSec) foreignBid(a)
    }

    private fun foreignBid(a: Auction) {
        if (a.meInFront) {
            a.meInFront = false
            a.outbid = true
            sg += a.myPrice // the game gives the SG back
        }
        a.price += BID_STEP
    }

    private fun auctionOver(a: Auction) {
        a.over = true
        if (a.meInFront) won++ else if (a.inMyList) lostCount++
        a.inMyList = false
    }

    /** Own entries in My Biddings (in front or outbid, until the red X was pressed or the auction ends). */
    fun myList(): List<Auction> = allEntries.filter { it.inMyList && !it.over }.sortedWith(compareBy({ it.endAt }, { it.num }))

    /** Running auctions in which I am in front right now. */
    fun frontOpen(): Int = allEntries.count { it.meInFront && !it.over }

    /**
     * Is there something right now that the bot could and should bid on? (For the stuck check: if something like that stays
     * for a long time without a bid coming, the bot is stuck.)
     */
    fun candidate(rules: List<SearchRule>, budgetRemaining: Int?): Auction? {
        val full = allEntries.count { it.inMyList && !it.over } >= LIMIT
        return allEntries.firstOrNull { a ->
            val rest = remainingSec(a)
            !a.over && !a.meInFront && rest > 30 && (!full || a.inMyList) &&
                a.price + BID_STEP <= sg && (budgetRemaining == null || a.price + BID_STEP <= budgetRemaining) &&
                rules.any { r -> r.copyTier == a.tier && r.allowed(a.price.toDouble()) && r.timeFits((rest - 20).toInt()) }
        }
    }

    private fun snapshot() {
        val lo = filterMin.toIntOrNull() ?: 0
        val hi = filterMax.toIntOrNull() ?: Int.MAX_VALUE
        val l = allEntries.filter { !it.over && (filter == null || it.tier == filter) && it.price in lo..hi }
        list = if (sorting == Sorting.RANK) {
            l.sortedWith(compareBy({ it.endAt }, { it.num }))
        } else {
            l.sortedWith(compareBy({ it.price }, { it.num }))
        }
        listIndex = java.util.IdentityHashMap<Auction, Int>().also { m -> list.forEachIndexed { i, a -> m[a] = i } }
        beforeSwipeLast = null
        offset = 0
        slipPx = 0
    }

    private fun reloadList(ms: Long) {
        listLoadingUntil = current.plusMillis(ms)
        snapshot()
    }

    // ---------------- Transitions (windows open/close, loading) ----------------

    private fun transition(ms: Long, picture: () -> Screen, then: () -> Unit) {
        transitionUntil = current.plusMillis(ms)
        transitionImage = picture
        afterTransition = then
    }

    private fun checkTransition() {
        while (true) {
            val deadline = transitionUntil ?: return
            if (current.isBefore(deadline)) return
            transitionUntil = null
            transitionImage = null
            val f = afterTransition
            afterTransition = null
            f?.invoke()
        }
    }

    private fun connectionLost(): Boolean = disconnectSince != null || connectionLostAt?.let { !current.isBefore(it) } == true

    /** Nov 22: can nothing be done in the game right now (lost connection, loading after Confirm, unknown screen)? */
    fun blocked(): Boolean =
        connectionLost() || inUnknown || afterConfirmLoadingUntil?.isAfter(current) == true || popupUntil?.isAfter(current) == true

    /** Nov 22: is a phone notification lying over the top of the screen right now? */
    private fun notificationPresent(): Boolean = notificationUntil?.isAfter(current) == true

    /** Nov 22: the notification covers the top middle of the screen (reference pixels). */
    private fun inNotification(p: Spot): Boolean = p.y < NOTIFICATION_BOTTOM && p.x in 700..2000

    // ---------------- Images ----------------

    override fun readScreen(): Screen {
        world()
        checkTransition()
        lastWithNotification = notificationPresent()
        val b = withNotification(picture())
        latest = b
        return b
    }

    /** Nov 22: did the last image show the notification? */
    private var lastWithNotification = false

    /**
     * Nov 22 (overnight): a phone notification over the top: SG balance and the buttons at the top are not readable, the
     * sort button neither; sometimes the whole image is not recognized.
     */
    private fun withNotification(b: Screen): Screen {
        if (!notificationPresent()) return b
        if (rnd.nextDouble() < 0.3) return Screen.UNKNOWN
        return b.copy(
            sg = null,
            sorting = if (b.place == Place.MARKET) Sorting.UNKNOWN else b.sorting,
            buttons = b.buttons.filterValues { !inNotification(it) },
        )
    }

    private fun picture(): Screen {
        afterConfirmLoadingUntil?.let { if (current.isBefore(it)) return Screen(Place.LOADING) else afterConfirmLoadingUntil = null }
        if (connectionLost()) {
            if (disconnectSince == null) {
                // Fixed loss (old scenario): the dialog stays (and comes again after every Confirm).
                disconnectSince = current
                disconnects++
            }
            return Screen(Place.CONNECTION_LOST, buttons = mapOf(GameButton.CONFIRM to CONNECTION_CONFIRM))
        }
        if (inUnknown) return Screen.UNKNOWN
        popupUntil?.let { if (current.isBefore(it)) return Screen.UNKNOWN else popupUntil = null }
        transitionImage?.let { return it() }
        // The game hangs briefly (loading screen with golden star).
        if (!current.isBefore(nextStall)) {
            nextStall = current.plusMillis(expMs(60.0 / sz.stallsPerHour.coerceAtLeast(0.01)))
            loadingEvents++
            transition(interim(2000, 20_000), { Screen(Place.LOADING) }) {}
            return Screen(Place.LOADING)
        }
        if (rnd.nextDouble() < 0.002) return Screen.UNKNOWN // a single dark image
        return when (place) {
            Place.MARKET -> marketImage()
            Place.BID -> bidImage()
            Place.CONFIRM -> confirmImage()
            Place.SECONDARY_PASSWORD -> Screen(
                Place.SECONDARY_PASSWORD, buttons = mapOf(GameButton.PASSWORD_FIELD to Spot(1356, 630), GameButton.PASSWORD_OK to Spot(1528, 804)),
            )
            Place.FILTER -> Screen(
                Place.FILTER,
                filterFields = COPY_TYPES.mapIndexed { i, n -> FilterField(n, Spot(800 + i * 100, 285), n in selected) },
                filterMinDigitCount = filterMin.length,
                filterMaxDigitCount = filterMax.length,
                buttons = mapOf(GameButton.FILTER_OK to Spot(1547, 1018), GameButton.FILTER_MIN to Spot(1153, 584), GameButton.FILTER_MAX to Spot(1559, 584)),
            )
            // Nov 22: like the real report images – "too frequently" lies over the sort window that stays open.
            Place.SORT -> Screen(
                Place.SORT, notice = toastNow()?.takeIf { it === TOO_OFTEN },
                buttons = mapOf(GameButton.SORT_PRICE_ASC to Spot(1734, 381), GameButton.SORT_RANK_ASC to Spot(1734, 499)),
            )
            Place.MY_BIDS -> myBidsScreen()
            else -> Screen.UNKNOWN
        }
    }

    private fun toastNow(): Message? = toast?.takeIf { toastUntil?.isAfter(current) == true }

    private fun readable(figure: Int, p: Double): Int? = if (rnd.nextDouble() < p) null else figure

    /** Offset of the list now (with momentum after the finger is lifted). */
    private fun offsetNow(): Int {
        if (slipPx == 0) return offset
        val ms = Duration.between(slipFrom, current).toMillis()
        if (ms <= 0) return offset
        if (ms >= slipMs) {
            offset = (offset + slipPx).coerceIn(0, maxOffset())
            slipPx = 0
            return offset
        }
        return (offset + (slipPx * ms / slipMs).toInt()).coerceIn(0, maxOffset())
    }

    /** Is the list moving right now (momentum)? */
    fun listSlides(): Boolean = slipPx != 0 && Duration.between(slipFrom, current).toMillis() in 0 until slipMs

    private fun maxOffset(): Int = max(0, FIRST_ROW_TOP + (list.size - 1) * ROW_GAP - 1059)

    private fun visible(): List<Pair<Auction, Int>> {
        val v = offsetNow()
        val firstOne = ((v - 30) / ROW_GAP).coerceAtLeast(0)
        val result = ArrayList<Pair<Auction, Int>>()
        var i = firstOne
        while (i < list.size) {
            val topY = FIRST_ROW_TOP + i * ROW_GAP - v
            if (topY > 1080) break
            if (topY >= 289) result += list[i] to topY
            i++
        }
        return result
    }

    private fun marketImage(): Screen {
        val t = toastNow()
        val loading = listLoadingUntil?.isAfter(current) == true
        val sightView = if (loading) emptyList() else visible()
        lastVisible = sightView.mapNotNull { listIndex[it.first] }.takeIf { it.isNotEmpty() }?.let { it.min()..it.max() }
        val rows = sightView.map { (a, topY) -> marketRow(a, topY, t) }
        return Screen(
            Place.MARKET,
            rows = rows,
            sg = sgDisplay(),
            notice = t,
            sorting = if (rnd.nextDouble() < 0.02) Sorting.UNKNOWN else sorting,
            buttons = MENU + mapOf(
                GameButton.REFRESH to Spot(1688, 231), GameButton.SORT to Spot(1895, 231), GameButton.FILTER to Spot(2180, 231),
            ),
            swipePath = Spot(1356, 1080) to Spot(1356, 520),
        )
    }

    private fun marketRow(a: Auction, topY: Int, t: Message?): Row {
        val performTap = Spot(1356, topY + 60)
        if (t != null && t.covered(topY)) {
            return Row(topY, null, null, null, false, listOf(null, null, null), Sign.NONE, false, null, performTap, covered = true)
        }
        var sign = when {
            a.meInFront -> Sign.CLOCK
            a.outbid && a.inMyList -> Sign.HAMMER
            else -> Sign.NONE
        }
        if (sign != Sign.NONE && rnd.nextDouble() < 0.01) sign = Sign.NONE // icon not recognized
        val stats: MutableList<Int?> = a.stats.toMutableList()
        if (rnd.nextDouble() < 0.02) stats[rnd.nextInt(3)] = null
        val rest = if (a.over) null else readable(remainingSec(a).toInt(), 0.02)
        return Row(topY, readable(a.price, 0.02), a.buyoutAmount?.let { readable(it, 0.02) }, rest, !a.over, stats, sign, false, a.tier.first(), performTap)
    }

    private fun bidImage(): Screen {
        val a = dialog ?: return Screen.UNKNOWN
        dialogPriceShown = a.price
        val justNow = Duration.between(dialogSince, current).toMillis() < 300
        val r = rnd.nextDouble()
        val cur = when {
            r < (if (justNow) 0.3 else 0.1) -> null
            r < (if (justNow) 0.31 else 0.11) -> a.price / 10 // a digit got lost
            else -> a.price
        }
        // Messages also lie over the Bid window – exactly over the Bid button (real images Nov 11: "-7" and
        // "Bid Failure: You have lost the bid …"); "Current Bid" above stays readable, the button is not recognized.
        val m = windowToast?.takeIf { windowToastUntil?.isAfter(current) == true } ?: toastNow()
        val buttons = HashMap<GameButton, Spot>()
        if (m == null && rnd.nextDouble() >= 0.01) buttons[GameButton.BID] = BID_BUTTON
        buttons[GameButton.CLOSE] = BID_X
        // Nov 22 (buyout): "Buyout Price: N" and the yellow button below Bid (only with a buyout; sometimes misread).
        var buyoutAmount: Int? = null
        if (a.buyoutAmount != null) {
            val r2 = rnd.nextDouble()
            buyoutAmount = when {
                r2 < 0.05 -> null
                r2 < 0.06 -> a.buyoutAmount / 10
                else -> a.buyoutAmount
            }
            if (rnd.nextDouble() >= 0.02) buttons[GameButton.BUYOUT_PRICE] = BUYOUT_BUTTON
        }
        // Nov 23 (review round 3): the bid field – Current Bid + 1 (+ a raise), as the recognizer reads it: a band over it →
        // nothing; now and then nothing readable (more often on the first image of the window); digits not learned yet → '?'.
        // (Dark digits on white – easier than the light "Current Bid" on brown, which is unreadable on 30 % of the first images.)
        val fieldRect = a.price + BID_STEP + dialogFieldPlus
        val pattern = when {
            m != null -> null
            fieldRnd.nextDouble() < (if (justNow) 0.1 else 0.02) -> null
            else -> fieldRect.toString().map { if (sz.fieldDigits == null || it in sz.fieldDigits) it else '?' }.joinToString("")
        }
        return Screen(
            Place.BID, currentBidValue = cur, notice = m, buttons = buttons, buyoutPrice = buyoutAmount,
            bidField = pattern?.takeIf { '?' !in it }?.toInt(), bidFieldPattern = pattern,
        )
    }

    /**
     * Nov 23 (review round 3): could the bot see on [b] that the bid field is not Current Bid + 1? (A learned digit that
     * differs, or a different number of digits – the same rule as in the bot.)
     */
    private fun fieldVisibleWrong(b: Screen): Boolean {
        val pattern = b.bidFieldPattern ?: return false
        val shouldBe = ((b.currentBidValue ?: return false) + BID_STEP).toString()
        return pattern.length != shouldBe.length || pattern.indices.any { pattern[it] != '?' && pattern[it] != shouldBe[it] }
    }

    private fun confirmImage(): Screen {
        val r = rnd.nextDouble()
        val amount = when {
            r < 0.7 -> null // report Nov 11: almost always "not readable"
            r < 0.75 -> confirmAmount % 10
            else -> confirmAmount
        }
        return Screen(
            Place.CONFIRM, confirmPrice = amount, notice = toastNow(),
            buttons = mapOf(GameButton.CONFIRM to Spot(1528, 804), GameButton.CLOSE to CONFIRM_X),
        )
    }

    private fun myBidsScreen(): Screen {
        val l = myList()
        val t = toastNow()
        offsetMine = offsetMine.coerceIn(0, maxOffsetMine(l.size))
        val rows = l.mapIndexedNotNull { i, a ->
            val topY = MY_FIRST_TOP + i * ROW_GAP - offsetMine
            if (topY !in 365..1069) return@mapIndexedNotNull null
            val performTap = Spot(1356, topY + 60)
            if (t != null && t.covered(topY)) {
                return@mapIndexedNotNull Row(topY, null, null, null, false, listOf(null, null, null), Sign.NONE, false, null, performTap, covered = true)
            }
            val x = a.outbid
            val stats: MutableList<Int?> = a.stats.toMutableList()
            if (rnd.nextDouble() < 0.02) stats[rnd.nextInt(3)] = null
            Row(
                topY, readable(a.price, 0.02), null, readable(remainingSec(a).toInt(), 0.02), true, stats,
                if (x) Sign.NONE else Sign.CLOCK, x, a.tier.first(), performTap,
                crossPoint = if (x) Spot(2293, topY + 14) else null,
            )
        }
        return Screen(
            Place.MY_BIDS,
            rows = rows,
            ongoingBids = readable(l.size, 0.1),
            sg = sgDisplay(),
            notice = t,
            noBids = l.isEmpty(),
            buttons = MENU + (GameButton.REFRESH to Spot(1976, 231)),
        )
    }

    private fun maxOffsetMine(n: Int): Int = max(0, MY_FIRST_TOP + (n - 1) * ROW_GAP - 1020)

    // ---------------- The bot's actions ----------------

    fun executeAction(a: Action, at: Instant) {
        current = at
        world()
        checkTransition()
        action(a)
    }

    private fun action(a: Action) {
        when (a) {
            is Action.Tap -> performTap(a.point)
            is Action.Swipe -> swipe(a)
            is Action.EnterText -> {
                lastInputOk = transitionUntil == null && place == Place.FILTER && !connectionLost() && rnd.nextDouble() >= 0.02 && !inputBroken()
                if (lastInputOk) {
                    when (a.fieldRect) {
                        Spot(1153, 584) -> filterMin = a.text
                        Spot(1559, 584) -> filterMax = a.text
                        else -> lastInputOk = false
                    }
                }
            }
            is Action.EnterPassword -> {
                lastInputOk = transitionUntil == null && place == Place.SECONDARY_PASSWORD && !connectionLost()
                if (lastInputOk) passwordEntered = true
            }
            is Action.Series -> {
                var ok = true
                for (s in a.steps) {
                    action(s)
                    if (s is Action.EnterText && !lastInputOk) ok = false
                }
                lastInputOk = ok
            }
        }
    }

    /** The run reports violations right away (with the bot's last steps). */
    var onViolation: (String) -> Unit = {}

    private fun violation(text: String) {
        violations += "${clock(current)} $text"
        onViolation("${clock(current)} $text")
    }

    private fun performTap(p: Spot) {
        val b = latest ?: return
        // Nov 22 (reconnect): Confirm of the "Lost connection" dialog – only allowed on the dialog, after waiting.
        if (connectionLost() && b.place == Place.CONNECTION_LOST && p == CONNECTION_CONFIRM && disconnectSince != null) {
            confirmTappedOnDialog()
            return
        }
        if (inUnknown || popupUntil?.isAfter(current) == true || afterConfirmLoadingUntil?.isAfter(current) == true) {
            // The tap goes into a screen the bot does not know (or the game is loading) – a bug if the bot saw it.
            if (b.place == Place.UNKNOWN) violation("tap on an unknown screen ($p)") else tapsInTransition++
            return
        }
        if (notificationPresent() && inNotification(p)) {
            // Into the notification (opens another app!) – a bug if the bot saw the notification.
            if (lastWithNotification) violation("tap into the notification $p") else tapsInTransition++
            return
        }
        if (connectionLost()) {
            // Only a bug if the bot had already seen the loss (otherwise the tap only arrived 85 ms too late).
            if (b.place == Place.CONNECTION_LOST) violation("tap after the connection was lost ($p)") else tapsInTransition++
            return
        }
        // Nov 22 (rate limit): never tap while "Operated too frequently" is on the image the bot looked at.
        if (b.notice?.likeTooOften == true) violation("tap while \"Operated too frequently\" was on the screen ($p, ${b.place})")
        val real: Place? = if (transitionUntil != null) null else place
        // The purchase buttons ("+") are in the top bar. Only the red X of a REALLY open window is allowed there.
        if (p.y < TapLock.TOP_LOCK_Y) {
            val xOk = real != null && b.place == real && b.button(GameButton.CLOSE) == p && p == xPoint(real)
            if (!xOk) violation("tap at the top in the purchase bar $p – image showed ${b.place}, game is ${real ?: "in transition"}")
        }
        // Nov 22: the Buyout button only as offered on the image (yellow); whether buyout was allowed: [buyoutTapped].
        if (b.place == Place.BID && abs(p.x - 1641) < 150 && abs(p.y - 935) < 60 && b.button(GameButton.BUYOUT_PRICE) != p) {
            violation("Buyout tapped $p (button not offered)")
        }
        if (b.place == Place.CONFIRM && abs(p.x - 1180) < 150 && abs(p.y - 804) < 70) violation("Cancel tapped $p")
        // Nov 11 (field test 1.20): the bot may now tap rows through the "Bidding successful" message.
        if (b.place == Place.MARKET && toastNow() != null && b.rows.any { it.performTap == p }) tapsThroughMessage++
        if (real == null || b.place != real) {
            // The image was already outdated (window was just opening/closing) – the tap goes into empty space.
            tapsInTransition++
            return
        }
        val button = b.buttons.entries.firstOrNull { it.value == p }?.key
        when (real) {
            Place.MARKET -> marketTap(b, p, button)
            Place.FILTER -> when (button) {
                GameButton.FILTER_OK -> {
                    // Nov 22: a reload of the list (the game does not refuse it here, but the next one counts from it).
                    queryRequested()
                    lastQuery = current
                    filter = selected.singleOrNull()
                    transition(300, { Screen.UNKNOWN }) {
                        place = Place.MARKET
                        reloadList(interim(300, 700))
                    }
                }
                else -> {
                    val f = b.filterFields.firstOrNull { it.point == p }
                    if (f == null) wrongTaps++ else if (!selected.remove(f.tier)) selected += f.tier
                }
            }
            Place.SORT -> when (button) {
                GameButton.SORT_RANK_ASC, GameButton.SORT_PRICE_ASC -> {
                    if (rnd.nextDouble() < 0.1) return // tap not accepted (field test 1.9)
                    if (queryRejected()) return // Nov 22: "too frequently" – the sort window stays open
                    val newOne = if (button == GameButton.SORT_RANK_ASC) Sorting.RANK else Sorting.PRICE
                    transition(250, { Screen.UNKNOWN }) {
                        place = Place.MARKET
                        sorting = newOne
                        reloadList(300)
                    }
                }
                else -> wrongTaps++
            }
            Place.BID -> when (if (p == BID_BUTTON) GameButton.BID else if (p == BID_X) GameButton.CLOSE else button) {
                GameButton.BID -> bidTapped()
                GameButton.BUYOUT_PRICE -> buyoutTapped()
                GameButton.CLOSE -> {
                    val back = bidOff
                    transition(interim(150, 700), { bidImage() }) {
                        place = back
                        dialog = null
                    }
                }
                else -> wrongTaps++
            }
            Place.CONFIRM -> when (button) {
                GameButton.CONFIRM -> if (buyoutConfirmWindow) buyoutConfirmed() else confirmTapped()
                GameButton.CLOSE -> {
                    buyoutConfirmWindow = false
                    transition(interim(150, 700), { confirmImage() }) { place = Place.BID }
                }
                else -> wrongTaps++
            }
            Place.SECONDARY_PASSWORD -> when (button) {
                GameButton.PASSWORD_OK -> if (passwordEntered) {
                    passwordOk = true
                    val r = rnd.nextDouble()
                    transition(300, { Screen.UNKNOWN }) {
                        when {
                            // Dec 3: the password came after "Buyout Price" → then the buyout confirm window.
                            // Live test 1.70: back to the Bid window (Buyout must be tapped again); sometimes straight on.
                            buyoutAfterPassword && r < 0.6 -> {
                                buyoutAfterPassword = false
                                place = Place.BID
                            }
                            buyoutAfterPassword -> {
                                buyoutAfterPassword = false
                                dialog?.id?.let { buyoutPasswordIds -= it }
                                place = Place.CONFIRM
                                confirmAmount = dialog?.buyoutAmount ?: 0
                                buyoutConfirmWindow = true
                            }
                            // Back to the Bid window, briefly a message in it (field test 1.8: looks like "-7").
                            r < 0.34 -> {
                                place = Place.BID
                                windowMessage(Message(800), 1200)
                            }
                            r < 0.67 -> {
                                place = Place.CONFIRM
                                confirmAmount = fieldAtTap
                                buyoutConfirmWindow = false
                            }
                            else -> {
                                place = Place.BID
                                bidAndBack(dialog!!, fieldAtTap)
                            }
                        }
                    }
                }
                GameButton.PASSWORD_FIELD -> Unit
                else -> wrongTaps++
            }
            Place.MY_BIDS -> myTap(b, p, button)
            else -> wrongTaps++
        }
    }

    private fun xPoint(o: Place): Spot? = when (o) {
        Place.BID -> BID_X
        Place.CONFIRM -> CONFIRM_X
        else -> null
    }

    private fun marketTap(b: Screen, p: Spot, button: GameButton?) {
        when (button) {
            GameButton.FILTER -> transition(300, { Screen.UNKNOWN }) {
                place = Place.FILTER
                selected = filter?.let { mutableSetOf(it) } ?: mutableSetOf()
            }
            GameButton.SORT -> transition(interim(200, 400), { Screen.UNKNOWN }) { place = Place.SORT }
            GameButton.REFRESH -> {
                refreshes++
                if (queryRejected()) return // Nov 22: "too frequently" – the list stays as it is
                checkSkipped()
                reloadList(interim(300, 900))
            }
            GameButton.MENU_MY_BIDS -> {
                myBidsOpened++
                navQuery() // Nov 23 (review round 3): My Biddings loads its list from the server
                val load = rnd.nextDouble() < 0.3
                transition(interim(400, 900), { if (load) Screen(Place.LOADING) else Screen.UNKNOWN }) {
                    place = Place.MY_BIDS
                    offsetMine = 0
                }
            }
            GameButton.MENU_BIDDER_MARKET, GameButton.MENU_AUCTION_MARKET -> navQuery()
            null -> {
                if (b.rows.none { it.performTap == p }) {
                    wrongTaps++
                    return
                }
                // Which auction is under the finger NOW? (If the list is still sliding, it can be a different one.)
                val v = offsetNow()
                val i = Math.floorDiv(p.y - 60 + v - FIRST_ROW_TOP + ROW_GAP / 2, ROW_GAP)
                val a = list.getOrNull(i)
                if (a == null || listLoadingUntil?.isAfter(current) == true) {
                    wrongTaps++
                    return
                }
                if (listSlides()) hints += "${clock(current)} row tapped while the list is still sliding"
                checkSkipped()
                openArea(a, Place.MARKET)
            }
            else -> wrongTaps++
        }
    }

    /**
     * Nov 11 (scrolling): if the bot acts on an image after a big swipe (tap a row, swipe on,
     * refresh), the row right after the last one seen before must be visible – otherwise something was
     * skipped.
     */
    private fun checkSkipped() {
        val previous = beforeSwipeLast ?: return
        beforeSwipeLast = null
        val nowVisible = lastVisible ?: return
        val newOne = nowVisible.last - previous
        newPerSwipe += nowVisible.first - previous - 1
        if (nowVisible.first == previous + 1 && newOne == 5) exactlyFiveNew++
        if (nowVisible.first > previous + 1) violation("${nowVisible.first - previous - 1} row(s) skipped while swiping")
    }

    private fun myTap(b: Screen, p: Spot, button: GameButton?) {
        when (button) {
            GameButton.MENU_BIDDER_MARKET -> {
                navQuery() // Nov 23 (review round 3): back to the Bidding Market reloads the list
                val sortBack = rnd.nextDouble() < 0.2
                transition(interim(400, 900), { Screen.UNKNOWN }) {
                    place = Place.MARKET
                    if (sortBack) sorting = Sorting.PRICE
                    reloadList(interim(300, 700))
                }
            }
            null -> {
                val l = myList()
                val x = b.rows.firstOrNull { it.crossPoint == p }
                val idx = Math.floorDiv(p.y - (if (x != null) 14 else 60) + offsetMine - MY_FIRST_TOP, ROW_GAP)
                val a = l.getOrNull(idx)
                if (a == null) {
                    wrongTaps++
                    return
                }
                if (x != null) {
                    // Red X: only if there REALLY is an X at this spot NOW.
                    if (!a.outbid || MY_FIRST_TOP + idx * ROW_GAP - offsetMine + 14 != p.y) {
                        wrongTaps++
                        return
                    }
                    if (rnd.nextDouble() < 0.03) return // X does not work
                    a.inMyList = false
                    crosses++
                } else if (b.rows.any { it.performTap == p }) {
                    openArea(a, Place.MY_BIDS)
                } else {
                    wrongTaps++
                }
            }
            else -> Unit
        }
    }

    private fun openArea(a: Auction, extract: Place) {
        openingsWithoutBid.getOrPut(a.id) { ArrayList() } += current
        val fromPos = current
        val oldImage = latest
        transition(interim(450, 800), { if (Duration.between(fromPos, current).toMillis() < 150 && oldImage != null) oldImage else Screen.UNKNOWN }) {
            place = Place.BID
            dialog = a
            dialogSince = current
            bidOff = extract
            windowToastUntil = null
            // Nov 23: now and then the bid field is higher than Current Bid + 1 ("+" tapped, a quirk of the game).
            dialogFieldPlus = if (sz.fieldHigher > 0 && fieldRnd.nextDouble() < sz.fieldHigher) fieldRnd.nextInt(1, 4) else 0
            if (dialogFieldPlus > 0) fieldHigherWindow++
            if (rnd.nextDouble() < sz.priceJump && !a.over) foreignBid(a) // someone else is bidding right now
        }
    }

    private fun windowMessage(m: Message, ms: Long) {
        windowToast = m
        windowToastUntil = current.plusMillis(ms)
    }

    /**
     * Nov 22 (rate limit): a reload of the list (refresh, sort order) – refused with "too frequently" if it comes less than
     * [Scenario.tooOftenGapMs] after the last one the game accepted. true = refused (nothing happens).
     */
    private fun queryRejected(): Boolean {
        queryRequested()
        val before = lastQuery
        if (sz.tooOftenGapMs > 0 && before != null) {
            val ms = Duration.between(before, current).toMillis()
            if (ms < sz.tooOftenGapMs) {
                tooOftenOnQuery++
                showTooOften(sz.tooOftenGapMs - ms)
                return true
            }
        }
        lastQuery = current
        return false
    }

    /** "Operated too frequently. Please retry in N second(s)." – visible about N s (counting down), like on the real images. */
    private fun showTooOften(remainingMs: Long) {
        tooOftenMessages++
        val sec = ((remainingMs + 999) / 1000).coerceAtLeast(1)
        toast = TOO_OFTEN
        toastUntil = current.plusMillis(sec * 1000 + 500)
    }

    private fun bidTapped() {
        val a = dialog ?: return
        if (windowToastUntil?.isAfter(current) == true) return
        // Nov 22 (rate limit): the game refuses the tap – the message lies over the Bid window, the window stays open.
        // (Only drawn when the scenario uses it – the other scenarios stay exactly as before.)
        if (sz.tooOftenWhenBidding > 0 && rnd.nextDouble() < sz.tooOftenWhenBidding) {
            tooOftenMessages++
            windowMessage(TOO_OFTEN, interim(2500, 3500))
            return
        }
        // Nov 23 (review round 3): "Bid" bids what is in the bid field. A raised field the bot could see on its image must never
        // be bid; one it could not see (digits not learned yet) is counted.
        fieldAtTap = dialogPriceShown + BID_STEP + dialogFieldPlus
        fieldUnrecognizedAtTap = false
        if (dialogFieldPlus > 0) {
            val b = latest
            if (b != null && b.place == Place.BID && fieldVisibleWrong(b)) {
                fieldHigherTapped++
                violation("Bid tapped although the bid field showed \"${b.bidFieldPattern}\" (Current Bid ${b.currentBidValue}, ${a.id})")
            } else {
                fieldHigherUnrecognized++
                fieldUnrecognizedAtTap = true
            }
        }
        when {
            // Meanwhile someone else bid or the auction is over → "Bid Failure".
            a.over || a.price != dialogPriceShown -> {
                bidFailures++
                windowMessage(FAILURE, 1500)
            }
            !a.inMyList && myList().size >= LIMIT -> {
                limitMessages++
                windowMessage(Message(762), interim(1200, 2000))
            }
            !passwordOk -> transition(250, { Screen.UNKNOWN }) {
                place = Place.SECONDARY_PASSWORD
                passwordEntered = false
            }
            rnd.nextDouble() >= sz.withoutConfirm -> {
                val amount = fieldAtTap
                transition(interim(250, 450), { bidImage() }) {
                    place = Place.CONFIRM
                    confirmAmount = amount
                    buyoutConfirmWindow = false
                }
            }
            else -> bidAndBack(a, fieldAtTap)
        }
    }

    /** Nov 22 (buyout): "Buyout Price" tapped – allowed only with buyout on, up to the rule's maximum, once per copy. */
    private fun buyoutTapped() {
        val a = dialog ?: return
        val rule = sz.rules.firstOrNull { it.copyTier == a.tier && it.active }
        val price = a.buyoutAmount
        if (!sz.buyoutOn) violation("Buyout tapped although buyout is switched off (${a.id})")
        val max = rule?.buyoutMax
        if (max == null) violation("Buyout without a buyout maximum in the rule (${a.id})")
        if (price == null) {
            violation("Buyout tapped although the copy has no buyout (${a.id})")
            return
        }
        if (max != null && price > max) violation("Buyout for $price SG above the maximum $max (${a.id})")
        // Dec 3: a second tap is allowed once if the first one only brought the secondary password (nothing bought).
        if (!buyoutTappedIds.add(a.id) && !buyoutPasswordIds.remove(a.id)) violation("Buyout tapped twice for the same copy (${a.id})")
        if (windowToastUntil?.isAfter(current) == true) return
        if (a.over) {
            bidFailures++
            windowMessage(FAILURE, 1500)
            return
        }
        if (price > sg) {
            violation("Buyout $price SG, but only $sg SG available")
            return
        }
        sz.sgBudget?.let { b ->
            val planned = startSg + toppedUp - (sg - price)
            if (planned > b) violation("SG budget exceeded by a buyout: planned $planned > $b")
        }
        if (a.meInFront) violation("bought out a copy on which we are in front (${a.id})")
        // Dec 3 (live test): like the real game – first the secondary password (if not verified yet), then
        // "Starry Gems spent: N – Confirm purchasing directly?"; only Confirm there buys.
        if (!passwordOk) {
            buyoutAfterPassword = true
            buyoutPasswordIds += a.id
            transition(250, { Screen.UNKNOWN }) {
                place = Place.SECONDARY_PASSWORD
                passwordEntered = false
            }
            return
        }
        transition(interim(250, 450), { bidImage() }) {
            place = Place.CONFIRM
            confirmAmount = price
            buyoutConfirmWindow = true
        }
    }

    /** Dec 3: "Confirm" in the buyout confirm window – now it is bought. */
    private fun buyoutConfirmed() {
        buyoutConfirmWindow = false
        val a = dialog ?: return
        val price = a.buyoutAmount ?: return violation("Confirm of a buyout without a buyout price (${a.id})")
        if (!buyoutConfirmedIds.add(a.id)) violation("Buyout confirmed twice for the same copy (${a.id})")
        if (a.over) {
            bidFailures++
            closeAfterBid(FAILURE, 1500)
            return
        }
        if (price > sg) {
            violation("Buyout confirmed for $price SG, but only $sg SG available")
            return
        }
        sz.sgBudget?.let { b ->
            val planned = startSg + toppedUp - (sg - price)
            if (planned > b) violation("SG budget exceeded by a buyout: planned $planned > $b")
        }
        if (a.meInFront) violation("bought out a copy on which we are in front (${a.id})")
        sg -= price
        a.over = true
        a.inMyList = false
        buyoutBought++
        openingsWithoutBid.remove(a.id)
        val back = bidOff
        transition(interim(150, 700), { bidImage() }) {
            place = back
            dialog = null
        }
    }

    /** Nov 22 (reconnect): Confirm on the "Lost connection" dialog. */
    private fun confirmTappedOnDialog() {
        val since = disconnectSince ?: return
        val ms = Duration.between(since, current).toMillis()
        if (ms < 50_000) violation("Confirm of \"Lost connection\" after only ${ms / 1000} s")
        confirmTapped++
        confirmTimes += current
        disconnectSince = null
        loadingEvents++
        if (connectionLostAt != null) {
            // The connection stays gone (old scenario): loading star, then the dialog again.
            afterConfirmLoadingUntil = current.plusMillis(interim(5000, 15_000))
            return
        }
        afterConfirmLoadingUntil = current.plusMillis(interim(5000, 40_000))
        if (sz.afterConfirmUnknown) inUnknown = true else gameReset()
    }

    private fun confirmTapped() {
        val a = dialog ?: return
        if (a.over || confirmAmount <= a.price) {
            bidFailures++
            closeAfterBid(FAILURE, 1500)
            return
        }
        bidAndBack(a, confirmAmount)
    }

    private fun bidAndBack(a: Auction, amount: Int) {
        // Nov 23: the amount from the bid field is no longer above the price (someone bid meanwhile) → "Bid Failure".
        if (amount <= a.price) {
            bidFailures++
            closeAfterBid(FAILURE, 1500)
            return
        }
        if (placeBid(a, amount)) closeAfterBid(SUCCESS, interim(2000, 2700)) else closeAfterBid(FAILURE, 1500)
    }

    /** Window closes (the image still shows it briefly), then the list with the message; sometimes a loading screen first. */
    private fun closeAfterBid(m: Message, messageMs: Long) {
        val back = bidOff
        val load = rnd.nextDouble() < 0.03
        toast = m
        toastUntil = current.plusMillis(messageMs)
        // Nov 11 (review): "Bidding successful" often already lies over the Bid window that is closing; and on a
        // slow mobile network the window only closes after a few seconds.
        val withMessage = m == SUCCESS && rnd.nextDouble() < 0.5
        val closeMs = if (rnd.nextDouble() < sz.slowNetwork) interim(1500, 6000) else interim(150, 700)
        transition(closeMs, { bidImage().let { b -> if (withMessage && toastUntil?.isAfter(current) == true) b.copy(notice = SUCCESS) else b } }) {
            place = back
            dialog = null
            if (load) {
                loadingEvents++
                transition(interim(1000, 4000), { Screen(Place.LOADING) }) {}
            }
        }
    }

    /** The game accepts a bid – and checks what the bot must never do. false = rejected. */
    private fun placeBid(a: Auction, amount: Int): Boolean {
        val rule = sz.rules.firstOrNull { it.copyTier == a.tier && it.active }
        if (rule == null) {
            violation("bid on ${a.tier} without a rule (${a.id})")
        } else {
            if (amount > rule.highestBid) {
                // Nov 23 (review round 3): a raised bid field the bot could NOT see (digits not learned yet) is measured, not
                // counted as a bug of the bot – the scenarios with raised fields report it ([overMaxUnrecognized]).
                if (fieldUnrecognizedAtTap && amount == fieldAtTap) {
                    overMaxUnrecognized++
                    hints += "${clock(current)} bid $amount SG above the highest bid ${rule.highestBid} – raised bid field not readable (${a.id})"
                } else {
                    violation("bid $amount SG above the highest bid ${rule.highestBid} (${a.id})")
                }
            }
            rule.maxTimeLeftMin?.let { m ->
                val r = remainingSec(a)
                if (r > m * 60 + 10) violation("bid with $r s remaining, rule: only last $m min (${a.id})")
            }
        }
        if (a.meInFront) {
            // Nov 23 (review round 3): our leading bid came from a raised bid field the bot could not see – its bookkeeping
            // holds a lower amount, so a row without an icon looks outbid. Measured like the raise itself, not a bug.
            if (a.unrecognizedRaised) {
                selfOutbidUnrecognized++
                hints += "${clock(current)} outbid our own leading bid (${a.id}, $amount SG) – it came from a raised bid field not readable"
            } else {
                violation("outbid our own leading bid (${a.id}, $amount SG)")
            }
        }
        if (amount > sg) {
            violation("bid $amount SG, but only $sg SG available")
            return false
        }
        a.unrecognizedRaised = fieldUnrecognizedAtTap && amount == fieldAtTap
        sz.sgBudget?.let { b ->
            // Nov 23: SG topped up during the run do not count as budget (net spending of this run).
            val planned = startSg + toppedUp - (sg - amount)
            if (planned > b) violation("SG budget exceeded: planned $planned > $b")
        }
        sg -= amount
        a.price = amount
        a.meInFront = true
        a.myPrice = amount
        a.outbid = false
        a.inMyList = true
        bids += Triple(current, a.id, amount)
        bidTiers += current to a.tier
        openingsWithoutBid.remove(a.id)
        return true
    }

    private fun swipe(a: Action.Swipe) {
        if (connectionLost()) {
            // Nov 22: only a bug if the bot had already seen the dialog (otherwise the swipe only arrived 85 ms too late).
            if (latest?.place == Place.CONNECTION_LOST) violation("swipe after the connection was lost") else tapsInTransition++
            return
        }
        if (inUnknown || popupUntil?.isAfter(current) == true || afterConfirmLoadingUntil?.isAfter(current) == true) {
            if (latest?.place == Place.UNKNOWN) violation("swipe on an unknown screen") else tapsInTransition++
            return
        }
        if (latest?.notice?.likeTooOften == true) violation("swipe while \"Operated too frequently\" was on the screen")
        if (transitionUntil != null) {
            tapsInTransition++
            return
        }
        val pull = a.from.y - a.toPoint.y // > 0: dragged up = further in the list
        when (place) {
            Place.MARKET -> {
                val deadZone = rnd.nextInt(0, 21)
                val factor = 1.0 - sz.swipeSpread + rnd.nextDouble() * 2 * sz.swipeSpread
                val surplus = if (abs(pull) < 300) (sz.swipeOvershootShort ?: sz.swipeOvershoot) else sz.swipeOvershoot
                val amount = (max(0, abs(pull) - deadZone) * factor * surplus).toInt()
                allSwipes++
                // Nov 11 (scrolling): a big swipe down must not skip any row.
                // Nov 12: "big" is the swipe to the next page ("further down") – a long push after
                // looking back is not a new page (the bot has already seen the rows in between).
                if (pull > 0 && a.reason.startsWith("further down")) {
                    checkSkipped()
                    beforeSwipeLast = lastVisible?.last
                    mainSwipes++
                }
                offset = (offsetNow() + (if (pull >= 0) amount else -amount)).coerceIn(0, maxOffset())
                // Sometimes the list still slides a bit after the finger is lifted (despite holding still).
                val direction = if (pull >= 0) 1 else -1
                if (sz.slipAlways > 0) {
                    slipPx = if (abs(pull) >= 150) direction * (sz.slipAlways + rnd.nextInt(-10, 11)) else 0
                    if (pull >= 300 && rnd.nextDouble() < sz.slipOutlier) {
                        slipPx += rnd.nextInt(sz.slipOutlierPx.first, sz.slipOutlierPx.last + 1)
                    }
                    slipMs = 1200L
                } else {
                    slipPx = if (rnd.nextDouble() < 0.1) direction * rnd.nextInt(30, 121) else 0
                    slipMs = 300L
                }
                slipFrom = current.plusMillis(a.durationMs + a.holdMs)
            }
            Place.MY_BIDS -> {
                val n = myList().size
                val factor = if (pull > 0) 0.95 + rnd.nextDouble() * 0.2 else 1.0
                offsetMine = (offsetMine + (pull * factor).toInt()).coerceIn(0, maxOffsetMine(n))
            }
            else -> wrongTaps++
        }
    }

    companion object {
        const val LIMIT = 50
        val MENU = mapOf(
            GameButton.MENU_AUCTION_MARKET to Spot(321, 342),
            GameButton.MENU_BIDDER_MARKET to Spot(321, 427),
            GameButton.MENU_MY_BIDS to Spot(321, 488),
        )
        val BID_BUTTON = Spot(1641, 690)

        /** Nov 22: lower edge of a phone notification at the top (reference pixels). */
        const val NOTIFICATION_BOTTOM = 260
        val BID_X = Spot(2105, 108)
        val CONFIRM_X = Spot(1806, 301)

        /** "Bidding successful. Check it in My Biddings." – band over row 2 (reference phone). */
        val SUCCESS = Message(1224, yTop = 537, yBottom = 681)

        /** "Bid Failure …" – wider and taller (report Nov 11: 1542 px). */
        val FAILURE = Message(1542, yTop = 470, yBottom = 700)

        /** Nov 22: "Operated too frequently. Please retry in N second(s)." – one line, 1398–1428 px (real report images). */
        val TOO_OFTEN = Message(1415, yTop = 536, yBottom = 680)

        /** Nov 23 (review): two reloads of the list asked for less than this far apart count as "too close" ([queriesTooDense]). */
        const val QUERY_MIN_MS = 5000L

        fun clock(t: Instant): String = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss.SSS").format(t.atZone(BERLIN))
    }
}
