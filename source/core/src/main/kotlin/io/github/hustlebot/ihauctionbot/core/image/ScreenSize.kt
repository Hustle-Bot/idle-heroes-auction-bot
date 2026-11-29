package io.github.hustlebot.ihauctionbot.core.image

import kotlin.math.abs

/**
 * Nov 29 (owner: a guild member has a Pixel 10): which phone screens the recognition is made for. Every screenshot is
 * stretched to the reference size 2712 x 1220 before it is read. The digits are learned for the reference phone and –
 * from the same screenshots shrunk – for 2424 x 1080 (Pixel 10 and other phones of this shape that are 1080 pixels
 * high). Measured on the shrunk test images: at 2424 x 1080 all numbers read; numbers of an image that was not learned
 * correct or unreadable, never wrong. Without those templates only 18 of 42 images were read completely.
 */
object ScreenSize {
    enum class Verdict {
        /** The reference phone (2712 x 1220) or a screen of unknown size – nothing to say. */
        REFERENCE,

        /** Same shape, 1080 pixels high (e.g. Pixel 10, 2424 x 1080): learned from shrunk screenshots, not from a real phone. */
        SMALL_LEARNED,

        /** Same shape, but another number of pixels (e.g. 2856 x 1280): many numbers may be unreadable – the bot then does not bid. */
        OTHER_SIZE,

        /** Another shape: the game's layout moves – positions and numbers may be wrong. */
        OTHER_SHAPE,
    }

    /** Height of the smaller screen the digits are also learned for. */
    const val SMALL_HEIGHT = 1080

    /** Up to this much (relative) away from the reference shape still counts as the same shape (about 20:9). */
    private const val SHAPE_TOLERANCE = 0.015

    /** Up to this many pixels away from a learned height still counts as that height. */
    private const val HEIGHT_TOLERANCE = 8

    /** Is a screen of [long] x [short] pixels about the shape the bot is made for (2712 x 1220, 20:9)? */
    fun shapeMatches(long: Int, short: Int): Boolean {
        if (long <= 0 || short <= 0) return true
        val reference = Image.REF_WIDTH.toDouble() / Image.REF_HEIGHT
        return abs(long.toDouble() / short / reference - 1.0) <= SHAPE_TOLERANCE
    }

    /** What the bot can expect on a screen of [long] x [short] pixels (long side, short side). */
    fun verdict(long: Int, short: Int): Verdict = when {
        long <= 0 || short <= 0 -> Verdict.REFERENCE
        !shapeMatches(long, short) -> Verdict.OTHER_SHAPE
        abs(short - Image.REF_HEIGHT) <= HEIGHT_TOLERANCE -> Verdict.REFERENCE
        abs(short - SMALL_HEIGHT) <= HEIGHT_TOLERANCE -> Verdict.SMALL_LEARNED
        else -> Verdict.OTHER_SIZE
    }
}
