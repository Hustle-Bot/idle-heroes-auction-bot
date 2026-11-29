package io.github.hustlebot.ihauctionbot.core

import io.github.hustlebot.ihauctionbot.core.ButtonVisibility.Window
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Nov 9: the IH button should only float over Idle Heroes (and it can be hidden). */
class ButtonVisibilityTest {

    private val own = "io.github.hustlebot.ihauctionbot"
    private val game = "com.beispiel.idleheroes" // the app learns the real package by itself
    private val claude = "com.anthropic.claude"
    private val homeScreen = "com.motorola.launcher3"

    @Test
    fun `not learned yet - visible everywhere as before`() {
        val s = ButtonVisibility(own)
        assertTrue(s.visible(active = false), "nothing known yet")
        s.foregroundSeen(claude)
        assertTrue(s.visible(active = false), "over Claude, as long as Idle Heroes is not learned")
        assertNull(s.gamePackage)
    }

    @Test
    fun `learned - only over Idle Heroes and our own app`() {
        val s = ButtonVisibility(own, gamePackage = game)
        s.foregroundSeen(game)
        assertTrue(s.visible(active = false))
        s.foregroundSeen(claude)
        assertFalse(s.visible(active = false), "not over the Claude app")
        s.foregroundSeen(homeScreen)
        assertFalse(s.visible(active = false), "not on the home screen")
        s.foregroundSeen(own)
        assertTrue(s.visible(active = false), "over our own settings, yes")
        s.foregroundSeen(game)
        assertTrue(s.visible(active = false))
    }

    @Test
    fun `system UI (notifications) changes nothing`() {
        val s = ButtonVisibility(own, gamePackage = game)
        s.foregroundSeen(game)
        assertFalse(s.foregroundSeen("com.android.systemui"))
        assertFalse(s.foregroundSeen("android"))
        assertFalse(s.foregroundSeen(null))
        assertFalse(s.foregroundSeen("  "))
        assertEquals(game, s.foreground)
        assertTrue(s.visible(active = false), "notifications over the game: button stays")
    }

    @Test
    fun `bot running or paused or button held - always visible so the user can stop`() {
        val s = ButtonVisibility(own, gamePackage = game)
        s.foregroundSeen(claude)
        assertTrue(s.visible(active = true), "also over Claude while the bot is running")
        assertFalse(s.hide(active = true), "hiding does not work while the bot is running")
        assertFalse(s.hidden)
        assertTrue(s.visible(active = true))
    }

    @Test
    fun `hide IH - gone until Idle Heroes comes to the front again`() {
        val s = ButtonVisibility(own, gamePackage = game)
        s.foregroundSeen(game)
        assertTrue(s.hide(active = false))
        assertFalse(s.visible(active = false), "gone right away, also in the game")
        s.foregroundSeen(game) // the same game reports again – does not count as "back in front"
        assertFalse(s.visible(active = false))
        s.foregroundSeen(claude)
        assertFalse(s.visible(active = false))
        s.foregroundSeen(own) // our own app briefly in front (e.g. a system prompt of the app) – stays hidden
        assertFalse(s.visible(active = false))
        s.foregroundSeen(game)
        assertTrue(s.visible(active = false), "Idle Heroes in front again → button back")
        assertFalse(s.hidden)
    }

    @Test
    fun `hide IH - opening the app brings the button back`() {
        val s = ButtonVisibility(own, gamePackage = game)
        s.foregroundSeen(claude)
        s.hide(active = false)
        s.foregroundSeen(own)
        assertFalse(s.visible(active = false))
        s.appOpened()
        assertTrue(s.visible(active = false), "visible again over the settings")
        s.foregroundSeen(claude)
        assertFalse(s.visible(active = false), "still not over Claude (only in Idle Heroes)")
    }

    @Test
    fun `hide IH without a learned game - until the app is opened`() {
        val s = ButtonVisibility(own)
        s.foregroundSeen(claude)
        s.hide(active = false)
        assertFalse(s.visible(active = false))
        s.foregroundSeen(homeScreen)
        assertFalse(s.visible(active = false))
        s.appOpened()
        assertTrue(s.visible(active = false))
    }

    @Test
    fun `hide IH, then the button is held or the bot runs - visible anyway`() {
        val s = ButtonVisibility(own, gamePackage = game)
        s.foregroundSeen(claude)
        s.hide(active = false)
        assertTrue(s.visible(active = true))
    }

    @Test
    fun `setting off - visible everywhere, hiding quietFor works`() {
        val s = ButtonVisibility(own, gamePackage = game, onlyInGame = false)
        s.foregroundSeen(claude)
        assertTrue(s.visible(active = false))
        s.hide(active = false)
        assertFalse(s.visible(active = false))
        s.foregroundSeen(game)
        assertTrue(s.visible(active = false))
        s.onlyInGame = true
        s.foregroundSeen(claude)
        assertFalse(s.visible(active = false), "setting on again → only in the game")
    }

