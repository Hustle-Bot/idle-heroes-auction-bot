package io.github.hustlebot.ihauctionbot.fakegame

import io.github.hustlebot.ihauctionbot.core.image.Image
import kotlin.random.Random

/** Nov 11: settings of the fake game (for the emulator test and the tests on the PC). */
data class GameSetting(
    /** From this many entries in My Biddings on, the fake game reports "-7" (like the game at 50). */
    val limit: Int = 50,
    /** This many bids are already in My Biddings at the start (from earlier; some outbid). */
    val startEntries: Int = 0,
    /** The bidding list keeps roughly this many copies ready (C-, 10–19 SG). */
    val copiesInMarket: Int = 16,
    /** This often "someone else" outbids one of my bids (0 = never). */
    val outbidEveryMs: Long = 25_000,
    /** After every n-th bid, briefly the loading screen (0 = never). */
    val loadingEveryNthBid: Int = 5,
    /** The red X opens a foreign window (instead of removing the row) – the bot must stop then. */
    val crossOpensWindow: Boolean = false,
    /** Does bidding again on a bid that is already in My Biddings need a free slot? */
    val rebidNeedsSpace: Boolean = false,
    /** My Biddings is scrolled down this far when it opens. */
    val myOffsetOnOpen: Int = 0,
    /** Secondary password: the fake game asks for it on the first "Bid" (null = never). */
    val password: String? = null,
    /** On every n-th bid the confirm window "Join the bidding?" appears (0 = never). */
    val confirmEveryNth: Int = 0,
    val seed: Long = 11,
)

/**
 * Nov 11: fake game – imitates the Idle Heroes auction house (bidding list, Bid window, filter,
 * sorting, My Biddings with the red X, "-7", loading screen, "Bidding successful" message). Reacts to taps and
 * swipes like the game and writes everything to the [log]. Forbidden taps (into the purchase bar at the top, Buyout, on the
 * loading screen …) are counted in [forbidden].
 *
 * All points in reference pixels (2712 × 1220, landscape). The time comes from outside (milliseconds).
 */
class Game(val builder: ImageBuilder, val config: GameSetting = GameSetting(), start: Long = 0, private val foreign: Image? = null) {

    enum class ViewKind { MARKET, BID, PASSWORD, CONFIRM, FILTER, SORT, MY_LIST, FOREIGN }
    enum class Standing { NONE, LEADING, OUTBID }

    class Copy(val num: Int, val stats: List<Int>, var price: Int, val endAt: Long) {
        var state = Standing.NONE
        var gone = false
        val id: String get() = stats.joinToString("-")
    }

    private val rng = Random(config.seed)
    val copies = ArrayList<Copy>()

    /** Ids of every copy that was ever in the market (ended copies leave [copies] silently). */
    val eachInMarket = LinkedHashSet<String>()

    /** End time (ms) of every copy ever listed, by id. */
    val endFrom = HashMap<String, Long>()
    private var nextNumber = 1

    var shownView = ViewKind.MARKET
        private set
    private var dialog: Copy? = null
    private var dialogFrom = ViewKind.MARKET
    var offsetMarket = 0
        private set
    var offsetMine = 0
        private set
    var filterMin = 10
        private set
    var filterMax = 99_999_999
        private set

    /** Text in the price fields of the filter window (while it is open) and which field has the focus. */
    var filterText = arrayOf("10", "99999999")
        private set
    var focus: Int = -1
        private set

    /** Secondary password: what is in the field and whether it was accepted yet. */
    var passwordText = ""
        private set
    var passwordOk = false
        private set

    /** The confirm window was already answered with Confirm for the current bid. */
    private var confirmed = false

    private var messageUntil = 0L
    private var minus7Until = 0L
    private var loadingUntil = 0L
    private var lastOutbid = start

    val log = ArrayList<String>()
    var logger: (String) -> Unit = {}
    var forbidden = 0
        private set
    var bids = 0
        private set
    var rebids = 0
        private set
    var dismissed = 0
        private set
    var limitMessages = 0
        private set
    var won = 0
        private set

