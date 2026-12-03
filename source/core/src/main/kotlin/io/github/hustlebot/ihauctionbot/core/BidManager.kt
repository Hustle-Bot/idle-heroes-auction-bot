package io.github.hustlebot.ihauctionbot.core

import java.time.Duration
import java.time.Instant

/**
 * Remembers our own bids, watches the limit of 50 bids and counts the copies bought.
 *
 * Nov 7: at most 50 bids at the same time. Nov 8: "Server status code:-7" in the Bid window
 * means exactly that – then the bot waits until there is room again.
 *
 * The bot counts purchases like this (the game does not report a win, Nov 8):
 * if the remaining time of an auction is over and my bid was in front at the last look (clock),
 * it counts as won. If the hammer or the red cross showed last, it counts as lost.
 * This is an estimate – someone who outbids shortly before the end is not always seen.
 */
class BidManager(val limit: Int = 50) {

    companion object {
        /** Nov 11 (review): a bid without a known end counts for at most this long after the last look at it. */
        val END_UNKNOWN_MAX: Duration = Duration.ofHours(24)
    }

    enum class Standing { LEADING, OUTBID }

    class Bid(
        val id: String,
        val copyTier: String,
        var price: Int,
        var endAt: Instant?,
        var state: Standing,
        var lastSeen: Instant,
        /** Nov 9 (field test 1.9): when I last bid on this copy. */
        var placedAt: Instant? = null,
        /** Nov 11: is the copy in My Biddings? (false = its red X was pressed) */
        var inList: Boolean = true,
        /** Nov 26: when the bot saw that it was outbid (null = not known or in front). */
        var outbidAt: Instant? = null,
    )

    private val bids = LinkedHashMap<String, Bid>()

    /**
     * Nov 12 (field test: "the X does not work"): auctions that are already over according to the bookkeeping (id → end).
     * Their row sometimes stays in My Biddings for a while – the game then no longer accepts the red X.
     */
    private val ended = LinkedHashMap<String, Instant>()

    /** When the auction [id] ended according to the bookkeeping (null = not known or still running). */
    fun finishedAt(id: String): Instant? = ended[id]

    /** "Bidding Items: N" from My Biddings and when it was read. */
    var gameCount: Int? = null
        private set
    var gameCountAt: Instant? = null
        private set

    /**
     * Nov 11: roughly this many entries are in My Biddings. Every bid stays in there and counts –
     * even if it was outbid (hammer/red X do NOT lower the number) – until its red X is pressed (−1) or
     * the auction ends (−1). = "Bidding Items: N" at the last look into My Biddings (0 at the start) + every new
     * copy since then (+1; bidding again on a copy that is already in there does not count). Example: 30 bids, 5 of them
     * outbid → still 30. May be too high – then the bot just looks into My Biddings a bit earlier.
     * At [limit] it cleans up there before the game reports "-7".
     */
    var records: Int = 0
        private set
    private var bidsSinceCount = 0
    private var limitMessageAt: Instant? = null

    /**
     * Nov 9 (field test 1.10/1.11): after "Server status code:-7" the bot looks ONCE into My Biddings to see when the
     * first bid ends – and only bids again from that time on. null = not checked yet.
     */
    var bidAgainFrom: Instant? = null
        private set

    /**
     * Was the limit message certain (My Biddings almost full, or the same message came again after a new attempt)?
     * Only an uncertain message may be cancelled as a false alarm by a low counter in My Biddings.
     */
    var limitSure: Boolean = false
        private set

    var boughtCopies = 0
        private set
    var spentSg = 0L
        private set

    /** Nov 22 (buyout): a copy was bought outright for [price] SG (counts like a won auction). */
    fun buyoutBought(price: Int) {
        boughtCopies++
        spentSg += price
    }
    var lost = 0
        private set
    var placedBids = 0
        private set

    /**
     * Nov 9: how many times in a row I was outbid without winning anything.
     * Reset to 0 on a win and when the rank changes.
     */
    var outbidInRow = 0
        private set

    fun resetOutbid() {
        outbidInRow = 0
    }