    @Test
    fun `learning - only other apps, never our own or the system UI`() {
        val s = ButtonVisibility(own)
        assertFalse(s.learn(own))
        assertFalse(s.learn("com.android.systemui"))
        assertFalse(s.learn(null))
        assertFalse(s.learn(""))
        assertNull(s.gamePackage)
        assertTrue(s.learn(game), "newly learned → save")
        assertEquals(game, s.gamePackage)
        assertEquals(game, s.foreground)
        assertFalse(s.learn(game), "already known → nothing to save")
        s.foregroundSeen(claude)
        assertFalse(s.visible(active = false))
    }

    @Test
    fun `learning lifts hiding, forgetting shows it everywhere again`() {
        val s = ButtonVisibility(own)
        s.foregroundSeen(claude)
        s.hide(active = false)
        assertTrue(s.learn(game))
        assertFalse(s.hidden)
        s.foregroundSeen(claude)
        assertFalse(s.visible(active = false))
        s.forget()
        assertNull(s.gamePackage)
        assertTrue(s.visible(active = false), "forgotten → everywhere until learned again")
    }

    @Test
    fun `saved game that is invalid counts as not learned`() {
        assertNull(ButtonVisibility(own, gamePackage = own).gamePackage)
        assertNull(ButtonVisibility(own, gamePackage = "com.android.systemui").gamePackage)
        assertNull(ButtonVisibility(own, gamePackage = "").gamePackage)
    }

    @Test
    fun `foreground from the windows - keyboard and IH button do not count`() {
        val keyboard = Window("com.google.android.inputmethod.latin", isApp = false, active = true, overlayLayer = 9)
        val button = Window(null, isApp = false, overlayLayer = 10)
        val bar = Window("com.android.systemui", isApp = false, overlayLayer = 8)
        val sp = Window(game, isApp = true, active = true, focus = true, overlayLayer = 2)
        assertEquals(game, ButtonVisibility.foregroundFrom(listOf(bar, keyboard, button, sp)))

        // Notifications pulled down: the system bar is active – the app window is still the game.
        val spNotActive = sp.copy(active = false, focus = false)
        assertEquals(game, ButtonVisibility.foregroundFrom(listOf(bar.copy(active = true), spNotActive)))

        // Split screen: the active app window wins, otherwise the focused one, otherwise the topmost.
        val cl = Window(claude, isApp = true, overlayLayer = 3)
        assertEquals(game, ButtonVisibility.foregroundFrom(listOf(cl, sp)))
        assertEquals(claude, ButtonVisibility.foregroundFrom(listOf(cl.copy(focus = true), spNotActive)))
        assertEquals(claude, ButtonVisibility.foregroundFrom(listOf(cl, spNotActive)))

        assertNull(ButtonVisibility.foregroundFrom(listOf(keyboard, button)))
        assertNull(ButtonVisibility.foregroundFrom(listOf(Window(null, isApp = true, active = true))))
        assertNull(ButtonVisibility.foregroundFrom(emptyList()))
    }

    // Review before publishing (Nov 22): allow-list of game apps (packageNames of the accessibility config).

    @Test
    fun `allow-list - only allowed apps can be learned, a saved wrong app is dropped`() {
        val list = setOf(game)
        assertNull(ButtonVisibility(own, gamePackage = claude, allowedGames = list).gamePackage, "saved app not on the list")
        val s = ButtonVisibility(own, allowedGames = list)
        assertFalse(s.learn(claude), "another app is never learned")
        assertNull(s.gamePackage)
        assertTrue(s.learn(game))
        assertEquals(game, s.gamePackage)
    }

    @Test
    fun `allow-list - button only over the allowed game and this app, even before learning`() {
        val s = ButtonVisibility(own, allowedGames = setOf(game))
        assertTrue(s.visible(active = false), "nothing known yet: better show it")
        s.foregroundSeen(claude)
        assertFalse(s.visible(active = false), "not over another app, although nothing was learned yet")
        s.foregroundSeen(game)
        assertTrue(s.visible(active = false))
        s.foregroundSeen(own)
        assertTrue(s.visible(active = false))
        assertTrue(s.isGame(game))
        assertFalse(s.isGame(claude))
        assertFalse(s.isGame(null))
    }

    @Test
    fun `allow-list - hidden button comes back when on allowed game comes to the front`() {
        val s = ButtonVisibility(own, allowedGames = setOf(game))
        s.foregroundSeen(claude)
        s.hide(active = false)
        s.foregroundSeen(homeScreen)
        assertFalse(s.visible(active = false))
        s.foregroundSeen(game)
        assertTrue(s.visible(active = false))
    }
}
