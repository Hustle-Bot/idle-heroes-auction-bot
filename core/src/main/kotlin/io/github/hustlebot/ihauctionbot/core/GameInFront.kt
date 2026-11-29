package io.github.hustlebot.ihauctionbot.core

import io.github.hustlebot.ihauctionbot.core.image.Rectangle

/**
 * Review before publishing (Nov 22): which app is in front, and may a screenshot taken right now be kept?
 *
 * The accessibility service only gets events from the allowed game apps (allow-list `packageNames` in
 * res/xml/accessibility_service.xml). Whether Idle Heroes is still in front is therefore checked by looking at the window list
 * Android gives the service (every second during a run, and right after every screenshot). This object only decides,
 * without Android – the app reports the windows.
 *
 * A screenshot is only kept (report, flight recorder, saved screenshots) if the game is in front and ALONE on the
 * screen: no other app, no notification shade or heads-up notification, no keyboard. The bot still looks at every
 * screenshot it takes (that is how it plays), but it never keeps one of another app.
 *
 * Privacy review, round 2 (Nov 23): the app no longer asks any window which app it belongs to. Which app windows are
 * the game's (or this app's) is decided by [WindowAssignment] from the window list and the game's own events; every
 * other app window counts as another app ([FOREIGN_APP]).
 *
 * Review round 3 (Nov 23): small overlays of other apps (chat heads, bubbles, caller-ID strips) count as system windows
 * and may lie over the game. A screenshot that is kept is blacked out outside the game and under every other window
 * ([blackOut]); a gesture whose point lies under another window is not sent ([pointFree]). The window list is looked
 * at right before every gesture as well.
 */
object GameInFront {

    /** Idle Heroes from Google Play – the app id seen in the owner's reports (fallback if Android gives no allow-list). */
    const val IDLE_HEROES = "com.droidhang.ad"

    /**
     * Review round 2 (Nov 23): [Window.pkg] of an app window that is neither the game nor this app – another app,
     * whose name is never asked for. (No real app id can look like this: it has spaces and brackets.)
     */
    const val FOREIGN_APP = "(another app)"

    /** Kind of window (from AccessibilityWindowInfo.type). */
    enum class Kind {
        /** A normal app window – also floating windows, chat bubbles and toasts of apps. */
        APP,

        /** System UI: status bar, navigation bar, notification shade, heads-up notifications, system dialogs. */
        SYSTEM,

        /** The keyboard (it can show clipboard suggestions). */
        KEYBOARD,

        /** Accessibility overlays: the IH button, the shield (hidden or transparent for the bot's screenshots). */
        OVERLAY,

        /** Anything else (split-screen divider, magnification). */
        OTHER,
    }

    /**
     * A window as Android reports it. [pkg] only for app windows (null = unknown), [overlayLayer] = z-order (higher = on
     * top), [widthPx]/[heightPx] = size on the screen in pixels (0 = unknown), [id] = Android's window id (-1 = unknown).
     * Review round 3 (Nov 23): [leftEdge]/[topY] = position of its top left corner on the screen in pixels (with
     * [widthPx]/[heightPx] the window's bounds, as AccessibilityWindowInfo.getBoundsInScreen gives them).
     */
    data class Window(
        val kind: Kind,
        val pkg: String? = null,
        val active: Boolean = false,
        val focus: Boolean = false,
        val overlayLayer: Int = 0,
        val widthPx: Int = 0,
        val heightPx: Int = 0,
        val id: Int = -1,
        val leftEdge: Int = 0,
        val topY: Int = 0,
    ) {
        /** The window's bounds on the screen (null = size not known). */
        val area: Rectangle?
            get() = if (widthPx > 0 && heightPx > 0) Rectangle(leftEdge, topY, leftEdge + widthPx, topY + heightPx) else null

        /** Does the point ([x], [y]) lie inside the window's bounds? Unknown size = no. */
        fun contains(x: Int, y: Int): Boolean =
            widthPx > 0 && heightPx > 0 && x >= leftEdge && x < leftEdge + widthPx && y >= topY && y < topY + heightPx
    }