    private fun becomesOutbid(g: Bid, current: Instant? = null) {
        if (g.state != Standing.OUTBID) {
            outbidInRow++
            g.outbidAt = current
        }
        g.state = Standing.OUTBID
    }

    /**
     * How many bids are running right now – only ROUGHLY (number from the game + bids placed since, otherwise own count).
     * Nov 9: only used for display now ("approx. 12 bids") – bidding decisions no longer depend on it.
     */
    val ongoing: Int
        get() = gameCount?.let { it + bidsSinceCount } ?: bids.size

    /**
     * May a new bid be placed? Nov 9: whether 50 bids are running is decided by the game alone ("-7") –
     * our own count no longer blocks anything. After "-7" only again from [bidAgainFrom].
     */
    val canBid: Boolean
        get() = limitMessageAt == null

    val limitReported: Boolean get() = limitMessageAt != null

    fun bidAmount(id: String): Bid? = bids[id]

    /**
     * Nov 26 (owner): own bids the bot knows are outbid (hammer in the Bidding Market or red X seen), still in My Biddings and
     * not over yet by the bookkeeping.
     */
    fun outbidRunning(current: Instant, since: Instant? = null): List<Bid> =
        bids.values.filter {
            it.state == Standing.OUTBID && it.inList && it.endAt?.isAfter(current) != false && it.id !in ended &&
                (since == null || it.outbidAt?.isBefore(since) == false)
        }

    /** A bid was confirmed (new or bid again). */
    fun bidPlaced(id: String, copyTier: String, price: Int, timeLeftSec: Int?, current: Instant) {
        placedBids++
        val end = timeLeftSec?.let { current.plusSeconds(it.toLong()) }
        val old = bids[id]
        if (old == null) {
            bids[id] = Bid(id, copyTier, price, end, Standing.LEADING, current, placedAt = current)
            bidsSinceCount++
            records++
        } else {
            // Nov 11: if the copy was dismissed in My Biddings, it is back in there with this bid.
            if (!old.inList) {
                old.inList = true
                records++
            }
            old.price = price
            old.state = Standing.LEADING
            old.lastSeen = current
            old.placedAt = current
            if (end != null) old.endAt = end
        }
    }

    /**
     * Nov 9 (field test 1.9): did I bid on this copy just now (within [BID_FRESH_MS])?
     * Then the row often still shows the old icon – it still counts as mine (in front).
     */
    fun refreshed(id: String, current: Instant): Boolean {
        val at = bids[id]?.placedAt ?: return false
        return Duration.between(at, current).toMillis() < BID_FRESH_MS
    }

    /**
     * Nov 9: a bid did NOT arrive after all (no icon on the row) – take it out again.
     * If it was a re-bid ([wasNew] = false), the copy stays as "outbid".
     */
    fun bidNotArrived(id: String, wasNew: Boolean) {
        placedBids = (placedBids - 1).coerceAtLeast(0)
        if (wasNew) {
            if (bids.remove(id) != null && bidsSinceCount > 0) bidsSinceCount--
            records = (records - 1).coerceAtLeast(0)
        } else {
            bids[id]?.state = Standing.OUTBID
        }
    }

    /**
     * The game reports: already 50 bids ("Server status code:-7"). After that the bot must look into My Biddings
     * to see when the first bid ends ([bidAgainFrom] is null until then). [sure]: see [limitSure].
     */
    fun limitMessage(current: Instant, sure: Boolean = true) {
        limitMessageAt = current
        bidAgainFrom = null
        limitSure = sure
    }

    /** Nov 9: read from My Biddings – only bid again from [fromPos] on. */
    fun limitWaitUntil(fromPos: Instant) {
        if (limitMessageAt != null) bidAgainFrom = fromPos
    }

    /** The limit message was a false alarm (My Biddings shows clearly fewer than 50) – keep bidding right away. */
    fun liftLimit() {
        limitMessageAt = null
        bidAgainFrom = null
        limitSure = false
    }

    /** Is the waiting time after "-7" over? Then the lock is lifted (true = just lifted). */
    fun limitWaitTimeOver(current: Instant): Boolean {
        val fromPos = bidAgainFrom ?: return false
        if (limitMessageAt == null || current.isBefore(fromPos)) return false
        liftLimit()
        return true
    }

