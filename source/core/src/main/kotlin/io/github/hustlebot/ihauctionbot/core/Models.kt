package io.github.hustlebot.ihauctionbot.core

import kotlin.math.abs

/** A point on the phone screen in pixels. */
data class Spot(val x: Int, val y: Int)

/** Where the bot is right now. */
enum class Place(val text: String) {
    /** Auction house → Auction Market → Bidding Market, tab "Items for Bidding". This is where bids are placed. */
    MARKET("bidding list"),

    /** Same page, but tab "Items on Display" (you cannot bid there yet). */
    MARKET_DISPLAY("tab Items on Display"),

    /** Auction Market → My Biddings (own bids, counter "Bidding Items: N"). */
    MY_BIDS("My Biddings"),

    /** Window "Bid" (Current Bid, Bid button). */
    BID("Bid window"),

    /** Window "Starry Gems spent: X – Join the bidding?". */
    CONFIRM("confirm window"),

    /** Filter window (Awakened Tier, price range). */
    FILTER("filter window"),

    /** Sort window (Price ↑ etc.). */
    SORT("sort window"),

    /**
     * Window "Enter Secondary Password" (Nov 9): appears after "Bid" until the game is restarted.
     * NOT yet checked on a phone screenshot (only a PC screenshot) – see README.
     */
    SECONDARY_PASSWORD("secondary password window"),

    /**
     * Nov 9: "Lost connection with game server." with a yellow Confirm button in the middle.
     * Nov 22: the bot waits a minute, then taps Confirm and reconnects (at most `maxReconnects` times per run, see
     * [AuctionBot] `connectionLost`); only after that, or with 0 reconnects allowed, it stops (StopReason.CONNECTION_LOST).
     * Derived from a PC screenshot – not yet checked on the phone.
     */
    CONNECTION_LOST("connection lost"),

    /**
     * Nov 11: loading screen – the whole screen is darkened, a golden star (six-pointed star in a ring)
     * spins in the middle. Then the bot just waits and taps nothing.
     */
    LOADING("game loading"),

    /** Another page in the auction house (Recommended, Hero Listing, …). */
    AUCTION_HOUSE_OTHER("other auction house page"),

    /** Not recognized – then the bot taps nowhere. */
    UNKNOWN("unknown"),
}

/**
 * The icon on the right of a row.
 * Working assumption from Nov 8 (seen in My Biddings): clock = I have the highest bid,
 * hammer = I bid, but was outbid. Still has to be confirmed on the phone.
 */
enum class Sign { NONE, CLOCK, HAMMER }

/** The buttons the bot knows. */
enum class GameButton {
    REFRESH, SORT, FILTER,
    MENU_AUCTION_MARKET, MENU_BIDDER_MARKET, MENU_MY_BIDS, TAB_BID,
    BID, CLOSE, CONFIRM,

    // Nov 9 (field test 1.8): deliberately NO button for "Cancel" in the confirm window – the bot never taps it
    // ("Decline after Bid does nothing there"), but closes with the red X ([CLOSE]).
    FILTER_OK, SORT_PRICE_ASC,

    /** Nov 9: sort order "Awakened Tier ↑" – so the copies that end soon are at the top. */
    SORT_RANK_ASC,

    /** Dec 1 (owner: buyouts as fast as possible): sort order "Buyout Price ↑" – the cheapest buyout at the top. */
    SORT_BUYOUT_UP,

    /** Filter window: left and right price field (Price Range). */
    FILTER_MIN, FILTER_MAX,

    /** Secondary password window: input field and "Verify" (never "Forgot Password"). */
    PASSWORD_FIELD, PASSWORD_OK,

    /**
     * Nov 22 (buyout): the yellow "Buyout Price" button in the Bid window. Only offered when it is YELLOW on THIS
     * screenshot (it is gray when the copy has no buyout). The bot taps it only with buyout switched on.
     */
    BUYOUT_PRICE,
}

/** What the bidding list is sorted by (label of the sort button). Dec 1: [BUYOUT] = "Buyout Price". */
enum class Sorting { PRICE, RANK, BUYOUT, UNKNOWN }

