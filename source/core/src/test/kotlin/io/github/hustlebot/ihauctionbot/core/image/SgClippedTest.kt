package io.github.hustlebot.ihauctionbot.core.image

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/**
 * Nov 25 (owner's error report 21:13, app 1.49): SG "149,808" at the top right – the green "+" covers ~2 px of the
 * last 8, which then looked like a 6, the balance was unreadable and the bot never bid. The crop is the real one
 * from that report ("learnDigits/211225_052_sg_top.png", exactly [Recognizer.SG_FIELD]).
 */
class SgClippedTest {
    // Owner 29.11.: the crop is not published – without it, these tests are skipped.
    private val crop: BufferedImage by lazy {
        val stream = javaClass.getResourceAsStream("/sg/sg_149808_clipped.png")
        org.junit.jupiter.api.Assumptions.assumeTrue(stream != null, "test screenshots are not public – skipped")
        ImageIO.read(stream!!)
    }

    @BeforeEach
    fun clearAll() = DigitReader.clearCache()

    /** A whole screenshot (2712 × 1220) with the crop at the SG field, moved [leftEdge] px to the left. */
    private fun picture(leftEdge: Int = 0, greenFrom: Int? = null): Image {
        val px = IntArray(Image.REF_WIDTH * Image.REF_HEIGHT) { 0xFF5A2E1E.toInt() }
        val f = Recognizer.SG_FIELD
        for (y in 0 until crop.height) for (x in 0 until crop.width) {
            val zx = f.x0 + x - leftEdge
            if (zx in 0 until Image.REF_WIDTH) px[(f.y0 + y) * Image.REF_WIDTH + zx] = crop.getRGB(x, y)
        }
        // the green "+" of the top bar, covering more of the last digit
        greenFrom?.let { fromPos -> for (y in f.y0 until f.y1) for (x in fromPos until f.x1) px[y * Image.REF_WIDTH + x] = 0xFF7CC23A.toInt() }
        return Image(Image.REF_WIDTH, Image.REF_HEIGHT, px)
    }

    @Test
    fun `the real 149,808 with its last 8 cut by the green plus is read`() {
        val b = picture()
        assertNull(DigitReader.number(b, Recognizer.SG_FIELD, Font.SG, minHeight = 18), "the plain reader cannot (the bug)")
        assertEquals(149808, Recognizer.sg(b))
    }

    @Test
    fun `cut by more than 30 percent - unreadable, never a guess`() {
        assertNull(Recognizer.sg(picture(greenFrom = 2040)))
    }

    @Test
    fun `a last digit that does not reach the right end is not treated as cut`() {
        assertNull(DigitReader.numberLastCutOff(picture(leftEdge = 20), Recognizer.SG_FIELD, Font.SG, minHeight = 18))
    }
}
