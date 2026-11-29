package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Sorting
import io.github.hustlebot.ihauctionbot.core.Sign
import org.junit.jupiter.api.Assumptions
import java.io.File
import javax.imageio.ImageIO

/**
 * Loads the real screenshots from idle-heroes-bot/testimages. Owner 29.11.: the screenshots are not published – without
 * the folder, a test that needs one is skipped (not failed).
 */
object TestImages {
    private val folder: File? = listOf(File("../testimages"), File("testimages"), File("idle-heroes-bot/testimages"))
        .firstOrNull { it.isDirectory }

    private val cache = HashMap<String, Image>()

    /**
     * Nov 12: new screenshots come as PNG (exactly the pixels the bot sees too – without JPG blur).
     * So first "<name>.jpg", otherwise "<name>.png".
     */
    fun loadImage(name: String): Image = cache.getOrPut(name) {
        Assumptions.assumeTrue(folder != null, "test screenshots are not public – skipped")
        val file = File(folder, "$name.jpg").takeIf { it.isFile } ?: File(folder, "$name.png")
        val img = ImageIO.read(file) ?: error("Image $name missing")
        val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        Image(img.width, img.height, px)
    }
}

/** What is visible on a row (read off the screenshots by hand). */
data class ExpectedRow(
    val topY: Int,
    val price: Int,
    val buyoutAmount: Int?,
    val stamp: String?,
    val stats: List<Int>,
    val sign: Sign = Sign.NONE,
    val cross: Boolean = false,
    val tier: Char? = null,
    /** Nov 9 (field test 1.9): a message lies over the row – nothing on it is readable (values do not matter here). */
    val covered: Boolean = false,
    /** Nov 9: the remaining time is there, but is not read (yet) – the bot does not guess. */
    val timeUnreadable: Boolean = false,
)

/** What is visible on a screenshot. */
data class Expected(
    val name: String,
    val place: Place,
    val sg: Int? = null,
    val rows: List<ExpectedRow> = emptyList(),
    val counter: Int? = null,
    val currentBidValue: Int? = null,
    val confirmWindow: Int? = null,
    val notice: Boolean? = false,
    val messageShort: Boolean = false,
    val filterSelected: List<String>? = null,
    /**
     * Use it for learning the digits? With so few images the bot learns from all that contain numbers.
     * What matters is that a NEVER seen digit counts as "not readable" instead of being misread
     * (see DigitsTest).
     */
    val learn: Boolean = false,
    /** Nov 11: label of the sort button (null = do not check). */
    val sorting: Sorting? = null,
    /** Nov 11: filter window – how many characters are in the min and max price fields (null = do not check). */
    val filterDigitCount: Pair<Int, Int>? = null,
    /** Nov 23 (review round 3): Bid window – the number in the bid field next to "−"/"+" (null = do not check). */
    val bidField: Int? = null,
)

object Reading {
    private fun z(
        t: Int, p: Int, s: Int?, stamp: String?, a: Int, h: Int, sp: Int,
        sign: Sign = Sign.NONE, cross: Boolean = false, tier: Char? = null, timeUnreadable: Boolean = false,
    ) = ExpectedRow(t, p, s, stamp, listOf(a, h, sp), sign, cross, tier, timeUnreadable = timeUnreadable)

    /** Row under a message (covered). */
    private fun v(t: Int) = ExpectedRow(t, 0, null, null, listOf(0, 0, 0), covered = true)

