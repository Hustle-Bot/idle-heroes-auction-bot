package io.github.hustlebot.ihauctionbot.core

/**
 * Nov 9: confirm without an extra window – the first tap asks ("Tap again …"), a second tap within
 * [windowMs] carries it out. After that (or when the time runs out) it starts over.
 * Used for "Turn IH off completely" and "Hide" while the bot is running (the bot is stopped first).
 */
class DoubleTap(private val windowMs: Long = 5_000) {

    private var firstTapAt: Long? = null

    /** One tap. true = confirmed (second tap in time) → carry it out now. */
    fun performTap(nowMs: Long): Boolean {
        if (waits(nowMs)) {
            firstTapAt = null
            return true
        }
        firstTapAt = nowMs
        return false
    }

    /** Is it waiting for the second tap right now? (Then the button shows "Tap again …".) */
    fun waits(nowMs: Long): Boolean {
        val firstOne = firstTapAt ?: return false
        return nowMs - firstOne in 0..windowMs
    }

    fun cancel() {
        firstTapAt = null
    }
}
