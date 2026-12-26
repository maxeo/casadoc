package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

class EffectsTest {
    private val a = File("/v/a.mp4")
    private val s = 1_000_000L
    private fun one(vararg effects: Effect) = VideoProject("p", "", listOf(Clip("c", a, 0, 10 * s, effects = effects.toList())))
    private fun effects(p: VideoProject) = p.clips.single().effects
    private fun apply(m: FloatArray, vararg c: Float) = FloatArray(3) { m[it * 5] * c[0] + m[it * 5 + 1] * c[1] + m[it * 5 + 2] * c[2] + m[it * 5 + 4] }

    @Test fun unProgettoVecchioSiScriveUguale() {
        val text = Json.compact(VideoProjects.write(one(Effect(EffectKind.SEPIA, 0, s))))
        assertTrue(text, """"effects":[{"kind":"SEPIA","start":0,"end":1000000}]""" in text)
        assertEquals(one(Effect(EffectKind.SEPIA, 0, s)), VideoProjects.read(Json.parse(text)))
    }

    @Test fun leRegolazioniTornanoTutte() {
        val p = one(Effect(EffectKind.COLOR, 0, s, .7f, ColorTuning(-.2f, .3f, 1f, -1f)), Effect(EffectKind.KEY, s, 2 * s, key = ColorKey(0x0A00FF, .1f, .9f, 0f)), Effect(EffectKind.GRAIN, 0, s, .25f))
        assertEquals(p, VideoProjects.read(VideoProjects.write(p)))
        val strange = Json.compact(VideoProjects.write(p)).replace("0.25", "7").replace("#0a00ff", "verde").replace("\"GRAIN\"", "\"GRAIN\"")
        val read = effects(VideoProjects.read(Json.parse(strange)))
        assertEquals(1f, read.single { it.kind == EffectKind.GRAIN }.amount)
        assertEquals(ColorKey.GREEN, read.single { it.kind == EffectKind.KEY }.key.color)
        assertEquals(2, effects(VideoProjects.read(Json.parse(strange.replace("\"GRAIN\"", "\"DOMANI\"")))).size)
    }

    @Test fun lIntensitaVaDaNienteATutto() {
        for (kind in EffectKind.PRESETS) {
            assertArrayEquals(EffectColors.matrix(kind), colorMatrix(listOf(Effect(kind, 0, 1))), 1e-6f)
            assertArrayEquals(EffectColors.matrix(EffectKind.BLUR), EffectColors.matrix(Effect(kind, 0, 1, 0f)), 0f)
            val half = apply(EffectColors.matrix(Effect(kind, 0, 1, .5f)), 100f, 50f, 200f)
            val full = apply(EffectColors.matrix(kind), 100f, 50f, 200f)
            assertArrayEquals(floatArrayOf((full[0] + 100) / 2, (full[1] + 50) / 2, (full[2] + 200) / 2), half, 1e-3f)
        }
        assertTrue(one(Effect(EffectKind.GRAY, 0, s, 0f)).let { ClipLooks(it, 0).at(1).plain })
    }

    @Test fun iCursoriDelColoreVannoDalVersoGiusto() {
        assertArrayEquals(EffectColors.matrix(EffectKind.BLUR), EffectColors.matrix(ColorTuning()), 1e-6f)
        fun of(t: ColorTuning) = apply(EffectColors.matrix(t), 150f, 100f, 60f)
        assertTrue(of(ColorTuning(brightness = .5f)).toList().zip(listOf(150f, 100f, 60f)).all { (now, was) -> now > was })
        val strong = of(ColorTuning(contrast = .5f))
        assertTrue(strong[0] > 150 && strong[2] < 60)
        val grey = of(ColorTuning(saturation = -1f))
        assertEquals(grey[0], grey[1], 1e-3f)
        assertEquals(grey[1], grey[2], 1e-3f)
        val warm = of(ColorTuning(warmth = 1f))
        assertTrue(warm[0] > 150 && warm[2] < 60)
        // il grigio medio resta dov'è cambiando contrasto e saturazione
        assertArrayEquals(FloatArray(3) { 127.5f }, apply(EffectColors.matrix(ColorTuning(contrast = -.8f, saturation = .6f)), 127.5f, 127.5f, 127.5f), 1e-2f)
    }

    @Test fun cambiareUnTrattoLasciaIlResto() {
        val p = Edits.effect(one(Effect(EffectKind.GRAY, 0, 10 * s)), 4 * s, 6 * s, Effect(EffectKind.GRAY, 0, 0, .5f))
        assertEquals(listOf(Effect(EffectKind.GRAY, 0, 4 * s), Effect(EffectKind.GRAY, 4 * s, 6 * s, .5f), Effect(EffectKind.GRAY, 6 * s, 10 * s)), effects(p))
        assertEquals(3, Edits.effectRuns(p).size)
        assertEquals(.5f, Edits.effectOver(p, 4 * s, 6 * s, EffectKind.GRAY)!!.amount)
        assertNull(Edits.effectOver(p, 3 * s, 6 * s, EffectKind.GRAY))
        // rimesso com'era torna un tratto solo
        assertEquals(one(Effect(EffectKind.GRAY, 0, 10 * s)), Edits.effect(p, 4 * s, 6 * s, EffectKind.GRAY))
    }