    val allEntries: List<Expected> = listOf(
        Expected(
            "market-unsortiert", Place.MARKET, sg = 20704, learn = true,
            rows = listOf(
                z(314, 10, 65, "395921", 2184, 2320, 22, tier = 'C'),
                z(495, 10, null, "395921", 2813, 3301, 36, tier = 'B'),
                z(676, 10, 50, "395917", 1751, 1672, 24, tier = 'C'),
                z(857, 10, null, "395851", 2039, 2390, 15, tier = 'C'),
                z(1038, 10, null, "395851", 1998, 1278, 13, tier = 'C'),
            ),
        ),
        Expected(
            "market-c-minus", Place.MARKET, sg = 20704, learn = true,
            rows = listOf(
                z(314, 18, 28, "013530", 1081, 1870, 8, tier = 'C'),
                z(495, 17, 36, "013934", 1454, 1142, 16, tier = 'C'),
                z(676, 18, 25, "020603", 1433, 889, 24, tier = 'C'),
                z(857, 16, 60, "021716", 1926, 709, 15, tier = 'C'),
                z(1038, 17, 60, "021719", 886, 1961, 10, tier = 'C'),
            ),
        ),
        Expected(
            "market-after-bid", Place.MARKET, sg = 20667, learn = true,
            rows = listOf(
                z(314, 19, 28, "013458", 1081, 1870, 8, Sign.HAMMER, tier = 'C'),
                z(495, 18, 36, "013902", 1454, 1142, 16, Sign.CLOCK, tier = 'C'),
                z(676, 18, 25, "020531", 1433, 889, 24, tier = 'C'),
                z(857, 16, 60, "021644", 1926, 709, 15, tier = 'C'),
                z(1038, 17, 60, "021647", 886, 1961, 10, tier = 'C'),
            ),
        ),
        // Nov 9 (field test 1.9): the rows are read even with a message – only the ones under the band are covered
        // ("Bid Failure" is taller than "Bidding successful" and also touches the top of row 3).
        Expected(
            "toast-lost", Place.MARKET, sg = 20667, notice = true,
            rows = listOf(
                z(314, 19, 28, "013456", 1081, 1870, 8, Sign.HAMMER, tier = 'C'),
                v(495),
                v(676),
                z(857, 16, 60, "021642", 1926, 709, 15, tier = 'C'),
                z(1038, 17, 60, "021645", 886, 1961, 10, tier = 'C'),
            ),
        ),
        // Nov 9 (field test 1.9): sorted by Awakened Tier, four of our own bids (clock). The price 47 (row 3)
        // was not read by 1.9 – the copy was skipped.
        Expected(
            "market-rank-bids", Place.MARKET, sg = 5686, learn = true,
            rows = listOf(
                z(314, 55, 150, "000256", 3267, 3360, 33, Sign.CLOCK, tier = 'B'),
                z(495, 60, 154, "000451", 3607, 3392, 29, Sign.CLOCK, tier = 'B'),
                z(676, 47, 216, "001044", 3074, 3169, 24, tier = 'B'),
                z(857, 26, 216, "001108", 3402, 2856, 38, Sign.CLOCK, tier = 'B'),
                z(1038, 58, 93, "001354", 2767, 2529, 28, Sign.CLOCK, tier = 'B'),
            ),
        ),
        // Nov 9 (field test 1.9): "Bidding successful. Check it in My Biddings." lies over row 2.
        // At 1224 px it counts as "short" (< 1350) – but in the Bid window such a message is only believed as the limit
        // with a matching form/counter, and over the list it confirms the bid (Message.likeSuccess).
        Expected(
            "market-toast-success-1", Place.MARKET, sg = 5643, notice = true, messageShort = true, learn = true,
            rows = listOf(
                z(318, 56, 98, "001606", 2571, 2999, 30, Sign.CLOCK, tier = 'B'),
                v(499),
                z(680, 57, 80, "002430", 2598, 2720, 29, tier = 'B'),
                z(861, 55, 81, "002437", 2704, 3048, 26, tier = 'B'),
                z(1042, 57, 94, "002655", 2983, 2262, 34, tier = 'B'),
            ),
        ),
        Expected(
            "market-toast-success-2", Place.MARKET, sg = 5693, notice = true, messageShort = true, learn = true,
            rows = listOf(
                z(314, 57, 150, "000122", 3267, 3360, 33, Sign.HAMMER, tier = 'B'),
                v(495),
                z(676, 26, 216, "000935", 3402, 2856, 38, Sign.CLOCK, tier = 'B'),
                z(857, 58, 93, "001221", 2767, 2529, 28, Sign.CLOCK, tier = 'B'),
                z(1038, 56, 98, "001611", 2571, 2999, 30, Sign.CLOCK, tier = 'B'),
            ),
        ),
        // Nov 9 (field test 1.11): sorted by Awakened Tier, SG 5,553, IH button at the top left, own bids with a clock.
        // Image 1 is scrolled a bit (first row cut off at the top). Row 5 shows 00:20:45 – the bot does not read that
        // (yet); it does not guess.
        Expected(
            "market-rank-clock-1", Place.MARKET, sg = 5553, learn = true,
            rows = listOf(
                z(295, 52, 92, "001428", 2025, 4446, 30, tier = 'B'),
                z(476, 56, 216, "001443", 4040, 2327, 30, tier = 'B'),
                z(657, 56, 89, "001506", 3681, 3127, 20, Sign.CLOCK, tier = 'B'),
                z(838, 59, 84, "001554", 3706, 2801, 17, tier = 'B'),
                z(1019, 58, 161, "002045", 3543, 3206, 35, tier = 'B'),
            ),
        ),
        Expected(
            "market-rank-clock-2", Place.MARKET, sg = 5553, learn = true,
            rows = listOf(
                z(314, 58, 216, "000029", 2258, 3337, 37, Sign.CLOCK, tier = 'B'),
                z(495, 59, 93, "000723", 3270, 2325, 38, Sign.CLOCK, tier = 'B'),
                z(676, 54, 210, "000748", 1971, 2367, 44, tier = 'B'),
                z(857, 53, 192, "001238", 2468, 2911, 29, Sign.CLOCK, tier = 'B'),
                z(1038, 52, 92, "001431", 2025, 4446, 30, tier = 'B'),
            ),
        ),
        Expected(
            "market-short-before-end", Place.MARKET, sg = 20498, learn = true,
            rows = listOf(
                z(314, 22, null, null, 1075, 1552, 14, tier = 'C'),
                z(495, 23, null, "000041", 1302, 1110, 19, tier = 'C'),
                z(676, 22, null, "000126", 2496, 729, 10, tier = 'C'),
                z(857, 22, null, "000215", 1597, 1436, 10, tier = 'C'),
                z(1038, 23, null, "000319", 1950, 1147, 8, tier = 'C'),
            ),
        ),
        Expected(
            "list-end", Place.MARKET, sg = 17593, learn = true,
            rows = listOf(
                z(293, 60, 216, "004819", 4082, 2002, 31, tier = 'B'),
                z(474, 60, 216, "004819", 3028, 2653, 30, tier = 'B'),
                z(655, 60, 216, "004819", 2489, 3700, 20, tier = 'B'),
                z(837, 60, 216, "004819", 2566, 4528, 32, tier = 'B'),
                z(1018, 60, 216, "004819", 2093, 3172, 38, tier = 'B'),
            ),
        ),
        Expected(
            "my-bids-49", Place.MY_BIDS, sg = 17593, counter = 49, learn = true,
            rows = listOf(
                z(374, 33, null, "003441", 2274, 3365, 23, Sign.CLOCK, tier = 'C'),
                z(555, 33, null, "003412", 2315, 2101, 21, Sign.CLOCK, tier = 'C'),
                z(737, 35, null, "000844", 2489, 2544, 22, cross = true, tier = 'C'),
                z(918, 36, null, "003056", 2136, 2332, 27, Sign.CLOCK, tier = 'C'),
            ),
        ),
        Expected(
            "my-bids-43", Place.MY_BIDS, sg = 18160, counter = 43, learn = true,
            rows = listOf(
                z(374, 33, null, "003806", 2274, 3365, 23, Sign.CLOCK, tier = 'C'),
                z(555, 33, null, "003737", 2315, 2101, 21, Sign.CLOCK, tier = 'C'),
                z(737, 34, null, "001209", 2489, 2544, 22, Sign.CLOCK, tier = 'C'),
                z(918, 36, null, "003421", 2136, 2332, 27, Sign.CLOCK, tier = 'C'),
            ),
        ),
        // Nov 11: My Biddings at 50 bids, scrolled down (half a row at the top). All four outbid
        // (red X at the top right) – they count in the game until the X is pressed.
        Expected(
            "my-bids-50-crosses", Place.MY_BIDS, sg = 3489, counter = 50, learn = true,
            rows = listOf(
                z(477, 60, 91, "001137", 2413, 2651, 39, cross = true, tier = 'B'),
                z(658, 61, 124, "004848", 2227, 4109, 35, cross = true, tier = 'B'),
                z(839, 61, 216, "003749", 4052, 3659, 20, cross = true, tier = 'B'),
                z(1020, 61, 89, "003346", 2600, 3205, 23, cross = true, tier = 'B'),
            ),
        ),
        // Nov 11: one outbid (57, X), three in front (clock).
        Expected(
            "my-bids-50-gemischt", Place.MY_BIDS, sg = 3489, counter = 50, learn = true,
            rows = listOf(
                z(443, 57, 89, "000308", 2200, 2918, 32, cross = true, tier = 'B'),
                z(624, 58, 89, "022657", 4325, 2695, 26, Sign.CLOCK, tier = 'B'),
                z(805, 58, 83, "022630", 3212, 3137, 25, Sign.CLOCK, tier = 'B'),
                z(986, 58, 114, "013950", 2799, 2954, 28, Sign.CLOCK, tier = 'B'),
            ),
        ),
        // Nov 12: "Bidding Items: 41" (PNG from the phone, full resolution). On the phone it said "counter not readable – counting
        // by myself (6 own bids)". All four fully visible rows are our own bids in front (clock). On the left "Bidding
        // Price" (= price), on the right below it "Buyout Price" (= buyout) – never mix them up.
        Expected(
            "my-bids-41", Place.MY_BIDS, sg = 8874, counter = 41, learn = true,
            rows = listOf(
                z(374, 50, 93, "002038", 3275, 3351, 26, Sign.CLOCK, tier = 'B'),
                z(555, 50, 103, "001048", 2936, 2983, 25, Sign.CLOCK, tier = 'B'),
                z(737, 51, 98, "001616", 3129, 3382, 21, Sign.CLOCK, tier = 'B'),
                z(918, 51, 95, "001106", 4400, 2106, 22, Sign.CLOCK, tier = 'B'),
            ),
        ),
        Expected("my-bids-empty", Place.MY_BIDS, sg = 20704, counter = 0),
        Expected("bid-window", Place.BID, currentBidValue = 18, bidField = 19, learn = true),
        Expected("limit-50-status-7", Place.BID, currentBidValue = 62, notice = true, messageShort = true, learn = true),
        // Nov 9 (field test 1.7): saved by the bot itself when it did NOT recognize the window –
        // B- without buyout ("Buyout Price: --", gray Buyout button), IH button on the left of the image.
        Expected("bid-window-b-without-buyout-1", Place.BID, currentBidValue = 53, bidField = 54, learn = true),
        Expected("bid-window-b-without-buyout-2", Place.BID, currentBidValue = 53, bidField = 54, learn = true),
        // Nov 9 (field test 1.8): "Current Bid not readable" – Current Bid 53, field 54, ends 00:31:20.
        Expected("bid-window-b-without-buyout-3", Place.BID, currentBidValue = 53, bidField = 54, learn = true),
        Expected("confirm-18", Place.CONFIRM, confirmWindow = 18, learn = true),
        Expected("confirm-17", Place.CONFIRM, confirmWindow = 17, learn = true),
        Expected("filter-window", Place.FILTER, filterSelected = listOf("C-"), notice = null),
        Expected("sort-window", Place.SORT, notice = null),
        Expected("market-display", Place.MARKET_DISPLAY, notice = null),
        Expected("empfohlen", Place.AUCTION_HOUSE_OTHER, notice = null),
        Expected("helden-verkaufen", Place.AUCTION_HOUSE_OTHER, notice = null),
        Expected("geschenke", Place.AUCTION_HOUSE_OTHER, notice = null),
        Expected("loading", Place.AUCTION_HOUSE_OTHER, notice = null),
        // Nov 11: loading screen – everything darkened, a golden star spins in the middle. Just wait.
        Expected("loading-stern", Place.LOADING, notice = null),
        Expected("transaktionen", Place.UNKNOWN, notice = null),
        // Nov 9 (field test 1.8): market, but the expanded IH panel covers the left menu.
        // Must NOT count as "other auction house page" (otherwise the bot taps into the menu on the left).
        Expected("market-with-ih-field", Place.UNKNOWN, notice = null),
        // Nov 12: bidding list with the expanded IH panel on the left (PNG). Tap nothing here either; the rows to the right
        // of it are checked by RowsNextToIhField (Bidding Price / Buyout Price).
        Expected("market-ih-field-14-copies", Place.UNKNOWN, notice = null),
        Expected("market-ih-field-61-copies", Place.UNKNOWN, notice = null),
        // Nov 11: Aspen (dark knight, purple faction sign) for 58 – NOT used for learning, so that it
        // shows whether the reader is reliable on an unknown image too.
        Expected(
            "market-aspen-58", Place.MARKET, sg = 4774, sorting = Sorting.RANK,
            rows = listOf(
                z(423, 58, 99, "005244", 2906, 2692, 31, tier = 'B'),
                z(604, 59, 216, "005250", 2289, 3871, 31, Sign.CLOCK, tier = 'B'),
                z(786, 58, 216, "005256", 5023, 2184, 24, tier = 'B'),
                z(967, 56, 91, "005757", 2413, 2651, 39, tier = 'B'),
            ),
        ),
        // Nov 11: other windows in the game (also with a red X at the top right) – never take them for the auction house.
        Expected("goal-belohnungen-1", Place.UNKNOWN, notice = null),
        Expected("goal-belohnungen-2", Place.UNKNOWN, notice = null),
        Expected("goal-belohnungen-3", Place.UNKNOWN, notice = null),
        Expected("sternenjuwel-tausch", Place.UNKNOWN, notice = null),
        Expected("rangliste", Place.UNKNOWN, notice = null),
    )
}

