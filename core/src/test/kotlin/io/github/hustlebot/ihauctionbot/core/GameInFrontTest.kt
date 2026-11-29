package io.github.hustlebot.ihauctionbot.core

import io.github.hustlebot.ihauctionbot.core.GameInFront.Kind
import io.github.hustlebot.ihauctionbot.core.GameInFront.Window
import io.github.hustlebot.ihauctionbot.core.GameInFront.Situation
import io.github.hustlebot.ihauctionbot.core.image.Rectangle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Review before publishing (Nov 22): which app is in front, and may a screenshot be kept? */
class GameInFrontTest {

    private val own = "io.github.hustlebot.ihauctionbot"
    private val game = GameInFront.IDLE_HEROES
    private val games = setOf(game)
    private val otherPackage = "com.example.chat"

    /** 64 dp at 440 dpi (2.75). */
    private val thin = 176

    // A landscape phone, 2712 x 1220.
    private val gameWindow = Window(Kind.APP, game, active = true, focus = true, overlayLayer = 2, widthPx = 2712, heightPx = 1220)
    private val statusBar = Window(Kind.SYSTEM, overlayLayer = 10, widthPx = 2712, heightPx = 66)
    private val navBar = Window(Kind.SYSTEM, overlayLayer = 11, widthPx = 132, heightPx = 1220)
    private val ihButton = Window(Kind.OVERLAY, overlayLayer = 20, widthPx = 150, heightPx = 150)
    private val shield = Window(Kind.OVERLAY, overlayLayer = 19, widthPx = 226, heightPx = 1220)

    @Test
    fun `game alone with bars, IH button and shield - in front and the screenshot may be kept`() {
        val list = listOf(statusBar, navBar, ihButton, shield, gameWindow)
        assertEquals(Situation.GAME, GameInFront.situation(list, games, own))
        assertTrue(GameInFront.imageFree(list, games, thin))
    }

    @Test
    fun `notification shade or heads-up over the game - quietFor the game in front, but nothing is kept`() {
        val shadow = Window(Kind.SYSTEM, active = true, overlayLayer = 12, widthPx = 2712, heightPx = 1220)
        val list = listOf(shadow, gameWindow.copy(active = false), statusBar)
        assertEquals(Situation.GAME, GameInFront.situation(list, games, own), "the shade is no app – no stop")
        assertFalse(GameInFront.imageFree(list, games, thin))
        val header = Window(Kind.SYSTEM, overlayLayer = 12, widthPx = 1100, heightPx = 300)
        assertFalse(GameInFront.imageFree(listOf(gameWindow, header), games, thin), "heads-up notification")
    }

    @Test
    fun `keyboard, floating bubble, toast or split screen - nothing is kept`() {
        val keyboard = Window(Kind.KEYBOARD, overlayLayer = 15, widthPx = 2712, heightPx = 600)
        assertFalse(GameInFront.imageFree(listOf(gameWindow, keyboard), games, thin))
        val bubble = Window(Kind.APP, otherPackage, overlayLayer = 14, widthPx = 180, heightPx = 180)
        assertEquals(Situation.GAME, GameInFront.situation(listOf(bubble, gameWindow), games, own))
        assertFalse(GameInFront.imageFree(listOf(bubble, gameWindow), games, thin))
        val toast = Window(Kind.APP, own, overlayLayer = 14, widthPx = 600, heightPx = 120)
        assertFalse(GameInFront.imageFree(listOf(gameWindow, toast), games, thin), "also not with our own toast")
        val unknown = Window(Kind.APP, null, overlayLayer = 3, widthPx = 1356, heightPx = 1220)
        assertFalse(GameInFront.imageFree(listOf(gameWindow, unknown), games, thin), "an app that could not be read")
    }

    @Test
    fun `another app, this app or the home screen in front`() {
        val foreign = Window(Kind.APP, otherPackage, active = true, overlayLayer = 3)
        assertEquals(Situation.FOREIGN, GameInFront.situation(listOf(foreign, statusBar), games, own))
        assertFalse(GameInFront.imageFree(listOf(foreign), games, thin))
        val settings = Window(Kind.APP, own, active = true, overlayLayer = 3)
        assertEquals(Situation.OWN_APP, GameInFront.situation(listOf(settings), games, own))
        assertFalse(GameInFront.imageFree(listOf(settings), games, thin), "never our own screen")
        val system = Window(Kind.APP, "android", active = true)
        assertEquals(Situation.SYSTEM, GameInFront.situation(listOf(system), games, own))
    }