    /** What is in front. */
    enum class Situation {
        /** An allowed game app. */
        GAME,

        /** This app (settings). */
        OWN_APP,

        /**
         * An app window of the system UI ("android", "com.android.systemui") – e.g. a system prompt. Since round 2 of the
         * review the app does not ask windows for their app any more, so such a window counts as another app ([FOREIGN]).
         */
        SYSTEM,

        /** Another app. */
        FOREIGN,

        /**
         * Not known (no app window, or the app window in front is not known yet). Decide nothing on this – no
         * screenshot is kept and no gesture goes out (fail closed).
         */
        UNCLEAR,
    }

    /** The app window in front: the active one, otherwise the focused one, otherwise the topmost (null = none). */
    fun frontApp(window: List<Window>): Window? {
        val apps = window.filter { it.kind == Kind.APP }
        return apps.firstOrNull { it.active } ?: apps.firstOrNull { it.focus } ?: apps.maxByOrNull { it.overlayLayer }
    }

    /** Which app is in front? [games] = allowed game apps, [ownPackage] = this app. */
    fun situation(window: List<Window>, games: Set<String>, ownPackage: String): Situation {
        val p = frontApp(window)?.pkg?.trim()
        return when {
            p.isNullOrEmpty() -> Situation.UNCLEAR
            p in games -> Situation.GAME
            p == ownPackage -> Situation.OWN_APP
            p in ButtonVisibility.SYSTEM_PACKAGES -> Situation.SYSTEM
            else -> Situation.FOREIGN
        }
    }

    /**
     * May a screenshot taken right now be kept? Only if the app in front is an allowed game and nothing else is on the
     * screen:
     *  - no other app window (split screen, picture-in-picture, floating windows and bubbles, toasts, this app),
     *  - no keyboard,
     *  - no system window bigger than a thin bar: the notification shade, quick settings, a heads-up notification or a
     *    system dialog cover the game; the status and navigation bar ([minCoveringPx] or thinner) do not.
     * Accessibility overlays (IH button, shield) do not count. No windows at all (Android said nothing) → no.
     */
    fun imageFree(window: List<Window>, games: Set<String>, minCoveringPx: Int): Boolean {
        val game = frontApp(window)?.pkg?.trim()
        if (game.isNullOrEmpty() || game !in games) return false
        return window.none { w ->
            when (w.kind) {
                Kind.APP -> w.pkg?.trim() != game
                Kind.KEYBOARD -> true
                Kind.SYSTEM -> covers(w, minCoveringPx)
                Kind.OVERLAY, Kind.OTHER -> false
            }
        }
    }

    /** Is a system window more than a thin bar (both sides longer than [minCoveringPx])? Unknown size = nothing visible. */
    fun covers(w: Window, minCoveringPx: Int): Boolean =
        w.widthPx > 0 && w.heightPx > 0 && minOf(w.widthPx, w.heightPx) > minCoveringPx

    /** The app windows of the game in front (the app of [frontApp], if it is an allowed game) – empty otherwise. */
    private fun gameWindow(window: List<Window>, games: Set<String>): List<Window> {
        val game = frontApp(window)?.pkg?.trim()
        if (game.isNullOrEmpty() || game !in games) return emptyList()
        return window.filter { it.kind == Kind.APP && it.pkg?.trim() == game }
    }

