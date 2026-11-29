package io.github.hustlebot.ihauctionbot.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import io.github.hustlebot.ihauctionbot.core.ShieldPassthrough
import kotlin.math.abs

/**
 * Pocket mode. A window over the whole screen swallows every touch from outside, so that nothing in the game gets
 * tapped while the phone is in a pocket. The touch-swallowing strips themselves draw nothing; what is visible is a thin
 * coloured frame with a small label in its own window ([frame], see below), which is hidden briefly for every
 * screenshot of the bot – so the recognition never sees it. Dimming is still done only through the brightness.
 *
 * For each gesture of the bot, [BotService] makes it briefly pass-through ([letThrough]) – afterwards it is closed again.
 * The IH button lies in its own window ABOVE it (stays usable). Field test 1.20 ("could not get back into the phone"):
 * unlock = hold the IH button for 2 s (one step, no extra button any more), or the power button, or emergency stop:
 * volume down 3 times (within 2 s) or both volume keys briefly together – see [BotService]. The shield itself remembers
 * nothing: after a restart there is never a shield.
 *
 * Field test 1.30 (Motorola with Android 16: the bot's taps got stuck on the shield): before, a second window was MOVED
 * for the "hole". But Android moves windows with a small movement (animation) – while it runs, the window still takes
 * touches at the old position. Exactly the taps whose hole lay to the right of the previous one landed on the still
 * moving window (1559/584 after 1153/584 twice, 1641/682 after 1356/555); all others got through, and "fully open"
 * (just a switch, nothing moves) worked every time. In the emulator the animations are off – that is why it did not
 * show up there.
 * Now the shield consists of [STRIP_COUNT] fixed, vertical strip windows side by side that are NEVER moved or resized.
 * For a gesture only the strips around its path are switched to pass-through (the same switch as for "fully open").
 * If something does not fit (widths unclear, a tap of the bot still hits the shield), the whole shield becomes
 * briefly pass-through as before. Pass-through only counts once Android has redrawn the windows (two frames) – and
 * never earlier than [ShieldPassthrough.leadMs].
 *
 * While the shield is there, the screen stays on (FLAG_KEEP_SCREEN_ON on the first strip).
 *
 * Review before publishing (Nov 22): the shield is visible – a thin coloured frame around the screen and a small
 * label ("Pocket mode – hold IH 2 s"), in their own window that takes no touches ([frame]). For the bot's own
 * screenshots they are hidden briefly ([hideForPhoto]), like the open IH panel. BotService only puts up a shield
 * once Idle Heroes is confirmed in front.
 */