/**
 * Nov 26 (owner: "recognize the message by what it says, not by its width"): what the text in the band says, read by the
 * second text recognition (ML Kit). Only clear key words count; anything else that was read is [FOREIGN].
 */
enum class MessageKind {
    SUCCESS, FAILURE, TOO_OFTEN, LIMIT, FOREIGN;

    companion object {
        private val SUCCESS_TEXT = Regex("bidding\\s*success|check\\s*it\\s*in\\s*my\\s*bidd", RegexOption.IGNORE_CASE)
        private val FAILURE_TEXT = Regex("bid\\s*fail|lost\\s*the\\s*bid", RegexOption.IGNORE_CASE)
        private val TOO_OFTEN_TEXT = Regex("too\\s*frequent|retry\\s*in", RegexOption.IGNORE_CASE)
        private val LIMIT_TEXT = Regex("status\\s*code|code\\s*:?\\s*-\\s*7\\b", RegexOption.IGNORE_CASE)

        /** At least this many letters must have been read – a few stray characters are no text. */
        const val MIN_LETTERS = 6

        /**
         * null = no usable text (not read, too short) → the band's size decides as before. Two different key words at once
         * (e.g. "successful" and "too frequently") → [FOREIGN]: never guess.
         */
        fun extract(text: String?): MessageKind? {
            val t = text?.replace(Regex("\\s+"), " ")?.trim() ?: return null
            if (t.count { it.isLetter() } < MIN_LETTERS) return null
            val hits = listOfNotNull(
                SUCCESS.takeIf { SUCCESS_TEXT.containsMatchIn(t) },
                FAILURE.takeIf { FAILURE_TEXT.containsMatchIn(t) },
                TOO_OFTEN.takeIf { TOO_OFTEN_TEXT.containsMatchIn(t) },
                LIMIT.takeIf { LIMIT_TEXT.containsMatchIn(t) },
            )
            return hits.singleOrNull() ?: FOREIGN
        }
    }
}

/**
 * A message in a dark band in the middle of the screen (disappears after a few seconds).
 * [yTop]/[yBottom]: where the band is (0/0 = not known) – rows there are covered.
 * [xFrom]/[xTo]: Nov 26 – left and right end of the band (0/0 = not known), for reading its text.
 * [text]: Nov 26 – the text in the band (second text recognition); null = not read. Then [kind] says what it is, and the
 * size of the band only decides when there is no text.
 */