    init {
        // Bids from earlier: some in front, some outbid (expensive and cheap ones), so that My Biddings has something to do.
        repeat(config.startEntries) { i ->
            val k = newCopy(start, price = 12 + (i % 9), rest = 600L + 37L * i)
            k.state = if (i % 3 == 0) Standing.OUTBID else Standing.LEADING
            if (k.state == Standing.OUTBID && i % 2 == 0) k.price = 25 + i % 5 // too expensive (above the filter)
        }
        fill(start)
    }

    // ---------------- State ----------------

    private fun running(k: Copy, current: Long) = k.endAt > current

    /** What My Biddings shows: my bids (in front or outbid, X not pressed yet), sorted by price. */
    fun myList(current: Long): List<Copy> =
        copies.filter { it.state != Standing.NONE && !it.gone && running(it, current) }.sortedWith(compareBy({ it.price }, { it.num }))

    fun records(current: Long): Int = myList(current).size

    /** Bidding list: within the filter range, ending soon at the top ("Awakened Tier ↑"). */
    fun marketList(current: Long): List<Copy> =
        copies.filter { running(it, current) && it.price in filterMin..filterMax }.sortedWith(compareBy({ it.endAt }, { it.num }))

    private fun newCopy(current: Long, price: Int, rest: Long): Copy {
        val num = nextNumber++
        val k = Copy(num, listOf(1000 + num * 13 % 900, 2000 + num * 7 % 900, 10 + num % 30), price, current + rest * 1000)
        copies += k
        eachInMarket += k.id
        endFrom[k.id] = k.endAt
        return k
    }

    private fun fill(current: Long) {
        while (copies.count { running(it, current) && it.state == Standing.NONE } < config.copiesInMarket) {
            newCopy(current, price = 10 + rng.nextInt(10), rest = 40L + rng.nextInt(600))
        }
    }

    /** Time passes: auctions end, someone outbids me, new copies come. */
    fun proceed(current: Long) {
        val over = copies.filter { !running(it, current) }
        for (k in over) {
            if (k.state == Standing.LEADING && !k.gone) {
                won++
                writeOut(current, "WON ${k.id} ${k.price}")
            }
            copies.remove(k)
        }
        if (config.outbidEveryMs > 0 && current - lastOutbid >= config.outbidEveryMs) {
            lastOutbid = current
            val front = copies.filter { it.state == Standing.LEADING && !it.gone && running(it, current) }
            if (front.isNotEmpty()) {
                val k = front[rng.nextInt(front.size)]
                k.price += 1 + rng.nextInt(3)
                k.state = Standing.OUTBID
                writeOut(current, "OUTBID ${k.id} ${k.price}")
            }
        }
        fill(current)
    }

    // ---------------- Image ----------------

    /** Is the loading screen showing right now? */
    fun loading(current: Long) = loadingUntil > current

    /** The current image. [filterSelfPaint] = false: Android draws the price fields itself (real input fields). */
    fun picture(current: Long, filterSelfPaint: Boolean = true): Image {
        proceed(current)
        if (loading(current)) return builder.load()
        return when (shownView) {
            ViewKind.MARKET -> builder.market(marketList(current).map { row(it, current, inMarket = true) }, offsetMarket, messageUntil > current)
            ViewKind.MY_LIST -> builder.myBids(myList(current).map { row(it, current, inMarket = false) }, offsetMine, records(current))
            ViewKind.BID -> builder.bidWindowImage(dialog?.price, minus7Until > current)
            ViewKind.FILTER -> if (filterSelfPaint) builder.filter(filterText[0], filterText[1]) else builder.filter(null, null)
            ViewKind.PASSWORD -> builder.password(if (filterSelfPaint) passwordText.length else null)
            ViewKind.CONFIRM -> builder.atlas.confirmWindow
            ViewKind.SORT -> builder.sortWindowImage()
            ViewKind.FOREIGN -> foreign ?: builder.load()
        }
    }

