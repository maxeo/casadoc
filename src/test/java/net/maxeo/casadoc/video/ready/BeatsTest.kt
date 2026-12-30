package net.maxeo.casadoc.video.ready

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class BeatsTest {
    private val rate = 44_100

    /** Una musica di [seconds] secondi con un colpo ogni 60/[perMinute], il primo dopo [first] secondi, su un fondo più piano. */
    private fun beat(perMinute: Int, seconds: Int = 30, first: Double = 0.37, background: Float = 0.02f): FloatArray {
        val random = Random(3)
        val samples = FloatArray(rate * seconds) { (sin(2 * PI * 220 * it / rate) * background).toFloat() }
        var t = first
        while (t < seconds) {
            val from = (t * rate).toInt()
            for (i in 0 until rate / 12) if (from + i < samples.size) samples[from + i] += (random.nextFloat() * 2 - 1) * 0.8f * exp(-i / (rate * 0.015)).toFloat()
            t += 60.0 / perMinute
        }
        return samples
    }

    private fun levels(samples: FloatArray): FloatArray {
        val l = Loudness(rate, 1)
        // a pezzi, come arrivano dal decodificatore
        var at = 0
        while (at < samples.size) {
            val part = samples.copyOfRange(at, minOf(samples.size, at + 4096))
            l.add(part)
            at += part.size
        }
        return l.finish()
    }

    private fun found(perMinute: Int, seconds: Int = 30, first: Double = 0.37) {
        val beats = Beats.find(levels(beat(perMinute, seconds, first)))
        assertNotNull("$perMinute al minuto", beats)
        beats!!
        var worst = 0.0
        var t = first
        while (t < seconds - 0.1) {
            val us = (t * 1e6).toLong()
            val near = beats.near(us, 0, seconds * 1_000_000L)!!
            worst = maxOf(worst, abs(near - us) / 1000.0)
            t += 60.0 / perMinute
        }
        println("$perMinute al minuto: periodo ${beats.period / 1000} ms, scarto massimo $worst ms")
        assertTrue("$perMinute: scarto $worst ms", worst <= 50)
        // il battito vero o il suo doppio: mai più lento, che salterebbe dei colpi
        val expected = 60e6 / perMinute
        assertTrue("$perMinute: periodo ${beats.period}", abs(beats.period - expected) < expected * 0.02 || abs(beats.period - expected / 2) < expected * 0.02)
    }

    @Test fun at90() = found(90)

    @Test fun at120() = found(120)

    @Test fun at150() = found(150)

    @Test fun at70() = found(70)

    @Test fun at180() = found(180)

    @Test fun overTwoMinutesItDoesNotDrift() = found(128, 120, 1.11)

    @Test fun noiseHasNoRhythm() {
        val r = Random(11)
        assertNull(Beats.find(levels(FloatArray(rate * 30) { (r.nextFloat() * 2 - 1) * 0.3f })))
    }

    @Test fun silenceAndASteadyToneHaveNoRhythm() {
        assertNull(Beats.find(levels(FloatArray(rate * 30))))
        assertNull(Beats.find(levels(FloatArray(rate * 30) { (sin(2 * PI * 440 * it / rate) * 0.4).toFloat() })))
    }

    @Test fun hitsAtRandomHaveNoRhythm() {
        val r = Random(5)
        val samples = FloatArray(rate * 30)
        var t = 0.0
        while (t < 29) {
            val from = (t * rate).toInt()
            for (i in 0 until rate / 20) samples[from + i] = (r.nextFloat() * 2 - 1) * 0.7f
            t += 0.15 + r.nextDouble() * 1.3
        }
        assertNull(Beats.find(levels(samples)))
    }

    @Test fun aVeryShortOneHasNoRhythm() = assertNull(Beats.find(levels(beat(120, 3))))
}