data class Message(
    val widthPx: Int,
    val yTop: Int = 0,
    val yBottom: Int = 0,
    val xFrom: Int = 0,
    val xTo: Int = 0,
    val text: String? = null,
) {
    /** Nov 26: what the text says (null = no usable text – then the width rules below decide). */
    val kind: MessageKind? get() = MessageKind.extract(text)

    /** Nov 26: was the message recognized by its TEXT (not only by the size of the band)? */
    val byText: Boolean get() = kind != null

    /** Short message in the Bid window = maybe "Server status code:-7" = already 50 bids (Nov 8). */
    val short: Boolean get() = widthPx < SHORT_LIMIT

    /**
     * Nov 9 (field test 1.8): as wide as the real "-7" message? Not every short message is the limit
     * (after the secondary password a different one came) – the bot only believes it together with My Biddings, see AuctionBot.
     */
    val likeLimit: Boolean get() = kind?.let { it == MessageKind.LIMIT } ?: widthLikeLimit

    /** The width rule for "-7" alone (also used for the short message right after the secondary password). */
    val widthLikeLimit: Boolean get() = abs(widthPx - LIMIT_WIDTH) <= LIMIT_TOLERANCE

    /**
     * Nov 9 (field test 1.9): "Bidding successful. Check it in My Biddings." comes after every bid,
     * stays 3–4 s over the list (1224 px wide on the reference phone) and confirms the bid.
     */
    val likeSuccess: Boolean get() = kind?.let { it == MessageKind.SUCCESS } ?: (widthPx >= SUCCESS_WIDTH - SUCCESS_TOLERANCE && widthPx <= SUCCESS_MAX_WIDTH)

    /**
     * Nov 22 (rate limit): two lines of text, like "Bid Failure: You have lost the bid for an awakened … at tier C-!"
     * (196 px high, 1524–1542 px wide on the real screenshots). One-line messages are 138–146 px high and at most ~1430 px
     * wide; the game wraps longer texts at ~1540 px, so a band from [FAILURE_MIN_WIDTH] on is a wrapped one too.
     */
    val likeFailure: Boolean get() = kind?.let { it == MessageKind.FAILURE } ?: widthLikeFailure

    private val widthLikeFailure: Boolean get() = (yBottom > yTop && yBottom - yTop >= TWO_LINE_MIN) || widthPx >= FAILURE_MIN_WIDTH

    /**
     * Nov 22 (rate limit): "Operated too frequently. Please retry in N second(s)." – one line, 1398–1428 px wide on the
     * real report screenshots (testimages/reports/20-42-45_image_08 … _11, 21-46-15_image_03 … _06). Wider than
     * "Bidding successful" (1152–1332 measured, known up to 1365), narrower than "Bid Failure" (two lines, from 1524).
     */
    val likeTooOften: Boolean get() = kind?.let { it == MessageKind.TOO_OFTEN } ?: (!widthLikeFailure && abs(widthPx - TOO_OFTEN_WIDTH) <= TOO_OFTEN_TOLERANCE)

    /**
     * Nov 22: a message the bot knows over the list ("Bidding successful", "Bid Failure") – it keeps tapping rows through it.
     * Nov 23 (review round 3): told apart only by the size of the band (any two-line band counts as "Bid Failure"), so it is
     * never a reason to tap "Bid" under a band – in the Bid window the bot waits until every band is gone.
     */
    val known: Boolean get() = likeSuccess || likeFailure

    /**
     * Nov 23 (review: unknown messages in the Bid window were tapped through): a message the bot knows in the Bid or confirm
     * window – "Bidding successful", "Bid Failure" or the form of "Server status code:-7" (short, ~762 px; the short message
     * right after the secondary password has the same form, field test 1.8). These do not pause the bot ("-7" is handled as
     * before); every other band there pauses it. Bid and Buyout are never tapped under ANY band (Nov 23, review round 3),
     * Confirm never under an unknown one.
     */
    val knownInWindow: Boolean get() = known || (short && (if (kind == null) widthLikeLimit else kind == MessageKind.LIMIT))

    /**
     * Does the band cover a row whose card starts at [cardsTop]? What counts is the content of the card
     * (numbers, image), not the border: if content and band overlap by at least [COVERED_MIN] px, it is covered.
     * A few pixels are enough: "Bid Failure" (taller band) touches the top of row 3 and makes the price and
     * attack value unreadable there – better treat it as covered (then the remembered values apply) than half-read.
     */
    fun covered(cardsTop: Int): Boolean = overlap(cardsTop) >= COVERED_MIN

    /** How many pixels (vertically) the band covers the card content at [cardsTop] (0 = not at all). */
    fun overlap(cardsTop: Int): Int {
        if (yBottom <= yTop) return 0
        val from = maxOf(cardsTop + CARD_TOP, yTop)
        val deadline = minOf(cardsTop + CARD_BOTTOM, yBottom)
        return (deadline - from).coerceAtLeast(0)
    }

    companion object {
        /** "Bid Failure: …" is about 1540 px wide, "Server status code:-7" about 760 px (measured on the reference phone). */
        const val SHORT_LIMIT = 1350
        const val LIMIT_WIDTH = 762
        const val LIMIT_TOLERANCE = 150

        /** "Bidding successful. Check it in My Biddings." – 1224 px on the reference phone (field test 1.9, two screenshots). */
        const val SUCCESS_WIDTH = 1224
        const val SUCCESS_TOLERANCE = 100

        /**
         * Nov 26 (report 2026-11-26_09-40-07, app 1.49): the same "Bidding successful" band measured 1224, 1254, 1320 and
         * 1332 px (its edges fade into the background). 1332 was outside 1224 ± 100, so the bot took it for an unknown
         * message, then for "too frequently", and paused 60 s after almost every bid (about 9 of 11 minutes idle).
         * Upper limit now [SUCCESS_MAX_WIDTH]; "too frequently" starts above it (see [TOO_OFTEN_TOLERANCE]).
         */
        const val SUCCESS_MAX_WIDTH = 1365

        /**
         * Nov 22: "Operated too frequently. Please retry in N second(s)." – 1398–1428 px (8 real screenshots).
         * Nov 26: tolerance 70 → 40 (1375–1455), so it no longer overlaps the wider "Bidding successful" band.
         */
        const val TOO_OFTEN_WIDTH = 1415
        const val TOO_OFTEN_TOLERANCE = 40

        /** Nov 22: from this height (px between the two bright lines) a band holds two lines of text (one line: 138–146). */
        const val TWO_LINE_MIN = 175

        /** Nov 22: a band at least this wide is a wrapped, two-line text ("Bid Failure"), whatever its measured height. */
        const val FAILURE_MIN_WIDTH = 1500
        const val COVERED_MIN = 8

        /** Content of a row: from this far below to this far below the top edge of the card (2712×1220). */
        const val CARD_TOP = 5
        const val CARD_BOTTOM = 145
    }
}

