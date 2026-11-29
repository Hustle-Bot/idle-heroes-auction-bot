package io.github.hustlebot.ihauctionbot.core

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Why the bot stopped. [locks] = turn the screen off afterwards.
 * Nov 11: the phone is locked on EVERY stop, except a manual stop (then the user is right there anyway).
 */
enum class StopReason(val text: String, val locks: Boolean) {
    GOAL_REACHED("Goal reached – bought enough copies", true),
    TIME_REACHED("End time reached", true),
    BY_HAND("Stopped by hand", false),

    // Nov 11 (pocket mode): stopped from outside – here the app itself decides whether to lock the phone.

    /** The screen went off (power button). */
    SCREEN_OFF("Screen went off (power button) – bot stopped", false),

    /** Someone touched the screen (shield in pocket mode). */
    TOUCHED("Screen touched – bot stopped", false),

    /** Emergency stop: both volume buttons pressed at the same time. */
    EMERGENCY_STOP("Emergency stop (both volume buttons) – bot stopped", false),

    /** The game is no longer in front (another app or the home screen is showing). */
    GAME_NOT_IN_FRONT("The game is no longer in front – bot stopped", false),

    NOTHING_RECOGNIZED("Did not recognize the auction house for too long", true),
    NO_RULE("No matching search rule (only C- to SSS can be filtered)", true),
    FILTER_NOT_WORKING("Could not set the filter", true),

    /** Nov 9: the secondary password window came back after "Verify" – do not try again. */
    /** Nov 9: "spend at most X SG" reached, no bids are running any more. */
    BUDGET_REACHED("SG budget spent", true),

    SECONDARY_PASSWORD_WRONG("Wrong secondary password? The game did not accept it", true),
    SECONDARY_PASSWORD_INPUT("Could not enter the secondary password", true),

    /**
     * Nov 9: "Lost connection with game server." → stop, screen off. Nov 22: only after the reconnects allowed per run are
     * used up (or with 0 allowed), or when Confirm / the auction house does not come back (see AuctionBot `connectionLost`).
     */
    CONNECTION_LOST("Lost connection to the game – bot stopped", true),

    /**
     * Nov 22 (buyout): after tapping "Buyout Price" a confirmation window appeared that the bot does not know yet. It taps
     * nothing and stops; the report keeps the screenshot so the window can be learned.
     */
    BUYOUT_UNKNOWN("Buyout: unknown confirmation window – save a report so this window can be learned", true),

    /** Nov 9 (field test 1.8): the confirm window did not close with the red X (the bot never taps Cancel). */
    WINDOW_STUCK("A window did not close – bot stopped so it does not tap anything wrong", true),

    /**
     * Nov 11: after the red X in My Biddings a window appeared that the bot does not know – it taps nothing more
     * and stops (a report with the screenshot is created automatically).
     */
    UNKNOWN_AFTER_X("Unknown window after X in My Biddings – please save a report and check the GUIDE", true),

    /**
     * Nov 11 (pocket mode): the bot's taps got stuck on the shield several times (they did not reach the game) –
     * better to stop than to keep running blind.
     */
    POCKET_MODE_TIPS("Pocket mode: the bot's taps did not get through – bot stopped, please save a report and check the GUIDE", true),

    /**
     * Nov 11 (long run): too little SG for any bid, and none of our own bids is in front any more (nothing can bring
     * SG back) – instead of waiting for hours, the bot stops after 10 minutes (screen off).
     */
    SG_ALL("Not enough SG left for any bid – bot stopped", true),

    // Nov 11 (review: "never wait silently forever"): if the bot waits too long for something, it stops with a reason.
    // The phone is locked and a report is created automatically.

    /** The game asks for the secondary password, but none is saved in the app (waited 5 minutes). */
    SECONDARY_PASSWORD_MISSING("Secondary password missing – please enter it in the settings", true),

    /** A message stayed on top of the list or in the window for minutes (nothing tapped). */
    MESSAGE_STALLED("A message did not go away for minutes – bot stopped", true),

    /** The SG balance at the top right was unreadable for minutes – the bot does not bid without it. */
    SG_UNREADABLE("SG balance unreadable for minutes – bot stopped", true),

    /** The remaining times in the list were unreadable for minutes – the bot does not bid without a remaining time. */
    TIME_LEFT_UNREADABLE("Remaining times unreadable for minutes – bot stopped", true),

    /**
     * Nov 22 (rate limit): the game said "Operated too frequently" 5 times in a row (no bid in between), although the bot
     * paused 5, 10, 20 and 40 s – it stops instead of pressing on.
     */
    TOO_OFTEN("The game said \"Operated too frequently\" 5 times in a row – bot stopped", true),

    /**
     * Nov 22 (review): after a bid, our own row (clock) showed a price above the rule's highest bid (max price + 1) on two
     * screenshots – something went wrong (e.g. a misread number). Stop and keep the screenshots for the report.
     */
    BID_TOO_HIGH("A bid shows a price above the rule's maximum – bot stopped, please save a report", true),

    /** Overnight check (app): the battery is almost empty and the phone is not charging – stop and lock the screen. */
    BATTERY_LOW("Battery below 15 % and not charging – bot stopped", true),

    /**
     * Nov 23 ([Driver]): the driver's own lock refused an action (e.g. a read-only mode and a Bid, Buyout or Confirm
     * button) – the bot taps nothing more and stops.
     */
    DRIVER_LOCK("An action was refused by the mode's own lock – bot stopped, tapping nothing", true),

    /** Nov 23 ([Driver]): the driver finished its work (e.g. explored every page). */
    DRIVER_DONE("The mode finished its work – bot stopped", true),
}

/**
 * Nov 7: the bot stops when the number of copies OR the end time is reached –
 * whichever comes first.
 *
 * @param goalCopies How many copies to buy (null = no limit).
 * @param endAt     Time of day to stop (null = none). If it is before the start time, the next day is meant.
 * @param sgBudget   Nov 9: spend at most this many SG, counted from the SG balance at start
 *                   (null = no limit). Running bids count too; after being outbid the SG come back.
 *                   The bot checks this before every bid (copies, time, budget – whichever comes first).
 * @param zone       Time zone for [endAt] and the times in the log: the device's time zone (tests pass a fixed one).
 */
class StopCondition(
    val goalCopies: Int? = null,
    val endAt: LocalTime? = null,
    val sgBudget: Int? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    /** The exact time to stop, counted from the start. */
    fun endTime(start: Instant): Instant? {
        val end = endAt ?: return null
        val s = start.atZone(zone)
        var e = s.with(end)
        if (!e.isAfter(s)) e = e.plusDays(1)
        return e.toInstant()
    }

    /** Returns the reason to stop, or null if the bot goes on. */
    fun inspect(bought: Int, current: Instant, end: Instant?): StopReason? {
        if (goalCopies != null && goalCopies > 0 && bought >= goalCopies) return StopReason.GOAL_REACHED
        if (end != null && !current.isBefore(end)) return StopReason.TIME_REACHED
        return null
    }
}
