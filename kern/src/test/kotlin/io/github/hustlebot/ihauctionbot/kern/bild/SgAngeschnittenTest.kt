package io.github.hustlebot.ihauctionbot.kern.bild

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/**
 * Nov 25 (owner's error report 21:13, app 1.49): SG "149,808" at the top right – the green "+" covers ~2 px of the
 * last 8, which then looked like a 6, the balance was unreadable and the bot never bid. The crop is the real one
 * from that report ("lernziffern/211225_052_sg_oben.png", exactly [Erkenner.SG_FELD]).
 */
class SgAngeschnittenTest {
    // Owner 29.11.: the crop is not published – without it, these tests are skipped.
    private val ausschnitt: BufferedImage by lazy {
        val strom = javaClass.getResourceAsStream("/sg/sg_149808_angeschnitten.png")
        org.junit.jupiter.api.Assumptions.assumeTrue(strom != null, "test screenshots are not public – skipped")
        ImageIO.read(strom!!)
    }

    @BeforeEach
    fun leeren() = ZiffernLeser.zwischenspeicherLeeren()

    /** A whole screenshot (2712 × 1220) with the crop at the SG field, moved [links] px to the left. */
    private fun bild(links: Int = 0, gruenAb: Int? = null): Bild {
        val px = IntArray(Bild.REF_BREITE * Bild.REF_HOEHE) { 0xFF5A2E1E.toInt() }
        val f = Erkenner.SG_FELD
        for (y in 0 until ausschnitt.height) for (x in 0 until ausschnitt.width) {
            val zx = f.x0 + x - links
            if (zx in 0 until Bild.REF_BREITE) px[(f.y0 + y) * Bild.REF_BREITE + zx] = ausschnitt.getRGB(x, y)
        }
        // the green "+" of the top bar, covering more of the last digit
        gruenAb?.let { ab -> for (y in f.y0 until f.y1) for (x in ab until f.x1) px[y * Bild.REF_BREITE + x] = 0xFF7CC23A.toInt() }
        return Bild(Bild.REF_BREITE, Bild.REF_HOEHE, px)
    }

    @Test
    fun `the real 149,808 with its last 8 cut by the green plus is read`() {
        val b = bild()
        assertNull(ZiffernLeser.zahl(b, Erkenner.SG_FELD, Schrift.SG, minHoehe = 18), "the plain reader cannot (the bug)")
        assertEquals(149808, Erkenner.sg(b))
    }

    @Test
    fun `cut by more than 30 percent - unreadable, never a guess`() {
        assertNull(Erkenner.sg(bild(gruenAb = 2040)))
    }

    @Test
    fun `a last digit that does not reach the right end is not treated as cut`() {
        assertNull(ZiffernLeser.zahlLetzteAngeschnitten(bild(links = 20), Erkenner.SG_FELD, Schrift.SG, minHoehe = 18))
    }
}
