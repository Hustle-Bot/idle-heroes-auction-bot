package io.github.hustlebot.ihauctionbot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import kotlin.math.max
import kotlin.math.min

/**
 * A small rebuilt auction house: it reacts to the bot's taps like the game
 * (windows open and close, filter with price fields, sort order, 50 limit, secondary password, SG …).
 * This way the whole flow can be checked without a phone.
 */
class GameFake(var current: Instant) : ScreenReader {

    class SimRow(
        val stats: List<Int>,
        var price: Int,
        val endAt: Instant,
        val tier: String,
        var sign: Sign = Sign.NONE,
        /** Auction already over, but the row is still in the list without a remaining time. */
        val withoutTime: Boolean = false,
        /** Nov 22: "Buyout Price" (null = "--", no buyout). */
        val buyoutAmount: Int? = null,
    ) {
        /** Nov 22: bought out – gone from the list. */
        var bought = false
    }

    /**
     * Nov 22 (buyout): what the game does after "Buyout Price". Dec 3 (live test): the real game shows CONFIRM –
     * "Starry Gems spent: N – Confirm purchasing directly?" – and buys on Confirm. BUY = buys right away.
     */
    enum class AfterBuyout { BUY, CONFIRM, NOTHING }

    val lists = HashMap<String, MutableList<SimRow>>()
    var place = Place.MARKET
    private var selected = mutableSetOf("C")
    var filter: String? = "C"

    /** What the list shows right now (after Confirm only after "refresh" if [filterNeedsRefresh]). */
    private var shownFilter: String? = "C"
    var filterNeedsRefresh = false
    var filterMin = "10"
    var filterMax = "99999999"
    var sorting = Sorting.PRICE
    var topY = 0
    private var dialog: SimRow? = null
    private var messageShort = false
    /** Bids of another kind (e.g. by hand) – plus my own, as long as I am in front and the auction is running. */
    var ongoingBids = 0

    /** Does My Biddings show "Bidding Items: N" readably? */
    var counterReadable = true
    var gameLimit = 50
    private val myBidsImage = ArrayList<SimRow>()

    /** What "Bidding Items" would show. Nov 11: outbid ones count until their red X was pressed. */
    fun biddingItems(): Int = ongoingBids + myList().size

    // ---------- Nov 11: My Biddings with red X, scrolling, bidding again, dismissing ----------

    /** Bids dismissed with the red X (in the order they were pressed). */
    val dismissed = ArrayList<SimRow>()

    /** My bids as My Biddings shows them: in front (clock) or outbid (X), sorted by price. */
    fun myList(): List<SimRow> =
        myBidsImage.filter { it.endAt.isAfter(current) && it !in dismissed && it.sign != Sign.NONE }.sortedBy { it.price }

    /** A bid that is already running (e.g. placed by hand or before a restart) – also in the bidding list. */
    fun myBid(
        tier: String, price: Int, remainingSec: Long, vararg stats: Int, outbid: Boolean = false, inBidderList: Boolean = true,
    ): SimRow {
        val z = SimRow(stats.toList(), price, current.plusSeconds(remainingSec), tier, if (outbid) Sign.HAMMER else Sign.CLOCK)
        if (inBidderList) lists.getOrPut(tier) { ArrayList() } += z
        myBidsImage += z
        return z
    }

    /**
     * Nov 11 (review): in My Biddings the bot only bids again on copies from its own bookkeeping. This helper
     * records the own bids as if the bot had placed them itself in this run (outbid ones as outbid).
     * The number of entries ([BidManager.records]) stays as it was.
     */
    fun known(bidManager: BidManager = BidManager()): BidManager {
        val before = bidManager.records
        val at = current.minusSeconds(60)
        for (z in myBidsImage) {
            val rest = ((z.endAt.toEpochMilli() - at.toEpochMilli()) / 1000).toInt()
            val x = z.sign == Sign.HAMMER
            bidManager.bidPlaced(z.stats.joinToString("-"), z.tier, if (x) z.price - 1 else z.price, rest, at)
            if (x) bidManager.seen(Row(314, z.price, null, rest - 30, true, z.stats, Sign.HAMMER, performTap = Spot(0, 0)), current.minusSeconds(30))
        }
        bidManager.entriesCounted(before)
        return bidManager
    }

    /** This is how far a swipe down really moves the list in My Biddings (1.5 = slides on with momentum). */
    var swipeFactorMine = 1.0

    /** My Biddings is scrolled down this far (pixels) – and this is where the list stands when opened. */
    var offsetMine = 0
    var offsetMineOnOpen = 0

    /** The red X opens a window the bot does not know (instead of removing the row). */
    var crossOpensWindow = false

    /** The red X does not work (row stays). */
    var crossHasNoEffect = false

    /**
     * Nov 23 (emulator runs 21 and 24): the list moved just before the tap on the red X – the next this-many X taps land
     * on a row in front (clock) and the game opens ITS Bid window instead (the X row stays).
     */
    var crossOpensBidding = 0

    /** The rows whose Bid window opened instead of the X (see [crossOpensBidding]). */
    val bidInsteadOfCross = ArrayList<SimRow>()

    /** After such a Bid window was closed: this many screenshots still show it (old screenshots in transit). */
    var oldBidAfterClose = 0
    private var oldBidRemaining = 0

    /** Does bidding again on an outbid bid (from My Biddings) need a free slot? (otherwise "-7") */
    var rebidNeedsSpace = false

    /** Taps while a foreign window was open (must stay empty). */
    val tapsInForeign = ArrayList<Spot>()

    /** Where the Bid window was opened from – the game goes back there afterwards. */
    private var bidOff = Place.MARKET

    /** For this many images after "Bid" the game shows the loading screen (golden star). */
    var loadingAfterBidding = 0
    private var loadingRest = 0

    private fun maxOffsetMine(): Int = max(0, MY_FIRST_TOP + (myList().size - 1) * 181 - 1020)

    /** Rows in My Biddings with top edge (fully visible: 365 to 1069). */
    private fun myVisible(): List<Pair<SimRow, Int>> {
        offsetMine = offsetMine.coerceIn(0, maxOffsetMine())
        return myList().mapIndexed { i, z -> z to MY_FIRST_TOP + i * 181 - offsetMine }.filter { it.second in 365..1069 }
    }

    /** Can the price fields be filled in (the app's text input)? */
    var inputWorks = true

    /** Secondary password: does the game ask for it, and is the saved one correct? */
    var passwordNeeded = false
    var passwordCorrect = true
    private var passwordOk = false

    /** Dec 3: the game asks for the secondary password again every time (it never stays verified). */
    var passwordForgotten = false

    var sg: Int? = 10_000

    /** Does the price go up while the Bid window opens (someone else bids)? */
    var priceJumpInWindow = 0

    /** Does someone outbid every bid right away? */
    var buyoutOutbid = false
    val bidPrices = ArrayList<Int>()
    val handledActions = ArrayList<String>()
    var lastInputOk = true
    private var latest: Screen? = null

    fun row(
        tier: String, price: Int, remainingSec: Long, vararg stats: Int, sign: Sign = Sign.NONE, withoutTime: Boolean = false,
        buyoutAmount: Int? = null,
    ): SimRow = SimRow(stats.toList(), price, current.plusSeconds(remainingSec), tier, sign, withoutTime, buyoutAmount).also {
        lists.getOrPut(tier) { ArrayList() } += it
    }

    // ---------- Nov 22: buyout and lost connection ----------

    /** Nov 22: the price in the rows of the bidding list is not readable. */
    var priceUnreadable = false

    /** What the Bid window shows as "Buyout Price" (e.g. misread). */
    var buyoutDisplay: (Int) -> Int? = { it }

    /** Is the "Buyout Price" button yellow (recognized) when the copy has a buyout? */
    var buyoutButtonYellow = true
    var afterBuyout = AfterBuyout.CONFIRM

    /** Dec 3: the amount the buyout confirm window shows (e.g. misread or not readable). */
    var buyoutAmountShown: (Int) -> Int? = { it }

    /** Dec 3: how often "Confirm" was tapped in the buyout confirm window. */
    var buyoutConfirmed = 0

    /** Dec 3: false = "Confirm" in the buyout confirm window does nothing (the window stays). */
    var buyoutConfirmWorks = true
    private var buyoutAfterPassword = false

    /**
     * Dec 3: after the secondary password that came after "Buyout Price": false = back to the Bid window, Buyout must be
     * tapped again (live test 1.70); true = straight to the confirm window.
     */
    var buyoutPasswordThenConfirm = false

    /** Copies on which the bot tapped "Buyout Price" (in order). */
    val buyoutTapped = ArrayList<SimRow>()
    var bought = 0

    /** Taps in the buyout confirm window other than "Confirm" (e.g. the red X). */
    val tapsAfterBuyout = ArrayList<Spot>()
    private var buyoutWindow = false

    /** "Lost connection": is the yellow Confirm button recognized? Where does the game go after Confirm? */
    var connectionButton = true
    var afterConfirm = Place.MARKET

    /** After Confirm: this many loading images, and are filter and sort order reset (like a new start of the auction house)? */
    var loadingAfterConfirm = 3
    var afterConfirmReset = true
    val confirmTappedAt = ArrayList<Instant>()

    /** Sort order cannot be changed (tap in the sort window does nothing). */
    var sortingStuck = false

    /** The text input reports "ok", but the field still contains the old value afterwards. */
    var inputHasNoEffect = false

    /** Someone outbids my bid: price +1, hammer, SG back. */
    fun doOutbid(z: SimRow) {
        sg = sg?.plus(z.price)
        z.price += 1
        z.sign = Sign.HAMMER
    }

    private fun list(): List<SimRow> {
        val lo = filterMin.toIntOrNull() ?: 0
        val hi = filterMax.toIntOrNull() ?: Int.MAX_VALUE
        val l = (lists[shownFilter] ?: emptyList()).filter { it.endAt.isAfter(current) && !it.bought && it.price in lo..hi }
        return when (sorting) {
            Sorting.RANK -> l.sortedBy { it.endAt } // Nov 9: ending soon at the top
            // Dec 1: "Buyout Price ↑" – rows without buyout ("--") at the end
            Sorting.BUYOUT -> l.sortedWith(compareBy({ it.buyoutAmount == null }, { it.buyoutAmount ?: 0 }))
            else -> l.sortedBy { it.price }
        }
    }

    private fun visible(): List<SimRow> = visibleWithTop().map { it.first }

    /** Visible rows with their top edge (reference pixels). */
    private fun visibleWithTop(): List<Pair<SimRow, Int>> =
        if (!pixelExact) {
            list().drop(topY).take(5).mapIndexed { i, z -> z to 314 + i * 181 }
        } else {
            // Like [Recognizer.cardsTop]: at most ~11 pixels cut off at the top, at the bottom top edge up to 1080.
            list().mapIndexed { i, z -> z to 314 + i * 181 - offset }.filter { it.second in 289..1080 }
        }

    // ---------- Nov 11: list pixel-exact (swipe path in pixels, rows can be half covered) ----------

    /** Scroll the list pixel-exact instead of always 3 whole rows. */
    var pixelExact = false

    /** The list is scrolled down this far (pixels). */
    var offset = 0

    /** This is how far a swipe really moves the list (1.0 = exactly the swipe path, 1.1 = with momentum). */
    var swipeFactor = 1.0

    /** The game "swallows" this many pixels at the start of every swipe. */
    var swipeDeadZone = 0

    /** For this many images after the swipe the list keeps sliding (by [slipPx] each). */
    var slideAfterImages = 0
    var slipPx = 40

    /** Nov 12 (field test 1.31): short swipes (below 300 pixels) move the list this many times as far (null = like long ones). */
    var swipeFactorShort: Double? = null

