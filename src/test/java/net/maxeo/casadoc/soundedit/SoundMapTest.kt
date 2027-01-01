package net.maxeo.casadoc.soundedit

import net.maxeo.casadoc.media.Mp4
import net.maxeo.casadoc.video.SaveFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI
import kotlin.math.sin

class SoundMapTest {
    @get:Rule val folder = TemporaryFolder()
    private val noise = java.util.Random(3).let { r -> ShortArray(44_100 * 25) { (r.nextInt(20_000) - 10_000).toShort() } }

    private fun map(b: ShortArray, rate: Int = 44_100): SoundMap {
        val m = SoundMap.Maker(rate, 1)
        for (at in b.indices step 1000) m.add(b.copyOfRange(at, minOf(at + 1000, b.size)), minOf(1000, b.size - at))
        return m.end()
    }

    @Test fun measuresAndMarks() {
        val m = map(noise)
        assertEquals(25_000_000L, m.length)
        assertEquals(2500, m.peaks.size)
        assertEquals(2, m.marks.size)
        for (x in m.marks) assertArrayEquals(x.sound, noise.copyOfRange(x.frame.toInt(), x.frame.toInt() + 128))
        // un suono forte solo nel secondo 3 sta nei picchi del secondo 3
        val one = map(ShortArray(44_100 * 5) { if (it in 44_100 * 3 until 44_100 * 4) 32_000 else 0 })
        assertEquals(300 until 400, one.peaks.indices.filter { one.peaks[it].toInt() != 0 }.let { it.first()..it.last() })
        // nel silenzio non c'è niente a cui riconoscersi
        assertTrue(map(ShortArray(44_100 * 25)).marks.isEmpty())
    }

    @Test fun goesOnDiskAndBack() {
        val m = map(noise)
        val back = SoundMap.read(ByteArrayOutputStream().also(m::write).toByteArray().inputStream())
        assertEquals(m.frames, back.frames)
        assertArrayEquals(m.peaks, back.peaks)
        assertEquals(1250, m.loud.size)
        assertArrayEquals(m.loud, back.loud)
        assertArrayEquals(m.voice, back.voice)
        assertArrayEquals(m.marks[1].sound, back.marks[1].sound)
    }

    @Test fun findsAMarkOrSaysItCannot() {
        val m = map(noise).marks[0]
        val near = noise.copyOfRange(m.frame.toInt() - 5000, m.frame.toInt() + 5000)
        assertEquals(5000, SoundMap.find(m.sound, near, near.size, 1))
        // un decodificatore che parte da un altro punto sbaglia di qualche unità
        assertEquals(5000, SoundMap.find(m.sound, ShortArray(near.size) { (near[it] + it % 3 - 1).toShort() }, near.size, 1))
        assertEquals(-1, SoundMap.find(m.sound, noise.copyOfRange(0, 9000), 9000, 1))
        // un tono che si ripete uguale sta in più posti
        val tone = ShortArray(20_000) { (sin(2 * PI * it / 100) * 9000).toInt().toShort() }
        assertEquals(-1, SoundMap.find(tone.copyOfRange(5000, 5128), tone, tone.size, 1))
    }

    private val tags = SoundTags("Titolo è", "Chi", "Dove", ByteArray(70_000) { it.toByte() }.also { it[0] = 0xFF.toByte() }, listOf(SoundChapter(0, "Uno"), SoundChapter(1_500_000, "Due")))

    @Test fun anOggKeepsItsPagesAfterTheNewTags() {
        fun page(flags: Int, number: Int, body: ByteArray): ByteArray {
            val lacing = ByteArray(body.size / 255 + 1) { i -> if (i < body.size / 255) -1 else (body.size % 255).toByte() }
            val p = "OggS".toByteArray() + byteArrayOf(0, flags.toByte()) + ByteArray(8) + byteArrayOf(9, 9, 9, 9) + byteArrayOf(number.toByte(), 0, 0, 0) + ByteArray(4) + byteArrayOf(lacing.size.toByte()) + lacing + body
            val crc = SoundTags.oggCrc(p)
            for (i in 0 until 4) p[22 + i] = (crc shr 8 * i).toByte()
            return p
        }
        val f = folder.newFile("a.opus")
        val sound = ByteArray(1000) { it.toByte() }
        f.writeBytes(page(2, 0, "OpusHead".toByteArray() + ByteArray(11)) + page(0, 1, "OpusTags".toByteArray() + ByteArray(8)) + page(4, 2, sound))
        tags.put(f, SaveFormat.OPUS, 3_000_000)
        val b = f.readBytes()
        var at = 0
        var number = 0
        var words = ByteArray(0)
        var last = ByteArray(0)
        while (at < b.size) {
            val sizes = b.copyOfRange(at + 27, at + 27 + (b[at + 26].toInt() and 255))
            val end = at + 27 + sizes.size + sizes.sumOf { it.toInt() and 255 }
            val p = b.copyOfRange(at, end)
            val crc = p.copyOfRange(22, 26)
            for (i in 22 until 26) p[i] = 0
            val right = SoundTags.oggCrc(p)
            assertArrayEquals(ByteArray(4) { (right shr 8 * it).toByte() }, crc)
            assertEquals(number++, p[18].toInt())
            last = p.copyOfRange(27 + sizes.size, p.size)
            if (number in 2..99 && end < b.size) words += last
            at = end
        }
        assertArrayEquals(sound, last)
        val text = String(words, Charsets.UTF_8)
        assertTrue("TITLE=Titolo è" in text && "CHAPTER002=00:00:01.500" in text && "CHAPTER002NAME=Due" in text && "METADATA_BLOCK_PICTURE=" in text)
    }