/**
 * Nov 12: bidding list with the expanded IH panel lying over it on the left – so the whole image counts as "unknown"
 * (the bot taps nothing there, otherwise it reads the list without the panel). The rows to the right of it are fully visible, though:
 * they are used to check that "Bidding Price" (top = price) and "Buyout Price" (below = buyout, "--" = no
 * buyout = null) are never mixed up. Remaining times above 24 hours (41:59:09). NOT used for learning – so
 * they show whether the reader is reliable on unknown images. The rank badge is mostly under the panel (not checked).
 */
object RowsNextToIhField {
    private fun z(t: Int, p: Int, s: Int?, stamp: String, a: Int, h: Int, sp: Int) =
        ExpectedRow(t, p, s, stamp, listOf(a, h, sp))

    val allEntries: Map<String, List<ExpectedRow>> = mapOf(
        "market-ih-field-14-copies" to listOf(
            z(314, 10, null, "415909", 1026, 1875, 14),
            z(495, 10, 525, "415731", 4191, 4347, 38),
            z(676, 10, 59, "415725", 1879, 2358, 22),
            z(857, 10, 59, "415716", 2963, 1441, 28),
            z(1038, 11, 40, "192841", 1310, 1750, 9),
        ),
        "market-ih-field-61-copies" to listOf(
            z(314, 10, 176, "415818", 4158, 3352, 32),
            z(495, 10, 27, "415804", 985, 1724, 13),
            z(676, 10, 38, "415759", 1560, 1833, 15),
            z(857, 10, 38, "415537", 2273, 1148, 14),
            z(1038, 10, 38, "415109", 1629, 2290, 22),
        ),
    )
}
