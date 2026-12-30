package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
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
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.ui.studio.FrameCache
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Freeze
import net.maxeo.casadoc.video.HiddenZone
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
import net.maxeo.casadoc.video.ZoneEdits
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
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * Un quadrato rosso che corre su uno sfondo verde e blu, coperto: nei video esportati si guardano tutti i fotogrammi, e di rosso non ce ne deve essere. Fa quindici
 * punti a fotogramma e la zona avanza di quattro: una maschera in ritardo di un fotogramma solo ne lascerebbe fuori una striscia. Il materiale si fa qui.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ZonesDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private val background = File(out, "zone-sfondo.png").also { file ->
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        Canvas(b).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), Color.rgb(20, 150, 90), Color.rgb(30, 90, 190), Shader.TileMode.CLAMP) })
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val take = File(out, "zone-ripresa.mp4").also { if (!it.isFile || it.length() == 0L) film(it) }

    /** La ripresa di quattro secondi. */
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

    /** Dov'è il centro del quadrato: un secondo per andare e uno per tornare. */
    private fun place(time: Long): Pair<Float, Float> {
        val f = (time % (2 * s)).let { if (it < s) it else 2 * s - it } / s.toFloat()
        return .15f + .7f * f to .3f + .4f * f
    }

    private fun zone(kind: ZoneKind = ZoneKind.PIXELS, start: Long = 0, end: Long = 4 * s, keys: List<Long> = (0..4).map { it * s }) = HiddenZone("z", start, end, kind, ZoneShape.RECTANGLE,
        listOf(PairPoint((SIDE + 4) / W, (SIDE + 4) / H)), keys.map { t -> place(t).let { (x, y) -> ZoneKey(t, x, y) } })

    private fun clip(from: Long, to: Long, vararg zones: HiddenZone, id: String = "a", speed: Float = 1f, file: File = take) = Clip(id, file, from, to, speed = speed, zones = zones.toList())
    private fun project(vararg clips: Clip) = VideoProject("x", "x", clips.toList())

    /** I pezzi cominciano e finiscono fra un fotogramma e l'altro. */
    private val from = 510_000L
    private val to = 2_120_000L

    private fun export(p: VideoProject, name: String, light: Boolean = false, format: SaveFormat = SaveFormat.MP4): File {
        val folder = File(out, name).apply { deleteRecursively(); mkdirs() }
        return MontageExport(context, sources, p.copy(name = name), light, folder, format).run(Progress { _, _, _ -> })
    }

    /** Quanti punti rossi ha [b]: anche quelli smorzati da una dissolvenza o dalla compressione. */
    private fun red(b: Bitmap): Int {
        val all = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return all.count { Color.red(it) - max(Color.green(it), Color.blue(it)) > 40 }
    }

    /** I punti rossi di ogni fotogramma di [file]. */
    private fun reds(file: File): List<Int> {
        if (file.extension == "gif") {
            val movie = android.graphics.Movie.decodeFile(file.path)
            return (0 until movie.duration() step 50).map { t ->
                movie.setTime(t)
                red(Bitmap.createBitmap(movie.width(), movie.height(), Bitmap.Config.ARGB_8888).also { movie.draw(Canvas(it), 0f, 0f) })
            }
        }
        return MediaMetadataRetriever().use { r ->
            r.setDataSource(file.path)
            // in un MKV Android non li sa contare: si chiedono uno per uno, coi loro tempi
            val n = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toInt() ?: return Sources.frames(file, 0, 60 * s).map { red(r.getFrameAtTime(it, MediaMetadataRetriever.OPTION_CLOSEST)!!) }
            (0 until n step 15).flatMap { i -> r.getFramesAtIndex(i, minOf(15, n - i)).map(::red) }
        }
    }

    private fun clean(name: String, p: VideoProject, light: Boolean = false, format: SaveFormat = SaveFormat.MP4) {
        val file = export(p, name, light, format)
        val all = reds(file)
        Log.i("ZonesTest", "$name: ${all.size} fotogrammi, il peggiore ha ${all.max()} punti rossi")
        // un fotogramma da guardare sul PC
        if (format != SaveFormat.GIF) save(Sources.frame(file, p.length / 2, 640, 640)!!, name)
        assertTrue("$name: solo ${all.size} fotogrammi", all.size > 5)
        assertEquals("$name: rosso nei fotogrammi ${all.indices.filter { all[it] > 0 }.take(20)}", 0, all.max())
    }

    private fun save(b: Bitmap, name: String) = File(out, "zone-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** Se questa non trova il rosso, le altre non dicono niente. */
    @Test fun senzaZoneIlRossoSiVedeInOgniFotogramma() {
        for ((name, p) in listOf("nudo" to project(clip(from, to).copy(effects = listOf(Effect(EffectKind.VIVID, 0, 1)))), "nudo-lento" to project(clip(from, from + s / 2, speed = .5f)), "nudo-in-piedi" to project(clip(from, to)).copy(shape = VideoShape.VERTICAL))) {
            val all = reds(export(p, name))
            assertTrue("$name $all", all.size > 10 && all.min() > 20)
        }
        assertTrue(reds(export(project(clip(from, to)), "nudo-gif", format = SaveFormat.GIF)).min() > 20)
        // e sa accorgersi di un fotogramma di ritardo
        val late = zone().later(34_000)
        assertTrue(reds(export(project(clip(from, to, late)), "in-ritardo")).max() > 20)
    }

    @Test fun ogniModoDiCoprire() { for (kind in ZoneKind.entries) clean("modo-${kind.name.lowercase()}", project(clip(from, to, zone(kind)))) }

    @Test fun veloceELento() {
        clean("lento", project(clip(from, 1_500_000, zone(), speed = .5f)))
        clean("lentissimo", project(clip(from, 1_100_000, zone(), speed = .25f)))
        clean("veloce", project(clip(from, 3_900_000, zone(), speed = 4f)))
        clean("in-mezzo", project(clip(0, 700_000, zone(), id = "a"), clip(from, 1_300_000, zone(), id = "b", speed = .5f), clip(1_310_000, 3_100_000, zone(), id = "c", speed = 4f)))
    }

    @Test fun conLeTransizioni() {
        for (kind in TransitionKind.entries) clean("passaggio-${kind.name.lowercase()}", project(clip(from, 1_400_000, zone(), id = "a"), clip(2_250_000, 3_300_000, zone(), id = "b").copy(transition = Transition(kind, 600_000))))
        clean("passaggio-veloce", project(clip(from, 2_400_000, zone(), id = "a", speed = 4f), clip(2_250_000, 2_800_000, zone(), id = "b", speed = .5f).copy(transition = Transition(TransitionKind.DISSOLVE, 400_000))))
    }

    /** Il fermo immagine, fotografato fra un fotogramma e l'altro: eredita le zone di quello che si vede, anche per l'altra ripresa. */
    @Test fun fermoImmagine() {
        val made = (context.applicationContext as CasadocApp).made
        var n = 0
        // con la macchina carica Media3 si stufa di aspettare: si riprova
        fun shot(at: Long) = generateSequence { runCatching { FreezeShot.take(context, sources, made, take, at) }.getOrNull() ?: File("") }.take(3).first { it.isFile }
        for ((name, p) in listOf("fermo" to project(clip(from, to, zone())), "fermo-veloce" to project(clip(from, 3_900_000, zone(), speed = 4f)),
            "fermo-coppia" to project(clip(0, 2 * s, zone()).copy(second = SecondView(take, 700_000, PairLook(PairLayout.HALVES), zones = listOf(zone().later(-700_000)))))))
            for (at in listOf(231_000L, 415_000L)) {
                val length = sources.length(take)
                val point = Freeze.point(p, at, length)!!
                val picture = shot(point.time)
                val other = point.other?.let(::shot)
                assertTrue("la foto nuda ha il rosso", red(BitmapFactory.decodeFile(picture.path)) > 20)
                clean("$name-$at", Freeze.insert(p, at, picture, other, length, { "f${n++}" }, sources.frameAt(take, point.time), point.other?.let { sources.frameAt(take, it) })!!)
            }
    }

    @Test fun formaGiroESpecchio() {
        clean("riempi", project(clip(from, to, zone())).copy(shape = VideoShape.VERTICAL, fill = true))
        clean("intero", project(clip(from, to, zone())).copy(shape = VideoShape.VERTICAL))
        for (pose in listOf(Pose(90), Pose(270, true), Pose(180), Pose(0, true))) clean("giro-${pose.turn}-${pose.mirror}", project(clip(from, to, zone(ZoneKind.BLUR))).posed("a") { pose })
        // gli stessi pixel con scritto nel file di girarli: le zone stanno sull'immagine dritta
        val phone = remuxed("zone-telefono", 90) { it }
        val zones = ZoneEdits.posed(listOf(zone()), Pose(), Pose(90))
        clean("telefono", project(clip(from, to, file = phone).copy(zones = zones)))
        clean("telefono-riempi", project(clip(from, to, file = phone).copy(zones = zones)).posed("a") { Pose(180) }.copy(shape = VideoShape.SQUARE, fill = true))
    }

    /** La stessa ripresa, girata di [turn] gradi da chi la guarda e coi tempi dei fotogrammi cambiati da [time]. */
    private fun remuxed(name: String, turn: Int, time: (Long) -> Long) = File(out, "$name.mp4").also { to ->
        val from = MediaExtractor().apply { setDataSource(take.path); selectTrack(0) }
        val muxer = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer.setOrientationHint(turn)
        val track = muxer.addTrack(from.getTrackFormat(0))
        muxer.start()
        val buffer = ByteBuffer.allocate(1 shl 22)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val size = from.readSampleData(buffer, 0)
            if (size < 0) break
            info.set(0, size, time(from.sampleTime), from.sampleFlags)
            muxer.writeSampleData(track, buffer, info)
            from.advance()
        }
        muxer.stop()
        muxer.release()
        from.release()
    }

    /** Fotogrammi a distanze molto diverse, come in una registrazione dello schermo; la zona è corretta su ognuno. */
    @Test fun fotogrammiADistanzeDiverse() {
        val gaps = listOf(16_000L, 33_000L, 210_000L, 50_000L, 90_000L, 17_000L)
        val frames = Sources.frames(take, 0, 4 * s)
        val times = frames.indices.runningFold(0L) { t, i -> t + gaps[i % gaps.size] }
        // chi scrive il file arrotonda: i tempi veri si rileggono
        val file = remuxed("zone-variabile", 0) { t -> times[frames.indexOfFirst { abs(it - t) < 5 }] }
        val real = Sources.frames(file, 0, 60 * s)
        val z = zone().copy(end = 60 * s, keys = real.mapIndexed { i, t -> place(frames[i]).let { (x, y) -> ZoneKey(t, x, y) } })
        clean("variabile", project(clip(400_000, 4_300_000, z, file = file)))
        clean("variabile-lento", project(clip(400_000, 2_300_000, z, file = file, speed = .5f)))
        clean("variabile-altra-traccia", project(photo(2 * s)).copy(overlays = listOf(Overlay("o", file, 0, 400_000, 2_400_000, look = PairLook(PairLayout.SECOND), zones = listOf(z)))))
    }

    private fun photo(length: Long) = Clip("f", background, 0, length, still = true)

    @Test fun altraRipresaEAltraTraccia() {
        for ((name, look) in listOf("intera" to PairLook(PairLayout.SECOND), "riquadro" to PairLook(PairLayout.INSET, size = .8f))) {
            clean("traccia-$name", project(photo(2 * s)).copy(overlays = listOf(Overlay("o", take, 200_000, from, to, look = look, zones = listOf(zone())))))
            clean("traccia-$name-lenta", project(photo(2 * s)).copy(overlays = listOf(Overlay("o", take, 200_000, from, 1_300_000, look = look, speed = .5f, zones = listOf(zone())))))
            val offset = 700_000L
            clean("seconda-$name", project(Clip("a", take, 0, 2 * s, zones = listOf(zone()), second = SecondView(take, offset, look, zones = listOf(zone().later(-offset))))))
        }
        // tutte e due insieme, e il pezzo girato
        clean("meta", project(clip(from, to, zone())).copy(overlays = listOf(Overlay("o", take, 0, from + s, to + s, look = PairLook(PairLayout.HALVES), zones = listOf(zone(ZoneKind.COVER)))))
            .posed("o") { Pose(90) })
    }

    @Test fun gifLeggeraEMkv() {
        val p = project(clip(from, to, zone()))
        clean("gif", p, format = SaveFormat.GIF)
        clean("leggera", p, light = true)
        clean("mkv", p, format = SaveFormat.MKV)
        // da un fotogramma intero si copierebbe tutto senza guardare
        clean("intero-da-zero", project(clip(0, 4 * s, zone())))
    }

    /** Quanto pesa disegnarle: i tempi vanno nel registro, e otto zone sfocate, il massimo, non devono moltiplicare l'attesa. */
    @Test fun quantoCostano() {
        fun time(count: Int): Long {
            val p = project(clip(from, to, *Array(count) { zone(ZoneKind.BLUR).copy(id = "z$it") }).copy(effects = listOf(Effect(EffectKind.BRIGHTER, 0, 4 * s))))
            return (0 until 3).minOf { val began = System.nanoTime(); export(p, "costo"); (System.nanoTime() - began) / 1_000_000 }
        }
        export(project(clip(from, to, zone())), "costo")
        val all = listOf(0, 1, 8).map(::time)
        Log.i("ZonesTest", "esportare 1,6 s con 0, 1 e 8 zone: $all ms")
        assertTrue("$all", all[2] < all[0] * 4 + 2_000)
    }

    /** Con `-e rounds N`: tante esportazioni uguali. Dopo aver letto il fermo della dissolvenza un fotogramma arriva con l'immagine di quello prima. */
    @Test fun ripetendo() {
        val rounds = InstrumentationRegistry.getArguments().getString("rounds")?.toInt() ?: 1
        val plain = project(clip(from, to, zone()))
        val dissolve = project(clip(from, 1_400_000, zone(), id = "a"), clip(2_250_000, 3_300_000, zone(), id = "b").copy(transition = Transition(TransitionKind.DISSOLVE, 600_000)))
        val bad = ArrayList<String>()
        for (i in 0 until rounds) for ((name, p) in listOf("semplice" to plain, "dissolvenza" to dissolve)) {
            val all = reds(export(p, "ripeti-$name"))
            all.forEachIndexed { n, red -> if (red > 0) bad += "$name $i: fotogramma $n, $red punti" }
        }
        Log.i("ZonesTest", "ripetendo $rounds: $bad")
        assertEquals("$bad", 0, bad.size)
    }

    /** Solo una parte del pezzo: dentro il tratto niente rosso dal primo all'ultimo fotogramma, fuori resta com'è. */
    @Test fun soloUnTratto() {
        for (speed in listOf(1f, .5f, 4f)) {
            val (a, b) = 900_000L to 1_700_000L
            val c = clip(from, to + s, zone(start = a, end = b), speed = speed)
            val file = export(project(c), "tratto-$speed")
            val times = MediaExtractor().run { setDataSource(file.path); selectTrack((0 until trackCount).first { getTrackFormat(it).getString("mime")!!.startsWith("video/") }); val all = ArrayList<Long>(); while (sampleTime >= 0) { all += sampleTime; advance() }; release(); all.sorted() }
            val all = reds(file)
            assertEquals(times.size, all.size)
            for ((t, n) in times.zip(all)) {
                val at = c.fileAt(t)
                if (at in a..b) assertEquals("$speed: rosso a $at", 0, n) else if (at < a - 100_000 || at > b + 100_000) assertTrue("$speed: coperto a $at", n > 20)
            }
        }
    }

    /** L'immagine del documento, i fermi e le miniature della striscia. */
    @Test fun copertinaFermiEMiniature() {
        val target = File(out, "zone-copertina.jpg")
        for ((name, p) in listOf("a" to project(clip(from, to, zone())), "velocità" to project(clip(from, to, zone(), speed = .5f)),
            "traccia" to project(photo(2 * s)).copy(overlays = listOf(Overlay("o", take, 0, from, to, look = PairLook(PairLayout.SECOND), zones = listOf(zone())))),
            "giro" to project(clip(from, to, zone())).posed("a") { Pose(90) }.copy(shape = VideoShape.SQUARE, fill = true))) {
            MontageCover.write(sources, p, target)
            assertEquals(name, 0, red(BitmapFactory.decodeFile(target.path)))
        }
        val c = clip(from, to, zone())
        val still = PairStill(W, H, { f, t, pose -> Sources.frame(f, t, W, H, pose) }, sources::aspect, sources::length, strict = true)
        for (t in from until to step 47_000) assertEquals("fermo a $t", 0, red(still.of(c, t)!!))
        val frames = FrameCache(96, sources::aspect)
        try {
            for (t in from until to step 97_000) {
                var made: Bitmap? = null
                for (i in 0 until 200) {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync { frames.get(take, t, hidden = FrameCache.Hidden(c.zones, c.start, c.end))?.let { made = android.graphics.Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888).also { b -> IntArray(it.width * it.height).let { all -> it.readPixels(all); b.setPixels(all, 0, it.width, 0, 0, it.width, it.height) } } } }
                    if (made != null) break
                    Thread.sleep(25)
                }
                assertEquals("miniatura a $t", 0, red(checkNotNull(made)))
            }
        } finally {
            frames.close()
        }
    }

    /** Quello che disegna l'anteprima, saltando e andando: tutti i fotogrammi che arrivano allo schermo. */
    @Test fun anteprima() {
        val pieces = project(clip(from, 1_400_000, zone(), id = "a"), clip(2_250_000, 3_300_000, zone(), id = "b", speed = .5f).copy(transition = Transition(TransitionKind.DISSOLVE, 600_000)))
        val over = project(photo(2 * s)).copy(overlays = listOf(Overlay("o", take, 0, from, to, look = PairLook(PairLayout.SECOND), zones = listOf(zone()))))
        val pair = project(Clip("a", take, 0, 2 * s, zones = listOf(zone()), second = SecondView(take, 700_000, PairLook(PairLayout.HALVES), zones = listOf(zone().later(-700_000)))))
        for ((name, p) in listOf("pezzi" to pieces, "traccia" to over, "seconda" to pair)) for (later in listOf(false, true)) {
            val all = ArrayList<Int>()
            val stops = listOf(0L, 333, 640, 700, 890, 893, 950, 1100, 1500)
            // con la macchina carica Media3 si stufa di aspettare e il lettore si spegne: l'app riparte, e così la prova; quello che si è già visto conta lo stesso
            for (again in 2 downTo 0) try {
                previewFrames(p, "zone-anteprima-$name", stops, later = later) { b -> synchronized(all) { all += red(b) } }
                break
            } catch (e: IllegalStateException) {
                if (again == 0) throw e
            }
            Log.i("ZonesTest", "anteprima $name: ${all.size} fotogrammi, il peggiore ${all.max()}")
            // uno per ogni sosta; andando un emulatore carico può non farne in tempo nessuno
            assertTrue("$name ${all.size}", all.size >= stops.size)
            assertEquals("$name $later: ${all.indices.filter { all[it] > 0 }.take(20)}", 0, all.max())
        }
        // anche qui la prova deve saper cadere
        val bare = ArrayList<Int>()
        previewFrames(project(clip(from, to)), "zone-anteprima-nuda", listOf(0L, 500)) { b -> synchronized(bare) { bare += red(b) } }
        assertTrue(bare.max() > 20)
    }

    /** Fermandosi su un fotogramma si vede proprio quello: chi corregge una zona deve avere davanti l'istante che scrive. */
    @Test fun siVedeIlFotogrammaChiesto() {
        val times = Sources.frames(take, 0, 4 * s)
        // anche l'ultimo
        val wanted = listOf(1, 7, 20, 29, 41, times.lastIndex)
        val shown = previewed(project(Clip("a", take, 0, 4 * s)), "zone-passo", wanted.map { maxOf(0, times[it] - 999) / 1000 })
        for ((i, b) in shown.withIndex()) {
            val all = (0 until b.width * b.height).filter { b.getPixel(it % b.width, it / b.width).let { c -> Color.red(c) - max(Color.green(c), Color.blue(c)) > 90 } }.map { it % b.width }
            val x = (all.min() + all.max() + 1) / 2f / b.width
            assertEquals("fotogramma ${wanted[i]}", place(times[wanted[i]]).first, x, .008f)
        }
    }

    private fun previewed(p: VideoProject, name: String, times: List<Long>): List<Bitmap> {
        previewFrames(p, name, times)
        return times.indices.map { BitmapFactory.decodeFile(File(out, "$name-$it.png").path) }
    }

    /** Una maschera che non si può disegnare ferma l'esportazione, e del video non resta niente. */
    @Test fun seNonSiRiesceACoprireNonEsceNiente() {
        val broken = listOf(zone().copy(shape = ZoneShape.FREE, points = emptyList()), zone().copy(keys = emptyList()))
        val projects = broken.flatMap { z -> listOf(project(clip(from, to, z)), project(clip(from, to), clip(from, to, z, id = "b").copy(transition = Transition(TransitionKind.DISSOLVE, 400_000))),
            project(photo(2 * s)).copy(overlays = listOf(Overlay("o", take, 0, from, to, look = PairLook(PairLayout.SECOND), zones = listOf(z))))) }
        for ((i, p) in projects.withIndex()) for (format in listOf(SaveFormat.MP4, SaveFormat.GIF, SaveFormat.MKV)) {
            val name = "rotta-$i"
            val result = runCatching { export(p, name, format = format) }
            if (result.isSuccess) fail("$name $format: esportato lo stesso")
            assertEquals("$name $format", emptyList<File>(), File(out, name).walk().filter { it.isFile }.toList())
        }
    }

    private companion object {
        const val W = 640
        const val H = 360

        /** Metà del lato del quadrato. */
        const val SIDE = 24f
    }
}
