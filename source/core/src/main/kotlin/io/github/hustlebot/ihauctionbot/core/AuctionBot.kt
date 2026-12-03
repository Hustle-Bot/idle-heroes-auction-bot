package io.github.hustlebot.ihauctionbot.core

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/** An action on the screen that the app carries out. */
sealed interface Action {
    val reason: String

    /**
     * [durationMs]: how long the finger stays down. Nov 9 (field test 1.9: "Awakened Tier ↑" needed 4 taps):
     * a bit longer in the sort window, so the game reliably takes the tap.
     */
    data class Tap(val point: Spot, override val reason: String, val durationMs: Long = SHORT_TAP_MS) : Action

    /**
     * [holdMs]: Nov 11 (scrolling: "always exactly 5 new copies"): hold still this long at the end before the finger
     * is lifted – then the list does not keep sliding (no momentum) and is moved by exactly the swipe distance.
     */
    data class Swipe(
        val from: Spot,
        val toPoint: Spot,
        val durationMs: Long,
        override val reason: String,
        val holdMs: Long = 0,
    ) : Action

    /**
     * Tap a field and type text into it (Nov 9: price fields in the filter).
     * Afterwards the app reports with [AuctionBot.inputResult] whether it worked.
     */
    data class EnterText(val fieldRect: Spot, val text: String, override val reason: String) : Action

    /**
     * Enter the saved secondary password. The core does NOT know the password –
     * the app fetches it from its private storage itself and never writes it to the log.
     */
    data class EnterPassword(val fieldRect: Spot, override val reason: String) : Action

    /**
     * Nov 9 (speed): several actions quickly one after another, WITHOUT a screenshot in between –
     * e.g. in the filter window rank on/off and both price fields. Only taps and typing.
     * The app pauses [gapMs] between two actions and then reports with
     * [AuctionBot.inputResult] whether ALL inputs worked. It is checked on the next screenshot.
     */
    data class Series(val steps: List<Action>, val gapMs: Long, override val reason: String) : Action {
        init {
            require(steps.isNotEmpty()) { "Sequence without actions" }
            require(steps.all { it is Tap || it is EnterText }) { "Sequence: only taps and typing" }
        }

        val hasInputs: Boolean get() = steps.any { it is EnterText }
    }
}

/** Result of a step. */
sealed interface Outcome {
    /** Carry out an action, then continue after [nextStepMs]. */
    data class Act(val botAction: Action, val nextStepMs: Long) : Outcome

    /** Do nothing, just wait (e.g. limit full, message on screen). */
    data class Wait(val reason: String, val ms: Long) : Outcome

    /** Screenshot not understood – the app saves the screenshot for improvements. */
    data class Unsure(val reason: String, val ms: Long) : Outcome

    /** Done. With [StopReason.locks] the app turns the screen off. */
    data class Done(val reason: StopReason) : Outcome

    /** Paused – do nothing. */
    data object Paused : Outcome
}


/**
 * Waiting times in milliseconds. Nov 9: speed matters (often 5 copies end within 9 seconds).
 * Nov 9 (field test 1.7: "a bit slow, especially filter and Awakened Tier"): shorter.
 * After every action the next step still checks on the new screenshot whether it worked.
 */
data class Pace(
    val afterTapMs: Long = 450,
    /** Row tapped → Bid window opens. */
    val afterRowMs: Long = 450,
    /** "Bid" tapped → list, password or confirm window. */
    val afterBiddingMs: Long = 400,
    val afterConfirmMs: Long = 700,
    /**
     * Nov 11: after the swipe (finger lifted) this long until the first check screenshot (then the bot waits until the list
     * stands still). Nov 11 (speed): 200 → 100 ms – two screenshots check anyway whether it stands still.
     */
    val afterSwipeMs: Long = 100,
    val afterRefreshMs: Long = 1200,
    /** Filter closed with Confirm → list reloads. (Nov 9, field test 1.9: 1000 → 850 ms) */
    val afterFilterOkMs: Long = 850,
    /** Sort button tapped → sort window opens. */
    val sortOpenMs: Long = 350,
    /**
     * Nov 9 (field test 1.9: "Awakened Tier ↑" needed 4 taps): wait this long after the first screenshot with the
     * sort window until it is fully open – only then tap.
     */
    val sortExpandMs: Long = 300,
    /** "Awakened Tier ↑" chosen → list is sorted again. */
    val afterSortingMs: Long = 900,
    val afterInputMs: Long = 300,
    /** Pause between two actions of an [Action.Series]. */
    val sequenceGapMs: Long = 150,
    /** Nov 11 (scrolling): drag 5 rows = 905 pixels slowly (about 1 pixel per millisecond, no momentum). */
    val swipeDurationMs: Long = 900,
    /** Nov 11: short extra push so the first row is exactly at the top. */
    val correctionDurationMs: Long = 400,
    val messageMs: Long = 1000,
    val limitFullMs: Long = 5000,
    val unknownMs: Long = 2000,
    val pauseMs: Long = 1000,
    /** This many "unknown" in a row, then the bot stops (150 × 2 s ≈ 5 minutes). */
    val maxUnknownInRow: Int = 150,
    /**
     * Nov 9 (field test 1.10/1.11): after "-7" wait until the earliest end (from My Biddings) plus this much,
     * then try again.
     */
    val limitAfterRunMs: Long = 5000,
    /**
     * Wait at most this long in one go after "-7", then try again (if "-7" comes again: check again).
     * Nov 11: if cleaning up freed nothing, about 2 minutes until the next round (before: 5 minutes).
     */
    val limitWaitMaxMs: Long = 120_000,
    /** If My Biddings could not provide a remaining time: wait this long. */
    val limitWithoutTimeMs: Long = 60_000,
    /**
     * Nov 9 (field test 1.10/1.11): message over the list → check this often whether it is gone.
     * Nov 11 (speed, report 19:39: screenshots every ~0.49 s): 400 → 300 ms, then a screenshot comes every ~0.38 s (Android
     * does not deliver screenshots faster) – the first clear screenshot is seen ~0.05 s earlier on average.
     */
    val messageWaitMs: Long = 300,
    /** If a message lies over the list this long, the screenshot counts as uncertain (save screenshot); still no tapping. */
    val messageStuckMs: Long = 15_000,
    /** A window may take this long before the bot gives up on it. */
    val windowWaitMs: Long = 3000,
    /**
     * Nov 9: after "Bid" there is usually NO confirm window any more – the game goes straight to the list
     * (or first to the secondary password). If the Bid window is still there this long afterwards, the bot closes it.
     */
    val bidWaitMs: Long = 2000,
    /** Look for the clock on the row this long after a bid (confirms that it arrived). */
    val bidCheckMs: Long = 15_000,
    /** If the row still shows NO icon this long after the bid, the bid counts as not arrived. */
    val bidWithoutSignMs: Long = 2000,
    /**
     * Nov 9 (speed): this long after a tap an unknown screenshot is usually just a window that is
     * opening – then look again after [transitionPollMs] instead of after [unknownMs].
     */
    val transitionMs: Long = 3000,
    val transitionPollMs: Long = 300,
    /**
     * Wait this long after "Verify" before a returning password window counts as "wrong".
     * Nov 11 (emulator test: screenshots lagged up to 2 s behind – the password wrongly counted as wrong): 2000 → 4000 ms.
     */
    val passwordCheckMs: Long = 4000,
    /** Too little SG: wait this long, then look again. */
    val sgMissingMs: Long = 30_000,
    /**
     * Nov 9 (field test 1.8: opened the same row three times): after a cancelled or failed
     * attempt, do not open the row again for this long.
     */
    val lockRowMs: Long = 60_000,
    /**
     * Nov 9 (field test 1.8: message after the secondary password read as "50 bids"): this long after "Verify"
     * a message in the Bid window is NEVER the limit – just wait.
     */
    val messageAfterVerifyMs: Long = 3000,
    /** If the short message comes again within this time after a new attempt, it counts as the limit. */
    val limitSuspicionMs: Long = 120_000,
    /**
     * Nov 11 ("+" tap at the top): the same place must have been visible this long for a window to count as "steady" –
     * only then may its red X at the top be tapped (see [TapLock]).
     */
    val steadyMs: Long = 250,
    /** An action was stopped by the [TapLock]: wait this long, then look again. */
    val blockedMs: Long = 300,
    /**
     * Nov 11: after bidding a loading screen sometimes comes. This long after the last action an
     * unknown screenshot counts as "game loading" – the bot just waits (taps nothing, does not count it as unknown).
     */
    val loadingMs: Long = 30_000,
    val loadingPollMs: Long = 500,
    /** After the swipe: check this often whether the list stands still, and wait at most this long for it. */
    val steadyPollMs: Long = 200,
    val steadyWaitMaxMs: Long = 3000,
    /** Nov 11 (scrolling): hold still this long at the end of the swipe (no sliding). */
    val swipeHoldMs: Long = 250,
    /** Nov 11 (loading screen with golden star): just wait this long, after that the screenshot counts as uncertain. */
    val loadingUnsureMs: Long = 60_000,
    /** Nov 11 (cleaning up My Biddings): red X pressed → wait this long until the row is gone. */
    val afterCrossMs: Long = 450,
    /**
     * If the row is still there this long after the X, it is pressed again. Nov 12 (emulator: screenshots up to 4 s old –
     * the second X hit a different row): 2000 → 6000 ms. If the row goes away (normal case), this costs nothing.
     */
    val crossWaitMs: Long = 6000,
    /** If My Biddings shows no row for this long (and not "no bids"), the list counts as empty. */
    val emptyWaitMs: Long = 1500,
    /** Clean up in My Biddings for at most this long in one go, then back to the Bidding Market. */
    val cleanupMaxMs: Long = 300_000,
    /** Nov 11: after a cleanup because of our own count, the next one at the earliest this much later (no loop). */
    val roundGapMs: Long = 120_000,
    /**
     * Nov 11 (long run: second X → "+"): this long after our own tap on the red X no further X is tapped at the
     * top – the window is closing right now.
     */
    val xAfterWindowTapMs: Long = 4000,
    /**
     * Nov 11 (emulator test: after "Confirm" the screenshot still showed the filter window for 1–2 s): this long after
     * "Confirm" in the filter, a filter window on the screenshot counts as "closing" – type nothing, tap nothing.
     */
    val filterClosedWaitMs: Long = 3000,
    /**
     * Nov 12 (emulator run 13: screenshots up to 2.5 s in transit, screenshot still old up to 2 s after the tap, sometimes even an
     * older screenshot AFTER a newer one): this long after an action, every screenshot that still looks exactly like the
     * screenshot on which the action was decided counts as "old" – the bot just waits, taps nothing. A different
     * screenshot in between does NOT end this (an old one can come again afterwards). After this time without change the tap
     * counts as lost, and things go on normally.
     */
    val oldImageMs: Long = 6000,
    /** Like [oldImageMs], after "Bid", "Confirm" and "Verify" (the game waits for the server there). */
    val oldImageWindowMs: Long = 8000,
    /**
     * Dec 3 (live test 1.68, every bid waited 3–7 s): two copies at the same price have the same Bid window and the same
     * confirm window – the next copy's windows counted as "old" for up to [oldImageWindowMs]. Now: when the bot opens the
     * NEXT copy's Bid window, an earlier Bid window counts as old only this much longer; when it taps "Bid" there, an
     * earlier confirm window likewise (screenshots in transit). Everything else keeps its full time.
     */
    val oldScreenshotAfterSwitchMs: Long = 800,
    /**
     * Nov 11 (review: slow mobile network): after "Bid", "Confirm" or "Verify" the window closes
     * by itself as soon as the server answers. At home the list screenshot came after 0.5–0.8 s (report Nov 11); on a
     * mobile network the answer can take a few seconds. For this long afterwards the X at the top is NEVER tapped (unless
     * the game reports "-7" in the window – then it surely stays open). 10 s is more than ten times as long as usual and
     * only costs time if the window really does not close (rare).
     */
    val windowClosedWaitMs: Long = 10_000,
    /**
     * Nov 11 (review): if the window is still there this long after "Bid"/"Confirm"/"Verify" (despite the X from 10 s on),
     * something is wrong – stop (screen off, report) instead of tapping around at the top.
     */
    val windowStuckMs: Long = 20_000,
    /** Nov 11 (review): if the Bid window is visible this long in one go, the bot stops (never tap X forever). */
    val bidWindowMaxMs: Long = 30_000,
    /**
     * Nov 11 (review: bid 26 blindly with a maximum of 21): NEVER bid without a readable "Current Bid". Wait this long
     * (from the tap on the row) for a screenshot on which it is readable – usually 2–3 screenshots –, then close.
     */
    val currentBidWaitMs: Long = 2000,
    /** Nov 11 (review: "never wait silently forever"): a message may stay this long, then stop. */
    val messageStopMs: Long = 180_000,
    /**
     * Nov 26 (owner: "it taps row 3 before the covered row 2 – go from top to bottom"): a row under the message the bot does
     * not know from memory – wait for it this long (counted from when the band appeared; the toast lasts 3–4 s) instead of
     * skipping it. After that it is skipped as before (a band that stays must not hold up the whole list).
     * Off for now (26.11.): with 4500 ms the long runs "budget 600, top-up 5000" (seed 6: 609 > 600) and "bid field raised"
     * (seed 112) failed – the shifted timing brings out old weaknesses there. Switch on once they pass with it.
     */
    val coveredWaitMs: Long = 0,
    /** Nov 26: remembered rows (covered by a message) are used for this long – see [REMEMBERED_MAX_MS]. */
    val rememberedMaxMs: Long = REMEMBERED_MAX_MS,
    /** Nov 26 (owner): tap Bid at its learned position through a message band (see [AuctionBot.bidThroughMessage]). */
    val bidThroughMessage: Boolean = true,
    /**
     * Nov 26 (owner: "I was outbid, the bot does not go to My Biddings, does not bid again and does not dismiss them"): with
     * own bids running, look through My Biddings this often even when there is still room – bid again on outbid ones (red X)
     * while the price fits the rule, dismiss the rest. Before, only at 50 bids. 0 = off.
     * Off for now (26.11.): in the long runs "many messages", "overnight disturbances" and "bid field raised" the many extra
     * passes led to safety stops (unknown window after X, own bid above the maximum from an unseen raised field). the owner saw the
     * cleanup at 50 work. Switch on with e.g. 240_000 once those long runs pass with it.
     */
    val myBidsCheckMs: Long = 0,
    /**
     * Nov 26 (owner: "when it sees I was outbid, look in My Biddings"): a copy known as outbid that was not handled in a
     * pass yet brings the check forward – but at most this often (a pass takes up to ~1 minute).
     */
    val myBidsAfterOutbidMs: Long = 60_000,
    /** Nov 11 (review): secondary password missing – wait this long (maybe the user enters it), then stop. */
    val passwordMissingStopMs: Long = 300_000,
    /** Nov 11 (review): SG balance never readable – this long, then stop. */
    val sgUnreadableStopMs: Long = 300_000,
    /** Nov 11 (review): not a single remaining time readable in the list – this long, then stop. */
    val timeLeftUnreadableStopMs: Long = 600_000,
    /**
     * Nov 11 (review): in My Biddings, above the row there is one whose remaining time is 0 s or unreadable (it
     * may disappear in a moment) – wait at most this long, then go on anyway.
     */
    val endsSimultaneouslyWaitMaxMs: Long = 6000,
    /**
     * Nov 11 (long run): after the red X in My Biddings a different screen shows – wait this long (tap
     * nothing) before it counts as a foreign window and the bot stops (single dark screenshots do happen).
     */
    val foreignAfterCrossMs: Long = 2000,
    /**
     * Nov 23 (emulator runs 21 and 24): after the red X in My Biddings the Bid window of another row opened (the list
     * moved just before the tap). Wait at most this long for a steady window without a message, then stop as before.
     */
    val bidAfterCrossWaitMs: Long = 10_000,
    /** Nov 11 (field test 1.20): after the swipe, the check waits at most this long for a message to go away. */
    val messageCheckMaxMs: Long = 3000,
    /**
     * Nov 12 (review): if the bidding list shows not a single row after the swipe (it is loading more), wait at most this
     * long – then refresh and start over at the top (never go on unchecked).
     */
    val emptyAfterSwipeMaxMs: Long = 5000,
    /**
     * Nov 11 (long run): too little SG for any bid and none of our own bids is in front any more (nothing can bring SG
     * back) – wait this long, then stop (instead of waiting for hours with the screen on).
     */
    val sgAllStopMs: Long = 600_000,
    /**
     * Nov 12 (field test 1.31): if the money (SG budget or SG) is not enough for any copy in the list, the bot does not
     * page further, but looks at the top of the list this often (refresh) to see whether outbid bids brought SG back.
     */
    val moneyRecheckMs: Long = 25_000,
    /** Nov 12: the bot waits at most this long for money for a copy to become free again – then stop. */
    val moneyWaitMaxMs: Long = 70 * 60_000L,
    /**
     * Nov 12 (review): while waiting for money, none of our own bids may be in front for this long before the bot stops
     * (a single misread screenshot – hammer instead of clock – ends nothing).
     */
    val moneyFrontEmptyMs: Long = 60_000,
    /**
     * Nov 12 (field test 1.33): the bot remembers the prices of the copies it has seen this long. If the free
     * money is not enough for any of them, it waits right away (not only at the end of a long round).
     */
    val pricesRememberMs: Long = 5 * 60_000L,
    /**
     * Nov 22 (overnight, owner's decision): after "Lost connection with game server." wait this long, then tap the
     * yellow Confirm button of the dialog (reconnect).
     */
    val connectionWaitMs: Long = 60_000,
    /** Nov 22: if the Confirm button of that dialog is not recognized within this time after the wait, stop. */
    val connectionConfirmMaxMs: Long = 30_000,
    /** Nov 22: after Confirm, wait at most this long for the auction house to come back (loading star, unknown screens). */
    val reconnectMaxMs: Long = 180_000,
    /**
     * Nov 22 (overnight: game restart): a loading screen at least this long is probably a restart of the game – the
     * filter and the sort order are set again afterwards (as at the start).
     */
    val restartLoadingMs: Long = 25_000,
    /** Nov 22 (buyout): after the window closed, decide within this time whether the buyout went through (SG dropped). */
    val buyoutCheckMaxMs: Long = 15_000,
    /**
     * Nov 22 (buyout): an unknown screen this long after "Buyout Price" counts as an unknown confirmation window (longer
     * than a pop-up or a notification usually lasts).
     */
    val buyoutUnknownMs: Long = 30_000,
    /**
     * Nov 22 (rate limit, review before publishing): after the game's "Operated too frequently. Please retry in N second(s)."
     * the bot taps nothing for this long (counted from the first screenshot with the message, and never while the message is
     * visible). If the message comes again within [tooOftenSteadyMs] after the pause, the pause doubles – at most [tooOftenMaxMs].
     */
    val tooOftenPauseMs: Long = 5000,
    val tooOftenMaxMs: Long = 60_000,
    /** Nov 22: no "too frequently" for this long after a pause – the next pause starts at [tooOftenPauseMs] again, the count at 0. */
    val tooOftenSteadyMs: Long = 120_000,
    /**
     * Nov 22 (rate limit): two reloads of the list at least this far apart. Real reports (20-42-45, 21-46-15): "Awakened Tier ↑"
     * ~2 s after the filter's Confirm → "retry in 3 second(s)".
     * Nov 23 (review: "no lasting minimum gap"): ALWAYS – every reload of the list (refresh, filter Confirm, sort order) comes
     * at least this long after the one before, also while a copy that fits ends soon (before: only for 10 minutes after
     * "too frequently"). Bidding on visible rows, opening a Bid window and scrolling are not limited by it.
     */
    val queryGapMs: Long = 5000,
    /**
     * Nov 23: while the bot waits for [queryGapMs] although a copy that fits ends soon (or it just bid), it looks at the
     * visible rows this often (only screenshots, no reload) – a bid outbid on a visible row is bid again at once.
     */
    val queryGlanceMs: Long = 300,
    /**
     * Nov 23 (coordinator: "a rank's list was lost for the rest of the night"): price fields given up (they could not be filled
     * in) → try them again at a filter this long later, doubling with every failed try up to [priceFieldsRetryMaxMs]
     * (10, 20, 40 min). If none comes by itself, the bot opens the filter for it (always with [queryGapMs]).
     */
    val priceFieldsRetryMs: Long = 600_000,
    val priceFieldsRetryMaxMs: Long = 2_400_000,
    /**
     * Nov 23: sooner, if the game's filter may hold other prices that hide this rule's copies (see
     * [AuctionBot.priceFieldsAgain]) – but at most this often.
     */
    val priceFieldsUrgentMs: Long = 120_000,
    /** Nov 23: a rule's list empty, or only prices outside the rule, for this long (and over a reload) → filter suspected. */
    val priceFieldsSuspectMs: Long = 10_000,
    /** Nov 22: a message over the list the bot does not know (not "Bidding successful", not "Bid Failure"): no tap for this long. */
    val foreignMessagePauseMs: Long = 3000,
    /**
     * Nov 22 (review: "refreshes every 1.2 s all night"): if a round found nothing to bid and no copy that fits the rules ends
     * within [ENDING_SOON_SEC], the next refresh comes at the earliest this long after the last one – growing (×1.5) up to
     * [idleMaxMs] while nothing appears. A bid or a copy ending soon makes it fast again.
     */
    val idleMinMs: Long = 5000,
    val idleMaxMs: Long = 15_000,
    /** Nov 22: while waiting for the next refresh, look at the list this often (a copy may move into the rule's time window). */
    val idleLookMs: Long = 2000,
)

/** Nov 9: outbid this many times in a row (without a win), then switch to the next rank. */
const val MAX_OUTBID_IN_ROW = 5

/**
 * Nov 22 (rate limit): the game said "Operated too frequently" this many times in a row (no bid in between, each within
 * [Pace.tooOftenSteadyMs] after the pause before) – despite pauses of 5, 10, 20, 40 s. Then the bot stops ([StopReason.TOO_OFTEN]):
 * something is wrong, and pressing on would only annoy the game's server.
 */
const val TOO_OFTEN_MAX_IN_ROW = 5

/**
 * Nov 22 (review: refresh rate): a copy that fits a rule (price, rule's time window) and ends within this many seconds keeps
 * the refresh fast (as before) – the bot must see at once when it is outbid there. Otherwise a round without a bid
 * waits [Pace.idleMinMs] … [Pace.idleMaxMs] before the next refresh (an outbid bid with more than a minute left is
 * still seen in time). Long runs (EnduranceRunTest, "quiet market"): 180 s → refreshes −30 %, 60 s → −55 %, bids and copies
 * won the same.
 */
const val ENDING_SOON_SEC = 60

/** The finger stays down this long for a normal tap. */
const val SHORT_TAP_MS = 60L

/** Two rows count as in the same place if their top edges are this close together. */
const val SAME_SPOT_PX = 8

/**
 * Nov 22 (rate limit): these taps make the game reload the list from its server (refresh, filter Confirm, sort order).
 * Nov 23 (review round 3): the menu and tab taps too (Auction Market, Bidding Market, My Biddings, tab Items for Bidding) –
 * each of them loads a list, so they are under the same gap of [Pace.queryGapMs] (see [AuctionBot.navigationTooEarly]).
 */
/** Dec 1: the lowest price a copy can have in the game – a rule with a lower max price can never bid (buyout only). */
private const val GAME_MIN_PRICE = 10

/** Dec 2: timing line per bid ([AuctionBot] bidTimings) – at most this many wait reasons, given up after this long. */
private const val MAX_WAIT_REASONS = 6
private const val MAX_TIMING_MS = 60_000L
/** Dec 3: unrecognized screenshots for this long count like a loading screen (see AuctionBot.unknownSince). */
private const val UNKNOWN_AS_LOADING_MS = 2000L

private val LIST_QUERY = setOf(
    GameButton.REFRESH, GameButton.FILTER_OK, GameButton.SORT_RANK_ASC, GameButton.SORT_PRICE_ASC, GameButton.SORT_BUYOUT_UP,
    GameButton.MENU_AUCTION_MARKET, GameButton.MENU_BIDDER_MARKET, GameButton.MENU_MY_BIDS, GameButton.TAB_BID,
)

/** After these taps the list shows other rows – what was remembered (Nov 9) is forgotten. */
private val LIST_CHANGES = setOf(
    GameButton.REFRESH, GameButton.FILTER, GameButton.FILTER_OK, GameButton.SORT, GameButton.SORT_RANK_ASC, GameButton.SORT_PRICE_ASC, GameButton.SORT_BUYOUT_UP,
    GameButton.MENU_AUCTION_MARKET, GameButton.MENU_BIDDER_MARKET, GameButton.MENU_MY_BIDS, GameButton.TAB_BID,
)

/**
 * Nov 11 (long run, review): after a tap on these buttons a window closes by itself as soon as the game
 * answers (see [Pace.windowClosedWaitMs]). For our own X, [Pace.xAfterWindowTapMs] applies.
 */
private val WINDOW_BUTTONS = setOf(GameButton.BID, GameButton.CONFIRM, GameButton.PASSWORD_OK, GameButton.BUYOUT_PRICE)

/** Nov 22 (reconnect): these screens mean "the game is back in the auction house". */
private val AUCTION_HOUSE = setOf(Place.MARKET, Place.MY_BIDS, Place.MARKET_DISPLAY, Place.AUCTION_HOUSE_OTHER)

/**
 * Nov 22 (reconnect): windows of the auction house the bot knows how to close safely (red X, never Cancel) – after a
 * reconnect they count as "back" too. Not the secondary password window (nothing is typed without a bid of our own).
 */
private val AUCTION_HOUSE_WINDOW = setOf(Place.BID, Place.CONFIRM, Place.FILTER, Place.SORT)

/** Nov 9 (field test 1.9): tap a bit longer in the sort window (before, it needed 4 taps). */
const val LONG_TAP_MS = 110L

/**
 * Nov 9 (field test 1.10/1.11): tapping through the "Bidding successful …" message (with remembered rows)
 * made the bot restless – so it waited until the screenshot was clear again.
 * Nov 11 (field test 1.20, new rule): "It can just keep bidding, like I do: remember the prices and positions of the
 * rows from the first look and bid." A message came every few seconds, and every time the bot waited.
 * Now it keeps bidding: free rows as read, covered ones from the last clear screenshot (at most
 * [REMEMBERED_MAX_MS] old, same position in the list, the free rows unchanged). In the Bid window the readable
 * "Current Bid" decides after that (never blind).
 * Nov 22 (rate limit, review before publishing): this applies only to the messages the bot knows ("Bidding successful",
 * "Bid Failure", see [Message.known]). The game's "Operated too frequently" message stops all taps for a pause, and a
 * message over the list the bot does not know holds the next tap back for [Pace.foreignMessagePauseMs] (see [AuctionBot]).
 */
const val THROUGH_MESSAGE_TAP = true

/**
 * Nov 11 (field test 1.20): the clear screenshot a covered row is taken from may be at most this old.
 * Nov 26 (report 2026-11-26: row 2 under "Bidding successful" was skipped, row 3 tapped first): tried 20 s – in the long run
 * "budget 600, top-up 5000" (seed 61) the bot then stopped at 429 SG (an old weakness of raising the start after a top-up
 * showed up). Kept at 5 s; instead a covered row not known from memory is waited for ([Pace.coveredWaitMs]), and Bid through
 * the message makes the trip into the Bid window short enough for the memory to stay fresh more often.
 */
const val REMEMBERED_MAX_MS = 5000L

/**
 * Nov 9 (field test 1.9): this long after our own bid the row often still shows the old icon
 * (e.g. the hammer) – during this time the copy counts as "mine" (in front) and is not tapped again.
 */
const val BID_FRESH_MS = 4000L

/**
 * Nov 9 (field test 1.8): a short message in the Bid window counts as the 50 limit right away if My Biddings
 * shows at least (limit − LIMIT_BUFFER) running bids. (Nov 12: cleaning up only starts at the full limit –
 * this buffer only decides whether a "-7" message is believable.)
 */
const val LIMIT_BUFFER = 5

/** The amount in the confirm window may be this much below the bid from the Bid window (otherwise misread). */
const val AMOUNT_TOLERANCE = 2

/**
 * Nov 11 (long run): "Current Bid" may be this much above the price in the list (someone just bid).
 * If it is further above, probably a different copy opened (the list moved) – do not bid
 * (otherwise the bot might outbid its own bid).
 */
const val MAX_PRICE_JUMP = 2

/**
 * Nov 11 (long run): if an auction in My Biddings ends in this few seconds, its row disappears in a moment and
 * the rows below move up. Then tap nothing at or below it until the list stands still again.
 */
const val ENDS_SHORTLY_SEC = 3

/**
 * Nov 12 (emulator run 13: screenshots up to 2 s old): in the Bid window "auction is ending" already applies from this many
 * seconds (estimated) – the remaining time comes from a screenshot that may itself already be a bit old.
 */
const val ENDS_NOW_WINDOW_SEC = 5

/** Nov 11 (field test 1.20): a button must be this close to its learned position (pixels). */
const val BUTTON_SPOT_PX = 12

/** Nov 26: the Buyout button is this far below the Bid button (real: ~253 px, fake game: 245 px). */
val BUYOUT_BELOW_BID_PX = 200..310

/** Nov 26: the visible lower edge of a covered Bid button is found at most this far below its learned middle. */
const val BID_EDGE_PX = 50

/**
 * Nov 12 (review): this long after our own bid the SG display at the top right may still show the old balance
 * (report Nov 11: the deduction showed after ~2 s at the latest). During this time a HIGHER balance that is read does not count.
 */
const val SG_DISPLAY_AFTER_BID_MS = 3000L

/** The bot tries this often to close the confirm window with X, then it stops. */
const val MAX_X_ATTEMPTS = 3

/** This many passes (to the end of the list, refreshed in between) without a bid, then the next rank. */
const val EMPTY_PASSES = 2

/** This many rows fit fully on the screen in My Biddings (reference phone: 4). */
const val MY_BIDS_VISIBLE = 4

/**
 * Reason when opening My Biddings – only after "-7" (Nov 9) or at about 50 by our own count (Nov 11).
 * There the outbid bids (red X) are bid on again or dismissed – otherwise they keep counting towards the 50.
 */
const val LIMIT_CHECK = "My Biddings: opening – 50 bids, bid again on outbid ones or dismiss them"

/** Nov 11: in My Biddings the first card (list at the very top) starts here (reference), then one every 181 pixels. */
const val MY_FIRST_TOP = 374

/** Swiping in My Biddings: "up" (list back to the start) starts here and drags 3 rows down. */
const val MY_UPWARD_START_Y = 450

/** The red X of the same row is pressed at most this often, pushed on/pushed up at most this often. */
const val MAX_CROSS_ATTEMPTS = 2

/**
 * Nov 23 (emulator runs 21 and 24): the red X in My Biddings may open the Bid window of ANOTHER row (the list moved
 * between the screenshot and the tap). The bot closes such a window (never bids there) at most this often per clean-up;
 * the next time it stops as before ([StopReason.UNKNOWN_AFTER_X]).
 */
const val MAX_BID_AFTER_CROSS = 2

/**
 * Nov 12 (field test 1.33: "the X does not work" on 3 rows – all shortly before or after the end of their auction): if
 * an auction is over or ends in this many seconds, the bot does not press its red X (the game does not accept it
 * then, the row goes away by itself).
 */
const val CROSS_END_SEC = 15

/**
 * Nov 12 (field test 1.33: in My Biddings almost after every push "moved further than expected – one row
 * back"): afterwards the last row should not be at the very top (there was only 9 pixels of leeway), but this far below.
 */
const val MY_EDGE_PX = 60
const val MAX_MY_SWIPES = 40
const val MAX_UPWARD_SWIPES = 30

/**
 * Nov 11 (scrolling: "always exactly 5 new copies, not 4 and a half"): position of the rows in the bidding list
 * (reference 2712 × 1220). At the very top the first card starts at [FIRST_ROW_TOP], each further one [ROW_GAP] lower
 * (314, 495, 676, 857, 1038).
 */
const val FIRST_ROW_TOP = 314
const val ROW_GAP = 181

/** The first row may deviate this much from [FIRST_ROW_TOP] after scrolling without pushing again. */
const val ALIGN_TOLERANCE = 24

/**
 * The game may not accept swipes this short – the finger never drags shorter. If less than this is missing after the swipe,
 * the page is aligned well enough. ([alignment]: if the correction would be shorter, go one whole row further back –
 * then a copy already seen is there again, better that than skipping one.)
 */
const val CORRECTION_MIN_PX = 30

/**
 * Swiping in the list: column and start point (reference). Start at the bottom of the list, drag upwards.
 * x = 1356 like the previous swipe path (there is no button there, only the remaining time).
 * Nov 12 (emulator run 16: after a long swipe from y 1150 the home screen appeared): with gesture navigation
 * a swipe that starts at the bottom edge means "go home". So every swipe starts at least
 * [TapLock.SWIPE_EDGE_BOTTOM] pixels above the bottom edge (1220 − 200 = 1020; before 1150 = only 70 pixels).
 */
const val SWIPE_X = 1356
const val SWIPE_START_Y = 1020

/** For the correction downwards (list back a bit): start here and drag down (reference). */
const val CORRECTION_START_Y = 600

/**
 * Nov 11 (field test 1.20): the finger never drags higher than this (the header bar is above).
 * Nov 12: 200 instead of 160 (see [TapLock.SWIPE_TOP_MIN_Y]). So the finger drags at most 820 pixels –
 * enough for 5 rows (905 pixels of list) from a ratio of 1.11 (reference phone: 1.14 → 794 pixels).
 */
const val SWIPE_END_MIN_Y = TapLock.SWIPE_TOP_MIN_Y

/** Nov 11 (field test 1.20): the very first swipe of a run (ratio never measured yet) only goes this many rows. */
const val MEASURE_SWIPE_ROWS = 2

/** Nov 11 (field test 1.20): the best explanation must be better than the second best by this many pixels, otherwise look back. */
const val SWIPE_SAFE_PX = 80

/** Nov 11 (field test 1.20): the bot pushes the list back this far to find a copy already seen. */
const val LOOKBACK_PX = 272

/**
 * Nov 11 (long run): if the list moved too far, the bot pushes it back so far that the next copy is
 * about this many pixels below the topmost position – and is then satisfied as long as it is at most
 * [BACK_OK_MAX_PX] below (it is fully visible; only a part at the bottom is missing then).
 */
const val BACK_TARGET_PX = 45
const val BACK_OK_MAX_PX = 110

/**
 * Nov 12 (field test 1.31): from this much finger travel a swipe is "long" (slow, [Pace.swipeDurationMs]), below that
 * "short" ([Pace.correctionDurationMs]: pushing on, looking back). Short swipes move the list by a different amount than long ones
 * (report 1.31: long 1.14 times, short about 1.3 times) – the bot learns both ratios separately.
 */
const val LONG_SWIPE_PX = 300

/** Nov 12: the bot only learns short swipes from this much finger travel (below that the game swallows part of it). */
const val SHORT_LEARN_MIN_PX = 100