    @Test fun anMp4GetsTagsAndChapters() {
        val f = folder.newFile("a.m4a")
        f.writeBytes(ByteArrayOutputStream().also { o -> DataOutputStream(o).run { writeInt(12); writeBytes("free"); writeInt(0); writeInt(16); writeBytes("moov"); writeInt(8); writeBytes("free") } }.toByteArray())
        tags.put(f, SaveFormat.M4A, 3_000_000)
        assertEquals(listOf(0.0 to "Uno", 1.5 to "Due"), Mp4.chapters(f).map { it.start to it.title })
        assertEquals(f.length() - 12, java.nio.ByteBuffer.wrap(f.readBytes()).getInt(12).toLong())
    }

    /** Il silenzio del codificatore si dice nel modo che i lettori riconoscono, anche senza titoli. */
    @Test fun anMp4SaysWhereTheSoundIs() {
        val f = folder.newFile("b.m4a")
        f.writeBytes(ByteArrayOutputStream().also { o -> DataOutputStream(o).run { writeInt(8); writeBytes("moov") } }.toByteArray())
        SoundTags().put(f, SaveFormat.M4A, 1, SoundGap(2048, 700, 44_100))
        // un file corto ha l'indice in testa: passa in fondo, e il suono resta dov'era
        val s = folder.newFile("corto.m4a")
        s.writeBytes(ByteArrayOutputStream().also { o -> DataOutputStream(o).run { writeInt(16); writeBytes("moov"); writeInt(8); writeBytes("skip"); writeInt(12); writeBytes("mdat"); writeInt(77) } }.toByteArray())
        tags.put(s, SaveFormat.M4A, 3_000_000)
        val b = s.readBytes()
        assertEquals(listOf("free", "mdat", "moov", "skip"), listOf(4, 20, 32, 40).map { String(b, it, 4, Charsets.ISO_8859_1) })
        assertEquals(b.size - 28, java.nio.ByteBuffer.wrap(b).getInt(28))
        assertEquals(listOf("Uno", "Due"), Mp4.chapters(s).map { it.title })
        val text = String(f.readBytes(), Charsets.ISO_8859_1)
        assertTrue("iTunSMPB" in text && " 00000000 00000800 000002BC 000000000000AC44 00000000" in text)
    }

    @Test fun aFlacAndAnMp3KeepTheirSound() {
        val f = folder.newFile("a.flac")
        val sound = ByteArray(500) { 7 }
        f.writeBytes("fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 34) + ByteArray(34) { 1 } + sound)
        tags.put(f, SaveFormat.FLAC, 3_000_000)
        val b = f.readBytes()
        var at = 4
        val kinds = ArrayList<Int>()
        do {
            val last = b[at].toInt() and 128 != 0
            kinds += b[at].toInt() and 127
            at += 4 + ((b[at + 1].toInt() and 255 shl 16) or (b[at + 2].toInt() and 255 shl 8) or (b[at + 3].toInt() and 255))
        } while (!last)
        assertEquals(listOf(0, 4, 6), kinds)
        assertArrayEquals(sound, b.copyOfRange(at, b.size))
        val m = folder.newFile("a.mp3").apply { writeBytes(sound) }
        tags.put(m, SaveFormat.MP3, 3_000_000)
        val x = m.readBytes()
        assertEquals("ID3", String(x, 0, 3))
        assertEquals(x.size - 500 - 10, (0 until 4).fold(0) { n, i -> n shl 7 or x[6 + i].toInt() })
        assertArrayEquals(sound, x.copyOfRange(x.size - 500, x.size))
        // in un WAV non si scrive niente
        val w = folder.newFile("a.wav").apply { writeBytes(sound) }
        tags.put(w, SaveFormat.WAV, 1)
        assertArrayEquals(sound, w.readBytes())
    }
}
