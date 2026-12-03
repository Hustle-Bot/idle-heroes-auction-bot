package io.github.hustlebot.ihauctionbot.app

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import io.github.hustlebot.ihauctionbot.core.BuyoutApproval
import io.github.hustlebot.ihauctionbot.core.COPY_TYPES
import io.github.hustlebot.ihauctionbot.core.SearchRule
import java.time.LocalTime

/**
 * The main screen of the app – simple, everything is saved right away.
 *
 * At the top: status in plain words, big START and STOP. Then the essentials: what to buy, when to stop, what a
 * touch does. Everything else is under "Advanced settings" (collapsed), one short sentence per option.
 * The bot can also be started and stopped with the floating IH button in the game.
 */
class SettingsActivity : Activity() {

    private lateinit var config: BotSettings

    /** The parts SettingsExtra fills in (updates card, reports). */
    private lateinit var extra: SettingsExtra

    private lateinit var stateText: TextView
    private lateinit var hintBanner: TextView
    private lateinit var serviceText: TextView
    /** Shown at the top only while the accessibility service is off. */
    private lateinit var setupHint: LinearLayout
    /** Review before publishing (Nov 22): shown at the top while the service is on but the player has not agreed yet. */
    private lateinit var consentHint: LinearLayout
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    /** "Advanced settings": collapsed at first. */
    private lateinit var advanced: LinearLayout
    private lateinit var advancedButton: Button
    private lateinit var powerSavingBox: CheckBox
    /** Buyout (beta) on/off for all rules. */
    private lateinit var buyoutBox: CheckBox
    private lateinit var ruleList: LinearLayout
    private lateinit var goalField: EditText
    private lateinit var budgetField: EditText
    private lateinit var endButton: Button
    private lateinit var keepOnBox: CheckBox
    private lateinit var darkBox: CheckBox
    private lateinit var buttonBox: CheckBox
    /** Flight recorder on/off. */
    private lateinit var flightBox: CheckBox
    /** Review round 2 (Nov 23): Google text recognition (second reader for numbers) on/off. */
    private lateinit var mlKitBox: CheckBox
    /** "When I touch the screen during a run: bot stops / pocket mode". */
    private lateinit var touchedPocketButton: RadioButton
    private lateinit var touchedStopButton: RadioButton
    private lateinit var pocketNowBox: CheckBox
    private lateinit var gameText: TextView
    private lateinit var forgetButton: Button
    private lateinit var turnOffButton: Button

    /** "Turn IH off completely" needs a second tap. */
    private val turnOffConfirmation = io.github.hustlebot.ihauctionbot.core.DoubleTap(5_000)
    private lateinit var logText: TextView

    private val observer: () -> Unit = { runOnUiThread { showState() } }

    private fun dp(figure: Int): Int = (figure * resources.displayMetrics.density).toInt()

    /** Building blocks for [extra]. */
    private val uiKit = object : UiKit {
        override val act: Activity get() = this@SettingsActivity
        override val settings: BotSettings get() = config
        override fun changeSettings(change: (BotSettings) -> BotSettings) {
            config = change(config)
            saveSettings()
        }
        override fun card(title: String, explanation: String): LinearLayout = this@SettingsActivity.card(title, explanation)
        override fun text(t: String): TextView = this@SettingsActivity.text(t)
        override fun button(t: String, botAction: () -> Unit): Button = largeButton(t, botAction)
        override fun distance(top: Int): LinearLayout.LayoutParams = this@SettingsActivity.distance(top)
        override fun dp(figure: Int): Int = this@SettingsActivity.dp(figure)
        override fun showState() = this@SettingsActivity.showState()
        override fun reportsChanged() = showFlightRecorder()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Review round 2 (Nov 23): moves a consent of an older version once – before anything is logged (see Consent).
        Consent.given(this)
        BotState.init(this)
        config = SettingsStore.load(this)
        extra = SettingsExtra(uiKit)
        setContentView(buildUi())
        showRules()
        showEnd()
        // Review before publishing (Nov 22), keeping data short: on a fresh start of the screen (not after rotating)
        // delete reports and saved screenshots older than 14 days, and the report ZIP shared last time (if it is older
        // than 10 minutes – the app it was shared with may still be reading a fresh one).
        if (savedInstanceState == null) ReportSender.deleteOld(this, sharedAgeMs = 10 * 60_000L)
        // First start: say once what the app does, before anything else (the "Agree" is also asked before the
        // accessibility settings).
        if (savedInstanceState == null && !Consent.given(this) && !Consent.firstStartShown(this)) {
            Consent.rememberFirstStart(this)
            hintDialog(null)
        }
    }

    override fun onResume() {
        super.onResume()
        // Review round 2 (Nov 23): tells the accessibility service that the app window in front is this app (it does not
        // read any window to find out).
        BotState.appScreenOpen = true
        // App opened → a hidden IH button is back.
        BotService.instance?.appOpened()
        BotState.observe(observer)
        showSetup()
        showButton()
        showFlightRecorder()
        extra.onOpen()
        showState()
        // Pocket mode switch to the current state (e.g. off after unlocking).
        if (::pocketNowBox.isInitialized) pocketNowBox.isChecked = BotState.pocketModeWanted
    }

