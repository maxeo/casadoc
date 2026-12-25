package net.maxeo.casadoc.convert.mp3

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import kotlin.math.log10

class Mp3EncoderTest {
    @get:Rule val folder = TemporaryFolder()

    private fun encode(s: Signal, bitrate: Int, chunk: Int = 4096): File = folder.newFile().also { file ->
        Mp3Encoder(file, s.rate, s.channels, bitrate).use { encoder ->
            for (from in s.samples.indices step chunk) {
                val n = minOf(chunk, s.samples.size - from)
                encoder.write(s.samples.copyOfRange(from, from + n), n)
            }
            encoder.finish()
        }
    }

    private fun crc(bytes: ByteArray) = CRC32().also { it.update(bytes) }.value

    /** Le impronte dei file che scrive l'originale in Go (go-mp3 79f7272, senza assembler) con gli stessi segnali. */
    @Test
    fun matchesOriginal() {
        val golden = listOf(
            Triple(Signals.tones(), 32, 0x0e6e4f02L), Triple(Signals.tones(), 128, 0x78892da3L), Triple(Signals.tones(), 192, 0xd3a39f74L), Triple(Signals.tones(), 320, 0xa11b27cbL),
            Triple(Signals.tones(48000, 1), 64, 0x91bcaed2L),
            Triple(Signals.tones(32000), 96, 0x09036020L),
            Triple(Signals.sweep(), 48, 0xc453d306L), Triple(Signals.sweep(), 192, 0x454d333dL),
            Triple(Signals.noise(), 128, 0xc2578275L), Triple(Signals.noise(), 320, 0xcf076ef5L),
            Triple(Signals.noise(32000, 1), 32, 0x346e8716L), Triple(Signals.noise(32000, 1), 256, 0x94b92377L),
            Triple(Signals.clicks(), 64, 0x384477abL), Triple(Signals.clicks(), 192, 0xb5118e86L),
            Triple(Signals.clicks(48000, 1), 128, 0x81298230L),
            Triple(Signals.clicks(32000), 320, 0x9be4daa6L),
            Triple(Signals.pauses(), 48, 0xcdd2f509L), Triple(Signals.pauses(), 256, 0x44af54faL),
            Triple(Signals.loud(), 128, 0x92c9173eL), Triple(Signals.loud(), 320, 0x384acbbfL),
            Triple(Signals.silence(), 128, 0x1a5af930L),
            Triple(Signals.short(0), 192, 0xdd70b5afL),
            Triple(Signals.short(1153), 320, 0xcb0075a2L),
        )
        for ((signal, bitrate, expected) in golden) {
            assertEquals("${signal.name} ${signal.rate} ${signal.channels} $bitrate", expected, crc(encode(signal, bitrate).readBytes()))
        }
    }

    @Test
    fun chunksDoNotMatter() {
        val s = Signals.clicks()
        val whole = encode(s, 128, s.samples.size).readBytes()
        assertArrayEquals(whole, encode(s, 128, 1).readBytes())
        assertArrayEquals(whole, encode(s, 128, 2305).readBytes())
    }

    @Test
    fun framesAreWellFormed() {
        val signals = listOf(Signals.tones(), Signals.noise(32000, 1), Signals.clicks(48000), Signals.pauses(), Signals.loud(), Signals.silence())
        for (s in signals) for (bitrate in intArrayOf(32, 128, 320)) checkFrames(encode(s, bitrate).readBytes(), s, bitrate)
        for (length in intArrayOf(0, 1, 1151, 1152, 1153, 5000)) for (channels in 1..2) {
            val s = Signals.short(length, channels)
            checkFrames(encode(s, 192).readBytes(), s, 192)
        }
    }

    private class Bits(private val b: ByteArray, from: Int) {
        private var at = 8 * from
        fun take(n: Int): Int {
            var v = 0
            repeat(n) { v = v shl 1 or (b[at shr 3].toInt() shr (7 - (at and 7)) and 1); at++ }
            return v
        }
    }