/**
 * Nov 9 (field test 1.9): a number was there (spots in the font color), but could not be read.
 * The app puts a full-resolution crop of it into the next error report (folder learnDigits/),
 * so that the missing digits can be learned from real screenshots.
 * [fieldRect]: what it is ("price", "time", "buyout", "value", "sg", "currentBidValue", "confirm", "counter").
 * [context]: how to recognize the spot (e.g. row and copy), goes into the file name.
 */
data class UnreadableNumber(val fieldRect: String, val x0: Int, val y0: Int, val x1: Int, val y1: Int, val context: String = "")

/**
 * A row (one copy) in the bidding list or in My Biddings.
 *
 * @param values     attack, HP, speed (the three numbers on the left) – the bot recognizes the copy by them.
 * @param tier     letter of the rank badge on the image (C, B, A …) – without +/-.
 * @param outbidCross red cross at the top right (only in My Biddings): outbid.
 * @param crossPoint Nov 11: center of this red X (to dismiss it), found on THIS screenshot – null = no X.
 */
data class Row(
    val topY: Int,
    val price: Int?,
    val buyoutPrice: Int?,
    val timeLeftSec: Int?,
    val hasTimeLeft: Boolean,
    val stats: List<Int?>,
    val sign: Sign,
    val outbidCross: Boolean = false,
    val tier: Char? = null,
    val performTap: Spot,
    /**
     * Nov 9 (field test 1.9): a message ("Bidding successful …") lies over this row – the numbers
     * on it are not readable. The bot then uses what it remembered about the row and taps through the
     * message (tested: that works).
     */
    val covered: Boolean = false,
    val crossPoint: Spot? = null,
) {
    /** How the bot recognizes the copy again (null if the values are not readable). */
    val id: String? get() = if (stats.size == 3 && stats.all { it != null }) stats.joinToString("-") else null

    /** Short description for the log. */
    fun text(): String = "${id ?: "?"} · ${price ?: "?"} SG · " +
        (timeLeftSec?.let { durationText(it) } ?: if (hasTimeLeft) "time ?" else "no time") +
        (if (sign != Sign.NONE) " · $sign" else "") +
        if (outbidCross) " · X" else ""
}

/** A rank selected in the filter window. */
data class FilterField(val tier: String, val point: Spot, val selected: Boolean)

