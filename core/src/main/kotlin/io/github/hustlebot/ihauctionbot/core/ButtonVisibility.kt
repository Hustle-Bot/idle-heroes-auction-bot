package io.github.hustlebot.ihauctionbot.core

/**
 * When the floating IH button is visible.
 *
 * Nov 9: the IH button floated over EVERY app and could only be removed
 * by turning the accessibility service off. Now:
 *  - It only shows while Idle Heroes is in front. The bot learns by itself which app that is: on the first run
 *    in which it recognizes the auction house, it remembers the app that is in front at that moment ([learn]).
 *    Until that is learned, the button is visible everywhere (as before).
 *  - It is also visible over our own app (settings) – so the user can see that it is back.
 *  - "Hide IH" hides it until Idle Heroes comes to the front again or the app is opened.
 *  - While the bot is running (also when paused) or a hook of the app holds the button, it is ALWAYS visible – the
 *    user must be able to stop at any time.
 *  - Setting "Show IH button only in Idle Heroes" (on by default). Off = everywhere, as before.
 *  - Review before publishing (Nov 22): with an allow-list of game apps ([allowedGames], from the accessibility
 *    config) only those apps count as Idle Heroes – learning is then just a check against the list, and the button
 *    shows over the allowed games even before anything was learned.
 *
 * A pure decision without Android – the app reports what is in front and asks [visible].
 */
class ButtonVisibility(
    /** Package name of our own app (e.g. io.github.hustlebot.ihauctionbot) – never learned as the game. */
    private val ownPackage: String,
    /** Game learned earlier (from storage). */
    gamePackage: String? = null,
    /** Setting "Show IH button only in Idle Heroes". */
    var onlyInGame: Boolean = true,
    /** Allowed game apps (allow-list). Empty = any app may be learned (as before). */
    val allowedGames: Set<String> = emptySet(),
) {

    /** The learned Idle Heroes app (null = not learned yet). */
    var gamePackage: String? = gamePackage?.takeIf { valid(it) }
        private set

    /** What was in front last (null = not known yet). */
    var foreground: String? = null
        private set

    /** Did the user tap "Hide IH" (and Idle Heroes has not come to the front since)? */
    var hidden: Boolean = false
        private set

    /**
     * An app came to the front. System UI (notifications, Android prompts) and empty values do not
     * count – then everything stays as it is. If Idle Heroes comes to the front (again), "hidden" is over.
     * Returns true if this changed something.
     */
    fun foregroundSeen(pkg: String?): Boolean {
        val p = pkg?.trim()
        if (p.isNullOrEmpty() || p in SYSTEM_PACKAGES) return false
        val before = foreground
        if (p == before) return false
        foreground = p
        if (isGame(p)) hidden = false
        return true
    }

    /** "Hide IH" tapped. Returns false if that is not possible right now (bot running, or a hook holds the button). */
    fun hide(active: Boolean): Boolean {
        if (active) return false
        hidden = true
        return true
    }

    /** The app was opened (settings): show the button again. */
    fun appOpened() {
        hidden = false
    }

    /**
     * The bot recognized the auction house in the screenshot, and [pkg] is in front → that is Idle Heroes.
     * Our own app, system UI and empty values are never learned. Returns true if newly learned (to save it).
     */
    fun learn(pkg: String?): Boolean {
        val p = pkg?.trim()
        if (p.isNullOrEmpty() || !valid(p)) return false
        foregroundSeen(p)
        if (p == gamePackage) return false
        gamePackage = p
        hidden = false
        return true
    }

    /** Forget the learned game (settings): until the next run, the button is visible everywhere again. */
    fun forget() {
        gamePackage = null
    }

    /**
     * Should the button be visible now?
     * [active]: the bot is running or paused, or a hook holds the button → always yes.
     */
    fun visible(active: Boolean): Boolean {
        if (active) return true
        if (hidden) return false
        if (!onlyInGame) return true
        val front = foreground ?: return true // not known yet what is in front: better show it
        if (isGame(front) || front == ownPackage) return true
        // Not learned yet and no allow-list: everywhere, as before.
        return gamePackage == null && allowedGames.isEmpty()
    }

    /** Is [p] Idle Heroes – the learned app or one of the allowed game apps? */
    fun isGame(p: String?): Boolean = p != null && (p == gamePackage || p in allowedGames)

    private fun valid(p: String): Boolean =
        p.isNotBlank() && p != ownPackage && p !in SYSTEM_PACKAGES && (allowedGames.isEmpty() || p in allowedGames)

    companion object {
        /** Android system UI: notifications, quick settings, system dialogs etc. */
        val SYSTEM_PACKAGES = setOf("com.android.systemui", "android")

        /**
         * Which app is in front? From the windows Android reports to the accessibility service: only app windows count
         * (not the keyboard, system bar or the IH button itself); of those the active one, otherwise the focused one,
         * otherwise the topmost one. null = none with a known package.
         */
        fun foregroundFrom(window: List<Window>): String? {
            val apps = window.filter { it.isApp && !it.pkg.isNullOrBlank() }
            return (apps.firstOrNull { it.active } ?: apps.firstOrNull { it.focus } ?: apps.maxByOrNull { it.overlayLayer })?.pkg
        }
    }

    /** A window as Android reports it to the accessibility service (only what is needed here). */
    data class Window(
        val pkg: String?,
        /** A normal app window (not keyboard, system bar, accessibility button). */
        val isApp: Boolean,
        val active: Boolean = false,
        val focus: Boolean = false,
        val overlayLayer: Int = 0,
    )
}
