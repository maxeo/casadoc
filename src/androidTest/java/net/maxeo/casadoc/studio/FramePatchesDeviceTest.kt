package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.Shader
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
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.FramePatch
import net.maxeo.casadoc.video.Freeze
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.SaveFormat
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
 * I fotogrammi ritoccati nei video veri: fuori dal tratto non cambia niente, dentro solo quello che si è toccato, e una zona nascosta copre sempre. Il quadrato rosso
 * che corre è quello di [ZonesDeviceTest]: qui il ritocco lo contiene, da fermo, e quando la zona se ne va non si deve rivedere.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class FramePatchesDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private val background = File(out, "ritocco-sfondo.png").also { file ->
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        Canvas(b).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), Color.rgb(20, 150, 90), Color.rgb(30, 90, 190), Shader.TileMode.CLAMP) })
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val take = File(out, "ritocco-ripresa.mp4").also { if (!it.isFile || it.length() == 0L) film(it) }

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
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val item = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(background)).setImageDurationMs(4000).build()).setDurationUs(4 * s).setFrameRate(30)
                .setEffects(Effects(emptyList(), listOf(OverlayEffect(ImmutableList.of<TextureOverlay>(square))))).build()
            Transformer.Builder(context).setVideoMimeType("video/avc").addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) = done.countDown()
                override fun onError(composition: Composition, result: ExportResult, exception: ExportException) { problem = exception; done.countDown() }
            }).build().start(item, to.path)
        }
        assertTrue(done.await(90, TimeUnit.SECONDS))
        problem?.let { to.delete(); throw it }
    }

    private fun place(time: Long): Pair<Float, Float> {
        val f = (time % (2 * s)).let { if (it < s) it else 2 * s - it } / s.toFloat()
        return .15f + .7f * f to .3f + .4f * f
    }

    private fun zone(start: Long = 0, end: Long = 4 * s) = HiddenZone("z", start, end, ZoneKind.PIXELS, ZoneShape.RECTANGLE,
        listOf(PairPoint((SIDE + 4) / W, (SIDE + 4) / H)), (0..4).map { it * s }.map { t -> place(t).let { (x, y) -> ZoneKey(t, x, y) } })

    private fun project(vararg clips: Clip) = VideoProject("x", "x", clips.toList())
    private val from = 510_000L
    private val to = 2_520_000L
    private fun clip(id: String = "a", start: Long = from, end: Long = to, speed: Float = 1f) = Clip(id, take, start, end, speed = speed)
    private fun photo(length: Long) = Clip("f", background, 0, length, still = true)
    private fun over(look: PairLook = PairLook(PairLayout.SECOND)) = project(photo(2 * s)).copy(overlays = listOf(Overlay("a", take, 100_000, from, to, look = look)))

    private fun <T> retry(block: () -> T?): T = (1..3).firstNotNullOf { runCatching(block).getOrNull() }

    /** La strada dell'app: il fotogramma all'istante [at] del montaggio si apre, ci si disegna, e nel progetto entra solo quello che è cambiato. */
    private fun retouch(p: VideoProject, at: Long, name: String, id: String = "a", draw: (Bitmap) -> Unit): VideoProject {
        val piece = PatchEdits.find(p, id)!!
        val shot = retry { FrameShot.open(context, sources, piece, piece.time(at)!!, null) }
        val (before, after, made) = listOf("prima", "dopo", "ritocco").map { File(out, "ritocco-$name-$it.png") }
        FrameShot.write(shot.before, before)
        FrameShot.write(shot.shown.copy(Bitmap.Config.ARGB_8888, true).also(draw), after)
        FrameShot.write(FrameShot.changed(before, after, piece.pose)!!.picture, made)
        return PatchEdits.put(p, id, null, made, shot.at) { "r-$name" }!!
    }

    /** Un rettangolo giallo, in parti dell'immagine: lontano dalla strada del quadrato. */
    private fun mark(b: Bitmap) = Canvas(b).drawRect(.7f * b.width, .1f * b.height, .9f * b.width, .3f * b.height, Paint().apply { color = Color.YELLOW })

    /** Schiarisce intorno al quadrato rosso, che resta rosso e finisce tutto nel ritocco; dove non si vede, perché è coperto, schiarisce tutto. */
    private fun lighten(b: Bitmap) {
        val all = pixels(b).withIndex().filter { (_, c) -> Color.red(c) - max(Color.green(c), Color.blue(c)) > 40 }.map { it.index }
        val area = if (all.isEmpty()) Rect(0, 0, b.width, b.height)
        else Rect(all.minOf { it % b.width } - 30, all.minOf { it / b.width } - 30, all.maxOf { it % b.width } + 30, all.maxOf { it / b.width } + 30)
        Canvas(b).drawRect(area, Paint().apply { color = Color.argb(50, 255, 255, 255) })
    }

    private fun export(p: VideoProject, name: String, light: Boolean = false, format: SaveFormat = SaveFormat.MP4): File {
        val folder = File(out, "ritocco-$name").apply { deleteRecursively(); mkdirs() }
        return MontageExport(context, sources, p.copy(name = name), light, folder, format).run(Progress { _, _, _ -> })
    }

    private fun frames(file: File): List<Bitmap> {
        if (file.extension == "gif") {
            val movie = android.graphics.Movie.decodeFile(file.path)
            return (0 until movie.duration() step 50).map { t -> movie.setTime(t); Bitmap.createBitmap(movie.width(), movie.height(), Bitmap.Config.ARGB_8888).also { movie.draw(Canvas(it), 0f, 0f) } }
        }
        return MediaMetadataRetriever().use { r ->
            r.setDataSource(file.path)
            val n = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!.toInt()
            (0 until n step 15).flatMap { r.getFramesAtIndex(it, minOf(15, n - it)) }
        }
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    private fun red(b: Bitmap) = pixels(b).count { Color.red(it) - max(Color.green(it), Color.blue(it)) > 40 }
    private fun yellow(c: Int) = Color.red(c) > 170 && Color.green(c) > 170 && Color.blue(c) < 110
    private fun far(a: Int, b: Int) = maxOf(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)))

    /** Quanti punti di [a] e [b] sono proprio diversi, fuori dal riquadro giallo e dal suo bordo; la compressione ne sposta di poco. */
    private fun differ(a: Bitmap, b: Bitmap, marked: Boolean): Int {
        val (p, q) = pixels(a) to pixels(b)
        return p.indices.count { i ->
            val (x, y) = (i % a.width).toFloat() / a.width to (i / a.width).toFloat() / a.height
            !(marked && x in .68f.. .92f && y in .07f.. .33f) && far(p[i], q[i]) > 45
        }
    }

    private fun clean(name: String, p: VideoProject, format: SaveFormat = SaveFormat.MP4) {
        val all = frames(export(p, name, format = format)).map(::red)
        Log.i("PatchesTest", "$name: ${all.size} fotogrammi, il peggiore ha ${all.max()} punti rossi")
        assertTrue("$name: solo ${all.size}", all.size > 5)
        assertEquals("$name: rosso nei fotogrammi ${all.indices.filter { all[it] > 0 }.take(20)}", 0, all.max())
    }

    /** Solo il tratto scelto, e solo dove si è disegnato: fotogramma per fotogramma, contro lo stesso video senza ritocco. */
    @Test fun cambiaSoloIlTrattoESoloDoveSiEToccato() {
        // da dove comincia un fotogramma: se no col ritocco l'esportazione parte da quello prima, e i due video non vanno più di pari passo
        val start = 500_000L
        assertEquals(start, sources.frameAt(take, start))
        for ((name, plain, at) in listOf(Triple("normale", project(clip(start = start)), 700_000L), Triple("lento", project(clip(start = start, end = 1_500_000, speed = .5f)), 700_000L), Triple("traccia", over(), 700_000L))) {
            val put = retouch(plain, at, "solo-$name", draw = ::mark)
            val id = PatchEdits.find(put, "a")!!.patches.single().id
            // mezzo secondo di montaggio
            val piece = PatchEdits.find(put, "a")!!
            val first = piece.patches.single().at
            val p = PatchEdits.bounds(PatchEdits.bounds(put, "a", id, start = first), "a", id, end = first + piece.span.covers(500_000))
            val shown = PatchEdits.find(p, "a")!!.let { it.shown(it.patches.single())!! }
            val (with, without) = frames(export(p, "con-$name")) to frames(export(plain, "senza-$name"))
            assertEquals(name, without.size, with.size)
            var on = 0
            for ((i, b) in with.withIndex()) {
                val t = i * p.length / with.size
                val marked = yellow(b.getPixel(b.width * 8 / 10, b.height / 5))
                if (t in shown.first + 40_000..shown.last - 40_000) assertTrue("$name: niente ritocco a $t", marked)
                if (t < shown.first - 40_000 || t > shown.last + 40_000) assertTrue("$name: ritocco a $t", !marked)
                if (marked) on++
                val n = differ(b, without[i], marked)
                assertTrue("$name: a $t cambiano $n punti in più", n < b.width * b.height / 1000)
            }
            Log.i("PatchesTest", "$name: ritocco su $on fotogrammi di ${with.size}")
            // rallentato ha meno fotogrammi al secondo
            val half = (with.size * 500_000 / p.length).toInt()
            assertTrue("$name $on di $half", abs(on - half) <= 2)
        }
    }

    /** «Tieni» viene dopo: fuori dalla parte tenuta non si vede nemmeno il ritocco, dentro sì, e una zona nascosta copre anche lì. */
    @Test fun laParteTenutaTagliaAncheIlRitocco() {
        fun keep(x: Float) = Keep(ZoneShape.RECTANGLE, listOf(PairPoint(.2f, .4f)), listOf(ZoneKey(0, x, .5f)), 0f)
        fun VideoProject.kept(x: Float) = copy(clips = clips.map { if (it.id == "a") it.copy(keep = keep(x)) else it }, overlays = overlays.map { it.copy(keep = keep(x)) })
        for ((name, p) in listOf("tieni" to project(clip()), "tieni-traccia" to over())) {
            val put = retouch(p, 300_000, name, draw = ::mark)
            fun marked(x: Float) = frames(export(put.kept(x), "$name-$x")).count { b -> yellow(b.getPixel(b.width * 8 / 10, b.height / 5)) }
            assertTrue(name, marked(.8f) > 20)
            assertEquals(name, 0, marked(.3f))
        }
        val hidden = project(clip().copy(zones = listOf(zone())))
        clean("tieni-zona", retouch(hidden, 300_000, "tieni-zona", draw = ::lighten).kept(.5f))
    }

    /** Se questa non trova il rosso, quelle con le zone non dicono niente. */
    @Test fun senzaZoneIlRossoDelRitoccoRestaFermo() {
        val p = retouch(project(clip()), 300_000, "nudo", draw = ::lighten)
        val all = frames(export(p, "nudo")).map(::red)
        val square = (2 * SIDE * 2 * SIDE).toInt()
        // due quadrati: quello che corre e quello fermo nel ritocco
        assertTrue("$all", all.count { it > square * 3 / 2 } > 20)
    }

    /** Il ritocco contiene quello che la zona copre, perché è stato fatto prima di lei: non si deve rivedere in nessun fotogramma. */
    @Test fun unaZonaMessaDopoCopreAncheNelRitocco() {
        fun hidden(p: VideoProject, zone: HiddenZone = zone()) = p.copy(clips = p.clips.map { if (it.still) it else it.copy(zones = listOf(zone)) }, overlays = p.overlays.map { it.copy(zones = listOf(zone)) })
        val a = retouch(project(clip()), 300_000, "dopo", draw = ::lighten)
        clean("dopo", hidden(a))
        clean("dopo-gif", hidden(a), SaveFormat.GIF)
        clean("dopo-lento", hidden(retouch(project(clip(end = 1_500_000, speed = .5f)), 300_000, "dopo-lento", draw = ::lighten)))
        clean("dopo-veloce", hidden(retouch(project(clip(end = 3_900_000, speed = 4f)), 300_000, "dopo-veloce", draw = ::lighten)))
        for ((name, look) in listOf("intera" to PairLook(PairLayout.SECOND), "riquadro" to PairLook(PairLayout.INSET, size = .8f))) clean("dopo-traccia-$name", hidden(retouch(over(look), 400_000, "dopo-$name", draw = ::lighten)))
        // il ritocco è anche nel fermo della dissolvenza
        val cut = project(clip(end = 1_400_000), clip("b", 2_250_000, 3_300_000).copy(transition = Transition(TransitionKind.DISSOLVE, 600_000)))
        clean("dopo-dissolvenza", hidden(retouch(retouch(cut, 700_000, "dopo-prima", draw = ::lighten), 1_000_000, "dopo-seconda", "b", ::lighten)))
        clean("dopo-girato", hidden(a).posed("a") { Pose(90, true) }.copy(shape = VideoShape.SQUARE, fill = true))
        // comincia dopo il fotogramma da cui viene il ritocco: dov'era il quadrato non si sa, e finché copre lei il ritocco non c'è
        val late = hidden(a, zone(start = 1_300_000))
        val all = frames(export(late, "dopo-tardi")).map(::red)
        for ((i, n) in all.withIndex()) if (from + i * late.length / all.size > 1_300_000) assertEquals("dopo-tardi: fotogramma $i", 0, n)
    }

    /** La zona c'era già: il fotogramma si apre coperto, e di quello che c'è sotto non resta niente in nessun file. */
    @Test fun ilFotogrammaSiApreGiaCoperto() {
        for ((name, p) in listOf("prima" to project(clip().copy(zones = listOf(zone()))), "prima-giro" to project(clip().copy(zones = listOf(zone()))).posed("a") { Pose(90, true) },
            "prima-traccia" to over().let { p -> p.copy(overlays = p.overlays.map { it.copy(zones = listOf(zone())) }) })) {
            val next = retouch(p, 300_000, name, draw = ::lighten)
            for (step in listOf("prima", "dopo", "ritocco")) assertEquals("$name $step", 0, red(BitmapFactory.decodeFile(File(out, "ritocco-$name-$step.png").path)))
            clean(name, next)
            // anche riaprendolo
            val piece = PatchEdits.find(next, "a")!!
            val again = retry { FrameShot.open(context, sources, piece, piece.patches.single().at, piece.patches.single()) }
            assertEquals(name, 0, red(again.before) + red(again.shown))
        }
        // un ritocco fatto prima della zona, sotto uno fatto dopo: anche quello si apre coperto
        val a = retouch(project(clip()), 300_000, "sotto", draw = ::lighten).let { p -> p.copy(clips = p.clips.map { it.copy(zones = listOf(zone())) }) }
        val b = retouch(a, 900_000, "sopra", draw = ::mark)
        assertEquals(0, red(BitmapFactory.decodeFile(File(out, "ritocco-sopra-prima.png").path)))
        clean("sopra", b)
    }

    /** La copertina del documento, i fermi e il fermo immagine: col ritocco, e coperti. */
    @Test fun copertinaEFermoImmagine() {
        val target = File(out, "ritocco-copertina.jpg")
        val length = sources.length(take)
        val made = (context.applicationContext as CasadocApp).made
        fun freeze(p: VideoProject, at: Long): Pair<File, VideoProject> {
            val point = Freeze.point(p, at, length)!!
            val shown = sources.frameAt(take, point.time)
            val piece = PatchEdits.find(p, point.id)!!
            val picture = retry { FreezeShot.take(context, sources, made, take, point.time) { FrameShot.retouched(it, piece, shown) } }
            return picture to Freeze.insert(p, at, picture, null, length, { "n${n++}" }, shown, null)!!
        }
        for (pose in listOf(Pose(), Pose(90, true))) {
            val p = retouch(project(clip()).posed("a") { pose }, 0, "fermo-${pose.turn}", draw = ::mark)
            MontageCover.write(sources, p, target)
            assertTrue("copertina $pose", BitmapFactory.decodeFile(target.path).let { yellow(it.getPixel(it.width * 8 / 10, it.height / 5)) })
            val (picture, next) = freeze(p, 1 * s)
            val b = Sources.posed(BitmapFactory.decodeFile(picture.path), pose)
            assertTrue("fermo $pose", yellow(b.getPixel(b.width * 8 / 10, b.height / 5)))
            assertEquals(emptyList<FramePatch>(), next.clips.single { it.still }.patches)
        }
        val hidden = retouch(project(clip()), 0, "fermo-coperto", draw = ::lighten).let { p -> p.copy(clips = p.clips.map { it.copy(zones = listOf(zone())) }) }
        MontageCover.write(sources, hidden, target)
        assertEquals("copertina coperta", 0, red(BitmapFactory.decodeFile(target.path)))
        clean("fermo-coperto", freeze(hidden, 1 * s).second)
        val still = PairStill(W, H, { f, t, pose -> Sources.frame(f, t, W, H, pose) }, sources::aspect, sources::length, strict = true)
        for (t in from until to step 97_000) assertEquals("fermo a $t", 0, red(still.of(hidden.clips[0], t)!!))
    }

    private var n = 0

    /** Girato e specchiato il ritocco segue l'immagine: è disegnato dritto, e sta dove lo si è visto. */
    @Test fun giratoESpecchiato() {
        for (pose in listOf(Pose(90), Pose(180), Pose(270, true), Pose(0, true))) {
            val p = retouch(project(clip()).posed("a") { pose }, 0, "giro-${pose.turn}-${pose.mirror}", draw = ::mark)
            val b = frames(export(p, "giro-${pose.turn}-${pose.mirror}"))[10]
            assertTrue("$pose", yellow(b.getPixel(b.width * 8 / 10, b.height / 5)))
            assertTrue("$pose", !yellow(b.getPixel(b.width * 2 / 10, b.height * 4 / 5)))
        }
        // girato dopo: il giallo va con la ripresa
        val p = retouch(project(clip()), 0, "giro-dopo", draw = ::mark).posed("a") { Pose(180) }
        assertTrue(frames(export(p, "giro-dopo"))[10].let { yellow(it.getPixel(it.width * 2 / 10, it.height * 4 / 5)) })
    }

    /** L'anteprima e il video esportato fanno vedere la stessa cosa. */
    @Test fun anteprimaUgualeAlVideo() {
        // senza ritocco fino a mezzo secondo
        fun late(p: VideoProject) = PatchEdits.find(p, "a")!!.patches.single().let { PatchEdits.bounds(p, "a", it.id, start = it.at) }
        val single = late(retouch(project(clip()), 500_000, "anteprima", draw = ::mark))
        val hidden = retouch(project(clip()), 400_000, "anteprima-zona", draw = ::lighten).let { p -> p.copy(clips = p.clips.map { it.copy(zones = listOf(zone())) }) }
        for ((name, p) in listOf("pezzo" to single, "traccia" to late(retouch(over(), 500_000, "anteprima-traccia", draw = ::mark)), "zona" to hidden)) {
            val stops = listOf(200L, 900, 1500)
            for (again in 2 downTo 0) try {
                previewFrames(p, "ritocco-anteprima-$name", stops)
                break
            } catch (e: IllegalStateException) {
                if (again == 0) throw e
            }
            val all = frames(export(p, "anteprima-$name"))
            for ((i, t) in stops.withIndex()) {
                val b = BitmapFactory.decodeFile(File(out, "ritocco-anteprima-$name-$i.png").path)
                // il quadrato corre: si guarda il fotogramma più vicino fra quelli intorno
                val at = (t * 1000 * all.size / p.length).toInt()
                val n = (at - 2..at + 2).filter { it in all.indices }.minOf { differ(b, all[it], marked = false) }
                Log.i("PatchesTest", "anteprima $name a $t: $n punti diversi")
                assertTrue("$name a $t: $n punti", n < b.width * b.height / 200)
                if (name == "zona") assertEquals(0, red(b)) else assertEquals("$name a $t", t >= 500, yellow(b.getPixel(b.width * 8 / 10, b.height / 5)))
            }
        }
    }

    /** Un ritocco che non si legge ferma tutto, e del video non resta niente. */
    @Test fun seNonSiDisegnaNonEsceNiente() {
        val broken = File(out, "ritocco-rotto.png").apply { writeText("non è un'immagine") }
        val patch = FramePatch("r", broken, from, from, to)
        val cut = project(clip(), clip("b").copy(patches = listOf(patch), transition = Transition(TransitionKind.DISSOLVE, 400_000)))
        for ((i, p) in listOf(project(clip().copy(patches = listOf(patch))), cut, over().let { p -> p.copy(overlays = p.overlays.map { it.copy(patches = listOf(patch)) }) }).withIndex()) for (format in listOf(SaveFormat.MP4, SaveFormat.GIF)) {
            if (runCatching { export(p, "rotto-$i", format = format) }.isSuccess) fail("$i $format: esportato lo stesso")
            assertEquals("$i $format", emptyList<File>(), File(out, "ritocco-rotto-$i").walk().filter { it.isFile }.toList())
        }
    }

    /** Quanto pesano: una texture per ritocco, letta una volta sola. I tempi vanno nel registro. */
    @Test fun quantoCostano() {
        val one = retouch(project(clip()), 0, "costo", draw = ::lighten).clips[0].patches.single().copy(end = to)
        fun time(count: Int) = project(clip().copy(patches = List(count) { one.copy(id = "r$it") }, zones = listOf(zone(0, 1)))).let { p ->
            (0 until 3).minOf { val began = System.nanoTime(); export(p, "costo"); (System.nanoTime() - began) / 1_000_000 }
        }
        export(project(clip().copy(patches = listOf(one))), "costo")
        val all = listOf(0, 1, PatchEdits.MOST).map(::time)
        Log.i("PatchesTest", "esportare 2 s con 0, 1 e ${PatchEdits.MOST} ritocchi: $all ms")
        assertTrue("$all", all[2] < all[0] * 4 + 2_000)
    }

    private companion object {
        const val W = 640
        const val H = 360
        const val SIDE = 24f
    }
}
