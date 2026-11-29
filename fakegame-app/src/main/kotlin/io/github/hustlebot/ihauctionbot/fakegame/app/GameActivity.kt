package io.github.hustlebot.ihauctionbot.fakegame.app

import android.app.Activity
import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import io.github.hustlebot.ihauctionbot.fakegame.Atlas
import io.github.hustlebot.ihauctionbot.fakegame.Images
import io.github.hustlebot.ihauctionbot.fakegame.ImageBuilder
import io.github.hustlebot.ihauctionbot.fakegame.Game
import io.github.hustlebot.ihauctionbot.fakegame.GameSetting
import io.github.hustlebot.ihauctionbot.core.image.Image
import java.io.File
import java.io.FileWriter
import java.util.concurrent.Executors
import kotlin.math.abs

/** The real test images from the assets (JPG) as a [Image]. */
class AssetImages(private val assets: AssetManager) : Images {
    override fun loadImage(name: String): Image {
        val file = if ('.' in name) name else "$name.jpg"
        val bmp = assets.open(file).use { BitmapFactory.decodeStream(it) } ?: error("Image $name missing")
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val b = Image(bmp.width, bmp.height, px)
        bmp.recycle()
        return b
    }
}

/**
 * Nov 11: fake game in the emulator – shows the images of the [Game] fake game full screen (landscape) and passes
 * taps/swipes on to it. The price fields in the filter are real input fields (so that the bot's text input
 * is really tested). Everything that happens is written to files/fakegame.log (adb: run-as … cat files/fakegame.log).
 *
 * Start (adb): am start -n io.github.hustlebot.ihauctionbot.fakegame/io.github.hustlebot.ihauctionbot.fakegame.app.GameActivity
 *   --ei limit 12 --ei start 9 --ez crossForeign false
 */
class GameActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var game: Game? = null
    private lateinit var shownView: GameView
    /** Real input fields: 0/1 = price fields in the filter, 2 = secondary password. */
    private val fields = arrayOfNulls<EditText>(3)
    private var log: FileWriter? = null
    private var lastView: Game.ViewKind? = null
    private var settingText = false

    private val painter = object : Runnable {
        override fun run() {
            repaint()
            main.postDelayed(this, PAINT_GAP_MS)
        }
    }

    private val state = object : Runnable {
        override fun run() {
            game?.let { s ->
                val t = System.currentTimeMillis()
                runCatching {
                    File(filesDir, "state.txt").writeText(
                        "bids=${s.bids}\nnachgebote=${s.rebids}\nweggedrueckt=${s.dismissed}\nlimit7=${s.limitMessages}\n" +
                            "forbidden=${s.forbidden}\ngewonnen=${s.won}\neintraege=${s.records(t)}\nansicht=${s.shownView}\n",
                    )
                }
            }
            main.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // Draw up to all edges (like the game) – otherwise the image does not match the bot's screenshot.
        window.setDecorFitsSystemWindows(false)
        val config = GameSetting(
            limit = intent.getIntExtra("limit", 50),
            startEntries = intent.getIntExtra("start", 0),
            outbidEveryMs = intent.getLongExtra("outbid", 25_000L),
            loadingEveryNthBid = intent.getIntExtra("loading", 5),
            crossOpensWindow = intent.getBooleanExtra("crossForeign", false),
            password = intent.getStringExtra("password"),
            confirmEveryNth = intent.getIntExtra("confirm", 0),
        )
        val file = File(filesDir, "fakegame.log")
        file.delete()
        log = FileWriter(file, true)
        writeOut("START fake game $config")

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        shownView = GameView(this)
        shownView.sizeReported = { writeOut(it) }
        root.addView(shownView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        for (i in 0..2) {
            val fieldRect = EditText(this).apply {
                inputType = if (i == 2) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD else InputType.TYPE_CLASS_NUMBER
                isSingleLine = true
                setBackgroundColor(Color.WHITE)
                setTextColor(0xFF3A2A20.toInt())
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                letterSpacing = 0.2f
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 30f)
                setPadding(12, 0, 4, 0)
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                visibility = View.GONE
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun afterTextChanged(s: Editable?) {
                        if (!settingText) {
                            game?.setFieldText(if (i == 2) Game.FIELD_PASSWORD else i, s?.toString() ?: "", System.currentTimeMillis())
                        }
                    }
                })
            }
            fields[i] = fieldRect
            root.addView(fieldRect, FrameLayout.LayoutParams(10, 10))
        }
        setContentView(root)
        fullscreen()

        // Load the pieces from the real screenshots (takes a few seconds).
        worker.execute {
            try {
                val images = AssetImages(assets)
                val atlas = Atlas(images)
                val foreign = images.loadImage("transactions")
                main.post {
                    val s = Game(ImageBuilder(atlas), config, System.currentTimeMillis(), foreign)
                    s.logger = { writeOut(it) }
                    game = s
                    writeOut("READY")
                    repaint()
                }
            } catch (e: Throwable) {
                writeOut("ERROR while loading: $e")
                Log.e(TAG, "Loading", e)
            }
        }
        main.post(painter)
        main.post(state)
    }

    private fun fullscreen() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) fullscreen()
    }

    /**
     * "Back" never closes the fake game (the game does not simply do that either). The test only presses "Back" to remove a
     * "System UI isn't responding" window of the slow emulator – if it hits the fake game, it shows up in the log.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            writeOut("BACK (nothing happens)")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        runCatching { log?.close() }
        super.onDestroy()
    }

    private fun repaint() {
        val s = game ?: return
        val current = System.currentTimeMillis()
        val b = try {
            s.picture(current, filterSelfPaint = false)
        } catch (e: Throwable) {
            writeOut("ERROR while drawing: $e")
            return
        }
        shownView.show(b)
        // Price fields only in the filter window, password field only in the secondary password window (at that spot in the image).
        val loading = s.loading(current)
        val inFilter = s.shownView == Game.ViewKind.FILTER && !loading
        val inPassword = s.shownView == Game.ViewKind.PASSWORD && !loading
        if (s.shownView != lastView) {
            settingText = true
            when (s.shownView) {
                Game.ViewKind.FILTER -> {
                    fields[0]?.setText(s.filterText[0])
                    fields[1]?.setText(s.filterText[1])
                }
                Game.ViewKind.PASSWORD -> fields[2]?.setText("")
                else -> fields.forEach { it?.clearFocus() }
            }
            settingText = false
            lastView = s.shownView
        }
        listOf(ImageBuilder.FILTER_MIN, ImageBuilder.FILTER_MAX, ImageBuilder.PASSWORD_FIELD).forEachIndexed { i, r ->
            val f = fields[i] ?: return@forEachIndexed
            val visible = if (i == 2) inPassword else inFilter
            f.visibility = if (visible) View.VISIBLE else View.GONE
            if (visible && shownView.width > 0) {
                val lp = f.layoutParams as FrameLayout.LayoutParams
                val (dw, dh) = shownView.screen()
                val place = shownView.placeOnScreen()
                val x0 = r.x0 * dw / 2712 - place[0]
                val y0 = r.y0 * dh / 1220 - place[1]
                val w = (r.x1 - r.x0) * dw / 2712
                val h = (r.y1 - r.y0) * dh / 1220
                if (lp.leftMargin != x0 || lp.topMargin != y0 || lp.width != w || lp.height != h) {
                    lp.leftMargin = x0
                    lp.topMargin = y0
                    lp.width = w
                    lp.height = h
                    f.layoutParams = lp
                }
            }
        }
    }

    /** Tap or swipe (reference pixels) to the fake game. */
    fun input(x0: Int, y0: Int, x1: Int, y1: Int) {
        val s = game ?: return
        val current = System.currentTimeMillis()
        if (abs(x1 - x0) < SWIPE_MIN && abs(y1 - y0) < SWIPE_MIN) s.performTap(x0, y0, current) else s.swipe(y0, y1, current)
        repaint()
    }

    private fun writeOut(text: String) {
        Log.i(TAG, text)
        runCatching {
            log?.write(if (text.firstOrNull()?.isDigit() == true) "$text\n" else "${System.currentTimeMillis()} $text\n")
            log?.flush()
        }
    }

    /**
     * Shows the image over the WHOLE screen and reports touches (in reference pixels 2712 × 1220). The calculation
     * uses the screen, not the size of the view: if Android leaves room e.g. for the navigation bar,
     * image and tap positions still match the bot's screenshot (bug in the first emulator run).
     */
    class GameView(ctx: Context) : View(ctx) {
        private var bitmap: Bitmap? = null
        private val brush = Paint(Paint.FILTER_BITMAP_FLAG)
        private var startX = 0
        private var startY = 0
        private val place = IntArray(2)
        var sizeReported: ((String) -> Unit)? = null

        /** Width × height of the whole screen (as in the screenshot). */
        fun screen(): Pair<Int, Int> {
            val r = (context as Activity).windowManager.maximumWindowMetrics.bounds
            return r.width().coerceAtLeast(1) to r.height().coerceAtLeast(1)
        }

        fun placeOnScreen(): IntArray {
            getLocationOnScreen(place)
            return place
        }

        override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
            super.onSizeChanged(w, h, oldW, oldH)
            val (dw, dh) = screen()
            post { sizeReported?.invoke("SIZE view ${w}x$h at ${placeOnScreen().joinToString(",")}, screen ${dw}x$dh") }
        }

        fun show(b: Image) {
            val bm = bitmap?.takeIf { it.width == b.widthPx && it.height == b.heightPx }
                ?: Bitmap.createBitmap(b.widthPx, b.heightPx, Bitmap.Config.ARGB_8888).also { bitmap = it }
            bm.setPixels(b.pixel, 0, b.widthPx, 0, 0, b.widthPx, b.heightPx)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val bm = bitmap ?: return
            val (dw, dh) = screen()
            val o = placeOnScreen()
            canvas.drawBitmap(bm, Rect(0, 0, bm.width, bm.height), Rect(-o[0], -o[1], dw - o[0], dh - o[1]), brush)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val (dw, dh) = screen()
            val x = (e.rawX * 2712 / dw).toInt()
            val y = (e.rawY * 1220 / dh).toInt()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = x
                    startY = y
                }
                MotionEvent.ACTION_UP -> (context as? GameActivity)?.input(startX, startY, x, y)
            }
            return true
        }
    }

    companion object {
        const val TAG = "FakeGame"
        const val PAINT_GAP_MS = 300L
        const val SWIPE_MIN = 30
    }
}
