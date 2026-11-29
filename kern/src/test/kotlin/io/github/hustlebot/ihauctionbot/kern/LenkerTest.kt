package io.github.hustlebot.ihauctionbot.kern

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

/**
 * Nov 23: another driver ([Lenker]) inside the bidding bot's safety frame – the frame stays: tap lock, stale screenshots,
 * reload gap, unknown screens; the driver's own lock sees every action (also the bot's own reconnect Confirm).
 */
class LenkerTest {

    private val start: Instant = LocalDateTime.of(2026, 11, 23, 20, 0).atZone(BERLIN).toInstant()

    /** Shows the screens one after the other (the last one stays). */
    private class Leser(vararg schirme: Bildschirm) : BildschirmLeser {
        val schlange = ArrayDeque(schirme.toList())
        var jetzt: Bildschirm = schlange.first()
        override fun lies(): Bildschirm {
            if (schlange.isNotEmpty()) jetzt = schlange.removeFirst()
            return jetzt
        }
    }

    /** A driver that taps what [plan] says and records what it was asked. */
    private class Probe(
        val plan: (Bildschirm) -> Ergebnis,
        val kennt: (Bildschirm) -> Ergebnis? = { null },
        val verbietet: (Aktion) -> String? = { null },
    ) : Lenker {
        override val name = "probe"
        val gesehen = ArrayList<Ort>()
        val gesperrtGefragt = ArrayList<Aktion>()
        var neu = 0
        override fun handeln(bild: Bildschirm, jetzt: Instant, ruhig: Boolean): Ergebnis {
            gesehen += bild.ort
            return plan(bild)
        }
        override fun unbekannt(bild: Bildschirm, jetzt: Instant, ruhig: Boolean): Ergebnis? = kennt(bild)
        override fun sperre(aktion: Aktion, bild: Bildschirm): String? {
            gesperrtGefragt += aktion
            return verbietet(aktion)
        }
        override fun neuBeginnen() {
            neu++
        }
    }

    private val markt = Bildschirm(
        Ort.MARKT,
        knoepfe = mapOf(Knopf.AKTUALISIEREN to Punkt(1688, 231), Knopf.FILTER to Punkt(2180, 231)),
        sortierung = Sortierung.RANG,
    )

    private fun bot(leser: BildschirmLeser, lenker: Lenker?, regeln: List<Suchregel> = emptyList(), neuverbinden: Int = 0, log: MutableList<String> = ArrayList()) =
        AuktionsBot(regeln, StoppBedingung(), leser, protokoll = { log += it }, maxNeuverbindungen = neuverbinden, lenker = lenker)

    @Test
    fun `without a driver nothing changes - no rule means stop`() {
        val e = bot(Leser(markt), null).schritt(start)
        assertEquals(Ergebnis.Fertig(StoppGrund.KEINE_REGEL), e)
    }

    @Test
    fun `with a driver no rule is needed - the driver decides and its tap goes out`() {
        val log = ArrayList<String>()
        val probe = Probe({ Ergebnis.Handeln(Aktion.Tippen(Punkt(400, 600), "probe tap"), 500) })
        val e = bot(Leser(markt), probe, log = log).schritt(start)
        assertEquals(Ergebnis.Handeln(Aktion.Tippen(Punkt(400, 600), "probe tap"), 500), e)
        assertEquals(listOf(Ort.MARKT), probe.gesehen)
        assertEquals(1, probe.gesperrtGefragt.size, "the driver's lock saw the tap")
        assertTrue(log.any { it.contains("Start: probe") }, log.toString())
    }

    @Test
    fun `the tap lock stays - a driver tap into the top bar is held back`() {
        val probe = Probe({ Ergebnis.Handeln(Aktion.Tippen(Punkt(2400, 60), "into the purchase bar"), 500) })
        val e = bot(Leser(markt), probe).schritt(start)
        assertTrue(e is Ergebnis.Warten && e.grund.contains("Tap locked"), "$e")
    }

