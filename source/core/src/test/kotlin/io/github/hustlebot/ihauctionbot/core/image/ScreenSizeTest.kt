package io.github.hustlebot.ihauctionbot.core.image

import io.github.hustlebot.ihauctionbot.core.image.ScreenSize.Verdict
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ScreenSizeTest {

    @Test
    fun `screens of real phones`() {
        assertEquals(Verdict.REFERENCE, ScreenSize.verdict(2712, 1220), "reference phone")
        assertEquals(Verdict.REFERENCE, ScreenSize.verdict(0, 0), "size unknown - no warning")
        assertEquals(Verdict.SMALL_LEARNED, ScreenSize.verdict(2424, 1080), "Pixel 10")
        assertEquals(Verdict.SMALL_LEARNED, ScreenSize.verdict(2400, 1080), "20:9, 1080 high")
        assertEquals(Verdict.OTHER_SIZE, ScreenSize.verdict(2856, 1280), "Pixel 10 Pro")
        assertEquals(Verdict.OTHER_SIZE, ScreenSize.verdict(3200, 1440), "20:9, 1440 high")
        assertEquals(Verdict.OTHER_SHAPE, ScreenSize.verdict(2340, 1080), "19.5:9")
        assertEquals(Verdict.OTHER_SHAPE, ScreenSize.verdict(2560, 1600), "tablet")
    }
}
