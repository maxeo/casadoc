package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Balance
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.HueSaturation
import net.maxeo.casadoc.photoedit.Knot
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Levels
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.Range
import net.maxeo.casadoc.photoedit.Shift
import net.maxeo.casadoc.photoedit.Style
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Graded
import net.maxeo.casadoc.video.VideoProject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Colore e stili sui video, contro l'editor di foto: la stessa immagine come livello con le regolazioni e come pezzo del montaggio. L'immagine la fa la
 * prova: riquadri di tinte e sotto un cielo sfumato. I video e i fotogrammi restano in `files/studio-out`, da guardare.
 */
@RunWith(AndroidJUnit4::class)
class GradeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val folder = File(context.cacheDir, "grade-test")
    private val sources = Sources(context)
    private val s = 1_000_000L
    private lateinit var store: PixelStore
    private lateinit var picture: Bitmap
    private lateinit var file: File

    @Before fun start() {
        folder.deleteRecursively()
        folder.mkdirs()
        store = PixelStore(File(folder, "points"))
        picture = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val row = IntArray(W)
        for (y in 0 until H) {
            for (x in 0 until W) row[x] = if (y < SKY) patch(x * COLUMNS / W + y * ROWS / SKY * COLUMNS) else {
                val t = x / (W - 1f)
                argb((60 + 150 * t).toInt(), (120 + 110 * t).toInt(), (200 + 52 * t).toInt())
            }
            picture.setPixels(row, 0, W, 0, y, W, 1)
        }
        file = File(folder, "scene.png")
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @After fun end() {
        store.close()
        folder.deleteRecursively()
    }

    private fun argb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r shl 16) or (g shl 8) or b

    private fun patch(i: Int): Int {
        val levels = intArrayOf(24, 90, 160, 232)
        return if (i % 8 == 7) levels[i / 8].let { argb(it, it, it) } else argb(levels[(i * 3 + 1) % 4], levels[(i + i / 4) % 4], levels[(i / 2 + 2) % 4])
    }

    /** La foto com'è nell'editor di foto, con [layers] sopra. */
    private fun photo(layers: List<Pair<Adjustment, Float>>): Bitmap {
        val pixels = store.create(W, H).use { to ->
            val rows = IntArray(W * 64)
            for (top in 0 until H step 64) {
                val n = minOf(64, H - top)
                picture.getPixels(rows, 0, W, 0, top, W, n)
                // nell'editor il rosso sta nel byte più basso
                for (i in 0 until W * n) rows[i] = rows[i].let { (it and 0xff00ff00.toInt()) or (it and 0xff shl 16) or (it shr 16 and 0xff) }
                to.rows(rows, n)
            }
            to.finish()
        }
        val project = PhotoProject(W, H, listOf(Layer("p", "p", Picture(pixels))) + layers.mapIndexed { i, (a, opacity) -> Layer("a$i", "a$i", Adjust(a), opacity) })
        val all = IntArray(W * H)
        Painter(store).use { it.strips(project) { strip, count, top -> System.arraycopy(strip, 0, all, top * W, count * W) } }
        for (i in all.indices) all[i] = all[i].let { (it and 0xff00ff00.toInt()) or (it and 0xff shl 16) or (it shr 16 and 0xff) }
        return Bitmap.createBitmap(all, W, H, Bitmap.Config.ARGB_8888)
    }

    private fun clip(vararg effects: Effect, length: Long = s) = Clip("c", file, 0, length, still = true, effects = effects.toList())

    /** Il video esportato e il suo fotogramma a metà; [name] resta anche in PNG, con l'anteprima. */
    private fun video(name: String, effects: List<Effect>): Pair<Bitmap, Bitmap> {
        val project = VideoProject(name, name, listOf(clip(*effects.toTypedArray())))
        File(out, "$name.mp4").delete()
        val made = MontageExport(context, sources, project, false, out).run(Progress { _, _, _ -> })
        val exported = Sources.frame(made, s / 2, W, H)!!
        File(out, "$name-esportato.png").outputStream().use { exported.compress(Bitmap.CompressFormat.PNG, 100, it) }
        previewFrames(project, "$name-anteprima", listOf(500L))
        return exported to BitmapFactory.decodeFile(File(out, "$name-anteprima-0.png").path)
    }

    /** Lo scarto più grande e quello medio fra i centri dei riquadri e venti punti del cielo. */
    private fun apart(a: Bitmap, b: Bitmap): Pair<Int, Double> {
        fun mean(of: Bitmap, x: Int, y: Int): IntArray {
            val sum = IntArray(3)
            for (dy in -4..4) for (dx in -4..4) of.getPixel((x + dx) * of.width / W, (y + dy) * of.height / H).let { p -> for (c in 0..2) sum[c] += p shr 16 - c * 8 and 255 }
            return IntArray(3) { (sum[it] + 40) / 81 }
        }
        val points = List(COLUMNS * ROWS) { (it % COLUMNS) * W / COLUMNS + W / COLUMNS / 2 to (it / COLUMNS) * SKY / ROWS + SKY / ROWS / 2 } +
            List(20) { 20 + it * (W - 40) / 19 to (SKY + H) / 2 }
        val all = points.flatMap { (x, y) -> val p = mean(a, x, y); val q = mean(b, x, y); (0..2).map { abs(p[it] - q[it]) } }
        return all.max() to all.average()
    }

    /** Il salto più grande del cielo fra due colonne a dieci punti di distanza: le righe di un gradino si vedrebbero qui. */
    private fun banding(a: Bitmap): Int {
        val y = (SKY + H) / 2 * a.height / H
        fun at(x: Int, c: Int) = (0 until 8).sumOf { a.getPixel(x, y + it) shr 16 - c * 8 and 255 } / 8
        return (8 until a.width - 18).maxOf { x -> (0..2).maxOf { c -> abs(at(x + 10, c) - at(x, c)) } }
    }

    private val cases: Map<String, List<Pair<Adjustment, Float>>> = linkedMapOf(
        "luce" to listOf(Light(.3f, .4f, .5f, -.4f, .3f, -.25f) to 1f),
        "livelli-curve" to listOf(Levels(Range(20, 1.3f, 230)) to 1f, Curves(all = listOf(Knot(0, 0), Knot(64, 40), Knot(192, 220), Knot(255, 255))) to 1f),
        "tinta-bilanciamento" to listOf(HueSaturation(Shift(25, 20, 0)) to 1f, Balance(listOf(10, 0, -15), listOf(0, 20, 0), listOf(-10, 0, 10)) to .7f),
        "cinema" to listOf(Filter(Mood.CINEMA) to 1f),
        "tutto" to listOf(Light(.15f, .25f, .2f, -.2f, .2f, .1f) to 1f, Curves(blue = listOf(Knot(0, 20), Knot(255, 235))) to 1f, Filter(Mood.VINTAGE) to .6f),
    )

    @Test fun asInThePhotoEditor() {
        val (bareExport, barePreview) = video("colore-niente", emptyList())
        val bare = photo(emptyList())
        Log.i(TAG, "senza regolazioni: esportato ${apart(bare, bareExport)}, anteprima ${apart(bare, barePreview)}, cielo ${banding(picture)}/${banding(bareExport)}")
        val results = cases.map { (name, all) ->
            val expected = photo(all)
            File(out, "colore-$name-foto.png").outputStream().use { expected.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val (exported, preview) = video("colore-$name", listOf(Effect(EffectKind.GRADE, 0, s, grade = all.map { (a, strength) -> Graded(a, strength) })))
            val e = apart(expected, exported)
            val p = apart(expected, preview)
            Log.i(TAG, "$name: esportato massimo ${e.first} medio ${e.second}, anteprima massimo ${p.first} medio ${p.second}, cielo foto ${banding(expected)} video ${banding(exported)}")
            name to maxOf(e.first, p.first)
        }
        results.forEach { (name, worst) -> assertTrue("$name: $worst", worst <= 4) }
    }

    /** I quattro disegni, da guardare accanto a quelli delle foto. */
    @Test fun styles() {
        for (trick in EffectKind.STYLES) {
            val expected = photo(listOf(Style(trick) to 1f))
            File(out, "stile-${trick.name.lowercase()}-foto.png").outputStream().use { expected.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val (exported, preview) = video("stile-${trick.name.lowercase()}", listOf(Effect(EffectKind.STYLE, 0, s, style = trick)))
            Log.i(TAG, "$trick: dalla foto ${apart(expected, exported)}, anteprima contro esportato ${apart(preview, exported)}")
            val same = apart(preview, exported)
            assertTrue("$trick: $same", same.second < 4)
        }
    }

    private companion object {
        const val TAG = "GradeDevice"
        const val W = 1280
        const val H = 720
        const val SKY = 480
        const val COLUMNS = 8
        const val ROWS = 4
    }
}
