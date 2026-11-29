package io.github.hustlebot.ihauctionbot.core

/**
 * Nov 11: pocket mode – the bot runs unattended in a backpack. A transparent shield over the whole
 * screen swallows every touch from outside (the bot's taps still get through, see the app).
 *
 * Unlocking takes TWO steps, so that no touch in the pocket can manage it:
 *  1. hold the IH button for [holdMs] (without slipping),
 *  2. then tap the big "Unlock" button within [confirmMs].
 * If step 2 does not come in time, everything is locked again. A normal tap on the IH button does nothing.
 *
 * Times in milliseconds (e.g. System.currentTimeMillis()). The app calls [inspect] after [holdMs] and after
 * [confirmMs], so that the "Unlock" button appears and disappears on time.
 */
class PocketLock(val holdMs: Long = HOLD_MS, val confirmMs: Long = CONFIRM_MS) {

    enum class State {
        /** Pocket mode off – everything as usual. */
        OFF,

        /** Locked – touches are swallowed, the IH button opens nothing. */
        BLOCKED,

        /** The IH button is being held right now (not yet for [holdMs]). */
        HOLDS,

        /** Held long enough – now the "Unlock" button is visible (for at most [confirmMs]). */
        ASKING,
    }

    var condition: State = State.OFF
        private set

    private var holdingSince = 0L
    private var askingSince = 0L

    /** Is pocket mode on (locked, no matter in which step)? */
    val on: Boolean get() = condition != State.OFF

    fun switchOn() {
        condition = State.BLOCKED
    }

    fun turnOff() {
        condition = State.OFF
    }

    /** Finger on the IH button. */
    fun buttonPressed(current: Long) {
        inspect(current)
        if (condition == State.BLOCKED) {
            condition = State.HOLDS
            holdingSince = current
        }
    }

    /** The finger slipped on the IH button – that does not count as holding. */
    fun buttonSlipped(current: Long) {
        inspect(current)
        if (condition == State.HOLDS) condition = State.BLOCKED
    }

    /** Finger lifted from the IH button. Held too briefly → stays locked. */
    fun buttonReleased(current: Long) {
        inspect(current)
        if (condition == State.HOLDS) condition = State.BLOCKED
    }

    /** Check the times: held long enough → [State.ASKING]; not confirmed for too long → [State.BLOCKED] again. */
    fun inspect(current: Long): State {
        if (condition == State.HOLDS && current - holdingSince >= holdMs) {
            condition = State.ASKING
            askingSince = current
        }
        if (condition == State.ASKING && current - askingSince > confirmMs) condition = State.BLOCKED
        return condition
    }

    /** Should the big "Unlock" button be visible right now? */
    fun showsUnlock(current: Long): Boolean = inspect(current) == State.ASKING

    /** "Unlock" tapped. true = unlocked now (pocket mode off); otherwise everything stays as it is. */
    fun unlockTapped(current: Long): Boolean {
        if (inspect(current) != State.ASKING) return false
        condition = State.OFF
        return true
    }

    companion object {
        /** Nov 11: hold the IH button for 3 seconds … */
        const val HOLD_MS = 3_000L

        /** … then tap "Unlock" within 5 seconds. */
        const val CONFIRM_MS = 5_000L
    }
}

/**
 * Nov 11 (pocket mode): for each gesture of the bot the shield is made passable for a moment – first wait [leadMs]
 * (until Android has really made the window passable), then the gesture, then lock again. Several gestures
 * can overlap (e.g. swipe + hold still); the shield is locked only when ALL of them are done.
 *
 * If a touch still arrives at the shield while a gesture should go through, it got stuck there: then the
 * lead time gets longer. If that happens [MAX_SWALLOWED] times, the bot's taps are not getting through – the app
 * stops the bot (better to stop than to keep running blind).
 */
class ShieldPassthrough {
    private var next = 1L
    private val ongoing = HashSet<Long>()

    var leadMs: Long = START_LEAD_MS
        private set

    /**
     * Nov 12 (field test 1.30 on Android 16 and emulator run 15: taps got stuck on the shield, even when it was fully
     * open, and a longer lead time did not help): Android reports "gesture done" before the touch has reached the
     * window – if the shield was already closed again by then, the tap landed on it. The shield stays passable this
     * long after the report; if a tap still gets stuck, longer.
     */
    var afterRunMs: Long = START_TRAILING_MS
        private set

    var swallowed: Int = 0
        private set

    /** Is the shield open for the bot's gestures right now? */
    val permeable: Boolean get() = ongoing.isNotEmpty()

    /** A gesture starts. Result: its number and whether the shield must be made passable NOW. */
    fun openNow(): Pair<Long, Boolean> {
        val id = next++
        ongoing += id
        return id to (ongoing.size == 1)
    }

    /** Gesture done (or emergency time over). true = the shield must lock again NOW. Calling it twice does no harm. */
    fun closer(id: Long): Boolean = ongoing.remove(id) && ongoing.isEmpty()

    /** A touch arrived at the shield while a gesture should go through. true = too often – stop the bot. */
    fun swallowed(): Boolean {
        swallowed++
        leadMs = (leadMs * 2).coerceAtMost(MAX_LEAD_MS)
        afterRunMs = (afterRunMs * 2).coerceAtMost(MAX_TRAILING_MS)
        return swallowed >= MAX_SWALLOWED
    }

    /** Shield gone (pocket mode off): nothing open any more. */
    fun forget() {
        ongoing.clear()
    }

    companion object {
        const val START_LEAD_MS = 60L
        const val MAX_LEAD_MS = 400L

        /** Keep it passable this long after the gesture (Nov 11: "~50 ms"; Nov 12: 50 → 250 ms, grows up to 1.2 s). */
        const val START_TRAILING_MS = 250L
        const val MAX_TRAILING_MS = 1_200L

        /** Emergency: if no report about the gesture comes, lock again at the latest this long after it ended. */
        const val EMERGENCY_MS = 2_000L
        const val MAX_SWALLOWED = 5
    }
}