    @Test
    fun `the driver's own lock refuses - the bot stops and taps nothing`() {
        val probe = Probe(
            plan = { Ergebnis.Handeln(Aktion.Tippen(Punkt(1641, 682), "Bid"), 500) },
            verbietet = { if (it.grund == "Bid") "read-only mode" else null },
        )
        val b = bot(Leser(markt), probe)
        assertEquals(Ergebnis.Fertig(StoppGrund.LENKER_SPERRE), b.schritt(start))
        assertEquals(Ergebnis.Fertig(StoppGrund.LENKER_SPERRE), b.schritt(start.plusSeconds(1)))
        assertEquals(1, b.gesperrteTipps)
    }

    @Test
    fun `the lock also sees the bot's own paths - Confirm after Lost connection`() {
        val weg = Bildschirm(Ort.VERBINDUNG_WEG, knoepfe = mapOf(Knopf.BESTAETIGEN to Punkt(1356, 760)))
        val probe = Probe(plan = { Ergebnis.Warten("look", 1000) }, verbietet = { if (it.grund.startsWith("Confirm")) "no Confirm" else null })
        val b = bot(Leser(weg), probe, neuverbinden = 5)
        var t = start
        var e: Ergebnis = Ergebnis.Pausiert
        repeat(200) {
            e = b.schritt(t)
            if (e is Ergebnis.Fertig) return@repeat
            t = t.plusMillis((e as? Ergebnis.Warten)?.ms ?: 1000)
        }
        assertEquals(Ergebnis.Fertig(StoppGrund.LENKER_SPERRE), e)
        assertTrue(probe.gesehen.isEmpty(), "the driver itself was never asked on that dialog")
    }

    @Test
    fun `stale screenshot - after the driver's tap the same picture is not acted on`() {
        val probe = Probe({ Ergebnis.Handeln(Aktion.Tippen(Punkt(400, 600), "probe tap"), 500) })
        val b = bot(Leser(markt, markt), probe)
        assertTrue(b.schritt(start) is Ergebnis.Handeln)
        val e = b.schritt(start.plusMillis(700))
        assertTrue(e is Ergebnis.Warten && e.grund.contains("before the last tap"), "$e")
        assertEquals(1, probe.gesehen.size, "the driver was not asked on the old picture")
    }

    @Test
    fun `reload gap - a second refresh within 5 s is held back`() {
        val markt2 = markt.copy(zeilen = listOf(Zeile(314, 12, null, 100, true, listOf(1, 2, 3), Zeichen.KEINS, tippen = Punkt(1356, 374))))
        val probe = Probe({ Ergebnis.Handeln(Aktion.Tippen(it.knopf(Knopf.AKTUALISIEREN)!!, "refresh"), 500) })
        val b = bot(Leser(markt, markt2), probe)
        assertTrue(b.schritt(start) is Ergebnis.Handeln)
        val e = b.schritt(start.plusMillis(1500))
        assertTrue(e is Ergebnis.Warten && e.grund.contains("too early"), "$e")
    }

    @Test
    fun `unknown screen - the driver may know it, otherwise tap nothing as before`() {
        val fremd = Bildschirm.UNBEKANNT
        val kennt = Probe(plan = { Ergebnis.Warten("x", 1000) }, kennt = { Ergebnis.Handeln(Aktion.Tippen(Punkt(80, 640), "close"), 500) })
        assertEquals(Ergebnis.Handeln(Aktion.Tippen(Punkt(80, 640), "close"), 500), bot(Leser(fremd), kennt).schritt(start))

        val kenntNicht = Probe(plan = { Ergebnis.Warten("x", 1000) })
        val e = bot(Leser(fremd), kenntNicht).schritt(start)
        assertTrue(e is Ergebnis.Unsicher, "$e")
        assertTrue(kenntNicht.gesehen.isEmpty())
        assertTrue(kenntNicht.gesperrtGefragt.isEmpty())
    }

    @Test
    fun `long loading screen - the driver is told to start again`() {
        val laden = Bildschirm(Ort.LADEN)
        val probe = Probe({ Ergebnis.Warten("look", 1000) })
        val leser = Leser(*Array(80) { laden }, markt)
        val b = bot(leser, probe)
        var t = start
        repeat(81) {
            val e = b.schritt(t)
            t = t.plusMillis(((e as? Ergebnis.Warten)?.ms ?: (e as? Ergebnis.Unsicher)?.ms ?: 1000).coerceAtLeast(1000))
        }
        assertEquals(1, probe.neu)
        assertNull(probe.gesehen.firstOrNull { it != Ort.MARKT })
    }
}
