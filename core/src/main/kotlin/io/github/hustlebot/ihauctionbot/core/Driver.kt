package io.github.hustlebot.ihauctionbot.core

import java.time.Instant

/**
 * Nov 23: another driver inside the bidding bot's safety frame (the maintainer's private build uses it for modes that only
 * look, e.g. "observe the market"). [AuctionBot] then asks the driver what to do instead of running its own bidding flow;
 * everything around it stays exactly the same: stop conditions, loading screen, stale screenshots, unknown screens, the
 * rate-limit pause, the tap lock ([TapLock]), the minimum gap between reloads and the lock after an X.
 *
 * The public app never sets a driver – without one the bidding bot works exactly as before.
 */
interface Driver {
    /** Short name for the log, e.g. "observe". */
    val name: String

    /**
     * What to do on this recognized screen (instead of the bidding flow). [steady]: the screenshot before showed the same
     * place, for a little while already.
     */
    fun act(picture: Screen, current: Instant, steady: Boolean): Outcome

    /**
     * A screen the recognizer does not know ([Place.UNKNOWN]). The driver may know it itself (e.g. a window of another
     * auction house page); its action then goes through all the checks like any other. null = as always: tap nothing,
     * look again, stop after a while.
     */
    fun unknown(picture: Screen, current: Instant, steady: Boolean): Outcome? = null

    /**
     * The last check of EVERY action of the run before it goes out – also of the bot's own paths (e.g. Confirm after
     * "Lost connection"). null = allowed; otherwise the reason: then the bot taps nothing and stops
     * ([StopReason.DRIVER_LOCK]).
     */
    fun lock(botAction: Action, picture: Screen): String?

    /** The game was probably restarted or reconnected (long loading screen): start the own flow again. */
    fun restart() {}

    /**
     * How often the bot may reconnect after "Lost connection" in this run (wait, tap Confirm, wait for the game – see
     * AuctionBot). 0 = stop at once. The driver's [lock] still sees that Confirm tap.
     */
    val maxReconnects: Int get() = 0
}
