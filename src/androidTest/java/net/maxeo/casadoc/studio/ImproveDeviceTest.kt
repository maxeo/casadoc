package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.photoedit.AutoLight
import net.maxeo.casadoc.video.AutoGrade
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.VideoProject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** «Migliora» sui file veri: una foto da 50 megapixel, e un video scuro guardato, corretto ed esportato. */
@RunWith(AndroidJUnit4::class)
class ImproveDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "improve-test")
    private val s = 1_000_000L
    /** Dove l'app può scrivere i video; restano lì da guardare. */
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }

    @Before fun start() {
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun end() {
        folder.deleteRecursively()
    }

    /** Una scena scura: un cielo sfumato e qualche riquadro. */
    private fun picture(name: String, width: Int, height: Int): File {
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        val c = Canvas(b)
        val paint = Paint()
        for (i in 0 until 100) {
            paint.color = Color.rgb(8 + i, 8 + i, 10 + i)
            c.drawRect(0f, height * i / 100f, width.toFloat(), height * (i + 1) / 100f, paint)
        }
        for (i in 0 until 6) {
            paint.color = Color.rgb(20 + i * 18, 40, 90 - i * 10)
            c.drawRect(width * (i + .2f) / 6, height * .55f, width * (i + .8f) / 6, height * .9f, paint)
        }
        return File(folder, name).also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) } }.also { b.recycle() }
    }

    @Test fun aFiftyMegapixelPhotoIsQuick() {
        val file = picture("big.jpg", 8160, 6120)
        val started = System.nanoTime()
        val light = AutoLight.of(AutoFrames.tones(file, true, 0, s, emptyList()))
        val ms = (System.nanoTime() - started) / 1_000_000
        Log.i("Improve", "50 MP: $ms ms, $light")
        assertNotNull(light)
        assertTrue("$ms ms", ms < 4_000)
    }

    @Test fun aDarkVideoGetsTheSameLightFromStartToEnd() {
        val still = picture("dark.jpg", 1280, 720)
        fun export(name: String, clip: Clip): File {
            File(out, "$name.mp4").delete()
            return MontageExport(context, Sources(context), VideoProject(name, name, listOf(clip)), false, out).run(Progress { _, _, _ -> })
        }
        val video = export("dark", Clip("c", still, 0, 3 * s, still = true))
        val started = System.nanoTime()
        val tones = AutoFrames.tones(video, false, 0, 3 * s, emptyList())
        Log.i("Improve", "3 s 720p: ${(System.nanoTime() - started) / 1_000_000} ms")
        val light = checkNotNull(AutoLight.of(tones))
        assertEquals(light, AutoLight.of(AutoFrames.tones(video, false, 0, 3 * s, emptyList())))
        val effects = AutoGrade.improved(emptyList(), 0, 3 * s, light)
        val made = export("lit", Clip("c", video, 0, 3 * s, effects = effects))
        val before = levels(video)
        val after = levels(made)
        Log.i("Improve", "prima $before dopo $after $light")
        assertTrue("$before $after", after.zip(before).all { (a, b) -> a > b + 12 })
        assertTrue("$after", after.max() - after.min() < 3)
    }

    /** La luce media di tre fotogrammi: all'inizio, a metà e in fondo. */
    private fun levels(file: File) = MediaMetadataRetriever().run {
        try {
            setDataSource(file.path)
            listOf(200_000L, 1_500_000L, 2_700_000L).map { at ->
                val b = checkNotNull(getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST, 160, 160))
                val p = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                p.sumOf { Color.red(it) + Color.green(it) + Color.blue(it) } / (3 * p.size)
            }
        } finally {
            release()
        }
    }
}