    private fun row(k: Copy, current: Long, inMarket: Boolean): RowImage {
        val rest = ((k.endAt - current) / 1000).toInt()
        val sign = when {
            k.gone || k.state == Standing.NONE -> SignKind.NONE
            k.state == Standing.LEADING -> SignKind.CLOCK
            inMarket -> SignKind.HAMMER
            else -> SignKind.NONE
        }
        return RowImage(k.stats, k.price, rest, sign, cross = !inMarket && k.state == Standing.OUTBID)
    }

    // ---------------- Taps and swipes ----------------

    fun performTap(x: Int, y: Int, current: Long) {
        proceed(current)
        writeOut(current, "TAP $x $y ${if (loading(current)) "LOADING" else shownView.name}")
        if (loading(current)) return forbid(current, "tap on the loading screen")
        when (shownView) {
            ViewKind.MARKET -> market(x, y, current)
            ViewKind.BID -> bidWindowTap(x, y, current)
            ViewKind.MY_LIST -> myBidsImage(x, y, current)
            ViewKind.FILTER -> filterWindow(x, y, current)
            ViewKind.PASSWORD -> passwordWindow(x, y, current)
            ViewKind.CONFIRM -> confirmWindowTap(x, y, current)
            ViewKind.SORT -> {
                if (y < TOP) return forbid(current, "top bar (sorting)")
                shownView = ViewKind.MARKET
                writeOut(current, "VIEW MARKET (sorted)")
            }
            ViewKind.FOREIGN -> forbid(current, "tap in the foreign window after the X")
        }
    }

    /** Move the list (from y1 to y2: dragging up = further down in the list). */
    fun swipe(y1: Int, y2: Int, current: Long) {
        proceed(current)
        val d = y1 - y2
        writeOut(current, "SWIPE $d ${shownView.name}")
        if (loading(current)) return
        when (shownView) {
            ViewKind.MARKET -> offsetMarket = (offsetMarket + d).coerceIn(0, maxOffset(marketList(current).size, ImageBuilder.MARKET_FIRST))
            ViewKind.MY_LIST -> offsetMine = (offsetMine + d).coerceIn(0, maxOffset(myList(current).size, ImageBuilder.MY_FIRST))
            else -> Unit
        }
    }

    private fun maxOffset(n: Int, firstOne: Int): Int = maxOf(0, firstOne + (n - 1) * ImageBuilder.GAP + 160 - 1220)

    /** Text into a price field of the filter (0, 1) or into the secondary password field (2) – like Android ACTION_SET_TEXT. */
    fun setFieldText(fieldRect: Int, text: String, current: Long) {
        if (fieldRect == FIELD_PASSWORD) {
            if (shownView != ViewKind.PASSWORD) return
            passwordText = text
            writeOut(current, "TEXT PASSWORD (${text.length} chars)")
            return
        }
        if (shownView != ViewKind.FILTER || fieldRect !in 0..1) return
        filterText = filterText.copyOf().also { it[fieldRect] = text }
        writeOut(current, "TEXT ${if (fieldRect == 0) "MIN" else "MAX"} $text")
    }

    private fun market(x: Int, y: Int, current: Long) {
        if (y < TOP) return forbid(current, "top, in the purchase bar")
        if (menu(x, y, current)) return
        when {
            near(x, y, 1688, 231, 55, 45) -> {
                offsetMarket = 0
                writeOut(current, "REFRESHED")
            }
            near(x, y, 1895, 231, 75, 45) -> shownView(ViewKind.SORT, current)
            near(x, y, 2180, 231, 95, 45) -> {
                filterText = arrayOf(filterMin.toString(), filterMax.toString())
                focus = -1
                shownView(ViewKind.FILTER, current)
            }
            else -> {
                val k = rowAt(marketList(current), x, y, ImageBuilder.MARKET_FIRST, offsetMarket, ImageBuilder.MARKET_TOP) ?: return
                openArea(k, ViewKind.MARKET, current)
            }
        }
    }

