package net.maxeo.casadoc.webedit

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
import net.maxeo.casadoc.studio.DuckCurves
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** Nel video che va nel browser quello che sta sotto una zona nascosta non si vede mai: se la zona non si riesce a disegnare, il video si ferma prima. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class HiddenFilmTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.getExternalFilesDir(null), "film").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private fun sheet(name: String, color: Int) = File(folder, name).also { f ->
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val blue by lazy { sheet("blu.png", Color.BLUE) }
    private val red by lazy { sheet("rosso.png", Color.RED) }

    private val zone = HiddenZone("z", 0, 60 * s, ZoneKind.COVER, ZoneShape.RECTANGLE, listOf(PairPoint(.6f, .6f)), listOf(ZoneKey(0, .5f, .5f)))

    /** Quello che arriva al browser, e quanti fotogrammi sono rossi; false se il video si è interrotto. */
    private fun watched(name: String, p: VideoProject): Triple<Int, Int, Boolean> {
        val film = MontageFilm(context, sources, p, 0, { DuckCurves.NONE }, null)
        val out = ByteArrayOutputStream()
        val whole = runCatching {
            checkNotNull(film.start { true })
            film.write(out) { true }
        }.isSuccess
        film.close()
        if (out.size() == 0) return Triple(0, 0, whole)
        val file = File(folder, "$name.mp4").also { it.writeBytes(out.toByteArray()) }
        val x = MediaExtractorCompat(context).apply { setDataSource(file.path) }
        val t = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        x.selectTrack(t)
        val format = x.getTrackFormat(t).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatYUV420Flexible) }
        val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply { configure(format, null, null, 0); start() }
        val info = MediaCodec.BufferInfo()
        var fed = false
        var (all, bare) = 0 to 0
        while (true) {
            if (!fed) c.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                val n = x.readSampleData(c.getInputBuffer(i)!!, 0)
                fed = n < 0
                c.queueInputBuffer(i, 0, maxOf(0, n), maxOf(0, x.sampleTime), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                x.advance()
            }
            val o = c.dequeueOutputBuffer(info, 5_000)
            if (o < 0) continue
            if (info.size > 0) {
                val v = c.getOutputImage(o)!!.planes[2]
                all++
                if (v.buffer.get(v.rowStride * 90 + 160 * v.pixelStride).toInt() and 255 > 170) bare++
            }
            c.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        c.release()
        x.release()
        Log.i("EditorProbe", "$name: $all fotogrammi, $bare scoperti, intero $whole")
        return Triple(all, bare, whole)
    }

    private fun project(vararg zones: HiddenZone) = VideoProject("x", "x", listOf(Clip("a", blue, 0, 2 * s, still = true), Clip("b", red, 0, 2 * s, still = true, zones = zones.toList())))
    private fun over(vararg zones: HiddenZone) = VideoProject("x", "x", listOf(Clip("a", blue, 0, 4 * s, still = true)), overlays = listOf(Overlay("o", red, 2 * s, 0, 2 * s, still = true, look = PairLook(PairLayout.SECOND), zones = zones.toList())))

    @Test fun coveredWhilePlaying() {
        for ((name, make) in listOf<Pair<String, (Array<out HiddenZone>) -> VideoProject>>("sotto" to { z -> project(*z) }, "sopra" to { z -> over(*z) })) {
            // se scoperto non si vedesse, le altre non direbbero niente
            watched("nudo-$name", make(emptyArray())).let { (all, bare, whole) -> assertTrue("$name $all $bare", whole && bare > 30 && all > bare) }
            watched("coperto-$name", make(arrayOf(zone))).let { (all, bare, whole) -> assertTrue("$name $all", whole && all > 60); assertEquals(name, 0, bare) }
        }
    }

    @Test fun zoneThatCannotBeDrawnStopsTheVideo() {
        for ((i, z) in listOf(zone.copy(shape = ZoneShape.FREE, points = emptyList()), zone.copy(keys = emptyList())).withIndex())
            for ((name, p) in listOf("rotta-$i" to project(z), "rotta-sopra-$i" to over(z))) {
                val (_, bare, whole) = watched(name, p)
                assertEquals(name, 0, bare)
                assertTrue("$name: è andato fino in fondo", !whole)
            }
    }
}
