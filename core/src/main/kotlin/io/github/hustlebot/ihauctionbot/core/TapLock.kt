package io.github.hustlebot.ihauctionbot.core

import io.github.hustlebot.ihauctionbot.core.image.Image

/**
 * Nov 11 (field test 1.12/1.13): the bot tapped the green "+" next to the Starry Gems at the top – that opens
 * a PURCHASE window and must never happen. Cause: right after "Confirm" one screenshot still showed the Bid window
 * (it was just closing by itself); the bot wanted to close it with the red X at the top right – when the tap arrived,
 * the window was already gone and the "+" button was underneath.
 *
 * That is why this lock checks EVERY action before the app carries it out:
 *  - Nothing is ever tapped or swiped in the top bar (back arrow, currencies with "+", lock, "?", Retirement).
 *  - The only exception: the red X of a window (Bid, confirm, secondary password, filter) that recognition found in
 *    EXACTLY this screenshot – and only if the same window was already visible on the screenshot before
 *    ("steady"). A window that is just opening or closing is never tapped at the top.
 */
object TapLock {

    /** The game's top bar reaches down to here (reference 2712 × 1220, from the top). */
    const val TOP_LOCK_Y = 150

    /**
     * Nov 12 (emulator run 16: after a swipe from y 1150 the home screen appeared): with gesture navigation a
     * swipe that starts in the bottom edge (about 48 dp, ~130 pixels on the phone) means "go home". No swipe starts or
     * ends lower than this many pixels above the bottom edge (reference 1220) – and none higher than [SWIPE_TOP_MIN_Y].
     */
    const val SWIPE_EDGE_BOTTOM = 200
    const val SWIPE_TOP_MIN_Y = 200

    /** Window with a red X that may be tapped at the top (when steady). */
    val WINDOW_WITH_X: Set<Place> = setOf(Place.BID, Place.CONFIRM, Place.SECONDARY_PASSWORD, Place.FILTER)

    /**
     * null = allowed, otherwise the reason for the lock.
     * [placeSteady]: the screenshot before showed the same place (and has done so for a little while).
     */
    fun inspect(botAction: Action, picture: Screen, placeSteady: Boolean): String? = when (botAction) {
        is Action.Tap -> point(botAction.point, picture, placeSteady, isCross = picture.button(GameButton.CLOSE) == botAction.point)
        is Action.Swipe -> swipeEdge(botAction.from, picture) ?: swipeEdge(botAction.toPoint, picture)
            ?: point(botAction.from, picture, false, false) ?: point(botAction.toPoint, picture, false, false)
        is Action.EnterText -> point(botAction.fieldRect, picture, false, false)
        is Action.EnterPassword -> point(botAction.fieldRect, picture, false, false)
        is Action.Series -> botAction.steps.firstNotNullOfOrNull { inspect(it, picture, placeSteady) }
    }

    /** Nov 12: never swipe in the bottom gesture edge or in the top area (point in screenshot pixels). */
    private fun swipeEdge(p: Spot, picture: Screen): String? {
        val y = p.y * Image.REF_HEIGHT / picture.imageHeight
        if (y > Image.REF_HEIGHT - SWIPE_EDGE_BOTTOM) return "swipe too low (gesture edge: would leave the game)"
        // Nov 12 (review before 1.33): converting between reference and screenshot and back rounds down – on phones
        // whose screenshot is not 1220 high, reference 200 would otherwise become 199, and every long swipe would be locked.
        if (y < SWIPE_TOP_MIN_Y - ROUNDING_PX) return "swipe too high"
        return null
    }

    /** Leeway for rounding down when converting (pixels, reference). */
    private const val ROUNDING_PX = 2

    /** Is the point in the top bar? (Point in screenshot pixels.) */
    fun inTopBar(p: Spot, picture: Screen): Boolean = p.y * Image.REF_HEIGHT / picture.imageHeight < TOP_LOCK_Y

    private fun point(p: Spot, picture: Screen, placeSteady: Boolean, isCross: Boolean): String? {
        if (p.x < 0 || p.y < 0 || p.x >= picture.imageWidth || p.y >= picture.imageHeight) return "outside the screen"
        if (!inTopBar(p, picture)) return null
        if (isCross && picture.place in WINDOW_WITH_X) {
            return if (placeSteady) null else "top: red X, but the window is not steady yet (maybe it is just closing)"
        }
        return "top bar with the purchase buttons"
    }
}