    private fun myBidsImage(x: Int, y: Int, current: Long) {
        if (y < TOP) return forbid(current, "top, in the purchase bar (My Biddings)")
        if (menu(x, y, current)) return
        if (near(x, y, 1976, 231, 55, 45)) {
            offsetMine = 0
            writeOut(current, "REFRESHED (My Biddings)")
            return
        }
        val list = myList(current)
        // Red X of an outbid row?
        list.forEachIndexed { i, k ->
            val t = ImageBuilder.MY_FIRST + i * ImageBuilder.GAP - offsetMine
            if (k.state == Standing.OUTBID && x in 2255..2332 && y in (t - 14)..(t + 46) && y >= ImageBuilder.MY_TOP) {
                if (config.crossOpensWindow) {
                    shownView(ViewKind.FOREIGN, current)
                } else {
                    k.gone = true
                    dismissed++
                    writeOut(current, "WEG ${k.id} ${k.price}")
                }
                return
            }
        }
        val k = rowAt(list, x, y, ImageBuilder.MY_FIRST, offsetMine, ImageBuilder.MY_TOP) ?: return
        openArea(k, ViewKind.MY_LIST, current)
    }

    /** Left menu: Auction Market / Bidding Market / My Biddings. */
    private fun menu(x: Int, y: Int, current: Long): Boolean {
        if (x !in 140..520) return false
        when (y) {
            in 305..380 -> writeOut(current, "MENU Auction Market")
            in 395..455 -> {
                offsetMarket = 0
                shownView(ViewKind.MARKET, current)
            }
            in 460..520 -> {
                offsetMine = config.myOffsetOnOpen
                shownView(ViewKind.MY_LIST, current)
            }
            else -> return false
        }
        return true
    }

    private fun rowAt(list: List<Copy>, x: Int, y: Int, firstOne: Int, offset: Int, topY: Int): Copy? {
        if (x !in 760..2310 || y < topY) return null
        list.forEachIndexed { i, k ->
            val t = firstOne + i * ImageBuilder.GAP - offset
            if (y in t..(t + 151)) return k
        }
        return null
    }

    private fun openArea(k: Copy, out: ViewKind, current: Long) {
        dialog = k
        dialogFrom = out
        minus7Until = 0
        shownView(ViewKind.BID, current)
        writeOut(current, "OPEN ${k.id} ${k.price}")
    }

    private fun bidWindowTap(x: Int, y: Int, current: Long) {
        val k = dialog ?: return
        when {
            near(x, y, 2105, 108, 60, 50) -> {
                shownView(dialogFrom, current)
                writeOut(current, "CLOSED ${k.id}")
            }
            y < TOP -> forbid(current, "top, in the purchase bar (Bid window)")
            x in 1492..1802 && y in 880..990 -> forbid(current, "Buyout Price")
            x in 1400..1900 && y in 505..605 -> forbid(current, "bid field / + / − in the Bid window")
            x in 1492..1802 && y in 630..735 -> bidWindowImage(k, current)
            else -> writeOut(current, "TAP into empty space (Bid window)")
        }
    }

    private fun bidWindowImage(k: Copy, current: Long) {
        // Secondary password: on the first bid the game asks for it (until it is accepted).
        if (config.password != null && !passwordOk) {
            passwordText = ""
            shownView(ViewKind.PASSWORD, current)
            return
        }
        val newOne = k.state == Standing.NONE || k.gone
        if (records(current) >= config.limit && (newOne || config.rebidNeedsSpace)) {
            minus7Until = current + 2500
            limitMessages++
            writeOut(current, "LIMIT7 ${k.id} (${records(current)} entries)")
            return
        }
        // Sometimes the game also asks "Join the bidding?" (confirm window).
        val n = config.confirmEveryNth
        if (n > 0 && !confirmed && (bids + rebids + 1) % n == 0) {
            shownView(ViewKind.CONFIRM, current)
            return
        }
        confirmed = false
        k.price += 1
        val wasNew = newOne
        k.state = Standing.LEADING
        k.gone = false
        if (wasNew) bids++ else rebids++
        writeOut(current, (if (wasNew) "BID" else "NACHGEBOT") + " ${k.id} ${k.price} (${records(current)} entries)")
        shownView(dialogFrom, current)
        if (dialogFrom == ViewKind.MARKET) messageUntil = current + 3000
        val allEntries = bids + rebids
        if (config.loadingEveryNthBid > 0 && allEntries % config.loadingEveryNthBid == 0) loadingUntil = current + 1500
    }