/** Nov 12: upper limit for the ratio of short swipes (lower limit as for the long ones). */
const val SHORT_RATIO_MAX = 2.0

/**
 * Nov 12 (field test 1.33: "wanted 905, moved 1283", "wanted 886, moved 564" – the ratio jumped between 0.93
 * and 1.24): a measurement more than this much (25 %) off the learned ratio does not count – only the third
 * such one in a row (then something really changed).
 */
const val SWIPE_OUTLIER = 0.25

/**
 * Nov 12 (field test 1.33: outlier "wanted 905, moved 1283" – the bot would not have recognized that reliably from
 * the row grid, two copies would have been missed): the big swipe goes so far that the last copy already seen is still
 * visible at the very top (40 pixels below the topmost position). So after EVERY big swipe the bot measures exactly how far
 * the list moved, and then pushes the rest with a short swipe (5 new copies). Before: big swipe,
 * look back, push on (3 swipes) – now 2. If the copy is not visible, something happened: look back.
 */
const val OVERLAP_PX = ROW_GAP + 40

/** Nov 11 (field test 1.20): at most this many push-on/look-back swipes per page. */
const val MAX_SWIPE_STEPS = 8

/**
 * Nov 12 (long run with many messages): when looking back and when pushing on in steps, a copy already known
 * should come here (top edge) – at the very top, but surely still fully visible.
 */
const val KNOWN_TOP_Y = FIRST_ROW_TOP + 40

/** Nov 11 (field test 1.20): limits for the learned ratio "moved / dragged". */
const val SWIPE_RATIO_MIN = 0.5
const val SWIPE_RATIO_MAX = 1.5

/** Two screenshots count as "list stands still" if no row moved more than this many pixels. */
const val STILL_TOLERANCE_PX = 2

/**
 * Nov 11: swipe so far that the row after the last fully visible one ([lastTop]) is exactly at
 * [FIRST_ROW_TOP] – at least 1, at most 5 rows. Aligned page (last at 1038): 905 pixels.
 */
fun swipeReach(lastTop: Int): Int =
    (lastTop + ROW_GAP - FIRST_ROW_TOP).coerceIn(ROW_GAP, 5 * ROW_GAP)

/**
 * Nov 11: if the first fully visible row ([firstOne], reference) is not at [FIRST_ROW_TOP], there is a half-covered
 * row above it. The list is then pushed DOWN so far that exactly this row is at the very top –
 * so no copy is ever skipped (at worst one already seen is there again).
 * null = already fits. Example (field test 1.13): first row at 411 → 84 pixels down.
 */
fun alignment(firstOne: Int?): Int? {
    if (firstOne == null) return null
    if (kotlin.math.abs(firstOne - FIRST_ROW_TOP) <= ALIGN_TOLERANCE) return null
    val gone = (FIRST_ROW_TOP - firstOne).mod(ROW_GAP)
    return if (gone < CORRECTION_MIN_PX) gone + ROW_GAP else gone
}

/**
 * The bot's flow. Every call of [step] looks at the screen once and does
 * at most ONE action. After every action the next
 * step checks on the new screenshot whether it worked.
 *
 * Flow (Nov 9):
 *  1. Filter: tap the rank of the rule (deselect the old one), set the price fields to the min/max price of the rule
 *     (otherwise the right one says 99999999), Confirm. If the list still shows the old rank afterwards → refresh.
 *  2. Sort order "Awakened Tier ↑": so the copies that end soon are at the top.
 *  3. Bid from the top: clock = I am in front → nothing; hammer = outbid → bid again (+1); no remaining time
 *     (auction already over) → skip. Only up to the max price and never more than the SG allow.
 *     Bidding: row → Bid window (check Current Bid; Nov 23: and the bid field, never under a message band) → Bid (never
 *     Buyout) → secondary password if needed → confirm window (amount ≤ max price + 1) → Confirm.
 *  4. If only copies that end later come, or the list is at its end → refresh, start over at the top.
 *  5. Next rank (next rule) if there was nothing to bid twice in a row until the end
 *     or I was outbid 5 times in a row. After the last rule, the first one again.
 *  6. Nov 9 (field test 1.10/1.11): if a message lies over the list ("Bidding successful …"), nothing is
 *     tapped until the screenshot is clear again. My Biddings is ONLY opened after "Server status code:-7" (50 bids).
 *  7. Nov 11: there the bot goes through the whole list from top to bottom. Outbid bids (red X at the top right)
 *     keep counting in the game until the X is pressed: if the price still fits the rule → bid again, otherwise → press X
 *     (makes room). Rows with a clock stay. Then back to the Bidding Market and keep bidding. If no room
 *     was freed, it waits until the earliest end (+5 s, at most about 2 minutes). Nov 11: besides after "-7" also
 *     when our own count ([BidManager.records]) reaches 50 – at most once every 2 minutes.
 *  8. Nov 11: loading screen (all dark, golden star) → just wait, tap nothing.
 *  9. Nov 22 (rate limit): "Operated too frequently. Please retry in N second(s)." → tap nothing for 5 s (10, 20, 40, 60 s if
 *     it comes again soon); the 5th time in a row → stop ([StopReason.TOO_OFTEN]). An unknown message over the list → no tap
 *     for 3 s. See [gameBrake]. Nov 23 (review): the same for an unknown message in the Bid or confirm window – and there
 *     nothing is ever tapped while it is visible (only the red X closes the window, after the usual waits).
 * 10. Nov 22 (review: refresh rate): a round without a bid and without a fitting copy ending within [ENDING_SOON_SEC] →
 *     the next refresh only 5 s after the last one (growing to 15 s). See [refreshWait].
 *     Nov 23 (review): at most one reload of the list (refresh, filter Confirm, sort order) every 5 s, ALWAYS
 *     ([Pace.queryGapMs], see [queryTooEarly]).
 * 11. Nov 23 (review): the SG budget counts what THIS run spent, net (bought + bids in front; outbid bids give their SG
 *     back) – from the SG balance and from the bot's own bookkeeping, the larger counts (see [budgetSpent]).
 */