    /**
     * Nov 11 (long run: opened the wrong row in My Biddings): is one of our own auctions in My Biddings ending right now
     * (about [beforeSec] s ago to [afterSec] s from now)? Then its row disappears in a moment and everything below it
     * moves up – even if it is currently above the visible part.
     */
    fun endsSimultaneously(current: Instant, beforeSec: Long = 2, afterSec: Long = 4): Boolean = bids.values.any { g ->
        val e = g.endAt
        g.inList && e != null && e.isAfter(current.minusSeconds(beforeSec)) && e.isBefore(current.plusSeconds(afterSec))
    }

    /** When does the next own bid that is still running end (from our own bookkeeping)? */
    fun nextEnd(current: Instant): Instant? =
        bids.values.mapNotNull { it.endAt }.filter { it.isAfter(current) }.minOrNull()

    /** One of our own rows was seen (in the bidding list or in My Biddings). */
    fun seen(row: Row, current: Instant) {
        val id = row.id ?: return
        val g = bids[id] ?: return
        g.lastSeen = current
        row.timeLeftSec?.let { g.endAt = current.plusSeconds(it.toLong()) }
        // Nov 9 (field test 1.9): right after my bid the screenshot may still show the old state
        // (hammer, old price) – that is not being outbid.
        if (refreshed(id, current) && row.sign != Sign.CLOCK) return
        row.price?.let { if (it > g.price && row.sign != Sign.CLOCK) becomesOutbid(g, current) }
        when {
            row.outbidCross || row.sign == Sign.HAMMER -> becomesOutbid(g, current)
            row.sign == Sign.CLOCK -> g.state = Standing.LEADING
        }
    }

    /**
     * My Biddings was read: take over the counter (only used for display and to check whether "-7" was a false alarm).
     * If the counter is unreadable, the bot counts by itself again (own open bids).
     * Nov 9: this does NOT lift the lock after "-7" any more – [limitWaitUntil] / [liftLimit] take care of that.
     */
    fun myBidsRead(number: Int?, rows: List<Row>, current: Instant) {
        rows.forEach { seen(it, current) }
        if (number != null) {
            gameCount = number
            gameCountAt = current
            bidsSinceCount = 0
            records = number
        } else {
            gameCount = null
            gameCountAt = null
            bidsSinceCount = 0
        }
    }

    /**
     * Nov 11: the red X of this copy was pressed in My Biddings – one entry less. [counting] = false
     * if "Bidding Items" was read on the same screenshot (then the number is already right – do not subtract twice).
     */
    fun dismissed(id: String?, counting: Boolean = true) {
        if (counting) records = (records - 1).coerceAtLeast(0)
        id?.let { bids[it]?.inList = false }
    }

    /**
     * Nov 11: the counter in My Biddings was unreadable, but the bot saw the whole list – then the number of
     * rows seen counts.
     */
    fun entriesCounted(n: Int) {
        records = n.coerceAtLeast(0)
    }

    /**
     * Emergency exit: if the bot does not get to My Biddings at all after "-7" (button not found …), the lock lasts at
     * most [duration]. With a waiting time that was read ([bidAgainFrom]) that time applies, not the emergency exit.
     */
    fun limitLockExpired(current: Instant, duration: Duration = Duration.ofMinutes(6)): Boolean {
        val at = limitMessageAt ?: return false
        if (bidAgainFrom != null) return false
        if (Duration.between(at, current) < duration) return false
        liftLimit()
        return true
    }