/** Everything recognition found on a screenshot. */
data class Screen(
    val place: Place,
    val rows: List<Row> = emptyList(),
    /** Starry Gems at the top right. */
    val sg: Int? = null,
    /** "Bidding Items: N" in My Biddings. */
    val ongoingBids: Int? = null,
    /** "No bidding items." in My Biddings. */
    val noBids: Boolean = false,
    val notice: Message? = null,
    /** Bid window: "Current Bid: N". */
    val currentBidValue: Int? = null,
    /** Confirm window: "Starry Gems spent: N". */
    val confirmPrice: Int? = null,
    /** Nov 22 (buyout): Bid window "Buyout Price: N" (null = not readable or "--"). */
    val buyoutPrice: Int? = null,
    /**
     * Nov 23 (review round 3): Bid window – the number in the editable bid field between "−" and "+" (the amount a tap on
     * "Bid" really bids; normally Current Bid + 1). null = not readable, or a message band lies over it.
     */
    val bidField: Int? = null,
    /**
     * Nov 23: the bid field digit by digit, '?' for a digit that is there but not learned yet (e.g. "5?" for 53) – enough to
     * see many raised fields when [bidField] is not readable as a whole. null = nothing readable / a band over it.
     */
    val bidFieldPattern: String? = bidField?.toString(),
    val buttons: Map<GameButton, Spot> = emptyMap(),
    val filterFields: List<FilterField> = emptyList(),
    /** Filter window: how many characters are in the price fields (e.g. "10" = 2, "99999999" = 8). */
    val filterMinDigitCount: Int? = null,
    val filterMaxDigitCount: Int? = null,
    /** Bidding list: label of the sort button. */
    val sorting: Sorting = Sorting.UNKNOWN,
    /** Swipe path to push the list further down (from, to). */
    val swipePath: Pair<Spot, Spot>? = null,
    /** Nov 9: numbers that were there but not readable – for the learning images in the error report. */
    val unreadable: List<UnreadableNumber> = emptyList(),
    /**
     * Nov 11: size of the screenshot that all points (buttons, [Row.performTap], swipe path) refer to.
     * [Row.topY], on the other hand, is always in reference pixels (2712 × 1220). Needed for the tap lock at the top
     * and to convert swipe paths from reference pixels.
     */
    val imageWidth: Int = io.github.hustlebot.ihauctionbot.core.image.Image.REF_WIDTH,
    val imageHeight: Int = io.github.hustlebot.ihauctionbot.core.image.Image.REF_HEIGHT,
) {
    fun button(k: GameButton): Spot? = buttons[k]

    /** Point in reference pixels (2712 × 1220) → point on this screenshot. */
    fun fromReference(p: Spot): Spot = Spot(
        p.x * imageWidth / io.github.hustlebot.ihauctionbot.core.image.Image.REF_WIDTH,
        p.y * imageHeight / io.github.hustlebot.ihauctionbot.core.image.Image.REF_HEIGHT,
    )

    /** Point on this screenshot → reference pixels. */
    fun toReference(p: Spot): Spot = Spot(
        p.x * io.github.hustlebot.ihauctionbot.core.image.Image.REF_WIDTH / imageWidth,
        p.y * io.github.hustlebot.ihauctionbot.core.image.Image.REF_HEIGHT / imageHeight,
    )

    companion object {
        val UNKNOWN = Screen(Place.UNKNOWN)
    }
}

/** Reads the current screen. The Android app provides the real recognition, tests provide fakes. */
fun interface ScreenReader {
    fun readScreen(): Screen
}

/** All ranks that can be selected in the filter (Nov 8: only C- to SSS exist in the filter). */
val COPY_TYPES: List<String> = listOf("C-", "C", "C+", "B-", "B", "B+", "A-", "A", "A+", "S", "SS", "SSS")

/** The price goes up by this much SG with every bid (Nov 7: 17 → outbid at 18 → bidding again costs 19). */
const val BID_STEP = 1

/** An offer, the way the decider needs it. */
data class Offer(
    val id: String,
    val typeName: String,
    val quantity: Int = 1,
    val price: Int,
    val timeLeftSec: Int? = null,
    val ownBid: Boolean = false,
    val outbid: Boolean = false,
    val nextPrice: Int? = null,
    val bidButton: Spot? = null,
) {
    /** What the next bid costs: the shown value, otherwise current price + 1 SG. */
    val bidPrice: Int get() = nextPrice ?: (price + BID_STEP)

    /** Price per copy for a total price (default: the next bid). */
    fun pricePerCopy(total: Int = bidPrice): Double = total.toDouble() / quantity.coerceAtLeast(1)
}

/** Remaining time as text, e.g. "1 h 35 min" or "3 min 20 s". */
fun durationText(sec: Int): String {
    val h = sec / 3600
    val m = sec % 3600 / 60
    val s = sec % 60
    return when {
        h > 0 -> "$h h $m min"
        m > 0 -> "$m min $s s"
        else -> "$s s"
    }
}
