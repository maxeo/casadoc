package net.maxeo.casadoc.video

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LooksTest {
    private val s = 1_000_000L
    private val a = File("/v/a.mp4")

    private fun project(t: Transition?) = VideoProject("p", "x", listOf(
        Clip("c0", a, 10 * s, 14 * s, effects = listOf(Effect(EffectKind.GRAY, 11 * s, 12 * s))),
        Clip("c1", a, 0, 2 * s, transition = t),
    ))

    @Test fun effettiNeiTempiDelFile() {
        val l = ClipLooks(project(null), 0)
        assertTrue(l.at(0).plain)
        assertEquals(setOf(EffectKind.GRAY), l.at(1_500_000).effects.map { it.kind }.toSet())
        assertTrue(l.at(2 * s).plain)
    }

    @Test fun laTransizioneStaACavalloDelTaglio() {
        val p = project(Transition(TransitionKind.DISSOLVE, s))
        val before = ClipLooks(p, 0)
        val after = ClipLooks(p, 1)
        // mezzo secondo prima del taglio comincia, sul taglio è piena
        assertNull(before.at(3_400_000).transition)
        assertEquals(TransitionKind.DISSOLVE, before.at(3_600_000).transition)
        assertEquals(0.2f, before.at(3_600_000).amount, 0.01f)
        assertFalse(before.at(3_600_000).incoming)
        assertEquals(1f, after.at(0).amount, 0.01f)
        assertTrue(after.at(0).incoming)
        assertEquals(0.2f, after.at(400_000).amount, 0.01f)
        assertNull(after.at(600_000).transition)
        // la durata del video non cambia
        assertEquals(6 * s, p.length)
    }

    @Test fun laTransizioneNonSuperaMetaDelPiuCorto() {
        val p = project(Transition(TransitionKind.BLACK, 10 * s))
        // il secondo pezzo dura 2 s: al massimo 1 s, mezzo per parte
        assertEquals(500_000L, ClipLooks.half(p, 1, p.clips[1].transition!!))
        assertEquals(3_500_000L..4_500_000L, ClipLooks.span(p, 1))
    }

    @Test fun ilFotogrammaFermoTieneGliEffettiDelSuoPezzo() {
        val p = VideoProject("p", "x", listOf(
            Clip("c0", a, 10 * s, 14 * s, effects = listOf(Effect(EffectKind.GRAY, 11 * s, 14 * s))),
            Clip("c1", a, 0, 2 * s, effects = listOf(Effect(EffectKind.SEPIA, 0, s)), transition = Transition(TransitionKind.WIPE, s)),
        ))
        assertEquals(setOf(EffectKind.SEPIA), ClipLooks(p, 0).effectsAfter.map { it.kind }.toSet())
        assertEquals(setOf(EffectKind.GRAY), ClipLooks(p, 1).effectsBefore.map { it.kind }.toSet())
        assertTrue(ClipLooks(p, 0).effectsBefore.isEmpty())
        assertTrue(ClipLooks(p, 1).effectsAfter.isEmpty())
    }

    @Test fun iLampiSiAccendonoESiSpengono() {
        val after = ClipLooks(project(Transition(TransitionKind.FLASH, s)), 1)
        val flashes = (0 until 500_000 step 20_000).map { after.at(it.toLong()).flash }.toSet()
        assertEquals(setOf(true, false), flashes)
    }

    @Test fun pianoDiEsportazione() {
        val info = mapOf(
            "/v/4k.mp4" to SourceInfo(3840, 2160, 0, 40_000_000, false, true),
            "/v/hdr.mp4" to SourceInfo(1920, 1080, 90, 20_000_000, true, true),
        )
        fun of(p: VideoProject, light: Boolean) = ExportPlan.of(p, { info[it.path.replace('\\', '/')] }, light)!!
        val k = VideoProject("k", "", listOf(Clip("a", File("/v/4k.mp4"), 0, 10 * s)))
        val same = of(k, false)
        assertEquals(3840 to 2160, same.width to same.height)
        assertTrue(same.plainCut)
        // circa 40 Mbit/s per 10 secondi, più l'audio
        assertEquals(50_000_000.0 + 160_000, same.bytes.toDouble(), 1_000_000.0)
        val light = of(k, true)
        assertEquals(1920 to 1080, light.width to light.height)
        assertFalse(light.plainCut)
        assertTrue(light.bytes < same.bytes / 6)
        // ruotato: si vede in verticale; l'HDR si perde solo ricomprimendo
        val h = of(VideoProject("h", "", listOf(Clip("a", File("/v/hdr.mp4"), 0, s, effects = listOf(Effect(EffectKind.GRAY, 0, s))))), false)
        assertEquals(1080 to 1920, h.width to h.height)
        assertTrue(h.losesHdr)
        assertFalse(of(VideoProject("h", "", listOf(Clip("a", File("/v/hdr.mp4"), 0, s))), false).losesHdr)
    }

    @Test
    fun coloriDegliEffetti() {
        // senza effetti non cambia niente; un effetto solo è la sua matrice; due si fanno uno dopo l'altro
        assertArrayEquals(EffectColors.matrix(EffectKind.BLUR), colorMatrix(emptyList()), 0f)
        assertArrayEquals(EffectColors.matrix(EffectKind.SEPIA), colorMatrix(listOf(Effect(EffectKind.SEPIA, 0, 1), Effect(EffectKind.BLUR, 0, 1))), 1e-6f)
        val m = colorMatrix(listOf(Effect(EffectKind.BRIGHTER, 0, 1), Effect(EffectKind.GRAY, 0, 1)))
        fun apply(m: FloatArray, c: FloatArray) = FloatArray(3) { i -> (0 until 3).sumOf { (m[i * 5 + it] * c[it]).toDouble() }.toFloat() + m[i * 5 + 4] }
        val c = floatArrayOf(200f, 40f, 90f)
        assertArrayEquals(apply(EffectColors.matrix(EffectKind.BRIGHTER), apply(EffectColors.matrix(EffectKind.GRAY), c)), apply(m, c), 1e-3f)
    }
}
