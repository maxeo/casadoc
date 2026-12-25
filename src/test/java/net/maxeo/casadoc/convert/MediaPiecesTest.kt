package net.maxeo.casadoc.convert

import net.maxeo.casadoc.convert.media.GifWriter
import net.maxeo.casadoc.convert.media.Palette
import net.maxeo.casadoc.convert.media.Resampler
import net.maxeo.casadoc.convert.media.Samples
import net.maxeo.casadoc.convert.media.WavSink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class MediaPiecesTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Un quadrato che si sposta su una sfumatura. */
    private fun picture(w: Int, h: Int, at: Int) = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        if (x in at until at + 20 && y in 10 until 30) 0xE02010 else (x * 255 / w shl 16) or (y * 255 / h shl 8) or 0x60
    }

    @Test
    fun gifIsReadByOthersWithTheRightColors() {
        val w = 121
        val h = 67
        val frames = List(6) { picture(w, h, it * 12) }
        val builder = Palette.Counter()
        frames.forEach(builder::add)
        val file = File("build/convert-samples").also { it.mkdirs() }.let { File(it, "moving.gif") }
        file.outputStream().buffered().use { out ->
            val gif = GifWriter(out, w, h, builder.palette(255))
            frames.forEach { gif.frame(it, 8) }
            gif.finish()
        }
        val io = "javax.imageio.ImageIO"
        val reader = "javax.imageio.ImageReader"
        val gif = (call(io, "getImageReadersByFormatName", null, "gif") as Iterator<*>).next()!!
        (call(io, "createImageInputStream", null, file) as AutoCloseable).use { input ->
            call(reader, "setInput", gif, input)
            assertEquals(6, call(reader, "getNumImages", gif, true))
            fun size(image: Any?) = listOf("getWidth", "getHeight").map { call(IMAGE, it, image) as Int }
            val first = call(reader, "read", gif, 0)
            assertEquals(listOf(w, h), size(first))
            var error = 0L
            for (y in 0 until h) for (x in 0 until w) {
                val rgb = call(IMAGE, "getRGB", first, x, y) as Int
                for (shift in listOf(16, 8, 0)) error += abs((rgb shr shift and 255) - (frames[0][y * w + x] shr shift and 255))
            }
            assertTrue("errore medio ${error / (w * h * 3.0)}", error / (w * h * 3.0) < 8)
            // lo sfondo fermo non si riscrive
            assertTrue(size(call(reader, "read", gif, 1))[0] < w)
        }
    }

    // le prove si compilano contro android.jar, dove javax.imageio e javax.sound non ci sono: ma il Java che le fa girare li ha
    private fun call(type: String, name: String, on: Any?, vararg args: Any): Any? {
        val c = Class.forName(type)
        val same = { p: Class<*>, a: Any -> p.kotlin.javaObjectType.isInstance(a) }
        return c.methods.first { m -> m.name == name && m.parameterCount == args.size && m.parameterTypes.zip(args).all { (p, a) -> same(p, a) } }.invoke(on, *args)
    }

    private fun tone(hz: Double, rate: Int, seconds: Double) = ShortArray((rate * seconds).toInt()) { (sin(2 * PI * hz * it / rate) * 10_000).toInt().toShort() }

    private fun resample(x: ShortArray, from: Int, to: Int): ShortArray {
        val out = ArrayList<Short>()
        val r = Resampler(from, to, 1)
        val keep = { s: ShortArray, n: Int -> for (i in 0 until n) out += s[i] }
        for (start in x.indices step 1000) x.copyOfRange(start, minOf(x.size, start + 1000)).let { r.write(it, it.size, keep) }
        r.finish(keep)
        return out.toShortArray()
    }

    private fun level(x: ShortArray) = sqrt(x.drop(2000).dropLast(2000).sumOf { it.toDouble() * it } / (x.size - 4000))

    @Test
    fun resamplingKeepsLengthAndTone() {
        for ((from, to) in listOf(44_100 to 48_000, 48_000 to 44_100, 8_000 to 48_000, 96_000 to 48_000)) {
            val made = resample(tone(1000.0, from, 1.0), from, to)
            assertEquals("$from $to", to.toDouble(), made.size.toDouble(), 2.0)
            val wanted = tone(1000.0, to, 1.0)
            val worst = (2000 until to - 2000).maxOf { abs(made[it] - wanted[it]) }
            assertTrue("$from $to: $worst", worst < 60)
        }
        // quello che nella nuova frequenza non ci sta sparisce, non diventa un altro suono
        assertTrue(level(resample(tone(30_000.0, 96_000, 1.0), 96_000, 48_000)) < 20)
    }

    @Test
    fun samplesOfEveryKind() {
        val out = ShortArray(8)
        // gli AIFF hanno i byte al contrario dei WAV
        for ((order, bytes) in listOf(ByteOrder.BIG_ENDIAN to byteArrayOf(-2, 1, 5), ByteOrder.LITTLE_ENDIAN to byteArrayOf(5, 1, -2))) {
            assertEquals(1, Samples.convert(ByteBuffer.wrap(bytes).order(order), Samples.Kind.BITS_24, 1, out))
            assertEquals((-511).toShort(), out[0])
        }
        assertEquals(2, Samples.convert(ByteBuffer.wrap(byteArrayOf(-1, 0)), Samples.Kind.BITS_8, 1, out))
        assertArrayEquals(shortArrayOf(32512, -32768), out.copyOf(2))
        val b = ByteBuffer.allocate(12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.putFloat(1f).putFloat(-0.5f).putFloat(2f).flip()
        assertEquals(3, Samples.convert(b, Samples.Kind.FLOAT, 1, out))
        assertArrayEquals(shortArrayOf(32767, -16384, 32767), out.copyOf(3))
        // sei canali: solo il centro si sente uguale dai due lati
        val six = ByteBuffer.allocate(12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (v in listOf(0, 0, 10_000, 0, 0, 0)) six.putShort(v.toShort())
        six.flip()
        assertEquals(2, Samples.convert(six, Samples.Kind.BITS_16, 6, out))
        assertTrue(out[0] == out[1] && out[0] > 1000)
    }

    @Test
    fun wavIsReadByOthers() {
        val file = folder.newFile("a.wav")
        val x = tone(440.0, 44_100, 0.5)
        WavSink(file, 44_100, 1).use {
            it.write(x, x.size)
            it.finish()
        }
        val stream = "javax.sound.sampled.AudioInputStream"
        (call("javax.sound.sampled.AudioSystem", "getAudioInputStream", null, file) as InputStream).use { sound ->
            assertEquals(44_100f, call("javax.sound.sampled.AudioFormat", "getSampleRate", call(stream, "getFormat", sound)))
            assertEquals(x.size.toLong(), call(stream, "getFrameLength", sound))
            val bytes = sound.readBytes()
            assertEquals(x[100], ((bytes[200].toInt() and 255) or (bytes[201].toInt() shl 8)).toShort())
        }
    }

    private companion object {
        const val IMAGE = "java.awt.image.BufferedImage"
    }
}
