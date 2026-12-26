package net.maxeo.casadoc.video.sound

import net.maxeo.casadoc.video.sound.Synth.db
import net.maxeo.casadoc.video.sound.Synth.rms
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class FiltersTest {
    /** Quello che somma le tracce: finché ci sta non tocca un campione, e oltre abbassa senza tagliare. */
    @Test fun sommaDelleTracce() {
        val quiet = FloatArray(4800) { kotlin.math.sin(it * .05f) * .99f }
        assertArrayEquals(quiet, quiet.copyOf().also { Limiter(48_000, 1, ceiling = 1f).process(it, 0, it.size) }, 0f)
        val loud = FloatArray(48_000) { kotlin.math.sin(it * .05f) * 2.4f }
        val out = loud.copyOf().also { Limiter(48_000, 1, ceiling = 1f).process(it, 0, it.size) }
        assertTrue(out.all { kotlin.math.abs(it) <= 1f })
        // l'onda resta un'onda: di campioni schiacciati contro il massimo ce ne sono pochi
        assertTrue(out.drop(4800).count { kotlin.math.abs(it) > .9999f } < 4800)
    }

    private val rate = 48_000

    private fun voiceGain(frequency: Double): Double {
        val x = Synth.sine(rate, 1.0, frequency, .3)
        val y = x.copyOf()
        VoiceFilter(rate, 1).process(y, 0, y.size)
        return db(rms(y, rate / 2, rate)) - db(rms(x, rate / 2, rate))
    }

    @Test fun voceTogliBassiAlzaParlato() {
        val low = voiceGain(40.0)
        val mid = voiceGain(3000.0)
        println("voce più chiara: 40 Hz %.1f dB, 3 kHz %+.1f dB, 500 Hz %+.1f dB".format(low, mid, voiceGain(500.0)))
        assertTrue("40 Hz attenuati: $low", low < -10)
        assertTrue("3 kHz alzati: $mid", mid in 2.5..5.0)
    }

    @Test fun voceStereoABlocchi() {
        val x = Synth.plus(Synth.speech(rate, 2.0), Synth.white(rate * 2, .01))
        val stereo = FloatArray(x.size * 2) { x[it / 2] * if (it % 2 == 0) 1f else -.5f }
        val whole = stereo.copyOf()
        VoiceFilter(rate, 2).process(whole, 0, x.size)
        val parts = stereo.copyOf()
        val f = VoiceFilter(rate, 2)
        var at = 0
        for (n in generateSequence(1) { it * 3 % 1000 + 1 }) {
            val m = minOf(n, x.size - at)
            f.process(parts, at * 2, m)
            at += m
            if (at == x.size) break
        }
        assertArrayEquals(whole, parts, 0f)
    }

    @Test fun limitatoreNonSuperaIlTetto() {
        val loud = Synth.plus(Synth.sine(rate, 2.0, 220.0, .9), Synth.white(rate * 2, .2))
        val y = loud.copyOf()
        Limiter(rate, 1, 12f).process(y, 0, y.size)
        val top = y.maxOf { abs(it) }
        println("limitatore: picco in uscita %.4f (tetto %.4f)".format(top, Limiter.CEILING))
        assertTrue(top <= Limiter.CEILING)
        // stereo: il tetto vale per tutti e due i canali
        val stereo = FloatArray(loud.size * 2) { loud[it / 2] * if (it % 2 == 0) 1f else 3f }
        Limiter(rate, 2, 6f).process(stereo, 0, loud.size)
        assertTrue(stereo.all { abs(it) <= Limiter.CEILING })
    }

    @Test fun limitatoreLasciaStareIlPiano() {
        val x = Synth.sine(rate, 1.0, 440.0, .3)
        val y = x.copyOf()
        Limiter(rate, 1, -6f).process(y, 0, y.size)
        for (i in x.indices) assertEquals(x[i] * .501187f, y[i], 1e-5f)
        // il guadagno resta fra -20 e +12
        val z = x.copyOf()
        Limiter(rate, 1, -40f).process(z, 0, z.size)
        assertEquals(.03f, z.maxOf { abs(it) }, .001f)
    }

    @Test fun limitatoreRisalePiano() {
        val x = Synth.sine(rate, 2.0, 440.0, .2)
        for (i in 0 until rate / 10) x[i] *= 20f
        Limiter(rate, 1, 0f).process(x, 0, x.size)
        val after = (0..20).map { db(rms(x, rate / 10 + it * rate / 50, rate / 10 + (it + 1) * rate / 50) / (.2 / Math.sqrt(2.0))) }
        println("limitatore, risalita dopo il colpo (dB ogni 20 ms): ${after.map { "%.1f".format(it) }}")
        assertTrue(after.first() < -3)
        assertTrue(abs(after.last()) < .5)
        // sale senza tornare giù (a parte lo scarto della misura a finestre)
        for (i in 1 until after.size) assertTrue(after[i] >= after[i - 1] - .2)
    }
}
