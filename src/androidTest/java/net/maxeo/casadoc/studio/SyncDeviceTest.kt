package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.MediaExtractorCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Nei video esportati ogni bip deve cadere sul suo lampo. La ripresa si fa qui, da immagini ferme e da un suono non compresso che comincia subito: un lampo e un bip
 * ogni secondo. Poi la si monta, e si misura di quanto il suono arriva dopo l'immagine. I numeri vanno nel registro.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SyncDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private fun sheet(name: String, color: Int) = File(out, name).also { f ->
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Un tono di un decimo a ogni secondo, da 1 a [seconds] - 1. */
    private fun beeps(seconds: Int, rate: Int, channels: Int) = File(out, "sync-$rate-$channels.wav").also { f ->
        val size = seconds * rate * channels * 2
        val b = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
            .put("data".toByteArray()).putInt(size)
        for (i in 0 until seconds * rate) {
            val v = if (i >= rate && i % rate < rate / 10) (sin(2 * PI * 1000 * (i % rate) / rate + PI / 2) * 16000).toInt().toShort() else 0
            repeat(channels) { b.putShort(v) }
        }
        f.writeBytes(b.array())
    }

    private fun export(p: VideoProject, name: String, format: SaveFormat = SaveFormat.MP4) =
        MontageExport(context, sources, p.copy(name = name), false, File(out, name).apply { deleteRecursively(); mkdirs() }, format).run(Progress { _, _, _ -> })

    /** Una ripresa di [seconds] con un lampo di un decimo, e il suo bip, a ogni secondo. */
    private fun take(seconds: Int, rate: Int = 48_000, channels: Int = 2): File {
        val (black, white) = sheet("sync-nero.png", Color.BLACK) to sheet("sync-bianco.png", Color.WHITE)
        val clips = (0 until seconds).flatMap { i -> if (i == 0) listOf(Clip("n0", black, 0, s, still = true)) else listOf(Clip("b$i", white, 0, s / 10, still = true), Clip("n$i", black, 0, s * 9 / 10, still = true)) }
        return export(VideoProject("x", "x", clips, sounds = listOf(Sound("m", beeps(seconds, rate, channels), 0, 0, seconds * s))), "sync-ripresa-$rate-$channels")
    }

    private fun decoded(file: File, kind: String, each: (MediaCodec, Int, MediaCodec.BufferInfo, MediaFormat, Long) -> Unit) {
        val x = MediaExtractorCompat(context).apply { setDataSource(file.path) }
        val t = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith(kind) }
        x.selectTrack(t)
        val format = x.getTrackFormat(t)
        // il silenzio dichiarato si toglie qui dai tempi: se lo togliesse il decodificatore non si saprebbe da che istante si sente
        var skip = 0L
        if (kind == "audio/" && format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) {
            skip = format.getInteger(MediaFormat.KEY_ENCODER_DELAY) * s / format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            format.setInteger(MediaFormat.KEY_ENCODER_DELAY, 0)
            format.setInteger(MediaFormat.KEY_ENCODER_PADDING, 0)
        }
        if (kind == "video/") format.setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatYUV420Flexible)
        val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        c.configure(format, null, null, 0)
        c.start()
        val info = MediaCodec.BufferInfo()
        var fed = false
        while (true) {
            if (!fed) c.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                val n = x.readSampleData(c.getInputBuffer(i)!!, 0)
                fed = n < 0
                c.queueInputBuffer(i, 0, maxOf(0, n), if (fed) 0 else x.sampleTime, if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                x.advance()
            }
            val o = c.dequeueOutputBuffer(info, 5_000)
            if (o < 0) continue
            if (info.size > 0) each(c, o, info, c.outputFormat, skip)
            c.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        c.release()
        x.release()
    }

    private fun flashes(file: File) = ArrayList<Long>().also { all ->
        var was = false
        decoded(file, "video/") { c, o, info, _, _ ->
            val y = c.getOutputImage(o)!!.planes[0]
            val on = y.buffer.get(y.rowStride * 100 + 100).toInt() and 255 > 128
            if (on && !was) all += info.presentationTimeUs
            was = on
        }
    }

    private fun heard(file: File) = ArrayList<Long>().also { all ->
        var quiet = Long.MIN_VALUE / 2
        decoded(file, "audio/") { c, o, info, f, skip ->
            val (rate, channels) = f.getInteger(MediaFormat.KEY_SAMPLE_RATE) to f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until info.size / 2 / channels) if (abs(b.get(i * channels).toInt()) > 4000) {
                val at = info.presentationTimeUs - skip + i * s / rate
                if (at - quiet > 50_000) all += at
                quiet = at
            }
        }
    }

    /** Di quanto ogni bip arriva dopo il suo lampo, in microsecondi. */
    private fun late(name: String, file: File, count: Int): List<Long> {
        val (seen, heard) = flashes(file) to heard(file)
        Log.i("SyncTest", "$name: lampi $seen")
        Log.i("SyncTest", "$name: bip $heard")
        assertEquals("$name: lampi $seen", count, seen.size)
        assertEquals("$name: bip $heard", count, heard.size)
        return seen.zip(heard) { a, b -> b - a }.also { Log.i("SyncTest", "$name: il suono è dopo di $it µs") }
    }

    private fun check(name: String, late: List<Long>, early: Long, after: Long) = assertTrue("$name: il suono è dopo di $late µs", late.all { it in -early..after })

    private val vivid = listOf(Effect(EffectKind.VIVID, 0, 60 * s))

    /** Solo il codificatore: la ripresa è fatta di immagini e di un suono non compresso. */
    @Test fun codificatore() {
        for ((rate, channels) in listOf(48_000 to 2, 44_100 to 2, 48_000 to 1)) check("ripresa $rate $channels", late("ripresa $rate $channels", take(6, rate, channels), 5), 1_500, 1_500)
    }

    /** Una ripresa che dichiara il silenzio del suo suono, compressa di nuovo: tre volte, che non sia un caso. */
    @Test fun ripresaIntera() {
        val take = take(6)
        repeat(3) { n -> check("intera $n", late("intera $n", export(VideoProject("x", "x", listOf(Clip("a", take, 0, 6 * s, effects = vivid))), "sync-intera"), 5), 1_500, 1_500) }
        check("da metà", late("da metà", export(VideoProject("x", "x", listOf(Clip("a", take, 1_510_000, 5_900_000, effects = vivid))), "sync-meta"), 4), 1_500, 1_500)
        late("mkv", export(VideoProject("x", "x", listOf(Clip("a", take, 0, 6 * s, effects = vivid))), "sync-mkv", SaveFormat.MKV), 5)
    }

    /** Tanti tagli: lo scarto non deve crescere dall'uno all'altro. Un blocco di suono dura 21 ms, e ogni pezzo comincia da uno intero. */
    @Test fun tantiTagli() {
        val take = take(8)
        val cuts = (0 until 24).map { i -> (1 + i % 7).let { k -> Clip("c$i", take, k * s - 210_000 - i * 7_310L, k * s + 320_000 + i * 5_170L, effects = vivid) } }
        check("tagli", late("tagli", export(VideoProject("x", "x", cuts), "sync-tagli"), cuts.size), 2_000, 23_000)
        val fast = (0 until 8).map { i -> (1 + i % 7).let { k -> Clip("v$i", take, k * s - 300_000 - i * 7_310L, k * s + 500_000 + i * 5_170L, speed = if (i % 2 == 0) 2f else .5f) } }
        late("velocità", export(VideoProject("x", "x", fast), "sync-velocita"), fast.size)
    }

    /** Il suono di un pezzo della traccia B, e di uno solo audio. */
    @Test fun altreTracce() {
        val take = take(6)
        val black = sheet("sync-nero.png", Color.BLACK)
        val over = (0 until 3).map { i -> Overlay("o$i", take, 500_000 + i * 1_500_000L, (i + 1) * s - 300_000 - i * 9_000L, (i + 1) * s + 700_000, look = PairLook(PairLayout.SECOND)) }
        val file = export(VideoProject("x", "x", listOf(Clip("n", black, 0, 6 * s, still = true)), overlays = over), "sync-sopra")
        late("sopra", file, 3)
        // qui l'immagine aspetta il fotogramma dopo di quella sotto: il suono si confronta col punto esatto
        val exact = heard(file).mapIndexed { i, at -> at - (over[i].at + (i + 1) * s - over[i].start) }
        Log.i("SyncTest", "sopra: dal punto esatto $exact µs")
        check("sopra", exact, 23_000, 2_000)
    }
}