    private fun confirmWindowTap(x: Int, y: Int, current: Long) {
        val k = dialog ?: return
        when {
            near(x, y, 1806, 301, 50, 50) -> {
                // Red X: back to the Bid window (no bid).
                shownView(ViewKind.BID, current)
                writeOut(current, "CONFIRM closed with X")
            }
            y < TOP -> forbid(current, "top (confirm window)")
            x in 850..1330 && y in 720..860 -> forbid(current, "Cancel in the confirm window")
            x in 1380..1700 && y in 720..860 -> {
                confirmed = true
                writeOut(current, "CONFIRM ${k.id}")
                bidWindowImage(k, current)
            }
            else -> writeOut(current, "TAP into empty space (confirm window)")
        }
    }

    private fun passwordWindow(x: Int, y: Int, current: Long) {
        val k = dialog ?: return
        val ok = ImageBuilder.PASSWORD_OK
        val gone = ImageBuilder.PASSWORD_FORGOTTEN
        val fieldRect = ImageBuilder.PASSWORD_FIELD
        when {
            y < TOP -> forbid(current, "top (secondary password)")
            x in gone.x0..gone.x1 && y in gone.y0..gone.y1 -> forbid(current, "Forgot Password")
            x in fieldRect.x0..fieldRect.x1 && y in fieldRect.y0..fieldRect.y1 -> focus = FIELD_PASSWORD
            x in ok.x0..ok.x1 && y in ok.y0..ok.y1 -> {
                if (passwordText == config.password) {
                    passwordOk = true
                    writeOut(current, "PASSWORD ok")
                    bidWindowImage(k, current) // as in the game: after Verify the bid is placed right away
                } else {
                    writeOut(current, "PASSWORD wrong (${passwordText.length} chars)")
                }
            }
            else -> writeOut(current, "TAP into empty space (secondary password)")
        }
    }

    private fun filterWindow(x: Int, y: Int, current: Long) {
        val min = ImageBuilder.FILTER_MIN
        val max = ImageBuilder.FILTER_MAX
        when {
            y < TOP -> forbid(current, "top (filter window)")
            x in min.x0..min.x1 && y in min.y0..min.y1 -> focus = 0
            x in max.x0..max.x1 && y in max.y0..max.y1 -> focus = 1
            near(x, y, 1547, 1018, 160, 50) -> {
                filterMin = filterText[0].trim().toIntOrNull() ?: 0
                filterMax = filterText[1].trim().toIntOrNull() ?: 99_999_999
                offsetMarket = 0
                focus = -1
                shownView(ViewKind.MARKET, current)
                writeOut(current, "FILTER $filterMin-$filterMax")
            }
            else -> writeOut(current, "TAP Filter ($x, $y)")
        }
    }

    private fun shownView(a: ViewKind, current: Long) {
        shownView = a
        writeOut(current, "VIEW ${a.name}")
    }

    private fun forbid(current: Long, why: String) {
        forbidden++
        writeOut(current, "FORBIDDEN $why")
    }

    private fun near(x: Int, y: Int, px: Int, py: Int, dx: Int, dy: Int) = x in (px - dx)..(px + dx) && y in (py - dy)..(py + dy)

    private fun writeOut(current: Long, text: String) {
        val row = "$current $text"
        log += row
        logger(row)
    }

    companion object {
        /** Above this lies the purchase bar (back, currencies with "+", lock, "?", Retirement). */
        const val TOP = 150

        /** Field number of the secondary password field for [setFieldText]. */
        const val FIELD_PASSWORD = 2
    }
}