    @Test fun unAspettoPrendeIlPostoDellAltro() {
        val p = one(Effect(EffectKind.SEPIA, 0, 10 * s), Effect(EffectKind.VIGNETTE, 0, 10 * s, .5f))
        val q = Edits.choose(p, 0, 10 * s, Effect(EffectKind.FILM, 0, 0))
        assertEquals(setOf(EffectKind.FILM, EffectKind.VIGNETTE), effects(q).map { it.kind }.toSet())
        assertEquals(setOf(EffectKind.FILM, EffectKind.VIGNETTE, EffectKind.COLOR), effects(Edits.choose(q, 0, 10 * s, EffectShapes.first(EffectKind.COLOR))).map { it.kind }.toSet())
    }

    @Test fun gliEffettiSiCambianoMentreSiGuarda() {
        var trial = listOf(Effect(EffectKind.GRAIN, 0, 10 * s, .1f))
        val looks = ClipLooks(one(), 0) { trial }
        assertEquals(.1f, looks.at(s).effects.single().amount)
        trial = trial.map { it.copy(amount = .9f) }
        assertEquals(.9f, looks.at(s).effects.single().amount)
    }

    @Test fun separandoIlColoreToltoNonResta() {
        val clip = Clip("c", a, 0, 4 * s, second = SecondView(File("/v/b.mp4"), 0), effects = listOf(Effect(EffectKind.KEY, 0, 4 * s), Effect(EffectKind.GLOW, 0, 4 * s)))
        val p = Edits.separate(VideoProject("p", "", listOf(clip)), 0, 10 * s) { "n" }
        assertEquals(listOf(listOf(EffectKind.GLOW), listOf(EffectKind.GLOW)), p.clips.map { c -> c.effects.map { it.kind } })
    }

    @Test fun laGranaDipendeSoloDalTempo() {
        for (rate in listOf(24, 25, 30, 50, 60)) for (frame in 0..2_000) {
            val at = frame * 1_000_000L / rate
            // un microsecondo di arrotondamento fra anteprima ed esportazione non cambia il disegno
            assertEquals("$rate $frame", EffectShapes.grainPattern(at), EffectShapes.grainPattern(at + 1))
            if (at > 0) assertEquals("$rate $frame", EffectShapes.grainPattern(at), EffectShapes.grainPattern(at - 1))
        }
        assertNotEquals(EffectShapes.grainPattern(s), EffectShapes.grainPattern(s + 50_000))
    }

    @Test fun iQuadrettiSonoQuadratiEConPiuIntensitaPiuGrandi() {
        for (picture in listOf(16f / 9, 9f / 16, 1f, 4f / 3)) for (amount in listOf(.1f, .5f, 1f)) {
            val (across, down) = EffectShapes.mosaic(picture, amount)
            assertEquals("$picture $amount", 1f, picture * down / across, .07f)
        }
        assertTrue(EffectShapes.mosaic(1f, 1f).first < EffectShapes.mosaic(1f, .2f).first)
    }

    @Test fun lImmagineSenzaLeBande() {
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 1f), EffectShapes.part(16f / 9, 16f / 9), 1e-6f)
        val tall = EffectShapes.part(9f / 16, 16f / 9)
        assertEquals(.316f, tall[2] - tall[0], 1e-3f)
        assertEquals(1f, tall[3] - tall[1], 1e-6f)
    }

    @Test fun unColoreSpentoSiRiconosceDallaLuce() {
        assertEquals(1f, EffectShapes.key(ColorKey(0xF0F0F0))[3], 1e-6f)
        assertTrue(abs(EffectShapes.key(ColorKey())[3] - .15f) < 1e-6f)
    }

    /** Quanto resta di [color] togliendo [key], con la stessa formula dello shader. */
    private fun left(color: Int, key: ColorKey): Float {
        val shape = EffectShapes.key(key)
        fun tint(c: Int): FloatArray {
            val (r, g, b) = listOf(16, 8, 0).map { (c shr it and 255) / 255f }
            return floatArrayOf(-.1146f * r - .3854f * g + .5f * b, .5f * r - .4542f * g - .0458f * b, (.2126f * r + .7152f * g + .0722f * b) * shape[3])
        }
        val away = sqrt(tint(color).zip(tint(key.color)) { a, b -> (a - b) * (a - b) }.sum())
        val t = ((away - shape[0]) / shape[1]).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    @Test fun ilColoreToltoLasciaLeTinteVicineEIGrigi() {
        for (key in listOf(ColorKey(), ColorKey(0x16A034), ColorKey(0x1040E0))) {
            for (keep in listOf(0xFFFFFF, 0x808080, 0xE0B088, 0xD09060)) assertEquals("$key ${keep.toString(16)}", 1f, left(keep, key), .02f)
            assertEquals(0f, left(key.color, key), 1e-6f)
        }
        // il cielo sopra il telo verde, e il telo un po' in ombra
        assertEquals(1f, left(0x8CB8D4, ColorKey(0x16A034)), .02f)
        assertTrue(left(0x107826, ColorKey(0x16A034)) < .05f)
    }

    @Test fun conLaFotocameraRestanoQuelliDiOggi() {
        assertEquals("GRAY SEPIA BRIGHTER VIVID FILM BLUR", EffectKind.CAMERA.joinToString(" "))
        assertTrue(EffectKind.CAMERA.none { it.textured })
    }
}
