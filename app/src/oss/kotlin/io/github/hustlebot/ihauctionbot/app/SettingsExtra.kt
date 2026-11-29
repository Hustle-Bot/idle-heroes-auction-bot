package io.github.hustlebot.ihauctionbot.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.hustlebot.ihauctionbot.core.Project

/**
 * Parts of the settings screen ("oss"): the app has no internet access and does not update itself. "Check for updates"
 * only opens the releases page in the browser; reports stay on the phone and can be shared by the player himself.
 */
class SettingsExtra(private val b: UiKit) {

    private val act = b.act
    private lateinit var versionText: TextView

    /** No extra rows in the "Setup" card (the app installs nothing). */
    fun setup(card: LinearLayout) = Unit

    fun updateCard(): View = b.card(
        "Updates",
        "This app does not update itself and has no internet access. New versions are published on GitHub: download " +
            "the new APK there and install it over this app – your settings are kept.",
    ).apply {
        versionText = b.text("").apply { textSize = 16f }
        addView(versionText)
        addView(b.button("Check for updates (opens GitHub)") {
            try {
                act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Project.RELEASES_PAGE)))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(act, "No browser found. The address is ${Project.RELEASES_PAGE}", Toast.LENGTH_LONG).show()
            }
        })
    }

    /**
     * Explanation of the "Reports" card. Review round 3 (Nov 23): share privately – a report has screenshots of the game
     * that may show names, so a public GitHub issue is the wrong place; "Share log only" sends no screenshots.
     */
    val reportExplanation: String =
        "A report contains the log, the latest screenshots and the settings – never your secondary password, never " +
            "screenshots of the password window. Reports stay inside this app on your phone (the last 5, at most 14 days); nothing is " +
            "sent anywhere. One is saved at the end of every run, when the bot is stuck and when you tap \"Save report\". " +
            "To get help, share it privately (e.g. by e-mail or a direct message) with someone you trust – not in a " +
            "public place like a GitHub issue: the screenshots show your game account and may show player names. " +
            "\"Share log only\" shares just the log as a text file, without any screenshots."

    /** "Save report", "Share latest report" and "Share log only" (at the top of the "Reports" card). */
    fun reportPart(card: LinearLayout) {
        card.addView(b.button("Save report") {
            ReportSender.send(act, "by hand (settings)", automatic = false)
            Toast.makeText(act, "The report is being saved …", Toast.LENGTH_SHORT).show()
        })
        card.addView(b.button("Share latest report (privately)") { ReportSharing.share(act) })
        // Review round 3 (Nov 23): the log as a text file, without screenshots (same safe sharing path).
        card.addView(b.button("Share log only") { ReportSharing.shareLog(act) })
    }

    /** No extra card. */
    fun extraCard(): View? = null

    /** Settings opened (again). */
    fun onOpen() {
        versionText.text = "Installed: version ${AppInfo.version(act)}"
    }

    /** Settings closed for good. */
    fun onClose() = Unit
}
