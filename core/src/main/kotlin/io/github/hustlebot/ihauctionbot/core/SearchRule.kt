package io.github.hustlebot.ihauctionbot.core

/**
 * A search rule from the settings, e.g. "C-, filter 10–20".
 * Nov 7: the user sets the copy type and prices; there can be several rules.
 *
 * Nov 9: the two numbers are exactly what goes into the game's filter (Price Range,
 * left [minPrice], right [maxPrice]). The bot bids on rows whose shown price is
 * at most [maxPrice] – so the bid itself (price + 1) is at most [highestBid].
 * Example B- 10–60: the row shows 60 → the bot bids 61.
 */
data class SearchRule(
    val copyTier: String,
    val minPrice: Int,
    val maxPrice: Int,
    val active: Boolean = true,
    /**
     * Only bid if the auction ends in at most this many minutes. null = no limit.
     * Nov 8: C- with 2 h remaining sit at 18 SG at most and get outbid
     * later; the ones for up to 24 SG end after 10 s to 4 min. Long auctions would
     * only block one of the 50 bid slots.
     */
    val maxTimeLeftMin: Int? = null,
    /**
     * Nov 22 (owner): buy a copy outright when its "Buyout Price" is at most this many SG (null = never buy out with
     * this rule). Only works when buyout is switched on for the bot ([AuctionBot] `buyoutOn`). Counts toward the SG budget.
     */
    val buyoutMax: Int? = null,
) {
    /** Filled in sensibly? (copy chosen, prices not negative, min price ≤ max price, remaining time > 0, buyout > 0) */
    val valid: Boolean
        get() = copyTier.isNotBlank() && minPrice >= 0 && maxPrice >= minPrice && (maxTimeLeftMin == null || maxTimeLeftMin > 0) &&
            (buyoutMax == null || buyoutMax > 0)

    /** Does the auction end soon enough? If the remaining time is unreadable and a limit is set, the bot does not bid. */
    fun timeFits(timeLeftSec: Int?): Boolean =
        maxTimeLeftMin == null || (timeLeftSec != null && timeLeftSec <= maxTimeLeftMin * 60)

    /** Does this rule apply to the copy type? Only enabled, valid rules count. */
    fun fitsType(typeName: String): Boolean = active && valid && typeName.trim().equals(copyTier.trim(), ignoreCase = true)

    /** Highest bid the bot places (shown price at most [maxPrice], plus 1 SG). */
    val highestBid: Int get() = maxPrice + BID_STEP

    /** Is the shown price (Bidding Price) inside the filter range (limits included)? */
    fun allowed(shownPrice: Double): Boolean = shownPrice >= minPrice && shownPrice <= maxPrice

    /** Is a bid (= shown price + 1) OK? For the Bid and confirm windows. */
    fun bidAllowed(bidAmount: Int): Boolean = bidAmount >= minPrice + BID_STEP && bidAmount <= highestBid

    override fun toString(): String = "$copyTier: filter $minPrice–$maxPrice, bid at most $highestBid SG" +
        (maxTimeLeftMin?.let { " · only last $it min" } ?: "") +
        (buyoutMax?.let { " · buyout up to $it SG" } ?: "") +
        if (active) "" else " (off)"
}
