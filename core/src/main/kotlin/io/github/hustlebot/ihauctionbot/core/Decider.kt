package io.github.hustlebot.ihauctionbot.core

import java.util.Locale

/** What the bot wants to do with an offer. */
sealed interface Decision {
    val offer: Offer

    /** Place a new bid. */
    data class PlaceBid(override val offer: Offer, val price: Int, val rule: SearchRule) : Decision

    /** I was outbid and bid again (current price + 1 SG). */
    data class Rebid(override val offer: Offer, val price: Int, val rule: SearchRule) : Decision

    /** I was outbid, bidding again would be too expensive – give up the offer. */
    data class LetGo(override val offer: Offer, val reason: String) : Decision

    /** Does not fit (other copy, wrong price, I am already in front) – do nothing. */
    data class Skip(override val offer: Offer, val reason: String) : Decision

    /** Would fit, but 50 bids are already running – wait. */
    data class Wait(override val offer: Offer, val reason: String) : Decision
}

/** Decides for a single offer whether to bid. Has no state of its own. */
object Decider {

    fun decide(offer: Offer, rules: List<SearchRule>, canBid: Boolean): Decision {
        val typeRules = rules.filter { it.fitsType(offer.typeName) }
        if (typeRules.isEmpty()) {
            return Decision.Skip(offer, "copy ${offer.typeName} is not wanted")
        }
        if (offer.ownBid && !offer.outbid) {
            return Decision.Skip(offer, "I already have the highest bid here")
        }

        // Nov 9: what counts is the shown price (as in the game's filter); the bid is price + 1.
        val perCopy = offer.pricePerCopy(offer.price)
        val priceRules = typeRules.filter { it.allowed(perCopy) }
        if (priceRules.isEmpty()) {
            val text = "price ${sg(perCopy)} SG does not fit the filter ${typeRules.joinToString { "${it.minPrice}–${it.maxPrice}" }}"
            return if (offer.ownBid) {
                Decision.LetGo(offer, "bid again: $text")
            } else {
                Decision.Skip(offer, text)
            }
        }

        // Nov 8: only bid on auctions that end soon (otherwise the bid blocks a slot for a long time).
        // Do not let go when bidding again either: the auction can still slip into the time limit later.
        val rule = priceRules.firstOrNull { it.timeFits(offer.timeLeftSec) }
        if (rule == null) {
            val bound = priceRules.mapNotNull { it.maxTimeLeftMin }.maxOrNull()
            val text = offer.timeLeftSec?.let { "ends only in ${duration(it)}" } ?: "remaining time unreadable"
            return Decision.Skip(offer, "$text (rule: only last $bound min)")
        }

        if (!canBid) return Decision.Wait(offer, "all allowed bids are already running")

        return if (offer.ownBid) {
            Decision.Rebid(offer, offer.bidPrice, rule)
        } else {
            Decision.PlaceBid(offer, offer.bidPrice, rule)
        }
    }

    /** Remaining time as text, e.g. "1 h 35 min" or "3 min 20 s". */
    private fun duration(sec: Int): String {
        val h = sec / 3600
        val m = sec % 3600 / 60
        val s = sec % 60
        return when {
            h > 0 -> "$h h $m min"
            m > 0 -> "$m min $s s"
            else -> "$s s"
        }
    }

    private fun sg(figure: Double): String =
        if (figure % 1.0 == 0.0) figure.toLong().toString() else String.format(Locale.GERMANY, "%.2f", figure)
}