    /**
     * Evaluate auctions whose time has run out. Returns texts for the log.
     * [afterRun]: wait this long after the end before deciding.
     */
    fun evaluate(
        current: Instant,
        afterRun: Duration = Duration.ofSeconds(20),
        /**
         * Nov 11 (long run: goal 15 → really bought only 9): SG check. If a bid where I am in front gets outbid,
         * the game gives the SG back. If the bot did not see that, there are more SG than the bookkeeping
         * expects (start − bought − tied up in front). If an auction where I was "in front" then ends, and this
         * surplus covers its price, it counts as lost. Only with a reliably read SG balance ([sgNow]) and only if
         * the bookkeeping knows all bids since [startSg] (otherwise pass null).
         */
        sgNow: Int? = null,
        startSg: Int? = null,
        /**
         * Nov 11 (long run): if there is no reliable SG balance right now ([sgNow] = null), wait up to [reconcileWaitMax]
         * longer before evaluating an auction where I was in front – then the check usually works after all.
         */
        reconcileWait: Boolean = false,
        reconcileWaitMax: Duration = Duration.ofSeconds(60),
    ): List<String> {
        val texts = ArrayList<String>()
        val committed = bids.values.filter { it.state == Standing.LEADING }.sumOf { it.price.toLong() }
        var surplus = if (sgNow != null && startSg != null) sgNow - (startSg - spentSg - committed) else 0L
        // If that does not add up (misread, restart, SG bought …), better not use it.
        if (surplus < 0 || surplus > committed) surplus = 0
        val it = bids.values.iterator()
        while (it.hasNext()) {
            val g = it.next()
            val end = g.endAt
            if (end == null) {
                // Nov 11 (review): end never read. New bids without a readable remaining time no longer exist – to be
                // safe, such a bid no longer counts after a day without a look at it (never wait forever).
                if (Duration.between(g.lastSeen, current) >= END_UNKNOWN_MAX) {
                    it.remove()
                    if (g.inList) records = (records - 1).coerceAtLeast(0)
                    texts += "End unknown: ${g.copyTier} (${g.id}) – no longer counted"
                }
                continue
            }
            if (current.isBefore(end.plus(afterRun))) continue
            if (reconcileWait && sgNow == null && g.state == Standing.LEADING && current.isBefore(end.plus(afterRun).plus(reconcileWaitMax))) continue
            it.remove()
            ended[g.id] = end
            ended.values.removeIf { Duration.between(it, current) > Duration.ofHours(1) }
            // Nov 11: auction over → the entry is no longer in My Biddings (if it was still in there). If it was already
            // over at the last look at "Bidding Items", it was no longer counted there – then do not subtract it
            // again (test against the fake game: otherwise the number was too small and "-7" came after all).
            val counted = gameCountAt?.let { end.isAfter(it) } ?: true
            if (g.inList && counted) records = (records - 1).coerceAtLeast(0)
            if (g.state == Standing.LEADING && surplus >= g.price) {
                surplus -= g.price
                lost++
                texts += "Lost: ${g.copyTier} (${g.id}) – last seen in front, but the ${g.price} SG came back (outbid)"
                continue
            }
            if (g.state == Standing.LEADING) {
                boughtCopies++
                outbidInRow = 0
                spentSg += g.price
                texts += "Bought (estimated): ${g.copyTier} for ${g.price} SG (${g.id})"
            } else {
                lost++
                texts += "Lost: ${g.copyTier} (${g.id}), last outbid"
            }
        }
        return texts
    }

    /** Are our own bids running right now that end soon? (Then a look into My Biddings is worthwhile.) */
    fun openBids(): Int = bids.size

    /**
     * Nov 11 (long run): in this many running auctions I am in front (according to the last look) – they will
     * probably be bought, and only their SG come back when outbid.
     */
    fun frontOpen(): Int = bids.values.count { it.state == Standing.LEADING }

    /** Nov 22 (buyout): the amounts of our bids in front – if one is outbid, exactly this amount comes back. */
    fun frontPrices(): List<Int> = bids.values.filter { it.state == Standing.LEADING }.map { it.price }

    /**
     * Nov 23 (review: "the SG budget can grow"): the SG this run has used by its own bookkeeping, net – bought copies
     * (estimated, buyouts included) plus the bids in front right now. Outbid bids do not count (the game gives their SG back).
     * Needs no SG balance reading, so neither a misread nor a top-up changes it. After a restart within the same run the
     * earlier bids are missing here – then the SG balance counts (see AuctionBot.budgetSpent).
     */
    fun netSg(): Long = spentSg + bids.values.filter { it.state == Standing.LEADING }.sumOf { it.price.toLong() }
}