class PocketShield(
    service: BotService,
    /** A tap of the bot arrived at the shield (exactly at the planned position) – it got stuck there. */
    private val gestureStalled: () -> Unit,
    /** Someone else touched the screen (the touch was swallowed). */
    private val touched: () -> Unit,
) {
    private val ctx: Context = ContextThemeWrapper(service, android.R.style.Theme_DeviceDefault)
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())

    /** Which gestures may pass right now (rules and tests in the core). */
    val passThrough = ShieldPassthrough()

    /** A strip: fixed window from [leftEdge] to [rightEdge] (screen pixels), full height. */
    private class Strip(val shownView: FrameLayout, val params: WindowManager.LayoutParams, val leftEdge: Int, val rightEdge: Int) {
        var present = false
        var openCount = false
    }

    private val strips = ArrayList<Strip>()

    /** Visible frame + label (own window, takes no touches; null = could not be shown – the shield works anyway). */
    private var frame: FrameLayout? = null
    private val frameText = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        val d = service.resources.displayMetrics.density
        setPadding((8 * d).toInt(), (3 * d).toInt(), (8 * d).toInt(), (3 * d).toInt())
    }
    private val frameEdge = (3 * service.resources.displayMetrics.density).toInt().coerceAtLeast(2)

    /** Pocket mode (true) or "a touch stops the bot" – only for the frame's colour and label. */
    private var pocket = true

    /** Is the frame hidden right now for a screenshot of the bot? */
    private var frameGoneForPhoto = false

    /** Screen width the strips were created for. */
    private var widthPx = 0

    var shown = false
        private set

    private enum class Mode { CLOSED, HOLE, FULL }

    private var mode = Mode.CLOSED

    /** Left and right edge of the open area (only in mode HOLE). */
    private var holeLeft = 0
    private var holeRight = 0

    /** Taps of the bot that got stuck on the shield despite the hole – from [HOLE_ERROR_MAX] on only "fully open". */
    private var holeError = 0
    private var holeOff = false
    private var modeReported = false

    /** Counts up on [detach]/[cancelGestures] – a gesture still waiting for two frames is then dropped. */
    private var abortNum = 0

    /** Where the currently open gestures start (number from [ShieldPassthrough.openNow] → points). */
    private val targets = HashMap<Long, List<Pair<Float, Float>>>()

    /**
     * Swallow every touch from outside. Review: only a touch EXACTLY at the position where a gesture of the bot is
     * starting counts as "stuck" – a foreign touch (pocket) does not count.
     */
    @SuppressLint("ClickableViewAccessibility")
    private val touch = View.OnTouchListener { _, e ->
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            if (passThrough.permeable && atTarget(e.rawX, e.rawY)) {
                if (mode == Mode.HOLE && !holeOff && ++holeError >= HOLE_ERROR_MAX) {
                    holeOff = true
                    BotState.log("🎒 Shield: the bot's taps hit the shield next to the hole – from now on the whole shield opens briefly for every gesture")
                }
                gestureStalled()
            } else {
                touched()
            }
        }
        true
    }

    private fun atTarget(x: Float, y: Float): Boolean =
        targets.values.any { points -> points.any { (px, py) -> abs(px - x) <= NEAR_PX && abs(py - y) <= NEAR_PX } }

    private fun stripParams(leftEdge: Int, stripWidth: Int, firstStripe: Boolean) = WindowManager.LayoutParams(
        stripWidth,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (firstStripe) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = leftEdge
        y = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        // Review: no insets for system bars – window position = screen position.
        fitInsetsTypes = 0
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showWindow(): Boolean {
        if (shown) return true
        val b = runCatching { wm.currentWindowMetrics.bounds.width() }.getOrDefault(0)
        strips.clear()
        // Unknown width: a single strip over everything (then there is only "fully open").
        val count = if (b > 0) STRIP_COUNT else 1
        val total = if (b > 0) b else WindowManager.LayoutParams.MATCH_PARENT
        widthPx = b
        for (i in 0 until count) {
            val leftEdge = if (b > 0) i * b / count else 0
            val rightEdge = if (b > 0) (i + 1) * b / count else b
            val w = if (b > 0) rightEdge - leftEdge else total
            val shownView = FrameLayout(ctx).apply {
                setOnTouchListener(touch)
                keepScreenOn = i == 0
            }
            strips += Strip(shownView, stripParams(leftEdge, w, i == 0), leftEdge, rightEdge)
        }
        for (s in strips) {
            val ok = try {
                wm.addView(s.shownView, s.params)
                true
            } catch (e: Exception) {
                BotState.log("Pocket mode: the shield could not be created (${e.message})")
                false
            }
            if (!ok) {
                strips.filter { it.present }.forEach { runCatching { wm.removeView(it.shownView) } }
                strips.clear()
                return false
            }
            s.present = true
        }
        shown = true
        mode = Mode.CLOSED
        showFrame()
        return true
    }

    /** The visible frame + label: its own window over the whole screen that takes no touches (never fatal). */
    private fun showFrame() {
        if (frame != null) return
        val shownView = FrameLayout(ctx)
        (frameText.parent as? android.view.ViewGroup)?.removeView(frameText)
        shownView.addView(frameText, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply { topMargin = frameEdge })
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            fitInsetsTypes = 0
        }
        if (runCatching { wm.addView(shownView, params) }.isSuccess) {
            frame = shownView
            frameGoneForPhoto = false
            paintFrame()
        } else {
            BotState.log("Shield: the visible frame could not be shown (the shield works anyway)")
        }
    }

    private fun paintFrame() {
        val colorValue = if (pocket) COLOR_POCKET else COLOR_STOP
        frameText.text = if (pocket) "Pocket mode – hold IH 2 s" else "Shield – a touch stops the bot"
        frameText.background = GradientDrawable().apply {
            setColor(colorValue)
            cornerRadius = frameEdge * 3f
        }
        frame?.background = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(frameEdge, colorValue)
        }
    }

    /** Pocket mode or "a touch stops the bot": colour and label of the frame. */
    fun hint(pocketOn: Boolean) {
        if (pocket == pocketOn && frame != null) return
        pocket = pocketOn
        paintFrame()
    }

    /**
     * Before a screenshot of the bot: hide the frame and label (like the IH panel). true = they were visible – then
     * wait a moment before the screenshot, and call [showAfterPhoto] afterwards.
     */
    fun hideForPhoto(): Boolean {
        val r = frame ?: return false
        if (frameGoneForPhoto) return false
        r.visibility = View.INVISIBLE
        frameGoneForPhoto = true
        return true
    }

    fun showAfterPhoto() {
        if (!frameGoneForPhoto) return
        frameGoneForPhoto = false
        frame?.visibility = View.VISIBLE
    }

    private fun frameGone(buyoutAmount: Boolean): Boolean {
        val r = frame ?: return true
        frame = null
        frameGoneForPhoto = false
        return runCatching { if (buyoutAmount) wm.removeViewImmediate(r) else wm.removeView(r) }.isSuccess
    }

    fun detach() {
        abortNum++
        main.removeCallbacksAndMessages(null)
        passThrough.forget()
        targets.clear()
        for (s in strips) {
            if (s.present) runCatching { wm.removeView(s.shownView) }
            s.present = false
            s.shownView.keepScreenOn = false
        }
        strips.clear()
        frameGone(buyoutAmount = false)
        shown = false
        mode = Mode.CLOSED
    }

    /**
     * Review (a crash left the shield behind): remove IMMEDIATELY, without going through the main thread's message
     * queue (it no longer runs after a crash). Only call from the main thread. true = all windows are gone.
     */
    fun removeNow(): Boolean {
        var ok = true
        for (s in strips) {
            if (s.present) ok = runCatching { wm.removeViewImmediate(s.shownView) }.isSuccess && ok
            s.present = false
        }
        strips.clear()
        ok = frameGone(buyoutAmount = true) && ok
        shown = false
        return ok
    }

    /**
     * Review: the bot has stopped. Gestures still waiting to pass are dropped, and the shield is closed completely
     * right away (it may stay there for now, see [BotService]).
     */
    fun cancelGestures() {
        abortNum++
        main.removeCallbacksAndMessages(null)
        passThrough.forget()
        targets.clear()
        if (shown) release()
    }

    /**
     * Keep the screen on (while the bot is running) – not after a stop: then it turns off after the normal time,
     * and the shield goes away together with the screen.
     */
    fun screenKeepOn(on: Boolean) {
        val s = strips.firstOrNull() ?: return
        if (!s.present) return
        s.shownView.keepScreenOn = on
        s.params.flags = if (on) {
            s.params.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            s.params.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
        runCatching { wm.updateViewLayout(s.shownView, s.params) }
    }

    /**
     * A gesture of the bot needs to pass: open the shield (only the strips around [area], or fully) and call [gesture]
     * once Android has applied it – at the earliest after [ShieldPassthrough.leadMs] and after two redrawn frames.
     * [gesture] gets "done" (done) – it must be called after the gesture (Android's answer: completed or cancelled,
     * also on errors). After that, the shield is closed again after [ShieldPassthrough.afterRunMs].
     * Emergency: if "done" never comes, it is locked again anyway after [durationMs] + [ShieldPassthrough.EMERGENCY_MS].
     * [startPoints]: where the gesture starts (only there a touch counts as "stuck").
     * [imageWidth]: width of the last screenshot (= the screen the bot taps on), 0 = unknown.
     */
    fun letThrough(
        area: Rect,
        startPoints: List<Pair<Float, Float>>,
        durationMs: Long,
        imageWidth: Int,
        gesture: (finished: () -> Unit) -> Unit,
    ) {
        if (!shown) {
            gesture {}
            return
        }
        val (id, nowOn) = passThrough.openNow()
        targets[id] = startPoints
        if (nowOn) {
            openArea(area, imageWidth)
        } else if (mode == Mode.HOLE && (area.left - HOLE_EDGE_PX < holeLeft || area.right + HOLE_EDGE_PX > holeRight)) {
            // A second gesture outside the open area (should not happen): then fully open.
            openFully()
        }
        val closer = Runnable {
            targets.remove(id)
            if (passThrough.closer(id) && shown) release()
        }
        val leadTime = passThrough.leadMs
        main.postDelayed(closer, leadTime + durationMs + ShieldPassthrough.EMERGENCY_MS)
        val finished = {
            main.removeCallbacks(closer)
            main.postDelayed(closer, passThrough.afterRunMs)
            Unit
        }
        val go = Runnable {
            try {
                gesture(finished)
            } catch (e: Exception) {
                BotState.log("Pocket mode: gesture failed (${e.message})")
                finished()
            }
        }
        // Only once Android has redrawn the windows (two frames), and never earlier than the lead time.
        val start = SystemClock.uptimeMillis()
        val num = abortNum
        afterTwoImages {
            // Cancelled in the meantime or shield gone: the gesture is dropped (as before with the lead time; BotService carries on).
            if (num != abortNum || !shown) return@afterTwoImages
            val rest = (leadTime - (SystemClock.uptimeMillis() - start)).coerceAtLeast(0L)
            main.postDelayed(go, rest)
        }
    }

    /** [proceed] after the frame after next (Choreographer) – in the main thread. */
    private fun afterTwoImages(proceed: () -> Unit) {
        val ch = runCatching { Choreographer.getInstance() }.getOrNull()
        if (ch == null) {
            main.post { proceed() }
            return
        }
        ch.postFrameCallback { ch.postFrameCallback { main.post { proceed() } } }
    }

    /** Open the shield for a gesture: if possible only the strips around [area], otherwise fully. */
    private fun openArea(area: Rect, imageWidth: Int) {
        val current = runCatching { wm.currentWindowMetrics.bounds.width() }.getOrDefault(0)
        val leftEdge = area.left - HOLE_EDGE_PX
        val rightEdge = area.right + HOLE_EDGE_PX
        // Only use the hole if three sources agree on the screen width (strips when created, window now,
        // screenshot).
        val why = when {
            holeOff -> null // already reported
            strips.size < 2 -> "only one strip"
            widthPx <= 0 || current != widthPx || imageWidth <= 0 || abs(widthPx - imageWidth) > 2 ->
                "widths do not match (strips $widthPx / window $current / screenshot $imageWidth)"
            else -> "ok"
        }
        if (!modeReported) {
            modeReported = true
            // Once per shield everything that is needed to recalculate the layout.
            val place = IntArray(2)
            val firstOne = strips.firstOrNull()
            runCatching { firstOne?.shownView?.getLocationOnScreen(place) }
            BotState.log(
                "🎒 Shield: ${strips.size} strips, first at ${place[0]}/${place[1]} " +
                    "${firstOne?.shownView?.width ?: 0}x${firstOne?.shownView?.height ?: 0}, screen $current wide, screenshot $imageWidth wide – " +
                    if (why == "ok") "for gestures only the strips around their path open" else "fully open for gestures ($why)",
            )
        }
        if (why != "ok") {
            openFully()
            return
        }
        // Only flip switches – no window is moved or resized.
        for (s in strips) {
            val openNow = s.rightEdge > leftEdge && s.leftEdge < rightEdge
            if (openNow) setOpen(s, true)
        }
        holeLeft = strips.filter { it.openCount }.minOfOrNull { it.leftEdge } ?: leftEdge
        holeRight = strips.filter { it.openCount }.maxOfOrNull { it.rightEdge } ?: rightEdge
        mode = Mode.HOLE
    }

    /** As before: the whole shield briefly pass-through. */
    private fun openFully() {
        for (s in strips) setOpen(s, true)
        mode = Mode.FULL
    }

    /** Closed again: all strips touchable again. */
    private fun release() {
        for (s in strips) setOpen(s, false)
        mode = Mode.CLOSED
    }

    private fun setOpen(s: Strip, openCount: Boolean) {
        if (!s.present || s.openCount == openCount) return
        s.params.flags = if (openCount) {
            s.params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            s.params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        if (runCatching { wm.updateViewLayout(s.shownView, s.params) }.isSuccess) s.openCount = openCount
    }

    private companion object {
        /** Within this distance (pixels) of the planned position a touch counts as a tap of the bot. */
        const val NEAR_PX = 8f

        /** At least this much (pixels) stays open to the left and right of the gesture's path. */
        const val HOLE_EDGE_PX = 40

        /** This many fixed strips (226 pixels wide each on the test phone). */
        const val STRIP_COUNT = 12

        /** A tap of the bot may get stuck this often despite the hole, then only "fully open". */
        const val HOLE_ERROR_MAX = 2

        /** Frame colours: pocket mode orange, "a touch stops the bot" blue. */
        const val COLOR_POCKET = 0xE6EF6C00.toInt()
        const val COLOR_STOP = 0xE61565C0.toInt()
    }
}
