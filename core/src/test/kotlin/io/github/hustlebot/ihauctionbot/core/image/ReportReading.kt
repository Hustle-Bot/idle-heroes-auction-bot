package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.Place
import io.github.hustlebot.ihauctionbot.core.Sorting
import io.github.hustlebot.ihauctionbot.core.Sign

/**
 * Nov 11: ALL images from the four error reports (folder testimages/reports, half resolution 1356 x 610,
 * saved like that by the phone). Every image looked at by hand: place, rows, badges, clock/hammer/X, message,
 * sort order, filter and all numbers (where the bot could not read anything back then, read off by hand).
 * Time "*" = a remaining time is there, the exact value was not read off here. Time "~" = the row lies under a
 * message that is just fading out (half transparent) – whether the remaining time is found does not matter then (only never wrong).
 * Generated automatically (Claude, Nov 11) from the JSON files of the reports plus manual corrections.
 */
object ReportReading {
    private fun z(
        t: Int, p: Int, s: Int?, stamp: String?, a: Int, h: Int, sp: Int,
        sign: Sign = Sign.NONE, cross: Boolean = false, tier: Char? = null,
    ) = ExpectedRow(t, p, s, stamp, listOf(a, h, sp), sign, cross, tier)

    private fun v(t: Int) = ExpectedRow(t, 0, null, null, listOf(0, 0, 0), covered = true)