    /** Nov 12: only from this much finger travel does the list keep sliding after the finger is lifted. */
    var slipMinPull = 0

    /** Nov 12 (field test 1.33): the next big swipe moves the list this much further once (outlier). */
    var nextSwipeExtra = 0
    private var slipRest = 0
    private var slipDirection = 1

    /** Did the list still move on the last image? */
    var movedInLastImage = false
        private set

    /** Rows the bot tapped while the list was still sliding (must stay empty). */
    val tappedWhileSliding = ArrayList<Spot>()

    private fun maxOffset(): Int = max(0, 314 + (list().size - 1) * 181 - 1059)

    private fun toTop() {
        topY = 0
        offset = 0
        slipRest = 0
    }

    // ---------- Nov 11: "+" tap at the top (purchase buttons in the bar) ----------

    /** For this many images after "Confirm" the game still shows the Bid window that is closing by itself. */
    var bidWindowAfterConfirmImages = 0
    private var closingRest = 0

    /** Taps at the top in the bar (y < 150) that did NOT hit a real red X of an open window. */
    val topTapped = ArrayList<Spot>()

    /** The last image shown (for tests). */
    val lastImage: Screen? get() = latest

    private val menu = mapOf(
        GameButton.MENU_AUCTION_MARKET to Spot(321, 342),
        GameButton.MENU_BIDDER_MARKET to Spot(321, 427),
        GameButton.MENU_MY_BIDS to Spot(321, 488),
    )

    override fun readScreen(): Screen {
        if (loadingRest > 0) {
            loadingRest--
            return Screen(Place.LOADING).also { latest = it }
        }
        // Slow confirm window: the bid only goes through after [confirmDelayMs].
        confirmedUntil?.let { if (!current.isBefore(it)) { confirmedUntil = null; placeBid() } }
        movedInLastImage = false
        if (slipRest > 0) {
            slipRest--
            val before = offset
            offset = (offset + slipDirection * slipPx).coerceIn(0, maxOffset())
            movedInLastImage = offset != before
        }
        if (oldBidRemaining > 0 && place == Place.MY_BIDS) {
            // Nov 23: an old screenshot of the Bid window that was just closed (the game already shows My Biddings).
            oldBidRemaining--
            return Screen(
                Place.BID, currentBidValue = dialog?.price,
                buttons = mapOf(GameButton.BID to Spot(1641, 690), GameButton.CLOSE to Spot(2105, 108)),
            ).also { latest = it }
        }
        if (closingRest > 0 && place == Place.MARKET) {
            // The Bid window is closing: the image still shows it, but the game is already in the list.
            closingRest--
            return Screen(
                Place.BID, currentBidValue = dialog?.price,
                buttons = mapOf(GameButton.BID to Spot(1641, 690), GameButton.CLOSE to Spot(2105, 108)),
            ).also { latest = it }
        }
        return picture()
    }

    /** Nov 9 (field test 1.9): "Bidding successful …" lies over row 2 for this long after every bid (0 = never). */
    var successMessageMs = 0L

    /** The message lies over row 2 from the start and always (the bot has never seen the row free). */
    var messageAlways = false

    /** Until when the message lies over the list (set after every bid, in the test also by hand). */
    var successUntil: Instant? = null

    /** A tap on a row under the message does not get through (the Bid window does not open). */
    var viaMessageTapHasNoEffect = false

    /** How often the bot tapped a row under the message. */
    var viaMessageTapped = 0

    /** For this long after my bid the row still shows the old icon (e.g. the hammer). */
    var signDelayMs = 0L
    private var signOld: Triple<SimRow, Sign, Instant>? = null

    /** Like the real game: band from y 537 to 681 (reference phone) – covers row 2. */
    private val successMessage = Message(1224, yTop = 537, yBottom = 681)

    private fun picture(): Screen = when (place) {
        Place.MARKET -> {
            val notice = if (messageAlways || successUntil?.isAfter(current) == true) successMessage else null
            Screen(
            Place.MARKET,
            notice = notice,
            rows = visibleWithTop().map { (z, topY) ->
                val performTap = Spot(1356, topY + 60)
                if (notice != null && notice.covered(topY)) {
                    // Nothing is readable under the message – tapping still works (through the message).
                    Row(topY, null, null, null, false, listOf(null, null, null), Sign.NONE, false, null, performTap, covered = true)
                } else {
                    val rest = ((z.endAt.toEpochMilli() - current.toEpochMilli()) / 1000).toInt()
                    val old = signOld?.takeIf { it.first === z && it.third.isAfter(current) }
                    Row(
                        topY, if (priceUnreadable) null else z.price, z.buyoutAmount, if (z.withoutTime) null else rest, !z.withoutTime, z.stats,
                        old?.second ?: z.sign, false, z.tier.first(), performTap,
                    )
                }
            },
            sg = sg,
            sorting = sorting,
            buttons = menu + mapOf(
                GameButton.REFRESH to Spot(1688, 231), GameButton.SORT to Spot(1895, 231), GameButton.FILTER to Spot(2180, 231),
            ),
            swipePath = Spot(1356, 1080) to Spot(1356, 520),
            )
        }
        Place.FILTER -> Screen(
            Place.FILTER,
            filterFields = COPY_TYPES.mapIndexed { i, n -> FilterField(n, Spot(800 + i * 100, 285), n in selected) },
            filterMinDigitCount = filterMin.length,
            filterMaxDigitCount = filterMax.length,
            buttons = mapOf(GameButton.FILTER_OK to Spot(1547, 1018), GameButton.FILTER_MIN to Spot(1153, 584), GameButton.FILTER_MAX to Spot(1559, 584)),
        )
        Place.SORT -> Screen(
            Place.SORT,
            buttons = mapOf(
                GameButton.SORT_PRICE_ASC to Spot(1734, 381), GameButton.SORT_RANK_ASC to Spot(1734, 499),
                GameButton.SORT_BUYOUT_UP to Spot(1734, 615),
            ),
        )
        Place.BID -> Screen(
            Place.BID, currentBidValue = currentBidDisplay(dialog!!.price),
            notice = when {
                messageShort -> Message(messageWidth)
                toastUntil?.isAfter(current) == true -> Message(toastWidth)
                else -> null
            },
            buyoutPrice = dialog!!.buyoutAmount?.let(buyoutDisplay),
            // Nov 23 (review round 3): the bid field – Current Bid + 1, nothing readable under a band (as on the real images).
            bidField = if (messageShort || toastUntil?.isAfter(current) == true) null else bidFieldDisplay(dialog!!.price + 1),
            buttons = mapOf(GameButton.BID to Spot(1641, 690), GameButton.CLOSE to Spot(2105, 108)) +
                (if (dialog!!.buyoutAmount != null && buyoutButtonYellow) mapOf(GameButton.BUYOUT_PRICE to BUYOUT_BUTTON) else emptyMap()),
        )
        Place.CONFIRM -> Screen(
            Place.CONFIRM,
            confirmPrice = if (buyoutWindow) buyoutAmountShown(dialog!!.buyoutAmount!!) else confirmDisplay(dialog!!.price + 1),
            // Like the real window: Confirm and the red X (the bot deliberately does not know Cancel).
            buttons = mapOf(GameButton.CONFIRM to Spot(1528, 804), GameButton.CLOSE to Spot(1806, 301)),
        )
        Place.SECONDARY_PASSWORD -> Screen(
            Place.SECONDARY_PASSWORD, buttons = mapOf(GameButton.PASSWORD_FIELD to Spot(1356, 630), GameButton.PASSWORD_OK to Spot(1528, 804)),
        )
        // Like the game: my bids with remaining time, sorted by price, 4 fit on the screen.
        // Nov 11: in front = clock, outbid = red X at the top right (counts until it is pressed).
        Place.MY_BIDS -> Screen(
            Place.MY_BIDS,
            ongoingBids = if (counterReadable) biddingItems() else null,
            rows = myVisible().map { (z, topY) ->
                val rest = ((z.endAt.toEpochMilli() - current.toEpochMilli()) / 1000).toInt()
                val x = z.sign == Sign.HAMMER
                Row(
                    topY, z.price, null, rest, true, z.stats, if (x) Sign.NONE else Sign.CLOCK, x, z.tier.first(),
                    Spot(1356, topY + 60), crossPoint = if (x) Spot(2293, topY + 14) else null,
                )
            },
            sg = sg,
            noBids = biddingItems() == 0,
            buttons = menu + (GameButton.REFRESH to Spot(1976, 231)),
        )
        Place.CONNECTION_LOST -> Screen(
            Place.CONNECTION_LOST, buttons = if (connectionButton) mapOf(GameButton.CONFIRM to CONNECTION_CONFIRM) else emptyMap(),
        )
        else -> Screen.UNKNOWN
    }.also { latest = it }

    /** How many sequences (several actions without a screenshot in between) the bot sent. */
    var sequences = 0

    fun executeAction(a: Action) {
        handledActions += a.reason
        when (a) {
            is Action.Swipe -> if (place == Place.MY_BIDS) {
                val pull = a.from.y - a.toPoint.y
                offsetMine = (offsetMine + (if (pull > 0) (pull * swipeFactorMine).toInt() else pull)).coerceIn(0, maxOffsetMine())
            } else if (place == Place.MARKET) {
                if (pixelExact) {
                    val pull = a.from.y - a.toPoint.y // > 0: dragged up = further in the list
                    val factor = if (kotlin.math.abs(pull) < 300) (swipeFactorShort ?: swipeFactor) else swipeFactor
                    var amount = (max(0, kotlin.math.abs(pull) - swipeDeadZone) * factor).toInt()
                    if (pull >= 300) {
                        amount += nextSwipeExtra
                        nextSwipeExtra = 0
                    }
                    slipDirection = if (pull >= 0) 1 else -1
                    offset = (offset + slipDirection * amount).coerceIn(0, maxOffset())
                    slipRest = if (kotlin.math.abs(pull) >= slipMinPull) slideAfterImages else 0
                } else {
                    topY = min(topY + 3, max(0, list().size - 5))
                }
            }
            is Action.Tap -> performTap(a.point)
            is Action.EnterText -> {
                lastInputOk = inputWorks && place == Place.FILTER
                if (lastInputOk && !inputHasNoEffect) {
                    when (a.fieldRect) {
                        Spot(1153, 584) -> filterMin = a.text
                        Spot(1559, 584) -> filterMax = a.text
                    }
                }
            }
            is Action.EnterPassword -> lastInputOk = place == Place.SECONDARY_PASSWORD
            is Action.Series -> {
                sequences++
                // Like the app: one after the other, without a new image; result = did ALL inputs work?
                var allOk = true
                for (s in a.steps) {
                    executeAction(s)
                    if (s is Action.EnterText && !lastInputOk) allOk = false
                }
                lastInputOk = allOk
            }
        }
    }

    /**
     * Nov 9: after "Bid" there is usually NO confirm window any more – the bid counts right away and the game
     * goes to the list. true = old behavior with "Join the bidding? Cancel / Confirm".
     */
    var withConfirm = true

    /** After "Verify" the game goes straight to the list (the bid is placed with it) instead of back to the Bid window. */
    var passwordThenList = false

    /** The tap on "Bid" does nothing (window stays open, no bid). */
    var bidHasNoEffect = false

    /** The bid does not arrive: the window closes, but no icon appears on the row. */
    var bidGetsLost = false

    /** Width of the "-7" message (measured on the reference phone: 762). */
    var messageWidth = 762

    /** What the bot reads in the confirm window (field test 1.8: 59 was read as 8). */
    var confirmDisplay: (Int) -> Int? = { it }

