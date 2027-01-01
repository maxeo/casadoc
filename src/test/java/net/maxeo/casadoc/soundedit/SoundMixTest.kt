package net.maxeo.casadoc.soundedit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class SoundMixTest {
    private class Memory(override val rate: Int, override val channels: Int, val all: ShortArray, private val block: Int = 1000) : SoundSource {
        override fun read(from: Long, take: (ShortArray, Int) -> Boolean) {
            var at = from.toInt() * channels
            while (at < all.size) {
                val n = minOf(block * channels, all.size - at)
                if (!take(all.copyOfRange(at, at + n), n)) return
                at += n
            }
        }
    }

    private val s = 1_000_000L
    private val a = File("a")
    private val b = File("b")

    private fun wave(rate: Int, channels: Int, seconds: Double, hertz: Double, level: Double = .5) = ShortArray((rate * seconds).toInt() * channels) { i -> (sin(2 * PI * hertz * (i / channels) / rate) * level * 32767 * if (i % channels == 1) .5 else 1.0).roundToInt().toShort() }
    private fun noise(size: Int) = java.util.Random(7).let { r -> ShortArray(size) { (r.nextInt(40000) - 20000).toShort() } }

    private fun render(mix: SoundMix, from: Long = 0, to: Long = mix.frames): ShortArray {
        val out = ArrayList<Short>()
        mix.write(from, to) { x, n -> for (i in 0 until n) out += x[i] }
        return out.toShortArray()
    }

    private fun piece(file: File, start: Long, end: Long, total: Long) = SoundPiece(SoundEdits.newId(), file, start, end, total)

    @Test fun anUntouchedFileComesOutTheSame() {
        val x = Memory(44_100, 2, noise(44_100 * 2 * 3))
        val p = SoundProject(listOf(piece(a, 0, 3 * s, 3 * s)))
        assertArrayEquals(x.all, render(SoundMix(p) { x }))
        // dividere e basta non cambia un campione
        val split = listOf(777_777L, 1_500_000, 2_222_222).fold(p, SoundEdits::split)
        assertEquals(4, split.pieces.size)
        assertArrayEquals(x.all, render(SoundMix(split) { x }))
    }

    @Test fun cutsAreExactToTheSample() {
        val x = Memory(44_100, 1, noise(44_100 * 4))
        val p = SoundEdits.cut(SoundProject(listOf(piece(a, 0, 4 * s, 4 * s))), s, 2 * s + 500_000)
        val out = render(SoundMix(p) { x })
        assertEquals(44_100 * 5 / 2, out.size)
        assertArrayEquals(x.all.copyOfRange(0, 44_100), out.copyOfRange(0, 44_100))
        // dopo la giunta, che dura 5 ms, il suono è quello giusto al suo posto
        val join = 221
        assertArrayEquals(x.all.copyOfRange(110_250 + join, 44_100 * 4), out.copyOfRange(44_100 + join, out.size))
    }

    /** Quanto salta da un campione all'altro, al più, intorno a [at]. */
    private fun jump(x: ShortArray, at: Int, channels: Int = 1) = (maxOf(1, at - 400) until minOf(x.size / channels, at + 400)).maxOf { abs(x[it * channels] - x[(it - 1) * channels]) }

    @Test fun joinsDoNotClick() {
        // un tono grave tagliato dove sta in cima e riattaccato dove sta in fondo: senza giunta sarebbe un salto di 32000
        val x = Memory(48_000, 1, wave(48_000, 1, 4.0, 100.0))
        val p = SoundProject(listOf(piece(a, 0, 1_002_500, 4 * s), piece(a, 2_007_500, 3 * s, 4 * s)))
        val out = render(SoundMix(p) { x })
        val at = 48_000 * 10_025 / 10_000
        assertTrue("${abs(x.all[at - 1] - x.all[(48_000 * 2.0075).toInt()])}", abs(x.all[at - 1] - x.all[(48_000 * 2.0075).toInt()]) > 30_000)
        assertTrue("${jump(out, at)}", jump(out, at) < 600)
        // e in fondo, dove si è tagliato in mezzo al suono, si arriva al silenzio
        assertTrue(abs(out.last().toInt()) < 200)
        // un pezzo che finisce col file non ha altro sotto: resta fermo e sfuma
        val end = render(SoundMix(SoundProject(listOf(piece(a, 0, 4 * s, 4 * s), piece(a, 2_502_500, 3 * s, 4 * s)))) { x })
        assertTrue("${jump(end, 192_000)}", jump(end, 192_000) < 600)
    }

    @Test fun anyPartIsTheSameAsTheWhole() {
        val x = Memory(44_100, 1, noise(44_100 * 3))
        val y = Memory(48_000, 2, noise(48_000 * 2 * 3))
        val p = SoundProject(listOf(piece(a, 200_000, 1_234_567, 3 * s), piece(b, 100_000, 900_000, 3 * s).copy(gain = -6f, fadeIn = 300_000), piece(a, 1_500_000, 2_500_000, 3 * s)))
        val mix = SoundMix(p) { if (it == a) x else y }
        assertEquals(48_000 to 2, mix.rate to mix.channels)
        val all = render(mix)
        assertEquals(mix.frames * 2, all.size.toLong())
        for (from in listOf(1L, 30_000L, 49_600L, 49_700L, 50_000L, 88_100L, 88_200L, 120_000L)) {
            val part = render(mix, from, minOf(mix.frames, from + 9_000))
            val right = all.copyOfRange(from.toInt() * 2, from.toInt() * 2 + part.size)
            val off = part.indices.maxOf { abs(part[it] - right[it]) }
            assertTrue("$from: $off", off <= 1)
        }
    }

    @Test fun differentFilesKeepTheirTime() {
        // mono a 22050 attaccato a stereo a 48000: un colpo resta al suo istante
        val click = ShortArray(22_050 * 2).also { it[22_050] = 20_000 }
        val x = Memory(22_050, 1, click)
        val y = Memory(48_000, 2, ShortArray(48_000 * 2))
        val p = SoundProject(listOf(piece(b, 0, s, s), piece(a, 500_000, 2 * s, 2 * s)))
        val out = render(SoundMix(p) { if (it == a) x else y })
        assertEquals(48_000 * 5 / 2 * 2, out.size)
        val top = (0 until out.size / 2).maxBy { abs(out[it * 2].toInt()) }
        assertTrue("$top", abs(top - 72_000) <= 1)
        assertEquals(out[top * 2], out[top * 2 + 1])
    }

    @Test fun volumeFadesAndFilters() {
        val x = Memory(48_000, 1, wave(48_000, 1, 3.0, 1000.0, .25))
        fun top(b: ShortArray, from: Int, to: Int) = (from until to).maxOf { abs(b[it].toInt()) } / 32767.0
        val low = render(SoundMix(SoundProject(listOf(piece(a, 0, 3 * s, 3 * s).copy(gain = -6f)))) { x })
        assertEquals(.125, top(low, 24_000, 48_000), .002)
        val faded = render(SoundMix(SoundProject(listOf(piece(a, 0, 3 * s, 3 * s).copy(fadeIn = s, fadeOut = s)))) { x })
        assertEquals(0, faded[0].toInt())
        assertEquals(.125, top(faded, 23_900, 24_100), .003)
        assertEquals(.25, top(faded, 60_000, 90_000), .002)
        assertEquals(.125, top(faded, 119_900, 120_100), .003)
        // togliendo il rumore la durata resta quella, e il suono non si sposta
        val cleaned = render(SoundMix(SoundProject(listOf(piece(a, 0, s, 3 * s).copy(clean = true, voice = true)))) { x })
        assertEquals(48_000, cleaned.size)
    }

    @Test fun aFileShorterThanItSaysEndsInSilence() {
        val x = Memory(8_000, 1, noise(8_000))
        val out = render(SoundMix(SoundProject(listOf(piece(a, 0, 2 * s, 2 * s)))) { x })
        assertEquals(16_000, out.size)
        assertTrue(out.drop(8_000).all { it.toInt() == 0 })
    }

    @Test fun theStreamIsAWavOfWhichAnyByteCanBeAsked() {
        val x = Memory(44_100, 2, noise(44_100 * 2))
        val stream = SoundStream(SoundMix(SoundProject(listOf(piece(a, 0, s, s)))) { x })
        val all = ByteArrayOutputStream().also { stream.write(0, stream.size, it) }.toByteArray()
        assertEquals(stream.size, all.size.toLong())
        assertEquals("RIFF", String(all, 0, 4))
        val shorts = ShortArray(x.all.size).also { ByteBuffer.wrap(all, 44, all.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        assertArrayEquals(x.all, shorts)
        for ((from, n) in listOf(0L to 10L, 40L to 9L, 43L to 1L, 44L to 1L, 1001L to 777L, 99_999L to 50_000L, stream.size - 3 to 3L, stream.size - 3 to 99L)) {
            val part = ByteArrayOutputStream().also { stream.write(from, n, it) }.toByteArray()
            assertArrayEquals("$from $n", all.copyOfRange(from.toInt(), minOf(from + n, stream.size).toInt()), part)
        }
    }
}
