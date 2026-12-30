package net.maxeo.casadoc.camera

import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairCapture
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairMove
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.during
import net.maxeo.casadoc.video.lookAt
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RecordedClipsTest {
    private val main = File("video.mp4")
    private val b = File("video_2.mp4")
    private val c = File("video_3.mp4")
    private val s = 1_000_000L
    /** L'orologio del sensore quando comincia la prima. */
    private val zero = 9_000_000_000_000L
    private val look = PairLook(PairLayout.INSET, .27f, .29f)

    private fun ns(us: Long) = zero + us * 1_000
    private fun shot(file: File, from: Long, to: Long, start: Long = 0, fromStart: Boolean = false, toEnd: Boolean = false) =
        SecondShot(file, ns(from), ns(to), start, fromStart, toEnd)

    private fun take(vararg shots: SecondShot, start: Long = 0, filter: CameraFilter? = null, capture: PairCapture? = null) =
        recordedClips(main, 10 * s, zero, start, filter, look, capture, shots.toList())

    /** Pezzi dello stesso file, uno attaccato all'altro, dal primo fotogramma alla fine. */
    private fun check(clips: List<Clip>, start: Long, vararg cuts: Long) {
        assertEquals(listOf(start) + cuts.toList(), clips.map { it.start })
        assertEquals(cuts.toList() + 10 * s, clips.map { it.end })
        assertTrue(clips.all { it.file == main && it.length > 0 })
        assertEquals(clips.size, clips.map { it.id }.toSet().size)
    }

    @Test fun senzaLaSecondaRestaUnPezzoSolo() {
        val clips = take()
        check(clips, 0)
        assertNull(clips.single().second)
        assertTrue(clips.single().effects.isEmpty())
    }

    @Test fun accesaPerTuttaLaRipresaRestaUnPezzoSolo() {
        val clips = take(shot(b, 42_700, 9_960_000, fromStart = true, toEnd = true), filter = CameraFilter(EffectKind.GRAY))
        check(clips, 0)
        assertEquals(SecondView(b, -42_700, look), clips.single().second)
        assertEquals(listOf(Effect(EffectKind.GRAY, 0, 10 * s)), clips.single().effects)
    }

    @Test fun laudioCominciaPrimaDelleImmagini() {
        val clips = take(shot(b, 42_700, 9_800_000, fromStart = true, toEnd = true), start = 142_500)
        check(clips, 142_500)
        assertEquals(-185_200L, clips.single().second!!.offset)
    }

    @Test fun accesaAMetaTagliaSulPrimoFotogrammaVero() {
        val clips = take(shot(b, 3 * s, 6 * s, start = 20_000), start = 100_000, filter = CameraFilter(EffectKind.FILM))
        check(clips, 100_000, 3_100_000, 6_100_000)
        assertEquals(listOf(null, b, null), clips.map { it.second?.file })
        // il primo istante del pezzo è il primo fotogramma dell'altro file
        assertEquals(20_000L, clips[1].start + clips[1].second!!.offset)
        assertEquals(clips.map { listOf(Effect(EffectKind.FILM, it.start, it.end)) }, clips.map { it.effects })
    }

    @Test fun accesaDueVolteEFinoAllaFine() {
        val clips = take(shot(c, 7 * s, 9_950_000, toEnd = true), shot(b, 1 * s, 2 * s))
        check(clips, 0, 1 * s, 2 * s, 7 * s)
        assertEquals(listOf(null, b, null, c), clips.map { it.second?.file })
        assertEquals(-7 * s, clips.last().second!!.offset)
    }

    @Test fun spentaSubitoDopoEsserePartitaConDue() {
        val clips = take(shot(b, 60_000, 2 * s, fromStart = true))
        check(clips, 0, 2 * s)
        assertEquals(listOf(b, null), clips.map { it.second?.file })
    }

    @Test fun troppoBreveOSenzaFotogrammiSiScarta() {
        check(take(shot(b, 2 * s, 2_499_999)), 0)
        check(take(SecondShot(b, 0, 0)), 0)
        check(take(shot(b, 2 * s, 2_500_000)), 0, 2 * s, 2_500_000)
        assertFalse(longEnough(0, 9 * s * 1_000))
    }

    @Test fun fermataDaUnErroreTieneQuelloFattoFinLi() {
        val clips = take(shot(b, 2 * s, 5 * s), SecondShot(c, 0, 0, toEnd = true))
        check(clips, 0, 2 * s, 5 * s)
        assertNull(clips.last().second)
    }

    @Test fun seLEncoderEraIndietroIlPezzoFinisceColSuoFile() {
        val late = shot(b, 2 * s, 5 * s, start = 10_000).copy(length = 2_410_000)
        check(take(late), 0, 2 * s, 4_400_000)
        // alla fine della ripresa un ritardo breve resta fermo sull'ultimo fotogramma
        check(take(shot(b, 6 * s, 9_950_000, toEnd = true).copy(length = 3_700_000)), 0, 6 * s)
        check(take(shot(b, 6 * s, 9_950_000, toEnd = true).copy(length = 3_000_000)), 0, 6 * s, 9 * s)
    }

    @Test fun nienteRitagliInvisibiliTraUnAccensioneELAltra() {
        val clips = take(shot(b, 50_000, 3 * s), shot(c, 3_060_000, 9_950_000))
        check(clips, 0, 3_060_000)
        assertEquals(listOf(b, c), clips.map { it.second?.file })
    }

    @Test fun iMovimentiSiRipartisconoSuiPezzi() {
        val capture = PairCapture(look)
        val right = look.copy(x = .8f)
        val halves = right.copy(layout = PairLayout.HALVES)
        for (i in 0..20) capture.sample(zero, ns(2 * s + i * 100_000L), look.copy(x = .27f + (.8f - .27f) * i / 20))
        capture.sample(zero, ns(8 * s), halves)
        val whole = take(shot(b, 0, 10 * s, fromStart = true, toEnd = true), capture = capture).single().second!!
        val clips = take(shot(b, 1 * s, 3 * s), shot(c, 7 * s, 10 * s, toEnd = true), capture = capture)
        check(clips, 0, 1 * s, 3 * s, 7 * s)
        for (clip in clips) {
            val second = clip.second ?: continue
            assertTrue(second.moves.all { it.at in clip.start..clip.end })
            for (at in clip.start until clip.end step 37_000) {
                assertEquals(whole.lookAt(at).layout, second.lookAt(at).layout)
                assertEquals("a $at", whole.lookAt(at).x, second.lookAt(at).x, .0001f)
            }
        }
        assertEquals(PairLayout.HALVES, clips.last().second!!.lookAt(9 * s).layout)
    }

    @Test fun senzaMovimentiNelPezzoRestaSoloLaDisposizione() {
        val far = look.copy(x = .8f)
        val view = SecondView(b, 0, look, listOf(PairMove(2 * s, look), PairMove(3 * s, far)))
        assertEquals(SecondView(b, 0, look), view.during(0, s))
        assertEquals(SecondView(b, 0, far), view.during(4 * s, 5 * s))
        val cut = view.during(2_500_000, 5 * s)
        assertEquals(.535f, cut.look.x, .001f)
        assertEquals(listOf(2_500_000L, 3 * s), cut.moves.map { it.at })
    }

    private fun pauses(vararg spans: Pair<Long, Long>) = Pauses().apply { spans.forEach { (from, to) -> pause(ns(from)); resume(ns(to)) } }

    @Test fun accesaDopoUnaPausaCadeDoveIlFilmatoDiceDavvero() {
        // fermo da 2 a 5 secondi: quello che succede a 6 sta a 3 secondi e 30 millesimi
        val clips = recordedClips(main, 10 * s, zero, 0, null, look, null, listOf(shot(b, 6 * s, 8 * s)), pauses(2 * s to 5 * s))
        check(clips, 0, 3_030_000, 5_030_000)
        assertEquals(-3_030_000L, clips[1].second!!.offset)
    }

    @Test fun fermateInsiemeIDueFilmatiRestanoUnPezzoSolo() {
        val second = shot(b, 0, 13 * s, fromStart = true, toEnd = true).copy(pauses = pauses(2_004_000L to 5_007_000L))
        val clips = recordedClips(main, 10 * s, zero, 0, null, look, null, listOf(second), pauses(2 * s to 5 * s))
        check(clips, 0)
        assertEquals(0L, clips.single().second!!.offset)
    }

    @Test fun seLePauseNonCoincidonoIlPezzoSiTagliaESiRiallinea() {
        val second = shot(b, 0, 13 * s, fromStart = true, toEnd = true).copy(pauses = pauses(2 * s to 5_040_000L))
        val clips = recordedClips(main, 10 * s, zero, 0, null, look, null, listOf(second), pauses(2 * s to 5 * s))
        check(clips, 0, 2_070_000)
        // nel secondo filmato manca un pezzo più lungo: lo stesso istante arriva 40 millesimi prima
        assertEquals(listOf(0L, -40_000L), clips.map { it.second!!.offset })
        assertTrue(clips.all { it.second!!.file == b })
    }

    /** La seconda si è bloccata in pausa: il suo filmato si chiude lì, il primo continua. */
    @Test fun laSecondaPersaInPausaLasciaInteraLaPrima() {
        val second = shot(b, 0, 3 * s, fromStart = true).copy(pauses = Pauses().apply { pause(ns(2 * s)) })
        val clips = recordedClips(main, 10 * s, zero, 0, null, look, null, listOf(second), pauses(2 * s to 5 * s))
        check(clips, 0, 2 * s)
        assertEquals(listOf(b, null), clips.map { it.second?.file })
    }
}