    /** What the bot reads as "Current Bid". */
    var currentBidDisplay: (Int) -> Int? = { it }

    /** Nov 23 (review round 3): what the bid field of the Bid window shows (argument: Current Bid + 1; null = not readable). */
    var bidFieldDisplay: (Int) -> Int? = { it }

    /** The red X in the confirm window does not work. */
    var confirmXStuck = false

    /** Nov 9 (field test 1.8): after "Verify" briefly a message in the Bid window (this long, this wide). */
    var messageAfterVerifyMs = 0L
    var toastWidth = 762
    private var toastUntil: Instant? = null

    /** This often a short message comes when tapping "Bid" that is NOT the limit (bid does not go through). */
    var foreignMessageWhileBidding = 0

    /** After "Confirm" the confirm window stays for this long. */
    var confirmDelayMs = 0L
    private var confirmedUntil: Instant? = null

    /** Which rows the bot opened (values of the row, price in the list, when). */
    val opened = ArrayList<Triple<List<Int>, Int, Instant>>()

    /** Nov 11: rows whose red X the bot pressed, and taps in My Biddings that hit nothing. */
    val crossPressed = ArrayList<SimRow>()
    val wrongTapsMine = ArrayList<Spot>()

    /** Place a bid the way the game does (price +1, clock, SG gone). */
    private fun placeBid() {
        val d = dialog!!
        place = bidOff
        loadingRest = loadingAfterBidding
        if (bidGetsLost) return
        if (signDelayMs > 0) signOld = Triple(d, d.sign, current.plusMillis(signDelayMs))
        if (successMessageMs > 0) successUntil = current.plusMillis(successMessageMs)
        d.price += 1
        d.sign = Sign.CLOCK
        if (d !in myBidsImage) myBidsImage += d
        dismissed.remove(d) // bid again → back in My Biddings
        sg = sg?.minus(d.price)
        bidPrices += d.price
        if (buyoutOutbid) doOutbid(d)
    }

    private fun performTap(p: Spot) {
        val b = latest!!
        val button = b.buttons.entries.firstOrNull { it.value == p }?.key
        if (buyoutWindow && !(place == Place.CONFIRM && button == GameButton.CONFIRM)) tapsAfterBuyout += p
        // The purchase buttons ("+") are in the top bar. Only the X of a REALLY open Bid window is allowed there.
        if (p.y < 150 && !(place == Place.BID && button == GameButton.CLOSE)) topTapped += p
        if (place == Place.MARKET && movedInLastImage && b.rows.any { it.performTap == p }) tappedWhileSliding += p
        when (place) {
            Place.MARKET -> when (button) {
                GameButton.FILTER -> {
                    place = Place.FILTER
                    selected = filter?.let { mutableSetOf(it) } ?: mutableSetOf()
                }
                GameButton.SORT -> place = Place.SORT
                GameButton.REFRESH -> {
                    toTop()
                    shownFilter = filter
                }
                GameButton.MENU_MY_BIDS -> {
                    place = Place.MY_BIDS
                    offsetMine = offsetMineOnOpen
                }
                else -> {
                    val i = b.rows.indexOfFirst { it.performTap == p }
                    if (i >= 0 && b.rows[i].covered) viaMessageTapped++
                    if (i >= 0 && !(b.rows[i].covered && viaMessageTapHasNoEffect)) {
                        val z = visible()[i]
                        opened += Triple(z.stats, z.price, current)
                        dialog = z.also { it.price += priceJumpInWindow }
                        place = Place.BID
                    }
                }
            }
            Place.FILTER -> if (button == GameButton.FILTER_OK) {
                filter = selected.singleOrNull()
                if (!filterNeedsRefresh) shownFilter = filter
                toTop()
                place = Place.MARKET
            } else {
                val f = b.filterFields.first { it.point == p }
                if (!selected.remove(f.tier)) selected += f.tier
            }
            Place.SORT -> {
                if (!sortingStuck) {
                    when (button) {
                        GameButton.SORT_RANK_ASC -> sorting = Sorting.RANK
                        GameButton.SORT_PRICE_ASC -> sorting = Sorting.PRICE
                        GameButton.SORT_BUYOUT_UP -> sorting = Sorting.BUYOUT
                        else -> Unit
                    }
                }
                place = Place.MARKET
            }
            Place.BID -> when (button) {
                GameButton.BID -> when {
                    bidHasNoEffect -> Unit
                    foreignMessageWhileBidding > 0 -> {
                        foreignMessageWhileBidding--
                        messageShort = true
                    }
                    // Nov 11: bidding again on an own bid (not dismissed yet) already has its slot.
                    biddingItems() >= gameLimit && (rebidNeedsSpace || dialog !in myList()) -> messageShort = true
                    passwordNeeded && !passwordOk -> place = Place.SECONDARY_PASSWORD
                    withConfirm -> place = Place.CONFIRM
                    else -> placeBid()
                }
                GameButton.CLOSE -> {
                    place = bidOff
                    messageShort = false
                    if (dialog in bidInsteadOfCross) oldBidRemaining = oldBidAfterClose
                }
                GameButton.BUYOUT_PRICE -> {
                    val d = dialog!!
                    buyoutTapped += d
                    when (afterBuyout) {
                        AfterBuyout.BUY -> {
                            sg = sg?.minus(d.buyoutAmount!!)
                            d.bought = true
                            bought++
                            place = bidOff
                        }
                        // 29 Nov test: without a verified secondary password the game asks for it first.
                        AfterBuyout.CONFIRM -> if (passwordNeeded && !passwordOk) {
                            buyoutAfterPassword = true
                            place = Place.SECONDARY_PASSWORD
                        } else {
                            buyoutWindow = true
                            place = Place.CONFIRM
                        }
                        AfterBuyout.NOTHING -> Unit
                    }
                }
                else -> Unit
            }
            Place.CONNECTION_LOST -> if (button == GameButton.CONFIRM) {
                confirmTappedAt += current
                loadingRest = loadingAfterConfirm
                place = afterConfirm
                if (afterConfirmReset) {
                    filter = null
                    shownFilter = null
                    filterMin = "10"
                    filterMax = "99999999"
                    sorting = Sorting.PRICE
                    toTop()
                }
            } else {
                tapsInForeign += p
            }
            Place.SECONDARY_PASSWORD -> if (button == GameButton.PASSWORD_OK && passwordCorrect) {
                passwordOk = !passwordForgotten
                if (messageAfterVerifyMs > 0) toastUntil = current.plusMillis(messageAfterVerifyMs)
                when {
                    buyoutAfterPassword -> {
                        buyoutAfterPassword = false
                        if (buyoutPasswordThenConfirm) {
                            buyoutWindow = true
                            place = Place.CONFIRM
                        } else {
                            place = Place.BID
                        }
                    }
                    passwordThenList -> placeBid()
                    else -> place = Place.BID
                }
            }
            Place.CONFIRM -> when (button) {
                GameButton.CONFIRM -> if (buyoutWindow) {
                    val d = dialog!!
                    buyoutConfirmed++
                    if (!buyoutConfirmWorks) return
                    buyoutWindow = false
                    sg = sg?.minus(d.buyoutAmount!!)
                    d.bought = true
                    bought++
                    place = bidOff
                } else if (confirmDelayMs > 0) {
                    if (confirmedUntil == null) confirmedUntil = current.plusMillis(confirmDelayMs)
                } else {
                    placeBid()
                    closingRest = bidWindowAfterConfirmImages
                }
                GameButton.CLOSE -> if (!confirmXStuck) {
                    buyoutWindow = false
                    place = Place.BID
                }
                else -> Unit
            }
            Place.MY_BIDS -> when {
                button == GameButton.MENU_BIDDER_MARKET -> {
                    place = Place.MARKET
                    bidOff = Place.MARKET
                }
                button != null -> Unit
                else -> {
                    val zx = b.rows.indexOfFirst { it.crossPoint == p }
                    val zr = b.rows.indexOfFirst { it.performTap == p }
                    val sightView = myVisible()
                    when {
                        zx >= 0 && crossOpensBidding > 0 -> {
                            // The list moved: a row in front lies under the finger now – its Bid window opens.
                            crossOpensBidding--
                            val front = myList().firstOrNull { it.sign == Sign.CLOCK } ?: sightView[zx].first
                            bidInsteadOfCross += front
                            opened += Triple(front.stats, front.price, current)
                            dialog = front
                            bidOff = Place.MY_BIDS
                            place = Place.BID
                        }
                        zx >= 0 -> {
                            val z = sightView[zx].first
                            crossPressed += z
                            when {
                                crossOpensWindow -> place = Place.UNKNOWN
                                !crossHasNoEffect -> dismissed += z
                            }
                        }
                        zr >= 0 -> {
                            val z = sightView[zr].first
                            opened += Triple(z.stats, z.price, current)
                            dialog = z.also { it.price += priceJumpInWindow }
                            bidOff = Place.MY_BIDS
                            place = Place.BID
                        }
                        else -> wrongTapsMine += p
                    }
                }
            }
            Place.UNKNOWN -> tapsInForeign += p
            else -> Unit
        }
    }
}

/** Nov 22: where the fakegame shows the yellow "Buyout Price" button and the Confirm of "Lost connection". */
val BUYOUT_BUTTON = Spot(1641, 935)
val CONNECTION_CONFIRM = Spot(1356, 795)

class AuctionBotTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 8, 23, 0).atZone(BERLIN).toInstant()

    /** Nov 9: rule numbers = filter values (C- 10–20 → rows up to 20 SG, bid at most 21). */
    private val cMinus = SearchRule("C-", 10, 20, maxTimeLeftMin = 5)
    private val bMinus = SearchRule("B-", 10, 60, maxTimeLeftMin = 5)

    /** Lets the bot run [steps] times. Returns the last result. */
    private fun runSteps(
        bot: AuctionBot,
        game: GameFake,
        steps: Int,
        perStep: (before: Instant, messagePresent: Boolean, Outcome) -> Unit = { _, _, _ -> },
        deadline: (Outcome) -> Boolean = { false },
    ): Outcome {
        var e: Outcome = Outcome.Paused
        repeat(steps) {
            val before = game.current
            val messagePresent = game.place == Place.MARKET && (game.messageAlways || game.successUntil?.isAfter(before) == true)
            e = bot.step(game.current)
            perStep(before, messagePresent, e)
            when (val x = e) {
                is Outcome.Act -> {
                    game.executeAction(x.botAction)
                    val a = x.botAction
                    if (a is Action.EnterText || a is Action.EnterPassword || (a is Action.Series && a.hasInputs)) {
                        bot.inputResult(game.lastInputOk)
                    }
                    game.current = game.current.plusMillis(x.nextStepMs)
                }
                is Outcome.Wait -> game.current = game.current.plusMillis(x.ms)
                is Outcome.Unsure -> game.current = game.current.plusMillis(x.ms)
                is Outcome.Done -> return x
                Outcome.Paused -> game.current = game.current.plusSeconds(1)
            }
            if (deadline(e)) return e
        }
        return e
    }

    @Test
    fun `whole flow - filter with price fields, sort order Awakened Tier, ending soon up to max price plus 1`() {
        val game = GameFake(start)
        game.row("C-", 10, 7000, 1, 1, 1) // still runs for almost 2 hours → do not bid
        game.row("C-", 26, 60, 6, 6, 6) // too expensive – the game's filter does not even show it
        game.row("C-", 19, 100, 3, 3, 3)
        game.row("C-", 12, 6000, 2, 2, 2)
        game.row("C-", 17, 90, 5, 5, 5)
        game.row("C-", 20, 200, 4, 4, 4)
        game.row("B-", 55, 60, 9, 9, 9)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })

        runSteps(bot, game, 120) { game.bidPrices.size >= 3 && game.place == Place.MARKET }

        assertEquals("C-", game.filter, "filter switched to C-")
        assertEquals("10", game.filterMin, "left price field")
        assertEquals("20", game.filterMax, "right price field (instead of 99999999)")
        assertEquals(Sorting.RANK, game.sorting, "sorted by Awakened Tier ↑")
        assertEquals(listOf(18, 20, 21), game.bidPrices, "17→18, 19→20, 20→21 (row at 20 = max price → bid 21)")
        assertEquals(3, bot.bids.placedBids)
        assertTrue(log.any { it.contains("Filter set to C-") })
        assertTrue(game.handledActions.none { it.contains("Buyout", ignoreCase = true) }, "never Buyout")
    }

    @Test
    fun `after bidding only later ending ones at the top - refresh instead of swiping on`() {
        val game = GameFake(start)
        game.row("C-", 15, 60, 1, 1, 1)
        for (i in 2..9) game.row("C-", 10 + i, 3000L + i, i, i, i) // only end in 50 minutes
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 120) { it is Outcome.Act && it.botAction.reason.contains("refresh") && game.bidPrices.isNotEmpty() }
        assertEquals(listOf(16), game.bidPrices)
        assertEquals(0, game.handledActions.count { it == "further down" }, "no swiping needed")
    }

    @Test
    fun `end of list - first swipe through, then refresh and start over at the top`() {
        val game = GameFake(start)
        // All end soon, but I am in front everywhere (clock) – there is nothing to do.
        for (i in 1..9) game.row("C-", 10 + i, 100L + i, i, i, i, sign = Sign.CLOCK)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 120) { it is Outcome.Act && it.botAction.reason.contains("round over") }
        // Nov 11 (field test 1.20): the first swipe of a run measures first ("further down (measure first)").
        assertTrue(game.handledActions.count { it.startsWith("further down") } >= 2, "first swipe through the list")
        assertTrue(game.handledActions.last().contains("refresh"))
        assertEquals(0, game.topY)
        assertTrue(game.bidPrices.isEmpty())
    }

    @Test
    fun `price fields cannot be filled in - go on, the bot checks the prices itself`() {
        val game = GameFake(start)
        game.inputWorks = false
        game.row("C-", 26, 60, 6, 6, 6) // too expensive – the game's filter lets it through (99999999)
        game.row("C-", 18, 90, 5, 5, 5)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 120) { game.bidPrices.isNotEmpty() }
        assertEquals(false, bot.priceFieldsWork)
        assertTrue(log.any { it.contains("cannot be filled in") })
        assertEquals(listOf(19), game.bidPrices, "only the row up to 20, not the one for 26")
    }

    @Test
    fun `list still shows the old rank after Confirm - refreshing helps`() {
        val game = GameFake(start)
        game.filterNeedsRefresh = true
        // Before, C was set (purple badge); B- is wanted (green badge).
        game.row("C", 15, 60, 7, 7, 7)
        game.row("B-", 40, 60, 1, 1, 1)
        val bot = AuctionBot(listOf(bMinus), StopCondition(), game)
        runSteps(bot, game, 120) { game.bidPrices.isNotEmpty() }
        assertTrue(game.handledActions.any { it.contains("list still shows") && it.contains("refresh") })
        assertEquals(listOf(41), game.bidPrices)
    }

    @Test
    fun `input reports ok, but the field still says 99999999 - check prices ourselves`() {
        val game = GameFake(start)
        game.inputHasNoEffect = true
        game.row("C-", 26, 60, 6, 6, 6)
        game.row("C-", 18, 90, 5, 5, 5)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 120) { game.bidPrices.isNotEmpty() }
        assertEquals(false, bot.priceFieldsWork)
        assertTrue(log.any { it.contains("characters instead of") })
        assertEquals(listOf(19), game.bidPrices)
    }

    @Test
    fun `rows without remaining time (auction over) are skipped`() {
        val game = GameFake(start)
        game.row("C-", 12, 30, 1, 1, 1, withoutTime = true)
        game.row("C-", 14, 40, 2, 2, 2, withoutTime = true)
        game.row("C-", 16, 90, 3, 3, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 120) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(17), game.bidPrices, "only the row with remaining time")
    }

    @Test
    fun `sort order cannot be changed - try at most twice, then bid anyway`() {
        val game = GameFake(start)
        game.sortingStuck = true
        game.row("C-", 16, 90, 3, 3, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 120) { game.bidPrices.isNotEmpty() }
        assertEquals(2, game.handledActions.count { it.contains("sort order to Awakened Tier") })
        assertEquals(listOf(17), game.bidPrices)
    }

    @Test
    fun `connection lost - stop right away, tap nothing, screen off`() {
        val game = GameFake(start)
        game.row("C-", 15, 100, 1, 1, 1)
        // Nov 22: 0 reconnects = the behaviour before (stop at once).
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, maxReconnects = 0)
        runSteps(bot, game, 3) // bot has started (filter opened …)
        val before = game.handledActions.size
        game.place = Place.CONNECTION_LOST
        val e = runSteps(bot, game, 10)
        assertEquals(Outcome.Done(StopReason.CONNECTION_LOST), e)
        assertEquals(before, game.handledActions.size, "no more tapping")
        assertTrue(StopReason.CONNECTION_LOST.locks)
        assertEquals("Lost connection to the game – bot stopped", StopReason.CONNECTION_LOST.text)
    }

    @Test
    fun `unknown screen - never tap, just wait`() {
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { Screen.UNKNOWN })
        repeat(20) {
            val e = bot.step(start.plusSeconds(it * 2L))
            assertFalse(e is Outcome.Act, "no tapping on an unknown image")
        }
    }

    @Test
    fun `button not recognized - do not tap`() {
        // Bidding list without a recognized filter button → uncertain instead of tapping somewhere.
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { Screen(Place.MARKET, sg = 100) })
        val e = bot.step(start)
        assertTrue(e is Outcome.Unsure, "$e")
    }

    @Test
    fun `price in the Bid window went up - close the window instead of bidding too much`() {
        val game = GameFake(start)
        game.row("C-", 19, 100, 1, 2, 3)
        game.priceJumpInWindow = 5 // the window then shows 24 > 20
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 60)
        assertTrue(game.bidPrices.isEmpty(), "nothing bid")
        assertTrue(game.handledActions.any { it.contains("too expensive") })
    }

    @Test
    fun `clock = I am in front - do not bid again`() {
        val game = GameFake(start)
        game.row("C-", 19, 100, 1, 2, 3, sign = Sign.CLOCK)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 40)
        assertTrue(game.bidPrices.isEmpty())
    }

    @Test
    fun `hammer = outbid - bid again up to max price plus 1`() {
        val game = GameFake(start)
        game.row("C-", 20, 100, 1, 2, 3, sign = Sign.HAMMER)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 60) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(21), game.bidPrices)
    }

    @Test
    fun `status -7 in the Bid window = 50 bids - My Biddings once, wait, then go on`() {
        val game = GameFake(start)
        game.row("C-", 18, 280, 1, 2, 3)
        game.ongoingBids = 50 // 50 bids by hand – the bot placed none of them itself (no remaining times)
        game.gameLimit = 50
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 400) { bot.bids.limitReported }
        assertTrue(bot.bids.limitReported, "limit recognized")
        assertTrue(game.handledActions.any { it == "close Bid window (limit)" }, game.handledActions.joinToString("\n"))
        // Nov 9 (field test 1.10/1.11): now – and only now – open My Biddings.
        runSteps(bot, game, 80) { bot.bids.bidAgainFrom != null && game.place == Place.MARKET }
        assertEquals(1, game.handledActions.count { it.startsWith("My Biddings") }, game.handledActions.joinToString("\n"))
        assertTrue(log.any { it.contains("no remaining time readable") && it.contains("bidding again from") }, log.joinToString("\n"))
        val fromPos = bot.bids.bidAgainFrom!!
        val waitAction = java.time.Duration.between(game.current, fromPos).toMillis()
        // Nov 23 (review round 3): the tap back to the Bidding Market waits for the 5 s gap after the tap on My Biddings
        // (both load a list) – the 60 s count from the decision in My Biddings, so a few seconds of them are already over.
        assertTrue(waitAction in 54_000..60_000, "without remaining time: wait 60 s ($waitAction ms)")
        // Until then open nothing and do not bid.
        val before = game.opened.size
        runSteps(bot, game, 400) { !game.current.isBefore(fromPos.minusSeconds(1)) }
        assertEquals(before, game.opened.size, "no row opened during the waiting time")
        // Auctions end → room again: after the waiting time it goes on.
        game.ongoingBids = 30
        runSteps(bot, game, 80) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(19), game.bidPrices)
        assertFalse(game.opened.drop(before).any { it.third.isBefore(fromPos) }, "not before the waiting time")
        // Nov 11: our own count was still at 50 – after the waiting time a short look into My Biddings
        // (now 30, still room), then bid.
        assertEquals(2, game.handledActions.count { it.startsWith("My Biddings") }, game.handledActions.joinToString("\n"))
        assertTrue(log.any { it.contains("30 bids running") && it.contains("still room, no cleanup needed") }, log.joinToString("\n"))
    }

    @Test
    fun `after -7 wait until the earliest end from My Biddings plus 5 s`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.gameLimit = 5 // here the game only allows 5 bids at the same time
        game.counterReadable = false // counter unreadable, My Biddings full (4 rows) → only the remaining times count
        game.row("C-", 15, 100, 1, 1, 1) // ends first (after 100 s)
        game.row("C-", 16, 160, 2, 2, 2)
        game.row("C-", 17, 170, 3, 3, 3)
        game.row("C-", 18, 180, 4, 4, 4)
        game.row("C-", 19, 190, 5, 5, 5)
        game.row("C-", 14, 280, 6, 6, 6)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 400) { bot.bids.bidAgainFrom != null && game.place == Place.MARKET }
        assertEquals(listOf(16, 17, 18, 19, 20), game.bidPrices, "five bids, the sixth got -7")
        assertEquals(1, game.handledActions.count { it.startsWith("My Biddings") }, game.handledActions.joinToString("\n"))
        val fromPos = bot.bids.bidAgainFrom!!
        // Earliest end = copy 1 (start + 100 s), plus 5 s.
        assertTrue(!fromPos.isBefore(start.plusSeconds(104)) && !fromPos.isAfter(start.plusSeconds(105)), "$fromPos\n" + log.joinToString("\n"))
        assertTrue(log.any { it.contains("first bid ends at") }, log.joinToString("\n"))
        val openedBefore = game.opened.size
        runSteps(bot, game, 600) { game.bidPrices.size >= 6 }
        assertEquals(listOf(16, 17, 18, 19, 20, 15), game.bidPrices, "after copy 1 ended there is room again")
        assertTrue(game.opened.drop(openedBefore).all { !it.third.isBefore(fromPos) }, "only opened again after the waiting time")
        val sixth = game.opened.last().third
        assertTrue(java.time.Duration.between(fromPos, sixth).toMillis() < 3000, "the same copy tried again right after the waiting time")
        assertEquals(1, game.handledActions.count { it.startsWith("My Biddings") }, log.joinToString("\n") + "\n---\n" + game.handledActions.joinToString("\n"))
    }

    @Test
    fun `after -7 wait at most 2 minutes in one go`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.gameLimit = 1
        game.counterReadable = false
        game.row("C-", 15, 500, 1, 1, 1) // my bid – only ends in a good 8 minutes
        game.row("C-", 16, 520, 2, 2, 2)
        val bot = AuctionBot(listOf(cMinus.copy(maxTimeLeftMin = 15)), StopCondition(), game)
        runSteps(bot, game, 400) { bot.bids.bidAgainFrom != null }
        val fromPos = bot.bids.bidAgainFrom!!
        val waitAction = java.time.Duration.between(game.current, fromPos).toMillis()
        // Nov 11: if cleaning up freed nothing – about 2 minutes until the next attempt (before: 5).
        assertTrue(waitAction in 119_000..120_000, "at most 2 minutes in one go ($waitAction ms)")
    }

    @Test
    fun `never My Biddings without -7 - not at the start, not after minutes, not even with many own bids`() {
        val game = GameFake(start)
        game.withConfirm = false
        for (i in 1..12) game.row("C-", 10 + (i % 8), 30L + i * 40, i, i, i)
        game.ongoingBids = 30
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 1500) { java.time.Duration.between(start, game.current).toMinutes() >= 12 }
        assertTrue(game.bidPrices.size >= 5, "bids were placed: ${game.bidPrices}")
        assertTrue(game.handledActions.none { it.startsWith("My Biddings") }, game.handledActions.filter { it.startsWith("My") }.toString())
        assertFalse(bot.bids.limitReported)
    }

    @Test
    fun `second rule - filter to B- after two empty passes`() {
        val game = GameFake(start)
        game.row("C-", 30, 100, 1, 1, 1) // too expensive for C- (filter hides it)
        game.row("B-", 55, 100, 2, 2, 2)
        val bot = AuctionBot(listOf(cMinus, bMinus), StopCondition(), game)
        runSteps(bot, game, 150) { game.bidPrices.isNotEmpty() }
        assertEquals("B-", game.filter)
        assertEquals("60", game.filterMax)
        assertEquals(listOf(56), game.bidPrices)
    }

    @Test
    fun `outbid 5 times in a row - other rank`() {
        val game = GameFake(start)
        game.buyoutOutbid = true
        for (i in 1..6) game.row("C-", 11, 200L + i, i, i, i)
        game.row("B-", 40, 100, 9, 9, 9)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus, bMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 300) { game.filter == "B-" }
        assertEquals("B-", game.filter)
        assertTrue(log.any { it.contains("times in a row") })
    }

    @Test
    fun `secondary password - enter it, Verify, then bidding goes on`() {
        val game = GameFake(start)
        game.passwordNeeded = true
        game.row("C-", 15, 100, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, hasSecondaryPassword = true)
        runSteps(bot, game, 80) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(16), game.bidPrices)
        assertTrue(game.handledActions.contains("enter secondary password"))
        assertTrue(game.handledActions.contains("Verify"))
        assertTrue(game.handledActions.none { it.contains("Forgot", ignoreCase = true) })
    }

    @Test
    fun `secondary password missing - wait with a hint, do not bid`() {
        val game = GameFake(start)
        game.passwordNeeded = true
        game.row("C-", 15, 200, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, hasSecondaryPassword = false)
        runSteps(bot, game, 60) { bot.passwordMissing }
        assertTrue(bot.passwordMissing)
        assertTrue(game.bidPrices.isEmpty())
    }

    @Test
    fun `secondary password wrong - try once, then stop`() {
        val game = GameFake(start)
        game.passwordNeeded = true
        game.passwordCorrect = false
        game.row("C-", 15, 200, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, hasSecondaryPassword = true)
        val e = runSteps(bot, game, 100)
        assertEquals(Outcome.Done(StopReason.SECONDARY_PASSWORD_WRONG), e)
        assertEquals(1, game.handledActions.count { it == "Verify" }, "do not try several times")
    }

    @Test
    fun `too little SG - do not bid, wait`() {
        val game = GameFake(start)
        game.sg = 5
        game.row("C-", 15, 200, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 60) { bot.tooLittleSg }
        assertTrue(bot.tooLittleSg)
        assertTrue(game.bidPrices.isEmpty())
    }

    // ---------------- SG budget (Nov 9) ----------------

    @Test
    fun `budget - a bid that would exceed it is not placed`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 19, 100, 1, 1, 1)
        game.row("C-", 19, 120, 2, 2, 2)
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 30), game)
        runSteps(bot, game, 150)
        assertEquals(listOf(20), game.bidPrices, "second bid (20) would plan 40 > 30")
        assertEquals(1000, bot.startSg)
        assertTrue(bot.budgetPlanned)
    }

    @Test
    fun `budget - refund after being outbid makes room again`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 100, 1, 1, 1)
        game.row("C-", 15, 150, 2, 2, 2)
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 20), game)
        runSteps(bot, game, 80) { game.bidPrices.size == 1 && game.place == Place.MARKET }
        assertEquals(listOf(16), game.bidPrices)
        runSteps(bot, game, 10)
        assertEquals(1, game.bidPrices.size, "budget planned (4 left)")
        // Someone outbids → 16 SG back → room again.
        game.doOutbid(game.lists["C-"]!!.first())
        runSteps(bot, game, 80) { game.bidPrices.size >= 2 }
        assertEquals(2, game.bidPrices.size)
    }

    @Test
    fun `budget - SG not readable - never bid`() {
        val game = GameFake(start)
        game.sg = null
        game.row("C-", 15, 100, 1, 1, 1)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 500), game, logger = { log += it })
        runSteps(bot, game, 60)
        assertTrue(game.bidPrices.isEmpty())
        assertTrue(log.any { it.contains("not readable") })
    }

    @Test
    fun `budget - done only when no bids are running any more`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 60, 1, 1, 1)
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 20), game)
        runSteps(bot, game, 60) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        val interim = runSteps(bot, game, 5)
        assertFalse(interim is Outcome.Done, "bid still running → wait")
        val e = runSteps(bot, game, 200)
        assertEquals(Outcome.Done(StopReason.BUDGET_REACHED), e)
        assertTrue(StopReason.BUDGET_REACHED.locks, "screen off afterwards")
    }

    // Nov 23 (review: "the SG budget can grow"): the budget counts what this run spends, net – a higher balance never adds to it.

    @Test
    fun `budget - SG topped up during the run do not add to the budget`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 19, 100, 1, 1, 1)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 30), game, logger = { log += it })
        runSteps(bot, game, 80) { game.bidPrices.size == 1 && game.place == Place.MARKET }
        assertEquals(listOf(20), game.bidPrices)
        // The player buys 1000 SG in the shop, a new copy appears. Before: budget 30 − (1000 − 1980) = 1010 SG left.
        game.sg = game.sg!! + 1000
        game.row("C-", 19, 120, 2, 2, 2)
        runSteps(bot, game, 150)
        assertEquals(listOf(20), game.bidPrices, "20 of 30 SG spent – the next bid (20) does not fit, top-up or not")
        assertTrue(bot.budgetPlanned)
        assertEquals(20, bot.sgPlanned, "shown: 20 of 30 SG")
        assertEquals(2000, bot.startSg, "start raised by the 1000 SG that came in (balance 1980 + 20 in the running bid)")
        assertTrue(
            log.any { it == "SG balance 1980 is above the start (1000) – SG came in from outside, the budget still counts only what this run spends (start now 2000)" },
            log.joinToString("\n"),
        )
    }

    @Test
    fun `budget - start balance misread (a digit lost, the same twice) does not add to the budget`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 19, 100, 1, 1, 1)
        game.row("C-", 19, 120, 2, 2, 2)
        var bot: AuctionBot? = null
        var after = 2
        // Until the bot has taken its start balance (and two images more), the SG display reads "100" instead of "1000".
        val reader = ScreenReader {
            val b = game.readScreen()
            val sg = b.sg
            if (sg != null && (bot?.startSg == null || after-- > 0)) b.copy(sg = sg / 10) else b
        }
        val log = ArrayList<String>()
        bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 30), reader, logger = { log += it })
        runSteps(bot, game, 250)
        // Before: budget 30 − (100 − 980) = 910 SG left – both copies.
        assertEquals(listOf(20), game.bidPrices, log.joinToString("\n"))
        assertEquals(1000, bot.startSg, "the real start (balance + the bid placed meanwhile)")
        assertTrue(log.any { it.startsWith("SG at start: 100 ") }, log.joinToString("\n"))
        assertTrue(log.any { it.startsWith("SG balance") && it.contains("is above the start (100)") }, log.joinToString("\n"))
    }

    @Test
    fun `budget - normal run - outbid bids give their SG back, the budget is used up net, then stop`() {
        val game = GameFake(start)
        game.sg = 1000
        game.row("C-", 15, 200, 1, 1, 1)
        game.row("C-", 15, 210, 2, 2, 2)
        game.row("C-", 15, 220, 3, 3, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 40), game)
        runSteps(bot, game, 120) { game.bidPrices.size == 2 && game.place == Place.MARKET }
        assertEquals(listOf(16, 16), game.bidPrices, "32 of 40 – the third (16) does not fit")
        runSteps(bot, game, 6)
        assertEquals(2, game.bidPrices.size)
        assertTrue(bot.budgetPlanned)
        // Outbid on the first one (now 17): its 16 SG come back (net 16 spent) → room again: the bot bids again on it (18).
        game.doOutbid(game.lists["C-"]!!.first())
        runSteps(bot, game, 120) { game.bidPrices.size >= 3 }
        assertEquals(listOf(16, 16, 18), game.bidPrices)
        assertEquals(34, bot.sgPlanned)
        // When the auctions are over: 2 copies bought for 34 SG, 6 left – less than the cheapest bid → budget used up.
        val e = runSteps(bot, game, 600)
        assertEquals(Outcome.Done(StopReason.BUDGET_REACHED), e)
        assertEquals(2, bot.bids.boughtCopies)
        assertEquals(966, game.sg)
    }

    @Test
    fun `budget - start SG is kept after a restart within the same run`() {
        val game = GameFake(start)
        game.sg = 990 // 10 SG were already planned before the restart
        game.row("C-", 19, 100, 1, 1, 1)
        game.row("C-", 19, 120, 2, 2, 2)
        val bot = AuctionBot(listOf(cMinus), StopCondition(sgBudget = 30), game, startSg = 1000)
        runSteps(bot, game, 150)
        assertEquals(listOf(20), game.bidPrices, "20 left → only one bid of 20")
        assertEquals(1000, bot.startSg)
    }

    @Test
    fun `goal reached - auction over and last in front - stop with screen off`() {
        val game = GameFake(start)
        game.row("C-", 19, 60, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(goalCopies = 1), game)
        val e = runSteps(bot, game, 400)
        assertEquals(Outcome.Done(StopReason.GOAL_REACHED), e)
        assertEquals(1, bot.bids.boughtCopies)
        assertEquals(20L, bot.bids.spentSg)
    }

    @Test
    fun `nothing recognized for too long - stop without screen off`() {
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { Screen.UNKNOWN }, pace = Pace(maxUnknownInRow = 3))
        var e: Outcome = Outcome.Paused
        repeat(5) { e = bot.step(start) }
        assertEquals(Outcome.Done(StopReason.NOTHING_RECOGNIZED), e)
    }

    @Test
    fun `no rule for the filter - stop right away`() {
        val bot = AuctionBot(listOf(SearchRule("D", 1, 5)), StopCondition(), { Screen.UNKNOWN })
        assertEquals(Outcome.Done(StopReason.NO_RULE), bot.step(start))
    }

    @Test
    fun `foreign confirm window is closed with the red X, never with Cancel`() {
        val reader = ScreenReader {
            Screen(Place.CONFIRM, confirmPrice = 99, buttons = mapOf(GameButton.CLOSE to Spot(1806, 301), GameButton.CONFIRM to Spot(1528, 804)))
        }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        val e = bot.step(start)
        assertEquals(Spot(1806, 301), ((e as Outcome.Act).botAction as Action.Tap).point)
    }

    // ---------------- Nov 9 (field test 1.7): bidding without a confirm window, speed ----------------

    @Test
    fun `without a confirm window - bid counts, and the clock on the row confirms it`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 100, 1, 2, 3)
        game.row("C-", 17, 110, 4, 5, 6)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 120) { game.bidPrices.size >= 2 && log.count { it.startsWith("Bid arrived") } >= 2 }
        assertEquals(listOf(16, 18), game.bidPrices)
        assertEquals(2, bot.bids.placedBids)
        assertTrue(log.count { it.contains("without confirm window") } == 2, log.joinToString("\n"))
        assertEquals(2, log.count { it.startsWith("Bid arrived: clock") }, log.joinToString("\n"))
        assertTrue(game.handledActions.none { it.startsWith("Confirm") })
    }

    @Test
    fun `bid does not arrive (no icon on the row) - does not count`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.bidGetsLost = true
        game.row("C-", 15, 200, 1, 2, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 120) { log.any { it.contains("did NOT arrive") } }
        assertTrue(log.any { it.contains("did NOT arrive") }, log.joinToString("\n"))
        assertEquals(0, bot.bids.placedBids, "does not count")
        assertEquals(0, bot.bids.openBids(), "not remembered as a running bid")
        assertEquals(0, bot.bids.ongoing)
    }

    @Test
    fun `Bid tap does nothing - close the window after a short time, bid does not count`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.bidHasNoEffect = true
        game.row("C-", 15, 200, 1, 2, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 80) { game.handledActions.lastOrNull()?.startsWith("close Bid window") == true }
        assertEquals("close Bid window (Bid had no effect)", game.handledActions.last())
        assertTrue(log.any { it.contains("still open") })
        assertEquals(0, bot.bids.placedBids)
        assertTrue(game.bidPrices.isEmpty())
    }

    /**
     * Dec 3 (long runs, rate limit / pop-ups): "Bid" has no effect and while the bot waits for the window, a pop-up covers
     * the game for 15 s. That time does not count as "window does not close" (like a loading screen): afterwards the window
     * is closed as usual – before, the bot stopped with "A window did not close".
     */
    @Test
    fun `Bid tap does nothing, a pop-up for 15 s while waiting - no stop, the window is closed afterwards`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.bidHasNoEffect = true
        game.row("C-", 15, 200, 1, 2, 3)
        var popupFrom: Instant? = null
        val log = ArrayList<String>()
        val reader = ScreenReader {
            val fromPos = popupFrom
            if (fromPos != null && !game.current.isBefore(fromPos) && game.current.isBefore(fromPos.plusSeconds(15))) Screen.UNKNOWN else game.readScreen()
        }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader, logger = { log += it })
        val e = runSteps(bot, game, 200, perStep = { _, _, x ->
            if (popupFrom == null && x is Outcome.Act && x.botAction.reason.startsWith("Bid for ")) popupFrom = game.current.plusSeconds(5)
        }) { game.handledActions.lastOrNull()?.startsWith("close Bid window") == true }
        assertTrue(e !is Outcome.Done, log.takeLast(10).toString())
        assertTrue(popupFrom != null)
        assertEquals("close Bid window (Bid had no effect)", game.handledActions.last(), log.takeLast(10).toString())
        assertTrue(game.bidPrices.isEmpty())
    }

    @Test
    fun `secondary password, then the list right away - bid counts without a second Bid`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.passwordNeeded = true
        game.passwordThenList = true
        game.row("C-", 15, 100, 1, 2, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, hasSecondaryPassword = true, logger = { log += it })
        runSteps(bot, game, 80) { log.any { it.startsWith("Bid arrived") } }
        assertEquals(listOf(16), game.bidPrices)
        assertEquals(1, bot.bids.placedBids)
        assertTrue(log.any { it.contains("after the secondary password") }, log.joinToString("\n"))
        assertEquals(1, game.handledActions.count { it.startsWith("Bid for") }, "Bid only once")
    }

    @Test
    fun `secondary password, then the Bid window again - Bid once more, exactly one bid`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.passwordNeeded = true
        game.row("C-", 15, 100, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, hasSecondaryPassword = true)
        runSteps(bot, game, 80) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        runSteps(bot, game, 10)
        assertEquals(listOf(16), game.bidPrices)
        assertEquals(1, bot.bids.placedBids)
        assertEquals(2, game.handledActions.count { it.startsWith("Bid for") }, "before and after the password")
    }

    @Test
    fun `after the password Current Bid is already at my bid - do NOT bid again`() {
        // After the password the Bid window already shows 16 (my bid) → close instead of outbidding myself.
        val screens = ArrayDeque(
            listOf(
                Screen(Place.SECONDARY_PASSWORD, buttons = mapOf(GameButton.PASSWORD_FIELD to Spot(1356, 630), GameButton.PASSWORD_OK to Spot(1528, 804))),
                Screen(Place.SECONDARY_PASSWORD, buttons = mapOf(GameButton.PASSWORD_FIELD to Spot(1356, 630), GameButton.PASSWORD_OK to Spot(1528, 804))),
                Screen(Place.BID, currentBidValue = 16, buttons = mapOf(GameButton.BID to Spot(1641, 681), GameButton.CLOSE to Spot(2105, 108))),
                Screen(Place.BID, currentBidValue = 16, buttons = mapOf(GameButton.BID to Spot(1641, 681), GameButton.CLOSE to Spot(2105, 108))),
                Screen(Place.BID, currentBidValue = 16, buttons = mapOf(GameButton.BID to Spot(1641, 681), GameButton.CLOSE to Spot(2105, 108))),
                Screen(Place.BID, currentBidValue = 16, buttons = mapOf(GameButton.BID to Spot(1641, 681), GameButton.CLOSE to Spot(2105, 108))),
                Screen(Place.BID, currentBidValue = 16, buttons = mapOf(GameButton.BID to Spot(1641, 681), GameButton.CLOSE to Spot(2105, 108))),
            ),
        )
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 100, 1, 2, 3)
        var real = true
        val reader = ScreenReader { if (real) game.readScreen() else screens.removeFirst() }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader, hasSecondaryPassword = true)
        // Until "Bid" is tapped, with the fake; then the prepared images.
        runSteps(bot, game, 60) { it is Outcome.Act && it.botAction.reason.startsWith("Bid for") }
        real = false
        val pw = bot.step(game.current) as Outcome.Act
        assertTrue(pw.botAction is Action.EnterPassword)
        bot.inputResult(true)
        assertEquals("Verify", (bot.step(game.current) as Outcome.Act).botAction.reason)
        // Nov 11: first image after the password window → first wait for a second image (the X is at the top).
        assertTrue(bot.step(game.current.plusSeconds(1)) is Outcome.Wait)
        // Nov 11 (long run: "+" tap): the bid is in – the window usually closes by itself. Wait first …
        val w = bot.step(game.current.plusMillis(1300))
        assertTrue(w is Outcome.Wait && w.reason.contains("by itself"), "$w")
        assertEquals(1, bot.bids.placedBids)
        assertTrue(bot.step(game.current.plusMillis(2500)) is Outcome.Wait, "not the X yet")
        // … and only if it is still open after 10 s (Nov 11, review: slow network), close it with the red X
        // (never Bid again).
        assertTrue(bot.step(game.current.plusMillis(9000)) is Outcome.Wait, "not the X yet after 9 s")
        val e = bot.step(game.current.plusMillis(10_500)) as Outcome.Act
        assertEquals(Spot(2105, 108), (e.botAction as Action.Tap).point, "close, do not Bid again")
        assertEquals(1, bot.bids.placedBids)
    }

    @Test
    fun `Bid window without a found Bid button - never tap anywhere, then close`() {
        val game = GameFake(start)
        game.row("C-", 15, 100, 1, 2, 3)
        var withoutButton = false
        val reader = ScreenReader {
            val s = game.readScreen()
            if (withoutButton && s.place == Place.BID) s.copy(buttons = s.buttons - GameButton.BID) else s
        }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        runSteps(bot, game, 60) { game.place == Place.BID }
        withoutButton = true
        val results = ArrayList<Outcome>()
        runSteps(bot, game, 30) { results += it; game.place == Place.MARKET }
        assertTrue(game.handledActions.none { it.startsWith("Bid for") }, "never Bid without a found button")
        assertTrue(results.any { it is Outcome.Unsure }, "wait first")
        assertTrue(game.handledActions.last().contains("Bid button not found"))
    }

    @Test
    fun `filter in one go - one sequence for rank and both price fields, then Confirm once`() {
        val game = GameFake(start)
        game.filter = "C"
        game.row("C-", 15, 100, 1, 2, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 40) { bot.filterTier == "C-" }
        assertEquals("C-", game.filter)
        assertEquals("10", game.filterMin)
        assertEquals("20", game.filterMax)
        assertEquals(1, game.sequences, "everything in one sequence")
        assertEquals(1, game.handledActions.count { it.contains("confirm filter") }, "Confirm once")
        assertTrue(log.any { it.startsWith("Filter set to C-") && it.contains("⏱") }, log.joinToString("\n"))
    }

    @Test
    fun `filter in one go does not work - go on step by step`() {
        val game = GameFake(start)
        game.inputHasNoEffect = true // reports ok, field stays 99999999
        game.row("C-", 15, 100, 1, 2, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 60) { bot.filterTier == "C-" }
        assertTrue(log.any { it.contains("did not fully work") }, log.joinToString("\n"))
        assertEquals(false, bot.priceFieldsWork, "price fields do not work → check prices ourselves")
        assertEquals("C-", bot.filterTier)
    }

    @Test
    fun `timing - sort order and bid are in the log with their duration`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 100, 1, 2, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 120) { log.any { it.startsWith("Bid placed:") } }
        assertTrue(log.any { it.startsWith("⏱ Sorted by Awakened Tier") }, log.joinToString("\n"))
        assertTrue(log.any { it.startsWith("Bid placed:") && it.contains("⏱") }, log.joinToString("\n"))
    }

    @Test
    fun `SG balance never readable yet - no bid, reported clearly, readable afterwards - it goes on`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.sg = null
        game.row("C-", 15, 300, 1, 2, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 40)
        assertTrue(game.bidPrices.isEmpty())
        assertTrue(bot.sgUnreadable)
        assertEquals(1, log.count { it.startsWith("SG balance at the top right not readable") }, "report only once")
        game.sg = 500
        runSteps(bot, game, 60) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(16), game.bidPrices)
        assertFalse(bot.sgUnreadable)
        assertTrue(log.any { it.startsWith("SG balance readable again") })
    }

    @Test
    fun `unknown image right after a tap (window opening) - look again quickly`() {
        val screens = ArrayDeque(
            listOf(
                Screen.UNKNOWN, // without a tap before → wait normally long
                Screen(Place.MARKET, sg = 100, buttons = mapOf(GameButton.FILTER to Spot(2180, 231))),
                Screen.UNKNOWN, // right after "open filter" → again quickly
            ),
        )
        val t = Pace()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { screens.removeFirst() }, pace = t)
        assertEquals(t.unknownMs, (bot.step(start) as Outcome.Unsure).ms)
        assertTrue(bot.step(start) is Outcome.Act, "open filter")
        // Nov 11: shortly after an action an unknown image is "game loading" – just wait (not "uncertain").
        assertEquals(t.transitionPollMs, (bot.step(start.plusMillis(500)) as Outcome.Wait).ms)
    }

    @Test
    fun `My Biddings - counter not readable, list not full - the rows are all bids`() {
        fun row(i: Int) = Row(374 + i * 181, 33, null, 600, true, listOf(i, i, i), Sign.CLOCK, false, 'C', Spot(1356, 434 + i * 181))
        val menu = mapOf(GameButton.MENU_BIDDER_MARKET to Spot(321, 427), GameButton.MENU_MY_BIDS to Spot(321, 488))
        // Nov 11 (long run): the list is at the very top (first row at 374) – only then are few rows "all of them".
        for ((n, expected) in listOf(2 to 2, 4 to null)) {
            val log = ArrayList<String>()
            val bidManager = BidManager()
            val bot = AuctionBot(
                listOf(cMinus), StopCondition(),
                { Screen(Place.MY_BIDS, rows = (0 until n).map { row(it) }, ongoingBids = null, sg = 100, buttons = menu) },
                bids = bidManager, logger = { log += it },
            )
            bot.step(start)
            assertEquals(expected, bidManager.gameCount, "$n rows")
            assertTrue(log.any { it.contains("counter not readable") }, log.joinToString("\n"))
        }
    }

    @Test
    fun `SG briefly unreadable - the balance read last still applies`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.row("C-", 15, 300, 1, 2, 3)
        var sgGone = false
        val reader = ScreenReader { game.readScreen().let { if (sgGone && it.place == Place.MARKET) it.copy(sg = null) else it } }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        runSteps(bot, game, 40) { bot.filterTier == "C-" }
        sgGone = true
        runSteps(bot, game, 60) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(16), game.bidPrices, "single unreadable images do not block")
    }

    // ---------------- Nov 9 (field test 1.8): never Cancel, misread amounts, row lock, messages ----------------

    /** How long since a row was first opened (for the 60 s lock). */
    private fun sinceFirstOpening(game: GameFake): Long =
        game.opened.firstOrNull()?.let { java.time.Duration.between(it.third, game.current).toMillis() } ?: 0

    @Test
    fun `confirm amount misread (59 as 8) - no abort, no loop, Confirm`() {
        val game = GameFake(start)
        game.row("B-", 58, 100, 1, 2, 3)
        game.confirmDisplay = { if (it == 59) 8 else it } // this is how 1.8 read it
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 150) { game.bidPrices.isNotEmpty() }
        assertEquals(listOf(59), game.bidPrices)
        assertEquals(1, game.opened.size, "row opened only once")
        assertTrue(log.any { it.contains("misread (8 SG") }, log.joinToString("\n"))
        assertTrue(game.handledActions.none { it.contains("with X") || it.contains("abort") || it.contains("Cancel") })
        assertEquals("Confirm 59 SG", game.handledActions.last { it.startsWith("Confirm") })
    }

    @Test
    fun `confirm really shows too much - red X instead of Cancel, Bid window closed, row locked for 60 s`() {
        val game = GameFake(start)
        game.row("C-", 18, 280, 1, 2, 3)
        game.confirmDisplay = { 25 } // at most 21 allowed
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 600) { sinceFirstOpening(game) >= 55_000 }
        assertTrue(sinceFirstOpening(game) >= 55_000)
        assertTrue(game.bidPrices.isEmpty(), "nothing bid")
        assertTrue(game.handledActions.none { it.startsWith("Confirm") })
        val x = game.handledActions.indexOf("close confirm window with X (25 SG too expensive)")
        assertTrue(x >= 0, game.handledActions.joinToString("\n"))
        assertEquals("close Bid window (no bid open)", game.handledActions[x + 1])
        assertEquals(1, game.opened.size, "not reopened in a loop")
        // The lock is only short: after a minute the row may be tried again.
        runSteps(bot, game, 200) { game.opened.size >= 2 }
        assertEquals(2, game.opened.size)
        assertTrue(java.time.Duration.between(game.opened[0].third, game.opened[1].third).toMillis() >= 60_000)
    }

    @Test
    fun `after a failed attempt do not open the same row again for 60 s`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.bidHasNoEffect = true
        game.row("C-", 15, 280, 1, 2, 3)
        game.row("C-", 17, 290, 4, 5, 6)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 600) { sinceFirstOpening(game) >= 55_000 }
        assertTrue(sinceFirstOpening(game) >= 55_000)
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6)), game.opened.map { it.first }, "every row exactly once")
        assertEquals(0, bot.bids.placedBids)
    }

    @Test
    fun `confirm window does not close with X - stop, never Cancel, never Confirm`() {
        val game = GameFake(start)
        game.row("C-", 18, 280, 1, 2, 3)
        game.confirmDisplay = { 25 }
        game.confirmXStuck = true
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        val e = runSteps(bot, game, 300)
        assertEquals(Outcome.Done(StopReason.WINDOW_STUCK), e)
        assertTrue(game.handledActions.none { it.startsWith("Confirm") })
        assertEquals(MAX_X_ATTEMPTS, game.handledActions.count { it.startsWith("close confirm window with X") })
        assertTrue(game.bidPrices.isEmpty())
    }

    @Test
    fun `message right after Verify is not the limit`() {
        val game = GameFake(start)
        game.passwordNeeded = true
        game.ongoingBids = 1
        game.messageAfterVerifyMs = 1500
        game.toastWidth = 762 // worst case: as wide as the real -7
        game.row("C-", 15, 100, 1, 2, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it }, hasSecondaryPassword = true)
        runSteps(bot, game, 120) { game.bidPrices.isNotEmpty() }
        assertFalse(bot.bids.limitReported, log.joinToString("\n"))
        assertTrue(log.none { it.contains("50 bids reached") })
        assertEquals(listOf(16), game.bidPrices)
        // Only waited until the message was gone – not closed, not reopened.
        assertTrue(game.handledActions.none { it.contains("limit") }, game.handledActions.joinToString("\n"))
        assertEquals(1, game.opened.size)
    }

    @Test
    fun `short message like -7, My Biddings shows only 1 bid - false alarm, keep bidding right away`() {
        val game = GameFake(start)
        game.ongoingBids = 1
        game.foreignMessageWhileBidding = 1 // as wide as -7, but it is not
        game.row("C-", 15, 100, 1, 2, 3)
        game.row("C-", 17, 200, 4, 5, 6)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 200) { game.bidPrices.isNotEmpty() }
        assertFalse(bot.bids.limitReported)
        assertTrue(log.any { it.contains("that was not the 50 limit") }, log.joinToString("\n"))
        val x = game.handledActions.indexOf("close Bid window (limit)")
        assertTrue(x >= 0, game.handledActions.joinToString("\n"))
        assertEquals(1, game.handledActions.drop(x).count { it.startsWith("My Biddings") }, "checked once")
        assertEquals(listOf(16), game.bidPrices, "the same row again right away – without waiting time")
    }

    @Test
    fun `false alarm, but the message comes again with the next bid - then surely the limit, wait`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.gameLimit = 2 // counter shows 2 (far below 45) – still the game says "-7"
        game.row("C-", 15, 100, 1, 1, 1)
        game.row("C-", 16, 110, 2, 2, 2)
        game.row("C-", 17, 120, 3, 3, 3)
        game.row("C-", 18, 130, 4, 4, 4)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 400) { bot.bids.bidAgainFrom != null && game.place == Place.MARKET }
        assertEquals(listOf(16, 17), game.bidPrices)
        assertEquals(1, log.count { it.contains("that was not the 50 limit") }, log.joinToString("\n"))
        assertTrue(bot.bids.limitSure, "second message after a new attempt = certain")
        assertEquals(2, game.handledActions.count { it.startsWith("My Biddings") }, "no back and forth")
        // Earliest end: copy 1 after 100 s → wait until then (+5 s).
        val fromPos = bot.bids.bidAgainFrom!!
        assertTrue(!fromPos.isBefore(start.plusSeconds(104)) && !fromPos.isAfter(start.plusSeconds(105)), "$fromPos")
    }

    @Test
    fun `short message, counter unknown, form like -7 - that is the limit`() {
        val reader = ScreenReader {
            Screen(Place.BID, currentBidValue = 15, notice = Message(780), buttons = mapOf(GameButton.CLOSE to Spot(2105, 108)))
        }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        // Nov 11: first image of the Bid window → do not tap the X at the top yet (window could be closing).
        assertTrue(bot.step(start) is Outcome.Wait)
        val e = bot.step(start.plusMillis(300))
        assertEquals(Spot(2105, 108), ((e as Outcome.Act).botAction as Action.Tap).point)
        assertTrue(bot.bids.limitReported)
    }

    @Test
    fun `short message, counter unknown, but a completely different form - not the limit`() {
        val reader = ScreenReader {
            Screen(Place.BID, currentBidValue = 15, notice = Message(1200), buttons = mapOf(GameButton.CLOSE to Spot(2105, 108)))
        }
        val bot = AuctionBot(listOf(cMinus), StopCondition(), reader)
        bot.step(start)
        assertFalse(bot.bids.limitReported)
    }

    @Test
    fun `row above the max price is never tapped (even if the game's filter shows it)`() {
        val game = GameFake(start)
        game.inputWorks = false // price fields do not work → the list also shows rows that are too expensive
        game.row("C-", 21, 60, 1, 1, 1)
        game.row("C-", 25, 70, 2, 2, 2)
        game.row("C-", 60, 80, 3, 3, 3)
        game.row("C-", 20, 90, 4, 4, 4) // exactly the max price → bidding 21 is allowed
        game.row("C-", 99, 100, 5, 5, 5)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 400)
        assertTrue(game.opened.isNotEmpty())
        assertTrue(game.opened.all { it.second <= 20 }, "opened: ${game.opened.map { it.second }}")
        assertEquals(listOf(21), game.bidPrices)
    }

    @Test
    fun `Current Bid read lower than in the list - counts as not readable, never bid blindly`() {
        val game = GameFake(start)
        game.row("B-", 53, 100, 1, 2, 3)
        game.currentBidDisplay = { if (it == 53) 3 else it } // first digit lost
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(bMinus), StopCondition(), game, logger = { log += it })
        runSteps(bot, game, 150) { game.opened.isNotEmpty() && game.place == Place.MARKET }
        assertTrue(log.any { it.contains("Current Bid misread (3") }, log.joinToString("\n"))
        // Nov 11 (review): earlier "list price + 1" was bid then. Now never blindly: window closed, no bid.
        assertTrue(game.bidPrices.isEmpty(), "${game.bidPrices}")
        assertTrue(game.handledActions.any { it.startsWith("close Bid window (Current Bid not readable)") }, game.handledActions.joinToString("\n"))
    }

    @Test
    fun `Confirm tapped, window closes slowly - wait, do not tap the X`() {
        val game = GameFake(start)
        game.confirmDelayMs = 1500
        game.row("C-", 15, 100, 1, 2, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 150) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        assertEquals(listOf(16), game.bidPrices)
        assertTrue(game.handledActions.none { it.contains("with X") }, game.handledActions.joinToString("\n"))
        assertEquals(1, game.handledActions.count { it.startsWith("Confirm") })
    }

    // ---------------- Nov 9 (field test 1.9): "Bidding successful" message, remembered rows, just bid ----------------

    @Test
    fun `old way (switched off) - Bidding successful message, bid on a covered row from memory`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.successMessageMs = 3500
        game.row("C-", 15, 60, 1, 1, 1)
        game.row("C-", 16, 90, 2, 2, 2)
        game.row("C-", 17, 120, 3, 3, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it }, viaMessageTap = true)
        runSteps(bot, game, 200) { game.bidPrices.size >= 2 && game.place == Place.MARKET }
        assertTrue(game.opened.size >= 2, "two rows opened: ${game.handledActions}")
        val firstOne = game.opened[0]
        val secondEntry = game.opened[1]
        assertEquals(listOf(1, 1, 1), firstOne.first)
        assertEquals(listOf(2, 2, 2), secondEntry.first, "row 2 lay under the message – still bid using what was remembered")
        val distance = java.time.Duration.between(firstOne.third, secondEntry.third).toMillis()
        assertTrue(distance < 3500, "did not wait for the message to disappear ($distance ms)")
        assertEquals(listOf(16, 17), game.bidPrices.take(2))
        assertTrue(log.any { it.contains("\"Bidding successful\" message (1-1-1)") }, log.joinToString("\n"))
    }

    @Test
    fun `old way (switched off) - covered row the bot has never seen free is not tapped`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.messageAlways = true
        game.row("C-", 15, 200, 1, 1, 1)
        game.row("C-", 16, 210, 2, 2, 2) // always lies under the message
        game.row("C-", 17, 220, 3, 3, 3)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, viaMessageTap = true)
        runSteps(bot, game, 200) { game.bidPrices.size >= 2 && game.place == Place.MARKET }
        assertEquals(listOf(16, 18), game.bidPrices, "rows 1 and 3 bid on")
        assertTrue(game.opened.none { it.first == listOf(2, 2, 2) }, "row 2 never opened")
    }

    @Test
    fun `remembered rows - covered, swallowed, own bid, other copy at the same position`() {
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { Screen.UNKNOWN })
        fun z(i: Int, id: Int, price: Int, rest: Int, sign: Sign = Sign.NONE) =
            Row(314 + i * 181, price, null, rest, true, listOf(id, id, id), sign, false, 'C', Spot(1356, 374 + i * 181))
        fun covered(i: Int) =
            Row(314 + i * 181, null, null, null, false, listOf(null, null, null), Sign.NONE, false, null, Spot(1356, 374 + i * 181), covered = true)
        val m = Message(1224, yTop = 537, yBottom = 681)

        val clean = listOf(z(0, 1, 15, 100), z(1, 2, 16, 200), z(2, 3, 17, 300))
        assertEquals(clean, bot.rowsWithRemembered(Screen(Place.MARKET, rows = clean), start), "without a message: as read")
        assertEquals(3, bot.rememberedRows)

        // 2 s later the message lies over row 2: values from memory, remaining time counted down.
        val t1 = start.plusSeconds(2)
        val withAction = bot.rowsWithRemembered(Screen(Place.MARKET, notice = m, rows = listOf(z(0, 1, 15, 98), covered(1), z(2, 3, 17, 298))), t1)
        assertEquals(listOf("1-1-1", "2-2-2", "3-3-3"), withAction.map { it.id })
        assertTrue(withAction[1].covered)
        assertEquals(16, withAction[1].price)
        assertEquals(198, withAction[1].timeLeftSec)
        assertEquals(Spot(1356, 555), withAction[1].performTap, "the tap goes through the message onto the row")

        // The band swallowed the card completely (no row recognized) – it still comes from memory.
        val withoutCard = bot.rowsWithRemembered(Screen(Place.MARKET, notice = m, rows = listOf(z(0, 1, 15, 98), z(2, 3, 17, 298))), t1)
        assertEquals(listOf("1-1-1", "2-2-2", "3-3-3"), withoutCard.map { it.id })

        // Then bid on row 2 → the remembered icon is outdated, it counts as mine (clock).
        bot.bids.bidPlaced("2-2-2", "C-", 17, 198, t1)
        val after = bot.rowsWithRemembered(Screen(Place.MARKET, notice = m, rows = listOf(z(0, 1, 15, 97), covered(1), z(2, 3, 17, 297))), t1.plusSeconds(1))
        assertEquals(Sign.CLOCK, after[1].sign)

        // Free rows without a readable ID change nothing.
        val unreadable = Row(314, null, null, null, true, listOf(null, null, null), Sign.NONE, false, 'C', Spot(1356, 374))
        val half = bot.rowsWithRemembered(Screen(Place.MARKET, notice = m, rows = listOf(unreadable, covered(1))), t1.plusSeconds(1))
        assertEquals(16, half[1].price)

        // At position 1 there is a different copy (reloaded/scrolled) → forget everything, covered row without numbers.
        val newOne = bot.rowsWithRemembered(Screen(Place.MARKET, notice = m, rows = listOf(z(0, 9, 15, 90), covered(1), z(2, 3, 17, 290))), t1.plusSeconds(3))
        assertEquals(null, newOne[1].price)
        assertEquals(null, newOne[1].id)
    }

    @Test
    fun `just bid again, row still shows the hammer - do not bid again right away`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.signDelayMs = 3000
        game.row("C-", 15, 100, 1, 1, 1, sign = Sign.HAMMER) // I was outbid
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 150) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        assertEquals(listOf(16), game.bidPrices)
        val toPoint = game.current
        runSteps(bot, game, 60) { java.time.Duration.between(toPoint, game.current).toMillis() > 4500 }
        assertEquals(listOf(16), game.bidPrices, "bid again only once, although the row still showed the hammer for 3 s")
        assertEquals(1, game.opened.size)
    }

    @Test
    fun `message covers a row the bot does not know - do not swipe on, wait and then bid`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.successUntil = start.plusSeconds(30) // e.g. the user bid by hand shortly before the start
        game.row("C-", 15, 100, 1, 1, 1, sign = Sign.CLOCK) // I am already in front
        game.row("C-", 15, 110, 2, 2, 2) // lies under the message, never seen free
        game.row("C-", 15, 120, 3, 3, 3, sign = Sign.CLOCK)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 300) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        assertEquals(listOf(16), game.bidPrices, "row 2 bid on as soon as it is free")
        assertTrue(!game.current.isBefore(start.plusSeconds(30)), "only after the message")
        val beforeBid = game.handledActions.takeWhile { !it.startsWith("bid") }
        assertTrue(beforeBid.none { it == "further down" }, "did not swipe past the covered row: $beforeBid")
        assertEquals(0, game.viaMessageTapped, "never tapped blindly through the message")
    }

    @Test
    fun `old way (switched off) - tapping through the message does not work, then the bot waits again`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.successMessageMs = 3500
        game.viaMessageTapHasNoEffect = true
        game.row("C-", 15, 200, 1, 1, 1)
        game.row("C-", 16, 210, 2, 2, 2)
        game.row("C-", 17, 220, 3, 3, 3)
        game.row("C-", 18, 230, 4, 4, 4)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it }, viaMessageTap = true)
        runSteps(bot, game, 300) { log.any { it.startsWith("Tapping through the") } }
        assertTrue(log.any { it.startsWith("Tapping through the \"Bidding successful\" message does not work") }, log.joinToString("\n"))
        assertEquals(1, game.viaMessageTapped)

        // From now on the message lies over row 2 for a long time – even after its lock (60 s) is over, the bot does not
        // tap through there any more, but waits.
        game.messageAlways = true
        val fromPos = game.current
        runSteps(bot, game, 400) { java.time.Duration.between(fromPos, game.current).toSeconds() > 80 }
        assertEquals(1, game.viaMessageTapped, "after the first failure never tapped through the message again")
        assertEquals(1, log.count { it.startsWith("Tapping through the") }, "reported only once")

        // Message gone → row 2 is free and gets bid on.
        game.messageAlways = false
        game.successMessageMs = 0
        runSteps(bot, game, 300) { 17 in game.bidPrices && game.place == Place.MARKET }
        assertEquals(setOf(16, 17, 18, 19), game.bidPrices.toSet(), "all four copies bid on: ${game.bidPrices}")
        assertEquals(1, game.viaMessageTapped)
    }

    // ---------------- Nov 9 (field test 1.10/1.11): message over the list → tap nothing ----------------

    // Nov 11 22:05 (field test 1.20): "In normal bidding the bot should just keep bidding, no matter which message
    // comes – except the error message (-7). And just remember where the individual buttons are." This replaces the rule
    // from Nov 9 ("with a message tap nothing, wait").
    @Test
    fun `Bidding successful message - keep bidding, every bid counted only once`() {
        val game = GameFake(start)
        game.withConfirm = false
        game.successMessageMs = 3500
        game.row("C-", 15, 60, 1, 1, 1)
        game.row("C-", 16, 90, 2, 2, 2)
        game.row("C-", 17, 120, 3, 3, 3)
        val log = ArrayList<String>()
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game, logger = { log += it })
        val tappedWithMessage = ArrayList<String>()
        var waited = 0
        runSteps(bot, game, 300, perStep = { _, messagePresent, e ->
            if (messagePresent && e is Outcome.Act) tappedWithMessage += e.botAction.reason
            if (messagePresent && e is Outcome.Wait) waited++
        }) { game.bidPrices.size >= 3 && game.place == Place.MARKET && log.count { it.startsWith("Bid placed:") } >= 3 }
        runSteps(bot, game, 20) // a few more images: nothing twice
        assertEquals(listOf(16, 17, 18), game.bidPrices)
        assertTrue(tappedWithMessage.isNotEmpty(), "kept bidding despite the message")
        assertTrue(game.topTapped.isEmpty(), "never tapped at the top: ${game.topTapped}")
        // No longer wait 3.5 s for the message to disappear.
        val distances = (1 until game.opened.size).map {
            java.time.Duration.between(game.opened[it - 1].third, game.opened[it].third).toMillis()
        }
        assertTrue(distances.any { it < 3500 }, "faster than the message: $distances")
        // Every bid counted exactly once – the message still standing from the previous bid does not count for the next one.
        assertEquals(3, log.count { it.startsWith("Bid placed:") }, log.joinToString("\n"))
        assertEquals(3, bot.bids.openBids(), log.joinToString("\n"))
    }

    @Test
    fun `message does not go away - bot still bids on the free row, never tapped at the top`() {
        // Nov 11 22:05: keep bidding, no matter which message (except -7). The message lies over row 2; row 1 is free.
        val game = GameFake(start)
        game.messageAlways = true
        game.row("C-", 15, 200, 1, 1, 1)
        val bot = AuctionBot(listOf(cMinus), StopCondition(), game)
        runSteps(bot, game, 120) { game.bidPrices.isNotEmpty() && game.place == Place.MARKET }
        assertEquals(listOf(16), game.bidPrices)
        assertTrue(game.topTapped.isEmpty(), "never tapped at the top: ${game.topTapped}")
    }

    @Test
    fun `message over the list - the bot must know what lies under it`() {
        val bot = AuctionBot(listOf(cMinus), StopCondition(), { Screen.UNKNOWN })
        val m = Message(1224, yTop = 537, yBottom = 681)
        fun z(i: Int, id: Int?, covered: Boolean = false) = Row(
            314 + i * 181, if (id == null) null else 15, null, 100, id != null, listOf(id, id, id), Sign.NONE, false, 'C',
            Spot(1356, 374 + i * 181), covered = covered,
        )
        fun inspect(notice: Message?, vararg rows: Row) = bot.unknownUnderMessage(Screen(Place.MARKET, notice = notice, rows = rows.toList()), rows.toList())

        assertFalse(inspect(null, z(0, 1), z(1, null, covered = true), z(2, 3)), "never without a message")
        assertTrue(inspect(m, z(0, 1), z(1, null, covered = true), z(2, 3)), "covered and unknown")
        assertFalse(inspect(m, z(0, 1), z(1, 2, covered = true), z(2, 3)), "covered, but remembered")
        assertTrue(inspect(m, z(0, 1), z(2, 3)), "card completely swallowed by the band (gap between row 1 and 3)")
        assertFalse(inspect(m, z(0, 1)), "band below the last row (list at its end)")
        assertFalse(inspect(Message(1224), z(0, 1), z(2, 3)), "message without a known position: only covered rows count")
        assertEquals(0, m.overlap(676), "row 3 starts exactly at the bottom edge of the band")
        assertTrue(m.covered(495))
        assertFalse(m.covered(676))
    }
}
