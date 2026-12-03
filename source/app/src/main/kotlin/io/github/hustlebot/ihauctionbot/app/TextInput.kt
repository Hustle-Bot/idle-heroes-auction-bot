package io.github.hustlebot.ihauctionbot.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.graphics.Rect
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.hustlebot.ihauctionbot.core.Spot
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secret values, ONLY on the phone (own file "secret", not in the backup, never in the log).
 * Auction house secondary password ("Enter Secondary Password").
 *
 * The password is stored encrypted (AES/GCM) with a key from the Android Keystore that never leaves the phone's
 * secure hardware. A password saved by an older version in plain text is encrypted once and the plain value deleted.
 */
object Secret {
    private const val FILE = "secret" // own file, excluded in res/xml/backup_rules*.xml
    private const val SECONDARY_PASSWORD = "secondaryPassword" // old: plain text (only read once to migrate it)
    private const val SECONDARY_PASSWORD_ENCRYPTED = "secondaryPasswordEncrypted"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "ih_secondaryPassword"
    private const val ALGORITHM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    private val lock = Any()

    /** Is a secondary password saved? (Without decrypting it – cheap, for every step of the bot.) */
    fun hasSecondaryPassword(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return !p.getString(SECONDARY_PASSWORD_ENCRYPTED, null).isNullOrEmpty() || !p.getString(SECONDARY_PASSWORD, null).isNullOrEmpty()
    }

    /** Encrypts a password saved in plain text by an older version (once; called when the service starts). */
    fun migrate(ctx: Context) = synchronized(lock) {
        val old = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(SECONDARY_PASSWORD, null)
        if (!old.isNullOrEmpty()) save(ctx, old, migration = true)
    }