    @Test
    fun `on app that is not on the allow-list counts as another app`() {
        val otherIhWindow = Window(Kind.APP, "com.droidhang.other", active = true)
        assertEquals(Situation.FOREIGN, GameInFront.situation(listOf(otherIhWindow), games, own))
        assertFalse(GameInFront.imageFree(listOf(otherIhWindow), games, thin))
        assertFalse(GameInFront.imageFree(listOf(gameWindow), emptySet(), thin), "no allow-list – nothing is kept")
    }

    @Test
    fun `nothing known - unclear, and nothing is kept`() {
        assertEquals(Situation.UNCLEAR, GameInFront.situation(emptyList(), games, own))
        assertFalse(GameInFront.imageFree(emptyList(), games, thin))
        val withoutPackage = Window(Kind.APP, null, active = true)
        assertEquals(Situation.UNCLEAR, GameInFront.situation(listOf(withoutPackage, statusBar), games, own))
        assertEquals(Situation.UNCLEAR, GameInFront.situation(listOf(statusBar, ihButton), games, own), "no app window")
    }

    @Test
    fun `the app in front - active, otherwise focused, otherwise topmost`() {
        val a = Window(Kind.APP, "a", overlayLayer = 1)
        val b = Window(Kind.APP, "b", overlayLayer = 5)
        assertEquals("b", GameInFront.frontApp(listOf(a, b))?.pkg)
        assertEquals("a", GameInFront.frontApp(listOf(a.copy(focus = true), b))?.pkg)
        assertEquals("b", GameInFront.frontApp(listOf(a.copy(focus = true), b.copy(active = true)))?.pkg)
    }

    @Test
    fun `thin bars do not cover, bigger system windows do, unknown size does not`() {
        assertFalse(GameInFront.covers(statusBar, thin))
        assertFalse(GameInFront.covers(navBar, thin))
        assertTrue(GameInFront.covers(Window(Kind.SYSTEM, widthPx = 800, heightPx = 400), thin))
        assertFalse(GameInFront.covers(Window(Kind.SYSTEM), thin))
    }

    @Test
    fun `leaving the game - stop about 2 s after the game what last seen, but at least 1 s after noticing`() {
        // Game last seen at 10_000, the other app noticed at 10_900 (poll every second).
        assertEquals(12_000, GameInFront.stopAt(foreignSinceMs = 10_900, gameLastMs = 10_000, deadline = 2_000, atLeast = 1_000))
        // Noticed late (the check hung): still at least 1 s of tolerance.
        assertEquals(15_000, GameInFront.stopAt(foreignSinceMs = 14_000, gameLastMs = 10_000, deadline = 2_000, atLeast = 1_000))
    }

    // ---------------- Review round 2 (Nov 23): windows are never asked which app they belong to ----------------

    /** Window list as the app reports it now: no app names at all, only kind, id, layer, size, active/focused. */
    private fun raw(vararg f: Window) = f.map { it.copy(pkg = null) }

    private val gameRaw = gameWindow.copy(id = 7)
    private val foreignRaw = Window(Kind.APP, active = true, focus = true, overlayLayer = 3, widthPx = 2712, heightPx = 1220, id = 9)
    private val long = WindowAssignment.NEW_MS

    @Test
    fun `the game's window is learned from its own event - then it is in front and the screenshot may be kept`() {
        val z = WindowAssignment()
        assertTrue(z.learn(7, game, games))
        assertFalse(z.learn(7, game, games), "known already")
        val list = z.classify(raw(statusBar, navBar, ihButton, shield, gameRaw), ownAppOpen = false, own, 1_000)
        assertEquals(Situation.GAME, GameInFront.situation(list, games, own))
        assertTrue(GameInFront.imageFree(list, games, thin))
        assertTrue(z.isGame(7))
        assertTrue(z.gameKnown())
    }

