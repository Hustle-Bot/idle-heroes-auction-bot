package io.github.hustlebot.ihauctionbot.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.hustlebot.ihauctionbot.core.SearchRule

/**
 * ONLY in the test build (debug) – controls the bot in the emulator via adb: set rules, start, stop,
 * pocket mode. This does not exist in the real app (release). Only senders with the DUMP permission (adb shell).
 * Review before publishing (Nov 22): TEST_CONFIGURE also stores the consent (the emulator test cannot tap "Agree").
 *
 * Example (<app> = package of the installed app, e.g. io.github.hustlebot.ihauctionbot):
 *   adb shell am broadcast -n <app>/io.github.hustlebot.ihauctionbot.app.TestControl -a <app>.TEST_CONFIGURE --es rules "C-,10,20,5"
 */
class TestControl : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val service = BotService.instance
        val reply = when (i.action?.removePrefix(ctx.packageName)) {
            CONFIGURE -> {
                val rules = (i.getStringExtra("rules") ?: "C-,10,20,5").split(";").mapNotNull { r ->
                    val t = r.split(",").map { it.trim() }
                    if (t.size < 3) null else SearchRule(
                        t[0], t[1].toInt(), t[2].toInt(),
                        maxTimeLeftMin = t.getOrNull(3)?.toIntOrNull(),
                        buyoutMax = t.getOrNull(4)?.toIntOrNull()?.takeIf { it > 0 },
                    )
                }
                val old = SettingsStore.load(ctx)
                SettingsStore.saveSettings(
                    ctx,
                    old.copy(
                        rules = rules, goalCopies = 0, endAt = null, sgBudget = null,
                        screenKeepOn = true, screenDark = false, powerSaving = false, buttonOnlyInGame = false,
                        // --ez buyout true = buyout (beta) on; a 5th value in a rule is its max buyout ("C-,10,20,5,15").
                        buyout = i.getBooleanExtra("buyout", false),
                        // The app's default is now "no shield". The emulator test still checks the shield:
                        // --ez pocket true = pocket mode, otherwise "touch stops"; --es touch NOTHING/STOPPING/POCKET takes priority.
                        touch = i.getStringExtra("touch")?.let { n -> Touch.entries.firstOrNull { it.name == n.uppercase() } }
                            ?: if (i.getBooleanExtra("pocket", false)) Touch.POCKET else Touch.STOPPING,
                    ),
                )
                i.getStringExtra("password")?.let { Secret.setSecondaryPassword(ctx, it) }
                Consent.give(ctx)
                service?.consentChanged()
                "set: ${rules.joinToString("; ")}"
            }
            START -> if (service == null) "no service" else {
                service.startUp()
                "started"
            }
            STOP -> if (service == null) "no service" else {
                service.stoppingByHand()
                "stopped"
            }
            POCKET -> if (service == null) "no service" else {
                service.setPocketMode(true)
                "pocket mode on"
            }
            // Nov 23: the emulator never passes the volume keys to the accessibility service – the same emergency stop
            // as the keys, so that "bot stops, shield gone" can still be checked (the keys themselves need a phone test).
            EMERGENCY_STOP -> if (service == null) "no service" else {
                service.emergencyStopTest()
                "emergency stop"
            }
            // Nov 23: is the bot still running? (The test notices a stop of the bot by itself.) Not logged.
            STATUS -> {
                val state = BotState.session.name + (BotState.stopReason?.let { " · $it" } ?: "")
                resultData = state
                return
            }
            else -> "unknown: ${i.action}"
        }
        BotState.log("Test control: $reply")
        resultData = reply
    }

    companion object {
        // Actions are "<package of the app>" + these endings (see src/debug/AndroidManifest.xml).
        const val CONFIGURE = ".TEST_CONFIGURE"
        const val START = ".TEST_START"
        const val STOP = ".TEST_STOP"
        const val POCKET = ".TEST_POCKET"
        const val EMERGENCY_STOP = ".TEST_EMERGENCY_STOP"
        const val STATUS = ".TEST_STATUS"
    }
}
