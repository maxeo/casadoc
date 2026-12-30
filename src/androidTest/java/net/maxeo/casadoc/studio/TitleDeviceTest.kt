package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.TitleAlign
import net.maxeo.casadoc.video.TitleBack
import net.maxeo.casadoc.video.TitleStyle
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoShape
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.floor

/**
 * Scritte con stile e sottotitoli, sul dispositivo: nel video esportato e nell'anteprima ogni scritta sta dove la mette [TitleArt] sul fotogramma,
 * con ogni formato, riempiendo e coi pezzi girati; con mille sottotitoli la memoria non cresce col loro numero. Video e fotogrammi restano in
 * `files/studio-out`.
 */
@RunWith(AndroidJUnit4::class)
class TitleDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private val photo = File(out, "sfondo-scritte.png").also { file ->
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        Canvas(b).drawPaint(Paint().apply {
            shader = LinearGradient(0f, 0f, 640f, 360f, intArrayOf(Color.rgb(120, 40, 30), Color.rgb(30, 110, 60), Color.rgb(40, 50, 130)), null, Shader.TileMode.CLAMP)
        })
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun project(titles: List<Title>, length: Long = 2 * s, pose: Pose = Pose()) =
        VideoProject("x", "x", listOf(Clip("a", photo, 0, length, still = true, pose = pose)), titles = titles)

    private fun export(p: VideoProject, name: String, progress: () -> Unit = {}): File {
        val folder = File(out, name).apply { deleteRecursively(); mkdirs() }
        val made = MontageExport(context, sources, p, false, folder).run(Progress { _, _, _ -> progress() })
        return File(out, "$name.mp4").also { made.copyTo(it, true); folder.deleteRecursively() }
    }

    private fun frame(file: File, at: Long, name: String): Bitmap = MediaMetadataRetriever().run {
        setDataSource(file.path)
        val b = getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST)!!
        release()
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b
    }

    private fun area(title: Title, art: Bitmap, w: Int, h: Int) = Rect(
        floor(title.x * w - art.width / 2f).toInt(), floor(title.y * h - art.height / 2f).toInt(),
        floor(title.x * w - art.width / 2f).toInt() + art.width, floor(title.y * h - art.height / 2f).toInt() + art.height,
    ).apply { intersect(0, 0, w, h) }

    /** La differenza media in [r] fra [a] e [b], spostata al più di due punti: il video arrotonda il centro delle scritte per conto suo. */
    private fun difference(a: Bitmap, b: Bitmap, r: Rect): Float = (-2..2).minOf { dx ->
        (-2..2).minOf { dy ->
            var total = 0L
            var n = 0
            for (i in maxOf(r.left, -dx) until minOf(r.right, a.width - dx) step 2) for (j in maxOf(r.top, -dy) until minOf(r.bottom, a.height - dy) step 2) {
                val (p, q) = a.getPixel(i + dx, j + dy) to b.getPixel(i, j)
                total += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
                n += 3
            }
            total.toFloat() / n.coerceAtLeast(1)
        }
    }

    /** In [shown] le scritte di [titles] stanno dove le disegna [TitleArt] sopra [bare], lo stesso fotogramma senza. */
    private fun check(what: String, shown: Bitmap, bare: Bitmap, titles: List<Title>) {
        val expected = bare.copy(Bitmap.Config.ARGB_8888, true)
        val (w, h) = bare.width to bare.height
        for (t in titles) TitleArt.draw(t, w, h).let { art -> Canvas(expected).drawBitmap(art, t.x * w - art.width / 2f, t.y * h - art.height / 2f, null) }
        for (t in titles) {
            val r = area(t, TitleArt.draw(t, w, h), w, h)
            val (near, far) = difference(shown, expected, r) to difference(shown, bare, r)
            Log.i("TitleTest", "$what «${t.text}»: dall'atteso $near, da senza $far")
            assertTrue("$what «${t.text}»: dall'atteso $near, da senza $far", near < 10f && far > near * 1.3f)
        }
    }

    private val boxed = TitleStyle(1.4f, 0x000000, TitleBack.BOX)
    private val yellow = TitleStyle(.7f, 0xFFD400, TitleBack.NONE, false, TitleAlign.LEFT)

    private val titles = listOf(
        Title("a", "Il mare d'estate", 0, s, .5f, .85f),
        Title("b", "Riquadro", 0, s, .3f, .2f, boxed),
        // dopo, una sola e di un'altra misura: l'immagine cambia grandezza
        Title("c", "Ciao 👋 مرحبا こんにちは\nseconda riga", s, 2 * s, .5f, .5f, yellow, caption = true),
    )

    @Test fun postoInOgniFormato() {
        val cases = VideoShape.entries.flatMap { shape -> listOf(false, true).map { fill -> Triple("${shape.name.lowercase()}-${if (fill) "riempi" else "intero"}", project(titles).copy(shape = shape, fill = fill), shape) } } +
            listOf(Triple("girato", project(titles, pose = Pose(90)), null), Triple("girato-specchiato", project(titles, pose = Pose(270, true)), null))
        for ((tag, p, _) in cases) {
            val made = export(p, "scritte-$tag")
            val bare = export(p.copy(titles = emptyList()), "senza-$tag")
            check("$tag 0,5 s", frame(made, s / 2, "scritte-$tag-0"), frame(bare, s / 2, "senza-$tag-0"), titles.take(2))
            check("$tag 1,5 s", frame(made, s * 3 / 2, "scritte-$tag-1"), frame(bare, s * 3 / 2, "senza-$tag-1"), titles.drop(2))
        }
    }

    @Test fun anteprimaComeEsportazione() {
        val p = project(titles).copy(shape = VideoShape.VERTICAL, fill = true)
        previewFrames(p, "scritte-anteprima", listOf(500L, 1500L))
        previewFrames(p.copy(titles = emptyList()), "senza-anteprima", listOf(500L, 1500L))
        fun read(name: String) = BitmapFactory.decodeFile(File(out, "$name.png").path)
        check("anteprima 0,5 s", read("scritte-anteprima-0"), read("senza-anteprima-0"), titles.take(2))
        check("anteprima 1,5 s", read("scritte-anteprima-1"), read("senza-anteprima-1"), titles.drop(2))
    }

    @Test fun milleSottotitoliNonPesano() {
        fun peak(count: Int): Long {
            val long = 20 * s
            val each = long / count
            val captions = (0 until count).map { Title("s$it", "Battuta numero $it, abbastanza lunga da occupare il suo posto", it * each, (it + 1) * each, y = .88f, caption = true) }
            var most = 0L
            System.gc()
            export(project(captions, long), "mille-$count") { most = maxOf(most, Debug.getNativeHeapAllocatedSize()) }
            return most
        }
        peak(10)
        val few = peak(10)
        val many = peak(1_000)
        Log.i("TitleTest", "memoria nativa: ${few / 1024 / 1024} MB con 10, ${many / 1024 / 1024} MB con 1000")
        // mille immagini tenute tutte insieme sarebbero centinaia di MB
        assertTrue("$few $many", many - few < 80L * 1024 * 1024)
    }
}