    @Test
    fun `only events of on allowed game app teach a window`() {
        val z = WindowAssignment()
        assertFalse(z.learn(9, otherPackage, games), "an event of another app (cannot come because of packageNames) teaches nothing")
        assertFalse(z.learn(9, null, games))
        assertFalse(z.learn(-1, game, games), "no window id")
        assertFalse(z.learn(9, game, emptySet()), "no allow-list")
        assertFalse(z.isGame(9))
        assertFalse(z.gameKnown())
    }

    @Test
    fun `on app window that is not the game - another app, without asking it anything`() {
        val z = WindowAssignment()
        z.learn(7, game, games)
        // Just appeared: not judged yet (its event may still come) – unclear, nothing kept.
        val newOne = z.classify(raw(foreignRaw, gameRaw.copy(active = false, focus = false), statusBar), false, own, 1_000)
        assertEquals(Situation.UNCLEAR, GameInFront.situation(newOne, games, own))
        assertFalse(GameInFront.imageFree(newOne, games, thin))
        // Still there a moment later and no event of the game came for it: another app.
        val later = z.classify(raw(foreignRaw, gameRaw.copy(active = false, focus = false), statusBar), false, own, 1_000 + long)
        assertEquals(Situation.FOREIGN, GameInFront.situation(later, games, own))
        assertEquals(GameInFront.FOREIGN_APP, GameInFront.frontApp(later)?.pkg)
        assertFalse(GameInFront.imageFree(later, games, thin))
    }

    @Test
    fun `a new window of the game - unclear for a moment, then the game as soon as its event came`() {
        val z = WindowAssignment()
        z.learn(7, game, games)
        val dialog = Window(Kind.APP, active = true, focus = true, overlayLayer = 4, widthPx = 1200, heightPx = 600, id = 11)
        val list = raw(dialog, gameRaw.copy(active = false, focus = false))
        assertEquals(Situation.UNCLEAR, GameInFront.situation(z.classify(list, false, own, 5_000), games, own))
        assertTrue(z.learn(11, game, games))
        val after = z.classify(list, false, own, 5_100)
        assertEquals(Situation.GAME, GameInFront.situation(after, games, own))
        assertTrue(GameInFront.imageFree(after, games, thin), "both windows are the game's")
    }

    @Test
    fun `a toast or bubble over the game - the game stays in front, but nothing is kept`() {
        val z = WindowAssignment()
        z.learn(7, game, games)
        val toast = Window(Kind.APP, overlayLayer = 14, widthPx = 600, heightPx = 120, id = 20)
        for (t in listOf(1_000L, 1_000L + long)) {
            val list = z.classify(raw(gameRaw, toast), false, own, t)
            assertEquals(Situation.GAME, GameInFront.situation(list, games, own))
            assertFalse(GameInFront.imageFree(list, games, thin))
        }
    }

    @Test
    fun `this app's screen - recognised by the app's own flag and remembered after leaving it`() {
        val z = WindowAssignment()
        z.learn(7, game, games)
        val settings = Window(Kind.APP, active = true, focus = true, overlayLayer = 3, id = 30)
        val openCount = z.classify(raw(settings, statusBar), ownAppOpen = true, own, 1_000)
        assertEquals(Situation.OWN_APP, GameInFront.situation(openCount, games, own))
        assertFalse(GameInFront.imageFree(openCount, games, thin), "never our own screen")
        // The screen is being left (flag off), its window is still in front for a moment: still this app, no "another app".
        val works = z.classify(raw(settings, statusBar), ownAppOpen = false, own, 9_000)
        assertEquals(Situation.OWN_APP, GameInFront.situation(works, games, own))
        // The game in front while the flag is on (split screen): the game.
        val both = z.classify(raw(gameRaw, settings.copy(active = false, focus = false, id = 31)), true, own, 9_000)
        assertEquals(Situation.GAME, GameInFront.situation(both, games, own))
        assertFalse(GameInFront.imageFree(both, games, thin), "our screen is visible next to the game")
    }

