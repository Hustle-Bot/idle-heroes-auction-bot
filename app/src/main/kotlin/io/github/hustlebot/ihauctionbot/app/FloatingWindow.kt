package io.github.hustlebot.ihauctionbot.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.hustlebot.ihauctionbot.core.DoubleTap
import kotlin.math.abs

/**
 * The floating IH button over the game.
 *
 * Simple to use:
 *  - Collapsed: round button in the colour of the state (green = running, yellow = paused, grey = off).
 *  - Tapping it opens the panel: status in simple words and four big buttons (Start, Pause, Stop, Settings).
 *  - Press and drag moves the button.
 *
 * Field test 1.8 (the open panel covered the left menu): while the bot is running, the panel closes by itself
 * after [AUTO_CLOSE_MS].
 *
 * Version 1.11 (the button floated over every app): when the button is visible is decided by
 * [io.github.hustlebot.ihauctionbot.core.ButtonVisibility] in [BotService]; here it is only shown and hidden ([visibilityState]).
 * When hidden, the window is empty and lets every tap through.
 */
class FloatingWindow(private val service: BotService) {

    private val ctx: Context = ContextThemeWrapper(service, android.R.style.Theme_DeviceDefault)
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val densityScale = service.resources.displayMetrics.density
    private fun dp(figure: Int): Int = (figure * densityScale).toInt()

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        // Bottom left above the purple menu: the bot does not read or tap anything there (the player can move it).
        x = dp(8)
        y = dp(290)
    }

    /**
     * Review ("hold IH for 2 s" was interrupted by the bot's taps): Android cancels a real touch as soon as the bot
     * sends a gesture. That is why the window reports every touch (button AND panel, e.g. "Stop") to [BotService] –
     * while a finger is on it, the bot sends no gesture.
     */
    private val root = object : LinearLayout(ctx) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> service.buttonTouched(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> service.buttonTouched(false)
            }
            return super.dispatchTouchEvent(e)
        }
    }.apply { orientation = LinearLayout.VERTICAL }

    private val button = TextView(ctx).apply {
        text = "IH"
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        background = rounded(COLOR_OFF)
        layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
    }

    private val fieldRect = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        background = GradientDrawable().apply {
            setColor(0xF0202124.toInt())
            cornerRadius = dp(14).toFloat()
        }
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = FrameLayout.LayoutParams(dp(300), FrameLayout.LayoutParams.WRAP_CONTENT)
    }

    /**
     * 1.11 (more buttons in the panel): the panel can scroll, so that the lower buttons can be reached too
     * when it would reach past the bottom edge of the screen. Height limited to the space below the IH button.
     */
    private val scroller = object : ScrollView(ctx) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
        }
    }.apply {
        isVerticalScrollBarEnabled = true
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(6) }
    }

    /** Maximum height of the panel (space below the IH button down to the bottom edge). */
    private var maxHeight = Int.MAX_VALUE / 2

    /**
     * The button had been pushed off the screen (e.g. dragged down in portrait – in the game, in landscape,
     * that position is outside) and could not be reached any more. It now always stays fully on the screen:
     * while dragging, when shown, after rotating and when the app is opened.
     * @return true if the position was changed.
     */
    private fun keepOnScreen(): Boolean {
        val frame = runCatching { wm.currentWindowMetrics.bounds }.getOrNull() ?: return false
        val edge = dp(4)
        val maxX = (frame.width() - dp(54) - edge).coerceAtLeast(edge)
        val maxY = (frame.height() - dp(54) - edge).coerceAtLeast(edge)
        val x = params.x.coerceIn(edge, maxX)
        val y = params.y.coerceIn(edge, maxY)
        if (x == params.x && y == params.y) return false
        params.x = x
        params.y = y
        return true
    }

    /** After rotating or when the app is opened: bring the button back onto the screen if needed. */
    fun screenChanged() {
        if (!shown) return
        if (keepOnScreen()) runCatching { wm.updateViewLayout(root, params) }
        limitScroller()
    }

    /** Emergency (button in the settings): back to the starting position at the bottom left. */
    fun backToCorner() {
        params.x = dp(8)
        params.y = dp(290)
        keepOnScreen()
        if (shown) runCatching { wm.updateViewLayout(root, params) }
        limitScroller()
    }

    /** Recalculate the space below the button (when opening the panel and after moving it). */
    private fun limitScroller() {
        val heightPx = runCatching { wm.currentWindowMetrics.bounds.height() }.getOrNull() ?: return
        val newOne = (heightPx - params.y - dp(54) - dp(6) - dp(8)).coerceAtLeast(dp(160))
        if (newOne != maxHeight) {
            maxHeight = newOne
            scroller.requestLayout()
        }
    }

    private val title = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
    }

    private val status = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 15f
        setPadding(0, dp(4), 0, dp(2))
    }

    private val notice = TextView(ctx).apply {
        setTextColor(0xFFBDBDBD.toInt())
        textSize = 13f
        maxLines = 3
        setPadding(0, dp(2), 0, dp(6))
    }

    /** Notice from the hook [Variant.panelHint] (if any). */
    private val extraHint = TextView(ctx).apply {
        setTextColor(0xFFFFB74D.toInt())
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        visibility = View.GONE
        setPadding(0, 0, 0, dp(6))
    }

    private val startButton = largeButton("▶  Start", 0xFF2E7D32.toInt()) { service.startUp() }
    private val pauseButton = largeButton("❚❚  Pause", 0xFFF9A825.toInt()) { service.togglePause() }
    private val stopButton = largeButton("■  Stop", 0xFFC62828.toInt()) { service.stoppingByHand() }
    private val settingsButton = largeButton("⚙  Settings", 0xFF455A64.toInt()) {
        fieldRect.visibility = View.GONE
        service.openSettings()
    }

    /**
     * "🎒 Pocket mode" – the whole screen is locked while the bot is running (the bot's taps get through).
     * Unlock: hold the IH button for 2 s.
     */
    private val pocketButton = largeButton("🎒  Pocket mode", 0xFF6D4C41.toInt()) {
        val wasOn = BotState.pocketModeWanted
        service.togglePocketMode()
        if (!wasOn && isRunning()) fieldRect.visibility = View.GONE
        refresh()
    }

    /** Error report (log + recent screenshots, never the password) – what happens with it: see [Variant]. */
    private val reportButton = largeButton(Variant.REPORT_BUTTON, 0xFF1565C0.toInt()) { service.sendReport() }

    /**
     * "✕ Hide" in the button grid – puts the IH button away until Idle Heroes is in front again.
     * If the bot is running, it is stopped cleanly first – for that you have to tap twice.
     */
    private val hideConfirmation = DoubleTap(CONFIRM_MS)
    private val hideButton = largeButton("✕  Hide", 0xFF546E7A.toInt()) {
        if (isRunning() && !hideConfirmation.performTap(System.currentTimeMillis())) {
            ask()
            return@largeButton
        }
        hideConfirmation.cancel()
        fieldRect.visibility = View.GONE
        service.hideTheButton()
    }

    /**
     * "Turn IH off completely" – accessibility service off, the button is gone completely. Tap twice (no extra
     * window); if the bot is running, it is stopped cleanly first.
     */
    private val turnOffConfirmation = DoubleTap(CONFIRM_MS)
    private val turnOffButton = largeButton("⏻  Turn IH off completely", 0xFF4E342E.toInt()) {
        if (!turnOffConfirmation.performTap(System.currentTimeMillis())) {
            ask()
            return@largeButton
        }
        service.switchOffCompletely()
    }

    /** Explanation while asking: how to turn it back on. */
    private val turnOffHint = TextView(ctx).apply {
        text = "To turn it back on: phone settings → Accessibility → IH Auction Bot."
        setTextColor(0xFFFFB74D.toInt())
        textSize = 13f
        visibility = View.GONE
        setPadding(0, dp(4), 0, 0)
    }

    /** Is the button put away right now (not visible, lets all taps through)? */
    private var hidden = false

    /** May "Hide" be tapped right now? (Not while a hook holds the button, see [Variant.buttonLock].) */
    private var hideAllowed = true

    private fun isRunning(): Boolean = BotState.session == BotState.Run.RUNNING || BotState.session == BotState.Run.PAUSE

    /** First tap: the button asks "Tap again …"; after [CONFIRM_MS] the normal text is back. */
    private fun ask() {
        // Do not close automatically while asking.
        root.removeCallbacks(autoClose)
        closePlanned = false
        refresh()
        root.postDelayed({ refresh() }, CONFIRM_MS + 100)
    }

    private val tap = TextView(ctx).apply {
        text = "Tap IH = close · press and drag = move"
        setTextColor(0xFF9E9E9E.toInt())
        textSize = 11f
        setPadding(0, dp(8), 0, 0)
    }

    private var shown = false
    private val observer: () -> Unit = { root.post { refresh() } }

    /** Is the automatic closing already scheduled? (Do not reschedule on every step, otherwise it never closes.) */
    private var closePlanned = false
    private val autoClose = Runnable {
        closePlanned = false
        // Even if it is only invisible for the screenshot right now: then it stays closed after the screenshot.
        if (BotState.session == BotState.Run.RUNNING && (fieldRect.visibility == View.VISIBLE || hiddenForPhoto)) {
            hiddenForPhoto = false
            fieldRect.visibility = View.GONE
            refresh()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showWindow() {
        fieldRect.addView(title)
        fieldRect.addView(status)
        fieldRect.addView(notice)
        fieldRect.addView(extraHint)
        fieldRect.addView(line(startButton, pauseButton))
        fieldRect.addView(line(stopButton, settingsButton))
        // Pocket mode.
        fieldRect.addView(pocketButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(4) })
        // "✕ Hide" in the same grid, across the full width.
        fieldRect.addView(hideButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(4) })
        fieldRect.addView(reportButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        // Extra button from the hook [Variant.panelButton] (if any); it can close the panel.
        Variant.panelButton(ctx) { fieldRect.visibility = View.GONE }?.let { fieldRect.addView(it) }
        fieldRect.addView(turnOffButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(8) })
        fieldRect.addView(turnOffHint)
        fieldRect.addView(tap)
        root.addView(button)
        scroller.addView(fieldRect)
        root.addView(scroller)
        limitScroller()

        val threshold = ViewConfiguration.get(ctx).scaledTouchSlop
        button.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var rawPosX = 0f
            private var rawPosY = 0f
            private var moved = false

            /**
             * Review: this touch began in pocket mode. It belongs to it entirely until released – even if pocket mode
             * turns off in the middle after holding for 2 s (otherwise releasing would close the panel again right away).
             */
            private var pocketTouch = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) pocketTouch = service.pocketBlocked()
                // Pocket mode: a normal tap does nothing, neither does moving – only holding for 2 s
                // (without slipping) unlocks (field test 1.20: the second step "Unlock" did not work).
                if (pocketTouch) {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            rawPosX = e.rawX
                            rawPosY = e.rawY
                            service.pocketButtonPressed()
                        }
                        MotionEvent.ACTION_MOVE ->
                            if (abs(e.rawX - rawPosX) > threshold * 3 || abs(e.rawY - rawPosY) > threshold * 3) service.pocketButtonSlipped()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            service.pocketButtonReleased()
                            pocketTouch = false
                        }
                    }
                    return true
                }
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        rawPosX = e.rawX
                        rawPosY = e.rawY
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - rawPosX).toInt()
                        val dy = (e.rawY - rawPosY).toInt()
                        if (abs(dx) > threshold || abs(dy) > threshold) moved = true
                        if (moved) {
                            params.x = startX + dx
                            params.y = startY + dy
                            // Do not allow dragging past the edge of the screen.
                            keepOnScreen()
                            limitScroller()
                            wm.updateViewLayout(root, params)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) {
                        fieldRect.visibility = if (fieldRect.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        if (fieldRect.visibility == View.VISIBLE) {
                            limitScroller()
                            scroller.scrollTo(0, 0)
                        }
                        // Closed or opened: open "Tap again …" questions are over.
                        hideConfirmation.cancel()
                        turnOffConfirmation.cancel()
                        // Newly opened: the time until the automatic closing starts again.
                        root.removeCallbacks(autoClose)
                        closePlanned = false
                        refresh()
                    }
                }
                return true
            }
        })

        keepOnScreen()
        wm.addView(root, params)
        shown = true
        BotState.observe(observer)
        refresh()
    }

    /** Pocket mode safety: is the button registered right now (on the screen)? */
    val isShown: Boolean get() = shown

    /** Is the button visible right now (registered and not put away)? */
    val isVisible: Boolean get() = shown && !hidden

    /**
     * Pocket mode: the shield is its own window and was added AFTER the IH button – otherwise it would lie on top of it.
     * Register the window once more, so that the IH button is on top again.
     * Field test 1.20 ("could not get back into the phone"): the button is then ALWAYS visible and touchable (no matter
     * whether "only in Idle Heroes" or hidden) and on the screen. false = failed – then there must be no shield.
     */
    fun overShield(): Boolean {
        if (!shown) return false
        hidden = false
        hiddenForGesture = false
        root.visibility = View.VISIBLE
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        keepOnScreen()
        runCatching { wm.removeViewImmediate(root) }
        val ok = runCatching { wm.addView(root, params) }
            .onFailure { BotState.log("IH button could not be brought to the front: ${it.message}") }
            .isSuccess
        if (!ok) {
            // No longer registered: treat it that way, so that nobody believes the button is there.
            shown = false
            BotState.forgetState(observer)
        }
        refresh()
        return ok
    }

    /** After unlocking, open the panel (show the status). */
    fun expand() {
        if (!shown || hidden) return
        fieldRect.visibility = View.VISIBLE
        limitScroller()
        scroller.scrollTo(0, 0)
        root.removeCallbacks(autoClose)
        closePlanned = false
        refresh()
    }

    fun detach() {
        if (!shown) return
        root.removeCallbacks(autoClose)
        BotState.forgetState(observer)
        runCatching { wm.removeView(root) }
        shown = false
    }

    /**
     * Show or put away the button. Put away: panel closed, nothing visible, the window lets every tap through
     * (it stays registered – so nothing gets lost). Only changes something when the state changes.
     */
    fun visibilityState(visible: Boolean, hideAllowed: Boolean) {
        val allowedChanged = hideAllowed != this.hideAllowed
        this.hideAllowed = hideAllowed
        if (!shown) return
        if (visible == !hidden) {
            if (allowedChanged) refresh()
            return
        }
        hidden = !visible
        if (hidden) {
            hideConfirmation.cancel()
            turnOffConfirmation.cancel()
            root.removeCallbacks(autoClose)
            closePlanned = false
            hiddenForPhoto = false
            fieldRect.visibility = View.GONE
            root.visibility = View.GONE
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            root.visibility = View.VISIBLE
            // Review: if a gesture of the bot is going over the button right now, it stays pass-through until afterwards.
            if (!hiddenForGesture) params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            // When shown again, make sure it is on the screen (e.g. after rotating to landscape).
            keepOnScreen()
        }
        runCatching { wm.updateViewLayout(root, params) }
        refresh()
    }

    /** Close the panel (after the start, so that it does not cover anything). */
    fun collapse() {
        fieldRect.visibility = View.GONE
        refresh()
    }

    private var hiddenForPhoto = false

    /** Review: is the button letting all taps through right now for a gesture of the bot? */
    private var hiddenForGesture = false

    /**
     * Review ("a tap of the bot must never land on the IH button"): if the path of a gesture ([area], screen pixels)
     * lies on the IH button or the open panel, the window lets all taps through for the gesture (it stays visible –
     * invisible would briefly cancel "keep screen on"). true = made pass-through; call [showAfterGesture] afterwards.
     */
    fun hideForGesture(area: Rect): Boolean {
        if (!shown || hidden || hiddenForGesture) return false
        if (root.width <= 0 || root.height <= 0) return false
        val place = IntArray(2)
        root.getLocationOnScreen(place)
        val edge = dp(8)
        val window = Rect(place[0] - edge, place[1] - edge, place[0] + root.width + edge, place[1] + root.height + edge)
        if (!Rect.intersects(window, area)) return false
        hiddenForGesture = true
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(root, params) }
        return true
    }

    /** After the gesture: button touchable again (unless it is put away completely right now, see [visibilityState]). */
    fun showAfterGesture() {
        if (!hiddenForGesture) return
        hiddenForGesture = false
        if (!shown || hidden) return
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { wm.updateViewLayout(root, params) }
    }

    /** If the panel is open, make it briefly invisible for the screenshot. true = was hidden. */
    fun hideForPhoto(): Boolean {
        if (hidden || fieldRect.visibility != View.VISIBLE) return false
        fieldRect.visibility = View.INVISIBLE
        hiddenForPhoto = true
        return true
    }

    fun showAfterPhoto() {
        if (!hiddenForPhoto) return
        hiddenForPhoto = false
        if (hidden) return
        fieldRect.visibility = View.VISIBLE
    }

    /** Keep the screen on and dim it if wanted, while the bot is running. */
    fun screen(keepOn: Boolean, dark: Boolean) {
        root.keepScreenOn = keepOn
        params.screenBrightness = if (dark) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (shown) runCatching { wm.updateViewLayout(root, params) }
    }

    private fun refresh() {
        val session = BotState.session
        val running = session == BotState.Run.RUNNING || session == BotState.Run.PAUSE
        // In pocket mode the button shows a backpack, the panel stays closed.
        val pocket = BotState.pocketModeActive
        button.text = if (pocket) "🎒" else "IH"
        if (pocket && fieldRect.visibility == View.VISIBLE) fieldRect.visibility = View.GONE
        pocketButton.text = when {
            pocket -> "🎒  Pocket mode is on"
            BotState.pocketModeWanted -> "🎒  Pocket mode at start: on (tap = off)"
            running -> "🎒  Pocket mode on (lock everything)"
            else -> "🎒  Pocket mode on at start"
        }
        title.text = when (session) {
            BotState.Run.RUNNING -> "● Bot is running"
            BotState.Run.PAUSE -> "● Bot is paused"
            BotState.Run.STOPPED -> "● Bot is off"
            BotState.Run.READY -> "● Bot is ready"
        }
        title.setTextColor(
            when (session) {
                BotState.Run.RUNNING -> 0xFF81C784.toInt()
                BotState.Run.PAUSE -> 0xFFFFD54F.toInt()
                else -> 0xFFE0E0E0.toInt()
            },
        )
        status.text = BotState.plainText()
        notice.text = BotState.lastMessage
        notice.visibility = if (BotState.lastMessage.isBlank()) View.GONE else View.VISIBLE
        val hint = Variant.panelHint()
        extraHint.text = hint ?: ""
        extraHint.visibility = if (hint != null && !running) View.VISIBLE else View.GONE
        pauseButton.text = if (session == BotState.Run.PAUSE) "▶  Resume" else "❚❚  Pause"
        setOn(startButton, !running)
        setOn(pauseButton, running)
        setOn(stopButton, running)
        setOn(hideButton, hideAllowed)
        val current = System.currentTimeMillis()
        if (!running) hideConfirmation.cancel()
        hideButton.text = when {
            hideConfirmation.waits(current) -> "Tap again: stop bot + hide"
            running -> "✕  Stop + hide"
            else -> "✕  Hide"
        }
        val turnOffPrompt = turnOffConfirmation.waits(current)
        turnOffButton.text = when {
            turnOffPrompt && running -> "Tap again: stop bot + turn off completely"
            turnOffPrompt -> "Tap again: really turn off completely"
            else -> "⏻  Turn IH off completely"
        }
        turnOffHint.visibility = if (turnOffPrompt) View.VISIBLE else View.GONE
        button.background = rounded(
            when (session) {
                BotState.Run.RUNNING -> COLOR_RUNNING
                BotState.Run.PAUSE -> COLOR_PAUSE
                else -> COLOR_OFF
            },
        )
        // If the bot is running and the panel is open (and not hidden for the screenshot right now): close it soon.
        val asking = hideConfirmation.waits(current) || turnOffPrompt
        if (session == BotState.Run.RUNNING && fieldRect.visibility == View.VISIBLE && !closePlanned && !asking) {
            closePlanned = true
            root.postDelayed(autoClose, AUTO_CLOSE_MS)
        }
    }

    private fun setOn(b: Button, on: Boolean) {
        b.isEnabled = on
        b.alpha = if (on) 1f else 0.35f
    }

    private fun line(leftEdge: View, rightEdge: View) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(leftEdge, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(0, dp(4), dp(4), 0) })
        addView(rightEdge, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(4), dp(4), 0, 0) })
    }

    private fun largeButton(text: String, colorValue: Int, botAction: () -> Unit) = Button(ctx).apply {
        this.text = text
        textSize = 15f
        isAllCaps = false
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(6), 0, dp(6), 0)
        background = GradientDrawable().apply {
            setColor(colorValue)
            cornerRadius = dp(10).toFloat()
        }
        setOnClickListener { botAction() }
    }

    private fun rounded(colorValue: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(colorValue)
        setStroke(dp(2), Color.WHITE)
    }

    private companion object {
        const val COLOR_RUNNING = 0xE62E7D32.toInt() // green
        const val COLOR_PAUSE = 0xE6F9A825.toInt() // yellow
        const val COLOR_OFF = 0xCC757575.toInt() // grey

        /** The panel stays open this long while the bot is running. */
        const val AUTO_CLOSE_MS = 8_000L

        /** A button showing "Tap again …" waits this long for the second tap. */
        const val CONFIRM_MS = 5_000L
    }
}
