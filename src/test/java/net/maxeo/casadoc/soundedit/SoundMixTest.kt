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
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class SoundMixTest {
    private class Memory(override val rate: Int, override val channels: Int, val all: ShortArray, private val block: Int = 1000, mapped: Boolean = false) : SoundSource {
        override val map = if (mapped) SoundMap.Maker(rate, channels).also { m -> for (at in all.indices step 1000 * channels) all.copyOfRange(at, minOf(at + 1000 * channels, all.size)).let { m.add(it, it.size / channels) } }.end() else null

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

    /** Una voce finta: una nota che si sente e si ferma, con le sue armoniche. */
    private fun voice(rate: Int, seconds: Int, hertz: Double, level: (Double) -> Double = { .4 }) = ShortArray(rate * seconds) { i ->
        val t = i.toDouble() / rate
        val on = if (t % 1.0 < .7) sin(PI * (t % 1.0) / .7) else 0.0
        ((1..4).sumOf { sin(2 * PI * hertz * it * t) / it } / 1.6 * on * level(t) * 32767).roundToInt().toShort()
    }

    /** L'altezza di [x] intorno a [at], in hertz: dove somiglia di più a se stesso. */
    private fun pitch(x: ShortArray, rate: Int, at: Int): Double {
        val n = rate / 10
        fun like(lag: Int) = (at until at + n).sumOf { x[it].toDouble() * x[it + lag] } / kotlin.math.sqrt((at until at + n).sumOf { x[it].toDouble() * x[it] } * (at until at + n).sumOf { x[it + lag].toDouble() * x[it + lag] })
        val best = (rate / 300..rate / 80).maxBy(::like)
        // fra un campione e l'altro
        val (a, b, c) = listOf(like(best - 1), like(best), like(best + 1))
        return rate / (best + (a - c) / (2 * (a - 2 * b + c)))
    }

    @Test fun speedChangesTheLengthAndNotTheVoice() {
        val rate = 16_000
        val x = Memory(rate, 1, voice(rate, 50, 150.0), mapped = true)
        for (speed in listOf(.5f, .75f, 1.25f, 1.5f, 2f)) {
            val p = SoundProject(listOf(piece(a, 0, 50 * s, 50 * s).copy(speed = speed)))
            val out = render(SoundMix(p) { x })
            assertEquals("$speed", (50 * rate / speed.toDouble()).toLong().toDouble(), out.size.toDouble(), 1.0)
            for (second in listOf(3, 19, 21, 39, 46)) {
                val at = ((second + .25) / speed * rate).toInt()
                assertEquals("$speed a $second", 150.0, pitch(out, rate, at), 1.5)
                // ogni nota comincia dove deve: il silenzio prima è ancora silenzio, e a metà si sente
                fun loud(t: Double) = (t / speed * rate).toInt().let { c -> (c - 80 until c + 80).maxOf { abs(out[it].toInt()) } }
                assertTrue("$speed $second ${loud(second - .15)} ${loud(second + .35)}", loud(second - .15) < 300 && loud(second + .35) > 8000)
            }
            // dove si passa da una parte all'altra non si sentono salti
            val most = (1 until x.all.size).maxOf { abs(x.all[it] - x.all[it - 1]) }
            assertTrue("$speed", (1 until out.size).maxOf { abs(out[it] - out[it - 1]) } < most * 13 / 10)
        }
    }

    @Test fun anyPartOfAFasterAudioIsTheSameAsTheWhole() {
        val x = Memory(8_000, 2, noise(8_000 * 2 * 70), mapped = true)
        val p = SoundProject(listOf(piece(a, s, 65 * s, 70 * s).copy(speed = 1.3f, fadeIn = s, fadeOut = 2 * s), piece(a, 2 * s, 9 * s, 70 * s)))
        val mix = SoundMix(p) { x }
        val all = render(mix)
        assertEquals(mix.frames * 2, all.size.toLong())
        for (from in (0L until mix.frames step 9_973) + listOf(1L, mix.frames - 100)) {
            val part = render(mix, from, minOf(mix.frames, from + 3_000))
            assertArrayEquals("$from", all.copyOfRange(from.toInt() * 2, from.toInt() * 2 + part.size), part)
        }
    }

    @Test fun tonesRaiseOnlyTheirPart() {
        fun gain(hertz: Double, change: (SoundPiece) -> SoundPiece): Double {
            val x = Memory(48_000, 1, wave(48_000, 1, 1.0, hertz, .1))
            val out = render(SoundMix(SoundProject(listOf(change(piece(a, 0, s, s))))) { x })
            return 20 * kotlin.math.log10((24_000 until 40_000).maxOf { abs(out[it].toInt()) } / 3276.7)
        }
        val (low, middle, high) = listOf<(SoundPiece) -> SoundPiece>({ it.copy(bass = 9f) }, { it.copy(mid = -6f) }, { it.copy(treble = 6f) })
        for ((hertz, want) in listOf(40.0 to listOf(9, 0, 0), 1000.0 to listOf(0, -6, 0), 14_000.0 to listOf(0, 0, 6))) assertArrayEquals("$hertz", want.map { it.toDouble() }.toDoubleArray(), doubleArrayOf(gain(hertz, low), gain(hertz, middle), gain(hertz, high)), .6)
    }

    /** Il livello di tutto [x] come nella ITU-R BS.1770: blocchi di 400 ms, e fuori quelli che non contano. */
    private fun loudness(x: ShortArray, rate: Int): Double {
        val m = SoundLevels.Meter(rate, 1)
        m.add(x, x.size)
        val steps = m.loud().map { Math.pow(10.0, SoundLevels.db(it) / 10.0) }
        val blocks = (0..steps.size - 20 step 5).map { i -> steps.subList(i, i + 20).average() }.filter { 10 * kotlin.math.log10(it) > -70 }
        val gate = 10 * kotlin.math.log10(blocks.average()) - 10
        return 10 * kotlin.math.log10(blocks.filter { 10 * kotlin.math.log10(it) > gate }.average())
    }

    @Test fun loudnessIsMeasuredLikeEveryoneDoes() {
        // un tono di 997 Hz a piena scala in un canale solo di due vale -3,01; qui da tutte e due le parti, il doppio
        assertEquals(0.0, loudness(wave(48_000, 1, 3.0, 997.0, 1.0), 48_000), .3)
        assertEquals(-20.0, loudness(wave(44_100, 1, 3.0, 997.0, .1), 44_100), .5)
    }

    @Test fun evenVolumeBringsEveryoneToTheSameLevelWithoutDistorting() {
        val rate = 16_000
        // chi parla piano, chi parla forte, e fra i due una pausa col fruscio
        val r = java.util.Random(1)
        val x = Memory(rate, 1, voice(rate, 60, 140.0) { if (it < 20) .04 else if (it < 30) 0.0 else .7 }.also { b -> for (i in b.indices) b[i] = (b[i] + r.nextGaussian() * 15).roundToInt().coerceIn(-32768, 32767).toShort() }, mapped = true)
        val p = piece(a, 0, 60 * s, 60 * s)
        val out = render(SoundMix(SoundProject(listOf(p.copy(level = true)))) { x })
        val (low, high) = loudness(out.copyOfRange(rate * 2, rate * 18), rate) to loudness(out.copyOfRange(rate * 32, rate * 58), rate)
        println("volume uniforme: prima ${loudness(x.all.copyOfRange(rate * 2, rate * 18), rate)} e ${loudness(x.all.copyOfRange(rate * 32, rate * 58), rate)} LUFS, dopo $low e $high, tutto ${loudness(out, rate)}; il massimo è ${out.maxOf { abs(it.toInt()) } / 32768f}")
        assertEquals(SoundLevels.TARGET.toDouble(), loudness(out, rate), 1.0)
        assertTrue("$low $high", abs(low - high) < 3)
        // mai oltre il tetto, nemmeno alzando ancora
        val most = (net.maxeo.casadoc.video.sound.Limiter.CEILING * 32768).roundToInt() + 1
        assertTrue(out.maxOf { abs(it.toInt()) } <= most)
        assertTrue(render(SoundMix(SoundProject(listOf(p.copy(level = true, gain = 12f, bass = 12f)))) { x }).maxOf { abs(it.toInt()) } <= most)
        // nella pausa il fruscio non viene su più di quanto si alza chi parla piano
        fun power(b: ShortArray) = 20 * kotlin.math.log10(kotlin.math.sqrt((rate * 24 until rate * 26).sumOf { b[it].toDouble() * b[it] } / (rate * 2)))
        assertTrue("${power(out) - power(x.all)}", power(out) - power(x.all) < 18.5)
    }

    @Test fun pausesAreFoundWhereTheyAre() {
        val rate = 16_000
        // silenzio da 10 a 13 e da 20 a 20,6; il resto è voce senza respiri
        val b = wave(rate, 1, 30.0, 300.0, .3).also { x -> for (i in x.indices) if (i / rate in 10 until 13 || i in rate * 20 until rate * 206 / 10) x[i] = 0 }
        val m = Memory(rate, 1, b, mapped = true).map
        val p = SoundProject(listOf(piece(a, 0, 30 * s, 30 * s)))
        fun find(p: SoundProject, least: Long, floor: Float = -40f, piece: String? = null) = SoundPauses.find(p, { m }, floor, least, piece)
        fun same(want: List<LongRange>, got: List<LongRange>) {
            assertEquals("$got", want.size, got.size)
            for ((w, g) in want.zip(got)) assertTrue("$g invece di $w", abs(w.first - g.first) <= 40_000 && abs(w.last - g.last) <= 40_000)
        }
        val long = 10_150_000L..12_850_000L
        same(listOf(long), find(p, s))
        same(listOf(long, 20_150_000L..20_450_000L), find(p, 500_000))
        assertEquals(emptyList<LongRange>(), find(p, 4 * s))
        // dividere a metà della pausa non la nasconde, e a velocità doppia dura la metà
        same(listOf(long), find(SoundEdits.split(p, 11 * s), 2 * s))
        same(listOf(5_150_000L..6_350_000L), find(SoundEdits.change(p, null) { it.copy(speed = 2f) }, s))
        // quella di un pezzo solo, e quella in cima, che se ne va tutta
        val two = SoundEdits.insert(SoundProject(listOf(piece(a, 10 * s, 20 * s, 30 * s), piece(a, 0, 30 * s, 30 * s))), 10 * s, listOf(SoundEdits.quiet(4 * s)))
        same(listOf(0L..2_850_000L), find(two, s, piece = two.pieces[0].id))
        // un silenzio messo apposta resta
        same(listOf(0L..2_850_000L, 24_150_000L..26_850_000L), find(two, s))
        val left = SoundEdits.cutAll(two, find(two, s))
        assertEquals(two.length - find(two, s).sumOf { it.last - it.first }, left.length)
        assertEquals(emptyList<LongRange>(), find(left, s))
    }

    @Test fun theBedGoesDownWhenSomeoneSpeaks() {
        val rate = 16_000
        // parla da 5 a 10 e da 20 a 25
        val x = Memory(rate, 1, voice(rate, 30, 150.0).also { b -> for (i in b.indices) if (i / rate !in 5 until 10 && i / rate !in 20 until 25) b[i] = 0 }, mapped = true)
        val y = Memory(rate, 2, wave(rate, 2, 7.0, 5000.0, .5), mapped = true)
        val bed = SoundBed(b, 7 * s, at = 2 * s, gain = -6f, repeat = true)
        val p = SoundProject(listOf(piece(a, 0, 30 * s, 30 * s)), bed)
        val mix = SoundMix(p) { if (it == a) x else y }
        assertEquals(rate to 2, mix.rate to mix.channels)
        val all = render(mix)
        assertEquals(30 * rate * 2, all.size)
        /** Quanto c'è della nota del sottofondo in un decimo di secondo, da [at]. */
        fun music(b: ShortArray, at: Double): Double {
            val from = (at * rate).toInt()
            val (x1, y1) = listOf<(Double) -> Double>(::sin, ::cos).map { f -> (from until from + rate / 10).sumOf { b[it * 2] * f(2 * PI * 5000 * it / rate) } }
            return 20 * log10(sqrt(x1 * x1 + y1 * y1) * 2 / (rate / 10) / 32768 + 1e-9)
        }
        println("sottofondo: ${listOf(1.0, 3.0, 7.0, 15.0, 22.0, 28.0).map { it to music(all, it) }}")
        assertTrue(music(all, 1.0) < -80)
        // mezza scala, sei decibel sotto: -12; parlando quattordici di meno
        for (at in listOf(3.0, 15.0, 28.0)) assertEquals("$at", -12.0, music(all, at), .5)
        for (at in listOf(6.3, 7.3, 22.3)) assertEquals("$at", -26.0, music(all, at), 1.5)
        // se non si vuole resta com'è
        assertEquals(-12.0, music(render(SoundMix(p.copy(bed = bed.copy(duck = false))) { if (it == a) x else y }), 7.3), 1.0)
        // qualunque pezzo è uguale al tutto, e chi smette a metà non lascia niente appeso
        for (from in listOf(1L, 30_000L, 99_000L, 143_999L, 320_000L, mix.frames - 500)) {
            val part = render(mix, from, minOf(mix.frames, from + 9_000))
            val off = part.indices.maxOf { abs(part[it] - all[from.toInt() * 2 + it]) }
            assertTrue("$from: $off", off <= 2)
        }
        assertEquals("basta", runCatching { mix.write { _, _ -> error("basta") } }.exceptionOrNull()?.message)
        Thread.sleep(300)
        assertTrue(Thread.getAllStackTraces().keys.none { it.name == "sound-bed" })
    }

    @Test fun twoLoudSoundsTogetherStayUnderTheTop() {
        val x = Memory(16_000, 1, wave(16_000, 1, 5.0, 300.0, .9))
        val y = Memory(16_000, 1, wave(16_000, 1, 2.0, 440.0, .9))
        val out = render(SoundMix(SoundProject(listOf(piece(a, 0, 5 * s, 5 * s)), SoundBed(b, 2 * s, gain = 6f, duck = false))) { if (it == a) x else y })
        assertTrue(out.maxOf { abs(it.toInt()) } <= (net.maxeo.casadoc.video.sound.Limiter.CEILING * 32768).roundToInt() + 1)
        // finito il sottofondo resta il suono di sopra
        assertEquals(.89, out.drop(16_000 * 3).maxOf { abs(it.toInt()) } / 32768.0, .02)
    }

    @Test fun aSilenceIsSilentAndNothingMoves() {
        val x = Memory(44_100, 1, noise(44_100 * 4))
        val p = SoundEdits.insert(SoundProject(listOf(piece(a, 0, 4 * s, 4 * s))), 2 * s, listOf(SoundEdits.quiet(s)))
        val out = render(SoundMix(p) { x })
        val join = 221
        assertEquals(44_100 * 5, out.size)
        assertArrayEquals(x.all.copyOfRange(0, 88_200), out.copyOfRange(0, 88_200))
        assertTrue((88_200 + join until 132_300).all { out[it].toInt() == 0 })
        assertArrayEquals(x.all.copyOfRange(88_200 + join, 44_100 * 4), out.copyOfRange(132_300 + join, out.size))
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