    val allEntries: List<Expected> = listOf(
        Expected(
            "reports/20-42-45_image_01",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/20-42-45_image_02",
            Place.MARKET,
            sg = 5941,
            notice = false,
            sorting = Sorting.PRICE,
            rows = listOf(
                z(314, 10, 60, "413447", 1551, 1323, 8, tier = 'C'),
                z(495, 10, 33, "413353", 2060, 2048, 17, tier = 'C'),
                z(676, 10, 176, "413338", 3534, 3170, 25, tier = 'B'),
                z(857, 10, 80, "413010", 2695, 2571, 21, tier = 'C'),
                z(1038, 10, 40, "413004", 886, 1354, 14, tier = 'C'),
            ),
        ),
        Expected(
            "reports/20-42-45_image_03",
            Place.FILTER,
            notice = null,
            filterSelected = listOf(),
            filterDigitCount = 2 to 8,
        ),
        Expected(
            "reports/20-42-45_image_04",
            Place.FILTER,
            notice = null,
            filterSelected = listOf("B-"),
            filterDigitCount = 2 to 2,
        ),
        Expected(
            "reports/20-42-45_image_05",
            Place.MARKET,
            sg = 5941,
            notice = false,
            sorting = Sorting.PRICE,
            rows = listOf(
                z(314, 11, 140, "150713", 3062, 3770, 35, tier = 'B'),
                z(495, 11, 99, "150709", 2613, 2492, 31, tier = 'B'),
                z(676, 11, 99, "150704", 3885, 2845, 34, tier = 'B'),
                z(857, 11, 99, "150520", 3231, 2600, 38, tier = 'B'),
                z(1038, 11, 99, "150516", 3440, 2984, 19, tier = 'B'),
            ),
        ),
        Expected(
            "reports/20-42-45_image_06",
            Place.MARKET,
            sg = 5941,
            notice = false,
            sorting = Sorting.PRICE,
            rows = listOf(
                z(314, 11, 140, "*", 3062, 3770, 35, tier = 'B'),
                z(495, 11, 99, "*", 2613, 2492, 31, tier = 'B'),
                z(676, 11, 99, "150704", 3885, 2845, 34, tier = 'B'),
                z(857, 11, 99, "*", 3231, 2600, 38, tier = 'B'),
                z(1038, 11, 99, "*", 3440, 2984, 19, tier = 'B'),
            ),
        ),
        Expected(
            "reports/20-42-45_image_07",
            Place.SORT,
            notice = null,
        ),
        Expected(
            "reports/20-42-45_image_08",
            Place.SORT,
            notice = true, // Nov 22: "Operated too frequently. Please retry in N second(s)."
        ),
        Expected(
            "reports/20-42-45_image_09",
            Place.SORT,
            notice = true, // Nov 22: "Operated too frequently. Please retry in N second(s)."
        ),
        Expected(
            "reports/20-42-45_image_10",
            Place.SORT,
            notice = true, // Nov 22: "Operated too frequently. Please retry in N second(s)."
        ),
        Expected(
            "reports/20-42-45_image_11",
            Place.AUCTION_HOUSE_OTHER,
            notice = true, // Nov 22: "Operated too frequently. Please retry in N second(s)."
        ),
        Expected(
            "reports/20-42-45_image_12",
            Place.MARKET,
            sg = 5941,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(314, 54, 150, "000331", 3267, 3360, 33, tier = 'B'),
                z(495, 59, 154, "000526", 3607, 3392, 29, tier = 'B'),
                z(676, 47, 216, "001120", 3074, 3169, 24, tier = 'B'),
                z(857, 25, 216, "001143", 3402, 2856, 38, tier = 'B'),
                z(1038, 57, 93, "001429", 2767, 2529, 28, tier = 'B'),
            ),
        ),
        Expected(
            "reports/20-42-45_image_13",
            Place.MY_BIDS,
            sg = 5941,
            counter = 0,
            notice = false,
            rows = emptyList(),
        ),
        Expected(
            "reports/20-42-45_image_14",
            Place.MARKET,
            sg = 5941,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(314, 54, 150, "000329", 3267, 3360, 33, tier = 'B'),
                z(495, 59, 154, "000524", 3607, 3392, 29, tier = 'B'),
                z(676, 47, 216, "*", 3074, 3169, 24, tier = 'B'),
                z(857, 25, 216, "001141", 3402, 2856, 38, tier = 'B'),
                z(1038, 57, 93, "001427", 2767, 2529, 28, tier = 'B'),
            ),
        ),
        Expected(
            "reports/20-42-45_image_15",
            Place.MARKET,
            sg = 5941,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(314, 54, 150, "000328", 3267, 3360, 33, tier = 'B'),
                z(495, 59, 154, "*", 3607, 3392, 29, tier = 'B'),
                z(676, 47, 216, "001117", 3074, 3169, 24, tier = 'B'),
                z(857, 25, 216, "001140", 3402, 2856, 38, tier = 'B'),
                z(1038, 57, 93, "001426", 2767, 2529, 28, tier = 'B'),
            ),
        ),
        Expected(
            "reports/20-42-45_image_16",
            Place.BID,
            currentBidValue = 54,
            bidField = 55,
            notice = false,
        ),
        Expected(
            "reports/21-46-15_image_01",
            Place.SORT,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_02",
            Place.SORT,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_03",
            Place.SORT,
            notice = true, // Nov 22: "Operated too frequently. Please retry in N second(s)."
        ),
        Expected(
            "reports/21-46-15_image_04",
            Place.SORT,
            notice = true, // Nov 22: "Operated too frequently. Please retry in N second(s)."
        ),
        Expected(
            "reports/21-46-15_image_05",
            Place.SORT,
            notice = true, // Nov 22: "Operated too frequently. Please retry in N second(s)."
        ),
        Expected(
            "reports/21-46-15_image_06",
            Place.AUCTION_HOUSE_OTHER,
            notice = true, // Nov 22: "Operated too frequently. Please retry in N second(s)."
        ),
        Expected(
            "reports/21-46-15_image_07",
            Place.MARKET,
            sg = 5779,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(314, 57, 216, "000121", 2258, 3337, 37, tier = 'B'),
                z(495, 58, 93, "000815", 3270, 2325, 38, tier = 'B'),
                z(676, 54, 210, "000840", 1971, 2367, 44, tier = 'B'),
                z(857, 51, 192, "001330", 2468, 2911, 29, tier = 'B'),
                z(1038, 52, 92, "001523", 2025, 4446, 30, tier = 'B'),
            ),
        ),
        Expected(
            "reports/21-46-15_image_08",
            Place.MY_BIDS,
            sg = 5779,
            counter = 0,
            notice = false,
            rows = emptyList(),
        ),
        Expected(
            "reports/21-46-15_image_09",
            Place.AUCTION_HOUSE_OTHER,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_10",
            Place.AUCTION_HOUSE_OTHER,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_11",
            Place.MARKET,
            sg = 5779,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(314, 57, 216, "000118", 2258, 3337, 37, tier = 'B'),
                z(495, 58, 93, "*", 3270, 2325, 38, tier = 'B'),
                z(676, 54, 210, "000837", 1971, 2367, 44, tier = 'B'),
                z(857, 51, 192, "001327", 2468, 2911, 29, tier = 'B'),
                z(1038, 52, 92, "001520", 2025, 4446, 30, tier = 'B'),
            ),
        ),
        Expected(
            "reports/21-46-15_image_12",
            Place.MARKET,
            sg = 5779,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(314, 57, 216, "000117", 2258, 3337, 37, tier = 'B'),
                z(495, 58, 93, "*", 3270, 2325, 38, tier = 'B'),
                z(676, 54, 210, "000836", 1971, 2367, 44, tier = 'B'),
                z(857, 51, 192, "001326", 2468, 2911, 29, tier = 'B'),
                z(1038, 52, 92, "001519", 2025, 4446, 30, tier = 'B'),
            ),
        ),
        Expected(
            "reports/21-46-15_image_13",
            Place.MARKET,
            sg = 5779,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(314, 57, 216, "000117", 2258, 3337, 37, tier = 'B'),
                z(495, 58, 93, "*", 3270, 2325, 38, tier = 'B'),
                z(676, 54, 210, "000836", 1971, 2367, 44, tier = 'B'),
                z(857, 51, 192, "001326", 2468, 2911, 29, tier = 'B'),
                z(1038, 52, 92, "001519", 2025, 4446, 30, tier = 'B'),
            ),
        ),
        Expected(
            "reports/21-46-15_image_14",
            Place.LOADING,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_15",
            Place.LOADING,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_16",
            Place.LOADING,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_17",
            Place.LOADING,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_18",
            Place.LOADING,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_19",
            Place.LOADING,
            notice = null,
        ),
        Expected(
            "reports/21-46-15_image_20",
            Place.BID,
            currentBidValue = 57,
            bidField = 58,
            notice = false,
        ),
        Expected(
            "reports/19-33-55_image_01",
            Place.MARKET,
            sg = 4829,
            notice = true, messageShort = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(443),
                v(624),
                z(805, 59, 216, "005315", 2289, 3871, 31, Sign.CLOCK, tier = 'B'),
                z(986, 58, 216, "005321", 5023, 2184, 24, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-33-55_image_02",
            Place.MARKET,
            sg = 4829,
            notice = true, messageShort = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(443),
                v(624),
                z(805, 59, 216, "005315", 2289, 3871, 31, Sign.CLOCK, tier = 'B'),
                z(986, 58, 216, "005321", 5023, 2184, 24, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-33-55_image_03",
            Place.MARKET,
            sg = 4829,
            notice = true, messageShort = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(443),
                v(624),
                z(805, 59, 216, "005314", 2289, 3871, 31, Sign.CLOCK, tier = 'B'),
                z(986, 58, 216, "005320", 5023, 2184, 24, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-33-55_image_04",
            Place.MARKET,
            sg = 4829,
            notice = true, messageShort = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(443),
                v(624),
                z(805, 59, 216, "005314", 2289, 3871, 31, Sign.CLOCK, tier = 'B'),
                z(986, 58, 216, "005320", 5023, 2184, 24, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-33-55_image_05",
            Place.MARKET,
            sg = 4829,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(443, 59, 99, "005124", 2782, 2587, 27, Sign.CLOCK, tier = 'B'),
                z(624, 58, 99, "005307", 2906, 2692, 31, tier = 'B'),
                z(805, 59, 216, "005313", 2289, 3871, 31, Sign.CLOCK, tier = 'B'),
                z(986, 58, 216, "005319", 5023, 2184, 24, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-33-55_image_06",
            Place.MARKET,
            sg = 4829,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(411, 58, 216, "005319", 5023, 2184, 24, tier = 'B'),
                z(592, 56, 91, "005820", 2413, 2651, 39, tier = 'B'),
                z(773, 54, 148, "010641", 2526, 3788, 19, tier = 'B'),
                z(954, 57, 81, "011507", 3058, 3214, 31, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-33-55_image_07",
            Place.MARKET,
            sg = 4829,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(471, 56, 91, "005819", 2413, 2651, 39, tier = 'B'),
                z(652, 54, 148, "010640", 2526, 3788, 19, tier = 'B'),
                z(833, 57, 81, "011506", 3058, 3214, 31, tier = 'B'),
                z(1014, 57, 98, "011742", 3010, 3600, 34, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-33-55_image_08",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_09",
            Place.BID,
            currentBidValue = 54,
            bidField = 55,
            notice = false,
        ),
        Expected(
            "reports/19-33-55_image_10",
            Place.CONFIRM,
            confirmWindow = 55,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_11",
            Place.BID,
            currentBidValue = 54,
            bidField = 55,
            notice = false,
        ),
        Expected(
            "reports/19-33-55_image_12",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_13",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_14",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_15",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_16",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_17",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_18",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_19",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-33-55_image_20",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-39-28_image_01",
            Place.BID,
            currentBidValue = 52,
            bidField = 53,
            notice = true,
        ),
        Expected(
            "reports/19-39-28_image_02",
            Place.BID,
            currentBidValue = 52,
            bidField = 53,
            notice = true,
        ),
        Expected(
            "reports/19-39-28_image_03",
            Place.BID,
            currentBidValue = 52,
            bidField = 53,
            notice = false,
        ),
        Expected(
            "reports/19-39-28_image_04",
            Place.CONFIRM,
            confirmWindow = 53,
            notice = null,
        ),
        Expected(
            "reports/19-39-28_image_05",
            Place.MARKET,
            sg = 4271,
            notice = true, messageShort = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(460),
                v(641),
                z(822, 53, 99, "013343", 3361, 3585, 31, Sign.CLOCK, tier = 'B'),
                z(1004, 53, 90, "013435", 4157, 2650, 32, Sign.CLOCK, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_06",
            Place.MARKET,
            sg = 4271,
            notice = true, messageShort = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(460),
                v(641),
                z(822, 53, 99, "013343", 3361, 3585, 31, Sign.CLOCK, tier = 'B'),
                z(1004, 53, 90, "013435", 4157, 2650, 32, Sign.CLOCK, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_07",
            Place.MARKET,
            sg = 4271,
            notice = true, messageShort = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(460),
                v(641),
                z(822, 53, 99, "013342", 3361, 3585, 31, Sign.CLOCK, tier = 'B'),
                z(1004, 53, 90, "013434", 4157, 2650, 32, Sign.CLOCK, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_08",
            Place.MARKET,
            sg = 4271,
            notice = true, messageShort = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(460),
                v(641),
                z(822, 53, 99, "013342", 3361, 3585, 31, Sign.CLOCK, tier = 'B'),
                z(1004, 53, 90, "013434", 4157, 2650, 32, Sign.CLOCK, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_09",
            Place.MARKET,
            sg = 4271,
            notice = null,
            sorting = Sorting.RANK,
            rows = listOf(
                z(460, 56, 99, "~", 3398, 2803, 32, Sign.CLOCK, tier = 'B'),
                z(641, 57, 110, "~", 3698, 3670, 27, Sign.CLOCK, tier = 'B'),
                z(822, 53, 99, "013341", 3361, 3585, 31, Sign.CLOCK, tier = 'B'),
                z(1004, 53, 90, "013433", 4157, 2650, 32, Sign.CLOCK, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_10",
            Place.MARKET,
            sg = 4271,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(415, 53, 90, "013432", 4157, 2650, 32, Sign.CLOCK, tier = 'B'),
                z(597, 51, 139, "013524", 2457, 3263, 44, tier = 'B'),
                z(778, 57, 89, "013643", 2956, 2904, 23, tier = 'B'),
                z(959, 51, 141, "014129", 3467, 2629, 25, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_11",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-39-28_image_12",
            Place.BID,
            currentBidValue = 51,
            bidField = 52,
            notice = false,
        ),
        Expected(
            "reports/19-39-28_image_13",
            Place.CONFIRM,
            confirmWindow = 52,
            notice = null,
        ),
        Expected(
            "reports/19-39-28_image_14",
            Place.MARKET,
            sg = 4219,
            notice = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(468),
                v(649),
                z(831, 51, 141, "014127", 3467, 2629, 25, Sign.CLOCK, tier = 'B'),
                z(1012, 56, 216, "014204", 2272, 2844, 45, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_15",
            Place.MARKET,
            sg = 4219,
            notice = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(468),
                v(649),
                z(831, 51, 141, "014126", 3467, 2629, 25, Sign.CLOCK, tier = 'B'),
                z(1012, 56, 216, "014203", 2272, 2844, 45, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_16",
            Place.MARKET,
            sg = 4219,
            notice = true,
            sorting = Sorting.RANK,
            rows = listOf(
                v(468),
                v(649),
                z(831, 51, 141, "014126", 3467, 2629, 25, Sign.CLOCK, tier = 'B'),
                z(1012, 56, 216, "014203", 2272, 2844, 45, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_17",
            Place.MARKET,
            sg = 4219,
            notice = false,
            sorting = Sorting.RANK,
            rows = listOf(
                z(468, 51, 139, "013520", 2457, 3263, 44, tier = 'B'),
                z(649, 57, 89, "013639", 2956, 2904, 23, tier = 'B'),
                z(831, 51, 141, "*", 3467, 2629, 25, Sign.CLOCK, tier = 'B'),
                z(1012, 56, 216, "014202", 2272, 2844, 45, tier = 'B'),
            ),
        ),
        Expected(
            "reports/19-39-28_image_18",
            Place.UNKNOWN,
            notice = null,
        ),
        Expected(
            "reports/19-39-28_image_19",
            Place.BID,
            currentBidValue = 56,
            bidField = 57,
            notice = false,
        ),
        Expected(
            "reports/19-39-28_image_20",
            Place.CONFIRM,
            confirmWindow = 57,
            notice = null,
        ),
    )
}