    @Test
    fun `game not learned yet (service started while it what in front) - counts as another app, fail closed`() {
        val z = WindowAssignment()
        z.classify(raw(gameRaw), false, own, 0)
        val list = z.classify(raw(gameRaw), false, own, long)
        assertEquals(Situation.FOREIGN, GameInFront.situation(list, games, own))
        assertFalse(GameInFront.imageFree(list, games, thin))
        assertFalse(GameInFront.pointFree(list, games, 1356, 610), "no gesture either")
        // Review round 3 (Nov 23): nothing is taken over from before a restart of the app – only the game's next event
        // makes its window known again.
        assertTrue(z.gameWindow().isEmpty())
        assertTrue(z.learn(7, game, games))
        assertEquals(Situation.GAME, GameInFront.situation(z.classify(raw(gameRaw), false, own, 2 * long), games, own))
    }

    @Test
    fun `a window that went away counts as new again when it comes back`() {
        val z = WindowAssignment()
        z.classify(raw(foreignRaw), false, own, 0)
        assertEquals(Situation.FOREIGN, GameInFront.situation(z.classify(raw(foreignRaw), false, own, long), games, own))
        z.classify(raw(statusBar), false, own, 2 * long)
        assertEquals(Situation.UNCLEAR, GameInFront.situation(z.classify(raw(foreignRaw), false, own, 3 * long), games, own))
    }

    @Test
    fun `only the newest game windows are kept`() {
        val z = WindowAssignment(maxWindows = 3)
        for (id in 1..5) z.learn(id, game, games)
        assertEquals(listOf(3, 4, 5), z.gameWindow().keys.toList())
        assertFalse(z.isGame(1))
    }

    // ---------------- Review round 3 (Nov 23): overlays of other apps over the game ----------------

    private val widthPx = 2712
    private val heightPx = 1220

    /** Another app's chat head (an overlay – Android reports it as a system window), small enough to pass [GameInFront.imageFree]. */
    private val chatHead = Window(Kind.SYSTEM, overlayLayer = 13, widthPx = 165, heightPx = 165, leftEdge = 2400, topY = 500)

    /** A caller-ID strip of another app across the top of the screen. */
    private val callerStrip = Window(Kind.SYSTEM, overlayLayer = 14, widthPx = 1600, heightPx = 140, leftEdge = 556, topY = 200)

    @Test
    fun `game alone on the whole screen - nothing to black out`() {
        val list = listOf(ihButton, shield, gameWindow)
        assertEquals(emptyList<Rectangle>(), GameInFront.blackOut(list, games, widthPx, heightPx))
    }

    @Test
    fun `a chat head or caller-ID strip over the game - kept screenshot is black there, the rest stays`() {
        val list = listOf(chatHead, callerStrip, ihButton.copy(leftEdge = 2500, topY = 40), gameWindow)
        assertTrue(GameInFront.imageFree(list, games, thin), "small overlays pass the old check – that was the gap")
        assertEquals(
            listOf(Rectangle(2400, 500, 2565, 665), Rectangle(556, 200, 2156, 340)),
            GameInFront.blackOut(list, games, widthPx, heightPx),
            "only the two overlays – never the IH button",
        )
    }

    @Test
    fun `status bar over the game and a window partly outside - only the part over the game, plus everything outside`() {
        // The game leaves room for a navigation bar on the right (3 buttons, landscape).
        val gameNarrow = gameWindow.copy(widthPx = 2580)
        val navBarMoved = navBar.copy(leftEdge = 2580)
        val topY = statusBar
        val half = Window(Kind.SYSTEM, overlayLayer = 12, widthPx = 200, heightPx = 100, leftEdge = 2500, topY = 700)
        val list = listOf(topY, navBarMoved, half, gameNarrow)
        val black = GameInFront.blackOut(list, games, widthPx, heightPx)!!
        assertTrue(Rectangle(2580, 0, 2712, 1220) in black, "outside the game (the navigation bar's place)")
        assertTrue(Rectangle(0, 0, 2580, 66) in black, "the status bar where it lies over the game")
        assertTrue(Rectangle(2500, 700, 2580, 800) in black, "only the part over the game")
        assertEquals(3, black.size)
    }