    /**
     * Review round 3 (Nov 23): what has to be blacked out in a screenshot before it is SAVED (report, flight recorder,
     * saved screenshots). [imageWidth] x [imageHeight] = the screenshot, in the same pixels as the window list.
     *
     * [imageFree] already refuses a screenshot with another app, the keyboard or a big system window. Small system
     * windows pass it, though: other apps' overlays like chat heads, bubbles or a caller-ID strip, and the status and
     * navigation bars (their icons can show which apps sent notifications). So:
     *  - everything outside the game's windows (their common bounds) is black,
     *  - every other window that overlaps the game is black where it overlaps (system windows, unknown app windows,
     *    the keyboard, anything else).
     * Accessibility overlays (this app's IH button and shield, hidden or transparent for the bot's screenshots) are left
     * as they are – the app cannot tell them from another accessibility service's overlay without reading them.
     *
     * Result: the rectangles to black out (empty = nothing), or null = it cannot be said – the game is not in front,
     * its windows have no size, or they do not fit into the screenshot (e.g. the screenshot came in another
     * orientation than the window list). Then the screenshot is not saved at all (fail closed).
     */
    fun blackOut(window: List<Window>, games: Set<String>, imageWidth: Int, imageHeight: Int): List<Rectangle>? {
        if (imageWidth <= 0 || imageHeight <= 0) return null
        val gameWindow = gameWindow(window, games)
        val areas = gameWindow.mapNotNull { it.area }
        if (areas.isEmpty()) return null
        val leftEdge = areas.minOf { it.x0 }
        val topY = areas.minOf { it.y0 }
        val rightEdge = areas.maxOf { it.x1 }
        val bottom = areas.maxOf { it.y1 }
        // The game's windows must lie inside the screenshot – otherwise the two do not belong together.
        if (leftEdge < 0 || topY < 0 || rightEdge > imageWidth || bottom > imageHeight) return null
        val game = Rectangle(leftEdge, topY, rightEdge, bottom)
        val black = ArrayList<Rectangle>()
        // Outside the game: up to four strips around it.
        if (game.y0 > 0) black += Rectangle(0, 0, imageWidth, game.y0)
        if (game.y1 < imageHeight) black += Rectangle(0, game.y1, imageWidth, imageHeight)
        if (game.x0 > 0) black += Rectangle(0, game.y0, game.x0, game.y1)
        if (game.x1 < imageWidth) black += Rectangle(game.x1, game.y0, imageWidth, game.y1)
        // Every other window over the game.
        for (w in window) {
            if (w.kind == Kind.OVERLAY || gameWindow.any { it === w }) continue
            val f = w.area ?: continue
            val x0 = maxOf(f.x0, game.x0)
            val y0 = maxOf(f.y0, game.y0)
            val x1 = minOf(f.x1, game.x1)
            val y1 = minOf(f.y1, game.y1)
            if (x0 < x1 && y0 < y1) black += Rectangle(x0, y0, x1, y1)
        }
        return black
    }

    /**
     * Review round 3 (Nov 23): may a gesture start at ([x], [y]) (screen pixels)? Android gives the touch to the topmost
     * window at that point – it must be a window of the game in front. Not if any other window lies on top of the game
     * there: a small system window (another app's chat head, bubble or caller-ID strip, a heads-up notification, a status
     * or navigation bar), an app window that is not the game's (or not known yet), the keyboard, anything else.
     * Accessibility overlays (this app's IH button and shield) do not count – the app lets the gesture through them
     * itself. No window of the game at that point (or the game not in front) → no (fail closed).
     */
    fun pointFree(window: List<Window>, games: Set<String>, x: Int, y: Int): Boolean {
        val gameWindow = gameWindow(window, games)
        val gameTop = gameWindow.filter { it.contains(x, y) }.maxOfOrNull { it.overlayLayer } ?: return false
        return window.none { w ->
            w.kind != Kind.OVERLAY && gameWindow.none { it === w } && w.contains(x, y) && w.overlayLayer >= gameTop
        }
    }

    /**
     * Stop when leaving the game: another app is in front since [foreignSinceMs], the game was last seen in front at
     * [gameLastMs]. The bot stops [deadline] after the game was last seen – but never earlier than [atLeast] after the
     * other app was first noticed (a brief switch does not stop it). Result: when to stop (same clock as the inputs).
     */
    fun stopAt(foreignSinceMs: Long, gameLastMs: Long, deadline: Long, atLeast: Long): Long =
        maxOf(gameLastMs + deadline, foreignSinceMs + atLeast)
}

