package io.github.hustlebot.ihauctionbot.app

import android.app.Activity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Building blocks of the settings screen, for the parts SettingsExtra fills in (updates card, reports).
 */
interface UiKit {
    val act: Activity

    /** The current settings. */
    val settings: BotSettings

    /** Change the settings and save them right away. */
    fun changeSettings(change: (BotSettings) -> BotSettings)

    fun card(title: String, explanation: String): LinearLayout

    fun text(t: String): TextView

    fun button(t: String, botAction: () -> Unit): Button

    fun distance(top: Int): LinearLayout.LayoutParams

    fun dp(figure: Int): Int

    /** Show status, banner and log anew. */
    fun showState()

    /** Reports were switched on or off – grey out the settings that depend on them. */
    fun reportsChanged()
}