    @Test
    fun `screenshot and window list do not fit together, or the game is not in front - do not save at all`() {
        val list = listOf(chatHead, gameWindow)
        assertNull(GameInFront.blackOut(list, games, heightPx, widthPx), "screenshot in the other orientation")
        assertNull(GameInFront.blackOut(listOf(gameWindow.copy(widthPx = 0, heightPx = 0)), games, widthPx, heightPx), "no size")
        val foreign = Window(Kind.APP, otherPackage, active = true, widthPx = widthPx, heightPx = heightPx)
        assertNull(GameInFront.blackOut(listOf(foreign), games, widthPx, heightPx), "another app in front")
        assertNull(GameInFront.blackOut(list, games, 0, 0))
    }

    @Test
    fun `a gesture under another window is not sent, next to it it is`() {
        val list = listOf(chatHead, callerStrip, gameWindow, statusBar)
        assertFalse(GameInFront.pointFree(list, games, 2450, 550), "under the chat head")
        assertFalse(GameInFront.pointFree(list, games, 1000, 250), "under the caller-ID strip")
        assertFalse(GameInFront.pointFree(list, games, 1000, 30), "under the status bar")
        assertTrue(GameInFront.pointFree(list, games, 2000, 550), "next to the chat head")
        assertTrue(GameInFront.pointFree(list, games, 1000, 400), "below the strip")
        // The edges: the window's bounds are [links, links + width).
        assertFalse(GameInFront.pointFree(list, games, 2400, 500))
        assertTrue(GameInFront.pointFree(list, games, 2565, 665))
    }

    @Test
    fun `this app's IH button and shield do not stop a gesture, the keyboard and unknown windows do`() {
        val button = ihButton.copy(leftEdge = 1300, topY = 500)
        val shieldFull = shield.copy(widthPx = widthPx, heightPx = heightPx)
        assertTrue(GameInFront.pointFree(listOf(button, shieldFull, gameWindow), games, 1350, 550))
        val keyboard = Window(Kind.KEYBOARD, overlayLayer = 15, widthPx = widthPx, heightPx = 600, topY = 620)
        assertFalse(GameInFront.pointFree(listOf(keyboard, gameWindow), games, 1356, 1000))
        assertTrue(GameInFront.pointFree(listOf(keyboard, gameWindow), games, 1356, 300))
        val unknown = Window(Kind.APP, null, overlayLayer = 6, widthPx = 800, heightPx = 400, leftEdge = 900, topY = 400)
        assertFalse(GameInFront.pointFree(listOf(unknown, gameWindow), games, 1300, 600), "not known yet - fail closed")
        val otherWindow = Window(Kind.OTHER, overlayLayer = 6, widthPx = 40, heightPx = heightPx, leftEdge = 1336)
        assertFalse(GameInFront.pointFree(listOf(otherWindow, gameWindow), games, 1350, 600), "e.g. a split-screen divider")
    }

    @Test
    fun `a second window of the game on top is fine, a window below the game does not count`() {
        val dialog = Window(Kind.APP, game, overlayLayer = 5, widthPx = 1200, heightPx = 600, leftEdge = 756, topY = 300)
        assertTrue(GameInFront.pointFree(listOf(dialog, gameWindow), games, 1356, 610))
        val below = Window(Kind.SYSTEM, overlayLayer = 1, widthPx = 400, heightPx = 400, leftEdge = 1200, topY = 400)
        assertTrue(GameInFront.pointFree(listOf(gameWindow, below), games, 1356, 610), "covered by the game")
        val sameAs = below.copy(overlayLayer = gameWindow.overlayLayer)
        assertFalse(GameInFront.pointFree(listOf(gameWindow, sameAs), games, 1356, 610), "same layer - fail closed")
    }

    @Test
    fun `no game window at the point, or the game not in front - no gesture`() {
        val gameNarrow = gameWindow.copy(widthPx = 2580)
        assertFalse(GameInFront.pointFree(listOf(gameNarrow), games, 2650, 600), "outside the game's window")
        val foreign = Window(Kind.APP, otherPackage, active = true, overlayLayer = 3, widthPx = widthPx, heightPx = heightPx)
        assertFalse(GameInFront.pointFree(listOf(foreign, gameWindow.copy(active = false, focus = false)), games, 1356, 610))
        assertFalse(GameInFront.pointFree(emptyList(), games, 1356, 610))
    }
}
