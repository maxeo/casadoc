package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import androidx.media3.common.MediaItem
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Graded
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Pezzi girati e specchiati e formato del video, sul dispositivo: si parte da un'immagine con un colore per angolo e si guarda dove finisce ognuno, nel
 * video esportato, nell'anteprima e nei fermi. Il materiale si fa qui; fotogrammi e video restano in `files/studio-out`.
 */
@RunWith(AndroidJUnit4::class)
class ShapeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    /** Rosso in alto a sinistra, verde in alto a destra, bianco in basso a destra, blu in basso a sinistra: 640×360. */
    private val photo = File(out, "angoli.png").also { file ->
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint()
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE).forEachIndexed { i, color ->
            p.color = color
            val x = 320f * (i % 2)
            val y = 180f * (i / 2)
            c.drawRect(x, y, x + 320, y + 180, p)
        }
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** La stessa immagine come ripresa. */
    private val video by lazy { export(VideoProject("base", "base", listOf(Clip("a", photo, 0, s, still = true))), "angoli-base") }

    /** La ripresa come quella di un telefono in piedi: stessi pixel, con scritto di girarli di 90 gradi. */
    private val phone by lazy { hinted(video, "angoli-telefono", 90) }

    /** Gli stessi pixel di [source], con scritto di girarli di [turn] gradi. */
    private fun hinted(source: File, name: String, turn: Int): File {
        return File(out, "$name.mp4").also { to ->
            val from = MediaExtractor().apply { setDataSource(source.path) }
            val muxer = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val track = (0 until from.trackCount).first { from.getTrackFormat(it).getString("mime").orEmpty().startsWith("video/") }
            from.selectTrack(track)
            muxer.setOrientationHint(turn)
            val made = muxer.addTrack(from.getTrackFormat(track))
            muxer.start()
            val buffer = ByteBuffer.allocate(1 shl 22)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val size = from.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(0, size, from.sampleTime, from.sampleFlags)
                muxer.writeSampleData(made, buffer, info)
                from.advance()
            }
            muxer.stop()
            muxer.release()
            from.release()
        }
    }

    private fun export(p: VideoProject, name: String): File {
        val folder = File(out, name).apply { deleteRecursively(); mkdirs() }
        val made = MontageExport(context, sources, p, false, folder).run(Progress { _, _, _ -> })
        return File(out, "$name.mp4").also { made.copyTo(it, true); folder.deleteRecursively() }
    }

    private fun frame(file: File, at: Long = s / 2): Bitmap = MediaMetadataRetriever().run {
        setDataSource(file.path)
        val b = getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST)!!
        release()
        File(out, "${file.nameWithoutExtension}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b
    }

    private fun name(color: Int): Char {
        val r = Color.red(color) > 140
        val g = Color.green(color) > 140
        val b = Color.blue(color) > 140
        return if (r && g && b) 'W' else if (r && !g && !b) 'R' else if (g && !r && !b) 'G' else if (b && !r && !g) 'B' else if (!r && !g && !b) 'N' else '?'
    }

    /** I colori dei quattro angoli: in alto a sinistra, in alto a destra, in basso a sinistra, in basso a destra. */
    private fun corners(b: Bitmap, inset: Float = .1f) = listOf(inset to inset, 1 - inset to inset, inset to 1 - inset, 1 - inset to 1 - inset)
        .map { (x, y) -> name(b.getPixel((x * b.width).toInt(), (y * b.height).toInt())) }.joinToString("")

    /** Quello che ci si aspetta da [source] (i suoi quattro angoli) messo dritto con [pose]. */
    private fun expected(source: String, pose: Pose) = listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)
        .map { (x, y) -> pose.source(x, y).let { (u, v) -> source[(if (v > .5f) 2 else 0) + if (u > .5f) 1 else 0] } }.joinToString("")

    private val poses = listOf(0, 90, 180, 270).flatMap { listOf(Pose(it), Pose(it, true)) }

    private val plain = "RGBW"

    /** Il telefono gira la sua ripresa di 90 gradi: quello che era in basso a sinistra va in alto a sinistra. */
    private val turned = "BRWG"

    private fun clip(file: File, pose: Pose, still: Boolean = false) = VideoProject("x", "x", listOf(Clip("a", file, 0, s, still, pose = pose)))

    @Test fun esportaGiratiESpecchiati() {
        assertEquals(plain, corners(frame(video)))
        assertEquals(turned, corners(frame(phone)))
        assertEquals(90, sources.info(phone)!!.rotation)
        for (pose in poses) {
            val tag = "${pose.turn}${if (pose.mirror) "s" else ""}"
            for ((what, file, source) in listOf(Triple("ripresa", video, plain), Triple("telefono", phone, turned), Triple("foto", photo, plain))) {
                val made = export(clip(file, pose, what == "foto"), "giro-$what-$tag")
                val b = frame(made)
                assertEquals("$what $tag", expected(source, pose), corners(b))
                // la forma del video è quella del pezzo dritto, col giro del telefono contato una volta sola
                assertEquals("$what $tag", (b.width > b.height), (what != "telefono") != pose.sideways)
                // i fermi di dissolvenze, copertina e anteprima dicono lo stesso
                val still = Sources.frame(file, s / 2, b.width, b.height, pose)!!
                assertEquals("fermo $what $tag", expected(source, pose), corners(still))
            }
        }
    }

    /** L'altra ripresa e il pezzo di un'altra traccia passano da un altro disegno (SecondEffect). */
    @Test fun altraRipresaEAltraTraccia() {
        val full = PairLook(PairLayout.SECOND)
        for (pose in poses) {
            val tag = "${pose.turn}${if (pose.mirror) "s" else ""}"
            // nel fotogramma orizzontale un pezzo in piedi sta al centro con le bande ai lati
            fun inside(b: Bitmap): String {
                if (!pose.sideways) return corners(b)
                val w = b.height * b.height / b.width
                return corners(Bitmap.createBitmap(b, (b.width - w) / 2, 0, w, b.height))
            }
            val second = VideoProject("x", "x", listOf(Clip("a", video, 0, s, second = SecondView(phone, 0, full, pose = pose))))
            val over = VideoProject("x", "x", listOf(Clip("a", video, 0, s)), overlays = listOf(Overlay("o", phone, 0, 0, s, look = full, pose = pose)))
            // il telefono in piedi: con un quarto di giro in più torna orizzontale
            fun check(what: String, p: VideoProject) {
                val b = frame(export(p, "giro-$what-$tag"))
                val shown = if (pose.sideways) corners(b) else b.let { val w = it.height * 9 / 16; corners(Bitmap.createBitmap(it, (it.width - w) / 2, 0, w, it.height)) }
                assertEquals("$what $tag", expected(turned, pose), shown)
            }
            check("seconda", second)
            check("traccia", over)
        }
    }

    /** Ricomprime [from], più piccolo se no si copierebbe, lasciando i pixel come si vedono: di solito un video in piedi si scrive coricato, con scritto di girarlo. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun portrait(from: File, to: File) {
        val done = java.util.concurrent.CountDownLatch(1)
        var problem: Exception? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val item = EditedMediaItem.Builder(MediaItem.fromUri(android.net.Uri.fromFile(from))).setRemoveAudio(true).build()
            Transformer.Builder(context).setPortraitEncodingEnabled(true).setVideoMimeType("video/avc").addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) = done.countDown()
                override fun onError(composition: Composition, result: ExportResult, exception: ExportException) { problem = exception; done.countDown() }
            }).build().start(item.buildUpon().setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(480)))).build(), to.path)
        }
        assertTrue(done.await(60, java.util.concurrent.TimeUnit.SECONDS))
        problem?.let { throw it }
    }

    /** Pixel in piedi con scritto di girarli: chi taglia può ritrovarseli già girati nella copia, e va bene lo stesso. */
    @Test fun unTaglioDiPixelInPiediDaGirare() {
        val turned = export(VideoProject("x", "x", listOf(Clip("a", photo, 0, 2 * s, still = true, pose = Pose(90)))), "in-piedi-girato")
        val upright = File(out, "in-piedi.mp4").also { portrait(turned, it) }
        assertEquals("i pixel sono in piedi", 270 to 480, MediaExtractor().run { setDataSource(upright.path); getTrackFormat(0).let { it.getInteger("width") to it.getInteger("height") }.also { release() } })
        for (turn in listOf(90, 270)) {
            val made = frame(export(VideoProject("x", "x", listOf(Clip("a", hinted(upright, "in-piedi-$turn", turn), 300_000, 1_500_000))), "taglio-$turn"))
            assertTrue("$turn: ${made.width}×${made.height}", made.width > made.height)
            assertEquals("$turn", if (turn == 270) plain else plain.reversed(), corners(made))
        }
    }

    /** Intero lascia le bande, riempi taglia i lati; l'anteprima come l'esportazione. */
    @Test fun formati() {
        for (shape in VideoShape.entries) for (fill in listOf(false, true)) {
            val p = VideoProject("x", "x", listOf(Clip("a", video, 0, s)), shape = shape, fill = fill)
            val tag = "${shape.name.lowercase()}-${if (fill) "riempi" else "intero"}"
            val b = frame(export(p, "formato-$tag"))
            assertEquals(tag, shape.w.toFloat() / shape.h, b.width.toFloat() / b.height, .02f)
            val wide = shape == VideoShape.HORIZONTAL
            // con le bande l'angolo è nero, riempiendo si vede il colore fino al bordo
            assertEquals(tag, if (fill || wide) plain else "NNNN", corners(b, .04f))
            previewFrames(p, "formato-$tag-anteprima", listOf(500L))
            val preview = android.graphics.BitmapFactory.decodeFile(File(out, "formato-$tag-anteprima-0.png").path)
            assertEquals("anteprima $tag", corners(b, .04f), corners(preview, .04f))
            val still = PairStill(b.width, b.height, { f, t, pose -> Sources.frame(f, t, b.width, b.height, pose) }, sources::aspect, sources::length, fill = fill).of(p.clips[0], s / 2)!!
            assertEquals("fermo $tag", corners(b, .04f), corners(still, .04f))
        }
    }

    /** Colore e stili vedono il pezzo già girato: il risultato è quello della stessa foto girata prima, sul pezzo, sull'altra ripresa e su un'altra traccia. */
    @Test fun stiliEColoreSulPezzoGirato() {
        val source = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = android.graphics.LinearGradient(0f, 0f, 640f, 360f, intArrayOf(Color.rgb(200, 60, 40), Color.rgb(40, 170, 90), Color.rgb(50, 70, 190)), null, android.graphics.Shader.TileMode.CLAMP)
            c.drawPaint(p)
            p.shader = null
            p.color = Color.rgb(240, 220, 90)
            c.drawCircle(150f, 110f, 80f, p)
            p.color = Color.rgb(30, 30, 40)
            c.drawRect(420f, 210f, 560f, 320f, p)
        }
        fun save(b: Bitmap, name: String) = File(out, name).also { file -> file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val picture = save(source, "disegno.png")
        val looks = listOf("colore" to Effect(EffectKind.GRADE, 0, s, grade = listOf(Graded(Filter(Mood.CINEMA))))) +
            EffectKind.STYLES.map { it.name.lowercase() to Effect(EffectKind.STYLE, 0, s, style = it) }
        for (pose in listOf(Pose(90), Pose(270, true))) {
            val m = android.graphics.Matrix().apply { postRotate(pose.turn.toFloat()); if (pose.mirror) postScale(-1f, 1f) }
            val already = save(Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true), "disegno-${pose.turn}.png")
            val base = Clip("a", picture, 0, s, still = true)
            for ((name, effect) in looks) {
                val tag = "$name-${pose.turn}"
                same("pezzo $tag",
                    export(clip(picture, pose, true).let { p -> p.copy(clips = p.clips.map { it.copy(effects = listOf(effect)) }) }, "girato-$tag"),
                    export(VideoProject("x", "x", listOf(Clip("a", already, 0, s, still = true, effects = listOf(effect)))), "dritto-$tag"))
                val full = PairLook(PairLayout.SECOND)
                fun over(file: File, pose: Pose) = VideoProject("x", "x", listOf(base), overlays = listOf(Overlay("o", file, 0, 0, s, true, look = full, effects = listOf(effect), pose = pose)))
                same("traccia $tag", export(over(picture, pose), "traccia-girata-$tag"), export(over(already, Pose()), "traccia-dritta-$tag"))
            }
        }
    }

    private fun same(what: String, a: File, b: File) {
        val (x, y) = frame(a) to frame(b)
        assertEquals(what, y.width to y.height, x.width to x.height)
        var total = 0L
        var n = 0
        for (i in 0 until x.width step 3) for (j in 0 until x.height step 3) {
            val (p, q) = x.getPixel(i, j) to y.getPixel(i, j)
            total += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
            n += 3
        }
        val mean = total.toFloat() / n
        android.util.Log.i("ShapeTest", "$what: differenza $mean")
        org.junit.Assert.assertTrue("$what: differenza media $mean", mean < 6f)
    }

    @Test fun copertina() {
        val cover = File(out, "copertina-giro.jpg")
        MontageCover.write(sources, clip(video, Pose(90)).copy(shape = VideoShape.SQUARE, fill = true), cover)
        assertEquals(expected(plain, Pose(90)), corners(android.graphics.BitmapFactory.decodeFile(cover.path)))
    }
}
