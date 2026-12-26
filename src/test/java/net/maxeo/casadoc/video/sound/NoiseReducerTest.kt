package net.maxeo.casadoc.video.sound

import net.maxeo.casadoc.video.sound.Synth.db
import net.maxeo.casadoc.video.sound.Synth.rms
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sqrt

class NoiseReducerTest {
    private val rate = 48_000

    /** Passa [x] a blocchi delle lunghezze di [blocks], ripetute, e poi la coda. */
    private fun reduce(x: FloatArray, rate: Int = this.rate, channels: Int = 1, blocks: IntArray = intArrayOf(4096)): FloatArray {
        val reducer = NoiseReducer(rate, channels)
        val out = FloatArray(x.size)
        var written = 0
        var at = 0
        var b = 0
        val frames = x.size / channels
        while (at < frames) {
            val n = minOf(blocks[b++ % blocks.size], frames - at)
            val buffer = FloatArray(reducer.capacity(n) * channels)
            val m = reducer.process(x, at * channels, n, buffer)
            buffer.copyInto(out, written * channels, 0, m * channels)
            written += m
            at += n
        }
        val buffer = FloatArray(reducer.latency * channels)
        val m = reducer.finish(buffer)
        assertEquals("in uscita quanto in entrata", frames, written + m)
        buffer.copyInto(out, written * channels, 0, m * channels)
        return out
    }

    private fun span(rate: Int, from: Double, to: Double) = (from * rate).toInt() until (to * rate).toInt()

    /** Le pause dopo il primo secondo, con un margine dai bordi. */
    private fun pauses(rate: Int): List<IntRange> {
        val edges = listOf(0.0) + Synth.talks.flatMap { listOf(it.first, it.second) } + Synth.SECONDS
        return edges.chunked(2).map { (a, b) -> span(rate, maxOf(a, 1.0) + .06, b - .06) }.filter { it.first < it.last }
    }

    private fun talks(rate: Int) = Synth.talks.map { span(rate, it.first + .05, it.second - .05) }

    private fun energyDb(x: FloatArray, r: IntRange) = db(rms(x, r.first, r.last + 1))

    private fun correlation(a: FloatArray, b: FloatArray, ranges: List<IntRange>): Double {
        var ab = 0.0; var aa = 0.0; var bb = 0.0
        for (r in ranges) for (i in r) {
            ab += a[i].toDouble() * b[i]; aa += a[i].toDouble() * a[i]; bb += b[i].toDouble() * b[i]
        }
        return ab / sqrt(aa * bb)
    }

    private fun check(name: String, rate: Int, noise: FloatArray) {
        val clean = Synth.speech(rate)
        val noisy = Synth.plus(clean, noise)
        val out = reduce(noisy, rate)
        val drops = pauses(rate).map { energyDb(noisy, it) - energyDb(out, it) }
        val changes = talks(rate).map { energyDb(out, it) - energyDb(clean, it) }
        val before = correlation(noisy, clean, talks(rate))
        val after = correlation(out, clean, talks(rate))
        println("$name a $rate Hz: rumore giù di ${drops.map { "%.1f".format(it) }} dB; parlato cambiato di ${changes.map { "%.2f".format(it) }} dB; correlazione col pulito %.4f → %.4f".format(before, after))
        for (d in drops) assertTrue("nelle pause il rumore scende di almeno 10 dB: $d", d >= 10)
        for (c in changes) assertTrue("nel parlato l'energia cambia poco: $c", c in -2.0..2.0)
        assertTrue("la forma resta: $after", after >= .95)
    }

    @Test fun rumoreBiancoScende() = check("bianco", rate, Synth.white((rate * Synth.SECONDS).toInt(), .01))

    @Test fun rumoreRosaScende() = check("rosa", rate, Synth.pink((rate * Synth.SECONDS).toInt(), .01))

    @Test fun rumoreForte() {
        val n = (rate * Synth.SECONDS).toInt()
        check("forte bianco+rosa", rate, Synth.plus(Synth.white(n, .015, 3), Synth.pink(n, .02, 5)))
    }

    @Test fun altreFrequenze() {
        for (r in listOf(44_100, 16_000)) check("bianco", r, Synth.white((r * Synth.SECONDS).toInt(), .01))
    }

    @Test fun nessunRitardo() {
        val noisy = Synth.plus(Synth.speech(rate), Synth.white((rate * Synth.SECONDS).toInt(), .01))
        val out = reduce(noisy)
        assertEquals(noisy.size, out.size)
        val r = span(rate, 1.0, 2.6)
        var best = 0
        var bestValue = Double.NEGATIVE_INFINITY
        for (lag in -1500..1500) {
            var s = 0.0
            for (i in r) s += noisy[i].toDouble() * out[i + lag]
            if (s > bestValue) {
                bestValue = s
                best = lag
            }
        }
        assertEquals("picco della correlazione incrociata a ritardo 0", 0, best)
    }

    @Test fun blocchiStraniUgualiAUnBloccoSolo() {
        val noisy = Synth.plus(Synth.speech(rate, 4.0), Synth.white(rate * 4, .01))
        val whole = reduce(noisy, blocks = intArrayOf(noisy.size))
        assertArrayEquals(whole, reduce(noisy, blocks = intArrayOf(1, 7, 333, 4097, 2, 1024, 255)), 0f)
        // anche più corto della latenza
        val short = noisy.copyOf(300)
        assertArrayEquals(reduce(short, blocks = intArrayOf(300)), reduce(short, blocks = intArrayOf(1, 13)), 0f)
    }

    @Test fun stereoComeDueMono() {
        val a = Synth.plus(Synth.speech(rate, 3.0), Synth.white(rate * 3, .01, 1))
        val b = Synth.plus(Synth.speech(rate, 3.0), Synth.pink(rate * 3, .02, 2))
        val both = FloatArray(a.size * 2) { if (it % 2 == 0) a[it / 2] else b[it / 2] }
        val out = reduce(both, channels = 2, blocks = intArrayOf(999))
        assertArrayEquals(reduce(a), FloatArray(a.size) { out[it * 2] }, 0f)
        assertArrayEquals(reduce(b), FloatArray(b.size) { out[it * 2 + 1] }, 0f)
    }

    @Test fun silenzioResta() {
        val out = reduce(FloatArray(rate))
        assertTrue(out.all { it == 0f })
    }
}