    override fun onPause() {
        // Nothing gets lost, even when leaving without pressing a button.
        saveSettings()
        BotState.forgetState(observer)
        BotState.appScreenOpen = false
        BotService.instance?.appLeft()
        super.onPause()
    }

    override fun onDestroy() {
        extra.onClose()
        super.onDestroy()
    }

    // ---------------- User interface ----------------

    private fun buildUi(): View {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        column.addView(TextView(this).apply {
            text = "IH Auction Bot"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        })
        stateText = text("").apply {
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }
        column.addView(stateText)
        hintBanner = TextView(this).apply {
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(0xFFEF6C00.toInt())
            visibility = View.GONE
        }
        column.addView(hintBanner, distance(top = 8))

        // First use: the accessibility service is still off.
        setupHint = card("Setup needed", "Turn on the accessibility service \"IH Auction Bot\" once – the bot needs it to see and tap the game.").apply {
            addView(largeButton("Open accessibility settings") { openAccessibility() })
            visibility = View.GONE
        }
        column.addView(setupHint)
        // Review before publishing (Nov 22): the service is on, but the player has not agreed yet – it does nothing.
        consentHint = card(
            "Your OK is needed",
            "The accessibility service is on, but you have not agreed yet to what it does. Until you do, the bot does " +
                "nothing: no IH button, no screenshots, no taps.",
        ).apply {
            addView(largeButton("Read and agree") { hintDialog(null) })
            visibility = View.GONE
        }
        column.addView(consentHint)

        // START and STOP
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startButton = colorButton("START", 0xFF2E7D32.toInt()) { startTapped() }
        stopButton = colorButton("STOP", 0xFFC62828.toInt()) { stopTapped() }
        buttons.addView(startButton, LinearLayout.LayoutParams(0, dp(72), 1f).apply { setMargins(0, 0, dp(6), 0) })
        buttons.addView(stopButton, LinearLayout.LayoutParams(0, dp(72), 1f).apply { setMargins(dp(6), 0, 0, 0) })
        column.addView(buttons, distance(top = 12))
        column.addView(text(
            "START switches to Idle Heroes – open the Bidding Market there. You can also stop with the IH button, " +
                "the power button, or by pressing volume down 3 times quickly.",
        ).apply { alpha = 0.8f })

        // What to buy
        column.addView(card("What to buy", "The bot bids on these ranks up to the price shown; the top rule is searched first.").apply {
            ruleList = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
            addView(ruleList)
            addView(largeButton("+ Add rule") { ruleDialog(null) })
            buyoutBox = CheckBox(this@SettingsActivity).apply {
                text = "Buyout (beta)"
                textSize = 16f
                isChecked = config.buyout
                setOnCheckedChangeListener { _, _ ->
                    saveSettings()
                    showRules()
                }
            }
            // Nov 23: only where the build offers buyout (Dec 3: all builds do now). The box still exists hidden where it
            // does not, so that saving keeps the saved value as it is.
            val buyoutText = text(
                "Instantly buys a copy when its Buyout Price is at or below the rule's max buyout. Counts toward the SG " +
                    "budget. Off = the bot only bids.",
            ).apply { alpha = 0.8f }
            if (!Variant.BUYOUT_APPROVED) {
                buyoutBox.visibility = View.GONE
                buyoutText.visibility = View.GONE
            }
            addView(buyoutBox, distance(top = 10))
            addView(buyoutText)
        })

        // When to stop
        column.addView(card("When to stop", "The bot stops at the end time or when the SG budget is used up – whichever comes first.").apply {
            addView(text("SG budget (empty = no limit)"))
            budgetField = EditText(this@SettingsActivity).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                textSize = 18f
                hint = "empty = no limit"
                setText(config.sgBudget?.toString() ?: "")
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun afterTextChanged(s: Editable?) = saveSettings()
                })
            }
            addView(budgetField)
            endButton = largeButton("") {
                val proposal = config.endAt ?: LocalTime.of(7, 0)
                TimePickerDialog(this@SettingsActivity, { _, h, m ->
                    config = config.copy(endAt = LocalTime.of(h, m))
                    saveSettings()
                    showEnd()
                }, proposal.hour, proposal.minute, true).show()
            }
            addView(endButton, distance(top = 6))
            addView(largeButton("No end time") {
                config = config.copy(endAt = null)
                saveSettings()
                showEnd()
            })
        })

        // Touching the screen during a run (field test 1.30: the default is "Nothing"; the other two are still beta).
        column.addView(card("Touching the screen", "What happens when you touch the screen while the bot runs.").apply {
            val choice = RadioGroup(this@SettingsActivity)
            val nothingButton = RadioButton(this@SettingsActivity).apply {
                id = View.generateViewId()
                text = "Nothing (default)"
                textSize = 16f
            }
            touchedStopButton = RadioButton(this@SettingsActivity).apply {
                id = View.generateViewId()
                text = "Stop on touch (beta)"
                textSize = 16f
            }
            touchedPocketButton = RadioButton(this@SettingsActivity).apply {
                id = View.generateViewId()
                text = "🎒 Pocket mode (beta)"
                textSize = 16f
            }
            choice.addView(nothingButton)
            choice.addView(touchedStopButton)
            choice.addView(touchedPocketButton)
            choice.check(
                when (config.touch) {
                    Touch.NOTHING -> nothingButton.id
                    Touch.STOPPING -> touchedStopButton.id
                    Touch.POCKET -> touchedPocketButton.id
                },
            )
            choice.setOnCheckedChangeListener { _, _ -> saveSettings() }
            addView(choice)
            addView(text(
                "Stop on touch: the first touch stops the bot. Pocket mode: touches are ignored – hold the IH button for 2 s " +
                    "or press the power button to get out.",
            ).apply { alpha = 0.8f })
        })

        // Advanced settings (collapsed)
        advancedButton = largeButton("") {
            advanced.visibility = if (advanced.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            showAdvancedButton()
        }
        column.addView(advancedButton, distance(top = 16))
        advanced = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        column.addView(advanced)
        showAdvancedButton()
        buildAdvanced(advanced)

        return ScrollView(this).apply {
            clipToPadding = false
            addView(column)
            // Android 15 draws under the status bar – so add padding.
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(i.left + dp(16), i.top + dp(16), i.right + dp(16), i.bottom + dp(24))
                insets
            }
        }
    }

    /** Everything under "Advanced settings" – one short sentence per option. */
    private fun buildAdvanced(column: LinearLayout) {
        // How to start
        column.addView(card(
            "How to start",
            "In Idle Heroes open Auction House → Auction Market → Bidding Market and tap START (here or on the round IH " +
                "button); the bot sets the filter and the sorting itself.",
        ))

        // Setup
        column.addView(card("Setup", "Turn these on once; green means all good.").apply {
            serviceText = text("").apply { textSize = 16f }
            addView(serviceText)
            addView(largeButton("Open accessibility settings") { openAccessibility() })
            // Review round 3 (Nov 23): worded like GUIDE.md, section 1 (Android 13 or newer, not only 15).
            addView(text(
                "Android 13 or newer may say \"Restricted setting\": Android protects this setting because harmful apps " +
                    "have abused it. Only allow it if the checksum and the certificate of the APK you installed matched " +
                    "(see GUIDE.md, \"Install\"). Then open App info → ⋮ → \"Allow restricted settings\" and switch the " +
                    "service on. To undo it: switch the service off and uninstall the app.",
            ).apply { alpha = 0.8f })
            addView(largeButton("Open app info") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            })
            extra.setup(this)
        })

        // Number of copies
        column.addView(card("Copies to buy", "The bot stops after this many copies (0 = no limit).").apply {
            goalField = EditText(this@SettingsActivity).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                textSize = 18f
                setText(config.goalCopies.toString())
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun afterTextChanged(s: Editable?) = saveSettings()
                })
            }
            addView(goalField)
        })

        // Secondary password
        column.addView(card(
            "Secondary password",
            "The bot types it when the game asks for it; it is stored encrypted on this phone only and never appears in logs or reports.",
        ).apply {
            // Review round 3 (Nov 23): the saved password is never decrypted for this screen and never put back into the
            // field (not even hidden). Saved: "Saved ✓" with Replace and Delete. "Show" only shows what is being typed
            // right now; the field is saved with "Save" (no longer on every keystroke).
            val ctx = this@SettingsActivity
            val savedRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val input = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val pwField = EditText(ctx).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                textSize = 18f
                hint = "Secondary password"
            }
            val showBox = CheckBox(ctx).apply {
                text = "Show what I type"
                textSize = 16f
                setOnCheckedChangeListener { _, on ->
                    // Review before publishing (Nov 22): while the password is readable, no screenshot or screen
                    // recording of this screen (FLAG_SECURE); unticked, screenshots of the settings work again (support).
                    if (on) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                    pwField.inputType = InputType.TYPE_CLASS_NUMBER or
                        (if (on) InputType.TYPE_NUMBER_VARIATION_NORMAL else InputType.TYPE_NUMBER_VARIATION_PASSWORD)
                    pwField.setSelection(pwField.text.length)
                }
            }
            val cancelButton = smallButton("Cancel") {}
            /** [replace] = the field for a new password is open although one is saved. */
            fun showPassword(replace: Boolean) {
                val present = Secret.hasSecondaryPassword(ctx)
                val fieldOpen = !present || replace
                savedRow.visibility = if (fieldOpen) View.GONE else View.VISIBLE
                input.visibility = if (fieldOpen) View.VISIBLE else View.GONE
                cancelButton.visibility = if (present) View.VISIBLE else View.GONE
                if (!replace) {
                    // Nothing typed stays in the field, and the screen may be captured again (FLAG_SECURE off).
                    pwField.text.clear()
                    showBox.isChecked = false
                }
            }
            savedRow.addView(text("Saved ✓").apply { textSize = 18f }, weight(1.4f))
            savedRow.addView(smallButton("Replace") {
                showPassword(replace = true)
                pwField.requestFocus()
            }, weight(1f))
            savedRow.addView(smallButton("Delete") {
                AlertDialog.Builder(ctx)
                    .setMessage("Delete the saved secondary password? The bot then stops when the game asks for it.")
                    .setPositiveButton("Delete") { _, _ ->
                        Secret.setSecondaryPassword(ctx, null)
                        showPassword(replace = false)
                        Toast.makeText(ctx, "Secondary password deleted.", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }, weight(1f))
            input.addView(pwField)
            input.addView(showBox)
            val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.addView(smallButton("Save") {
                val newOne = pwField.text.toString()
                if (newOne.isEmpty()) {
                    Toast.makeText(ctx, "Type the secondary password first.", Toast.LENGTH_SHORT).show()
                    return@smallButton
                }
                Secret.setSecondaryPassword(ctx, newOne)
                val ok = Secret.hasSecondaryPassword(ctx)
                showPassword(replace = false)
                Toast.makeText(
                    ctx,
                    if (ok) "Secondary password saved." else "Could not save it – this phone's secure storage did not work.",
                    Toast.LENGTH_LONG,
                ).show()
            }, weight(1f))
            cancelButton.setOnClickListener { showPassword(replace = false) }
            buttons.addView(cancelButton, weight(1f))
            input.addView(buttons)
            addView(savedRow)
            addView(input)
            showPassword(replace = false)
        })

        // Screen and battery
        column.addView(card("Screen and battery", "The bot only sees the game while the screen is on – plug in the charger overnight.").apply {
            powerSavingBox = CheckBox(this@SettingsActivity).apply {
                text = "Power saving (recommended)"
                textSize = 16f
                isChecked = config.powerSaving
                setOnCheckedChangeListener { _, _ -> saveSettings() }
            }
            addView(powerSavingBox)
            addView(text("Dims the screen while the bot runs and checks less often while it only waits.").apply { alpha = 0.8f })
            keepOnBox = CheckBox(this@SettingsActivity).apply {
                text = "Keep the screen on while the bot runs (needed)"
                textSize = 16f
                isChecked = config.screenKeepOn
                setOnCheckedChangeListener { _, _ -> saveSettings() }
            }
            addView(keepOnBox)
            darkBox = CheckBox(this@SettingsActivity).apply {
                text = "Very dark screen while the bot runs"
                textSize = 16f
                isChecked = config.screenDark
                setOnCheckedChangeListener { _, _ -> saveSettings() }
            }
            addView(darkBox)
            addView(largeButton("Open battery settings") { Variant.batterySettings(this@SettingsActivity) }, distance(top = 6))
            addView(text("Let the app run without battery limits, so that Android does not stop it at night.").apply { alpha = 0.8f })
        })

        // Review round 2 (Nov 23): Google's text recognition only if the player wants it.
        column.addView(card("Reading numbers", "The bot reads prices and SG from the screenshots itself.").apply {
            mlKitBox = CheckBox(this@SettingsActivity).apply {
                text = "Google text recognition (second reader for numbers)"
                textSize = 16f
                isChecked = config.mlKit
                setOnCheckedChangeListener { _, _ -> saveSettings() }
            }
            addView(mlKitBox)
            addView(text(
                "On: numbers the bot cannot read itself are also given to Google's text recognition (ML Kit, part of " +
                    "Google Play services, runs on the phone). Google Play services may send usage statistics about it " +
                    "to Google. Off: nothing of it is used – the bot bids normally. Takes effect at the next START.",
            ).apply { alpha = 0.8f })
        })

        // Pocket mode for this run
        column.addView(card("Pocket mode now", "Turns pocket mode on for this run only, whatever is chosen under \"Touching the screen\".").apply {
            pocketNowBox = CheckBox(this@SettingsActivity).apply {
                text = "Pocket mode on now (only for this run)"
                textSize = 16f
                isChecked = BotState.pocketModeWanted
                setOnCheckedChangeListener { box, on ->
                    // Only the displayed state was updated (onResume) – nothing to do.
                    if (on == BotState.pocketModeWanted) return@setOnCheckedChangeListener
                    val service = BotService.instance
                    if (service == null) {
                        Toast.makeText(this@SettingsActivity, "Turn on the accessibility service first.", Toast.LENGTH_LONG).show()
                        box.isChecked = false
                        return@setOnCheckedChangeListener
                    }
                    service.setPocketMode(on)
                    box.isChecked = BotState.pocketModeWanted
                    if (on && isRunning()) {
                        Toast.makeText(
                            this@SettingsActivity,
                            "Pocket mode on – everything locked. Way out: hold the IH button for 2 s or press the power button.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
            addView(pocketNowBox)
        })

        // IH button (it used to float over every app)
        column.addView(card("IH button", "The round button that floats over the game; while the bot runs it is always visible.").apply {
            buttonBox = CheckBox(this@SettingsActivity).apply {
                text = "Show the IH button only in Idle Heroes"
                textSize = 16f
                isChecked = config.buttonOnlyInGame
                setOnCheckedChangeListener { _, on ->
                    saveSettings()
                    BotService.instance?.buttonSettingChanged(on)
                }
            }
            addView(buttonBox)
            // The button had been pushed off the screen and could not be reached any more.
            addView(largeButton("Bring back the IH button (bottom left)") {
                val service = BotService.instance
                if (service == null) {
                    Toast.makeText(this@SettingsActivity, "Turn on the accessibility service first.", Toast.LENGTH_LONG).show()
                } else {
                    service.restoreButton()
                    Toast.makeText(this@SettingsActivity, "The IH button is back at the bottom left.", Toast.LENGTH_SHORT).show()
                }
            })
            gameText = text("")
            addView(gameText, distance(top = 6))
            forgetButton = largeButton("Forget the learned game") {
                BotService.instance?.forgetGame() ?: GameStore.saveSettings(this@SettingsActivity, null)
                showButton()
            }
            addView(forgetButton)
            // Completely off (the accessibility service turns itself off).
            turnOffButton = largeButton("Turn IH off completely") { turnOffTapped() }
            addView(turnOffButton, distance(top = 6))
            addView(text("Turns the button and the bot off until you turn the accessibility service on again.").apply { alpha = 0.8f })
        })

        // Updates
        column.addView(extra.updateCard())

        // Reports
        column.addView(card("Reports", extra.reportExplanation).apply {
            extra.reportPart(this)
            // Flight recorder – so that after a run you can see where the bot tapped and what it saw.
            flightBox = CheckBox(this@SettingsActivity).apply {
                text = "Flight recorder"
                textSize = 16f
                isChecked = config.flightRecorder
                setOnCheckedChangeListener { _, _ -> saveSettings() }
            }
            addView(flightBox, distance(top = 12))
            addView(text("Adds the screenshots of the last 3 minutes to each report (up to about 25 MB), never the password window.").apply { alpha = 0.8f })
            // Review before publishing (Nov 22): everything the app saved about runs can be deleted at once.
            addView(largeButton("Delete reports, log and screenshots") { deleteTapped() }, distance(top = 12))
            addView(text(
                "Removes the saved reports, the flight recorder, the log and the saved screenshots from this phone. " +
                    "Reports and screenshots are also deleted by themselves after 14 days.",
            ).apply { alpha = 0.8f })
        })

        // Extra card from SettingsExtra (if any)
        extra.extraCard()?.let { column.addView(it) }

        // Log
        column.addView(card("Log", "What the bot did last. Screenshots the bot was unsure about stay inside the app and go into the next report.").apply {
            logText = TextView(this@SettingsActivity).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11f
                setTextIsSelectable(true)
            }
            addView(logText)
            addView(largeButton("Refresh log") { showState() })
        })
    }

    private fun showAdvancedButton() {
        advancedButton.text = if (advanced.visibility == View.VISIBLE) "▾  Advanced settings" else "▸  Advanced settings"
    }

    // ---------------- START / STOP ----------------

    private fun isRunning(): Boolean = BotState.session == BotState.Run.RUNNING || BotState.session == BotState.Run.PAUSE

    /** START: first the overnight checks (only warnings), then start and switch to Idle Heroes. */
    private fun startTapped() {
        val service = BotService.instance
        if (service == null) {
            AlertDialog.Builder(this)
                .setMessage("Turn on the accessibility service \"IH Auction Bot\" first – the bot needs it to see and tap the game.")
                .setPositiveButton("Open accessibility settings") { _, _ -> openAccessibility() }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        // Review before publishing (Nov 22): the service does nothing until the player agreed.
        if (!Consent.given(this)) {
            hintDialog { startTapped() }
            return
        }
        if (isRunning()) {
            Toast.makeText(this, "The bot is already running.", Toast.LENGTH_SHORT).show()
            return
        }
        saveSettings()
        val warnings = NightCheck.warnings(this)
        if (warnings.isEmpty()) {
            startNow()
            return
        }
        val question = AlertDialog.Builder(this)
            .setTitle("Before you start")
            .setMessage(warnings.joinToString("\n\n") { "• $it" })
            .setPositiveButton("Start anyway") { _, _ -> startNow() }
            .setNegativeButton("Cancel", null)
        if (NightCheck.batteryOptimized(this)) question.setNeutralButton("Battery settings") { _, _ -> Variant.batterySettings(this) }
        question.show()
    }

    private fun startNow() {
        val service = BotService.instance ?: return
        service.startUp()
        showState()
        if (BotState.session != BotState.Run.RUNNING) {
            // e.g. no rule turned on
            Toast.makeText(this, BotState.lastMessage.ifBlank { "The bot did not start." }, Toast.LENGTH_LONG).show()
            return
        }
        // Switch to Idle Heroes (if Android lets us open it). Review before publishing (Nov 22): otherwise this screen
        // stays – the app no longer goes to the back (then another app would be in front of the bot). The bot waits
        // without screenshots until the player opens Idle Heroes.
        val candidates = (listOfNotNull(service.learnedGame) + service.gameApps).distinct()
        val game = candidates.firstNotNullOfOrNull { runCatching { packageManager.getLaunchIntentForPackage(it) }.getOrNull() }
        if (game != null && runCatching { startActivity(game.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) {
            Toast.makeText(this, "Bot started – open the Bidding Market in Idle Heroes.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Bot started – now open Idle Heroes yourself and go to the Bidding Market.", Toast.LENGTH_LONG).show()
    }

    /** STOP: the same as Stop on the IH button – stops right away. */
    private fun stopTapped() {
        val service = BotService.instance
        if (service != null && isRunning()) {
            service.stoppingByHand()
            Toast.makeText(this, "Bot stopped.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "The bot is not running.", Toast.LENGTH_SHORT).show()
        }
        showState()
    }

    // ---------------- Display ----------------

    private fun showState() {
        stateText.text = BotState.shortText()
        val running = isRunning()
        startButton.isEnabled = !running
        startButton.alpha = if (running) 0.4f else 1f
        val banner = Variant.bannerText()
        hintBanner.text = banner ?: ""
        hintBanner.visibility = if (banner != null) View.VISIBLE else View.GONE
        logText.text = BotState.lastRows(60).joinToString("\n").ifEmpty { "(still empty)" }
    }

    private fun showSetup() {
        val on = BotService.instance != null
        val ok = Consent.given(this)
        setupHint.visibility = if (!on) View.VISIBLE else View.GONE
        consentHint.visibility = if (on && !ok) View.VISIBLE else View.GONE
        serviceText.text = when {
            on && ok -> "✅ Accessibility service is ON – the IH button floats over the game."
            on -> "⚠️ Accessibility service is ON, but waiting for your OK – tap \"Read and agree\" at the top."
            else -> "❌ Accessibility service is OFF – please tap \"Open accessibility settings\" → turn on IH Auction Bot."
        }
    }

    // ---------------- Review before publishing (Nov 22): what the app does – and the player's OK ----------------

    /**
     * Before every jump to Android's accessibility settings: say plainly what the service does, what is stored and the
     * risks – "Agree" stores the consent ([Consent]) and only then opens the settings; "Not now" does nothing.
     */
    private fun openAccessibility() {
        hintDialog {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .onFailure { Toast.makeText(this, "Could not open Android's accessibility settings.", Toast.LENGTH_LONG).show() }
        }
    }

    /**
     * The disclosure ("prominent disclosure"). [after] runs after "Agree" (null = only store the consent).
     * Agreeing switches the service on right away if it is already turned on in Android.
     */
    private fun hintDialog(after: (() -> Unit)?) {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle("Before you use IH Auction Bot")
            .setMessage(hintText())
            .setCancelable(false)
            .setPositiveButton("Agree") { _, _ ->
                Consent.give(this)
                BotService.instance?.consentChanged()
                showSetup()
                showState()
                after?.invoke()
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun hintText(): String {
        // The data note comes from Variant.DATA_TEXT.
        val data = Variant.DATA_TEXT
        // Review round 2 (Nov 23): say whether Google's text recognition is on right now (setting under Advanced settings).
        val mlKit = if (::config.isInitialized && config.mlKit) "on" else "off"
        return "This app uses Android's accessibility service to bid in the Idle Heroes auction house for you. " +
            "While it is on, it:\n\n" +
            "• takes screenshots of the whole screen to see the game – it only keeps them while Idle Heroes is in front;\n" +
            "• taps and swipes in the game for you;\n" +
            "• types numbers into the game's price fields and, if you saved one, your auction house secondary password " +
            "(only into Idle Heroes);\n" +
            "• listens to the volume keys while the bot runs (emergency stop) – it never blocks or records any key;\n" +
            "• checks which app is in front (from Android's window list), so that it only works inside Idle Heroes – " +
            "it never reads the content of other apps' windows;\n" +
            // Review round 3 (Nov 23): the two other things the service can do.
            "• can lock the screen at the end of a run (e.g. goal reached, end time, budget spent, or a stop because of a " +
            "problem – like pressing the power button), and once if the app was killed in the middle of a run;\n" +
            "• can put an invisible touch shield over the screen during a run, only if you choose it under \"Touching " +
            "the screen\" (stop on touch or pocket mode – off by default). Pocket mode swallows your touches; way out: " +
            "hold the IH button for 2 s, the power button, or volume down 3 times.\n\n" +
            "Google text recognition (Advanced settings → Reading numbers, now $mlKit): if on, numbers the bot cannot " +
            "read itself are also given to Google's text recognition (ML Kit, part of Google Play services, runs on the " +
            "phone); Google Play services may send usage statistics about it to Google. If off, it is not used at all.\n\n" +
            "What is stored on this phone: your settings, the secondary password (encrypted), a log, reports and some " +
            "screenshots of the game (black outside the game and where another app's window lies over it). Reports, " +
            "screenshots and log lines are deleted after 14 days; you can delete them at any time " +
            "under Advanced settings → Reports. " + data + "\n\n" +
            "Please note: this app is unofficial and not made by the game's publisher. Using it may break the game's " +
            "Terms of Service, and your account could be banned. The bot spends your Starry Gems – set an SG budget. " +
            "If you are under 18, only use it with a parent's OK."
    }

    /** "Delete reports, log and screenshots" – only while no run is active, after asking. */
    private fun deleteTapped() {
        if (isRunning()) {
            Toast.makeText(this, "Stop the bot first.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Delete reports, log and screenshots?")
            .setMessage(
                "All saved reports, the flight recorder, the log and the screenshots the bot saved are deleted from this " +
                    "phone. Your settings and rules stay. This cannot be undone.",
            )
            .setPositiveButton("Delete") { _, _ ->
                ReportSender.deleteAll(this) {
                    runOnUiThread {
                        if (!isDestroyed) {
                            Toast.makeText(this, "Reports, log and screenshots deleted.", Toast.LENGTH_SHORT).show()
                            showState()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** The flight recorder only works when reports are on ([Variant.reportsOn]). */
    private fun showFlightRecorder() {
        if (!::flightBox.isInitialized) return
        val on = Variant.reportsOn(this)
        flightBox.isEnabled = on
        flightBox.alpha = if (on) 1f else 0.5f
    }

    /** The first tap asks, the second (within 5 s) turns everything off. */
    private fun turnOffTapped() {
        val service = BotService.instance
        if (service == null) {
            showButton()
            return
        }
        if (!turnOffConfirmation.performTap(System.currentTimeMillis())) {
            turnOffButton.text = if (BotState.session == BotState.Run.RUNNING || BotState.session == BotState.Run.PAUSE) {
                "Tap again: stop bot + turn off completely"
            } else {
                "Tap again: really turn off completely"
            }
            turnOffButton.postDelayed({ showButton() }, 5_100)
            return
        }
        service.switchOffCompletely()
        // The accessibility service turns off in a moment – then refresh the display.
        turnOffButton.postDelayed({
            showSetup()
            showButton()
        }, 2_000)
    }

    /** Which app has been learned as Idle Heroes? */
    private fun showButton() {
        val learned = BotService.instance?.learnedGame ?: GameStore.load(this)
        gameText.text = if (learned != null) {
            "✅ Idle Heroes recognised (app \"$learned\")."
        } else {
            "Idle Heroes not seen yet. The button shows over Idle Heroes from Google Play and over this app."
        }
        forgetButton.visibility = if (learned != null) View.VISIBLE else View.GONE
        val on = BotService.instance != null
        if (!turnOffConfirmation.waits(System.currentTimeMillis())) {
            turnOffButton.text = if (on) "Turn IH off completely" else "IH is completely off"
        }
        turnOffButton.isEnabled = on
    }

    private fun showRules() {
        ruleList.removeAllViews()
        if (config.rules.isEmpty()) ruleList.addView(text("No rule yet – tap \"+ Add rule\" below."))
        config.rules.forEachIndexed { i, rule ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(if (rule.active) 0x2242A5F5 else 0x14808080)
                setPadding(dp(12), dp(10), dp(12), dp(8))
            }
            card.addView(TextView(this).apply {
                text = "${i + 1}.  ${rule.copyTier}: up to ${rule.highestBid} SG" +
                    BuyoutApproval.ruleText(rule.buyoutMax, Variant.BUYOUT_APPROVED, rule.buyoutAboveBid)
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                alpha = if (rule.active) 1f else 0.5f
            })
            val whenText = rule.maxTimeLeftMin?.let { "only the last $it min" } ?: "any time left"
            val buyoutOffNote = if (Variant.BUYOUT_APPROVED && rule.buyoutMax != null && !config.buyout) " · buyout is switched off" else ""
            card.addView(text(
                if (rule.active) "on · filter ${rule.minPrice}–${rule.maxPrice} · $whenText$buyoutOffNote" else "OFF – not searched for",
            ).apply { alpha = 0.8f })
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(smallButton("▲") { move(i, -1) }.apply { isEnabled = i > 0 }, weight(0.7f))
            line.addView(smallButton("▼") { move(i, 1) }.apply { isEnabled = i < config.rules.lastIndex }, weight(0.7f))
            line.addView(smallButton(if (rule.active) "Off" else "On") {
                changeRules { list -> list.set(i, rule.copy(active = !rule.active)) }
            }, weight(1f))
            line.addView(smallButton("Edit") { ruleDialog(i) }, weight(1.2f))
            line.addView(smallButton("Delete") {
                AlertDialog.Builder(this)
                    .setMessage("Delete rule \"${ruleText(rule)}\"?")
                    .setPositiveButton("Delete") { _, _ -> changeRules { it.removeAt(i) } }
                    .setNegativeButton("Cancel", null)
                    .show()
            }, weight(1.3f))
            card.addView(line)
            ruleList.addView(card, distance(top = 6))
        }
    }

    private fun showEnd() {
        endButton.text = "End time: " + (config.endAt?.toString() ?: "none")
    }

    // ---------------- Saving (immediately) ----------------

    private fun saveSettings() {
        if (!::goalField.isInitialized || !::keepOnBox.isInitialized || !::darkBox.isInitialized || !::budgetField.isInitialized ||
            !::buttonBox.isInitialized || !::flightBox.isInitialized || !::powerSavingBox.isInitialized || !::buyoutBox.isInitialized ||
            !::touchedPocketButton.isInitialized || !::touchedStopButton.isInitialized || !::mlKitBox.isInitialized
        ) return
        // SettingsExtra keeps and applies its own settings.
        config = config.copy(
            goalCopies = goalField.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 0,
            sgBudget = budgetField.text.toString().trim().toIntOrNull()?.takeIf { it > 0 },
            screenKeepOn = keepOnBox.isChecked,
            screenDark = darkBox.isChecked,
            powerSaving = powerSavingBox.isChecked,
            buyout = buyoutBox.isChecked,
            buttonOnlyInGame = buttonBox.isChecked,
            touch = when {
                touchedPocketButton.isChecked -> Touch.POCKET
                touchedStopButton.isChecked -> Touch.STOPPING
                else -> Touch.NOTHING
            },
            flightRecorder = flightBox.isChecked,
            mlKit = mlKitBox.isChecked,
        )
        SettingsStore.saveSettings(this, config)
    }

    private fun changeRules(change: (MutableList<SearchRule>) -> Unit) {
        val list = config.rules.toMutableList()
        change(list)
        config = config.copy(rules = list)
        saveSettings()
        showRules()
    }

    private fun move(i: Int, direction: Int) {
        val j = i + direction
        if (j !in config.rules.indices) return
        changeRules { java.util.Collections.swap(it, i, j) }
    }

    private fun ruleDialog(index: Int?) {
        val old = index?.let { config.rules[it] } ?: DEFAULT_RULE
        val selection = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, COPY_TYPES)
            setSelection(COPY_TYPES.indexOf(old.copyTier).coerceAtLeast(0))
        }
        val minField = numberField(old.minPrice.toString())
        val maxField = numberField(old.maxPrice.toString())
        val timeField = numberField(old.maxTimeLeftMin?.toString() ?: "").apply { hint = "empty = any time" }
        val buyoutField = numberField(old.buyoutMax?.toString() ?: "").apply { hint = "empty = no buyout" }
        val aboveBidField = numberField(old.buyoutAboveBid?.toString() ?: "").apply { hint = "empty = any" }
        val activeBox = CheckBox(this).apply { text = "Rule turned on"; textSize = 16f; isChecked = old.active }
        val bodyContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(text("Which copy? (rank)"))
            addView(selection)
            addView(text("Filter left: min price (usually 10)"))
            addView(minField)
            addView(text("Filter right: max price – the bot bids on copies up to this, its bid is at most max price + 1"))
            addView(maxField)
            addView(text("Only bid if the auction ends within … minutes (empty = any time)"))
            addView(timeField)
            // Nov 23: only where the build offers buyout; otherwise the rule's saved max buyout stays as it is.
            if (Variant.BUYOUT_APPROVED) {
                addView(text("Max buyout (SG): buy a copy outright up to this price (empty = no buyout; needs \"Buyout (beta)\")"))
                addView(buyoutField)
                // Dec 1 (owner): "buy out for at most 1 SG above the normal price".
                addView(text("Buy out only if the buyout is at most … SG above the current bid (e.g. 1; empty = any; otherwise the bot bids)"))
                addView(aboveBidField)
            }
            addView(activeBox)
        }
        AlertDialog.Builder(this)
            .setTitle(if (index == null) "New rule" else "Edit rule")
            .setView(ScrollView(this).apply { addView(bodyContent) })
            .setPositiveButton("Save") { _, _ ->
                val newOne = SearchRule(
                    copyTier = selection.selectedItem as String,
                    minPrice = minField.text.toString().toIntOrNull() ?: 0,
                    maxPrice = maxField.text.toString().toIntOrNull() ?: 0,
                    active = activeBox.isChecked,
                    maxTimeLeftMin = timeField.text.toString().trim().takeIf { it.isNotEmpty() }?.toIntOrNull(),
                    buyoutMax = if (Variant.BUYOUT_APPROVED) {
                        buyoutField.text.toString().trim().takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: 0 }
                    } else {
                        old.buyoutMax
                    },
                    buyoutAboveBid = if (Variant.BUYOUT_APPROVED) {
                        aboveBidField.text.toString().trim().takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: -1 }
                    } else {
                        old.buyoutAboveBid
                    },
                )
                if (!newOne.valid) {
                    Toast.makeText(
                        this,
                        "Not saved: the min price must not be above the max price, and the minutes and the max buyout must be greater than 0.",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    changeRules { list -> if (index == null) list.add(newOne) else list.set(index, newOne) }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------------- small building blocks ----------------

    private fun card(title: String, explanation: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(0x14808080)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = distance(top = 14)
        addView(TextView(this@SettingsActivity).apply {
            text = title
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
        })
        addView(text(explanation).apply { alpha = 0.8f; setPadding(0, dp(2), 0, dp(8)) })
    }

    private fun text(t: String) = TextView(this).apply {
        text = t
        textSize = 15f
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun largeButton(t: String, botAction: () -> Unit) = Button(this).apply {
        text = t
        textSize = 16f
        isAllCaps = false
        minHeight = dp(52)
        setOnClickListener { botAction() }
    }

    /** Big coloured button (START / STOP). */
    private fun colorButton(t: String, colorValue: Int, botAction: () -> Unit) = Button(this).apply {
        text = t
        textSize = 22f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFFFFFFFF.toInt())
        background = rounded(colorValue)
        setOnClickListener { botAction() }
    }

    private fun smallButton(t: String, botAction: () -> Unit) = Button(this).apply {
        text = t
        textSize = 14f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(46)
        setPadding(dp(2), 0, dp(2), 0)
        setOnClickListener { botAction() }
    }

    private fun numberField(figure: String) = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        textSize = 18f
        setText(figure)
    }

    private fun weight(g: Float) = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, g)

    private fun distance(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun rounded(colorValue: Int) = GradientDrawable().apply {
        setColor(colorValue)
        cornerRadius = dp(12).toFloat()
    }
}