    /** The secondary password, or null (none saved, or it can no longer be decrypted). Never log the result. */
    fun secondaryPassword(ctx: Context): String? = synchronized(lock) {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val old = p.getString(SECONDARY_PASSWORD, null)
        if (!old.isNullOrEmpty()) {
            // Migration: encrypt the plain value once, then delete it.
            save(ctx, old, migration = true)
            return old
        }
        val saved = p.getString(SECONDARY_PASSWORD_ENCRYPTED, null)?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { decrypt(saved) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun setSecondaryPassword(ctx: Context, figure: String?) = synchronized(lock) {
        if (figure.isNullOrEmpty()) {
            ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(SECONDARY_PASSWORD).remove(SECONDARY_PASSWORD_ENCRYPTED).apply()
        } else {
            save(ctx, figure)
        }
    }

    /**
     * Encrypts and saves; an old plain value is removed in the same step. If encrypting fails (no Keystore), a new
     * password is not saved at all, and an old plain one stays until encrypting works (so it is not lost).
     */
    private fun save(ctx: Context, figure: String, migration: Boolean = false) {
        val encrypted = runCatching { encrypt(figure) }.getOrNull()
        val e = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        when {
            encrypted != null -> e.putString(SECONDARY_PASSWORD_ENCRYPTED, encrypted).remove(SECONDARY_PASSWORD)
            migration -> return
            else -> e.remove(SECONDARY_PASSWORD_ENCRYPTED).remove(SECONDARY_PASSWORD)
        }
        e.apply()
    }

    /** The AES key in the Android Keystore (created on first use; it cannot be read out). */
    private fun lookupKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    /** IV (12 bytes, chosen by the Keystore) + ciphertext with GCM tag, as Base64. */
    private fun encrypt(text: String): String {
        val c = Cipher.getInstance(ALGORITHM)
        c.init(Cipher.ENCRYPT_MODE, lookupKey())
        val iv = c.iv
        require(iv.size == IV_BYTES)
        return Base64.encodeToString(iv + c.doFinal(text.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decrypt(saved: String): String {
        val data = Base64.decode(saved, Base64.NO_WRAP)
        require(data.size > IV_BYTES)
        val c = Cipher.getInstance(ALGORITHM)
        c.init(Cipher.DECRYPT_MODE, lookupKey(), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
        return String(c.doFinal(data, IV_BYTES, data.size - IV_BYTES), Charsets.UTF_8)
    }
}

/**
 * The state of a run that survives a crash/restart of the app (SG budget).
 * A run begins with "Start" and ends with "Stop" or a stop condition. If the app is
 * killed in the middle of a run, the next "Start" continues with the same starting SG.
 */
object RunStore {
    // Review before publishing (Nov 22): not in the backup (res/xml/backup_rules*.xml) – a restored "run active" would lock
    // the screen on another phone.
    private const val FILE = "run"

    fun openRunStartSg(ctx: Context): Int? {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return if (p.getBoolean("active", false)) p.getInt("startSg", -1).takeIf { it >= 0 } else null
    }

    fun started(ctx: Context, startSg: Int?) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("active", true)
            .putInt("startSg", startSg ?: -1)
            .putBoolean(RESTART_REPORTED, false)
            .putLong(LAST_STEP, System.currentTimeMillis())
            .apply()
    }

    /**
     * Review before publishing (Nov 22): when the bot last made a step (System.currentTimeMillis; the app saves it at
     * most every 20 s). After a crash or an update the screen is only locked if this was less than 2 minutes ago.
     */
    fun rememberStep(ctx: Context, at: Long) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putLong(LAST_STEP, at).apply()
    }

    fun lastStep(ctx: Context): Long = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(LAST_STEP, 0L)

    private const val LAST_STEP = "lastStep"

    /**
     * Review: the accessibility service reconnects although a run was not ended with Stop – the app crashed in the
     * middle of a run or was killed by Android. true = that is the case now (once per run; after that only again after
     * the next start). The starting SG stays saved (the SG budget keeps counting, as before).
     */
    fun restartWithOpenRun(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!p.getBoolean("active", false) || p.getBoolean(RESTART_REPORTED, false)) return false
        p.edit().putBoolean(RESTART_REPORTED, true).apply()
        return true
    }

    /**
     * Review: the accessibility service was shut down properly (e.g. turned off in the phone settings) while a run
     * was open – that is not a crash, so do not lock the screen when it reconnects.
     */
    fun dontReportRestart(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(RESTART_REPORTED, true).apply()
    }

    private const val RESTART_REPORTED = "restartReported"

    fun rememberStartSg(ctx: Context, startSg: Int) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt("startSg", startSg).apply()
    }

    fun ended(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

/**
 * Writes text into an input field of the game (price fields in the filter, secondary password).
 *
 * How: the field has already been tapped (the keyboard opens). Then look for the focused, editable field
 * (also in other windows, e.g. the input field above the keyboard), set the text,
 * send "Done" and close the keyboard. The result (worked yes/no) goes to [finished].
 * The text itself is never written to the log.
 *
 * Review ("the secondary password must never end up in another app"): ONLY fields of Idle Heroes count
 * ([gamePackages]). For the secondary password ([writeOut] with password = true) only a focused field or a password field.
 * If there is none, the input fails (the bot then reports "Secondary password could not be entered").
 * Review before publishing (Nov 22): only the allowed game apps (allow-list of the accessibility config) – never "the
 * app that is in front".
 * Privacy review, round 2 (Nov 23): only windows known to be the game's ([isGameWindow], learned from the game's own
 * events) are read at all – no other app's window is ever asked for its content, not even for its app name.
 */
class TextInput(
    private val service: AccessibilityService,
    private val main: Handler,
    /** Package names of Idle Heroes (allow-list); empty → no input. */
    private val gamePackages: () -> Set<String>,
    /** Is the window with this id one of the game's? Only those windows are read. */
    private val isGameWindow: (Int) -> Boolean,
) {

    /**
     * [stillAllowed]: asked right before writing; false (bot stopped or paused) =
     * write nothing, confirm nothing.
     */
    fun writeOut(
        text: String,
        verify: Boolean,
        password: Boolean = false,
        stillAllowed: () -> Boolean = { true },
        tapped: Spot? = null,
        finished: (Boolean) -> Unit,
    ) {
        // Wait briefly until the field has the focus after the tap.
        // Speed: shorter than before (700 ms) – if the field comes later, it is searched again.
        // Review: the bot only calls this once the tap on the field is really finished.
        main.postDelayed({ attempt(text, verify, password, stillAllowed, tapped, 0, finished) }, 450)
    }

    private fun attempt(
        text: String,
        verify: Boolean,
        password: Boolean,
        stillAllowed: () -> Boolean,
        tapped: Spot?,
        round: Int,
        finished: (Boolean) -> Unit,
    ) {
        if (!stillAllowed()) {
            keyboardClose { finished(false) }
            return
        }
        val fieldRect = find(password, tapped)
        if (fieldRect == null) {
            // Dec 1 (BlueStacks test): the game's input field for the secondary password came about 1.3 s after the tap –
            // the bot had given up at the same moment (3 retries, ~1.4 s) and stopped the run. Now up to ~3 s.
            if (round < SEARCH_ROUNDS) {
                main.postDelayed({ attempt(text, verify, password, stillAllowed, tapped, round + 1, finished) }, 300)
            } else {
                BotState.log(whyNone ?: "No input field of Idle Heroes found – text input does not work here")
                keyboardClose { finished(false) }
            }
            return
        }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        val wasSet = runCatching { fieldRect.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
        val readValue = runCatching { fieldRect.refresh(); fieldRect.text?.toString() }.getOrNull()
        // For passwords the field often shows dots – then only trust "set".
        val ok = wasSet && (!verify || readValue == null || readValue == text)
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching { fieldRect.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }
        }
        main.postDelayed({ keyboardClose { finished(ok) } }, 200)
    }

    /** Why [find] returned no field last time (for the log), null = none found. */
    private var whyNone: String? = null

    /**
     * The focused, editable field of Idle Heroes – first via the focus, otherwise search the game's windows (only windows
     * known to be the game's, see [isGameWindow]).
     * [password]: only a focused field or a password field (never "any" field).
     *
     * Field test 1.30 (the tap on the max price field did not arrive, the max price ended up in the still focused
     * min price field): [tapped] = where the bot just tapped (screen pixels). If the game's fields have a real size,
     * only the field closest to the tap is written to (at most [NEAR_PX] away) – and only if no OTHER field has the
     * focus right now. Otherwise: no field (the input fails, the core then checks by itself). Without real sizes
     * (invisible input field) the focused field, as before.
     */
    private fun find(password: Boolean, tapped: Spot?): AccessibilityNodeInfo? {
        whyNone = null
        val games = runCatching { gamePackages() }.getOrNull().orEmpty().filter { it.isNotBlank() }.toSet()
        if (games.isEmpty()) return null
        fun fromGame(k: AccessibilityNodeInfo): Boolean = k.packageName?.toString() in games
        fun allowed(k: AccessibilityNodeInfo): Boolean = k.isEditable && fromGame(k) && (!password || k.isFocused || k.isPassword)
        // Review round 2 (Nov 23): only the game's windows (known from its own events) – their root is asked, no other
        // window's (before: every window's root and the active window, whatever app it was). The focused one first.
        val gameWindow = runCatching { service.windows }.getOrNull().orEmpty()
            .filter { isGameWindow(it.id) }
            .sortedByDescending { it.isFocused }
        // Dec 1 (BlueStacks test): the service only gets window events, so cached nodes can show an old focus (the log
        // said "another field still has the focus" while the cursor blinked in the password field) – read them fresh.
        val roots = gameWindow.mapNotNull { w -> runCatching { w.root }.getOrNull()?.also { refreshed(it) } }.filter { fromGame(it) }
        val focus = roots.firstNotNullOfOrNull { w ->
            runCatching { w.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.also { refreshed(it) }?.takeIf { it.isEditable && fromGame(it) }
        }
        val fields = ArrayList<AccessibilityNodeInfo>()
        focus?.let { fields += it }
        for (w in roots) {
            val waitQueue = ArrayDeque<AccessibilityNodeInfo>().apply { add(w) }
            var n = 0
            while (waitQueue.isNotEmpty() && n < 500) {
                val k = waitQueue.removeFirst()
                refreshed(k)
                n++
                if (allowed(k) && fields.none { it == k }) fields += k
                for (i in 0 until k.childCount) k.getChild(i)?.let { waitQueue.add(it) }
            }
        }
        val matching = fields.filter { allowed(it) }
        if (matching.isEmpty()) return null
        // Check before 1.31: in the secondary password window there is exactly ONE field – then it is the right one, even
        // if the game reports it somewhere other than the tap (e.g. because the view slides up for the keyboard). Otherwise
        // the bot would stop at every password window. (Only fields of the game, focused or password fields – see above.)
        if (password && matching.size == 1) return matching[0]
        // Dec 1 (BlueStacks test): next to the password field the game has a hidden full-width input field at the top that may hold
        // the focus. Exactly one real password field of the game = the right one for the password.
        if (password) matching.filter { it.isPassword }.singleOrNull()?.let { return it }
        if (tapped != null) {
            val withSize = matching.mapNotNull { k ->
                val r = Rect()
                runCatching { k.getBoundsInScreen(r) }
                if (r.width() >= MIN_WIDTH_PX && r.height() >= MIN_HEIGHT_PX) k to r else null
            }
            if (withSize.isNotEmpty()) {
                val (goal, frame) = withSize.minBy { (_, r) -> distance(r, tapped) }
                if (distance(frame, tapped) > NEAR_PX) {
                    whyNone = "No input field under the tap (${tapped.x}/${tapped.y}; nearest field at " +
                        "${frame.left}/${frame.top}–${frame.right}/${frame.bottom}) – nothing written"
                    return null
                }
                val otherFocused = withSize.any { (k, _) -> k.isFocused && k != goal }
                if (otherFocused) {
                    whyNone = "Another field still has the focus (the tap probably did not arrive) – nothing written"
                    return null
                }
                return goal
            }
        }
        // Without a tap position or without real field sizes: as before – the focused field, otherwise the first match.
        return focus?.takeIf { allowed(it) } ?: matching.firstOrNull { it.isFocused }
            ?: matching.firstOrNull { !password || it.isPassword }
    }

    /** Re-reads the node from the game (not from the cache) – focus, password flag and position as they are now. */
    private fun refreshed(k: AccessibilityNodeInfo) {
        runCatching { k.refresh() }
    }

    /** Distance (pixels) from [p] to the rectangle [r] – 0 if [p] is inside. */
    private fun distance(r: Rect, p: Spot): Int {
        val dx = maxOf(r.left - p.x, 0, p.x - r.right)
        val dy = maxOf(r.top - p.y, 0, p.y - r.bottom)
        return maxOf(dx, dy)
    }

    private companion object {
        /** The tap may be this far (pixels) from the field. Min and max price are ~400 px apart. */
        const val NEAR_PX = 120

        /** Dec 1: retries (300 ms apart, after 450 ms) while the game's input field has not appeared yet – about 3 s. */
        const val SEARCH_ROUNDS = 9

        /** Smaller than this, a field has no "real" size (some games use an invisible input field). */
        const val MIN_WIDTH_PX = 20
        const val MIN_HEIGHT_PX = 10
    }

    /** Close the keyboard (if open), then continue. */
    private fun keyboardClose(proceed: () -> Unit) {
        val openCount = runCatching { service.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }.getOrDefault(false)
        if (!openCount) {
            proceed()
            return
        }
        val controller = service.softKeyboardController
        controller.setShowMode(AccessibilityService.SHOW_MODE_HIDDEN)
        main.postDelayed({
            controller.setShowMode(AccessibilityService.SHOW_MODE_AUTO)
            proceed()
        }, 350)
    }
}