    /** Segue i fotogrammi uno per uno: intestazioni, misure, dati nel serbatoio senza sovrapposizioni, e il tag con la durata esatta. */
    private fun checkFrames(b: ByteArray, s: Signal, bitrate: Int) {
        val name = "${s.name} ${s.rate} $bitrate"
        val sideEnd = if (s.channels == 2) 36 else 21
        val rateIndex = listOf(44100, 48000, 32000).indexOf(s.rate)
        var at = 0
        var frames = 0
        var area = 0           // byte di dati prima di questo fotogramma
        var used = 0           // dove finiscono quelli del fotogramma prima
        while (at < b.size) {
            val h = Bits(b, at)
            assertEquals(name, 0xFFFB, h.take(16))
            assertEquals(name, bitrate, BITRATES[h.take(4)])
            assertEquals(name, rateIndex, h.take(2))
            val length = 144000 * bitrate / s.rate + h.take(1)
            h.take(1)
            assertEquals(name, if (s.channels == 2) 1 else 3, h.take(2))
            h.take(6)
            if (frames > 0) {
                val start = area - h.take(9)
                assertTrue("$name: dati sovrapposti nel fotogramma $frames", start >= used)
                h.take(if (s.channels == 2) 3 else 5)
                h.take(4 * s.channels)
                var bits = 0
                repeat(2 * s.channels) {
                    bits += h.take(12)
                    assertTrue(name, h.take(9) <= 288)
                    h.take(38)
                }
                area += length - sideEnd
                used = start + (bits + 7) / 8
                assertTrue("$name: dati oltre la fine del fotogramma $frames", used <= area)
            }
            at += length
            frames++
        }
        assertEquals(name, b.size, at)
        assertEquals(name, "Info", String(b, sideEnd, 4))
        val tag = Bits(b, sideEnd + 4)
        assertEquals(name, 3, tag.take(32))
        assertEquals(name, frames - 1, tag.take(32))
        assertEquals(name, b.size, tag.take(32))
        val delays = Bits(b, sideEnd + 16 + 21)
        assertEquals(name, s.length, (frames - 1) * 1152 - delays.take(12) - delays.take(12))
    }

    @Test
    fun closeAloneLeavesTagEmpty() {
        val s = Signals.short(5000)
        val file = folder.newFile()
        Mp3Encoder(file, s.rate, s.channels, 128).use { it.write(s.samples, s.samples.size) }
        assertEquals(0, Bits(file.readBytes(), 36 + 8).take(32))
    }

    @Test
    fun replacesOldContent() {
        val file = folder.newFile().apply { writeBytes(ByteArray(100_000)) }
        Mp3Encoder(file, 44100, 1, 64).use { it.finish() }
        assertEquals(2 * 208L, file.length())
    }

    @Test
    fun refusesUnknownFormats() {
        for ((rate, channels, bitrate) in listOf(Triple(22050, 2, 128), Triple(44100, 3, 128), Triple(44100, 2, 100), Triple(44100, 2, 0))) {
            assertThrows(IllegalArgumentException::class.java) { Mp3Encoder(folder.newFile(), rate, channels, bitrate) }
        }
    }

    private fun ffmpeg(vararg args: String): Process? = runCatching { ProcessBuilder("ffmpeg", *args).redirectError(folder.newFile()).start() }.getOrNull()

    /** Quello che ffmpeg legge dal file; col tag toglie da solo ritardo e coda. */
    private fun decode(file: File): ShortArray {
        val process = ffmpeg("-v", "error", "-xerror", "-i", file.path, "-f", "s16le", "-")!!
        val b = process.inputStream.readBytes()
        assertEquals("ffmpeg", 0, process.waitFor())
        return ShortArray(b.size / 2) { ((b[2 * it].toInt() and 255) or (b[2 * it + 1].toInt() shl 8)).toShort() }
    }

    private fun snr(a: ShortArray, b: ShortArray): Double {
        var signal = 0.0
        var error = 0.0
        for (i in a.indices) {
            signal += a[i].toDouble() * a[i]
            error += (a[i] - b[i]).toDouble().let { it * it }
        }
        return 10 * log10(signal / maxOf(error, 1.0))
    }

    @Test
    fun decodesToTheSameSound() {
        assumeTrue("Manca ffmpeg", ffmpeg("-version")?.let { it.inputStream.readBytes(); it.waitFor() } == 0)
        // il rumore del codificatore sta sotto quello che si sente: il rapporto minimo dipende dal segnale, non è una misura di qualità
        val least = listOf(
            Triple(Signals.tones(), 192, 56.5),
            Triple(Signals.tones(), 64, 34.0),
            Triple(Signals.tones(48000, 1), 128, 56.5),
            Triple(Signals.tones(32000), 128, 49.0),
            Triple(Signals.sweep(), 192, 70.0),
            Triple(Signals.noise(), 320, 9.0),
            Triple(Signals.clicks(), 192, 19.5),
            Triple(Signals.clicks(48000, 1), 128, 11.0),
            Triple(Signals.pauses(), 128, 76.0),
            Triple(Signals.loud(), 320, 36.0),
        )
        for ((s, bitrate, floor) in least) {
            val sound = decode(encode(s, bitrate))
            assertEquals("${s.name}: durata", s.samples.size, sound.size)
            val db = snr(s.samples, sound)
            println("${s.name} ${s.rate} Hz, ${s.channels} canali, $bitrate kbit/s: %.1f dB".format(db))
            assertTrue("${s.name} $bitrate: $db dB", db >= floor)
        }
        for (length in intArrayOf(1, 1151, 1152, 1153, 2304)) assertEquals(length * 2, decode(encode(Signals.short(length), 128)).size)
        assertTrue(decode(encode(Signals.silence(), 128)).all { it.toInt() == 0 })
    }
}
