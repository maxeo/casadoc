package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
import android.media.MediaFormat
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.MediaExtractorCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.studio.DuckCurves
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Il montaggio che va nel browser, riletto coi lettori di Android: i lampi e i bip devono stare dov'erano nel montaggio, da qualunque punto si cominci. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class MontageFilmTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.getExternalFilesDir(null), "film").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private fun sheet(name: String, color: Int) = File(folder, name).also { f ->
        val b = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Un suono non compresso, che comincia subito: un tono di due decimi a ognuno dei [beeps]. */
    private fun beeps(name: String, seconds: Int, vararg beeps: Double) = File(folder, name).also { f ->
        val rate = 48_000
        val b = ByteBuffer.allocate(44 + seconds * rate * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + seconds * rate * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(seconds * rate * 2)
        for (i in 0 until seconds * rate) (i.toDouble() / rate).let { t -> b.putShort(if (beeps.any { t >= it && t < it + .2 }) (sin(2 * PI * 1000 * t) * 16000).toInt().toShort() else 0) }
        f.writeBytes(b.array())
    }

    private val black by lazy { sheet("nero.png", Color.BLACK) }
    private val white by lazy { sheet("bianco.png", Color.WHITE) }

    /** Nero, bianco da 1,5 a 3 secondi, nero: un bip a ogni taglio. */
    private fun project() = VideoProject("film", "Prova", listOf(Clip("a", black, 0, 3 * s / 2, still = true), Clip("b", white, 0, 3 * s / 2, still = true), Clip("c", black, 0, 3 * s, still = true)),
        sounds = listOf(Sound("m", beeps("bip.wav", 6, 1.5, 3.0), 0, 0, 6 * s)))

    private fun film(p: VideoProject, at: Long, before: MontageFilm? = null) = MontageFilm(context, sources, p, at, { DuckCurves.NONE }, before)

    private fun decoded(file: File, kind: String, each: (MediaCodec, Int, MediaCodec.BufferInfo, MediaFormat) -> Unit) {
        // quello di Android non guarda da che istante comincia ogni pezzo; i browser sì
        val x = MediaExtractorCompat(context).apply { setDataSource(file.path) }
        val t = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith(kind) }
        x.selectTrack(t)
        val format = x.getTrackFormat(t)
        val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        if (kind == "video/") format.setInteger(MediaFormat.KEY_COLOR_FORMAT, COLOR_FormatYUV420Flexible)
        c.configure(format, null, null, 0)
        c.start()
        val info = MediaCodec.BufferInfo()
        var fed = false
        while (true) {
            if (!fed) c.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                val n = x.readSampleData(c.getInputBuffer(i)!!, 0)
                fed = n < 0
                c.queueInputBuffer(i, 0, maxOf(0, n), maxOf(0, x.sampleTime), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                x.advance()
            }
            val o = c.dequeueOutputBuffer(info, 5_000)
            if (o < 0) continue
            if (info.size > 0) each(c, o, info, c.outputFormat)
            c.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        c.release()
        x.release()
    }

    /** Quando diventa bianco, o torna nero, nei tempi del montaggio. */
    private fun flashes(file: File, offset: Long) = ArrayList<Long>().also { all ->
        var was: Boolean? = null
        decoded(file, "video/") { c, o, info, _ ->
            val y = c.getOutputImage(o)!!.planes[0]
            val on = y.buffer.get(y.rowStride * 200 + 300).toInt() and 255 > 128
            if (was != null && on != was) all += info.presentationTimeUs + offset
            was = on
        }
    }

    /** Quando comincia ogni bip. */
    private fun heard(file: File, offset: Long) = ArrayList<Long>().also { all ->
        var quiet = Long.MIN_VALUE / 2
        decoded(file, "audio/") { c, o, info, f ->
            val (rate, channels) = f.getInteger(MediaFormat.KEY_SAMPLE_RATE) to f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until info.size / 2 / channels) if (abs(b.get(i * channels).toInt()) > 4000) {
                val at = info.presentationTimeUs + offset + i * s / rate
                if (at - quiet > 100_000) all += at
                quiet = at
            }
        }
    }

    private fun written(name: String, f: MontageFilm) = File(folder, name).also { file ->
        val type = f.start { true }
        assertTrue("$type", type!!.matches(Regex("video/mp4; codecs=\"avc1\\.[0-9a-f]{6}, mp4a\\.40\\.2\"")))
        file.outputStream().use { f.write(it) { true } }
        f.close()
    }

    private fun near(what: String, wanted: List<Long>, got: List<Long>, far: Long) {
        android.util.Log.i("EditorProbe", "$what: $got invece di $wanted")
        assertEquals("$what: $got", wanted.size, got.size)
        for ((w, g) in wanted.zip(got)) assertEquals("$what: $got", w.toFloat(), g.toFloat(), far.toFloat())
    }

    @Test fun flashesAndBeepsStayWhereTheyWere() {
        val whole = film(project(), 0)
        val file = written("intero.mp4", whole)
        assertEquals(0, whole.from)
        near("lampi", listOf(3 * s / 2, 3 * s), flashes(file, whole.offset), 40_000)
        near("bip", listOf(3 * s / 2, 3 * s), heard(file, whole.offset), 25_000)
        // la musica continua da dov'era: se ripartisse il bip sarebbe a 3,7
        val part = film(project(), 11 * s / 5)
        val rest = written("resto.mp4", part)
        assertEquals(11 * s / 5, part.from)
        near("lampi dal mezzo", listOf(3 * s), flashes(rest, part.offset), 40_000)
        near("bip dal mezzo", listOf(3 * s), heard(rest, part.offset), 25_000)
    }

    /** Le zone nascoste ci sono anche mentre va: il bianco coperto per intero non si vede mai. */
    @Test fun hiddenZonesStayHidden() {
        val zone = HiddenZone("z", 0, 3 * s / 2, ZoneKind.COVER, ZoneShape.RECTANGLE, listOf(PairPoint(1f, 1f)), listOf(ZoneKey(0, .5f, .5f)))
        val p = project().let { p -> p.copy(clips = p.clips.map { if (it.id == "b") it.copy(zones = listOf(zone)) else it }) }
        val f = film(p, 0)
        near("lampi coperti", emptyList(), flashes(written("coperto.mp4", f), f.offset), 0)
    }

    /** Senza un file si vede il resto, e dove mancava è nero. */
    @Test fun missingFilesAreBlack() {
        val gone = File(folder, "non c'è.mp4")
        val p = project().let { p -> p.copy(clips = p.clips.map { if (it.id == "c") it.copy(file = gone, still = false) else it }) }
        val f = film(p, 0)
        near("lampi", listOf(3 * s / 2, 3 * s), flashes(written("manca.mp4", f), f.offset), 40_000)
    }

    /** Non corre avanti a chi guarda, e quello di prima lascia il posto. */
    @Test fun itWaitsForWhoIsWatching() {
        val long = VideoProject("lungo", "Prova", List(10) { Clip("c$it", if (it % 2 == 0) black else white, 0, 4 * s, still = true) })
        val first = film(long, 0)
        assertNotNull(first.start { true })
        val out = ByteArrayOutputStream()
        var failed: Exception? = null
        val reading = thread { try { first.write(out) { true } } catch (e: IOException) { failed = e } }
        fun size() = synchronized(out) { out.size() }
        var was = -1
        val end = System.currentTimeMillis() + 60_000
        while (size() != was) {
            was = size()
            Thread.sleep(3_000)
            assertTrue(System.currentTimeMillis() < end)
        }
        assertTrue("è fermo, non finito", reading.isAlive)
        first.reached(10 * s)
        Thread.sleep(5_000)
        assertTrue("riprende", size() > was)
        first.close()
        reading.join(5_000)
        assertFalse(reading.isAlive)
        assertNotNull("chi legge sa che manca qualcosa", failed)
        val second = film(long, 36 * s, first)
        written("fine.mp4", second)
        // fermato mentre comincia
        val third = film(long, 0)
        var type: String? = "x"
        val starting = thread { type = third.start { true } }
        Thread.sleep(50)
        third.close()
        starting.join(20_000)
        assertNull(type)
        // i posti sono tornati tutti
        repeat(3) { film(long, 38 * s).let { f -> assertNotNull(f.start { true }); f.close() } }
    }
}