class AuctionBot(
    rules: List<SearchRule>,
    private val stop: StopCondition,
    private val reader: ScreenReader,
    val bids: BidManager = BidManager(),
    private val pace: Pace = Pace(),
    private val logger: (String) -> Unit = {},
    /**
     * Is a secondary password saved? (The core does not know the password itself.)
     * The app sets this before every step – so a password entered during the run takes effect right away.
     */
    hasSecondaryPassword: Boolean = false,
    /**
     * SG balance at the start of this run (for the SG budget). The app saves it so that it is kept after a
     * crash/restart within the same run; on a new run it is null (then it is read).
     */
    startSg: Int? = null,
    /** Tap through a message lying over the list? Default: see [THROUGH_MESSAGE_TAP]. */
    private val viaMessageTap: Boolean = THROUGH_MESSAGE_TAP,
    /**
     * Nov 11 (field test 1.20): ratio "list moved / finger dragged" from the last run (the app saves
     * [swipeRatio] after every run). null = none yet – then the bot measures on the first swipe.
     */
    swipeRatioStart: Double? = null,
    /**
     * Nov 22 (overnight, owner's decision): after "Lost connection" the bot waits [Pace.connectionWaitMs], taps Confirm
     * and waits for the game to come back – at most this many times per run (the next loss is a stop). 0 = stop at once
     * (the behaviour before Nov 22).
     */
    private val maxReconnects: Int = 5,
    /**
     * Nov 22 (owner): buy copies outright ("Buyout Price") – for rules with [SearchRule.buyoutMax]. Default off: then
     * the bot bids exactly as before and never touches the Buyout button.
     */
    private val buyoutOn: Boolean = false,
    /**
     * Nov 23: another driver instead of the bidding flow (see [Driver]; only the maintainer's private build sets one).
     * null = the bidding bot exactly as before.
     */
    private val driver: Driver? = null,
) {
    /** What I am about to do. */
    private sealed interface Phase {
        data object Search : Phase
        /**
         * [release]: Nov 11 (long run: bid 14 with 13 SG): a reason to close the window was already found on a
         * screenshot (only the X had to wait for a steady screenshot). That stays – a later, worse-read
         * screenshot must not turn it back into "bid after all".
         */
        data class BidOpen(
            val goal: Target,
            val since: Instant,
            val release: Close? = null,
            /**
             * Nov 12 (review): "Current Bid" on the last steady screenshot – if the price in the row was not readable,
             * the bot only bids once it was read the same twice in a row.
             */
            val currentBidBefore: Int? = null,
        ) : Phase
        data class BidTapped(val goal: Target, val since: Instant) : Phase

        /**
         * Nov 22 (buyout): "Buyout Price" was tapped at [since]; [sgBefore] = SG balance just before.
         * Dec 3: [confirmedAt] = when "Confirm" was tapped in the game's "Confirm purchasing directly?" window.
         */
        data class BuyoutTapped(val goal: Target, val since: Instant, val sgBefore: Int?, val confirmedAt: Instant? = null) : Phase
        data class Confirmed(val goal: Target, val since: Instant) : Phase
        /**
         * Set the filter. Nov 9 (speed): first everything in ONE [Action.Series] (rank on/off + both
         * price fields), then check once. If that does not work, step by step ([single]).
         */
        data class FilterSet(
            val tier: String,
            val openArea: Int = 0,
            val taps: Int = 0,
            val step: FilterStep = FilterStep.RANK,
            val single: Boolean = false,
        ) : Phase
        data class FilterCheck(val tier: String, val refreshedOnce: Boolean = false) : Phase
        data object Sort : Phase
        /** Dec 3: [buyout] = the secondary password came after "Buyout Price" (then [goal] is null). */
        data class Password(val goal: Target?, val entered: Boolean, val checkedAt: Instant?, val buyout: BuyoutTapped? = null) : Phase
    }

    private enum class FilterStep { RANK, MIN, MAX, DONE, CHECK_FOLLOWUP }

    /** Nov 11 (long run): why the Bid window is closed without a bid (see [Phase.BidOpen.release]). */
    private data class Close(val why: String, val text: String?, val locks: Boolean)

    /** The copy being bid on right now. */
    private data class Target(
        val id: String,
        val rule: SearchRule,
        val price: Int,
        val timeLeftSec: Int?,
        val rebid: Boolean,
        /** Nov 9: when tapped, the row lay under the "Bidding successful …" message (value from memory). */
        val viaMessage: Boolean = false,
        /** Nov 11: bidding again from My Biddings (when cleaning up after "-7") – the game goes back there afterwards. */
        val fromMyBids: Boolean = false,
        /**
         * Nov 11 (review): [price] comes from a readable "Current Bid" in the Bid window. Only then may the
         * confirm window trust the Bid window when the amount is unreadable.
         */
        val currentBidRead: Boolean = false,
        /** Nov 11 (field test 1.20): was the price in the row readable? (Otherwise only the game's filter counts.) */
        val listPriceKnown: Boolean = true,
        /** Nov 12 (review): when the auction ends (from the remaining time when tapped; null = unknown). */
        val endAt: Instant? = null,
        /** Nov 22 (buyout): the row was opened to buy it outright for this many SG ("Buyout Price" in the list). */
        val buyout: Int? = null,
        /** Nov 23 (review round 3): what the bid field showed when "Bid" was tapped (for the log line "Bid placed"). */
        val bidField: String? = null,
    )

    /**
     * Nov 11: cleaning up My Biddings after "-7". Outbid bids (red X at the top right of the row) keep counting
     * towards the 50 in the game until the X is pressed. So the bot goes through the WHOLE list from top to bottom:
     * if the shown price still fits the rule (price ≤ max price, so bid ≤ max price + 1; remaining time, SG,
     * budget) → bid again. Otherwise → press the red X (frees a slot). Rows with a clock stay as they are.
     */
    private class Cleanup(
        val start: Instant,
        /** Nov 11: because of our own count (about 50 in My Biddings) – not because of "-7". */
        val viaCount: Boolean = false,
        /** Nov 26: the regular check ([Pace.myBidsCheckMs]) – the whole list, even with fewer than 50. */
        val checkup: Boolean = false,
    ) {
        /** Nov 26: copies seen with the clock (in front) in this pass – to notice a list that is not up to date. */
        val withClock = HashSet<String>()

        /** Nov 26: My Biddings was refreshed once in this pass (never more often). */
        var refreshedOnce = false

        /**
         * Nov 26: copies known as outbid when the pass began (from the Bidding Market). Reading My Biddings updates the
         * bookkeeping – a list that is not up to date (clock) would make them "in front" again, so they are kept here.
         */
        val outbidAtStart = HashSet<String>()

        var firstLook = true

        /** All copies visible in the list during this pass (for counting if the counter is unreadable). */
        val seen = HashSet<String>()
        val dismissedIds = HashSet<String>()

        /** This many actions in this pass (before the first one, "-7" may still be a false alarm). */
        var botActions = 0

        /** Copies that are done in this pass (bid again, dismissed or given up). */
        val finished = HashSet<String>()

        /** Bidding again did not work here (copy → reason) – then the X is pressed. */
        val noRebid = HashMap<String, String>()
        val crossAttempts = HashMap<String, Int>()
        var rebidCount = 0
        var dismissed = 0

        /** When the seen bids end (for the waiting time, in case no slot is freed). */
        val ends = HashMap<String, Instant>()

        /** Is the list at the very top? (First push it up until it does not move any more.) */
        var topChecked = false
        var toTopSwipes = 0
        var swipes = 0
        var atEnd = false

        /** Rows of the last screenshot – only when two screenshots in a row are the same, the list stands still. */
        var prior: MyView? = null

        /** Since when the rows stand still but are not read the same (a number is flickering). */
        var wobblingSince: Instant? = null
        var emptySince: Instant? = null
        var swipe: MySwipe? = null

        /** Bidding again right now: copy and the price that was shown in My Biddings. */
        var rebid: Pair<String, Int>? = null

        /** Just pressed the red X. */
        var gone: CrossTap? = null
        var menuAttempts = 0

        /** Nov 23: how often a Bid window opened after the red X in this clean-up (see [MAX_BID_AFTER_CROSS]). */
        var bidAfterCross = 0

        /** Nov 23: when the bot decided to close such a Bid window (old screenshots of it are not tapped, see [AuctionBot.step]). */
        var bidClosedAt: Instant? = null

        /** Nov 11 (review): since when "an auction is about to end" applies (wait only a short time for it). */
        var endsSimultaneouslySince: Instant? = null
    }

    /**
     * Nov 11: what My Biddings shows on a screenshot: copy and icon (X/clock) per row, and the top edges.
     * Two screenshots are "the same" if the same rows are there and none moved more than [STILL_TOLERANCE_PX].
     */
    private class MyView(val rows: List<String>, val topY: List<Int>) {
        fun staysSame(o: MyView?): Boolean =
            o != null && topY.size == o.topY.size && topY.zip(o.topY).all { (x, y) -> kotlin.math.abs(x - y) <= STILL_TOLERANCE_PX }

        fun sameAs(o: MyView?): Boolean = staysSame(o) && rows == o!!.rows
    }

    /** Nov 11: swiping in My Biddings – how was the list before, and what should be visible afterwards? */
    private class MySwipe(
        val before: MyView,
        val beforeTop: Map<String, Int>,
        val firstId: String?,
        val firstTop: Int?,
        /** The last fully visible row before – it must still be visible afterwards (at the top), otherwise something is missing. */
        val lastId: String?,
        val shouldBe: Int,
        val toTop: Boolean,
        val back: Boolean = false,
    )

    /** Nov 11: the red X of a row was pressed ([before] = rows on the screenshot before). */
    private class CrossTap(val lookupKey: String, val id: String?, val before: MyView, val at: Instant, val text: String) {
        /** Since when something other than My Biddings is visible after the X. */
        var foreignSince: Instant? = null
    }

    /**
     * Nov 9: after a bid, check on the row whether it arrived (clock = I am in front).
     * [wasNew]: was there already one of our own bids on this copy before (then it was a re-bid)?
     * Nov 22 (review): [atMost] = the rule's highest bid (max price + 1); [tooHigh] = a row price above it, read once
     * with our clock on the row (read the same a second time → stop, see [checkLastBid]).
     */
    private data class Check(
        val id: String,
        val since: Instant,
        val wasNew: Boolean,
        val withoutSign: Int = 0,
        val atMost: Int = Int.MAX_VALUE,
        val tooHigh: Int? = null,
    )

    /** Only rules the game knows in the filter (C- to SSS). Order = priority (Nov 8). */
    val activeRules: List<SearchRule> = rules.filter { it.active && it.valid && it.copyTier in COPY_TYPES }

    @Volatile
    var paused: Boolean = false

    @Volatile
    private var stopped: StopReason? = null

    @Volatile
    var hasSecondaryPassword: Boolean = hasSecondaryPassword

    /** For display: too little SG for any bid (bot is waiting). */
    @Volatile
    var tooLittleSg: Boolean = false
        private set

    /** For display: the game wants the secondary password, but none is saved. */
    @Volatile
    var passwordMissing: Boolean = false
        private set

    /**
     * SG balance at the start (for the budget). The app saves it on every change.
     * Nov 23 (review: "the SG budget can grow"): raised when a steady balance is ABOVE it (SG came in from outside, see
     * [startRaise]) – a higher balance never creates extra budget.
     */
    @Volatile
    var startSg: Int? = startSg
        private set

    /**
     * Nov 11 (long run): SG check when counting purchases (see [BidManager.evaluate]) – only if the
     * bot read the start SG itself. After a restart within the same run it does not know the earlier bids.
     */
    private val sgSync = startSg == null

    /** Since when the SG balance has been read unchanged, and when the last bid was placed (for a reliable SG check). */
    private var sgSameSince: Instant? = null
    private var lastBidAt: Instant? = null

    /** Nov 11: SG balance read last (shown in reports). */
    val lastSgState: Int? get() = lastSg

    /**
     * For display: this many SG are planned since the start (spent + in running bids). Nov 23: the same number the budget
     * uses ([budgetSpent]), worked out at the end of every step (the app reads it from its own thread).
     */
    @Volatile
    var sgPlanned: Int? = null
        private set

    /** For display: budget planned – the bot waits for running bids. */
    @Volatile
    var budgetPlanned: Boolean = false
        private set

    /** Nov 11: for display – bought + leading copies are enough for the goal, the bot waits. */
    @Volatile
    var goalPlanned: Boolean = false
        private set

    /** For display (Nov 9): the SG balance at the top right has never been readable – the bot does not bid. */
    @Volatile
    var sgUnreadable: Boolean = false
        private set

    /** Result of the app's last text input (null = no answer yet). */
    @Volatile
    private var input: Boolean? = null

    /**
     * Can the price fields be filled in? (null = not tried yet, false = no → check prices ourselves)
     * Nov 23: false is no longer for good – they are tried again later ([priceFieldsAgain]).
     */
    var priceFieldsWork: Boolean? = null
        private set

    private var end: Instant? = null
    private var started = false
    private var unknownInRow = 0
    private var phase: Phase = Phase.Search
    private var ruleNumber = 0

    /** Which rank the filter in the game is set to right now (null = I don't know → set it myself). */
    var filterTier: String? = null
        private set
    private var filterFailedAttempts = 0

    /** Nov 11 (long run): this many times in a row the price fields did not work, although they worked once before. */
    private var priceFieldsError = 0

    /**
     * Nov 11 (field test 1.20): for which rank and max price the price fields in the game's filter were last reliably
     * entered and applied with Confirm (null = not certain).
     */
    private var filterMaxSet: Pair<String, Int>? = null

    // Nov 23 (coordinator): price fields given up are tried again later – see [priceFieldsAgain].

    /** Did the price fields work at least once in this run? */
    private var priceFieldsAlreadyWorked = false

    /** How long the bot waits before the next try after giving up (0 = not given up yet; 10, 20, 40 min). */
    private var priceFieldsPauseMs = 0L

    /** From when the price fields are tried again (null = not given up). */
    private var priceFieldsRetryFrom: Instant? = null

    /** When the bot last tried them again sooner because the filter may hold other prices (at most every 2 min). */
    private var priceFieldsUrgentAt: Instant? = null

    /** The bot asked for a filter with a new try of the price fields (from the bidding list). */
    private var priceFieldsRequested = false

    /** This filter tries the price fields although they were given up. */
    private var priceFieldsThisTime = false

    /** Min and max price last entered in the game's filter and confirmed (null = not known, e.g. at the start). */
    private var filterPricesConfirmed: Pair<Int, Int>? = null

    /**
     * An input failed since then: one of the two fields may hold something else now (long run: "10–60" confirmed, a failed
     * input left "20" in the max field – the B- list stayed empty).
     */
    private var filterPricesUnsure = false

    /** Since when the list of the current rule looks filtered by other prices (empty, or only prices outside the rule). */
    private var wrongListSince: Instant? = null

    /** For tests and the log: how often the bot tried the price fields again after giving them up. */
    var priceFieldsRetryAttempts: Int = 0
        private set

    /**
     * Does the list only show copies up to the max price of [rule] because of the game's filter?
     * Nov 22 (buyout): NOT when the filter is wider than the rule (buyout maximum above the max price) – then the list also
     * shows copies above the max price, and an unreadable price must never count as "fits".
     */
    private fun priceThroughFilter(rule: SearchRule): Boolean =
        priceFieldsWork == true && filterTier == rule.copyTier && filterMax(rule) == rule.maxPrice &&
            filterMaxSet == (rule.copyTier to rule.maxPrice)

    /**
     * Nov 22 (coordinator): the max price entered in the game's filter. With buyout on and a buyout maximum above the rule's
     * max price, the filter goes up to the buyout maximum – a copy's current bid is never above its buyout price, so every
     * buyout candidate shows up. Bids are still only placed on rows whose price is at most the rule's max price (checked per row,
     * in the Bid window and in the confirm window).
     */
    private fun filterMax(rule: SearchRule): Int =
        if (buyoutOn && rule.buyoutMax != null) maxOf(rule.maxPrice, rule.buyoutMax) else rule.maxPrice

    /**
     * Dec 1 (owner: "buyouts as fast as possible, but smooth"): with buyout on, a rule whose max price is below the game's
     * lowest price ([GAME_MIN_PRICE]) can never bid – it only buys out. Its list is sorted by "Buyout Price ↑"
     * (cheapest buyout at the top), it never bids, and it refreshes at the shortest allowed gap.
     */
    private fun buyoutOnly(rule: SearchRule): Boolean = buyoutOn && rule.buyoutMax != null && rule.maxPrice < GAME_MIN_PRICE

    /** The sort order the bot wants for [rule] – "Awakened Tier ↑" (ending soon at the top), buyout-only "Buyout Price ↑". */
    private fun wantedSort(rule: SearchRule): Sorting = if (buyoutOnly(rule)) Sorting.BUYOUT else Sorting.RANK

    private fun sortName(s: Sorting): String = if (s == Sorting.BUYOUT) "Buyout Price ↑" else "Awakened Tier ↑"

    private var sortAttempts = 0
    private var beforeSwipes: List<String>? = null
    private val attempt = HashMap<String, Int>()
    private var lastSg: Int? = null
    private var biddedInPass = false
    private var emptyPasses = 0

    /** Nov 12 (field test 1.31): the cheapest bid of this round for which the budget or SG were not enough (null = none). */
    private var tooExpensiveInRound: Int? = null

    /**
     * Nov 12 (field test 1.31): the money (SG budget or SG) is not enough for any copy in the list – this is what the
     * cheapest one would need (null = the money is enough). The bot then does not page further and waits visibly (see [checkMoney]).
     */
    @Volatile
    private var moneyMissingFor: Int? = null
    private var moneyMissingByBudget = false
    private var moneyMissingSince: Instant? = null
    private var moneyRecheckFrom: Instant? = null
    private var moneyFrontEmptySince: Instant? = null

    /** Nov 22 (reconnect): since when the "Lost connection" dialog is visible (null = not right now). */
    private var connectionLostSince: Instant? = null

    /** Nov 22 (reconnect): when Confirm was tapped – the bot now waits for the auction house (null = not reconnecting). */
    private var reconnectSince: Instant? = null

    /** Nov 22: how often the bot reconnected in this run (for the app and the log). */
    var reconnects: Int = 0
        private set

    /** Nov 22 (buyout): copies for which the Buyout button was tapped (or the attempt was given up) – never again. */
    private val buyoutAttempted = HashSet<String>()

    /** Dec 3: copies on which "Buyout Price" was tapped once more after the secondary password (at most once each). */
    private val buyoutAfterPassword = HashSet<String>()

    /** Nov 22 (buyout): after the window closed – did the SG drop by the buyout price? */
    private class BuyoutCheck(val goal: Target, val sgBefore: Int?, val at: Instant)
    private var buyoutCheck: BuyoutCheck? = null

    /** Nov 22 (buyout): copies bought outright in this run. */
    var buyoutBought: Int = 0
        private set

    /** Nov 22 (buyout): stop with this reason at the next step (the screenshot before was marked "uncertain" to be saved). */
    private var stopAfterImage: StopReason? = null

    // ---------------- Nov 22: the game's rate limit ("Operated too frequently") and the refresh rate ----------------

    /** Until when the bot taps nothing because of a message of the game (null = no pause). For tests and display. */
    var tooOftenPauseUntil: Instant? = null
        private set

    /** Since when a message that holds the bot back ("too frequently" or unknown) has been visible (null = none right now). */
    private var throttleMessageSince: Instant? = null

    /** When the last such message appeared (start of the last pause). */
    private var throttleEventAt: Instant? = null

    /** When the last pause ended (for "comes again soon" and the calm period). */
    private var pauseOverAt: Instant? = null

    /** Was the current pause caused by "too frequently" (log "pause over")? */
    private var pauseTooOften = false

    /** Level of the pause: 1 = [Pace.tooOftenPauseMs], 2 = twice as long … (0 = calm). */
    private var tooOftenTier = 0

    /** "Too frequently" this many times in a row without a bid in between (stop at [TOO_OFTEN_MAX_IN_ROW]). For tests and display. */
    var tooOftenInRow: Int = 0
        private set

    /** How often the game said "too frequently" in this run (unknown messages that came again soon count too). */
    var tooOftenMessages: Int = 0
        private set

    /** When the bot last made the game reload the list ([LIST_QUERY]: refresh, filter Confirm, sort order). */
    private var lastQueryAt: Instant? = null

    /**
     * Nov 23 (review): reloads of the list held back at the very last moment because the last one was less than
     * [Pace.queryGapMs] ago (see [step]). The flow already waits before that – for tests this stays 0.
     */
    var queryThrottled: Int = 0
        private set

    /** The bot is waiting this long between two refreshes because there is nothing to do (0 = refresh fast, as before). */
    private var idleMs = 0L

    /** Until when a copy that fits a rule ends soon (then refresh fast). */
    private var endingSoonUntil: Instant? = null

    /** For tests and display: how many refreshes the bot held back because there was nothing to do. */
    var idleWaited: Int = 0
        private set

    /** Nov 12 (field test 1.33): what the copies seen last would cost (id → bid, when seen). */
    private val pricesSeen = HashMap<String, Pair<Int, Instant>>()

    /** Nov 12: this many measurements in a row did not fit the learned ratio (long / short). */
    private var outliersInRow = 0
    private var shortOutliersInRow = 0

    /**
     * For display (Nov 12): this many SG would be needed for the cheapest copy the money is not enough for right now
     * (null = the money is enough). In addition [budgetPlanned] (budget) or [tooLittleSg] (SG) shows the hint at the IH button.
     */
    val moneyMissingForSg: Int? get() = moneyMissingFor
    private var passwordConfirmed = false
    private var sgUnreadableReported = false
    private var pendingCheck: Check? = null

    /**
     * Nov 9 (field test 1.8: opened and cancelled the same row three times): rows that are NOT opened again
     * until this time – after every cancelled or failed attempt.
     */
    private val blockedUntil = HashMap<String, Instant>()

    /** When "Verify" was last tapped – shortly after that a message in the Bid window is never the limit. */
    private var verifyAt: Instant? = null

    /** How many times "Bid" was tapped, and at which tap the last suspicious short message came. */
    private var bidTaps = 0
    private var limitSuspicion: Pair<Instant, Int>? = null

    /** This many times in a row tried to close the confirm window with the red X. */
    private var confirmXInRow = 0

    /** Nov 11 (long run): when Bid, Confirm, Verify or a red X was last tapped (see [Pace.xAfterWindowTapMs]). */
    private var windowTapAt: Instant? = null

    /** Nov 11 (long run): when the bot itself last tapped a red X (Bid or confirm window). */
    private var xTapAt: Instant? = null

    /**
     * Nov 12 (emulator run 13): what visibly changes on a screenshot because of a tap – place, message, rows
     * (values, position, price, icon), prices and fields in the windows. Without clocks and SG (those change by themselves).
     */
    private data class Fingerprint(
        val place: Place,
        val notice: Triple<Boolean, Boolean, Boolean>?,
        val rows: List<String>,
        val ongoing: Int?,
        val noItems: Boolean,
        val bidAmount: Int?,
        val confirmWindow: Int?,
        val filter: List<Boolean>,
        val digitCounts: Pair<Int?, Int?>,
        val sorting: Sorting,
    )

    private fun fingerprint(b: Screen) = Fingerprint(
        place = b.place,
        notice = b.notice?.let { Triple(it.short, it.likeLimit, it.likeSuccess) },
        rows = b.rows.map { z -> "${z.id ?: "?"}@${z.topY / 15}:${z.price}:${z.sign}:${z.outbidCross}" },
        ongoing = b.ongoingBids,
        noItems = b.noBids,
        bidAmount = b.currentBidValue,
        confirmWindow = b.confirmPrice,
        filter = b.filterFields.map { it.selected },
        digitCounts = b.filterMinDigitCount to b.filterMaxDigitCount,
        sorting = b.sorting,
    )

    /** Nov 12: screenshots on which the bot last acted – until when a screenshot that looks the same counts as "old". */
    private val oldImages = ArrayList<Pair<Fingerprint, Instant>>()

    /** Nov 12: this many times a tap was not made because the screenshot still looked old (for tests and the log). */
    var oldImageWaited = 0
        private set

    /** Nov 11 (emulator test): when "Confirm" was last tapped in the filter (see [Pace.filterClosedWaitMs]). */
    private var filterOkAt: Instant? = null

    /** Is [at] less than [Pace.xAfterWindowTapMs] ago? (Then a window may be closing right now.) */
    private fun recent(at: Instant?, current: Instant): Boolean =
        at != null && Duration.between(at, current).toMillis() < pace.xAfterWindowTapMs

    /**
     * Nov 11 (review): after "Resume" a completely different window may be open than before the pause. What the bot
     * was about to do (tap Bid, tap X …) no longer applies – look at everything anew, continue nothing from old screenshots.
     */
    private fun afterThePause() {
        wasPaused = false
        priorPlace = null
        placeSince = null
        if (phase is Phase.BidOpen || phase is Phase.BidTapped || phase is Phase.Confirmed || phase is Phase.Password) {
            phase = Phase.Search
        }
        afterSwipe = null
        beforeSwipes = null
        cleanup?.let {
            it.prior = null
            it.gone = null
            it.swipe = null
            it.rebid = null
        }
        logger("Resumed after the pause – looking at everything anew")
    }

    /** Nov 11 (long run): since when there has been too little SG and none of our own bids is in front any more. */
    private var sgAllSince: Instant? = null

    /** Nov 11 (field test 1.20): where the Bid button is in the fully open window (learned; null = not yet). */
    var bidButtonLearned: Spot? = null
        private set

    /** Nov 11 (field test 1.20): since when "Bidding successful" has been visible without a break (null = not right now). */
    private var successSince: Instant? = null

    // Nov 11 (review: "never wait silently forever"): since when the bot has been waiting for something that does not come.
    private var bidMessageSince: Instant? = null

    /**
     * Nov 23 (review round 3): the last screenshot of a Bid window with a message band on it. While a band lies over the
     * window the bot does not tap Bid – the short waits for a readable "Current Bid" or the Bid button count only from the
     * end of the band (otherwise a single unreadable screenshot right after a band closed the window).
     */
    private var bidMessageLast: Instant? = null
    private var myMessageSince: Instant? = null
    private var passwordMissingSince: Instant? = null
    private var sgUnreadableSince: Instant? = null
    private var timeLeftUnreadableSince: Instant? = null

    /** Nov 11 (review): was the bot paused in the last step? (After "Resume" look at everything anew.) */
    private var wasPaused = false

    /**
     * Nov 11 (review: a misread SG balance counted right away): the SG balance read last (raw) and the one
     * last read the same twice in a row. Higher balances only count once they were read the same twice.
     */
    private var sgRaw: Int? = null
    private var sgTwice: Int? = null

    /** Time of the current step (for timing, Nov 9: "where does the time go?"). */
    private var clock: Instant = Instant.EPOCH
    private var filterStart: Instant? = null
    private var sortStart: Instant? = null
    private var bidStart: Instant? = null

    /**
     * Nov 12 (field test 1.33): SG balance when the bot tapped the row for the running bid. If the display
     * already shows the deduction before the bid is recorded, it is not subtracted again (otherwise the bot saw too little SG
     * for a few seconds and skipped affordable copies).
     */
    private var sgAtBidStart: Int? = null

    /** Until when an unknown screenshot counts as "window is opening" (after every action). */
    private var transitionUntil: Instant? = null

    /** Since when the current message over the list has been visible (null = none right now). */
    private var messageSince: Instant? = null

    /**
     * Nov 9: if the Bid window did not open after a tap THROUGH the message, the bot no longer taps through
     * the message in this run, but waits again until it is gone.
     */
    private var viaMessageFails = false

    /** Since when the sort window has been open (Nov 9: only tap once it is fully open). */
    private var sortWindowSince: Instant? = null

    /** Nov 11 ([TapLock]): place of the last screenshot and since when it has been visible without a break. */
    private var priorPlace: Place? = null
    private var placeSince: Instant? = null

    /** Did the screenshot before already show the same place (for at least [Pace.steadyMs])? Applies to the current step. */
    private var placeSteady = false

    /** Nov 11 (loading screen): until when an unknown screenshot counts as "game loading" (after every action). */
    private var loadingUntil: Instant? = null

    /** Nov 11: since when the loading screen with the golden star has been visible (null = not right now). */
    private var loadingSince: Instant? = null

    /**
     * Nov 11 (long run): when the last loading screen was over. The time while the game is loading does not count
     * as "window does not close" – after loading, the window gets the full waiting time again.
     */
    private var loadingOverAt: Instant? = null

    /**
     * Dec 3 (long runs): since when the screenshots are not recognized (a pop-up, a dark image; the bot taps nothing). If
     * that lasted [UNKNOWN_AS_LOADING_MS] or longer, it ends like a loading screen ([loadingOverAt]): before, a pop-up of
     * 10-20 s while waiting after "Bid" counted as "window does not close" and stopped the bot.
     */
    private var unknownSince: Instant? = null

    /** Nov 11: cleaning up My Biddings after "-7" or at about 50 (null = not right now). */
    @Volatile
    private var cleanup: Cleanup? = null

    /** For tests and display: is My Biddings being cleaned up right now? */
    val cleansUp: Boolean get() = cleanup != null

    /** Nov 11: cleaning up because of our own count only again from then on (null = any time). */
    private var nextPassFrom: Instant? = null

    /**
     * Nov 11 (scrolling): after the swipe first wait until the list stands still (two screenshots with the same
     * rows), then check whether the row AFTER the last one seen before is exactly at the top, and push on if needed.
     *
     * Nov 11 (field test 1.20: "corrects nicely, but scrolls clearly too far"): the bot keeps track of how far the
     * list really moved since the page before the big swipe ("reference") ([drifted]). It knows this exactly when
     * a copy of the reference page is still visible; otherwise it follows from the row grid (one card every 181 pixels)
     * and the learned ratio "moved / dragged" ([swipeRatio]). If that is not certain (first swipe, the list
     * kept sliding, two possibilities almost equally good), it briefly looks back until a copy of the reference page
     * shows up again. That way no copy is ever skipped.
     */
    private data class AfterSwipe(
        /** From here on the finger should be lifted (swipe + holding still over). */
        val since: Instant,
        /** Copies of the reference page and where they were (id → top edge). */
        val baseline: Map<String, Int>,
        /** Top edge of the last fully visible row of the reference page. */
        val baselineLast: Int,
        /** The list should move this far in total (then the row after the last one seen is at the top). */
        val goal: Int,
        /** This is how far it moved before the last swipe (known or estimated). */
        val before: Double,
        /** How far the last swipe probably moved it (finger × ratio; + = up). */
        val expected: Double,
        /** Finger travel of the last swipe (pixels; + = dragged up). */
        val span: Int,
        /** Was the last swipe the big one (5 rows or measuring swipe)? Then the ratio is measured. */
        val main: Boolean,
        /** Copies on the screenshot right before the last swipe (for short swipes: measure exactly). */
        val beforeThat: Map<String, Int>,
        /** How far the big swipe probably moved the list and how long it was (for the measurement afterwards). */
        val mainBefore: Double,
        val mainLength: Int,
        /** Movement of the short swipes measured exactly since the big swipe (for measuring the big one). */
        val shortSum: Double = 0.0,
        /** Everything measured exactly since the big swipe? (Otherwise [before] is only estimated.) */
        val exact: Boolean = false,
        /** Top edges of the rows on the last screenshot (null = none yet after the swipe). */
        val priorTop: List<Int>? = null,
        /** Did the list still move after the finger was lifted? (Then the estimate is uncertain.) */
        val slidAfter: Boolean = false,
        /** This many swipes (pushing on, looking back) since the big one. */
        val steps: Int = 0,
        /** Was the estimate before the last swipe certain? */
        val priorSure: Boolean = false,
        /** Has the movement of the big swipe been measured yet (ratio learned)? */
        val mainMeasured: Boolean = false,
        /** Were all short swipes since the big one measured exactly (against the screenshot before)? */
        val shortExact: Boolean = true,
        /** Since when a message has been covering rows during the check (null = not right now). */
        val messageSince: Instant? = null,
        /**
         * Nov 12: could the big swipe not drag far enough (finger at most up to [SWIPE_END_MIN_Y])? Then it
         * is enough if the next copy is fully visible – one is missing at the bottom, the next page makes up for it.
         */
        val capped: Boolean = false,
        /**
         * Nov 12 (long run with many messages): the last screenshot on which it was certain how far the list had
         * moved – its copies (id → top edge) and the distance. If one of them shows up again, the bot measures exactly
         * (before, it looked back up to three times after an uncertain push).
         */
        val anchor: Map<String, Int> = emptyMap(),
        val anchorScrolled: Double = 0.0,
        /**
         * Nov 12 (review): ratio and number of measurements BEFORE measuring the big swipe. If it turns out afterwards
         * that the list was at its end, the measurement is taken back (see [checkAfterSwipe]).
         */
        val beforeMeasurement: Pair<Double, Int>? = null,
    )

    private var afterSwipe: AfterSwipe? = null

    /**
     * Nov 12 (field test 1.31): ratio "moved / dragged" of the SHORT swipes (pushing on, looking back);
     * null = not measured yet (then [swipeRatio] applies).
     */
    var swipeRatioShort: Double? = null
        private set


    /**
     * Nov 11 (field test 1.20): how far the list really moves in the bidding list, divided by the
     * finger travel (1.0 = exact; 1.3 = 30 % too far). The bot learns more with every big swipe. The app may
     * save the value and pass it in on the next run ([AuctionBot] parameter `swipeRatioStart`).
     */
    var swipeRatio: Double = swipeRatioStart?.coerceIn(SWIPE_RATIO_MIN, SWIPE_RATIO_MAX) ?: 1.0
        private set

    /**
     * Nov 12 (review: "safety first"): a start value from the app counts as ONE measurement (before: as two). It
     * comes from an earlier run – if it is no longer right (e.g. 1.0 instead of 1.2), the estimate from the row grid was
     * "certainly" one row off, and a copy was missing on EVERY page. That is why the first big swipe of every run is
     * a short measuring swipe (2 rows, then a copy of this page is still visible) – it checks the start value exactly.
     */
    private val swipeMeasuredStart = if (swipeRatioStart != null) 1 else 0

    /**
     * This many times the ratio has been measured (0 = never; a start value from the app counts as 1). As long as nothing
     * has been measured in this run yet ([swipeMeasuredStart]), the big swipe is a measuring swipe.
     */
    private var swipeMeasured = swipeMeasuredStart

    /** For tests and display: this many times the [TapLock] stopped an action. */
    var blockedTaps: Int = 0
        private set

    /** Time at which the bot stops because of the end time (null = no end time). */
    val endTime: Instant? get() = end

    val currentRule: SearchRule? get() = activeRules.getOrNull(ruleNumber)

    /**
     * Nov 27 (owner): the copy (row id "atk-hp-speed") whose Bid window the bot opened or is bidding on right now; null
     * otherwise. Read only – a build may note down what the window shows (Recent Transactions) for the right copy.
     */
    val bidCopy: String? get() = when (val p = phase) {
        is Phase.BidOpen -> p.goal.id
        is Phase.BidTapped -> p.goal.id
        is Phase.BuyoutTapped -> p.goal.id
        is Phase.Confirmed -> p.goal.id
        else -> null
    }

    /**
     * Nov 9 (field test 1.9): what the bot wants to bid right now (null = nothing). The app writes it into the name
     * of the learning images ("Current Bid" should show bid − 1, the confirm window the bid).
     */
    val expectedBid: Int? get() = goalOf(phase)?.price

    fun stopByHand() {
        stopped = StopReason.BY_HAND
    }

    /** The app reports whether the text input ([Action.EnterText], [Action.EnterPassword]) worked. */
    fun inputResult(ok: Boolean) {
        input = ok
    }

    fun step(current: Instant): Outcome {
        val e = stepInternal(current)
        bidTimings(e, current)
        sgPlanned = lastSg?.let { budgetSpent(it) }
        // Nov 23 ([Driver]): the driver's own lock checks EVERY action of the run – also those of the bot's own paths.
        val l = driver
        if (l != null && e is Outcome.Act) {
            l.lock(e.botAction, lastScreen)?.let { why ->
                blockedTaps++
                logger("Action refused (${l.name}): ${e.botAction.reason} ($why) – stopping, tapping nothing")
                return finish(StopReason.DRIVER_LOCK)
            }
        }
        // Review Nov 23: a stop the driver decided itself goes through [finish] too (stop line in the log, the bot stays
        // stopped if it is asked again).
        if (e is Outcome.Done && stopped == null) return finish(e.reason)
        return e
    }

    // ---------------- Dec 2 (live test: ~4 s on the confirm window before "Confirm"): timing in the log ----------------

    /** When "Bid" was tapped for the bid in progress (null = none). */
    private var bidTappedAt: Instant? = null

    /** When the confirm window of that bid was first recognized (null = not yet). */
    private var confirmWindowAt: Instant? = null

    /** Why the bot waited between "Bid" and "Confirm" (screen: reason, each once, at most [MAX_WAIT_REASONS]). */
    private val waitReasons = LinkedHashSet<String>()

    /**
     * One log line per bid: "Bid" → confirm window → "Confirm", with the reasons the bot waited in between – to find out where
     * the seconds go (on BlueStacks the bot tapped Confirm only ~4 s after the window appeared, the game then needed 0.5 s).
     */
    private fun bidTimings(e: Outcome, current: Instant) {
        val reason = (e as? Outcome.Act)?.botAction?.reason
        if (reason != null && reason.startsWith("Bid for ")) {
            bidTappedAt = current
            confirmWindowAt = null
            waitReasons.clear()
            return
        }
        val bid = bidTappedAt ?: return
        val place = lastScreen.place
        if (place == Place.CONFIRM && confirmWindowAt == null) confirmWindowAt = current
        when {
            reason != null && reason.startsWith("Confirm ") -> {
                val window = confirmWindowAt
                logger(
                    "⏱ Bid → confirm window " + (window?.let { duration(bid, it) } ?: "?") +
                        " → Confirm " + (window?.let { duration(it, current) } ?: "?") +
                        (if (waitReasons.isEmpty()) "" else " · waited: " + waitReasons.joinToString("; ")),
                )
                bidTappedAt = null
            }
            reason != null -> if (place != Place.CONFIRM && place != Place.BID && place != Place.SECONDARY_PASSWORD) bidTappedAt = null
            Duration.between(bid, current).toMillis() > MAX_TIMING_MS -> bidTappedAt = null
            else -> {
                val text = when (e) {
                    is Outcome.Wait -> e.reason
                    is Outcome.Unsure -> "unsure: " + e.reason
                    else -> null
                }
                if (text != null && waitReasons.size < MAX_WAIT_REASONS) waitReasons += "${place.name}: ${text.take(70)}"
            }
        }
    }

    /** Nov 23: the screen of the current step (for the [Driver] lock in [step]). */
    private var lastScreen: Screen = Screen.UNKNOWN

    private fun stepInternal(current: Instant): Outcome {
        clock = current
        stopped?.let { return Outcome.Done(it) }
        if (!started) {
            started = true
            end = stop.endTime(current)
            if (driver != null) {
                // Nov 23: another driver – no rules, no filter of its own; the driver does everything (see [Driver]).
                logger("Start: ${driver.name} (no bidding)")
            } else {
                logger("Start. Rules: ${activeRules.joinToString("; ")}")
                if (activeRules.isEmpty()) return finish(StopReason.NO_RULE)
                phase = Phase.FilterSet(activeRules.first().copyTier)
            }
        }
        checkStop(current)?.let { return it }
        stopAfterImage?.let { return finish(it) }
        if (paused) {
            wasPaused = true
            return Outcome.Paused
        }
        if (wasPaused) afterThePause()

        val picture = reader.readScreen()
        lastScreen = picture

        // Nov 11 (TapLock): is the same place already visible on the screenshot before (and for a little while)?
        placeSteady = picture.place == priorPlace && placeSince?.let { Duration.between(it, current).toMillis() >= pace.steadyMs } == true
        if (picture.place != priorPlace) {
            priorPlace = picture.place
            placeSince = current
        }

        // Nov 9: "Lost connection with game server." → (back then) stop, tap nothing, screen off.
        // Nov 22 (overnight, owner's decision): now first wait, then tap Confirm and wait for the game (see [connectionLost]).
        if (picture.place == Place.CONNECTION_LOST) return connectionLost(picture, current)
        connectionLostSince?.let {
            // The dialog went away without our Confirm (the game reconnected by itself, or a single misread screenshot):
            // treat it like a reconnect (not counted) – wait for the auction house, then filter and sort as at the start.
            logger("\"Lost connection\" is gone without Confirm – waiting for the auction house")
            connectionLostSince = null
            if (reconnectSince == null) reconnectSince = current
        }
        reconnectSince?.let { since ->
            if (picture.place in AUCTION_HOUSE || picture.place in AUCTION_HOUSE_WINDOW) {
                logger("Game is back after ${duration(since, current)} (reconnect $reconnects of $maxReconnects) – setting filter and sort again")
                reconnectSince = null
                likeAtStart()
            } else {
                if (Duration.between(since, current).toMillis() >= pace.reconnectMaxMs) {
                    logger("The auction house did not come back within ${pace.reconnectMaxMs / 60_000} min after Confirm (${picture.place.text}) – stopping, tapping nothing")
                    return finish(StopReason.CONNECTION_LOST)
                }
                // Loading star, unknown screens, anything else: tap nothing, just wait.
                return Outcome.Wait("Reconnecting – waiting for the auction house, tapping nothing", pace.loadingPollMs)
            }
        }

        // Nov 11 (field test 1.20): since when "Bidding successful" has been visible without a break.
        if (picture.notice?.likeSuccess == true) {
            if (successSince == null) successSince = current
        } else if (picture.place != Place.LOADING && picture.place != Place.UNKNOWN) {
            successSince = null
        }
        // Nov 11 (long run: stop "message for minutes" right after My Biddings): a screenshot without any message –
        // even in another window – means: the message from before is gone. Otherwise the time in My Biddings counted too.
        if (picture.notice == null && picture.place != Place.LOADING && picture.place != Place.UNKNOWN) messageSince = null

        // Nov 11 (review): if the list (or My Biddings) is visible, the window from before is closed – the lock
        // for the X only applies to the window in which Bid/Confirm/Verify was tapped.
        // Nov 12 (emulator run 13: second X 1.9 s after the first, at the top into the purchase bar): the lock after our
        // own X ([xTapAt]) NO longer ends when the list was visible in between – the next screenshot can be an
        // older one on which the window is still open.
        if (picture.place == Place.MARKET || picture.place == Place.MY_BIDS) {
            windowTapAt = null
        }

        // Nov 11 (review: never tap around in the Bid window forever): normally it is closed again after a few seconds.
        // Nov 22 (rate limit): a pause because of "too frequently" does not count (the bot tapped nothing meanwhile).
        if (picture.place == Place.BID && placeSince?.let { Duration.between(pausedAfter(it), current).toMillis() >= pace.bidWindowMaxMs } == true) {
            logger("Bid window has been open for ${pace.bidWindowMaxMs / 1000} s – stopping, tapping nothing more")
            return finish(StopReason.WINDOW_STUCK)
        }

        // Nov 12 (emulator run 13, real app): a screenshot that still looks exactly like a screenshot on which the bot just
        // tapped is probably OLD (screenshot in transit, game has not redrawn yet). Nothing is decided on it
        // and nothing is tapped – otherwise e.g. a tap on a row hit the already open Bid window ("+").
        // Just wait. A different screenshot in between does not end this (an older one can come again afterwards). An old
        // screenshot is not a "foreign window after the X" either (emulator: wrong stop).
        oldImages.removeAll { !current.isBefore(it.second) }
        val fingerprint = fingerprint(picture)
        if (oldImages.any { it.first == fingerprint }) {
            oldImageWaited++
            return Outcome.Wait("Screenshot still shows the state before the last tap – waiting, tapping nothing", pace.steadyMs)
        }

        // Nov 11: right after the red X in My Biddings, My Biddings MUST come again. If a different window comes,
        // nothing more is tapped – the bot stops (a report with the screenshot is created).
        // Nov 23 (emulator runs 21 and 24): a Bid window instead (the list moved before the tap) is known – see [bidAfterCross].
        // After its X: for [Pace.bidAfterCrossWaitMs] every Bid window screenshot without a bid in progress may be an old
        // one (screenshots in transit, an older one after a newer one) – tap nothing on it. A planned re-bid is not held up.
        cleanup?.let { a ->
            val closer = a.bidClosedAt ?: return@let
            if (Duration.between(closer, current).toMillis() >= pace.bidAfterCrossWaitMs) {
                a.bidClosedAt = null
                bidAfterCrossClose = false
            } else if (picture.place == Place.BID && phase == Phase.Search) {
                return Outcome.Wait("Bid window is closing (X tapped) – tapping nothing on it", pace.steadyMs)
            }
        }
        cleanup?.gone?.let { k ->
            if (picture.place == Place.BID && phase == Phase.Search) {
                // null = close it: the X is tapped below in [bidWindowTap] (tap lock, stale screenshots – as every X).
                bidAfterCross(picture, k, current)?.let { return it }
            } else if (picture.place != Place.MY_BIDS && picture.place != Place.LOADING) {
                return afterCrossForeign(picture, k, current)
            } else {
                k.foreignSince = null
            }
        }

        // Nov 11 (long run): if a screenshot without the list comes after the swipe (dark, loading screen …), the bot does
        // not know whether the list kept sliding in the meantime → the position then counts as uncertain (better look back).
        if (picture.place != Place.MARKET) afterSwipe?.let { if (!it.slidAfter) afterSwipe = it.copy(slidAfter = true) }

        // Nov 11: loading screen (all dark, golden star) → just wait, tap nothing.
        if (picture.place == Place.LOADING) return loadingScreen(current)
        if (loadingSince != null) {
            logger("Loading screen over after ${duration(loadingSince!!, current)}")
            // Nov 22 (overnight): a long loading screen is probably a restart of the game – then set filter and sort again.
            if (Duration.between(loadingSince, current).toMillis() >= pace.restartLoadingMs && picture.place in AUCTION_HOUSE) {
                logger("Long loading screen (restart of the game?) – setting filter and sort again")
                likeAtStart()
            }
            loadingSince = null
            loadingOverAt = current
        }
        unknownSince?.let { u ->
            if (picture.place != Place.UNKNOWN) {
                if (Duration.between(u, current).toMillis() >= UNKNOWN_AS_LOADING_MS) loadingOverAt = current
                unknownSince = null
            }
        }

        // Nov 23 ([Driver]): the driver may know a screen the recognizer does not – its action then goes through all
        // the checks below like any other. null = as before.
        // Review Nov 23: the rate-limit pause is checked BEFORE the driver is asked – otherwise the driver planned (and
        // counted) a tap that the pause then threw away.
        var throttleChecked = false
        val driverKnows = if (picture.place == Place.UNKNOWN && driver != null) {
            gameBrake(picture, current)?.let { return it }
            throttleChecked = true
            driver.unknown(picture, current, placeSteady)
        } else {
            null
        }
        if (picture.place == Place.UNKNOWN && driverKnows == null) {
            if (unknownSince == null) unknownSince = current
            // Shortly after a tap: probably a window is opening → look again right away.
            val sameAs = transitionUntil?.let { current.isBefore(it) } == true
            // Nov 22 (buyout): an unknown window that stays after "Buyout Price" is probably a confirmation the bot does not
            // know yet – tap nothing, keep this screenshot for the report, stop (longer than a notification lasts).
            if (phase is Phase.BuyoutTapped && placeSince?.let { Duration.between(it, current).toMillis() >= pace.buyoutUnknownMs } == true) {
                buyoutUnknown(picture)?.let { return it }
            }
            // Nov 11: after bidding a loading screen sometimes comes – until [Pace.loadingMs] after the last
            // action just wait (tap nothing, do not count as "unknown"), after that as before.
            if (loadingUntil?.let { current.isBefore(it) } == true) {
                return Outcome.Wait(
                    if (sameAs) "Screen is changing – looking again right away" else "Game is loading – waiting, tapping nothing",
                    if (sameAs) pace.transitionPollMs else pace.loadingPollMs,
                )
            }
            unknownInRow++
            if (unknownInRow >= pace.maxUnknownInRow) return finish(StopReason.NOTHING_RECOGNIZED)
            return Outcome.Unsure(
                if (sameAs) "Screen is changing – looking again right away" else "I do not recognize the auction house",
                if (sameAs) pace.transitionPollMs else pace.unknownMs,
            )
        }
        unknownInRow = 0
        if (picture.place != Place.SECONDARY_PASSWORD) passwordMissing = false

        // Nov 22 (rate limit): "Operated too frequently" (or an unknown message over the list) → pause, tap nothing.
        if (!throttleChecked) gameBrake(picture, current)?.let { return it }

        val result = driverKnows ?: driver?.act(picture, current, placeSteady) ?: placeAct(picture, current)
        if (result is Outcome.Act) {
            // Nov 11: EVERY action goes through the tap lock (never tap into the purchase bar at the top).
            TapLock.inspect(result.botAction, picture, placeSteady)?.let { why ->
                blockedTaps++
                logger("Tap locked: ${result.botAction.reason} ($why)")
                return Outcome.Wait("Tap locked – looking again first", pace.blockedMs)
            }
            val tap = (result.botAction as? Action.Tap)?.point
            // Nov 23 (review: "no lasting minimum gap between reloads"): the last safety net – a tap that reloads the list
            // (refresh, filter Confirm, sort order) never comes less than [Pace.queryGapMs] after the one before. The flow
            // already waits before that ([queryTooEarly]); this only catches a path that forgot it.
            if (tap != null && LIST_QUERY.any { picture.button(it) == tap }) {
                val fromPos = nextQueryFrom()
                if (fromPos != null && current.isBefore(fromPos)) {
                    queryThrottled++
                    logger("Reload held back: ${result.botAction.reason} (at most one reload of the list every ${pace.queryGapMs / 1000} s)")
                    return Outcome.Wait("Reload of the list too early – waiting", minOf(Duration.between(current, fromPos).toMillis(), pace.idleLookMs))
                }
            }
            // Nov 11 (long run: "+" tap after the secondary password): after Bid/Confirm/Verify the window may be
            // closing by itself right now, even if it was still visible on two screenshots. Then do NOT tap the X at the top.
            // Nov 11 (review): this applies for [Pace.windowClosedWaitMs] (slow network) and with EVERY message –
            // only the "-7" message shows for sure that the window stays open ("Bidding successful" means: it closes).
            // After our own X a short lock always applies: the window is closing right now.
            val crossInTopBar = tap != null && tap == picture.button(GameButton.CLOSE) && TapLock.inTopBar(tap, picture)
            val afterWindowTap = windowTapAt?.let { Duration.between(it, current).toMillis() < pace.windowClosedWaitMs } == true
            if (crossInTopBar && (recent(xTapAt, current) || (picture.notice?.likeLimit != true && afterWindowTap))) {
                blockedTaps++
                logger("Tap locked: ${result.botAction.reason} (window may be closing by itself)")
                return Outcome.Wait("Window may be closing – not tapping the X yet", pace.steadyMs)
            }
            if (tap != null && (WINDOW_BUTTONS.any { picture.button(it) == tap } || (picture.place == Place.BID && tap == bidButtonLearned))) {
                windowTapAt = current
            }
            if (tap != null && tap == picture.button(GameButton.CLOSE)) xTapAt = current
            if (tap != null && picture.place == Place.FILTER && tap == picture.button(GameButton.FILTER_OK)) filterOkAt = current
            // Nov 22 (rate limit): when the game last reloaded the list because of us (refresh, filter Confirm, sort order).
            if (tap != null && LIST_QUERY.any { picture.button(it) == tap }) lastQueryAt = current
            val windowButton = tap != null && (WINDOW_BUTTONS.any { picture.button(it) == tap } ||
                (picture.place == Place.BID && tap == bidButtonLearned))
            // Only after taps: after a swipe the bot checks anyway whether the list stands still; pure text input
            // (price fields, secondary password) does not change the window – the next screenshot may look the same.
            val textOnly = when (val a = result.botAction) {
                is Action.EnterText, is Action.EnterPassword -> true
                is Action.Series -> a.steps.all { it is Action.EnterText }
                else -> false
            }
            if (result.botAction !is Action.Swipe && !textOnly) {
                // Dec 3: the next copy's Bid window was just opened / "Bid" was just tapped there – an earlier Bid window /
                // confirm window only counts as old briefly (see [Pace.oldScreenshotAfterSwitchMs]).
                val shortScreen = when {
                    picture.place != Place.BID && picture.place != Place.CONFIRM && (phase as? Phase.BidOpen)?.since == current -> Place.BID
                    picture.place == Place.BID && (phase as? Phase.BidTapped)?.since == current -> Place.CONFIRM
                    else -> null
                }
                if (shortScreen != null) {
                    val cap = current.plusMillis(pace.oldScreenshotAfterSwitchMs)
                    for (i in oldImages.indices) {
                        val (old, deadline) = oldImages[i]
                        if (old.place == shortScreen && deadline.isAfter(cap)) oldImages[i] = old to cap
                    }
                }
                oldImages += fingerprint to current.plusMillis(if (windowButton) pace.oldImageWindowMs else pace.oldImageMs)
            }
            transitionUntil = current.plusMillis(pace.transitionMs)
            loadingUntil = current.plusMillis(pace.loadingMs)
        }
        return result
    }

    /**
     * Nov 11: loading screen with the golden star – just wait. If it lasts very long, the screenshot is "uncertain"
     * (the app saves it), but still nothing is tapped.
     */
    private fun loadingScreen(current: Instant): Outcome {
        val since = loadingSince ?: current.also {
            loadingSince = it
            logger("Loading screen (golden star) – waiting, tapping nothing")
        }
        if (Duration.between(since, current).toMillis() >= pace.loadingUnsureMs) {
            unknownInRow++
            if (unknownInRow >= pace.maxUnknownInRow) return finish(StopReason.NOTHING_RECOGNIZED)
            return Outcome.Unsure("Loading screen does not go away – tapping nothing", pace.unknownMs)
        }
        return Outcome.Wait("Game is loading (golden star) – waiting, tapping nothing", pace.loadingPollMs)
    }

    /**
     * Nov 22 (rate limit, review before publishing: "the bot ignores the game's rate-limit messages"). The game shows
     * "Operated too frequently. Please retry in N second(s)." when it refuses a tap ([Message.likeTooOften]: recognized by its
     * band – one line, ~1415 px wide; real screenshots in testimages/reports). Then the bot taps NOTHING: not while the
     * message is visible, and not before the pause is over – 5 s, doubled (10, 20, 40, at most 60 s) if the message comes again
     * within [Pace.tooOftenSteadyMs] after the pause before; after such a calm time it starts at 5 s again. The
     * [TOO_OFTEN_MAX_IN_ROW]th time in a row (no bid in between) → stop ([StopReason.TOO_OFTEN]). (The list is reloaded at most
     * every [Pace.queryGapMs] anyway – Nov 23, always.)
     *
     * A message over the list that the bot does not know (not "Bidding successful", not "Bid Failure" – those keep working as
     * before) → no tap for [Pace.foreignMessagePauseMs] ("slow down"); if one comes again soon after a pause, it counts like
     * "too frequently" (stronger pause). Nov 23 (review): the same in the Bid and confirm window ([foreignInWindow]; there
     * "-7" is known too and handled as before) – and there Bid, Buyout and Confirm are never tapped while it is visible.
     * null = no pause, carry on.
     */
    private fun gameBrake(picture: Screen, current: Instant): Outcome? {
        val m = picture.notice
        val tooOften = m?.likeTooOften == true
        val foreign = !tooOften && m != null && ((picture.place == Place.MARKET && !m.known) || foreignInWindow(picture))
        if (tooOften || foreign) {
            val since = throttleMessageSince ?: current.also { throttleMessageSince = it }
            // A NEW message: none was visible on the screenshot before and no pause is running (a band that fades out and
            // flickers is the same message). An unknown message that turns out to be "too frequently" counts as new.
            val newOne = (since == current && tooOftenPauseUntil == null) || (tooOften && tooOftenPauseUntil != null && !pauseTooOften)
            if (newOne) throttleEvent(m!!, tooOften, current, messagePlace(picture.place))?.let { return it }
            // Never wait silently forever: a message that does not go away for minutes → stop (as everywhere else).
            if (Duration.between(since, current).toMillis() >= pace.messageStopMs) {
                logger("The message (width ${m!!.widthPx}) has not gone away for ${pace.messageStopMs / 60_000} minutes – stopping")
                return finish(StopReason.MESSAGE_STALLED)
            }
        } else {
            throttleMessageSince = null
        }
        val deadline = tooOftenPauseUntil
        val running = deadline != null && current.isBefore(deadline)
        // "Too frequently" still visible: the game is still counting down – never tap, even if the pause is over.
        if (tooOften || running) {
            val ms = if (running) minOf(Duration.between(current, deadline).toMillis(), 1000L) else pace.messageWaitMs
            return Outcome.Wait(
                if (pauseTooOften) "Game says: operated too frequently – pause, tapping nothing" + (if (running) " until ${timeOfDay(deadline!!)}" else "")
                else "Unknown message ${messagePlace(picture.place)} – waiting briefly before the next tap",
                ms.coerceAtLeast(1),
            )
        }
        if (deadline != null) {
            tooOftenPauseUntil = null
            pauseOverAt = current
            if (pauseTooOften) logger("Pause over (\"too frequently\") – carrying on, reloading the list at most every ${pace.queryGapMs / 1000} s")
        }
        // Nov 23 (review): an unknown message in the Bid or confirm window that is still there after the pause is not tapped
        // through – [bidWindowTap] and [confirmWindowTap] never tap Bid, Buyout or Confirm while it is visible.
        return null
    }

    /**
     * Nov 23 (review: "unknown messages in the Bid window are tapped through"): in the Bid or confirm window a message band the
     * bot does not know – not "Bidding successful", not "Bid Failure", not the "-7" form ([Message.knownInWindow]) and not
     * "too frequently" (that one has its own pause). Then the bot pauses as for an unknown message over the list
     * ([gameBrake], same backoff) and never taps Bid, Buyout or Confirm while it is visible.
     */
    private fun foreignInWindow(picture: Screen): Boolean {
        val m = picture.notice ?: return false
        return (picture.place == Place.BID || picture.place == Place.CONFIRM) && !m.likeTooOften && !m.knownInWindow
    }

    /** Nov 23: where an unknown message lies, for the log ("over the list", "over the Bid window", …). */
    private fun messagePlace(place: Place): String = when (place) {
        Place.BID -> "over the Bid window"
        Place.CONFIRM -> "over the confirm window"
        else -> "over the list"
    }

    /** Nov 26: the text read in the band, for the log ("" = none read). */
    private fun textPart(m: Message): String = m.text?.let { ", text \"${it.take(80)}\"" } ?: ""

    /** Nov 22: a new message that holds the bot back (see [gameBrake]). null = pause set, otherwise stop. */
    private fun throttleEvent(m: Message, tooOften: Boolean, current: Instant, where: String = "over the list"): Outcome? {
        // Soon after the last pause? Otherwise it has been calm long enough: pauses and count start over.
        val soon = pauseOverAt?.let { Duration.between(it, current).toMillis() < pace.tooOftenSteadyMs } == true
        if (!soon) {
            tooOftenTier = 0
            tooOftenInRow = 0
        }
        throttleEventAt = current
        if (!tooOften && !soon) {
            tooOftenPauseUntil = current.plusMillis(pace.foreignMessagePauseMs)
            pauseTooOften = false
            logger("Unknown message $where (width ${m.widthPx}${textPart(m)}) – not tapping through it, waiting ${pace.foreignMessagePauseMs / 1000} s")
            return null
        }
        tooOftenTier++
        tooOftenInRow++
        tooOftenMessages++
        if (tooOftenInRow >= TOO_OFTEN_MAX_IN_ROW) {
            logger("Game says: operated too frequently – $tooOftenInRow times in a row despite pauses, stopping")
            return finish(StopReason.TOO_OFTEN)
        }
        val ms = minOf(pace.tooOftenPauseMs shl (tooOftenTier - 1).coerceAtMost(10), pace.tooOftenMaxMs)
        val deadline = current.plusMillis(ms)
        tooOftenPauseUntil = tooOftenPauseUntil?.takeIf { it.isAfter(deadline) } ?: deadline
        pauseTooOften = true
        logger(
            (if (tooOften) "Game says: operated too frequently" else "Unknown message $where again (width ${m.widthPx}${textPart(m)}) – treating it as \"too frequently\"") +
                " – waiting ${ms / 1000} s ($tooOftenInRow of $TOO_OFTEN_MAX_IN_ROW in a row)",
        )
        return null
    }

    /** Nov 22 (rate limit): did the game hold the bot back with a message after [since] (e.g. after the tap on a row or on Bid)? */
    private fun throttledSince(since: Instant): Boolean = throttleEventAt?.let { !it.isBefore(since) } == true

    /**
     * Nov 22 (rate limit): the last reload of the list ([LIST_QUERY]) must be at least [gapMs] ago.
     * Nov 23 (review: "no lasting minimum gap"): ALWAYS at least [Pace.queryGapMs] (before: only for 10 minutes after
     * "too frequently"). null = reload now; otherwise wait and look again after at most [glanceMs] (the visible rows are still
     * bid on meanwhile – that is no reload).
     */
    private fun queryTooEarly(current: Instant, gapMs: Long, reason: String, glanceMs: Long = pace.idleLookMs): Outcome? {
        val fromPos = nextQueryFrom(gapMs) ?: return null
        if (!current.isBefore(fromPos)) return null
        return Outcome.Wait("$reason – next reload of the list at ${timeOfDay(fromPos)}", minOf(Duration.between(current, fromPos).toMillis(), glanceMs).coerceAtLeast(1))
    }

    /** Nov 23: from when the next reload of the list is allowed (null = right away – there was none yet). */
    private fun nextQueryFrom(gapMs: Long = 0): Instant? =
        lastQueryAt?.plusMillis(maxOf(gapMs, pace.queryGapMs))

    /**
     * Nov 23 (review round 3: "navigation taps also reload lists"): a tap on a menu entry or a tab loads a list from the
     * game's server like the refresh button – so it waits for the same gap ([Pace.queryGapMs] after the last reload).
     * Nothing is tapped meanwhile; the bot looks again every [Pace.queryGlanceMs]. null = tap now.
     */
    private fun navigationTooEarly(current: Instant, whereTo: String): Outcome? =
        queryTooEarly(current, pace.queryGapMs, "$whereTo: waiting for the gap between two reloads of a list", pace.queryGlanceMs)

    /**
     * Nov 22 (review: "the bot refreshes the list every ~1.2 s all night"): at the end of a round – if it placed no bid and no
     * copy that fits a rule ends within [ENDING_SOON_SEC] (see [rememberEndingSoon]) – the next refresh comes at the earliest
     * [Pace.idleMinMs] after the last reload, growing ×1.5 with every such round up to [Pace.idleMaxMs]. While it waits,
     * the bot keeps looking at the list (a copy may move into the rule's time window – then it bids at once).
     * With a bid or a copy ending soon it refreshes as fast as allowed: Nov 23 (review) at most every [Pace.queryGapMs]
     * after the last reload – meanwhile it looks at the visible rows every [Pace.queryGlanceMs]. null = refresh now.
     */
    private fun refreshWait(current: Instant): Outcome? {
        val empty = !biddedInPass && endingSoonUntil?.isAfter(current) != true
        idleMs = if (!empty) 0 else if (idleMs == 0L) pace.idleMinMs else idleMs
        val waitAction = queryTooEarly(
            current, idleMs,
            if (empty) "Nothing to bid right now" else "At most one reload of the list every ${pace.queryGapMs / 1000} s",
            if (empty) pace.idleLookMs else pace.queryGlanceMs,
        ) ?: return null
        if (!roundWaiting && empty) idleWaited++
        roundWaiting = true
        return waitAction
    }

    /** Nov 22: the round is over, the bot waits for the next refresh (do not swipe on meanwhile, see [marketNext]). */
    private var roundWaiting = false

    /**
     * Nov 22 (review: refresh rate): a copy in the list fits [rule] (price, the rule's time window) and ends within
     * [ENDING_SOON_SEC] – also if our bid is in front there (it can be outbid any moment). Until it ends, the bot refreshes
     * fast (as before).
     */
    private fun rememberEndingSoon(rows: List<Row>, rule: SearchRule, current: Instant) {
        for (z in rows) {
            val rest = z.timeLeftSec ?: continue
            if (!z.hasTimeLeft || rest <= 0 || rest > ENDING_SOON_SEC || !rule.timeFits(rest)) continue
            val price = z.price ?: if (priceThroughFilter(rule)) rule.maxPrice else continue
            if (!rule.allowed(price.toDouble())) continue
            val end = current.plusSeconds(rest.toLong())
            if (endingSoonUntil?.isAfter(end) != true) endingSoonUntil = end
        }
    }

    /**
     * Nov 22 (overnight, owner's decision): "Lost connection with game server." Wait [Pace.connectionWaitMs], then tap
     * the yellow Confirm button – only if it is recognized on THIS screenshot and the dialog is steady. Then wait for the
     * auction house (see [step]). At most [maxReconnects] times per run; 0 = stop at once (as before).
     */
    private fun connectionLost(picture: Screen, current: Instant): Outcome {
        if (maxReconnects <= 0) return finish(StopReason.CONNECTION_LOST)
        if (reconnects >= maxReconnects) {
            logger("Lost connection again – already $reconnects reconnects in this run, stopping")
            return finish(StopReason.CONNECTION_LOST)
        }
        val since = connectionLostSince ?: current.also {
            connectionLostSince = it
            logger("Lost connection to the game server – waiting ${pace.connectionWaitMs / 1000} s, then Confirm (reconnect ${reconnects + 1} of $maxReconnects)")
        }
        val ms = Duration.between(since, current).toMillis()
        if (ms < pace.connectionWaitMs) {
            return Outcome.Wait("Lost connection – waiting before tapping Confirm", pace.loadingPollMs)
        }
        val confirm = picture.button(GameButton.CONFIRM)
        if (confirm == null || !placeSteady) {
            if (ms >= pace.connectionWaitMs + pace.connectionConfirmMaxMs) {
                logger("Lost connection – the Confirm button was not recognized, stopping")
                return finish(StopReason.CONNECTION_LOST)
            }
            return Outcome.Wait("Lost connection – Confirm button not recognized yet", pace.steadyMs)
        }
        val tap = Action.Tap(confirm, "Confirm (reconnect ${reconnects + 1} of $maxReconnects)")
        // Like every tap: through the tap lock (never into the purchase bar at the top).
        TapLock.inspect(tap, picture, placeSteady)?.let { why ->
            blockedTaps++
            logger("Tap locked: ${tap.reason} ($why)")
            return Outcome.Wait("Tap locked – looking again first", pace.blockedMs)
        }
        reconnects++
        connectionLostSince = null
        reconnectSince = current
        logger("Lost connection – tapping Confirm (reconnect $reconnects of $maxReconnects)")
        return Outcome.Act(tap, pace.afterTapMs)
    }

    /** Nov 22 (reconnect, restart): as at the start – set filter and sort order again, forget windows and lists in progress. */
    private fun likeAtStart() {
        driver?.restart()
        val rule = currentRule ?: activeRules.firstOrNull() ?: return
        when (val p = phase) {
            is Phase.BuyoutTapped -> logger("Buyout ${p.goal.id}: unknown whether it went through (connection/game was gone)")
            is Phase.Password -> logger(
                p.buyout?.let { "Buyout ${it.goal.id}: unknown whether it went through (connection/game was gone)" }
                    ?: "A bid was in progress – the list shows later whether it counts",
            )
            is Phase.BidTapped, is Phase.Confirmed ->
                logger("A bid was in progress – the list shows later whether it counts")
            else -> Unit
        }
        buyoutCheck?.let { logger("Buyout ${it.goal.id}: unknown whether it went through (connection/game was gone)") }
        buyoutCheck = null
        phase = Phase.FilterSet(rule.copyTier)
        filterTier = null
        filterMaxSet = null
        // Nov 23: after a restart or reconnect the game's filter may hold anything (reset or as before).
        filterPricesConfirmed = null
        filterPricesUnsure = true
        wrongListSince = null
        // My Biddings: like after a pause – what was seen there before no longer counts.
        cleanup?.let {
            it.prior = null
            it.gone = null
            it.swipe = null
            it.rebid = null
        }
        afterSwipe = null
        beforeSwipes = null
        sortAttempts = 0
        windowTapAt = null
        oldImages.clear()
        forgetRemembered()
        roundWaiting = false
    }

    /**
     * Nov 11: after the red X in My Biddings something else is visible (a window the bot does not know).
     * Wait one screenshot (maybe just a transition) – if it is still there: tap NOTHING and stop.
     */
    private fun afterCrossForeign(picture: Screen, k: CrossTap, current: Instant): Outcome {
        val since = k.foreignSince ?: current.also { k.foreignSince = it }
        // Nov 11 (long run: two dark screenshots in a row ended the run): wait until [Pace.foreignAfterCrossMs]
        // – nothing is tapped meanwhile. If My Biddings comes back, it goes on.
        if (Duration.between(since, current).toMillis() < pace.foreignAfterCrossMs) {
            return Outcome.Wait("A different screen after the X – looking again, tapping nothing", pace.steadyMs)
        }
        logger("After the red X in My Biddings an unknown window appeared (${picture.place.text}, ${k.id ?: "?"}) – tapping nothing more")
        return finish(StopReason.UNKNOWN_AFTER_X)
    }

    /**
     * Nov 23 (emulator runs 21 and 24, fake game): between the screenshot and the tap on the red X the list in My Biddings
     * moved (another row was outbid and the list re-sorted, or an auction above ended). The tap landed on a row that is
     * NOT outbid, and the game opened its Bid window. That window is known: the bot never bids in it. It waits for a
     * steady window without a message, then lets [bidWindowTap] close it with its red X (in phase [Phase.Search]: the
     * same way as every Bid window without a bid – tap lock, stale screenshots), and looks at My Biddings again
     * ([Cleanup.bidClosedAt]: for [Pace.bidAfterCrossWaitMs] afterwards nothing is tapped on a Bid window without a bid –
     * it may be an old screenshot). Before, the bot stopped here (and locked the screen) after a minute of bidding.
     * Only while no bid is in progress ([Phase.Search]), at most [MAX_BID_AFTER_CROSS] times per clean-up; if the window
     * does not settle within [Pace.bidAfterCrossWaitMs], or it happens again, the bot stops as before.
     * Result: null = close it now (continue with [bidWindowTap]), otherwise wait or stop.
     */
    private fun bidAfterCross(picture: Screen, k: CrossTap, current: Instant): Outcome? {
        val a = cleanup ?: return afterCrossForeign(picture, k, current)
        val since = k.foreignSince ?: current.also { k.foreignSince = it }
        if (a.bidAfterCross >= MAX_BID_AFTER_CROSS) {
            logger("After the red X in My Biddings a Bid window opened again (${k.id ?: "?"}) – tapping nothing more")
            return finish(StopReason.UNKNOWN_AFTER_X)
        }
        if (!placeSteady || picture.notice != null || picture.button(GameButton.CLOSE) == null) {
            if (Duration.between(since, current).toMillis() < pace.bidAfterCrossWaitMs) {
                return Outcome.Wait("Bid window after the X – letting it settle, tapping nothing", pace.steadyMs)
            }
            logger("After the red X in My Biddings a Bid window stayed unclear (${k.id ?: "?"}) – tapping nothing more")
            return finish(StopReason.UNKNOWN_AFTER_X)
        }
        a.bidAfterCross++
        a.gone = null
        a.prior = null
        a.bidClosedAt = current
        bidAfterCrossClose = true
        logger("My Biddings: the list moved before the red X (${k.id ?: "?"}) – a Bid window opened instead; closing it, no bid")
        return null
    }

    /** Nov 23: the next "close Bid window" closes the window the red X opened by mistake (only for the log text). */
    private var bidAfterCrossClose = false

    private fun placeAct(picture: Screen, current: Instant): Outcome {
        if (picture.place != Place.MARKET) afterSwipe = null
        if (picture.place != Place.MY_BIDS) cleanup?.prior = null
        if (picture.place != Place.CONFIRM) confirmXInRow = 0
        if (picture.place != Place.SORT) sortWindowSince = null
        return when (picture.place) {
            Place.MARKET -> market(picture, current)
            Place.BID -> bidWindowTap(picture, current)
            Place.CONFIRM -> confirmWindowTap(picture, current)
            Place.SECONDARY_PASSWORD -> secondaryPassword(picture, current)
            Place.MY_BIDS -> myBids(picture, current)
            Place.FILTER -> filterWindow(picture)
            Place.SORT -> sortWindow(picture, current)
            Place.MARKET_DISPLAY -> navigationTooEarly(current, "Tab Items for Bidding")
                ?: tapOn(picture, GameButton.TAB_BID, "tab Items for Bidding", pace.afterTapMs)
            Place.AUCTION_HOUSE_OTHER -> navigationTooEarly(current, "To the Auction Market")
                ?: tapOn(picture, GameButton.MENU_AUCTION_MARKET, "to the Auction Market", pace.afterTapMs)
            Place.UNKNOWN -> Outcome.Unsure("unknown", pace.unknownMs)
            Place.LOADING -> Outcome.Wait("Game is loading – waiting, tapping nothing", pace.loadingPollMs)
            Place.CONNECTION_LOST -> finish(StopReason.CONNECTION_LOST)
        }
    }

    /**
     * Sort window: choose "Awakened Tier ↑". Nov 9 (field test 1.9: 4 taps, 3 s): first wait briefly until
     * the window is fully open, then tap a bit longer – checked on the next screenshot.
     */
    private fun sortWindow(picture: Screen, current: Instant): Outcome {
        phase = Phase.Search
        if (sortStart == null) sortStart = current
        val since = sortWindowSince ?: current.also { sortWindowSince = it }
        val openCount = Duration.between(since, current).toMillis()
        if (openCount < pace.sortExpandMs) return Outcome.Wait("sort window is opening", pace.sortExpandMs - openCount)
        // Nov 22 (rate limit, real reports 20-42-45 and 21-46-15): "Awakened Tier ↑" about 2 s after the filter's Confirm →
        // "Operated too frequently. Please retry in 3 second(s)." So the sort order waits until [Pace.queryGapMs] after
        // the last reload of the list (the window stays open meanwhile, nothing is tapped).
        queryTooEarly(current, pace.queryGapMs, "Sort window open, waiting a moment")?.let { return it }
        // Dec 1: a buyout-only rule sorts by "Buyout Price ↑" (cheapest buyout at the top).
        if (currentRule?.let { buyoutOnly(it) } == true) {
            return tapOn(
                picture, GameButton.SORT_BUYOUT_UP, "sort by Buyout Price ↑ (cheapest buyout at the top)", pace.afterSortingMs, LONG_TAP_MS,
            )
        }
        return tapOn(
            picture, GameButton.SORT_RANK_ASC, "sort by Awakened Tier ↑ (ending soon at the top)", pace.afterSortingMs, LONG_TAP_MS,
        )
    }

    // ---------------- Bidding list ----------------

    private fun market(picture: Screen, current: Instant): Outcome {
        if (picture.notice == null) messageSince = null else if (messageSince == null) messageSince = current
        val rule = currentRule ?: return finish(StopReason.NO_RULE)
        picture.sg?.let { sgRead(it, current) }
        checkBuyout(picture, current)

        // 1. What a change of window means (without tapping) – this also applies when a message lies over the list.
        backInList(current)?.let { return it }

        // Nov 22 (buyout): until it is clear whether the buyout went through, no new bid – otherwise our own bids would
        // change the SG balance in the meantime (at most [Pace.buyoutCheckMaxMs]).
        if (buyoutCheck != null) return Outcome.Wait("Buyout – checking whether the SG balance dropped", pace.steadyMs)

        // 2. Nov 9 (field test 1.10/1.11): if a message lies over the list ("Bidding successful …" or another
        // one), NOTHING is tapped – wait until the screenshot is clear again. The message does confirm the bid, though.
        picture.notice?.let { m ->
            if (!viaMessageTap) return awaitMessage(picture, m, current)
            // Nov 11 (field test 1.20): the bot keeps bidding – but a message that stays for minutes is not normal.
            if (messageSince?.let { Duration.between(it, current).toMillis() >= pace.messageStopMs } == true) {
                logger("A message has been lying over the list for ${pace.messageStopMs / 60_000} minutes – stopping")
                return finish(StopReason.MESSAGE_STALLED)
            }
        }

        // 3. What should be tapped next.
        when (val p = phase) {
            is Phase.FilterSet -> {
                // Nov 23 (review): the filter's Confirm reloads the list – open the filter only when that reload is allowed.
                filterNotYet(current)?.let { return it }
                filterSession(p.tier, current)
                phase = p.copy(openArea = p.openArea + 1, taps = 0, step = FilterStep.RANK)
                if (p.openArea >= 4) return finish(StopReason.FILTER_NOT_WORKING)
                return tapOn(picture, GameButton.FILTER, "open filter for ${p.tier}", pace.afterTapMs)
            }
            is Phase.FilterCheck -> return checkFilter(picture, p)
            Phase.Sort -> return tapOn(picture, GameButton.SORT, "open sort order", pace.sortOpenMs)
            else -> Unit
        }
        return marketNext(picture, rule, current)
    }

    /**
     * What a change of window means (without tapping): the game is back from a window in a list – in the
     * bidding list or (Nov 11, bidding again while cleaning up) in My Biddings. null = continue the flow.
     */
    private fun backInList(current: Instant): Outcome? {
        when (val p = phase) {
            // Nov 12 (review): the bot wanted to close the Bid window (without a bid), but it closed by itself
            // (e.g. auction over, see [bidWindowTap]) – fine, tap nothing more.
            is Phase.BidOpen -> if (p.release != null) {
                logger("Bid window closed by itself (${p.goal.id}) – no bid (${p.release.why})")
                if (p.release.locks) locks(p.goal.id, current, p.release.why)
                if (p.goal.fromMyBids) cleanup?.noRebid?.putIfAbsent(p.goal.id, p.release.why)
                phase = Phase.Search
            } else if (Duration.between(p.since, current).toMillis() < pace.windowWaitMs) {
                return Outcome.Wait("waiting for the Bid window", 300)
            } else {
                // Nov 22 (rate limit): if the game held the bot back after the tap ("too frequently"), that was the reason.
                val throttled = throttledSince(p.since)
                logger("Bid window did not open (${p.goal.id}) – moving on" + if (throttled) " (the game said \"too frequently\")" else "")
                locks(p.goal.id, current, "Bid window did not open")
                if (p.goal.viaMessage && !viaMessageFails && !throttled) {
                    viaMessageFails = true
                    logger("Tapping through the \"Bidding successful\" message does not work – from now on the bot waits again until it is gone")
                }
                phase = Phase.Search
            }
            // Nov 9: after "Bid" the game usually goes straight back to the list (no confirm window).
            // Then the bid counts as placed – afterwards the row is checked for the clock.
            is Phase.BidTapped -> {
                registerBid(p.goal, p.goal.price, current, " – without confirm window")
                phase = Phase.Search
            }
            // Nov 22 (buyout): the window closed after "Buyout Price" – whether it went through shows in the SG balance.
            is Phase.BuyoutTapped -> buyoutBackToList(p, current)
            // After "Verify" straight to the list: password accepted, the bid was placed with it.
            is Phase.Password -> {
                // Dec 3: the password came after "Buyout Price" – whether the buyout went through shows in the SG balance.
                if (p.buyout != null) {
                    if (p.checkedAt != null) passwordWorked()
                    buyoutBackToList(p.buyout, current)
                    return null
                }
                if (p.goal != null && p.checkedAt != null) {
                    passwordWorked()
                    registerBid(p.goal, p.goal.price, current, " – after the secondary password")
                }
                phase = Phase.Search
            }
            is Phase.Confirmed -> phase = Phase.Search
            else -> Unit
        }
        return null
    }

    /** Nov 22 (buyout): back in the list after "Buyout Price" (and "Confirm") – the SG balance shows whether it went through. */
    private fun buyoutBackToList(p: Phase.BuyoutTapped, current: Instant) {
        val price = p.goal.buyout ?: 0
        // Like a bid: subtract it right away (the display shows it ~2 s later) – unless it already shows it.
        lastSg = lastSg?.let { if (p.sgBefore != null && it <= p.sgBefore - price) it else it - price }
        lastBidAt = current
        buyoutCheck = BuyoutCheck(p.goal, p.sgBefore, current)
        phase = Phase.Search
    }

    /**
     * Nov 22 (buyout): after the Bid window closed – did the SG balance drop by the buyout price? Only with an SG balance
     * read the same twice, a few seconds after the tap (the display is ~2 s late). Bought → counts like a won copy.
     */
    private fun checkBuyout(picture: Screen, current: Instant) {
        val bp = buyoutCheck ?: return
        val price = bp.goal.buyout ?: return run { buyoutCheck = null }
        val old = Duration.between(bp.at, current).toMillis()
        val sg = picture.sg
        if (sg != null && sg == sgTwice && bp.sgBefore != null && old >= SG_DISPLAY_AFTER_BID_MS) {
            val gone = bp.sgBefore - sg
            // Long run: one of our bids in front can be outbid in the meantime – then exactly its amount comes back.
            // That is taken into account (one or two refunds), but only if it is unambiguous.
            val refund = refundPossible()
            val boughtWithReturn = gone != price && refund(price - gone)
            val notWithBack = gone != 0 && refund(-gone)
            when {
                gone == price || (boughtWithReturn && !notWithBack) -> {
                    bids.buyoutBought(price)
                    buyoutBought++
                    biddedInPass = true
                    logger(
                        "Bought out: ${bp.goal.rule.copyTier} for $price SG (${bp.goal.id})" +
                            if (gone != price) " – ${price - gone} SG came back for an outbid bid meanwhile" else "",
                    )
                }
                gone == 0 || (notWithBack && !boughtWithReturn) ->
                    logger("Buyout did not go through (${bp.goal.id}) – SG balance unchanged" + if (gone != 0) " (apart from a refund)" else "")
                else -> logger("Buyout ${bp.goal.id}: SG balance changed by $gone instead of $price – not counted (unclear)")
            }
            buyoutCheck = null
        } else if (old >= pace.buyoutCheckMaxMs) {
            logger("Buyout ${bp.goal.id}: no steady SG balance after the buyout – not counted (unclear)")
            buyoutCheck = null
        }
    }

    /** Nov 22 (buyout): can [amount] SG be the refund of one or two of our bids in front? */
    private fun refundPossible(): (Int) -> Boolean {
        val prices = bids.frontPrices()
        return { amount ->
            amount > 0 && (amount in prices || prices.indices.any { i -> (i + 1 until prices.size).any { j -> prices[i] + prices[j] == amount } })
        }
    }

    /** Bidding list without an open window: align, check filter/sort order, 50 limit, then bid or move on. */
    private fun marketNext(picture: Screen, rule: SearchRule, current: Instant): Outcome {
        // Nov 11 (scrolling): after the swipe first wait until the list stands still, and align it if
        // needed – tap nothing before that (earlier the bot bid on a screenshot while the list was still sliding).
        afterSwipe?.let { w -> checkAfterSwipe(picture, w, current)?.let { return it } }

        // Nov 11: shortly after a tap (refresh, filter, sort) the list is sometimes still empty –
        // that is not the end of the list, it is still loading.
        if (picture.rows.isEmpty() && transitionUntil?.let { current.isBefore(it) } == true) {
            return Outcome.Wait("List is loading", pace.transitionPollMs)
        }

        // Does the list suddenly show a different rank (badge color)? Then set the filter again.
        val letter = rule.copyTier.first()
        if (filterTier != null && letter in "CBA" && picture.rows.any { it.tier != null && it.tier != letter }) {
            logger("List no longer shows ${rule.copyTier} – setting the filter again")
            filterTier = null
        }
        // Nov 23 (coordinator): price fields given up – a list filtered by other prices, or the regular new try, sets the
        // filter again (with a new try of the price fields, always with the 5 s gap between reloads).
        priceFieldsCheck(picture, rule, current)
        if (filterTier != rule.copyTier) return openFilter(picture, rule.copyTier)

        // Nov 9: sort order "Awakened Tier ↑" (ending soon at the top). Dec 1: a buyout-only rule wants "Buyout Price ↑";
        // any other known label (Price, or the other one of the two) is changed.
        val wantedSortOrder = wantedSort(rule)
        if (picture.sorting == wantedSortOrder) {
            sortAttempts = 0
            sortStart?.let { logger("⏱ Sorted by ${sortName(wantedSortOrder)} in ${duration(it, current)}") }
            sortStart = null
        }
        if (picture.sorting != wantedSortOrder && picture.sorting != Sorting.UNKNOWN && sortAttempts < 2) {
            sortAttempts++
            phase = Phase.Sort
            if (sortStart == null) sortStart = current
            return tapOn(picture, GameButton.SORT, "change sort order to ${sortName(wantedSortOrder)}", pace.sortOpenMs)
        }

        // Nov 9 (field test 1.9): only free (really read) rows count for "seen" and for checking
        // the last bid – remembered rows under the message show an old icon.
        val free = picture.rows.filter { !it.covered }
        val rows = rowsWithRemembered(picture, current)
        free.forEach { bids.seen(it, current) }
        picture.notice?.let { successMessage(it, current) }
        checkLastBid(free, current)
        // Nov 22 (review): our own bid shows a price above the rule's highest bid → stop at once, tap nothing more.
        stopAfterImage?.let { return finish(it) }
        // Nov 22 (refresh rate): copies that fit the rule and end soon keep the refresh fast.
        rememberEndingSoon(rows, rule, current)

        // Nov 9 (field test 1.10/1.11): 50 bids ("-7") – only then look into My Biddings to see when the first
        // bid ends, and do not bid until then.
        handleLimit(picture, current)?.let { return it }

        // Nov 9: outbid all the time → other rank.
        if (activeRules.size > 1 && bids.outbidInRow >= MAX_OUTBID_IN_ROW) {
            logger("Outbid ${bids.outbidInRow} times in a row on ${rule.copyTier} – other rank")
            return nextRule(picture)
        }

        // Nov 9: never bid more than the SG available – and not at all without a readable SG balance.
        // Nov 9: the SG balance read last is used – a single unreadable screenshot blocks nothing.
        // Only if it was NEVER readable, the bot does not bid (and that is stated clearly in the log and at the IH button).
        // Nov 11 (review): higher balances only count once they were read the same twice (see [sgRead]).
        val sg = lastSg
        sgUnreadable = sg == null
        if (sg == null) {
            if (!sgUnreadableReported) logger("SG balance at the top right not readable – the bot only bids once it can read it")
            sgUnreadableReported = true
            // Nov 11 (review): do not wait forever.
            val since = sgUnreadableSince ?: current.also { sgUnreadableSince = it }
            if (Duration.between(since, current).toMillis() >= pace.sgUnreadableStopMs) return finish(StopReason.SG_UNREADABLE)
            return Outcome.Wait("SG balance not readable – no bid", pace.unknownMs)
        }
        sgUnreadableSince = null
        if (sgUnreadableReported) logger("SG balance readable again: $sg")
        sgUnreadableReported = false
        if (startSg == null) {
            startSg = sg
            stop.sgBudget?.let { logger("SG at start: $sg – spending at most $it SG") }
        }
        startRaise(current)
        // Nov 11 (review): stop because of SG (too little, budget) only with an SG balance that was read the same twice
        // – a single screenshot misread (too low) holds up bidding, but ends nothing.
        val sgSure = sg == sgTwice
        val cheapestBid = activeRules.minOf { it.minPrice + BID_STEP }
        val belowMinimum = sg < cheapestBid
        // Nov 12 (field test 1.31): also show when the SG are not enough for any copy in the list (see [checkMoney]).
        tooLittleSg = belowMinimum || (moneyMissingFor != null && !moneyMissingByBudget)
        if (belowMinimum) {
            // Nov 11 (long run: waited 5 hours with 1 SG): SG only come back when one of our own bids gets
            // outbid. If none is in front any more, the bot does not wait forever (screen on, battery), but stops.
            if (bids.frontOpen() > 0 || !sgSure) {
                sgAllSince = null
            } else {
                val since = sgAllSince ?: current.also { sgAllSince = it }
                if (Duration.between(since, current).toMillis() >= pace.sgAllStopMs) return finish(StopReason.SG_ALL)
            }
            return Outcome.Wait("Too little SG ($sg) – the bot is waiting", pace.sgMissingMs)
        }
        sgAllSince = null

        // Nov 9: SG budget. Planned = start SG − current SG (running bids count too,
        // outbid ones the game gives back). If the rest is not enough for any bid: wait as long as
        // bids are running (refunds make room again); if none are running any more → done.
        val rest = budgetRemaining(sg)
        val budgetBelowMinimum = rest != null && rest < cheapestBid
        budgetPlanned = budgetBelowMinimum || (moneyMissingFor != null && moneyMissingByBudget)
        if (budgetBelowMinimum) {
            // Nov 9: without My Biddings – our own bids show whether any are still running (refunds possible).
            if (bids.openBids() > 0 || !sgSure) return Outcome.Wait("Budget planned – waiting for running bids", pace.limitFullMs)
            return finish(StopReason.BUDGET_REACHED)
        }

        // Nov 11 (long run: goal 15, bought 21 at the end): bids where I am in front usually become
        // purchases. If bought + leading copies already reach the goal, no new bid – wait until they are
        // decided (if one gets outbid, it goes on; if it is enough, the bot stops).
        val goal = stop.goalCopies?.takeIf { it > 0 }
        goalPlanned = goal != null && bids.boughtCopies + bids.frontOpen() >= goal
        if (goalPlanned) {
            return Outcome.Wait("Goal planned (${bids.boughtCopies} bought, ${bids.frontOpen()} in front) – waiting for running bids", pace.limitFullMs)
        }

        // Nov 12 (field test 1.33: 18 SG free, every copy cost 50–58 – the bot still kept paging for minutes,
        // because it only noticed at the end of a whole round): remember the prices of the copies of the last minutes. If the
        // free money is not enough for any of them, wait right away (it only holds up bidding – if SG come back, it goes on).
        for (z in free) {
            val id = z.id ?: continue
            val p = z.price ?: continue
            if (z.sign == Sign.CLOCK || !z.hasTimeLeft) continue // mine (in front) or already over
            // Nov 22: with a wider filter (buyout) the list also shows copies above the max price – the bot does not bid on them.
            if (p > rule.maxPrice) continue
            pricesSeen[id] = (p + BID_STEP) to current
        }
        pricesSeen.values.removeIf { Duration.between(it.second, current).toMillis() > pace.pricesRememberMs }
        // Only with a reliable SG balance (read the same twice, no bid in transit right now) – otherwise a balance shortly
        // after the bid looks too low.
        val bidJustNow = lastBidAt?.let { Duration.between(it, current).toMillis() < SG_DISPLAY_AFTER_BID_MS } == true
        if (moneyMissingFor == null && sgSure && !bidJustNow) {
            val cheapest = pricesSeen.values.minOfOrNull { it.first }
            if (cheapest != null && minOf(sg, rest ?: Int.MAX_VALUE) < cheapest) moneyMissing(cheapest, sg, rest, current)
        }

        // Nov 12 (field test 1.31): the money is not enough for any copy (see [checkMoney]) – are SG free again? Can
        // anything come back at all? Otherwise do not wait forever.
        moneyMissingFor?.let { bound ->
            // Owner 25.11.: "limit 5000, 50 bids for 5000, only 2 win, the rest is outbid and gives the SG back – then
            // the bot must not have stopped". While any of our bids is in front, its SG can still come back: keep
            // waiting, however long. The [Pace.moneyWaitMaxMs] clock only runs while none is in front.
            if (bids.frontOpen() > 0) {
                moneyFrontEmptySince = null
                moneyMissingSince = current
            }
            val free = minOf(sg, rest ?: Int.MAX_VALUE)
            val reason = if (moneyMissingByBudget) StopReason.BUDGET_REACHED else StopReason.SG_ALL
            if (free >= bound) {
                logger("SG back: $free SG free (the cheapest copy needs $bound) – bidding on")
                moneyBack()
            } else if (sgSure && bids.frontOpen() == 0 &&
                Duration.between(moneyFrontEmptySince ?: current.also { moneyFrontEmptySince = it }, current).toMillis() >= pace.moneyFrontEmptyMs
            ) {
                logger("None of our own bids in front for ${pace.moneyFrontEmptyMs / 1000} s – no more SG will come back, stopping")
                return finish(reason)
            } else if (moneyMissingSince?.let { Duration.between(it, current).toMillis() >= pace.moneyWaitMaxMs } == true) {
                logger("The money has not been enough for any copy for ${pace.moneyWaitMaxMs / 60_000} minutes – stopping")
                return finish(reason)
            }
        }

        // Nov 11 (review): if not a single remaining time in the list is readable for minutes, the bot cannot do anything
        // (it does not bid without a remaining time) – then stop with a reason instead of paging on forever.
        val withTime = free.filter { it.hasTimeLeft }
        if (withTime.any { it.timeLeftSec != null }) {
            timeLeftUnreadableSince = null
        } else if (withTime.isNotEmpty()) {
            val since = timeLeftUnreadableSince ?: current.also { timeLeftUnreadableSince = it }
            if (Duration.between(since, current).toMillis() >= pace.timeLeftUnreadableStopMs) {
                logger("No remaining time readable for ${pace.timeLeftUnreadableStopMs / 60_000} minutes – stopping")
                return finish(StopReason.TIME_LEFT_UNREADABLE)
            }
        }

        blockedUntil.values.removeIf { !it.isAfter(current) }
        // Nov 22 (owner): buy out first – a row whose "Buyout Price" is readable and at most the rule's buyout maximum.
        // Only free rows (not under a message), never twice the same copy, only with enough SG and budget.
        // Only with a steady SG balance (read the same twice, no bid of ours in transit) – afterwards the drop by the buyout
        // price shows whether it went through.
        if (buyoutOn && rule.buyoutMax != null && buyoutCheck == null && sgSure && !bidJustNow) {
            for (z in free) {
                val id = z.id ?: continue
                val buyoutAmount = z.buyoutPrice ?: continue
                if (!z.hasTimeLeft || z.sign == Sign.CLOCK) continue
                if (id in buyoutAttempted || id in blockedUntil) continue
                // Never on a copy where our own bid is (or may be) in front – also when the clock icon was not recognized
                // (long run: icon missing on one screenshot). Outbid ones (hammer) may be bought out.
                val own = bids.bidAmount(id)
                if (own != null && (own.state == BidManager.Standing.LEADING || bids.refreshed(id, current) ||
                        (own.inList && z.sign != Sign.HAMMER))
                ) {
                    continue
                }
                if (buyoutAmount > rule.buyoutMax || buyoutAmount > sg || (rest != null && buyoutAmount > rest)) continue
                // Dec 1 (owner): "at most 1 SG above the normal price" – otherwise bid on it like on any other row.
                if (!rule.buyoutCloseEnough(buyoutAmount, z.price)) continue
                phase = Phase.BidOpen(
                    Target(
                        id, rule, buyoutAmount, z.timeLeftSec, rebid = false, listPriceKnown = z.price != null, buyout = buyoutAmount,
                        endAt = z.timeLeftSec?.let { current.plusSeconds(it.toLong()) },
                    ),
                    current,
                )
                bidStart = current
                return Outcome.Act(Action.Tap(z.performTap, "buyout ${rule.copyTier} for $buyoutAmount SG (${z.text()})"), pace.afterRowMs)
            }
        }

        // Dec 1 (owner: "buyouts as fast as possible, but smooth"): a buyout-only rule never bids. Sorted by
        // "Buyout Price ↑", a free row whose buyout is readable and above the maximum means every row below is dearer too –
        // no paging on: the next refresh (at the shortest allowed gap) shows new copies.
        val onlyBuyout = buyoutOnly(rule)
        val buyoutCap = rule.buyoutMax
        if (onlyBuyout && buyoutCap != null && picture.sorting == Sorting.BUYOUT &&
            free.any { it.buyoutPrice != null && it.buyoutPrice > buyoutCap }
        ) {
            return endRound(picture, current)
        }

        var laterOnly = false
        if (!onlyBuyout) for (z in rows) {
            // Nov 26 (owner: "from top to bottom – not row 3 before the covered row 2, maybe through the message"): a row under
            // the message that is not known from memory – wait briefly until the band is gone instead of skipping to the next row.
            if (z.covered && (z.id == null || z.timeLeftSec == null) && !viaMessageFails &&
                messageSince?.let { Duration.between(it, current).toMillis() < pace.coveredWaitMs } == true
            ) {
                return Outcome.Wait("Row under the message not known yet – waiting for it instead of skipping it (top to bottom)", pace.messageWaitMs)
            }
            if (!z.hasTimeLeft) continue // auction already over (stays in the list for a short while)
            // Nov 11 (review: goal waited forever): remaining time not readable → do not bid (never guess). Without an end
            // the bookkeeping can never evaluate the auction.
            if (z.timeLeftSec == null) continue
            if (z.sign == Sign.CLOCK) continue // I am already in front
            val id = z.id ?: continue
            // Nov 9 (field test 1.8): just cancelled/failed → do not open again right away.
            if (id in blockedUntil) continue
            // Nov 11 (field test 1.20): the game's filter has the max price of this rule – then the list only shows
            // copies up to this price, and an unreadable price in the row does not hold things up. Bids are still only placed
            // with a readable "Current Bid" in the Bid window (at most the max price).
            val priceRead = z.price
            if (priceRead == null && !priceThroughFilter(rule)) continue
            val price = priceRead ?: rule.maxPrice
            val own = bids.bidAmount(id)
            // Nov 9 (field test 1.9): just bid → this is mine (in front), even if the row still shows the
            // old icon – do not tap it again.
            if (own != null && bids.refreshed(id, current)) continue
            // Nov 11 (test against the fake game: "-7" came again and again): if by our own count 50 are already in
            // My Biddings and cleaning up is not allowed right now, do not start a NEW copy (would only get "-7") –
            // bidding again on our own bids goes on (they are already in there).
            if ((own == null || !own.inList) && !bids.limitReported && bids.records >= bids.limit) continue
            // Nov 11 (long run: own bid outbid): a copy that is in My Biddings always has an icon in the game
            // (clock or hammer). If it is missing, it was not recognized – then do not bid again (I could
            // be in front), but wait for a screenshot on which the icon is visible.
            if (own != null && own.inList && z.sign == Sign.NONE && !z.covered) continue
            if (z.covered && viaMessageFails) continue
            val offer = Offer(
                id = id,
                typeName = rule.copyTier,
                price = price,
                timeLeftSec = z.timeLeftSec,
                ownBid = z.sign != Sign.NONE || own != null,
                outbid = z.sign == Sign.HAMMER || own?.state == BidManager.Standing.OUTBID,
                bidButton = z.performTap,
            )
            if (rule.maxTimeLeftMin != null && z.timeLeftSec != null && z.timeLeftSec > rule.maxTimeLeftMin * 60) {
                // Sorted by Awakened Tier ↑: everything after this ends even later.
                laterOnly = true
                break
            }
            when (val e = Decider.decide(offer, listOf(rule), bids.canBid)) {
                is Decision.PlaceBid, is Decision.Rebid -> {
                    val toPoint = e is Decision.Rebid
                    val priceNew = if (e is Decision.PlaceBid) e.price else (e as Decision.Rebid).price
                    // If the money is not enough (SG or budget): remember it – if it is not enough for ANY copy of the round, the bot says so
                    // (Nov 12, see [checkMoney]).
                    if (priceNew > sg || (rest != null && priceNew > rest)) {
                        tooExpensiveInRound = minOf(tooExpensiveInRound ?: priceNew, priceNew)
                        continue
                    }
                    if (moneyMissingFor != null) moneyBack()
                    val n = attempt.getOrDefault(id, 0)
                    if (n >= 3) continue
                    attempt[id] = n + 1
                    phase = Phase.BidOpen(
                        Target(
                            id, rule, priceNew, z.timeLeftSec, toPoint, viaMessage = z.covered, listPriceKnown = priceRead != null,
                            endAt = current.plusSeconds(z.timeLeftSec.toLong()),
                        ),
                        current,
                    )
                    bidStart = current
                    sgAtBidStart = lastSg
                    return Outcome.Act(
                        Action.Tap(z.performTap, (if (toPoint) "re-bid" else "bid") + " ${rule.copyTier} for $priceNew SG (${z.text()})"),
                        pace.afterRowMs,
                    )
                }
                is Decision.Wait ->
                    return Outcome.Wait("50 bids reached – waiting until some end", pace.limitFullMs)
                is Decision.LetGo, is Decision.Skip -> Unit
            }
        }

        // Nov 9: if a row the bot does not know lies under the message (or it may not tap through),
        // do NOT swipe on or refresh – otherwise this copy would be skipped. Wait until the message is gone.
        // Nov 12 (field test 1.33): check more often (0.3 s instead of 1 s) – as soon as the message is gone, it goes on.
        if (unknownUnderMessage(picture, rows)) return Outcome.Wait("Message covers a row – waiting briefly", pace.messageWaitMs)

        // Nov 12 (field test 1.31: the bot paged through the list for minutes without saying why it did not bid):
        // if the money is not enough for any copy, do not page on – stay at the top and refresh every [Pace.moneyRecheckMs].
        if (moneyMissingFor != null) {
            val fromPos = moneyRecheckFrom
            if (fromPos != null && current.isBefore(fromPos)) {
                return Outcome.Wait(
                    "Money not enough for any copy – looking again at ${timeOfDay(fromPos)}",
                    minOf(Duration.between(current, fromPos).toMillis(), pace.limitFullMs),
                )
            }
            moneyRecheckFrom = current.plusMillis(pace.moneyRecheckMs)
            return endRound(picture, current)
        }

        // Nov 12 (field test 1.33): just bid, and according to the (still provisional) SG balance the money is not enough
        // for any copy seen? First wait for the reliable balance (a few seconds at most), then decide – do not
        // page on before that.
        val cheapestSeen = pricesSeen.values.minOfOrNull { it.first }
        if (moneyMissingFor == null && bidJustNow && cheapestSeen != null && minOf(sg, rest ?: Int.MAX_VALUE) < cheapestSeen) {
            return Outcome.Wait("Money may not be enough for any copy – waiting for the SG balance", pace.steadyMs)
        }

        val sig = rows.map { it.id ?: "${it.price}/${it.topY}" }
        val listAtEnd = rows.isEmpty() || (beforeSwipes != null && sig == beforeSwipes)
        // Nov 22: while the bot waits for the next refresh (nothing to do), it only looks – it does not swipe on.
        if (laterOnly || listAtEnd || roundWaiting) {
            checkMoney(sg, rest, current)
            return endRound(picture, current)
        }

        beforeSwipes = sig
        return fiveRowsFurther(picture, rows, current)
    }

    /**
     * Nov 11 (field test 1.13: "after the 2nd scroll 3 of 12 copies skipped", "always exactly 5 new"):
     * swipe so far that the row AFTER the last fully visible one is exactly at the top ([FIRST_ROW_TOP]) – on
     * a cleanly aligned page that is 5 rows (905 pixels). Drag slowly and hold still at the end,
     * so the list does not keep sliding with momentum.
     * Nov 11 (field test 1.20: "scrolls clearly too far"): the finger travel is the target divided by the learned
     * ratio ([swipeRatio]). If the bot has never measured it, it first swipes only 2 rows (then a copy
     * of this page is surely still visible, and it measures exactly) and pushes the rest afterwards.
     */
    private fun fiveRowsFurther(picture: Screen, rows: List<Row>, current: Instant): Outcome {
        val lastTop = rows.maxOfOrNull { it.topY } ?: (FIRST_ROW_TOP + 4 * ROW_GAP)
        val goal = swipeReach(lastTop)
        // Nov 12: measuring swipe as long as the ratio has not been measured in THIS run (even with a start value from the app).
        val measuring = swipeMeasured <= swipeMeasuredStart
        // Nov 12 (field test 1.33): not quite as far – the last copy seen stays visible at the top (see [OVERLAP_PX]).
        // If the last row is not readable, the last READABLE one stays at the top (the bot can only measure exactly on it).
        val lastWithId = rows.filter { it.id != null }.maxOfOrNull { it.topY }
        val overlap = OVERLAP_PX + (if (lastWithId != null) lastTop - lastWithId else 0)
        val shouldBe = when {
            measuring -> minOf(goal, MEASURE_SWIPE_ROWS * ROW_GAP)
            goal - overlap >= CORRECTION_MIN_PX -> goal - overlap
            else -> goal
        }
        // The big swipe is always a long (slow) one – the short measuring swipe too.
        val span = fingerTravel(shouldBe.toDouble(), long = true)
        val baseline = rows.mapNotNull { z -> z.id?.let { it to z.topY } }.toMap()
        forgetRemembered() // after scrolling, other rows are shown
        val (result, since) = swipeList(picture, span, if (measuring) "further down (measure first)" else "further down", current, long = true)
        afterSwipe = AfterSwipe(
            since = since, baseline = baseline, baselineLast = lastTop, goal = goal, before = 0.0,
            expected = movement(span, long = true), span = span, main = true, beforeThat = baseline,
            mainBefore = 0.0, mainLength = span, exact = true, anchor = baseline, anchorScrolled = 0.0,
            capped = !measuring && shouldBe == goal && movement(span, long = true) < goal - CORRECTION_MIN_PX,
        )
        return result
    }

    /** Nov 12: ratio of the short swipes (until it is measured, the one of the long swipes). */
    private fun shortRatio(): Double = swipeRatioShort ?: swipeRatio

    /** Is a swipe with [span] pixels of finger travel a long (slow) one? */
    private fun isLong(span: Int): Boolean = abs(span) >= LONG_SWIPE_PX

    /** How far a swipe with [span] pixels of finger travel probably moves the list (+ = up/further). */
    private fun movement(span: Int, long: Boolean = isLong(span)): Double =
        span * (if (long) swipeRatio else shortRatio())

    /**
     * Finger travel for [px] pixels of list movement (+ = up/further, − = back) with the learned ratio.
     * Nov 12 (field test 1.31): short swipes with their own ratio ([swipeRatioShort]).
     */
    private fun fingerTravel(px: Double, long: Boolean = false): Int {
        val short = (px / shortRatio()).roundToInt()
        val raw = if (!long && !isLong(short)) {
            short
        } else {
            // Long swipe: at least long enough to be dragged as a long (slow) one.
            val l = (px / swipeRatio).roundToInt()
            if (!long && !isLong(l)) (if (l >= 0) LONG_SWIPE_PX else -LONG_SWIPE_PX) else l
        }
        return if (raw >= 0) raw.coerceIn(CORRECTION_MIN_PX, SWIPE_START_Y - SWIPE_END_MIN_Y) else raw.coerceIn(-(SWIPE_START_Y - CORRECTION_START_Y), -CORRECTION_MIN_PX)
    }

    /** Move the list by [span] with the finger (+ = drag up). Returns the action and when the finger is lifted. */
    private fun swipeList(picture: Screen, span: Int, reason: String, current: Instant, long: Boolean = isLong(span)): Pair<Outcome, Instant> {
        val fromY = if (span > 0) SWIPE_START_Y else CORRECTION_START_Y
        val duration = if (long) pace.swipeDurationMs else pace.correctionDurationMs
        val botAction = Action.Swipe(
            picture.fromReference(Spot(SWIPE_X, fromY)), picture.fromReference(Spot(SWIPE_X, fromY - span)), duration, reason,
            holdMs = pace.swipeHoldMs,
        )
        return Outcome.Act(botAction, duration + pace.swipeHoldMs + pace.afterSwipeMs) to current.plusMillis(duration + pace.swipeHoldMs)
    }

    /**
     * Nov 11: after the swipe (and after pushing on) – does the list stand still? Is the row after the last one
     * seen at the top? null = all good, go on bidding; otherwise wait, look back or push on.
     */
    private fun checkAfterSwipe(picture: Screen, w: AfterSwipe, current: Instant): Outcome? {
        // Nov 12 (review): a screenshot without any rows (the list is loading more …) says nothing about where the list is.
        // Earlier two empty screenshots counted as "stands still" – the check was skipped, and if the list kept sliding in the
        // meantime, a copy was missing. Now: empty screenshots do not count, afterwards the position counts as uncertain (look back).
        // If the list stays empty for too long: refresh and start over at the top.
        if (picture.rows.isEmpty()) {
            if (Duration.between(w.since, current).toMillis() >= pace.emptyAfterSwipeMaxMs) {
                logger("List without rows for ${pace.emptyAfterSwipeMaxMs / 1000} s after the swipe – refreshing and starting over at the top")
                afterSwipe = null
                return endRound(picture, current)
            }
            afterSwipe = w.copy(priorTop = null, slidAfter = true)
            return Outcome.Wait("List without rows after the swipe – waiting", pace.steadyPollMs)
        }
        val topY = picture.rows.map { it.topY }
        val quietFor = w.priorTop != null && topY.size == w.priorTop.size &&
            topY.zip(w.priorTop).all { (a, b) -> abs(a - b) <= STILL_TOLERANCE_PX }
        if (!quietFor) {
            if (w.priorTop == null || Duration.between(w.since, current).toMillis() < pace.steadyWaitMaxMs) {
                // If a second screenshot looks different from the first, the list kept sliding after the finger was lifted.
                afterSwipe = w.copy(priorTop = topY, slidAfter = w.slidAfter || w.priorTop != null)
                return Outcome.Wait("List is still sliding – waiting until it stands still", pace.steadyPollMs)
            }
            // Nov 11 (long run): do not give up (earlier: went on unchecked – then a copy was sometimes missing),
            // but check with this screenshot – as if the list kept sliding (so: uncertain).
            logger("List does not settle after the swipe – checking with this screenshot")
            return checkAfterSwipe(picture, w.copy(priorTop = topY, slidAfter = true), current)
        }
        val ids = picture.rows.mapNotNull { z -> z.id?.let { it to z.topY } }.toMap()

        // 1. How far has the list moved since the reference page?
        val fromBaseline = ids.keys.filter { it in w.baseline }.map { (w.baseline.getValue(it) - ids.getValue(it)).toDouble() }
        val fromBefore = ids.keys.filter { it in w.beforeThat }.map { (w.beforeThat.getValue(it) - ids.getValue(it)).toDouble() }
        val drifted: Double
        val exact: Boolean
        val sure: Boolean
        val fromAnchor = ids.keys.filter { it in w.anchor }.map { w.anchorScrolled + (w.anchor.getValue(it) - ids.getValue(it)) }
        if (fromBaseline.isNotEmpty()) {
            drifted = fromBaseline.average()
            exact = true
            sure = true
        } else if (fromAnchor.isNotEmpty()) {
            drifted = fromAnchor.average()
            exact = true
            sure = true
        } else if (!w.main && fromBefore.isNotEmpty()) {
            drifted = w.before + fromBefore.average()
            exact = w.exact
            sure = w.exact || w.priorSure
        } else {
            // From the row grid: the topmost fully visible card is the j-th after the last one of the reference page.
            val firstOne = picture.rows.minBy { it.topY }
            val base = (w.baselineLast + ROW_GAP - firstOne.topY).toDouble()
            val estimate = w.before + w.expected
            val jFrom = if (firstOne.id == null) -4 else 0
            val candidates = (jFrom..14).map { base + it * ROW_GAP }.sortedBy { abs(it - estimate) }
            drifted = candidates[0]
            val lead = abs(candidates[1] - estimate) - abs(candidates[0] - estimate)
            exact = false
            // Certain only after two exact measurements (the first one – short – is a bit too small because of the "dead"
            // start of every swipe).
            // Nov 12 (review of 1.31): if the list kept sliding, NEVER estimate from the row grid – not even
            // if the sliding is otherwise even. If it slides one row further once (stutter, an auction
            // disappears), the wrong row fits just as well, and a copy is missing. Better look back then.
            // Nov 12 (field test 1.33): never after a BIG swipe – a copy already seen should be visible
            // (see [OVERLAP_PX]); if it is missing, the list slid further than ever expected (outlier, 380 pixels).
            sure = !w.main && swipeMeasured >= 2 && !w.slidAfter && lead >= SWIPE_SAFE_PX && w.priorSure
        }
        // Movement of the last (short) swipe: exact compared with the screenshot right before, otherwise only estimated.
        val shortMeasured = !w.main && fromBefore.isNotEmpty()
        // Nov 11 (field test 1.20): if a message covers rows and the position is not exactly known, first wait briefly for a
        // clear screenshot (the bot needs the copies for checking) – do not push on blindly.
        // Nov 12 (field test 1.33: after almost every swipe 5× "waiting briefly to check"): only wait if fewer than 2 copies
        // are readable because of the message – or if, after the big swipe, it covers exactly the spot where
        // the last copy seen should be (see [OVERLAP_PX]; otherwise it would have to look back). Otherwise the
        // bot checks with the free rows.
        val overlapCovered = w.main && picture.rows.any { it.covered && it.topY < FIRST_ROW_TOP + OVERLAP_PX - ROW_GAP + 90 }
        if (!exact && picture.notice != null && (ids.size < 2 || overlapCovered)) {
            val since = w.messageSince ?: current
            if (Duration.between(since, current).toMillis() < pace.messageCheckMaxMs) {
                afterSwipe = w.copy(messageSince = since)
                return Outcome.Wait("Message covers rows – waiting briefly to check", pace.messageWaitMs)
            }
        }
        val gain = if (shortMeasured) fromBefore.average() else drifted - w.before
        val shortSum = if (w.main) w.shortSum else w.shortSum + gain

        val shortExact = w.shortExact && (w.main || shortMeasured)

        // 2. Learn the ratio: how far did the big swipe move the list? Only measured EXACTLY (a copy of the
        // reference page is visible) – an estimate from the row grid would only confirm a wrong assumption.
        var atEnd = false
        var beforeMeasurement = w.beforeMeasurement
        if (!w.mainMeasured && exact && shortExact) {
            val movedMain = drifted - shortSum - w.mainBefore
            val wanted = w.mainLength * swipeRatio
            val m = movedMain / w.mainLength
            if (movedMain < 0.6 * wanted) {
                atEnd = true // the list did not get that far – end of the list
            } else if (w.mainLength >= 150 && m in 0.5..1.7 && swipeMeasured >= 2 && abs(m / swipeRatio - 1) > SWIPE_OUTLIER &&
                outliersInRow < 2
            ) {
                outliersInRow++
                logger(
                    "Swipe: wanted ${wanted.roundToInt()}, moved ${movedMain.roundToInt()} pixels – does not fit the ratio " +
                        String.format(java.util.Locale.GERMANY, "%.2f", swipeRatio) + ", does not count",
                )
            } else if (w.mainLength >= 150 && m in 0.5..1.7) {
                outliersInRow = 0
                val old = swipeRatio
                beforeMeasurement = old to swipeMeasured
                // The first measurement counts fully, the second (a long swipe) counts a lot, after that it is only smoothed.
                val weight = when (swipeMeasured) {
                    0 -> 1.0
                    1 -> 0.7
                    else -> 0.3
                }
                swipeRatio = (old + (m - old) * weight).coerceIn(SWIPE_RATIO_MIN, SWIPE_RATIO_MAX)
                swipeMeasured++
                logger(
                    "Swipe: wanted ${wanted.roundToInt()}, moved ${movedMain.roundToInt()} pixels · ratio now " +
                        String.format(java.util.Locale.GERMANY, "%.2f", swipeRatio),
                )
            }
        }
        val mainMeasured = w.mainMeasured || (exact && shortExact)
        // A push downwards that (measured exactly) moved almost nothing: that is the end of the list too.
        if (!w.main && w.span > 0 && fromBefore.isNotEmpty() && abs(gain) < 0.3 * abs(w.expected)) {
            atEnd = true
            // Nov 12 (review: after two rounds to the end of the list one copy was missing on every page): if the big
            // swipe only did not get quite as far because of the end of the list (60–99 %), that was no measurement of the ratio.
            // Before, it was learned (e.g. 1.00 → 0.84); after that the finger dragged too far, the estimate from the
            // row grid was "certainly" one row off, and one copy per page was skipped. Now: take it back.
            beforeMeasurement?.let { (ratio, count) ->
                logger(
                    "Swipe: list was at its end – measurement does not count, ratio back to " +
                        String.format(java.util.Locale.GERMANY, "%.2f", ratio),
                )
                swipeRatio = ratio
                swipeMeasured = count
            }
            beforeMeasurement = null
        }

        // Nov 12 (field test 1.31: after looking back the bot pushed ~100 pixels too far): short swipes move the
        // list by a different amount than long ones – measured exactly (against the screenshot before) the bot learns their own ratio.
        // Nov 12 (review): do not learn at the end of the list – if a push downwards does not get as far as expected
        // (below 80 %), that may be because of the end of the list; then it does not count (otherwise the ratio gets too small).
        val downThrottled = w.span > 0 && (atEnd || abs(gain) < 0.8 * abs(w.expected))
        if (shortMeasured && !isLong(w.span) && abs(w.span) >= SHORT_LEARN_MIN_PX && !downThrottled) {
            val m = gain / w.span
            val soFar = swipeRatioShort
            // Nov 12 (field test 1.33): outliers (more than 25 % off) do not count – only the third one in a row.
            val outlier = soFar != null && abs(m / soFar - 1) > SWIPE_OUTLIER && shortOutliersInRow < 2
            if (outlier) shortOutliersInRow++
            if (!outlier && m in SWIPE_RATIO_MIN..SHORT_RATIO_MAX) {
                shortOutliersInRow = 0
                val old = swipeRatioShort
                swipeRatioShort = if (old == null) m else old + (m - old) * 0.5
                logger(
                    "Short swipe: dragged ${abs(w.span)}, moved ${abs(gain).roundToInt()} pixels · short ratio now " +
                        String.format(java.util.Locale.GERMANY, "%.2f", swipeRatioShort),
                )
            }
        }

        // 3. Where is the row after the last one seen? c > 0: push further up, c < 0: back.
        var c = w.goal - drifted
        // If the page looks aligned, that only counts if it is certain how far the list moved – otherwise
        // exactly one whole row could be missing (list kept sliding after the finger was lifted …).
        // Nov 11 (long run): after a step back (or after several attempts) it is enough if the next
        // copy is fully visible – slightly too short is no problem (then one copy less is visible at the bottom).
        // Otherwise the bot pushes back and forth, because every small swipe is a little inaccurate.
        val wasBack = !w.main && w.span < 0
        val topLimit = if (wasBack || w.steps >= 3 || w.capped) BACK_OK_MAX_PX else CORRECTION_MIN_PX
        val nothingCovered = (exact || sure) && c >= -ALIGN_TOLERANCE
        val finished = (atEnd && c >= -ALIGN_TOLERANCE) || (nothingCovered && c < topLimit)
        if (!finished && w.steps >= MAX_SWIPE_STEPS) {
            afterSwipe = null
            if ((exact || sure) && c >= -ALIGN_TOLERANCE) {
                logger("List does not get exactly there after ${w.steps} attempts – but the next copy is visible, carrying on")
                return null
            }
            // Not certain that nothing was skipped → better start over at the top.
            logger("List does not get exactly there after ${w.steps} attempts – refreshing and starting over at the top")
            return endRound(picture, current)
        } else if (!finished) {
            val reason: String
            if (!exact && !sure) {
                // Uncertain how far the list moved → look back until a copy of the reference page shows up.
                // Nov 12 (long run): so far that the lowest copy of the last exact screenshot is visible at the top
                // again – not just 272 pixels (if the only readable copy was at the very top, it looked back up to three times).
                val anchorBottom = w.anchor.values.maxOrNull()
                val needed = if (anchorBottom != null) (drifted - w.anchorScrolled) - (anchorBottom - KNOWN_TOP_Y) else 0.0
                c = -maxOf(LOOKBACK_PX.toDouble(), needed)
                reason = "push the list back (check that no copy was skipped)"
            } else {
                // Nov 11 (long run): too far → back so far that the next copy is a bit below the topmost
                // position (earlier one whole row extra back – then it went back and forth).
                if (c < 0) c -= BACK_TARGET_PX
                // Nov 12 (long run): far down only so far that the lowest readable copy of this screenshot stays visible
                // at the top (then the bot measures the next step exactly) – the rest in the next step.
                val bottomKnown = ids.values.maxOrNull()
                if (c > 0 && bottomKnown != null && bottomKnown - KNOWN_TOP_Y >= CORRECTION_MIN_PX) {
                    c = minOf(c, (bottomKnown - KNOWN_TOP_Y).toDouble())
                }
                reason = "align the list (whole rows)"
                logger("List is ${(-c).roundToInt()} pixels off the target – pushing on")
            }
            val span = fingerTravel(c)
            val (result, since) = swipeList(picture, span, reason, current)
            afterSwipe = w.copy(
                since = since, before = drifted, expected = movement(span), span = span, main = false,
                beforeThat = ids, shortSum = shortSum, shortExact = shortExact, exact = exact, priorSure = sure, priorTop = null,
                messageSince = null,
                anchor = if (exact && ids.isNotEmpty()) ids else w.anchor, anchorScrolled = if (exact && ids.isNotEmpty()) drifted else w.anchorScrolled,
                slidAfter = false, steps = w.steps + 1, mainMeasured = mainMeasured, beforeMeasurement = beforeMeasurement,
            )
            return result
        }
        afterSwipe = null
        val duplicate = ids.keys.filter { it in w.baseline }
        val newOne = ids.size - duplicate.size
        val unreadable = picture.rows.size - ids.size
        logger(
            "Swiped: $newOne new copies" + (if (duplicate.isNotEmpty()) ", ${duplicate.size} already seen" else "") +
                (if (unreadable > 0) ", $unreadable not readable" else "") +
                (if (atEnd) " (end of list)" else "") +
                (topY.minOrNull()?.let { " · first row at $it" } ?: "") +
                " · wanted ${w.goal}, moved ${drifted.roundToInt()}",
        )
        return null
    }

    /**
     * Nov 9 (field test 1.10/1.11): message over the list → tap nothing. Only evaluate what works without tapping
     * (look at the free rows, take the message as confirmation of the bid) and wait until the screenshot is clear.
     * If the message does not go away for a long time, the screenshot is "uncertain" (the app saves it) – still nothing is tapped.
     */
    private fun awaitMessage(picture: Screen, notice: Message, current: Instant): Outcome {
        val free = picture.rows.filter { !it.covered }
        free.forEach { bids.seen(it, current) }
        successMessage(notice, current)
        checkLastBid(free, current)
        val since = messageSince ?: current
        // Nov 11 (review): never wait forever – stop after a few minutes (tap nothing).
        if (Duration.between(since, current).toMillis() >= pace.messageStopMs) {
            logger("A message has been lying over the list for ${pace.messageStopMs / 60_000} minutes – stopping")
            return finish(StopReason.MESSAGE_STALLED)
        }
        if (Duration.between(since, current).toMillis() >= pace.messageStuckMs) {
            return Outcome.Unsure("Message over the list does not go away – tapping nothing", pace.unknownMs)
        }
        return Outcome.Wait("Message over the list – waiting until the screen is clear again", pace.messageWaitMs)
    }

    /**
     * Nov 9 (field test 1.10/1.11): the game reports the 50 limit ("-7"). Nov 11: after that – or when our own
     * count says about 50 entries in My Biddings – open My Biddings and clean up ([myBids]):
     * bid again on outbid ones or dismiss them with the X. If no slot was freed, the bot does not bid until the earliest end
     * + [Pace.limitAfterRunMs] (at most about 2 minutes). null = nothing to do.
     */
    private fun handleLimit(picture: Screen, current: Instant): Outcome? {
        if (bids.limitWaitTimeOver(current)) {
            logger("Waiting time after \"50 bids\" over – trying to bid again")
            // Nov 11: if our own count is still at full, look into My Biddings right away (maybe one has ended).
            nextPassFrom = null
        }
        if (bids.limitLockExpired(current)) logger("My Biddings did not work – 50 lock lifted after 6 minutes, trying to bid again")
        val fromPos = bids.bidAgainFrom
        if (bids.limitReported && fromPos != null) {
            cleanup = null
            val rest = Duration.between(current, fromPos).toMillis().coerceAtLeast(200)
            return Outcome.Wait("50 bids in My Biddings – bidding again from ${timeOfDay(fromPos)}", minOf(rest, pace.limitFullMs))
        }
        if (!bids.limitReported) {
            // A pass because of "-7" is over when the limit is lifted.
            if (cleanup?.viaCount == false) cleanup = null
            if (cleanup == null) {
                // Nov 11: own count – if there are already about 50 entries in My Biddings, clean up right away
                // (do not wait for "-7"). At most once every [Pace.roundGapMs].
                if (bids.records < bids.limit) {
                    // Nov 26 (owner): the regular check of My Biddings, also with room left.
                    if (!checkDue(current)) return null
                    lastCheckAt = current
                    cleanup = newCleanup(current, viaCount = true, checkup = true)
                    logger(
                        "Checking My Biddings (every ${pace.myBidsCheckMs / 60_000} min, ${bids.openBids()} own bids): " +
                            "bid again on outbid ones (red X) while the price fits, dismiss the rest",
                    )
                } else {
                    if (nextPassFrom?.let { current.isBefore(it) } == true) return null
                    cleanup = newCleanup(current, viaCount = true)
                    logger("About ${bids.records}/${bids.limit} in My Biddings – cleaning up there before the game reports \"-7\"")
                }
            }
        }
        // Nov 23 (review round 3): the tap on "My Biddings" loads a list too – at most one reload every 5 s.
        navigationTooEarly(current, "To My Biddings")?.let { return it }
        val a = cleanup ?: newCleanup(current).also { cleanup = it }
        a.menuAttempts++
        if (a.menuAttempts > 3) {
            // My Biddings does not open (or the game keeps jumping back) – then do not keep trying.
            cleanup = null
            nextPassFrom = current.plusMillis(pace.roundGapMs)
            if (!bids.limitReported) {
                logger("Could not open My Biddings – bidding on (the game will report \"-7\")")
                return null
            }
            val deadline = current.plusMillis(pace.limitWithoutTimeMs)
            bids.limitWaitUntil(deadline)
            logger("Could not clean up My Biddings – bidding again from ${timeOfDay(deadline)}")
            return Outcome.Wait("50 bids – bidding again from ${timeOfDay(deadline)}", pace.limitFullMs)
        }
        // When the bot gets back to My Biddings, the list may be somewhere else: look for the start again.
        a.topChecked = false
        a.atEnd = false
        a.swipe = null
        a.prior = null
        return tapOn(picture, GameButton.MENU_MY_BIDS, LIMIT_CHECK, pace.afterTapMs)
    }

    /** Time of day for the log, e.g. "21:47:05" (time zone of the stop condition = the device's). */
    private fun timeOfDay(t: Instant): String =
        java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss").format(t.atZone(stop.zone))

    /** Nothing left to do at the top or list at its end: refresh – or after empty passes, the next rank. */
    /**
     * Nov 12 (field test 1.31: budget 2500, 2473 SG were tied up in bids, the next copy cost at least 43 SG –
     * the bot rightly did not bid any more, but did not say so and kept paging for minutes; the user thought it was stuck):
     * at the end of a round without a bid in which at least one copy failed only because of the money, the bot says so ONCE,
     * shows it at the IH button ([budgetPlanned] or [tooLittleSg]) and stops paging: it stays at the top of the list and checks every
     * [Pace.moneyRecheckMs] whether outbid bids brought SG back. If none of our own bids is in front any more (then
     * nothing can come back), it stops ([StopReason.BUDGET_REACHED] or [StopReason.SG_ALL]).
     */
    private fun checkMoney(sg: Int, rest: Int?, current: Instant) {
        val shortBy = tooExpensiveInRound ?: return
        if (biddedInPass || moneyMissingFor != null) return
        moneyMissing(shortBy, sg, rest, current)
    }

    /** The money is not enough for any copy (the cheapest would need [shortBy] SG): say it once, show it, stop paging. */
    private fun moneyMissing(shortBy: Int, sg: Int, rest: Int?, current: Instant) {
        moneyMissingByBudget = rest != null && rest < sg
        moneyMissingSince = current
        moneyRecheckFrom = current.plusMillis(pace.moneyRecheckMs)
        moneyMissingFor = shortBy
        if (moneyMissingByBudget) budgetPlanned = true else tooLittleSg = true // show it at the IH button right away
        val budget = stop.sgBudget
        if (moneyMissingByBudget && budget != null && rest != null) {
            logger(
                "SG budget used up: ${budget - rest} of $budget SG are tied up in bids – waiting until outbid bids bring SG " +
                    "back (the cheapest copy needs $shortBy SG, $rest are free)",
            )
        } else {
            logger("SG not enough for any copy: $sg SG available, the cheapest needs $shortBy SG – waiting until outbid bids bring SG back")
        }
    }

    private fun moneyBack() {
        moneyMissingFor = null
        moneyMissingSince = null
        moneyRecheckFrom = null
        moneyFrontEmptySince = null
    }

    private fun endRound(picture: Screen, current: Instant): Outcome {
        // Nov 22 (review: refresh rate, rate limit): nothing to do → not faster than every 5–15 s (see [refreshWait]).
        refreshWait(current)?.let { return it }
        roundWaiting = false
        // The next round without anything to do waits a bit longer (×1.5, at most [Pace.idleMaxMs]).
        // Dec 1: a buyout-only rule keeps the shortest allowed gap – a cheap buyout is gone within seconds.
        if (currentRule?.let { buyoutOnly(it) } == true) {
            idleMs = pace.idleMinMs
        } else if (idleMs > 0) {
            idleMs = minOf(idleMs * 3 / 2, pace.idleMaxMs)
        }
        attempt.clear()
        tooExpensiveInRound = null
        beforeSwipes = null
        afterSwipe = null
        emptyPasses = if (biddedInPass) 0 else emptyPasses + 1
        biddedInPass = false
        if (activeRules.size > 1 && emptyPasses >= EMPTY_PASSES) {
            logger("Nothing to bid on ${currentRule?.copyTier} right now – other rank")
            return nextRule(picture)
        }
        return tapOn(picture, GameButton.REFRESH, "round over – refresh", pace.afterRefreshMs)
    }

    private fun nextRule(picture: Screen): Outcome {
        // Nov 23 (review): the next rule needs the filter (its Confirm reloads the list) – wait for the gap first.
        filterNotYet(clock)?.let { return it }
        ruleNumber = (ruleNumber + 1) % activeRules.size
        // Nov 12 (review): if the bot is waiting for money, that stays (one message, the 70 minutes keep counting) –
        // it only also looks at the top for the other rule. If a copy is affordable there, it bids (then it is over).
        tooExpensiveInRound = null
        emptyPasses = 0
        biddedInPass = false
        bids.resetOutbid()
        attempt.clear()
        beforeSwipes = null
        afterSwipe = null
        val next = activeRules[ruleNumber]
        logger("Moving on with rule $next")
        return openFilter(picture, next.copyTier)
    }

    /**
     * Nov 23 (review: at most one reload every 5 s, always): the filter is closed with Confirm, and that reloads the list. While
     * the filter window is open nothing else reloads it – so the filter is only opened once a reload is allowed again; then its
     * Confirm can never come too early. null = open now.
     */
    private fun filterNotYet(current: Instant): Outcome? =
        queryTooEarly(current, pace.queryGapMs, "Filter: waiting for the gap between two reloads of the list", pace.queryGlanceMs)

    private fun openFilter(picture: Screen, tier: String): Outcome {
        filterNotYet(clock)?.let { return it }
        filterSession(tier, clock)
        phase = Phase.FilterSet(tier)
        pricesSeen.clear() // other copies, other prices
        filterMaxSet = null
        if (filterStart == null) filterStart = clock
        return tapOn(picture, GameButton.FILTER, "open filter for $tier", pace.afterTapMs)
    }

    // ---------------- Filter ----------------

    private fun filterWindow(picture: Screen): Outcome {
        // Nov 11 (emulator test, real app: the screenshot lagged 1–2 s behind): right after "Confirm" the screenshot may still
        // show the filter window although it is already closed. Then do NOT enter the values again – otherwise the taps on the price field
        // landed in the market (Bid window opened) and in the Bid window on "+"/"−". Wait first; if it is still there
        // afterwards (steady), it really is open.
        if (phase is Phase.FilterCheck) {
            val ok = filterOkAt
            if ((ok != null && Duration.between(ok, clock).toMillis() < pace.filterClosedWaitMs) || !placeSteady) {
                return Outcome.Wait("Filter is closing (Confirm tapped) – waiting, tapping nothing", pace.steadyMs)
            }
        }
        val p = phase as? Phase.FilterSet ?: Phase.FilterSet(currentRule?.copyTier ?: return finish(StopReason.NO_RULE))
        phase = p
        if (filterStart == null) filterStart = clock
        val rule = activeRules.firstOrNull { it.copyTier == p.tier } ?: currentRule ?: return finish(StopReason.NO_RULE)

        val fields = picture.filterFields
        if (fields.isEmpty()) return Outcome.Unsure("Filter window without fields", pace.unknownMs)

        // Nov 9 (speed): first everything in one go, then check once.
        if (!p.single) return filterInOneGo(picture, p, rule)

        // Step by step – 1. rank: select exactly the wanted one, deselect all others.
        val wrong = fields.firstOrNull { it.selected != (it.tier == p.tier) }
        if (wrong != null) {
            if (p.taps > 30) return finish(StopReason.FILTER_NOT_WORKING)
            phase = p.copy(taps = p.taps + 1)
            val what = if (wrong.selected) "deselect" else "select"
            return Outcome.Act(Action.Tap(wrong.point, "Filter: ${wrong.tier} $what"), pace.afterTapMs)
        }

        // 2. Price fields (Nov 9): left the min price, right the max price of the rule.
        if (enterPrice()) {
            when (p.step) {
                FilterStep.RANK, FilterStep.CHECK_FOLLOWUP -> {
                    input = null
                    phase = p.copy(step = FilterStep.MIN)
                    return enter(picture, GameButton.FILTER_MIN, rule.minPrice, "Filter: min price ${rule.minPrice}")
                }
                FilterStep.MIN -> {
                    if (!inputSucceeded(picture.filterMinDigitCount, rule.minPrice)) return priceFieldsNotWorking(picture, p)
                    phase = p.copy(step = FilterStep.MAX)
                    return enter(picture, GameButton.FILTER_MAX, filterMax(rule), "Filter: max price ${filterMax(rule)}")
                }
                FilterStep.MAX -> {
                    if (!inputSucceeded(picture.filterMaxDigitCount, filterMax(rule))) return priceFieldsNotWorking(picture, p)
                    priceFieldsWorked(p.tier, rule)
                    phase = p.copy(step = FilterStep.DONE)
                }
                FilterStep.DONE -> Unit
            }
        }

        // 3. Confirm.
        phase = Phase.FilterCheck(p.tier)
        return tapOn(picture, GameButton.FILTER_OK, "confirm filter ${p.tier} ${rule.minPrice}–${filterMax(rule)}", pace.afterFilterOkMs)
    }

    /**
     * Nov 9: rank on/off and both price fields in ONE sequence (no screenshot in between), then check on the
     * next screenshot: if rank and price fields are right, Confirm is tapped. Otherwise step by step.
     */
    private fun filterInOneGo(picture: Screen, p: Phase.FilterSet, rule: SearchRule): Outcome {
        val fields = picture.filterFields
        when (p.step) {
            FilterStep.CHECK_FOLLOWUP -> {
                val rankOk = fields.all { it.selected == (it.tier == p.tier) }
                if (enterPrice()) {
                    val result = input
                    input = null
                    if (result == false && rankOk) return priceFieldsNotWorking(picture, p)
                    val digitCountsOk = digitCountsFit(picture.filterMinDigitCount, rule.minPrice) &&
                        digitCountsFit(picture.filterMaxDigitCount, filterMax(rule))
                    if (rankOk && result == true && digitCountsOk) {
                        priceFieldsWorked(p.tier, rule)
                        phase = Phase.FilterCheck(p.tier)
                        return tapOn(picture, GameButton.FILTER_OK, "confirm filter ${p.tier} ${rule.minPrice}–${filterMax(rule)}", pace.afterFilterOkMs)
                    }
                    logger(
                        "Filter in one go did not fully work (" +
                            (if (!rankOk) "rank" else if (result != true) "input without answer" else "price fields show ${picture.filterMinDigitCount}/${picture.filterMaxDigitCount} characters") +
                            ") – now step by step",
                    )
                } else {
                    if (rankOk) {
                        phase = Phase.FilterCheck(p.tier)
                        return tapOn(picture, GameButton.FILTER_OK, "confirm filter ${p.tier} (without price fields)", pace.afterFilterOkMs)
                    }
                    logger("Filter in one go: rank not right yet – now step by step")
                }
                phase = p.copy(single = true, step = FilterStep.RANK)
                return filterWindow(picture)
            }
            else -> {
                if (p.taps > 30) return finish(StopReason.FILTER_NOT_WORKING)
                val taps = fields.filter { it.selected != (it.tier == p.tier) }
                    .map { Action.Tap(it.point, "Filter: ${it.tier} " + if (it.selected) "deselect" else "select") }
                val inputs = if (!enterPrice()) {
                    emptyList()
                } else {
                    val min = picture.button(GameButton.FILTER_MIN)
                    val max = picture.button(GameButton.FILTER_MAX)
                    if (min == null || max == null) {
                        phase = p.copy(single = true)
                        return filterWindow(picture)
                    }
                    listOf(
                        Action.EnterText(min, rule.minPrice.toString(), "Filter: min price ${rule.minPrice}"),
                        Action.EnterText(max, filterMax(rule).toString(), "Filter: max price ${filterMax(rule)}"),
                    )
                }
                val allEntries = taps + inputs
                if (allEntries.isEmpty()) {
                    phase = Phase.FilterCheck(p.tier)
                    return tapOn(picture, GameButton.FILTER_OK, "confirm filter ${p.tier}", pace.afterFilterOkMs)
                }
                input = null
                phase = p.copy(step = FilterStep.CHECK_FOLLOWUP, taps = p.taps + taps.size)
                return Outcome.Act(
                    Action.Series(allEntries, pace.sequenceGapMs, "set filter ${p.tier} ${rule.minPrice}–${filterMax(rule)}"),
                    pace.afterInputMs,
                )
            }
        }
    }

    /** Are there as many characters in the price field as expected? (+1 for the cursor; not readable = OK) */
    private fun digitCountsFit(digitCounts: Int?, number: Int): Boolean {
        val expected = number.toString().length
        return digitCounts == null || digitCounts == expected || digitCounts == expected + 1
    }

    private fun enter(picture: Screen, button: GameButton, number: Int, reason: String): Outcome {
        val fieldRect = picture.button(button) ?: return Outcome.Unsure("Field $button not found", pace.unknownMs)
        return Outcome.Act(Action.EnterText(fieldRect, number.toString(), reason), pace.afterInputMs)
    }

    /** Did the app report "worked" – and is (if readable) roughly the right number of digits in the field? */
    private fun inputSucceeded(digitCounts: Int?, number: Int): Boolean {
        val ok = input == true
        input = null
        if (!ok) return false
        val expected = number.toString().length
        if (digitCounts != null && digitCounts != expected && digitCounts != expected + 1) { // +1: cursor
            logger("Price field shows $digitCounts characters instead of $expected – input did not take")
            return false
        }
        return true
    }

    /**
     * Price fields do not work: remember it, log it and carry on with the old behavior (the bot checks every row's price itself).
     * Nov 23 (coordinator): not for good any more – tried again after 10, 20, 40 min, or sooner ([priceFieldsAgain]).
     */
    private fun priceFieldsNotWorking(picture: Screen, p: Phase.FilterSet): Outcome {
        // Nov 23: a failed input may have gone through in one field (long run: "20" in the max field while the bot thought
        // "60") – from now on the bot does not know for sure which prices the game's filter holds.
        filterPricesUnsure = true
        // Nov 11 (long run: never bid on B- again after that): if the price fields already worked in this run, it was
        // just a hiccup – try again (at most 2 times in a row). Otherwise the old prices stayed in the
        // game's filter (e.g. 10–20 from C-), and the list for B- would always be empty from now on.
        if (priceFieldsWork == true && priceFieldsError < 2) {
            priceFieldsError++
            logger("Price fields: input did not work this time – again (step by step)")
            input = null
            phase = p.copy(step = FilterStep.RANK, single = true, taps = p.taps + 1)
            return filterWindow(picture)
        }
        val tryAgain = priceFieldsWork == false // a new try after giving up did not work either
        priceFieldsWork = false
        priceFieldsThisTime = false
        filterMaxSet = null
        priceFieldsPauseMs = if (priceFieldsPauseMs == 0L) pace.priceFieldsRetryMs else minOf(priceFieldsPauseMs * 2, pace.priceFieldsRetryMaxMs)
        val fromPos = clock.plusMillis(priceFieldsPauseMs)
        priceFieldsRetryFrom = fromPos
        logger(
            (if (tryAgain) "Price fields still cannot be filled in" else "Price fields in the filter cannot be filled in") +
                " – the bot checks the prices itself; trying again at ${timeOfDay(fromPos)} (sooner if a list looks filtered by other prices)",
        )
        phase = Phase.FilterCheck(p.tier)
        return tapOn(picture, GameButton.FILTER_OK, "confirm filter ${p.tier} (without price fields)", pace.afterFilterOkMs)
    }

    /** Nov 23: does this filter enter the price fields? (Always while they work; after giving up only when tried again.) */
    private fun enterPrice(): Boolean = priceFieldsWork != false || priceFieldsThisTime

    /** The price fields were entered and checked – the game's filter holds this rule's prices (Confirm comes next). */
    private fun priceFieldsWorked(tier: String, rule: SearchRule) {
        if (priceFieldsWork == null) logger("Price fields can be filled in")
        if (priceFieldsWork == false) logger("Price fields work again – the filter holds ${rule.minPrice}–${filterMax(rule)} again")
        priceFieldsWork = true
        priceFieldsAlreadyWorked = true
        priceFieldsError = 0
        priceFieldsPauseMs = 0
        priceFieldsRetryFrom = null
        priceFieldsThisTime = false
        priceFieldsRequested = false
        filterMaxSet = tier to filterMax(rule)
        filterPricesConfirmed = rule.minPrice to filterMax(rule)
        filterPricesUnsure = false
        wrongListSince = null
    }

    /**
     * Nov 23: the filter is opened for [tier] (the 5 s gap between reloads is already kept). While the price fields are given
     * up, decide whether this filter tries them again ([priceFieldsAgain]); asked for from the bidding list, it does.
     */
    private fun filterSession(tier: String, current: Instant) {
        wrongListSince = null
        if (priceFieldsWork != false) {
            priceFieldsThisTime = false
            priceFieldsRequested = false
            return
        }
        if (priceFieldsThisTime) return // the same try (the filter is opened once more)
        val rule = activeRules.firstOrNull { it.copyTier == tier } ?: return
        priceFieldsThisTime = priceFieldsRequested || priceFieldsAgain(rule, current, listWrong = false)
        priceFieldsRequested = false
    }

    /**
     * Nov 23 (coordinator: "the bot must not lose a rank's list for the rest of the night"): the price fields were given up
     * – try them again now? Every try is a filter, so the 5 s gap between reloads is always kept ([filterNotYet]).
     *  - Regularly: [Pace.priceFieldsRetryMs] after giving up, doubling with every failed try up to [Pace.priceFieldsRetryMaxMs]
     *    (10, 20, 40 min).
     *  - Sooner, at most every [Pace.priceFieldsUrgentMs], if the game's filter holds prices that hide this rule's copies: the
     *    prices last confirmed do not cover the rule (switching to a rule with another range), or the rule's list looks
     *    filtered ([listWrong]: empty or only prices outside the rule, see [priceFieldsCheck]) while the filter is known
     *    or suspected to hold other prices.
     * The bids are not affected: while the filter is not verified, a bid always needs a readable row price ≤ max ([priceThroughFilter]).
     */
    private fun priceFieldsAgain(rule: SearchRule, current: Instant, listWrong: Boolean): Boolean {
        if (priceFieldsWork != false) return false
        val fromPos = priceFieldsRetryFrom
        if (fromPos != null && !current.isBefore(fromPos)) {
            priceFieldsRetryAttempts++
            logger("Price fields: trying them again (given up ${priceFieldsPauseMs / 60_000} min ago)")
            return true
        }
        val confirmed = filterPricesConfirmed
        val rulePrices = rule.minPrice to filterMax(rule)
        val reason = when {
            confirmed != null && (confirmed.first > rulePrices.first || confirmed.second < rulePrices.second) ->
                "the game's filter holds ${confirmed.first}–${confirmed.second}, ${rule.copyTier} needs ${rulePrices.first}–${rulePrices.second}"
            listWrong && priceFieldsAlreadyWorked && (filterPricesUnsure || confirmed != rulePrices) ->
                "the list for ${rule.copyTier} looks filtered by other prices"
            else -> return false
        }
        if (priceFieldsUrgentAt?.let { Duration.between(it, current).toMillis() < pace.priceFieldsUrgentMs } == true) return false
        priceFieldsUrgentAt = current
        priceFieldsRetryAttempts++
        logger("Price fields: trying them again now – $reason")
        return true
    }

    /**
     * Nov 23: in the bidding list while the price fields are given up – does the rule's list look filtered by other prices
     * (empty, or only prices outside the rule), for [Pace.priceFieldsSuspectMs] and across a reload? Or is the regular try
     * due? Then ask for a filter with a new try (the list is set again, with the 5 s gap). true = asked for.
     */
    private fun priceFieldsCheck(picture: Screen, rule: SearchRule, current: Instant): Boolean {
        if (priceFieldsWork != false || filterTier != rule.copyTier || priceFieldsRequested) return false
        val prices = picture.rows.filter { !it.covered }.mapNotNull { it.price }
        val wrong = when {
            picture.rows.isEmpty() -> true
            prices.isEmpty() -> null // nothing readable – no conclusion
            else -> prices.none { it in rule.minPrice..filterMax(rule) }
        }
        when (wrong) {
            true -> if (wrongListSince == null) wrongListSince = current
            false -> wrongListSince = null
            null -> Unit
        }
        val since = wrongListSince
        val longEnough = since != null && Duration.between(since, current).toMillis() >= pace.priceFieldsSuspectMs &&
            lastQueryAt?.isAfter(since) == true
        val due = priceFieldsRetryFrom?.let { !current.isBefore(it) } == true
        if (!longEnough && !due) return false
        if (!priceFieldsAgain(rule, current, listWrong = longEnough)) return false
        priceFieldsRequested = true
        filterTier = null
        return true
    }

    /** After the filter: does the list really show the new rank? (Badge color: C purple, B green, A red) */
    private fun checkFilter(picture: Screen, p: Phase.FilterCheck): Outcome {
        val letter = p.tier.first()
        val seen = picture.rows.mapNotNull { it.tier }
        val fits = letter !in "CBA" || seen.all { it == letter }
        if (!fits) {
            if (!p.refreshedOnce) {
                // Nov 22 (rate limit): not right after the filter's Confirm – the game may refuse it ("too frequently");
                // maybe the list shows the new rank by itself meanwhile.
                queryTooEarly(clock, pace.queryGapMs, "List still shows ${seen.distinct()}")?.let { return it }
                // Nov 9: after Confirm the list sometimes still shows the old rank – refreshing helps.
                phase = p.copy(refreshedOnce = true)
                return tapOn(picture, GameButton.REFRESH, "list still shows ${seen.distinct()} – refresh", pace.afterRefreshMs)
            }
            // Nov 23 (review): opening the filter again only once a reload is allowed (its Confirm reloads the list) – and
            // only then does this count as a failed attempt (the list may show the new rank by itself meanwhile).
            filterNotYet(clock)?.let { return it }
            filterFailedAttempts++
            logger("Filter ${p.tier}: list still shows ${seen.distinct()} – again")
            if (filterFailedAttempts > 2) return finish(StopReason.FILTER_NOT_WORKING)
            return openFilter(picture, p.tier)
        }
        filterFailedAttempts = 0
        filterTier = p.tier
        sortAttempts = 0
        beforeSwipes = null
        phase = Phase.Search
        logger("Filter set to ${p.tier}" + (filterStart?.let { " · ⏱ ${duration(it, clock)}" } ?: ""))
        filterStart = null
        return Outcome.Wait("Filter ${p.tier} set", 150)
    }

    // ---------------- Bidding ----------------

    private fun bidWindowTap(picture: Screen, current: Instant): Outcome {
        // Nov 11 ("+" next to the Starry Gems): the red X of the Bid window is in the purchase bar at the top. A
        // Bid window that has only just become visible (or is only visible briefly) is therefore ONLY used for the planned "Bid"
        // – for everything else (X, message) first wait for a second screenshot. If the window is closing, it is
        // gone on the next screenshot, and nothing was tapped.
        val notice = picture.notice
        // Nov 11 (field test 1.20, new rule): "Just keep bidding, no matter which message – except the error message
        // (-7)." Only the message in its exact form counts as "-7" (and not right after "Verify").
        val afterVerify = verifyAt?.let { Duration.between(it, current).toMillis() < pace.messageAfterVerifyMs } == true
        val limitMessage = notice != null && notice.short && notice.likeLimit && !afterVerify
        if (!placeSteady && (phase !is Phase.BidOpen || limitMessage)) {
            return Outcome.Wait("Bid window is opening or closing – waiting briefly", pace.steadyMs)
        }
        // Nov 11 (long run: second X on a window that was already closing → "+"): just tapped the X ourselves –
        // the window is closing. Do not evaluate again and tap nothing until it is gone.
        if (phase == Phase.Search && recent(xTapAt, current)) {
            return Outcome.Wait("Bid window is closing (X tapped) – waiting", pace.steadyMs)
        }
        if (notice == null) bidMessageSince = null else bidMessageLast = current
        // Nov 11 (field test 1.20): learn the position of the Bid button (steady window, nothing on top).
        if (notice == null && placeSteady) picture.button(GameButton.BID)?.let { bidButtonLearned = it }
        if (notice != null) {
            // Nov 11 (review: message stayed in the window): never wait forever.
            val since = bidMessageSince ?: current.also { bidMessageSince = it }
            if (Duration.between(since, current).toMillis() >= pace.messageStopMs) {
                logger("Message in the Bid window has not gone away for ${pace.messageStopMs / 60_000} minutes – stopping")
                return finish(StopReason.MESSAGE_STALLED)
            }
            // The "-7" message: 50 bids reached – then it cannot bid any more (clean up My Biddings).
            if (limitMessage) return shortMessage(picture, notice, current)
            // Nov 11 (review: "+" tap): a NEW "Bidding successful" over a Bid window that is closing –
            // the bid went through. Remember it and just wait until the window is gone. NEVER tap.
            if (notice.likeSuccess) successInWindow(current)?.let { return it }
            // Nov 12 (review: "+" tap): "Bidding successful" over a Bid window in which the bot does NOT want to bid
            // right now (after pause → resume, old message after the bid …) – the window is closing by itself. Never tap the X,
            // just wait. Limited: Bid window at most [Pace.bidWindowMaxMs], message at most [Pace.messageStopMs].
            if (notice.likeSuccess && phase !is Phase.BidOpen) {
                return Outcome.Wait("\"Bidding successful\" – the Bid window closes by itself, tapping nothing", pace.messageWaitMs)
            }
            // All other messages (outbid, "Bid Failure" of another copy, message after Verify …): the checks below run as
            // without a message (closing for "too expensive" etc. still works), but Bid is not tapped until the band is gone
            // (Nov 23, review round 3). The X at the top still stays locked as long as the window could be closing.
        }

        // After the secondary password the Bid window is back → "Bid" once more.
        (phase as? Phase.Password)?.let { pw ->
            passwordWorked()
            // Dec 3 (live test 1.70): the password came after "Buyout Price"; after "Verify" the game shows the Bid window
            // again and nothing was bought (a buyout needs "Confirm" in the game's confirm window, which never came). Then
            // "Buyout Price" may be tapped ONCE more – with all checks of [buyoutWindow] again (same price as the list, max,
            // SG, budget, steady screenshot). Without "Verify" (should not happen): only wait for the window to close.
            pw.buyout?.let { b ->
                phase = if (pw.checkedAt != null && buyoutAfterPassword.add(b.goal.id)) {
                    logger("Buyout ${b.goal.id}: secondary password accepted, the Bid window is back – checking the buyout once more")
                    buyoutAttempted -= b.goal.id
                    Phase.BidOpen(b.goal, current)
                } else {
                    b.copy(since = current, confirmedAt = null)
                }
            }
        }
        (phase as? Phase.Password)?.let { pw ->
            val goal = pw.goal
            val cur = picture.currentBidValue
            // Safety: if "Current Bid" is already at my bid, it went through with the password –
            // then do NOT bid again (otherwise I would outbid myself).
            if (goal != null && cur != null && cur >= goal.price) {
                registerBid(goal, goal.price, current, " – after the secondary password (Current Bid $cur)")
                // Nov 11 (long run: "+" tap): the window now usually closes by itself – just wait as after "Confirm"
                // (see [Pace.windowClosedWaitMs]); counted from "Verify".
                phase = Phase.Confirmed(goal, pw.checkedAt ?: current)
                return Outcome.Wait("Bid is in – Bid window will close by itself", pace.steadyMs)
            }
            phase = goal?.let { Phase.BidOpen(it, current) } ?: Phase.Search
        }

        return when (val p = phase) {
            is Phase.BidOpen -> if (p.goal.buyout != null) buyoutWindow(picture, p, current) else {
                // Nov 9 (field test 1.8): Current Bid cannot be below the price in the list (prices
                // only go up). Read smaller = a digit got lost → counts as NOT readable.
                val listPrice: Int? = if (p.goal.listPriceKnown) p.goal.price - BID_STEP else null
                val readValue = picture.currentBidValue
                val cur = readValue?.takeIf { listPrice == null || it >= listPrice }
                if (readValue != null && cur == null) {
                    logger("Current Bid misread ($readValue, the list showed $listPrice) – counts as not readable")
                }
                val sg = lastSg
                // Nov 11: close (red X at the top) only when the window is steady – otherwise wait one screenshot.
                // Nov 11 (long run): the decision "close" then stays (see [Phase.BidOpen.release]).
                // Nov 12 (review: "+" tap): if the auction is ending right now (at most [ENDS_SHORTLY_SEC] s remaining) or has
                // just ended, the window may close by itself – a tap on the X at the top would then hit the "+" below it.
                // Then do not close, but wait: if the window closes, all is well (see [backInList]); if it is
                // still there [Pace.windowClosedWaitMs] after the end, it does not close by itself – then use the X after all.
                // The remaining time is rounded down to whole seconds – so the end can be up to 1 s later.
                val endingNow = p.goal.endAt?.plusSeconds(1)?.let { end ->
                    Duration.between(current, end).toMillis() <= ENDS_NOW_WINDOW_SEC * 1000L && current.isBefore(end.plusMillis(pace.windowClosedWaitMs))
                } == true
                fun closer(why: String, text: String?, locks: Boolean = true): Outcome {
                    if (!placeSteady || endingNow) {
                        phase = p.copy(release = Close(why, text, locks))
                        return Outcome.Wait(
                            if (endingNow) "Auction is ending – Bid window may close by itself, not tapping the X"
                            else "Let the Bid window settle first, then close it",
                            pace.steadyMs,
                        )
                    }
                    text?.let { logger(it) }
                    return closeWithoutBid(picture, p.goal, current, why, locks)
                }
                p.release?.let { z -> return closer(z.why, z.text, z.locks) }
                // Nov 23 (review round 3): the bot does not tap Bid while a band lies over the window – the short waits below
                // count from the window's opening, or from the end of the last band in it if that came later.
                val waitFrom = bidMessageLast?.takeIf { it.isAfter(p.since) } ?: p.since
                // Nov 11 (review: bid 26 blindly with a maximum of 21): NEVER bid blindly. Without a readable "Current Bid"
                // the bot does not know what the game is bidding (the list may have moved – then a more expensive copy
                // opened). Read again for a few screenshots, otherwise close and do not open the row for 60 s.
                if (cur == null) {
                    if (Duration.between(waitFrom, current).toMillis() < pace.currentBidWaitMs) {
                        // Nov 12: "the same twice in a row" (below) starts over after an unreadable screenshot.
                        phase = p.copy(currentBidBefore = null)
                        return Outcome.Wait("Current Bid not readable – looking again", pace.steadyMs)
                    }
                    return closer("Current Bid not readable", "Current Bid not readable – no bid (never bid blindly)")
                }
                val nextValue = cur + BID_STEP
                when {
                    !p.goal.rule.allowed(cur.toDouble()) ->
                        closer("too expensive", "Price is now $cur – does not fit ${p.goal.rule}")
                    // Nov 11 (long run: own bid outbid): much more expensive than in the list → probably a
                    // different copy opened (list moved). The planned row itself is fine – do not lock it.
                    listPrice != null && cur > listPrice + MAX_PRICE_JUMP ->
                        closer("other copy?", "Current Bid $cur, the list showed $listPrice – probably a different copy, not bidding", locks = false)
                    sg == null -> closer("SG balance not readable", "SG balance not readable – no bid")
                    nextValue > sg -> closer("too little SG", "Bid $nextValue SG, but only $sg SG available – not bidding")
                    budgetRemaining(sg)?.let { nextValue > it } == true ->
                        closer("budget", "Bid $nextValue SG no longer fits the SG budget – not bidding")
                    // Nov 11: bidding again while cleaning up My Biddings despite "-7" (the outbid bid already has its slot).
                    !bids.canBid && !p.goal.fromMyBids -> closer("limit full", null)
                    // Nov 26 (owner: "click by positions when bidding – whatever the message says, the price of the copy is
                    // known, just bid; only for the Bid button"): a message band lies over the Bid button – tap Bid at its
                    // LEARNED position anyway, if everything else is certain (see [bidThroughMessage]). Never Buyout or Confirm.
                    notice != null && bidThroughMessage(picture, notice, p.goal, nextValue) != null -> {
                        val g = bidThroughMessage(picture, notice, p.goal, nextValue)!!
                        val fieldText = if (picture.bidFieldPattern != null) bidFieldCheck(picture.bidFieldPattern, cur, nextValue, p.goal.rule)
                        else "bid field under the message – not checked"
                        phase = Phase.BidTapped(p.goal.copy(price = nextValue, currentBidRead = true, bidField = fieldText), current)
                        bidTaps++
                        bidThroughMessageTaps++
                        Outcome.Act(
                            Action.Tap(g, "Bid for $nextValue SG at the learned position, through the message ${messageName(notice)} ($fieldText)", SHORT_TAP_MS),
                            pace.afterBiddingMs,
                        )
                    }
                    // Nov 23 (review: "unknown messages in the Bid window are tapped through"): a message the bot does not know
                    // lies over the window (the pause in [gameBrake] is over) – NEVER tap Bid under it, not even at the learned
                    // position. Wait until it is gone; if it stays, close the window with the red X (that is not under it).
                    foreignInWindow(picture) ->
                        if (foreignMessageStays(current)) {
                            closer("unknown message", "Unknown message over the Bid window does not go away – closing it, no bid")
                        } else {
                            Outcome.Wait("Unknown message over the Bid window – not tapping Bid under it", pace.messageWaitMs)
                        }
                    // Nov 12 (review): if the price in the row was not readable (only the game's filter says "up to the
                    // max price"), the comparison with the list is missing – a lost digit ("12" instead of "120") would not be
                    // noticed. Then only bid once "Current Bid" was read the same on two steady screenshots in a row
                    // (at most the max price, see above). If that does not work within [Pace.currentBidWaitMs] × 2: close.
                    !p.goal.listPriceKnown && (!placeSteady || p.currentBidBefore != cur) -> {
                        if (placeSteady) phase = p.copy(currentBidBefore = cur)
                        if (Duration.between(waitFrom, current).toMillis() >= 2 * pace.currentBidWaitMs) {
                            closer("Current Bid not certain", "Current Bid not read the same twice (price in the row unreadable) – no bid")
                        } else {
                            Outcome.Wait("Price in the row was not readable – reading Current Bid a second time", pace.steadyMs)
                        }
                    }
                    // Nov 23 (review round 3: "messages are told apart only by the size of their band"): any two-line band counted
                    // as the known "Bid Failure", and Bid was then tapped at its learned position UNDER the band. Now Bid is never
                    // tapped while a message band lies over the window (every band there covers the Bid button) – wait until it is
                    // gone; if it stays [Pace.windowClosedWaitMs], close the window with the red X (that is not under it). "-7",
                    // "Bidding successful" and unknown bands are handled above as before.
                    notice != null ->
                        // Counted in THIS window only (a band from an earlier Bid window does not count).
                        if (bidMessageSince?.let { Duration.between(pausedAfter(maxOf(it, p.since)), current).toMillis() >= pace.windowClosedWaitMs } == true) {
                            closer("message over the Bid button", "A message has been lying over the Bid button for ${pace.windowClosedWaitMs / 1000} s – closing, no bid")
                        } else {
                            Outcome.Wait("Message over the Bid window – not tapping Bid under it, waiting until it is gone", pace.messageWaitMs)
                        }
                    // Nov 11 (field test 1.20: "remember where the buttons are"): first screenshot of the window and the button
                    // is NOT at its learned position (still opening) – wait one screenshot.
                    !placeSteady && picture.button(GameButton.BID) != null && !atLearnedSpot(picture.button(GameButton.BID)!!) ->
                        Outcome.Wait("Bid window is still opening – Bid button not at its position yet", pace.steadyMs)
                    // Nov 9: only tap the "Bid" button if it was found on THIS screenshot (Nov 23: never at a learned position).
                    picture.button(GameButton.BID) == null -> {
                        if (Duration.between(waitFrom, current).toMillis() < pace.windowWaitMs) {
                            Outcome.Unsure("Bid window without a Bid button found – waiting", 300)
                        } else {
                            closer("Bid button not found", "Bid button not found in the Bid window – closing")
                        }
                    }
                    // Nov 23 (review round 3: "the bot assumes the bid field holds Current Bid + 1"): the field is editable – a tap
                    // on "+" or a quirk of the game could raise it, and "Bid" bids what is IN the field. Read on THIS screenshot:
                    //  - nothing at all readable on the first image of the window (normally the digits are there, as learned
                    //    digits or '?') – look once more on a steady screenshot before tapping without the check;
                    //  - higher than Current Bid + 1, above the rule's highest bid, or a learned digit that does not fit
                    //    ([bidFieldVerdict]) – never Bid and never correct it with + or −: on a steady screenshot the window is
                    //    closed with the red X;
                    //  - otherwise Bid, the log says what the field showed ([bidFieldCheck]).
                    picture.bidFieldPattern == null && !placeSteady ->
                        Outcome.Wait("Bid field not readable on this screenshot – looking again on a steady one", pace.steadyMs)
                    bidFieldVerdict(picture.bidFieldPattern, nextValue, p.goal.rule) == FieldVerdict.TOO_HIGH && !placeSteady ->
                        Outcome.Wait("Bid field shows ${fieldDisplay(picture.bidFieldPattern)} instead of $nextValue – looking again on a steady screenshot", pace.steadyMs)
                    bidFieldVerdict(picture.bidFieldPattern, nextValue, p.goal.rule) == FieldVerdict.TOO_HIGH -> {
                        bidFieldWrong++
                        closer(
                            "bid field ${fieldDisplay(picture.bidFieldPattern)}",
                            "Bid field shows ${fieldDisplay(picture.bidFieldPattern)} instead of $nextValue SG (Current Bid $cur, at most " +
                                "${p.goal.rule.highestBid} SG) – not tapping Bid, closing the window (never correcting the field with + or −)",
                        )
                    }
                    else -> {
                        val fieldText = bidFieldCheck(picture.bidFieldPattern, cur, nextValue, p.goal.rule)
                        phase = Phase.BidTapped(p.goal.copy(price = nextValue, currentBidRead = true, bidField = fieldText), current)
                        bidTaps++
                        // Nov 9: always only "Bid", never "Buyout Price".
                        tapOn(picture, GameButton.BID, "Bid for $nextValue SG ($fieldText)", pace.afterBiddingMs)
                    }
                }
            }
            // Nov 9: after "Bid" there is usually no confirm window – the game goes straight to the list.
            // Nov 11 (review: slow network): if the Bid window is still there afterwards, it may close in a moment
            // (the server answers late). Close only after [Pace.windowClosedWaitMs] and only on a steady screenshot.
            is Phase.BidTapped -> afterWindowTap(p.since, current, "Bid tapped") {
                logger("Bid window still open ${pace.windowClosedWaitMs / 1000} s after tapping Bid – closing, bid does not count")
                closeWithoutBid(picture, p.goal, current, if (throttledSince(p.since)) "Bid refused: \"too frequently\"" else "Bid had no effect")
            }
            // Nov 22 (buyout): never tap Buyout (or Bid) again – if the window stays open, close it like after Bid.
            // Dec 3: after "Confirm" in the buyout confirm window the Bid window can show for a moment – counted from Confirm;
            // if it stays, the SG balance decides afterwards whether the buyout went through.
            is Phase.BuyoutTapped -> afterWindowTap(p.confirmedAt ?: p.since, current, if (p.confirmedAt != null) "Buyout confirmed" else "Buyout tapped") {
                logger("Bid window still open ${pace.windowClosedWaitMs / 1000} s after Buyout – closing, buyout probably did not go through")
                closeWithoutBid(picture, p.goal, current, "Buyout had no effect", lockRow = false)
                    .also { buyoutCheck = BuyoutCheck(p.goal, p.sgBefore, current) }
            }
            // Nov 11 (cause of the "+" tap): right after "Confirm" a screenshot often still shows the Bid window
            // – it is closing BY ITSELF. Earlier the bot tapped the X here; when the tap arrived, the
            // window was gone and the "+" next to the Starry Gems was underneath. Now: wait long (see above).
            is Phase.Confirmed -> afterWindowTap(p.since, current, "Confirm tapped") {
                phase = Phase.Search
                tapOn(picture, GameButton.CLOSE, "close Bid window (still open after Confirm)", pace.afterTapMs)
            }
            else -> {
                phase = Phase.Search
                val reason = if (bidAfterCrossClose) "close Bid window (opened by the X in My Biddings – the list had moved)" else "close Bid window (no bid open)"
                bidAfterCrossClose = false
                tapOn(picture, GameButton.CLOSE, reason, pace.afterTapMs)
            }
        }
    }

    /**
     * Nov 22 (owner): Bid window of a row opened for buyout. The "Buyout Price" button is tapped only if, on a steady
     * screenshot, the buyout price in the window reads the SAME as in the list, is at most the rule's buyout maximum, SG and
     * budget are enough, and the yellow button is recognized on THIS screenshot. Otherwise the window is closed (never Bid).
     */
    private fun buyoutWindow(picture: Screen, p: Phase.BidOpen, current: Instant): Outcome {
        val goal = p.goal
        val expected = goal.buyout ?: return closeWithoutBid(picture, goal, current, "buyout without price", lockRow = false)
        fun release(why: String): Outcome {
            buyoutAttempted += goal.id
            if (!placeSteady) {
                phase = p.copy(release = Close("buyout: $why", null, false))
                return Outcome.Wait("Let the Bid window settle first, then close it", pace.steadyMs)
            }
            logger("Buyout ${goal.id}: $why – closing the window, no buyout")
            return closeWithoutBid(picture, goal, current, "buyout: $why", lockRow = false)
        }
        p.release?.let { z -> return release(z.why.removePrefix("buyout: ")) }
        val max = goal.rule.buyoutMax
        if (!buyoutOn || max == null) return release("buyout is switched off")
        if (!placeSteady) return Outcome.Wait("Bid window is opening – checking the buyout price on a steady screenshot", pace.steadyMs)
        val readValue = picture.buyoutPrice
        val button = picture.button(GameButton.BUYOUT_PRICE)
        // A message over the window ("Bid Failure", "-7" …): something is going on – not now.
        if (readValue != expected || button == null || picture.notice != null) {
            if (Duration.between(p.since, current).toMillis() < pace.currentBidWaitMs) {
                return Outcome.Wait("Buyout price or button not certain yet – looking again", pace.steadyMs)
            }
            return release(
                when {
                    readValue == null -> "buyout price not readable"
                    readValue != expected -> "buyout price $readValue, the list showed $expected"
                    button == null -> "Buyout button not recognized (gray?)"
                    else -> "a message lies over the window"
                },
            )
        }
        val sg = lastSg
        when {
            readValue > max -> return release("buyout price $readValue above the maximum $max")
            sg == null -> return release("SG balance not readable")
            readValue > sg -> return release("only $sg SG available")
            budgetRemaining(sg)?.let { readValue > it } == true -> return release("SG budget")
        }
        buyoutAttempted += goal.id
        phase = Phase.BuyoutTapped(goal, current, sg)
        logger("Buyout: tapping \"Buyout Price\" for $readValue SG (${goal.id})")
        return Outcome.Act(Action.Tap(button, "Buyout for $readValue SG (${goal.id})"), pace.afterBiddingMs)
    }

    /**
     * From when a window should close after the tap at [since]: if a loading screen came afterwards, only from its end.
     * Nov 22 (rate limit): likewise after a pause because of "too frequently" (see [pausedAfter]).
     */
    private fun afterLoading(since: Instant): Instant = pausedAfter(loadingOverAt?.takeIf { it.isAfter(since) } ?: since)

    /**
     * Nov 22 (rate limit): [since], or the end of a pause because of a message of the game if that came later (a pause that is
     * still running lies in the future – then no waiting time has run out yet). The bot tapped nothing during the pause.
     */
    private fun pausedAfter(since: Instant): Instant = (tooOftenPauseUntil ?: pauseOverAt)?.takeIf { it.isAfter(since) } ?: since

    /**
     * Nov 23 (review): the unknown message in the Bid or confirm window has stayed [Pace.windowClosedWaitMs] after its pause –
     * then the window is closed with the red X (never a tap under the message). Toasts usually go away after 2–4 s.
     */
    private fun foreignMessageStays(current: Instant): Boolean =
        throttleMessageSince?.let { Duration.between(pausedAfter(it), current).toMillis() >= pace.windowClosedWaitMs } == true

    /** Nov 23 (review round 3): what the bid field says about the planned bid (Current Bid + 1), see [bidFieldVerdict]. */
    private enum class FieldVerdict { CHECKED, PARTIAL_MATCH, UNREADABLE, LOWER, TOO_HIGH }

    /**
     * Nov 23 (review round 3): compares the bid field ([pattern], digit by digit, '?' = digit not learned yet) with the planned
     * bid [nextValue] = Current Bid + 1. TOO_HIGH ("Bid" would or could bid more than planned) when the field has more digits,
     * when even its smallest possible value is above [nextValue] or the rule's highest bid, or when a learned digit differs and
     * it is not certain that the field is lower. Unlearned digits are counted as 0 (smallest) and 9 (largest).
     */
    private fun bidFieldVerdict(pattern: String?, nextValue: Int, rule: SearchRule): FieldVerdict {
        if (pattern == null) return FieldVerdict.UNREADABLE
        val shouldBe = nextValue.toString()
        if (pattern.length != shouldBe.length) return if (pattern.length > shouldBe.length) FieldVerdict.TOO_HIGH else FieldVerdict.LOWER
        val min = pattern.replace('?', '0').toLong()
        val max = pattern.replace('?', '9').toLong()
        val fits = pattern.indices.all { pattern[it] == '?' || pattern[it] == shouldBe[it] }
        return when {
            min > nextValue || min > rule.highestBid -> FieldVerdict.TOO_HIGH
            fits -> if ('?' in pattern) FieldVerdict.PARTIAL_MATCH else FieldVerdict.CHECKED
            max < nextValue -> FieldVerdict.LOWER
            else -> FieldVerdict.TOO_HIGH
        }
    }

    /** The bid field for the log: "56 SG", or "\"5?\" (? = digit not learned yet)". */
    private fun fieldDisplay(pattern: String?): String =
        if (pattern == null) "?" else if ('?' in pattern) "\"$pattern\" (? = digit not learned yet)" else "$pattern SG"

    /**
     * Nov 23 (review round 3): the bid field on the screenshot on which "Bid" is tapped (never [FieldVerdict.TOO_HIGH]) – text for
     * the log and the counters.
     *  - Current Bid + 1: checked.
     *  - Not readable, or only partly ("5?" fits 53): tap as before – "Current Bid" was checked (at most the rule's max
     *    price). The digits 2, 3, 6 and 7 of this font are not learned yet (about 2 of 3 prices); refusing would stop most bids
     *    (measured on the real Bid windows and in the long run, see EnduranceRunTest). The crop goes into the learning images.
     *  - Lower than Current Bid + 1: tap as before – "Bid" can then never bid more than planned (maybe a first bid on a copy
     *    without bids; to be checked on a phone). Logged.
     */
    private fun bidFieldCheck(pattern: String?, cur: Int, nextValue: Int, rule: SearchRule): String =
        when (bidFieldVerdict(pattern, nextValue, rule)) {
            FieldVerdict.CHECKED -> {
                bidFieldChecked++
                "bid field $pattern checked"
            }
            FieldVerdict.PARTIAL_MATCH -> {
                bidFieldUnchecked++
                "bid field \"$pattern\" fits, not fully readable"
            }
            FieldVerdict.LOWER -> {
                bidFieldUnchecked++
                logger("Bid field shows ${fieldDisplay(pattern)}, Current Bid $cur – lower than $nextValue SG: tapping Bid, it cannot bid more than planned")
                "bid field ${fieldDisplay(pattern)}, lower"
            }
            else -> {
                bidFieldUnchecked++
                "bid field not readable"
            }
        }

    /** Nov 23 (review round 3): Bid taps with the bid field read as Current Bid + 1 / not checked (unreadable or lower). */
    var bidFieldChecked: Int = 0
        private set
    var bidFieldUnchecked: Int = 0
        private set

    /** Nov 23 (review round 3): Bid windows closed because the bid field showed more than Current Bid + 1. */
    var bidFieldWrong: Int = 0
        private set

    /** Nov 26: when My Biddings was last looked through (regular check or cleanup); null = not yet in this run. */
    private var lastCheckAt: Instant? = null

    /**
     * Nov 26 (owner): is the regular check of My Biddings due? Only with own bids running, at most every
     * [Pace.myBidsCheckMs] (counted from the first look in this run, so not right at the start), never while
     * waiting after "50 bids".
     */
    private fun checkDue(current: Instant): Boolean {
        if (runStartAt == null) runStartAt = current
        // Nothing to gain while SG or budget are used up: outbid SG come back by themselves, re-bidding is not possible.
        if (pace.myBidsCheckMs <= 0 || bids.openBids() == 0 || bids.limitReported || budgetPlanned || tooLittleSg) return false
        // Nov 26 (owner): a copy known as outbid that no pass has handled yet → look at once (at most every minute).
        // Only copies outbid during this run (not ones from before the start).
        val start = runStartAt ?: current.also { runStartAt = it }
        val newlyOutbid = bids.outbidRunning(current, since = start).map { it.id }.filter { it !in checkedOutbid }
        val mostRecent = lastCheckAt
        if (newlyOutbid.isNotEmpty() && (mostRecent == null || Duration.between(mostRecent, current).toMillis() >= pace.myBidsAfterOutbidMs)) {
            logger("Outbid: ${newlyOutbid.size} own bid(s) (${newlyOutbid.take(3).joinToString()}) – looking in My Biddings now")
            return true
        }
        if (mostRecent == null) {
            lastCheckAt = current
            return false
        }
        return Duration.between(mostRecent, current).toMillis() >= pace.myBidsCheckMs
    }

    /** Nov 26: a new pass through My Biddings, with the copies known as outbid right now (see [Cleanup.outbidAtStart]). */
    private fun newCleanup(current: Instant, viaCount: Boolean = false, checkup: Boolean = false): Cleanup =
        Cleanup(current, viaCount, checkup).also { a -> bids.outbidRunning(current).forEach { a.outbidAtStart += it.id } }

    /** Nov 26: when this run first looked at the bidding list (outbid copies from before do not bring a check forward). */
    private var runStartAt: Instant? = null

    /** Nov 26: outbid copies a finished pass has seen (they do not bring the next check forward again). */
    private val checkedOutbid = HashSet<String>()

    /** Nov 26: how often Bid was tapped at its learned position through a message band (for tests and the report). */
    var bidThroughMessageTaps = 0
        private set

    /**
     * Nov 26 (owner): may "Bid" be tapped at its learned position although a message band lies over it? Returns the
     * learned position, or null (then the bot waits until the band is gone, as before). All of these must hold:
     *  - the band is neither "too frequently" (the game refuses taps) nor the "-7" form (50 bids – handled elsewhere);
     *  - the window stands still ([placeSteady]) and the Bid button was learned on a clear window in this run;
     *  - the window is really where it was: the yellow Buyout button (never covered by the band) is right below the
     *    learned Bid position, or the visible lower edge of the Bid button is found at the learned position;
     *  - the price in the row was read (the bot knows what the copy costs; Current Bid and the rule were checked above);
     *  - the bid field, if it can be read at all, does not show more than the next bid.
     * Only "Bid" – Buyout and Confirm are never tapped under a band.
     */
    private fun bidThroughMessage(picture: Screen, m: Message, goal: Target, nextValue: Int): Spot? {
        if (!pace.bidThroughMessage || !placeSteady || m.likeTooOften || (m.short && m.likeLimit)) return null
        if (!goal.listPriceKnown) return null
        val g = bidButtonLearned ?: return null
        val buyoutAmount = picture.button(GameButton.BUYOUT_PRICE)
        val buyoutPresent = buyoutAmount != null && abs(buyoutAmount.x - g.x) <= 60 && (buyoutAmount.y - g.y) in BUYOUT_BELOW_BID_PX
        val bid = picture.button(GameButton.BID)
        val bidEdgePresent = bid != null && abs(bid.x - g.x) <= BUTTON_SPOT_PX && (bid.y - g.y) in -BUTTON_SPOT_PX..BID_EDGE_PX
        if (!buyoutPresent && !bidEdgePresent) return null
        if (picture.bidFieldPattern != null && bidFieldVerdict(picture.bidFieldPattern, nextValue, goal.rule) == FieldVerdict.TOO_HIGH) return null
        return g
    }

    /** Nov 26: for the log – what the band was taken for (by its text, if it was read). */
    private fun messageName(m: Message): String {
        val what = when {
            m.likeSuccess -> "\"Bidding successful\""
            m.likeFailure -> "\"Bid Failure\""
            else -> "(unknown)"
        }
        return what + (m.text?.let { " \"${it.take(60)}\"" } ?: " (width ${m.widthPx})")
    }

    /** Nov 11 (field test 1.20): is the Bid button at its learned position (window fully open)? */
    private fun atLearnedSpot(p: Spot): Boolean {
        val g = bidButtonLearned ?: return false
        return abs(p.x - g.x) <= BUTTON_SPOT_PX && abs(p.y - g.y) <= BUTTON_SPOT_PX
    }

    /**
     * Nov 11 (review: slow network → X hit the "+"): after "Bid", "Confirm" or "Verify" ([since]) the
     * window closes by itself as soon as the game answers. Until [Pace.windowClosedWaitMs] just wait; after that close it
     * on a steady screenshot ([release], X); if it is still there after [Pace.windowStuckMs]: stop, tap nothing more.
     */
    private fun afterWindowTap(since: Instant, current: Instant, what: String, release: () -> Outcome): Outcome {
        val ms = Duration.between(afterLoading(since), current).toMillis()
        if (ms >= pace.windowStuckMs) {
            logger("$what – the window is still open after ${ms / 1000} s – stopping, tapping nothing more")
            return finish(StopReason.WINDOW_STUCK)
        }
        if (ms < pace.windowClosedWaitMs || !placeSteady) {
            return Outcome.Wait("$what – waiting until the window closes by itself", pace.messageWaitMs)
        }
        return release()
    }

    /**
     * Nov 11 (review): "Bidding successful" in the (closing) Bid window. If a bid was just in transit, it
     * arrived: remember it (if not done yet) and wait until the window closes by itself. Never tap.
     */
    private fun successInWindow(current: Instant): Outcome? {
        // Nov 11 (field test 1.20): because the bot now keeps bidding through messages, the message from the previous bid
        // may still be visible. Only a message that appeared AFTER the tap on Bid/Verify belongs to this bid.
        val since = successSince
        when (val p = phase) {
            is Phase.BidTapped -> if (since != null && !since.isBefore(p.since)) {
                registerBid(p.goal, p.goal.price, current, " – \"Bidding successful\" message in the Bid window")
                phase = Phase.Confirmed(p.goal, p.since)
            } else {
                return null
            }
            is Phase.Password -> if (p.goal != null && p.checkedAt != null && since != null && !since.isBefore(p.checkedAt)) {
                passwordWorked()
                registerBid(p.goal, p.goal.price, current, " – after the secondary password, \"Bidding successful\" message")
                phase = Phase.Confirmed(p.goal, p.checkedAt)
            } else {
                return null
            }
            is Phase.Confirmed -> Unit
            else -> return null
        }
        return Outcome.Wait("\"Bidding successful\" – the Bid window closes by itself, tapping nothing", pace.messageWaitMs)
    }

    /**
     * Short message in the Bid window: "Server status code:-7" = already 50 bids (Nov 8).
     *
     * Nov 9 (field test 1.8: a message after the secondary password counted as "50 bids", although My Biddings
     * showed 1 bid): not every short message is the limit. It is only believed if
     *  - My Biddings shows almost full (from 45 running bids), or
     *  - it is as wide as the real "-7" message ([Message.likeLimit]) AND the counter is not known
     *    or it comes again after a new attempt (new "Bid").
     * Otherwise: close the window with X, lock the row briefly and try once more.
     *
     * Nov 9 (field test 1.10/1.11): if it counts as the limit, the bot then (and ONLY then) opens My Biddings. If
     * the counter there shows clearly fewer than 50 and the message was not certain, it was a false alarm – keep bidding.
     */
    private fun shortMessage(picture: Screen, notice: Message, current: Instant): Outcome {
        val goal = goalOf(phase)
        val number = bids.gameCount
        val almostFull = number != null && bids.ongoing >= bids.limit - LIMIT_BUFFER
        val suspicion = limitSuspicion
        val newAttempt = suspicion == null || bidTaps > suspicion.second
        val again = suspicion != null && bidTaps > suspicion.second &&
            Duration.between(suspicion.first, current).toMillis() <= pace.limitSuspicionMs
        // Nov 11 (review): ONLY a message in the form of the real "-7" message counts as "-7".
        val sure = notice.likeLimit && (almostFull || again)
        val real = sure || (notice.likeLimit && number == null)
        phase = Phase.Search
        // Remember when/at which Bid the message came – if it comes again after a new attempt, it is certain.
        limitSuspicion = current to bidTaps
        // Nov 11: when bidding again in My Biddings, try only once – after that the row is dismissed.
        if (goal?.fromMyBids == true) {
            cleanup?.noRebid?.putIfAbsent(goal.id, "bidding again did not work: message in the Bid window" + if (real) " (-7)" else "")
        }
        if (real) {
            bids.limitMessage(current, sure)
            logger("Game reports: 50 bids reached – cleaning up My Biddings (bid again on outbid ones or dismiss them)")
            // No 60 s lock for the row: after the waiting time (or a false alarm) exactly this row should be next again.
            return tapOn(picture, GameButton.CLOSE, "close Bid window (limit)", pace.afterTapMs)
        }
        if (newAttempt) {
            logger(
                "Short message in the Bid window (width ${notice.widthPx}), but " +
                    (if (number != null) "My Biddings only shows ${bids.ongoing} bids" else "it does not look like \"-7\"") +
                    " – no limit. Trying again",
            )
            goal?.let { locks(it.id, current, "message in the Bid window") }
        }
        return tapOn(picture, GameButton.CLOSE, "close Bid window (message, no limit)", pace.afterTapMs)
    }

    /**
     * Nov 22 (buyout): after "Buyout Price" a window came that the bot does not know and that stays. Tap NOTHING; mark this
     * screenshot as uncertain (the app saves it for the report) and stop at the next step.
     */
    private fun buyoutUnknown(picture: Screen): Outcome? {
        val p = phase as? Phase.BuyoutTapped ?: return null
        logger("Buyout ${p.goal.id}: unknown window after \"Buyout Price\" (${picture.place.text}) – tapping nothing, stopping")
        stopAfterImage = StopReason.BUYOUT_UNKNOWN
        return Outcome.Unsure("Buyout: unknown confirmation window – saving this screenshot, tapping nothing", pace.steadyMs)
    }

    /**
     * Dec 3 (live test 1.69): after "Buyout Price" the game asks "Starry Gems spent: N – Confirm purchasing directly?" with
     * the same Cancel / Confirm buttons as the confirm window of a bid. "Confirm" is tapped only if
     *  - the amount, when readable, is exactly the buyout price checked in the Bid window (otherwise: red X, no buyout),
     *  - buyout is still switched on and the price is at most the rule's buyout maximum, SG and budget are enough,
     *  - no unknown message lies over the window.
     * If the amount is not readable, the price from the Bid window counts (checked there on a steady screenshot), but only on
     * a steady screenshot of this window. Never "Cancel"; Confirm at most once – afterwards only waiting (stop after 20 s).
     */
    private fun buyoutConfirmWindow(picture: Screen, p: Phase.BuyoutTapped, current: Instant): Outcome {
        val goal = p.goal
        p.confirmedAt?.let { at ->
            val ms = Duration.between(afterLoading(at), current).toMillis()
            if (ms >= pace.windowStuckMs) {
                logger("Buyout ${goal.id}: confirm window is still open ${ms / 1000} s after Confirm – stopping, tapping nothing more")
                return finish(StopReason.WINDOW_STUCK)
            }
            if (ms < pace.windowClosedWaitMs || !placeSteady) {
                return Outcome.Wait("Buyout confirmed – waiting until the window closes", pace.messageWaitMs)
            }
            // Still open after 10 s: close with the red X; the SG balance shows afterwards whether it went through.
            buyoutCheck = BuyoutCheck(goal, p.sgBefore, current)
            phase = Phase.Search
            return confirmClose(picture, "buyout: still open after Confirm")
        }
        fun decline(why: String): Outcome {
            logger("Buyout ${goal.id}: confirm window – $why, not confirming, closing with X")
            phase = Phase.Search
            return confirmClose(picture, "buyout: $why")
        }
        val price = goal.buyout ?: return decline("no buyout price")
        val readValue = picture.confirmPrice
        val max = goal.rule.buyoutMax
        val sg = lastSg
        when {
            !buyoutOn || max == null -> return decline("buyout is switched off")
            price > max -> return decline("$price SG above the maximum $max")
            readValue != null && readValue != price -> {
                // One more look on a steady screenshot (the window may still be opening), then close.
                if (!placeSteady) return Outcome.Wait("Buyout confirm window shows $readValue SG – looking again on a steady screenshot", pace.steadyMs)
                return decline("shows $readValue SG, the buyout price was $price SG")
            }
            sg == null -> return decline("SG balance not readable")
            price > sg -> return decline("only $sg SG available")
            budgetRemaining(sg)?.let { price > it } == true -> return decline("SG budget")
        }
        if (foreignInWindow(picture)) {
            if (!foreignMessageStays(current)) {
                return Outcome.Wait("Unknown message over the buyout confirm window – not tapping Confirm", pace.messageWaitMs)
            }
            return decline("an unknown message does not go away")
        }
        if (readValue == null && !placeSteady) {
            return Outcome.Wait("Amount in the buyout confirm window not readable yet – looking again on a steady screenshot", pace.steadyMs)
        }
        val button = picture.button(GameButton.CONFIRM) ?: return Outcome.Unsure("Confirm button not found", pace.unknownMs)
        if (readValue == null) logger("Buyout ${goal.id}: amount in the confirm window not readable – trusting the Bid window ($price SG)")
        phase = p.copy(confirmedAt = current)
        logger("Buyout: tapping \"Confirm\" for $price SG (${goal.id})")
        return Outcome.Act(Action.Tap(button, "Confirm buyout $price SG (${goal.id})"), pace.afterConfirmMs)
    }

    /**
     * Nov 9 (field test 1.8): NEVER "Cancel" in the confirm window ("Decline after Bid does nothing there").
     * If the amount really does not fit, the red X at the top right closes the window (then the X of the Bid window).
     */
    private fun confirmWindowTap(picture: Screen, current: Instant): Outcome {
        (phase as? Phase.Password)?.let { pw ->
            passwordWorked()
            pw.goal?.let { phase = Phase.BidTapped(it, current) }
            pw.buyout?.let { phase = it.copy(confirmedAt = null) }
        }
        (phase as? Phase.BuyoutTapped)?.let { return buyoutConfirmWindow(picture, it, current) }
        // Just tapped "Confirm", the window is just not closed yet → wait, do NOT tap the X.
        // Nov 11 (review: slow network): wait long (see [Pace.windowClosedWaitMs]), stop after 20 s.
        (phase as? Phase.Confirmed)?.let { b ->
            val ms = Duration.between(afterLoading(b.since), current).toMillis()
            if (ms >= pace.windowStuckMs) {
                logger("Confirm window is still open after ${ms / 1000} s – stopping, tapping nothing more")
                return finish(StopReason.WINDOW_STUCK)
            }
            if (ms < pace.windowClosedWaitMs || !placeSteady) {
                return Outcome.Wait("Confirm tapped – waiting until the window closes", pace.messageWaitMs)
            }
        }
        val p = phase as? Phase.BidTapped
        if (p == null) {
            // Nov 11 (long run): just tapped the X ourselves – the window is still closing. Do not tap again
            // (otherwise every further attempt counts, and the bot stops with "window stuck" for no reason).
            if (phase == Phase.Search && recent(xTapAt, current)) {
                return Outcome.Wait("Confirm window is closing (X tapped) – waiting", pace.steadyMs)
            }
            phase = Phase.Search
            return confirmClose(picture, "not mine")
        }
        // Nov 9 (field test 1.8: "confirm shows 8 SG" with a real 59): an amount that cannot be right
        // (fewer digits, below the minimum bid or far below the bid from the Bid window) counts as NOT readable.
        val readValue = picture.confirmPrice
        val amount = readValue?.takeIf { amountPlausible(it, p.goal) }
        if (readValue != null && amount == null) {
            logger("Amount in the confirm window misread ($readValue SG, expected ${p.goal.price} SG) – counts as not readable")
        }
        val sg = lastSg
        val rest = sg?.let { budgetRemaining(it) }
        if (amount != null && (!p.goal.rule.bidAllowed(amount) || (sg != null && amount > sg) || (rest != null && amount > rest))) {
            logger("Confirm shows $amount SG – does not fit (at most ${p.goal.rule.highestBid} SG${sg?.let { ", $it SG available" } ?: ""}), closing with X")
            locks(p.goal.id, current, "$amount SG too expensive")
            if (p.goal.fromMyBids) cleanup?.noRebid?.putIfAbsent(p.goal.id, "$amount too expensive")
            phase = Phase.Search
            return confirmClose(picture, "$amount SG too expensive")
        }
        // Nov 11 (review): only trust the Bid window if "Current Bid" was readable there – otherwise never confirm
        // (close with the red X, never Cancel).
        if (amount == null && !p.goal.currentBidRead) {
            logger("Amount in the confirm window not readable and Current Bid was not either – not confirming, closing with X")
            locks(p.goal.id, current, "amount not readable")
            if (p.goal.fromMyBids) cleanup?.noRebid?.putIfAbsent(p.goal.id, "amount not readable")
            phase = Phase.Search
            return confirmClose(picture, "amount not readable")
        }
        // Nov 23 (review): a message the bot does not know lies over the confirm window – NEVER tap Confirm then. Wait until it
        // is gone; if it stays, close the window with the red X (never Cancel).
        if (foreignInWindow(picture)) {
            if (!foreignMessageStays(current)) {
                return Outcome.Wait("Unknown message over the confirm window – not tapping Confirm", pace.messageWaitMs)
            }
            logger("Unknown message over the confirm window does not go away – not confirming, closing with X")
            locks(p.goal.id, current, "unknown message")
            if (p.goal.fromMyBids) cleanup?.noRebid?.putIfAbsent(p.goal.id, "unknown message")
            phase = Phase.Search
            return confirmClose(picture, "unknown message")
        }
        val price = amount ?: p.goal.price
        if (amount == null) logger("Amount in the confirm window not readable – trusting the Bid window ($price SG)")
        val button = picture.button(GameButton.CONFIRM) ?: return Outcome.Unsure("Confirm button not found", pace.unknownMs)
        // [registerBid] subtracts the SG right away by itself (Nov 12).
        registerBid(p.goal, price, current, "")
        phase = Phase.Confirmed(p.goal.copy(price = price), current)
        return Outcome.Act(Action.Tap(button, "Confirm $price SG"), pace.afterConfirmMs)
    }

    /**
     * Can the amount read in the confirm window be right? The bid from the Bid window is expected.
     * More than expected is possible (someone bid in the meantime) – the upper limit checks that afterwards.
     */
    private fun amountPlausible(amount: Int, goal: Target): Boolean =
        amount.toString().length >= goal.price.toString().length &&
            amount >= goal.rule.minPrice + BID_STEP &&
            amount >= goal.price - AMOUNT_TOLERANCE

    /** Close the confirm window with the red X – never with "Cancel". If it is stuck, the bot stops. */
    private fun confirmClose(picture: Screen, why: String): Outcome {
        confirmXInRow++
        if (confirmXInRow > MAX_X_ATTEMPTS) {
            logger("Confirm window does not close with X – bot stops so it does not tap anything wrong")
            return finish(StopReason.WINDOW_STUCK)
        }
        return tapOn(picture, GameButton.CLOSE, "close confirm window with X ($why)", pace.afterTapMs)
    }

    /** Close the Bid window without a bid using the red X and lock the row briefly (no back and forth). */
    private fun closeWithoutBid(picture: Screen, goal: Target, current: Instant, why: String, lockRow: Boolean = true): Outcome {
        phase = Phase.Search
        if (lockRow) locks(goal.id, current, why)
        if (goal.fromMyBids) cleanup?.noRebid?.putIfAbsent(goal.id, why)
        return tapOn(picture, GameButton.CLOSE, "close Bid window ($why)", pace.afterTapMs)
    }

    /** Nov 9 (field test 1.8): do not open this row again for [Pace.lockRowMs]. */
    private fun locks(id: String, current: Instant, why: String) {
        blockedUntil[id] = current.plusMillis(pace.lockRowMs)
        logger("Row $id: not opening again for ${pace.lockRowMs / 1000} s ($why)")
    }

    private fun goalOf(p: Phase): Target? = when (p) {
        is Phase.BidOpen -> p.goal
        is Phase.BidTapped -> p.goal
        is Phase.Password -> p.goal
        is Phase.Confirmed -> p.goal
        else -> null
    }

    /** A bid was placed: remember it, log the time, and have the row checked (clock?). */
    private fun registerBid(goal: Target, price: Int, current: Instant, how: String) {
        val wasNew = bids.bidAmount(goal.id) == null
        lastBidAt = current
        // Nov 12 (review: budget exceeded): the SG display at the top right only shows the deduction ~2 s later. Since
        // the bot keeps bidding through "Bidding successful" (instead of waiting 3–4 s), it kept bidding with the old
        // SG balance during that time – with budget 30 and bids of 16, 2 bids went through (32 SG). So: subtract the bid
        // ourselves right away (on EVERY bid, also without a confirm window) – higher displayed values only count after [SG_DISPLAY_AFTER_BID_MS].
        val before = sgAtBidStart
        // Nov 12 (review before 1.34): only if the display dropped by EXACTLY this bid, it has already been subtracted.
        // In every unclear case (e.g. another bid was deducted at the same time) subtract – better assume too little SG
        // for a moment than too much (otherwise the bot could bid over the budget for 2–3 s).
        lastSg = lastSg?.let { if (before != null && it == before - price) it else it - price }
        sgAtBidStart = null
        sgSameSince = current
        bids.bidPlaced(goal.id, goal.rule.copyTier, price, goal.timeLeftSec, current)
        biddedInPass = true
        pendingCheck = Check(goal.id, current, wasNew, atMost = goal.rule.highestBid)
        // Nov 22 (rate limit): a bid went through – the "too frequently" count starts over.
        tooOftenInRow = 0
        logger(
            (if (goal.rebid) "Re-bid placed" else "Bid placed") + ": ${goal.rule.copyTier} for $price SG (${goal.id})$how" +
                (goal.bidField?.let { " · $it" } ?: "") + (bidStart?.let { " · ⏱ ${duration(it, current)}" } ?: ""),
        )
        bidStart = null
        // Nov 11: bid again while cleaning up My Biddings.
        if (goal.fromMyBids) cleanup?.let { a ->
            logger("My Biddings: outbid at ${a.rebid?.second ?: "?"} → bid again with $price")
            a.rebid = null
            a.finished += goal.id
            a.rebidCount++
            a.atEnd = false // the list may have moved meanwhile – check the end again
        }
    }

    /**
     * Nov 9: did the last bid arrive? On the row: clock = yes (I am in front), hammer = yes, but outbid right
     * away, no icon (after [Pace.bidWithoutSignMs]) = no → does not count. No longer visible → leave it open.
     */
    private fun checkLastBid(freeRows: List<Row>, current: Instant) {
        val pr = pendingCheck ?: return
        val since = Duration.between(pr.since, current).toMillis()
        val z = freeRows.firstOrNull { it.id == pr.id }
        when {
            // Nov 22 (review): our clock on the row, but the row's price is above the rule's highest bid (max price + 1) –
            // then a bid went higher than allowed (e.g. "Current Bid" misread). Read the same on two screenshots → stop
            // loudly (report), never bid on. A single misread price only waits for the next screenshot.
            z != null && z.sign == Sign.CLOCK && z.price != null && z.price > pr.atMost -> {
                if (pr.tooHigh == z.price) {
                    logger(
                        "SAFETY: our bid on ${pr.id} shows ${z.price} SG – above the rule's highest bid ${pr.atMost} SG. " +
                            "Stopping – please save a report",
                    )
                    pendingCheck = null
                    stopAfterImage = StopReason.BID_TOO_HIGH
                } else {
                    pendingCheck = pr.copy(tooHigh = z.price)
                }
            }
            z != null && z.sign == Sign.CLOCK -> {
                logger("Bid arrived: clock on the row (${pr.id})")
                pendingCheck = null
            }
            z != null && z.sign == Sign.HAMMER -> {
                logger("Bid ${pr.id} arrived, but outbid right away (hammer)")
                pendingCheck = null
            }
            // Nov 11 (long run, review): a single screenshot without a recognized icon is not enough – the icon is sometimes
            // not recognized. Only on two screenshots without an icon does the bid count as not arrived (otherwise a bid
            // where I am in front would drop out of the bookkeeping, and the bot would later outbid itself).
            z != null && z.hasTimeLeft && since >= pace.bidWithoutSignMs && pr.withoutSign < 1 -> {
                pendingCheck = pr.copy(withoutSign = pr.withoutSign + 1)
            }
            z != null && z.hasTimeLeft && since >= pace.bidWithoutSignMs -> {
                logger(
                    if (z.outbidCross) "Bid ${pr.id} still shows the red X in My Biddings – does not count"
                    else "Bid ${pr.id} did NOT arrive (no icon on the row) – does not count",
                )
                bids.bidNotArrived(pr.id, pr.wasNew)
                locks(pr.id, current, "bid did not arrive")
                pendingCheck = null
            }
            since > pace.bidCheckMs -> pendingCheck = null
        }
    }

    /** Duration as text, e.g. "3,4 s" (German decimal comma; for timing in the log). */
    private fun duration(from: Instant, deadline: Instant): String =
        String.format(java.util.Locale.GERMANY, "%.1f s", Duration.between(from, deadline).toMillis() / 1000.0)

    // ---------------- Secondary password (Nov 9) ----------------

    private fun secondaryPassword(picture: Screen, current: Instant): Outcome {
        if (!hasSecondaryPassword) {
            passwordMissing = true
            // Nov 11 (review): do not wait forever – stop after 5 minutes (lock phone, report).
            val since = passwordMissingSince ?: current.also { passwordMissingSince = it }
            if (Duration.between(since, current).toMillis() >= pace.passwordMissingStopMs) return finish(StopReason.SECONDARY_PASSWORD_MISSING)
            return Outcome.Wait("Please enter the secondary password in the settings", 5000)
        }
        passwordMissingSince = null
        val p = phase as? Phase.Password
        when {
            p == null -> {
                // Just tapped "Bid" → enter the password. Remember the target so the bot can continue bidding afterwards.
                val goal = when (val old = phase) {
                    is Phase.BidTapped -> old.goal
                    is Phase.BidOpen -> old.goal
                    else -> null
                }
                input = null
                // Dec 3: after "Buyout Price" (29 Nov test: the game asks for the password there too) – remember the buyout.
                phase = Phase.Password(goal, entered = true, checkedAt = null, buyout = phase as? Phase.BuyoutTapped)
                val fieldRect = picture.button(GameButton.PASSWORD_FIELD) ?: return Outcome.Unsure("Password field not found", pace.unknownMs)
                return Outcome.Act(Action.EnterPassword(fieldRect, "enter secondary password"), pace.afterInputMs)
            }
            p.checkedAt == null -> {
                val ok = input == true
                input = null
                if (!ok) return finish(StopReason.SECONDARY_PASSWORD_INPUT)
                phase = p.copy(checkedAt = current)
                verifyAt = current
                // Never "Forgot Password" – only "Verify".
                return tapOn(picture, GameButton.PASSWORD_OK, "Verify", pace.afterTapMs)
            }
            Duration.between(p.checkedAt, current).toMillis() < pace.passwordCheckMs ->
                return Outcome.Wait("waiting for the secondary password to be checked", 400)
            // The window is (still) there again after "Verify" → wrong. Do not try again.
            else -> return finish(StopReason.SECONDARY_PASSWORD_WRONG)
        }
    }

    private fun passwordWorked() {
        if (!passwordConfirmed) logger("Secondary password accepted")
        passwordConfirmed = true
    }

    // ---------------- My Biddings ----------------

    /**
     * My Biddings. The bot only comes here after "-7" (Nov 9) or at about 50 by its own count (Nov 11)
     * and then cleans up – see [Cleanup]. If it is here for another reason (e.g. opened by hand), it only reads
     * and goes back.
     */
    private fun myBids(picture: Screen, current: Instant): Outcome {
        // Back from the Bid window (bidding again while cleaning up)? First evaluate what the change of window means.
        backInList(current)?.let { return it }
        cleanup?.let { a ->
            val nb = a.rebid
            if (nb != null && goalOf(phase) == null) {
                // Back in My Biddings, but no bid placed → this row gets dismissed.
                a.rebid = null
                a.atEnd = false
                a.noRebid.putIfAbsent(nb.first, "bidding again did not work")
                logger("My Biddings: bidding again on ${nb.first} did not work (${a.noRebid[nb.first]})")
            }
        }
        if (picture.notice != null) {
            // Nov 11 (review): never wait forever.
            val since = myMessageSince ?: current.also { myMessageSince = it }
            if (Duration.between(since, current).toMillis() >= pace.messageStopMs) {
                logger("My Biddings: a message has not gone away for ${pace.messageStopMs / 60_000} minutes – stopping")
                return finish(StopReason.MESSAGE_STALLED)
            }
            return Outcome.Wait("Message on screen – waiting briefly", pace.messageMs)
        }
        myMessageSince = null
        val a0 = cleanup
        val atFirst = a0 == null || a0.firstLook
        // Nov 9 (field test: "? bids running"): if "Bidding Items: N" is not readable, but the list is not full
        // (fewer rows than fit), the visible rows are ALL the bids. Otherwise the bot counts by itself.
        val readValue = picture.ongoingBids
        // Nov 11 (long run: "3 bids" instead of 50): fewer rows than fit only means "that is all of them"
        // if the list is at the very top and nothing lies above it – further down often only 3 rows are fully visible.
        val atVeryTop = picture.rows.firstOrNull()?.let { kotlin.math.abs(it.topY - MY_FIRST_TOP) <= 10 } == true &&
            picture.notice == null && picture.rows.none { it.covered }
        val number = readValue ?: picture.rows.size.takeIf { atVeryTop && it in 1 until MY_BIDS_VISIBLE }
        if (atFirst) {
            picture.rows.size.takeIf { readValue == null }?.let { n ->
                logger(
                    "My Biddings: counter not readable – " +
                        if (number != null) "counting the rows: $n" else "counting by myself (${bids.openBids()} own bids)",
                )
            }
        }
        bids.myBidsRead(number, picture.rows, current)
        picture.sg?.let { sgRead(it, current) }
        checkLastBid(picture.rows.filter { !it.covered }, current)
        stopAfterImage?.let { return finish(it) }
        val state = "My Biddings: ${number ?: "?"} bids running" + (picture.sg?.let { " · $it SG" } ?: "")

        // Nov 11: after "-7" the bot cleans up (even if it is already here).
        val a = a0 ?: if (bids.limitReported && bids.bidAgainFrom == null) newCleanup(current).also { cleanup = it } else null
        if (a == null) {
            // Nov 23 (review round 3): wait for the gap between two reloads first (then the line is logged only once).
            navigationTooEarly(current, "Back to the Bidding Market")?.let { return it }
            logger(state)
            return backToMarket(picture, current)
        }
        // Nov 9: if the counter shows fewer than 50 and "-7" was not certain, it was a false alarm.
        // Nov 11: the same if the bot is only here because of its own count – then there is still room.
        // Nov 12 (rule): "If it says 49 or less there, it can go back to the auction house and keep bidding. If
        // it says 50, it must first wait until others run out or I get outbid." So: counter below 50 → no
        // cleanup, go straight back (before, it already cleaned up from 45 – 1.5–2 minutes every few bids). Our own count
        // is at the value read afterwards; so the next look only comes once bids were placed again (no loop).
        if (!a.checkup && a.botActions == 0 && number != null && number < bids.limit && (a.viaCount || !bids.limitSure)) {
            val wasLimit = bids.limitReported
            bids.liftLimit()
            cleanup = null
            nextPassFrom = null
            logger(
                "$state – " + if (wasLimit) "that was not the 50 limit, bidding on" else "still room, no cleanup needed – bidding on",
            )
            return backToMarket(picture, current)
        }
        if (a.firstLook) {
            a.firstLook = false
            logger("$state – cleaning up: bid again on outbid ones (red X) or dismiss them")
        }
        return cleanupStep(picture, a, current)
    }

    /**
     * Nov 11: one step of cleaning up. The bot only taps when the list stands still (two screenshots with the same
     * rows) – and the X only on a row that was recognized with an X on EXACTLY this screenshot.
     */
    private fun cleanupStep(picture: Screen, a: Cleanup, current: Instant): Outcome {
        val rows = picture.rows.filter { !it.covered }
        for (z in rows) {
            val id = z.id ?: continue
            a.seen += id
            if (z.sign == Sign.CLOCK && !z.outbidCross) a.withClock += id
            val sec = z.timeLeftSec ?: continue
            if (z.hasTimeLeft && sec > 0) a.ends[id] = current.plusSeconds(sec.toLong())
        }
        if (Duration.between(a.start, current).toMillis() > pace.cleanupMaxMs) {
            logger("My Biddings: cleanup takes too long – stopping here")
            return cleanupDone(picture, current)
        }
        val sig = MyView(rows.map { "${it.id ?: "?"}:" + if (it.outbidCross) "X" else it.sign.name }, rows.map { it.topY })
        val prior = a.prior
        a.prior = sig
        if (!sig.staysSame(prior)) {
            a.wobblingSince = null
            return Outcome.Wait("My Biddings: waiting until the list stands still", pace.steadyPollMs)
        }
        if (!sig.sameAs(prior)) {
            // The rows stand still, but a number is read one way, then another: wait briefly, then carry on anyway.
            val since = a.wobblingSince ?: current.also { a.wobblingSince = it }
            if (Duration.between(since, current).toMillis() < pace.steadyWaitMaxMs) {
                return Outcome.Wait("My Biddings: rows not reliably read yet", pace.steadyPollMs)
            }
        }
        a.wobblingSince = null
        if (rows.isEmpty() && !picture.noBids) {
            val since = a.emptySince ?: current.also { a.emptySince = it }
            if (Duration.between(since, current).toMillis() < pace.emptyWaitMs) {
                return Outcome.Wait("My Biddings: list is still loading", pace.steadyPollMs)
            }
        } else {
            a.emptySince = null
        }

        a.gone?.let { k -> checkCross(rows, sig, a, k, current, counterRead = picture.ongoingBids != null)?.let { return it } }
        a.swipe?.let { w ->
            a.swipe = null
            checkMySwipe(picture, rows, sig, a, w)?.let { return it }
        }
        // First to the start of the list (the whole list should get its turn).
        if (!a.topChecked) {
            if (rows.isEmpty()) a.topChecked = true else return myBidsToTop(picture, rows, sig, a)
        }
        // From top to bottom: the first outbid row that has not had its turn in this pass yet.
        for (z in rows) {
            if (!z.outbidCross) continue
            val key = lookupKey(z)
            if (key in a.finished) continue
            if ((a.crossAttempts[key] ?: 0) >= MAX_CROSS_ATTEMPTS) continue
            // Nov 11 (long run: wrong row opened): if an auction at or above this row is about to end (also
            // one that is just above the screen – our own bookkeeping knows that), it disappears and everything
            // below it moves up – the tap would hit a different copy. Wait briefly.
            // Nov 11 (review): also with 0 s or an unreadable remaining time at or above the row (it may disappear
            // in a moment) – but at most for [Pace.endsSimultaneouslyWaitMaxMs], so that a display that stays put blocks nothing.
            val sureSame = bids.endsSimultaneously(current) ||
                rows.any { it.topY <= z.topY && it.hasTimeLeft && (it.timeLeftSec ?: Int.MAX_VALUE) in 1..ENDS_SHORTLY_SEC }
            val maybeSame = rows.any { it.topY <= z.topY && it.hasTimeLeft && (it.timeLeftSec == null || it.timeLeftSec <= 0) }
            if (sureSame) {
                // Surely ends in a few seconds – that resolves itself by waiting.
                a.endsSimultaneouslySince = null
                a.prior = null
                return Outcome.Wait("My Biddings: an auction is about to end – the list will move up, waiting briefly", 1000)
            }
            if (!maybeSame) {
                a.endsSimultaneouslySince = null
            } else {
                val since = a.endsSimultaneouslySince ?: current.also { a.endsSimultaneouslySince = it }
                if (Duration.between(since, current).toMillis() < pace.endsSimultaneouslyWaitMaxMs) {
                    a.prior = null
                    return Outcome.Wait("My Biddings: an auction may be about to end (0 s or unreadable) – waiting briefly", 1000)
                }
            }
            return myRow(picture, z, key, sig, a, current)
        }
        if (a.atEnd || rows.isEmpty()) {
            refreshMyBids(picture, a, current)?.let { return it }
            return cleanupDone(picture, current)
        }
        if (a.swipes >= MAX_MY_SWIPES) {
            logger("My Biddings: end of list not reached after $MAX_MY_SWIPES swipes – stopping here")
            return cleanupDone(picture, current)
        }
        return myNext(picture, rows, sig, a)
    }

    /**
     * Nov 26 (owner: "if it sees I was outbid and nothing of it shows in My Biddings yet, refresh My Biddings"): at the end of a
     * pass, copies the Bidding Market showed as outbid (hammer) still have the clock here – the list is not up to date. Then
     * tap the green refresh button ONCE (at most one reload every 5 s) and go through the list again from the top.
     * null = nothing to do.
     */
    private fun refreshMyBids(picture: Screen, a: Cleanup, current: Instant): Outcome? {
        if (a.refreshedOnce || picture.button(GameButton.REFRESH) == null) return null
        val outdated = a.outbidAtStart.filter { it in a.withClock && it !in a.finished && bids.bidAmount(it)?.inList != false }
        if (outdated.isEmpty()) return null
        navigationTooEarly(current, "Refresh My Biddings")?.let { return it }
        a.refreshedOnce = true
        a.topChecked = false
        a.atEnd = false
        a.prior = null
        a.withClock.clear()
        a.botActions++
        logger(
            "My Biddings: ${outdated.size} copies outbid in the Bidding Market still show the clock here (${outdated.take(3).joinToString()}) – " +
                "refreshing the list, then once more from the top",
        )
        return tapOn(picture, GameButton.REFRESH, "refresh My Biddings (outbid copies still show the clock)", pace.afterRefreshMs)
    }

    /** How a row in My Biddings is recognized again (without readable values: by its position). */
    private fun lookupKey(z: Row): String = z.id ?: "row@${z.topY}"

    /**
     * Nov 11: which rule applies to a row in My Biddings? From our own bookkeeping (which copy type
     * the bot bid on). null = no matching rule.
     * Nov 11 (review): if the bot does not know the copy (e.g. after a restart), it does NOT bid again – from the
     * badge it only recognizes the letter (B), not whether it is B-, B or B+. Outbid → only press the X.
     */
    private fun ruleForMyRow(z: Row): SearchRule? {
        val copyTier = z.id?.let { bids.bidAmount(it)?.copyTier } ?: return null
        return activeRules.firstOrNull { it.copyTier == copyTier }
    }

    /** Nov 11: outbid row – bid again if everything fits, otherwise press the red X. */
    private fun myRow(picture: Screen, z: Row, key: String, sig: MyView, a: Cleanup, current: Instant): Outcome {
        val id = z.id
        val price = z.price
        val bidAmount = price?.plus(BID_STEP)
        val rule = ruleForMyRow(z)
        val sg = lastSg
        val why: String? = when {
            id == null -> "copy not readable"
            a.noRebid.containsKey(id) -> a.noRebid.getValue(id)
            rule == null -> "no matching rule (copy not from our own bookkeeping)"
            price == null || bidAmount == null -> "price not readable"
            !z.hasTimeLeft -> "auction over"
            // Nov 11 (review): never bid again without a readable remaining time (end unknown).
            z.timeLeftSec == null -> "remaining time not readable"
            price > rule.maxPrice -> "$bidAmount too expensive, at most ${rule.highestBid}"
            !rule.allowed(price.toDouble()) -> "price $price below the filter ${rule.minPrice}"
            !rule.timeFits(z.timeLeftSec) ->
                z.timeLeftSec?.let { "remaining time ${durationText(it)}, rule: only last ${rule.maxTimeLeftMin} min" } ?: "remaining time not readable"
            sg == null -> "SG balance not readable"
            bidAmount > sg -> "only $sg SG available"
            budgetRemaining(sg)?.let { bidAmount > it } == true -> "SG budget"
            stop.goalCopies?.takeIf { it > 0 }?.let { bids.boughtCopies + bids.frontOpen() >= it } == true -> "goal planned"
            else -> null
        }
        a.botActions++
        a.prior = null
        if (why == null && id != null && rule != null && price != null && bidAmount != null) {
            a.rebid = id to price
            phase = Phase.BidOpen(
                Target(
                    id, rule, bidAmount, z.timeLeftSec, rebid = true, fromMyBids = true,
                    endAt = z.timeLeftSec?.let { current.plusSeconds(it.toLong()) },
                ),
                current,
            )
            bidStart = current
            sgAtBidStart = lastSg
            return Outcome.Act(
                Action.Tap(z.performTap, "re-bid in My Biddings: ${rule.copyTier} for $bidAmount SG (${z.text()})"),
                pace.afterRowMs,
            )
        }
        // Nov 12 (field test 1.33: "the X does not work" – all three rows were shortly before or after the end of their
        // auction): over or about to end → no X, the row goes away by itself.
        val endAt = id?.let { bids.bidAmount(it)?.endAt ?: bids.finishedAt(it) ?: a.ends[it] }
        // Nov 12 (review before 1.35): if the remaining time of the row is readable, ONLY it counts. Our own bookkeeping (ends
        // remembered for up to 1 h) only if the time is not readable – otherwise a wrongly remembered end could block the X of an
        // outbid row for up to an hour.
        val endsSimultaneously = !z.hasTimeLeft || (
            z.timeLeftSec?.let { it <= CROSS_END_SEC }
                ?: (endAt != null && !endAt.isAfter(current.plusSeconds(CROSS_END_SEC.toLong())))
            )
        if (endsSimultaneously) {
            a.finished += key
            logger("My Biddings: ${z.text()} is over or about to end – no X (the row goes away by itself)")
            return Outcome.Wait("Auction ending – no X", pace.steadyPollMs)
        }
        val point = z.crossPoint
        if (point == null) {
            a.finished += key
            logger("My Biddings: red X at ${z.text()} not found exactly – leaving the row")
            return Outcome.Wait("red X not found exactly", pace.steadyPollMs)
        }
        a.crossAttempts[key] = (a.crossAttempts[key] ?: 0) + 1
        a.gone = CrossTap(key, id, sig, current, "outbid at ${price ?: "?"} → dismissed ($why) · ${id ?: "?"}")
        return Outcome.Act(Action.Tap(point, "press red X in My Biddings (${z.text()}: $why)"), pace.afterCrossMs)
    }

    /** Nov 11: after the X – is the row gone? null = yes (or given up), continue the flow. */
    private fun checkCross(
        rows: List<Row>,
        sig: MyView,
        a: Cleanup,
        k: CrossTap,
        current: Instant,
        counterRead: Boolean,
    ): Outcome? {
        // Nov 11 (test against the fake game): if several rows are missing after the X, usually an auction ended at the
        // same time – that is NOT a foreign window (before, the bot wrongly stopped here). The bot recognizes a window over
        // My Biddings by the screenshot no longer being My Biddings (then it stops, see step).
        if (sig.topY.size <= k.before.topY.size - 2) {
            logger("My Biddings: after the X ${k.before.topY.size - sig.topY.size} rows fewer (auction over?)")
        }
        val stillThere = if (k.id != null) rows.any { it.id == k.id && it.outbidCross } else sig.sameAs(k.before)
        if (!stillThere) {
            a.gone = null
            a.dismissed++
            // If "Bidding Items" was read on this screenshot, the number is already right (do not subtract twice).
            bids.dismissed(k.id, counting = !counterRead)
            k.id?.let {
                a.finished += it
                a.dismissedIds += it
            }
            logger("My Biddings: ${k.text}")
            return null
        }
        if (Duration.between(k.at, current).toMillis() < pace.crossWaitMs) {
            return Outcome.Wait("X pressed – waiting until the row is gone", pace.steadyPollMs)
        }
        a.gone = null
        if ((a.crossAttempts[k.lookupKey] ?: 0) >= MAX_CROSS_ATTEMPTS) {
            a.finished += k.lookupKey
            logger("My Biddings: the X does not work (${k.id ?: "?"}) – leaving the row")
        } else {
            logger("My Biddings: row ${k.id ?: "?"} is still there after the X – again")
        }
        return null
    }

    /** Nov 11: drag the list in My Biddings 3 rows down (back towards the start). */
    private fun myBidsToTop(picture: Screen, rows: List<Row>, sig: MyView, a: Cleanup): Outcome {
        a.toTopSwipes++
        a.botActions++
        a.prior = null
        val gone = 3 * ROW_GAP
        a.swipe = MySwipe(
            before = sig, beforeTop = emptyMap(), firstId = rows.first().id, firstTop = rows.first().topY,
            lastId = null, shouldBe = gone, toTop = true,
        )
        return mySwipe(picture, MY_UPWARD_START_Y, MY_UPWARD_START_Y + gone, "push the list in My Biddings up (look for the start)")
    }

    /**
     * Nov 11: push the list so far that the last fully visible row is at the very top afterwards – it is
     * then visible once more (that way the bot notices that no row was skipped).
     */
    private fun myNext(picture: Screen, rows: List<Row>, sig: MyView, a: Cleanup): Outcome {
        val lastOne = rows.last()
        // Nov 12 (field test 1.33): with [MY_EDGE_PX] of leeway and the ratio learned in the bidding list
        // (the same list in the game – it moves 1.14 to 1.3 times as far as the finger drags).
        val gone = (lastOne.topY - MY_FIRST_TOP - MY_EDGE_PX).coerceIn(ROW_GAP - MY_EDGE_PX, 3 * ROW_GAP)
        a.swipes++
        a.botActions++
        a.prior = null
        a.swipe = MySwipe(
            before = sig, beforeTop = rows.mapNotNull { z -> z.id?.let { it to z.topY } }.toMap(),
            firstId = rows.first().id, firstTop = rows.first().topY, lastId = lastOne.id, shouldBe = gone, toTop = false,
        )
        return swipeList(picture, fingerTravel(gone.toDouble()), "push the list in My Biddings further", clock).first
    }

    private fun mySwipe(picture: Screen, fromY: Int, toY: Int, reason: String): Outcome {
        val gone = kotlin.math.abs(toY - fromY)
        val duration = (gone.toLong() * pace.swipeDurationMs / (5 * ROW_GAP)).coerceAtLeast(300)
        return Outcome.Act(
            Action.Swipe(
                picture.fromReference(Spot(SWIPE_X, fromY)), picture.fromReference(Spot(SWIPE_X, toY)), duration, reason,
                holdMs = pace.swipeHoldMs,
            ),
            duration + pace.swipeHoldMs + pace.afterSwipeMs,
        )
    }

    /** Nov 11: after swiping in My Biddings (the list already stands still). null = continue the flow. */
    private fun checkMySwipe(picture: Screen, rows: List<Row>, sig: MyView, a: Cleanup, w: MySwipe): Outcome? {
        if (w.toTop) {
            val firstOne = rows.firstOrNull()
            val notMoved = sig.sameAs(w.before) ||
                (firstOne?.id != null && firstOne.id == w.firstId && w.firstTop != null && kotlin.math.abs(firstOne.topY - w.firstTop) <= STILL_TOLERANCE_PX)
            if (notMoved) {
                a.topChecked = true
                if (a.toTopSwipes > 1) logger("My Biddings: list is now at the very top")
                return null
            }
            if (a.toTopSwipes >= MAX_UPWARD_SWIPES) {
                a.topChecked = true
                logger("My Biddings: start of the list not found – starting here")
                return null
            }
            return myBidsToTop(picture, rows, sig, a)
        }
        val ids = rows.mapNotNull { z -> z.id?.let { it to z.topY } }.toMap()
        if (w.back) {
            if (w.lastId != null && w.lastId !in ids) logger("My Biddings: connection not found even after pushing back – carrying on")
            return null
        }
        if (sig.sameAs(w.before)) {
            a.atEnd = true // list did not move → end reached
            return null
        }
        if (w.lastId != null && w.lastId !in ids) {
            // Slid further than expected: the last row of the previous page is gone → one row back.
            logger("My Biddings: list slid further than expected – pushing one row back")
            a.botActions++
            a.prior = null
            a.swipe = MySwipe(sig, ids, rows.firstOrNull()?.id, rows.firstOrNull()?.topY, w.lastId, 0, toTop = false, back = true)
            return swipeList(picture, fingerTravel(-ROW_GAP.toDouble()), "push the list in My Biddings one row back", clock).first
        }
        val duplicate = ids.keys.filter { it in w.beforeTop }
        val moved = duplicate.map { w.beforeTop.getValue(it) - ids.getValue(it) }.takeIf { it.isNotEmpty() }?.average()?.toInt()
        if (moved != null && moved < w.shouldBe - ROW_GAP / 3) a.atEnd = true
        return null
    }

    /**
     * Nov 11: the whole list is done. If there is room afterwards (counter below 50), keep bidding right away.
     * Otherwise as before: do not bid until the earliest end of a bid (+5 s, at most 5 minutes).
     */
    private fun cleanupDone(picture: Screen, current: Instant): Outcome {
        val a = cleanup ?: return backToMarket(picture, current)
        cleanup = null
        // Nov 26: every full pass counts as the regular check too; the outbid copies known now were handled by it.
        lastCheckAt = current
        bids.outbidRunning(current).forEach { checkedOutbid += it.id }
        // Counter not readable, but the whole list was seen → the rows seen count.
        val complete = a.atEnd || picture.rows.isEmpty()
        if (bids.gameCount == null && complete && a.seen.isNotEmpty()) {
            bids.entriesCounted((a.seen - a.dismissedIds).size)
        }
        val text = "My Biddings done: ${a.rebidCount} bid again, ${a.dismissed} dismissed · approx. ${bids.records}/${bids.limit}"
        // Nov 11 (test against the fake game): whether there is room is told by the counter AFTER cleaning up ("Bidding Items",
        // otherwise our own count) – a pressed X alone is not enough if it stays full. After "-7" without a
        // single X it counts as full, no matter what the counter says (otherwise "-7" → cleanup → "-7" … in a circle).
        val full = bids.records >= bids.limit || (!a.viaCount && a.dismissed == 0)
        // At most ONE pass, then back. If there is still room afterwards, the next one may come right away when it is full
        // again; if it stays full, at the earliest in about 2 minutes (no loop).
        nextPassFrom = if (full) current.plusMillis(pace.roundGapMs) else null
        when {
            !full -> {
                bids.liftLimit()
                logger("$text – " + if (a.dismissed > 0) "room again, bidding on" else "still room, bidding on")
            }
            else -> {
                // No slot freed: wait until the earliest end of a bid (+5 s), at most about 2 minutes.
                val end = (a.ends.values.filter { it.isAfter(current) } + listOfNotNull(bids.nextEnd(current))).minOrNull()
                val fromPos = if (end == null) {
                    current.plusMillis(minOf(pace.limitWithoutTimeMs, pace.limitWaitMaxMs))
                } else {
                    val desired = end.plusMillis(pace.limitAfterRunMs)
                    val early = current.plusMillis(pace.limitAfterRunMs)
                    val late = current.plusMillis(pace.limitWaitMaxMs)
                    if (desired.isBefore(early)) early else if (desired.isAfter(late)) late else desired
                }
                if (!bids.limitReported) bids.limitMessage(current, sure = true) // own count: full
                bids.limitWaitUntil(fromPos)
                logger(
                    "$text – no slot freed · " + (end?.let { "first bid ends at ${timeOfDay(it)}" } ?: "no remaining time readable") +
                        " – bidding again from ${timeOfDay(fromPos)}",
                )
            }
        }
        return backToMarket(picture, current)
    }

    /**
     * Back to the Bidding Market (the bidding list checks filter and sort order there on every screenshot).
     * Nov 23 (review round 3): the menu tap reloads the bidding list – at most one reload every 5 s ([navigationTooEarly]).
     */
    private fun backToMarket(picture: Screen, current: Instant): Outcome {
        phase = Phase.Search
        beforeSwipes = null
        afterSwipe = null
        navigationTooEarly(current, "Back to the Bidding Market")?.let { return it }
        return tapOn(picture, GameButton.MENU_BIDDER_MARKET, "back to the Bidding Market", pace.afterTapMs)
    }

    // ---------------- Helpers ----------------

    /**
     * Nov 23 (review: "the SG budget can grow"): a steady balance ABOVE the start cannot come from this run's own bids (their
     * refunds bring it back to the start at most) – SG came in from outside: topped up during the run, SG of bids from before
     * the run, or the start balance was misread too low ("50" for "500", the same twice). Then the start is raised to what the
     * balance would have been at the start with these SG: the balance now plus what this run has used by its own bookkeeping
     * ([BidManager.netSg]). So the extra SG never become budget, and the SG check when counting purchases
     * ([BidManager.evaluate]) keeps working. Only a balance read the same for a while, not right after our own bid
     * ([sgStable]).
     */
    private fun startRaise(current: Instant) {
        val start = startSg ?: return
        val stable = sgStable(current) ?: return
        if (stable <= start) {
            accountLast = start.toLong() - stable
            return
        }
        // Nov 23 (review round 3, found in the long runs: with a top-up the budget was overshot by up to ~60 SG on 6 of 16
        // seeds – the bookkeeping had counted a won copy as "lost, SG came back"): what the balance showed as spent just
        // before (start − the last steady balance at or below the start) counts too, if it is more. Stricter, never looser.
        val spent = maxOf(bids.netSg(), accountLast ?: 0L)
        val newOne = (stable + spent).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        accountLast = null
        stop.sgBudget?.let {
            logger("SG balance $stable is above the start ($start) – SG came in from outside, the budget still counts only what this run spends (start now $newOne)")
        }
        startSg = newOne
    }

    /** Nov 23: start − the last steady SG balance at or below the start (what the balance showed as spent; see [startRaise]). */
    private var accountLast: Long? = null

    /** How many SG of the budget are still free (null = no budget set). */
    private fun budgetRemaining(sg: Int): Int? {
        val budget = stop.sgBudget ?: return null
        val spent = budgetSpent(sg) ?: return 0 // without start SG, risk nothing
        return budget - spent
    }

    /**
     * Nov 9: the SG this run has used for the budget – bought copies plus SG tied up in running bids (outbid bids give their
     * SG back, so the budget means "net SG spent"). null = start balance not known yet.
     *
     * Nov 23 (review: "the SG budget can grow"): from two independent sources, the LARGER one counts:
     *  - the SG balance: start − now, where the start is raised when SG come in from outside (see [startRaise]) – a top-up
     *    or a start balance misread too low adds nothing;
     *  - the bot's own bookkeeping ([BidManager.netSg]): bought (estimated) + bids in front right now – no balance
     *    reading at all, so a misread or a top-up cannot make it smaller.
     * A large sum of all bids placed is NOT used: overnight most bids are outbid and their SG come back (long runs: 2.5 to 2.8
     * times the net amount) – such a cap would stop the bot when only about 40 % of the budget is really spent.
     */
    private fun budgetSpent(sg: Int): Int? {
        val start = startSg ?: return null
        val account = start.toLong() - sg
        return maxOf(account, bids.netSg(), 0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun tapOn(picture: Screen, button: GameButton, reason: String, ms: Long, durationMs: Long = SHORT_TAP_MS): Outcome {
        val p = picture.button(button) ?: return Outcome.Unsure("Button $button not found ($reason)", pace.unknownMs)
        // Nov 9 (field test 1.9): afterwards the list shows other rows – what was remembered no longer applies.
        // Nov 22: and a new round starts (no longer waiting for the refresh).
        if (button in LIST_CHANGES) {
            forgetRemembered()
            roundWaiting = false
        }
        return Outcome.Act(Action.Tap(p, reason, durationMs), ms)
    }

    // ---------------- Remembered rows (Nov 9, field test 1.9) ----------------

    /**
     * "Bidding successful. Check it in My Biddings." lies over the list for 3–4 s after every bid. Instead of waiting,
     * the bot remembers the rows of the page (from screenshots without a message, or from the rows that are free) and uses
     * what it remembered for covered rows – it taps through the message (that works, as tested in the field).
     * Everything is forgotten when scrolling, refreshing, filtering/sorting and switching menus, and as soon as a
     * different copy is at a position than remembered.
     */
    private class Remembered(val row: Row, val endAt: Instant?, val at: Instant)

    private val remembered = ArrayList<Remembered>()

    private fun rememberedAt(topY: Int): Remembered? = remembered.firstOrNull { kotlin.math.abs(it.row.topY - topY) <= SAME_SPOT_PX }

    private fun forgetRemembered() = remembered.clear()

    /** Nov 11 (field test 1.20): does what was remembered come from a clear screenshot at most [REMEMBERED_MAX_MS] old? */
    private fun freshRemembered(g: Remembered, current: Instant): Boolean = Duration.between(g.at, current).toMillis() <= pace.rememberedMaxMs

    /** For tests and display: how many rows are remembered right now. */
    val rememberedRows: Int get() = remembered.size

    /** Rows for bidding: free rows as read, covered ones (or ones swallowed by the band) from memory. */
    internal fun rowsWithRemembered(picture: Screen, current: Instant): List<Row> {
        val free = picture.rows.filter { !it.covered }
        if (remembered.isNotEmpty()) {
            // Is a different copy at a position than remembered (scrolled, reloaded)? Then forget everything.
            val different = free.any { z -> val g = rememberedAt(z.topY); z.id != null && g != null && g.row.id != null && g.row.id != z.id }
            val fits = free.any { z -> val g = rememberedAt(z.topY); z.id != null && g != null && g.row.id == z.id }
            if (different || (!fits && free.any { it.id != null })) forgetRemembered()
        }
        val notice = picture.notice
        if (notice == null) {
            // Clean screenshot: remember exactly these rows.
            remembered.clear()
            free.filter { it.id != null }.forEach { remembered += Remembered(it, it.timeLeftSec?.let { s -> current.plusSeconds(s.toLong()) }, current) }
            return picture.rows
        }
        // Refresh free, readable rows.
        for (z in free) {
            if (z.id == null) continue
            remembered.removeIf { kotlin.math.abs(it.row.topY - z.topY) <= SAME_SPOT_PX }
            remembered += Remembered(z, z.timeLeftSec?.let { current.plusSeconds(it.toLong()) }, current)
        }
        val result = ArrayList<Row>()
        for (z in picture.rows) {
            if (!z.covered) {
                result += z
                continue
            }
            result += rememberedAt(z.topY)?.takeIf { freshRemembered(it, current) }?.let { fromRemembered(it, z, current) } ?: z
        }
        // Rows whose card the band swallowed completely (no card recognized).
        for (g in remembered) {
            if (!freshRemembered(g, current)) continue
            if (notice.covered(g.row.topY) && result.none { kotlin.math.abs(it.topY - g.row.topY) <= SAME_SPOT_PX }) {
                result += fromRemembered(g, null, current)
            }
        }
        return result.sortedBy { it.topY }
    }

    /**
     * Nov 9: does the message cover something the bot cannot evaluate? That is the case for a covered row
     * without remembered values, for a card the band swallowed completely (rows above and below, but none
     * touches the band), and for every covered row if tapping through did not work in this run.
     */
    internal fun unknownUnderMessage(picture: Screen, rows: List<Row>): Boolean {
        val m = picture.notice ?: return false
        if (rows.any { it.covered && (it.id == null || viaMessageFails) }) return true
        if (m.yBottom <= m.yTop) return false
        val above = rows.any { it.topY + Message.CARD_BOTTOM <= m.yTop }
        val below = rows.any { it.topY + Message.CARD_TOP >= m.yBottom }
        val touched = rows.any { m.overlap(it.topY) > 0 }
        return above && below && !touched
    }

    /**
     * Remembered row for now: remaining time counted down from the remembered end; if I have bid on it since then,
     * it is "mine" (clock) – the remembered icon (e.g. hammer) is outdated then.
     */
    private fun fromRemembered(g: Remembered, live: Row?, current: Instant): Row {
        val rest = g.endAt?.let { ((it.toEpochMilli() - current.toEpochMilli()) / 1000).toInt() }
        val id = g.row.id
        val bidSince = id != null && bids.bidAmount(id)?.placedAt?.isAfter(g.at) == true
        return g.row.copy(
            timeLeftSec = rest?.coerceAtLeast(0),
            hasTimeLeft = g.row.hasTimeLeft && (rest == null || rest > 0),
            sign = if (bidSince) Sign.CLOCK else g.row.sign,
            performTap = live?.performTap ?: g.row.performTap,
            covered = true,
        )
    }

    /**
     * Nov 9 (field test 1.9): the "Bidding successful …" message confirms the last bid – but only if
     * it appeared AFTER the bid (a message left over from the previous bid does not count).
     */
    private fun successMessage(notice: Message, current: Instant) {
        if (!notice.likeSuccess) return
        val pr = pendingCheck ?: return
        val since = messageSince ?: return
        if (since.isBefore(pr.since)) return
        logger("Bid arrived: \"Bidding successful\" message (${pr.id})")
        pendingCheck = null
    }

    /** An SG balance was read. */
    private fun sgRead(sg: Int, current: Instant) {
        // Nov 11 (review: a single misread SG balance counted right away): the first balance and every HIGHER
        // balance only counts once it was read the same twice in a row. A lower one counts right away (careful:
        // this way the bot rather bids too little than too much). So it always checks with the smaller of the last values.
        val twice = sgRaw == sg
        sgRaw = sg
        if (twice) sgTwice = sg
        val old = lastSg
        // Nov 12: shortly after our own bid the display often still shows the old, HIGHER balance (the deduction
        // only comes ~2 s later) – then the balance we subtracted ourselves applies. Lower balances count right away as always.
        val bidFresh = lastBidAt?.let { Duration.between(it, current).toMillis() < SG_DISPLAY_AFTER_BID_MS } == true
        val newOne = when {
            old == null -> if (twice) sg else null
            bidFresh && sg > old -> old
            sg <= old -> sg
            twice -> sg
            else -> old
        }
        if (newOne != lastSg) sgSameSince = current
        lastSg = newOne
    }

    /**
     * Nov 11 (long run): the SG balance for the check – only if it has been read the same for 1.5 s and no bid of our
     * own has been in transit for 2.5 s (otherwise the display may still show the old balance; in the report from Nov 11
     * the new balance showed after ~2 s at the latest).
     */
    private fun stableSg(current: Instant): Int? = if (sgSync) sgStable(current) else null

    /**
     * The SG balance, if it has been read the same for 1.5 s and no bid of our own has been in transit for 2.5 s (see
     * [stableSg]). Nov 23: also for raising the start of the budget ([startRaise]).
     */
    private fun sgStable(current: Instant): Int? {
        val since = sgSameSince ?: return null
        if (Duration.between(since, current).toMillis() < 1500) return null
        if (lastBidAt?.let { Duration.between(it, current).toMillis() < 2500 } == true) return null
        return lastSg
    }

    private fun checkStop(current: Instant): Outcome? {
        bids.evaluate(current, sgNow = stableSg(current), startSg = startSg, reconcileWait = sgSync && startSg != null)
            .forEach(logger)
        return stop.inspect(bids.boughtCopies, current, end)?.let { finish(it) }
    }

    private fun finish(reason: StopReason): Outcome {
        if (stopped == null) logger("Stop: ${reason.text} (${bids.boughtCopies} copies bought, estimated)")
        stopped = reason
        return Outcome.Done(reason)
    }
}