/**
 * Privacy review, round 2 (Nov 23): which app an app window belongs to – WITHOUT asking any window what it is or shows.
 * Before, the app read the package of every app window from its root node, so it touched other apps' windows too.
 *
 *  - The game's windows are learned from the game's OWN accessibility events ([learn]): Android sends the service
 *    events of the allowed game apps only (packageNames in res/xml/accessibility_service.xml), and every window of the game
 *    sends one when it is shown, shown again or gets the focus back. Android never gives a window id twice while the
 *    phone runs, so an id learned once stays right.
 *  - This app: while its own screen is open (the app says so), the app window in front is this app – remembered, so
 *    that the moment of leaving the screen does not look like "another app".
 *  - Every other app window is another app ([GameInFront.FOREIGN_APP]); nothing about it is read. Only a window that
 *    appeared just now ([NEW_MS]) stays "not known" (null) for a moment – the game's event for it may still be on its way.
 *
 * Review round 3 (Nov 23): what was learned lives only in memory. The window ids are no longer saved (window.xml) to be
 * taken back after a crash: whether the phone had restarted in between could only be guessed. After a restart of the
 * app the game counts as another app until it sends an event again (fail closed).
 *
 * Only the window list's own data is used (kind, id, layer, size, position, active/focused). Thread-safe.
 */
class WindowAssignment(private val maxWindows: Int = 64) {

    companion object {
        /** An app window seen for less than this (ms) is not judged yet – the game's event for it may still come. */
        const val NEW_MS = 300L
    }

    /** Window id → game app (oldest first). */
    private val game = LinkedHashMap<Int, String>()

    /** Window ids of this app (seen in front while its own screen was open). */
    private val ownApp = LinkedHashSet<Int>()

    /** App windows not known yet → when they were first seen. */
    private val firstSeen = HashMap<Int, Long>()

    /**
     * An accessibility event of [pkg] came from window [id]: if [pkg] is an allowed game app ([games]), the window
     * is the game's. Returns true if it was not known before.
     */
    @Synchronized
    fun learn(id: Int, pkg: String?, games: Set<String>): Boolean {
        val p = pkg?.trim()
        if (id < 0 || p.isNullOrEmpty() || p !in games) return false
        if (game[id] == p) return false
        game.remove(id)
        game[id] = p
        while (game.size > maxWindows) game.remove(game.keys.first())
        ownApp.remove(id)
        firstSeen.remove(id)
        return true
    }

    /** Is window [id] one of the game's (learned from its own events)? */
    @Synchronized
    fun isGame(id: Int): Boolean = id >= 0 && id in game

    /** Was any window of the game learned yet? */
    @Synchronized
    fun gameKnown(): Boolean = game.isNotEmpty()

    /** The game's windows known right now (id → app, oldest first). Only in memory, never saved (review round 3). */
    @Synchronized
    fun gameWindow(): Map<Int, String> = LinkedHashMap(game)

    /**
     * The windows with [GameInFront.Window.pkg] filled in for app windows: the game's app, [ownPackage], null (not
     * known yet, see [NEW_MS]) or [GameInFront.FOREIGN_APP]. [ownAppOpen] = this app's screen is open right now,
     * [nowMs] = a steady clock (e.g. SystemClock.uptimeMillis). Other windows (system, keyboard, overlays) unchanged.
     */
    @Synchronized
    fun classify(
        window: List<GameInFront.Window>,
        ownAppOpen: Boolean,
        ownPackage: String,
        nowMs: Long,
    ): List<GameInFront.Window> {
        val front = GameInFront.frontApp(window)
        val seen = HashSet<Int>()
        val result = window.map { w ->
            if (w.kind != GameInFront.Kind.APP) return@map w
            seen += w.id
            val known = game[w.id] ?: if (w.id >= 0 && w.id in ownApp) ownPackage else null
            val pkg = when {
                known != null -> known
                ownAppOpen && w === front && w.id >= 0 -> {
                    ownApp += w.id
                    while (ownApp.size > maxWindows) ownApp.remove(ownApp.first())
                    ownPackage
                }
                nowMs - firstSeen.getOrPut(w.id) { nowMs } < NEW_MS -> null
                else -> GameInFront.FOREIGN_APP
            }
            w.copy(pkg = pkg)
        }
        // Windows that are gone count as new again if they come back (their event comes again then).
        firstSeen.keys.retainAll(seen)
        return result
    }
}
