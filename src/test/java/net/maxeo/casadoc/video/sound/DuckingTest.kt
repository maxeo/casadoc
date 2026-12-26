package net.maxeo.casadoc.video.sound

import net.maxeo.casadoc.video.sound.Synth.db
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class DuckingTest {
    private val rate = 16_000

    private fun levels(x: FloatArray, blocks: Int = 777): FloatArray {
        val meter = VoiceMeter(rate)
        var at = 0
        while (at < x.size) {
            val n = minOf(blocks, x.size - at)
            meter.add(x, at, n)
            at += n
        }
        return meter.levels()
    }

    private fun us(seconds: Double) = (seconds * 1_000_000).toLong()

    private fun assertSmooth(curve: DuckCurve) {
        for (i in 1 until curve.gains.size) {
            val jump = abs(db(curve.gains[i].toDouble()) - db(curve.gains[i - 1].toDouble()))
            assertTrue("salto di $jump dB al punto $i", jump <= 2.0)
        }
    }

    @Test fun musicaGiuQuandoSiParla() {
        val x = Synth.plus(Synth.speech(rate), Synth.white((rate * Synth.SECONDS).toInt(), .01))
        val levels = levels(x)
        assertEquals((Synth.SECONDS * 50).toInt(), levels.size)
        val curve = Ducking.curve(levels)
        for ((a, b) in Synth.talks) {
            // la prima sillaba comincia piano: da quando si sente
            var t = a + .06
            while (t < b - .02) {
                assertTrue("giù mentre si parla a $t s: ${curve.gainAt(us(t))}", db(curve.gainAt(us(t)).toDouble()) <= -13)
                t += .01
            }
        }
        // prima che si parli e dopo la fine, col solo rumore, la musica resta com'è
        for (t in listOf(.1, .5, .8, 10.5, 10.9)) assertEquals("su col solo rumore a $t s", 1f, curve.gainAt(us(t)), 1e-4f)
        // fra due tratti risale
        assertTrue(curve.gainAt(us(3.25)) > .9f)
        assertSmooth(curve)
        println("ducking: a 2 s %.1f dB, a 3,25 s %.1f dB, a 0,9 s %.1f dB".format(db(curve.gainAt(us(2.0)).toDouble()), db(curve.gainAt(us(3.25)).toDouble()), db(curve.gainAt(us(.9)).toDouble())))
    }

    @Test fun soloRumoreNonAbbassa() {
        for (noise in listOf(Synth.white(rate * 10, .03), Synth.pink(rate * 10, .05))) {
            val curve = Ducking.curve(levels(noise))
            assertTrue(curve.gains.all { it == 1f })
        }
        // e nemmeno dopo un pezzo muto
        val muted = FloatArray(rate * 3) + Synth.pink(rate * 5, .02)
        assertTrue(Ducking.curve(levels(muted)).gains.all { it == 1f })
    }

    @Test fun parlatoDopoUnMuto() {
        val talk = Synth.plus(Synth.speech(rate, 3.0), Synth.white(rate * 3, .005))
        val curve = Ducking.curve(levels(FloatArray(rate * 2) + talk))
        assertTrue(db(curve.gainAt(us(3.5)).toDouble()) <= -13)
        assertEquals(1f, curve.gainAt(us(1.0)), 1e-4f)
        assertSmooth(curve)
    }

    @Test fun blocchiQualsiasi() {
        val x = Synth.plus(Synth.speech(rate, 4.0), Synth.white(rate * 4, .01))
        assertArrayEquals(levels(x, x.size), levels(x, 1), 0f)
    }

    @Test fun curvaNelTempo() {
        val curve = DuckCurve(20_000, floatArrayOf(1f, .5f, .2f))
        assertEquals(1f, curve.gainAt(-1), 0f)
        assertEquals(1f, curve.gainAt(5_000), 0f)
        assertEquals(1f, curve.gainAt(10_000), 0f)
        assertEquals(.75f, curve.gainAt(20_000), 1e-6f)
        assertEquals(.5f, curve.gainAt(30_000), 1e-6f)
        assertEquals(.2f, curve.gainAt(55_000), 1e-6f)
        assertEquals(1f, curve.gainAt(60_000), 0f)
        assertEquals(1f, DuckCurve.NONE.gainAt(0), 0f)
    }
}
