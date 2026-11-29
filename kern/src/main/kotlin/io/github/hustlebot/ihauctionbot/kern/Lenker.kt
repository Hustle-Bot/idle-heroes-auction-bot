package io.github.hustlebot.ihauctionbot.kern

import java.time.Instant

/**
 * Nov 23: another driver inside the bidding bot's safety frame (the maintainer's private build uses it for modes that only
 * look, e.g. "observe the market"). [AuktionsBot] then asks the driver what to do instead of running its own bidding flow;
 * everything around it stays exactly the same: stop conditions, loading screen, stale screenshots, unknown screens, the
 * rate-limit pause, the tap lock ([TippSperre]), the minimum gap between reloads and the lock after an X.
 *
 * The public app never sets a driver – without one the bidding bot works exactly as before.
 */
interface Lenker {
    /** Short name for the log, e.g. "observe". */
    val name: String

    /**
     * What to do on this recognized screen (instead of the bidding flow). [ruhig]: the screenshot before showed the same
     * place, for a little while already.
     */
    fun handeln(bild: Bildschirm, jetzt: Instant, ruhig: Boolean): Ergebnis

    /**
     * A screen the recognizer does not know ([Ort.UNBEKANNT]). The driver may know it itself (e.g. a window of another
     * auction house page); its action then goes through all the checks like any other. null = as always: tap nothing,
     * look again, stop after a while.
     */
    fun unbekannt(bild: Bildschirm, jetzt: Instant, ruhig: Boolean): Ergebnis? = null

    /**
     * The last check of EVERY action of the run before it goes out – also of the bot's own paths (e.g. Confirm after
     * "Lost connection"). null = allowed; otherwise the reason: then the bot taps nothing and stops
     * ([StoppGrund.LENKER_SPERRE]).
     */
    fun sperre(aktion: Aktion, bild: Bildschirm): String?

    /** The game was probably restarted or reconnected (long loading screen): start the own flow again. */
    fun neuBeginnen() {}

    /**
     * How often the bot may reconnect after "Lost connection" in this run (wait, tap Confirm, wait for the game – see
     * AuktionsBot). 0 = stop at once. The driver's [sperre] still sees that Confirm tap.
     */
    val maxNeuverbindungen: Int get() = 0
}
