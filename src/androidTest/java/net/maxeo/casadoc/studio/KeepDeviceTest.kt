package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.collect.ImmutableList
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoShape
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import net.maxeo.casadoc.video.posed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * «Tieni» sopra un fondo blu: la ripresa è verde con un quadrato rosso che corre. Fuori dalla forma si deve vedere solo il blu, sfumando verso l'interno, e di quello che nasconde una zona non
 * deve restare niente. Il materiale si fa qui.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class KeepDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private fun plain(name: String, color: Int) = File(out, "$name.png").also { file ->
        file.outputStream().use { Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val blue = plain("tieni-blu", Color.rgb(20, 30, 220))
    private val take = File(out, "tieni-ripresa.mp4").also { if (!it.isFile || it.length() == 0L) film(it) }

    private fun film(to: File) {
        val square = object : CanvasOverlay(false) {
            override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                val (x, y) = place(presentationTimeUs)
                canvas.drawRect(x * W - SIDE, y * H - SIDE, x * W + SIDE, y * H + SIDE, Paint().apply { color = Color.RED })
            }
        }.apply { setCanvasSize(W, H) }
        val done = CountDownLatch(1)
        var problem: Exception? = null
        val green = plain("tieni-verde", Color.rgb(20, 190, 40))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val item = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(green)).setImageDurationMs(4000).build()).setDurationUs(4 * s).setFrameRate(30)
                .setEffects(Effects(emptyList(), listOf(OverlayEffect(ImmutableList.of<TextureOverlay>(square))))).build()
            Transformer.Builder(context).setVideoMimeType("video/avc").addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) = done.countDown()
                override fun onError(composition: Composition, result: ExportResult, exception: ExportException) { problem = exception; done.countDown() }
            }).build().start(item, to.path)
        }
        assertTrue(done.await(90, TimeUnit.SECONDS))
        problem?.let { to.delete(); throw it }
    }

    /** Dov'è il centro del quadrato: un secondo per andare e uno per tornare. */
    private fun place(time: Long): Pair<Float, Float> {
        val f = (time % (2 * s)).let { if (it < s) it else 2 * s - it } / s.toFloat()
        return .15f + .7f * f to .3f + .4f * f
    }

    private val from = 510_000L
    private val to = 2_120_000L
    private val square = listOf(PairPoint((SIDE + 4) / W, (SIDE + 4) / H))
    private val path = (0..4).map { i -> place(i * s).let { (x, y) -> ZoneKey(i * s, x, y) } }

    /** La forma che segue il quadrato, e la zona che lo copre. */
    private fun following(soft: Float = 0f) = Keep(ZoneShape.RECTANGLE, square, path, soft)
    private fun zone(kind: ZoneKind = ZoneKind.PIXELS) = HiddenZone("z", 0, 4 * s, kind, ZoneShape.RECTANGLE, square, path)
    private fun fixed(shape: ZoneShape, soft: Float) = Keep(shape, if (shape == ZoneShape.FREE) DIAMOND else listOf(PairPoint(.25f, .3f)), listOf(ZoneKey(0, .5f, .5f)), soft)

    /** Larga, con dentro tutta la corsa del quadrato. */
    private fun wide(soft: Float = .1f) = Keep(ZoneShape.OVAL, listOf(PairPoint(.48f, .48f)), listOf(ZoneKey(0, .5f, .5f)), soft)

    private fun clip(from: Long, to: Long, keep: Keep?, vararg zones: HiddenZone, id: String = "a", speed: Float = 1f) = Clip(id, take, from, to, speed = speed, zones = zones.toList(), keep = keep)
    private fun project(vararg clips: Clip) = VideoProject("x", "x", clips.toList())

    /** Il pezzo sopra il blu. */
    private fun above(keep: Keep?, vararg zones: HiddenZone, look: PairLook = PairLook(PairLayout.SECOND), from: Long = this.from, to: Long = this.to, speed: Float = 1f): VideoProject {
        val o = Overlay("o", take, 0, from, to, look = look, speed = speed, zones = zones.toList(), keep = keep)
        return project(Clip("f", blue, 0, ((to - from) / speed).toLong(), still = true)).copy(overlays = listOf(o))
    }

    private fun export(p: VideoProject, name: String, light: Boolean = false, format: SaveFormat = SaveFormat.MP4): File {
        val folder = File(out, "tieni-$name").apply { deleteRecursively(); mkdirs() }
        return MontageExport(context, sources, p.copy(name = name), light, folder, format).run(Progress { _, _, _ -> })
    }

    private fun frames(file: File, each: (Int, Bitmap) -> Unit) = MediaMetadataRetriever().use { r ->
        r.setDataSource(file.path)
        val n = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!.toInt()
        assertTrue("$file: solo $n fotogrammi", n > 5)
        for (i in 0 until n step 15) r.getFramesAtIndex(i, minOf(15, n - i)).forEachIndexed { j, b -> each(i + j, b) }
    }

    private fun save(b: Bitmap, name: String) = File(out, "tieni-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun isRed(c: Int) = Color.red(c) - max(Color.green(c), Color.blue(c)) > 40

    /** Quello che non è né il blu di sotto né nero. */
    private fun isKept(c: Int) = max(Color.red(c), Color.green(c)) > 100
    private fun isBlue(c: Int) = Color.blue(c) > 170 && max(Color.red(c), Color.green(c)) < 70
    private fun isBlack(c: Int) = maxOf(Color.red(c), Color.green(c), Color.blue(c)) < 24

    private fun Bitmap.count(test: (Int) -> Boolean) = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.count(test)

    /** Il riquadro dei punti che passano [test]: sinistra, alto, destra, basso. */
    private fun Bitmap.box(test: (Int) -> Boolean): IntArray? {
        val all = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        val box = intArrayOf(width, height, -1, -1)
        for (i in all.indices) if (test(all[i])) {
            val (x, y) = i % width to i / width
            box[0] = minOf(box[0], x); box[1] = minOf(box[1], y); box[2] = maxOf(box[2], x); box[3] = maxOf(box[3], y)
        }
        return box.takeIf { it[2] >= 0 }
    }

    /** Il bordo, a diverse sfumature e per ogni forma: fuori solo blu, in mezzo solo verde, e fra i due si passa senza tornare indietro. */
    @Test fun bordoETrasparenza() {
        // il quadrato qui è lontano dalla riga che si guarda
        val at = 1_950_000L
        for (shape in ZoneShape.entries) for (soft in listOf(0f, .3f, 1f)) {
            val name = "bordo-${shape.name.lowercase()}-$soft"
            val b = Sources.frame(export(above(fixed(shape, soft), from = at, to = at + 400_000), name), 200_000, W, H)!!
            save(b, name)
            val line = (0 until W).map { b.getPixel(it, H * 6 / 10) }
            val greens = line.map(Color::green)
            val edge = greens.indexOfFirst { it > 45 }
            // dove passa il bordo della forma su quella riga: un decimo dell'altezza sotto il centro
            val expected = when (shape) {
                ZoneShape.RECTANGLE -> .25f
                ZoneShape.OVAL -> .5f - .25f * kotlin.math.sqrt(1 - (.1f / .3f) * (.1f / .3f))
                ZoneShape.FREE -> .5f - .3f * (1 - .1f / .4f)
            } * W
            assertTrue("$name: il bordo è a $edge e non a $expected", edge >= expected - 3 && edge < expected + 4 + soft * W * .2f)
            for (x in 0 until expected.toInt() - 4) assertTrue("$name: a $x c'è ${Integer.toHexString(line[x])}", isBlue(line[x]))
            assertTrue("$name: in mezzo c'è ${Integer.toHexString(line[W / 2])}", greens[W / 2] > if (soft < 1) 150 else 110)
            for (x in edge until W / 2 - 4) assertTrue("$name: a $x torna indietro", greens[x + 4] >= greens[x] - 8)
            val passage = greens.indexOfFirst { it > 140 }.let { (if (it < 0) W / 2 else it) - edge }
            if (soft == 0f) assertTrue("$name: $passage punti di passaggio", passage <= 5) else assertTrue("$name: $passage punti di passaggio", passage >= if (soft < 1) 8 else 30)
        }
    }

    /** La forma segue il quadrato: in ogni fotogramma ha intorno al rosso lo stesso margine da tutte le parti, e il resto è [rest]. */
    private fun follows(name: String, p: VideoProject, rest: (Int) -> Boolean = ::isBlue) {
        var worst = 0
        frames(export(p, name)) { i, b ->
            if (i == 10) save(b, name)
            val red = checkNotNull(b.box(::isRed)) { "$name $i: niente rosso" }
            val kept = b.box(::isKept)!!
            val gaps = listOf(red[0] - kept[0], red[1] - kept[1], kept[2] - red[2], kept[3] - red[3])
            worst = max(worst, gaps.max())
            // centrata, a meno di quello che confonde il colore del video, che ha metà dei punti: un fotogramma di scarto ne varrebbe quindici
            assertTrue("$name $i: margini $gaps", gaps.min() >= 0 && gaps.max() <= 9 && abs(gaps[0] - gaps[2]) <= 4 && abs(gaps[1] - gaps[3]) <= 4)
            for ((x, y) in listOf(0 to 0, b.width - 1 to 0, 0 to b.height - 1, b.width - 1 to b.height - 1, b.width / 2 to 2)) assertTrue("$name $i: in $x,$y c'è ${Integer.toHexString(b.getPixel(x, y))}", rest(b.getPixel(x, y)))
        }
        Log.i("KeepTest", "$name: margine più largo $worst")
    }

    @Test fun formaCheSiMuove() {
        follows("segue", above(following()))
        follows("segue-lento", above(following(), to = 1_300_000, speed = .5f))
        follows("segue-veloce", above(following(), to = 3_900_000, speed = 4f))
        follows("segue-girato", above(following()).posed("o") { Pose(180, true) })
        // da solo su A, senza e con altro: fuori è nero
        follows("segue-a", project(clip(from, to, following())), ::isBlack)
        follows("segue-a-colori", project(clip(from, to, following()).copy(effects = listOf(Effect(EffectKind.VIVID, 0, 4 * s)))), ::isBlack)
        follows("segue-a-girato", project(clip(from, to, following())).posed("a") { Pose(90) }, ::isBlack)
        follows("segue-a-quadrato", project(clip(from, to, following())).copy(shape = VideoShape.SQUARE), ::isBlack)
        // la seconda ripresa di una coppia, davanti a un video: con una foto sarebbe una foto anche lei
        val under = export(project(Clip("f", blue, 0, 2 * s, still = true)), "sotto")
        follows("segue-seconda", project(Clip("f", under, 0, to - from, second = SecondView(take, from, PairLook(PairLayout.SECOND), keep = following().later(-from)))))
    }

    private fun clean(name: String, p: VideoProject, light: Boolean = false, format: SaveFormat = SaveFormat.MP4) {
        val file = export(p, name, light, format)
        var worst = 0
        var kept = 0
        frames(file) { i, b ->
            if (i == 6) save(b, name)
            worst = max(worst, b.count(::isRed))
            kept = max(kept, b.count(::isKept))
        }
        Log.i("KeepTest", "$name: il peggiore ha $worst punti rossi")
        assertTrue("$name: non si vede niente", kept > 300)
        assertEquals("$name: rosso", 0, worst)
    }

    /** Una zona nascosta dentro la parte tenuta copre sempre: con forme larghe, che la tagliano a metà o che le stanno addosso, e dappertutto. */
    @Test fun laZonaNascostaVinceSempre() {
        // se si togliesse la zona il rosso si vedrebbe
        var least = Int.MAX_VALUE
        frames(export(above(wide()), "nudo")) { _, b -> least = minOf(least, b.count(::isRed)) }
        assertTrue("$least", least > 20)
        for (kind in ZoneKind.entries) clean("zona-${kind.name.lowercase()}", above(wide(), zone(kind)))
        clean("zona-a-meta", above(fixed(ZoneShape.FREE, .5f), zone()))
        clean("zona-lenta", above(wide(), zone(), to = 1_300_000, speed = .5f))
        clean("zona-veloce", above(wide(), zone(), to = 3_900_000, speed = 4f))
        clean("zona-riquadro", above(wide(), zone(), look = PairLook(PairLayout.INSET, size = .8f)))
        clean("zona-leggera", above(wide(), zone()), light = true)
        clean("zona-girata", above(wide(), zone()).posed("o") { Pose(90) })
        clean("zona-a", project(clip(from, to, wide(), zone())))
        clean("zona-a-verticale", project(clip(from, to, wide(), zone())).copy(shape = VideoShape.VERTICAL, fill = true))
        val second = SecondView(take, 700_000, PairLook(PairLayout.SECOND), zones = listOf(zone().later(-700_000)), keep = fixed(ZoneShape.OVAL, .1f))
        clean("zona-seconda", project(Clip("a", take, 0, 2 * s, zones = listOf(zone()), second = second)))
        clean("zona-seconda-meta", project(Clip("a", take, 0, 2 * s, zones = listOf(zone()), keep = wide(), second = second.copy(look = PairLook(PairLayout.HALVES)))))
        for (kind in TransitionKind.entries) clean("zona-passaggio-${kind.name.lowercase()}",
            project(clip(from, 1_400_000, wide(), zone(), id = "a"), clip(2_250_000, 3_300_000, fixed(ZoneShape.OVAL, .2f), zone(), id = "b").copy(transition = Transition(kind, 600_000))))
    }

    /** La metà di un pezzo che ha accanto un'altra ripresa resta nera fuori dalla forma, e non mostra l'altra. */
    @Test fun metaEMeta() {
        val p = project(Clip("f", blue, 0, s, still = true, second = SecondView(take, from, PairLook(PairLayout.HALVES), keep = fixed(ZoneShape.OVAL, 0f).later(-from))))
        frames(export(p, "meta")) { i, b ->
            if (i == 3) save(b, "meta")
            assertTrue("$i", b.count(::isBlue) > W * H * 4 / 10 && b.count(::isKept) > W * H / 20 && b.count(::isBlack) > W * H / 20)
        }
    }

    /** La copertina e i fermi delle dissolvenze: la parte tenuta c'è, e la zona copre. */
    @Test fun copertinaEFermi() {
        val target = File(out, "tieni-copertina.jpg")
        for ((name, p, rest) in listOf(Triple("sopra", above(wide(0f), zone()), ::isBlue), Triple("a", project(clip(from, to, wide(0f), zone())), ::isBlack))) {
            MontageCover.write(sources, p, target)
            val b = BitmapFactory.decodeFile(target.path)
            save(b, "copertina-$name")
            assertEquals(name, 0, b.count(::isRed))
            assertTrue(name, b.count(::isKept) > b.width * b.height / 3)
            assertTrue("$name ${Integer.toHexString(b.getPixel(3, 3))}", rest(b.getPixel(3, 3)))
        }
        val still = PairStill(W, H, { f, t, pose -> Sources.frame(f, t, W, H, pose) }, sources::aspect, sources::length, strict = true)
        val c = clip(from, to, following(), zone())
        for (t in from until to step 97_000) {
            val b = still.of(c, t)!!
            assertEquals("fermo a $t", 0, b.count(::isRed))
            assertTrue("fermo a $t: ${b.count(::isKept)}", b.count(::isKept) in 1000..4500)
        }
    }

    /** L'anteprima fa vedere quello che uscirà. */
    @Test fun anteprimaUgualeAlVideo() {
        val stops = listOf(100L, 500, 900)
        for ((name, p) in listOf("sopra" to above(fixed(ZoneShape.OVAL, .5f), zone()), "segue" to above(following(.4f)), "a" to project(clip(from, to, wide(.4f), zone(ZoneKind.COVER))))) {
            val file = export(p, "uguale-$name")
            var seen = 0
            for (again in 2 downTo 0) try {
                previewFrames(p, "tieni-anteprima-$name", stops)
                break
            } catch (e: IllegalStateException) {
                if (again == 0) throw e
            }
            for ((i, t) in stops.withIndex()) {
                val shown = BitmapFactory.decodeFile(File(out, "tieni-anteprima-$name-$i.png").path)
                val made = Bitmap.createScaledBitmap(Sources.frame(file, t * 1000, W, H)!!, shown.width, shown.height, true)
                save(made, "uguale-$name-$i")
                // fino a due fotogrammi di distanza non cambia che il bordo di quello che si muove: si conta quanti punti sono diversi davvero
                var apart = 0
                for (y in 0 until shown.height step 3) for (x in 0 until shown.width step 3) {
                    val (a, b) = shown.getPixel(x, y) to made.getPixel(x, y)
                    if (max(abs(Color.red(a) - Color.red(b)), max(abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)))) > 40) apart++
                    seen++
                }
                Log.i("KeepTest", "$name a $t: $apart punti diversi")
                assertTrue("$name a $t: $apart punti diversi", apart < shown.width * shown.height / 9 / 100)
            }
            assertTrue(seen > 0)
        }
    }

    /** Una parte da tenere che non si può disegnare ferma l'esportazione, e del video non resta niente. */
    @Test fun seNonSiRiesceNonEsceNiente() {
        val broken = listOf(following().copy(shape = ZoneShape.FREE, points = emptyList()), following().copy(keys = emptyList()))
        val projects = broken.flatMap { k -> listOf(project(clip(from, to, k)), above(k), project(clip(from, to, null), clip(from, to, k, id = "b").copy(transition = Transition(TransitionKind.DISSOLVE, 400_000)))) }
        for ((i, p) in projects.withIndex()) for (format in listOf(SaveFormat.MP4, SaveFormat.GIF, SaveFormat.MKV)) {
            if (runCatching { export(p, "rotta-$i", format = format) }.isSuccess) fail("$i $format: esportato lo stesso")
            assertEquals("$i $format", emptyList<File>(), File(out, "tieni-rotta-$i").walk().filter { it.isFile }.toList())
        }
    }

    /** I tempi vanno nel registro: tenere una parte non deve moltiplicare l'attesa. */
    @Test fun quantoCosta() {
        export(above(null), "costo")
        val all = listOf(null, following(), wide(), fixed(ZoneShape.FREE, .3f)).map { k ->
            (0 until 3).minOf { val began = System.nanoTime(); export(above(k), "costo"); (System.nanoTime() - began) / 1_000_000 }
        }
        Log.i("KeepTest", "esportare 1,6 s senza, col rettangolo, con l'ovale e a mano libera: $all ms")
        assertTrue("$all", all.max() < all[0] * 3 + 2_000)
    }

    private companion object {
        const val W = 640
        const val H = 360

        /** Metà del lato del quadrato. */
        const val SIDE = 24f

        /** Un rombo, come disegnato a mano. */
        val DIAMOND = (0 until 48).map { i ->
            val t = i / 48f * 4
            when {
                t < 1 -> PairPoint(.3f * (1 - t), .4f * t)
                t < 2 -> PairPoint(-.3f * (t - 1), .4f * (2 - t))
                t < 3 -> PairPoint(-.3f * (3 - t), -.4f * (t - 2))
                else -> PairPoint(.3f * (t - 3), -.4f * (4 - t))
            }
        }
    }
}
