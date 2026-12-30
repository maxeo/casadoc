package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.effect.TimestampAdjustment
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.SeekableMuxerOutput
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.collect.ImmutableList
import net.maxeo.casadoc.convert.media.SoundReader
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Che cosa fa Media3 con `EditedMediaItem.Builder.setSpeed`, prima di costruirci sopra la velocità dei pezzi. La ripresa di prova porta scritto in ogni
 * fotogramma, a quadretti bianchi e neri, il suo istante; un effetto ci scrive sotto il tempo che riceve. Così ogni fotogramma visto dice da solo da dove
 * viene e che ora credeva che fosse l'effetto, esportando e nell'anteprima. L'audio è un tono fisso con un fischio ogni secondo.
 * Le misure vanno nel registro (`Speed`).
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SpeedDeviceTest {
    /** Il tratto [from]–[to] della ripresa, in millesimi, [speed] volte più veloce. */
    private class Piece(val from: Int, val to: Int, val speed: Float, val file: File = take, val photo: Boolean = false) {
        val length get() = (to - from) / speed.toDouble()
    }

    /** Quello che si è visto e sentito: per ogni fotogramma l'istante in cui sta, quello del file e quello dato all'effetto, in millesimi. */
    private class Seen(val frames: List<Triple<Double, Int, Int>>, val sound: FloatArray, val rate: Int)

    /** Come si dice la velocità a Media3. */
    private enum class Way {
        /** `setSpeed` e basta. */
        PLAIN,

        /** Il tempo del video con una mappa nostra, che parte dall'inizio del pezzo, e l'audio con Sonic, che non cambia il tono. */
        OWN
    }

    private fun items(pieces: List<Piece>, way: Way) = pieces.mapIndexed { i, p ->
        val from = (starts(pieces)[i] * 1000).roundToLong()
        val video = listOf(Presentation.createForWidthAndHeight(WIDTH, HEIGHT, Presentation.LAYOUT_SCALE_TO_FIT), OverlayEffect(ImmutableList.of<TextureOverlay>(Stamp(1))))
        if (p.photo) EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(p.file)).setImageDurationMs(p.to.toLong()).build()).setDurationUs(p.to * 1000L).setFrameRate(30)
            .setEffects(Effects(emptyList(), video)).build()
        else if (way == Way.PLAIN || p.speed == 1f) item(p).setEffects(Effects(emptyList(), video)).build()
        else item(p, set = false).setEffects(Effects(listOf(SonicAudioProcessor().apply { setSpeed(p.speed) }),
            listOf(TimestampAdjustment({ time, to -> to.onTimestamp(from + ((time - from) / p.speed.toDouble()).roundToLong()) }, Constant(p.speed))) + video)).build()
    }

    private fun item(p: Piece, set: Boolean = true) = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(p.file))
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(p.from * 1000L).setEndPositionUs(p.to * 1000L).build()).build())
        .setDurationUs(LENGTH * 1000L).apply { if (set && p.speed != 1f) setSpeed(Constant(p.speed)) }

    /** Come in [Montage]: la sequenza dei pezzi con l'audio forzato e, se c'è, un audio in una sequenza sua, da [at]. */
    private fun composition(pieces: List<Piece>, way: Way = Way.OWN, other: Piece? = null, at: Int = 0): Composition {
        val main = EditedMediaItemSequence.Builder(items(pieces, way)).experimentalSetForceAudioTrack(true).build()
        val rest = pieces.sumOf { it.length } - at - (other?.length ?: 0.0)
        return Composition.Builder(listOfNotNull(main, other?.let {
            EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addGap(at * 1000L).addItem(item(it).setRemoveVideo(true)
                // nelle altre sequenze l'anteprima vuole setSpeed; il tono si rimette dopo
                .setEffects(Effects(listOf(SonicAudioProcessor().apply { setPitch(1 / it.speed) }), emptyList())).build()).addGap((rest * 1000).toLong()).build()
        })).build()
    }

    private fun exported(name: String, c: Composition): Seen {
        val made = File(folder, "$name.mp4")
        export(c, made)
        val x = MediaExtractor()
        val times = ArrayList<Double>()
        try {
            x.setDataSource(made.path)
            x.selectTrack((0 until x.trackCount).first { x.getTrackFormat(it).getString("mime")!!.startsWith("video/") })
            while (x.sampleTime >= 0) {
                times += x.sampleTime / 1000.0
                x.advance()
            }
        } finally {
            x.release()
        }
        times.sort()
        val frames = ArrayList<Triple<Double, Int, Int>>()
        MediaMetadataRetriever().use { r ->
            r.setDataSource(made.path)
            for (from in times.indices step 20) r.getFramesAtIndex(from, minOf(20, times.size - from)).forEachIndexed { i, b ->
                frames += Triple(times[from + i], code(0) { px, py -> b.getPixel(px, py) }, code(1) { px, py -> b.getPixel(px, py) })
            }
        }
        val (sound, rate) = decoded(made)
        return Seen(frames, sound, rate)
    }

    /** Suona la composizione da [from]; prima si ferma nei punti [stops] e dice che istante del file si vede. */
    private fun previewed(c: Composition, from: Long = 0, stops: List<Long> = emptyList(), stopped: (Long, Int) -> Unit = { _, _ -> }): Seen {
        val main = InstrumentationRegistry.getInstrumentation()
        val out = Samples()
        val frames = ConcurrentLinkedQueue<Triple<Double, Int, Int>>()
        val worker = HandlerThread("frames").apply { start() }
        val reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 4)
        reader.setOnImageAvailableListener({ r ->
            r.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val data = plane.buffer
                fun pixel(px: Int, py: Int) = (data.get(py * plane.rowStride + px * plane.pixelStride).toInt() and 0xff).let { Color.rgb(it, it, it) }
                val now = code(1, ::pixel)
                frames += Triple(now.toDouble(), code(0, ::pixel), now)
            }
        }, Handler(worker.looper))
        val ended = CountDownLatch(1)
        val ready = CountDownLatch(1)
        val problem = AtomicReference<PlaybackException?>()
        lateinit var player: CompositionPlayer
        main.runOnMainSync {
            player = CompositionPlayer.Builder(context).setAudioMixerFactory(SoftMixer.Factory())
                .setAudioSink(DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(TeeAudioProcessor(out))).build()).build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) ready.countDown()
                    if (state == Player.STATE_ENDED) ended.countDown()
                }
                override fun onPlayerError(error: PlaybackException) {
                    problem.set(error)
                    ready.countDown()
                    ended.countDown()
                }
            })
            player.setVideoSurface(reader.surface, Size(WIDTH, HEIGHT))
            player.setComposition(c)
            player.prepare()
        }
        try {
            assertTrue("il lettore non è mai pronto", ready.await(30, TimeUnit.SECONDS))
            for (at in stops) {
                frames.clear()
                main.runOnMainSync { player.seekTo(at) }
                val until = System.currentTimeMillis() + 10_000
                var seen = -1
                // il fotogramma di prima può arrivare ancora: si guarda quando non ne arrivano più
                while ((frames.isEmpty() || frames.size != seen) && System.currentTimeMillis() < until) {
                    seen = frames.size
                    Thread.sleep(1500)
                }
                stopped(at, frames.lastOrNull()?.second ?: -1)
            }
            if (from > 0) {
                main.runOnMainSync { player.seekTo(from) }
                Thread.sleep(700)
            }
            frames.clear()
            main.runOnMainSync { player.play() }
            assertTrue("il lettore non arriva in fondo", ended.await(150, TimeUnit.SECONDS))
            assertNull(problem.get())
        } finally {
            main.runOnMainSync { player.release() }
            reader.close()
            worker.quitSafely()
        }
        return Seen(frames.sortedBy { it.first }, out.all(), out.rate)
    }

    /** Dove comincia ogni pezzo, in millesimi. */
    private fun starts(pieces: List<Piece>) = pieces.runningFold(0.0) { at, p -> at + p.length }

    /** Controlla [seen]: ogni fotogramma viene dal punto giusto del file, l'effetto riceve il tempo del montaggio, i fischi cadono sull'immagine giusta e il tono non cambia. */
    private fun check(what: String, pieces: List<Piece>, seen: Seen, shift: Double = 0.0, own: Double, whole: Boolean = true, late: Double = 0.0, early: Double = 0.0): List<String> {
        val starts = starts(pieces)
        val effect = seen.frames.maxOfOrNull { (at, _, now) -> abs(at - now) } ?: Double.POSITIVE_INFINITY
        var worst = 0.0
        for ((i, p) in pieces.withIndex()) {
            val here = seen.frames.filter { it.first >= starts[i] - .6 && it.first < starts[i + 1] - .6 }
            if (!p.photo) for ((at, file, _) in here) worst = maxOf(worst, abs(file - (p.from + (at - starts[i]) * p.speed)) / p.speed)
            if (whole && here.isEmpty()) worst = Double.POSITIVE_INFINITY
        }
        val apart = ArrayList<Double>()
        val limits = ArrayList<Double>()
        val tones = ArrayList<Int>()
        for ((i, p) in pieces.withIndex()) if (p.file == take && !p.photo) {
            for (beep in BEEPS) if (beep >= p.from + 50 && beep + BEEP <= p.to) {
                val expected = starts[i] + (beep - p.from) / p.speed
                if (expected < shift + 100) continue
                // stirando un suono Sonic ne allarga l'inizio di una decina di millesimi del file: a 0,25× sono una quarantina di quelli che si sentono
                limits += maxOf(FRAME, 12.0 / p.speed)
                apart += seen.beep(expected - shift) + shift - own - expected
            }
            // il tono, lontano dai bordi del pezzo e dai fischi
            val quiet = (p.from + 50..p.to - 150 step 50).firstOrNull { t -> BEEPS.none { t < it + BEEP + 50 && t + 100 > it - 50 } } ?: continue
            val a = starts[i] + (quiet - p.from) / p.speed - shift
            if (a > 0) tones += listOf(220, 440, 880, 110, 1760).maxBy { seen.tone(it, a, a + 100 / p.speed) }
        }
        val counts = pieces.indices.map { i -> seen.frames.count { it.first >= starts[i] - .6 && it.first < starts[i + 1] - .6 } }
        val line = "$what: fotogrammi $counts; tempo dell'effetto lontano al più %.1f ms da quello del montaggio; immagine fuori posto al più %.1f ms; fischi %s ms; tono %s Hz; audio %.0f ms su %.0f"
            .format(effect, worst, apart.map { "%.0f".format(it) }, tones, seen.sound.size * 1000.0 / seen.rate, starts.last() - shift)
        Log.i(TAG, line)
        File(folder, "results.txt").appendText(line + "\n")
        return if (effect <= 1.0 && worst <= FRAME && apart.indices.all { apart[it] >= -limits[it] - early && apart[it] <= limits[it] + late } && tones.all { it == 440 }) emptyList() else listOf(line)
    }

    private fun both(name: String, pieces: List<Piece>) = assertEquals(emptyList<String>(),
        check("$name, esportato", pieces, exported(name, composition(pieces)), own = delay) + check("$name, anteprima", pieces, previewed(composition(pieces)), own = 0.0,
            // Nell'anteprima ogni ripresa senza traccia audio ritarda di circa 11 ms, divisi per la velocità, l'audio che segue: Media3 lo fa anche a 1×, e i ritardi si sommano.
            late = pieces.sumOf { if (it.file == silent) 12.0 / it.speed else 0.0 }))

    /** Senza velocità: quanto sbagliano già le misure. */
    @Test fun normal() = both("normale", listOf(Piece(0, 2000, 1f), Piece(1000, 3000, 1f)))

    /** Lento, normale, veloce: il secondo e il terzo pezzo dicono se dopo un cambio di velocità audio e immagine sono ancora insieme. */
    @Test fun slowThenFast() = both("lento e veloce", listOf(Piece(0, 2000, .5f), Piece(0, 2000, 1f), Piece(1000, 3000, 2f)))

    /**
     * `setSpeed` da solo, com'è in Media3 1.9.5: il tono cambia con la velocità e, esportando, dal secondo pezzo in poi i fotogrammi sono fuori posto o mancano.
     * Se questa prova cade, Media3 è cambiato: forse la strada nostra non serve più.
     */
    @Test fun setSpeedAloneIsNotEnough() {
        val pieces = listOf(Piece(0, 2000, .5f), Piece(0, 2000, 1f), Piece(1000, 3000, 2f))
        val video = check("solo setSpeed, esportato", pieces, exported("solo", composition(pieces, Way.PLAIN)), own = delay).single()
        val live = check("solo setSpeed, anteprima", pieces, previewed(composition(pieces, Way.PLAIN)), own = 0.0).single()
        assertTrue(video, " 0]; tempo" in video && "tono [220, 440, 880]" in video)
        assertTrue(live, "tono [220, 440, 880]" in live)
    }

    /**
     * Se il primo pezzo comincia fra due fotogrammi, esportando Media3 porta a zero il primo fotogramma ma non l'audio: tutto il video va avanti di quel resto diviso per la velocità.
     * A 1× è meno di un fotogramma; a 0,25× sono 89 ms. Il primo pezzo va quindi fatto cominciare su un fotogramma.
     */
    @Test fun startBetweenFrames() {
        val pieces = listOf(Piece(1411, 1691, .25f))
        val (at, _, now) = exported("inizio", composition(pieces)).frames.first()
        Log.i(TAG, "inizio fra due fotogrammi: il primo sta a $at ms, doveva stare a $now")
        assertEquals(0.0, at, .5)
        assertTrue("$now", now > FRAME)
    }

    /** Gli estremi, con tagli che non cadono su un fotogramma, uno dopo l'altro: gli errori non devono sommarsi. */
    @Test fun manyPieces() = both("tanti", listOf(Piece(333, 1077, .5f), Piece(1201, 3799, 4f), Piece(1411, 1691, .25f), Piece(401, 1859, 2f), Piece(1333, 1777, .5f), Piece(250, 1750, 1.5f), Piece(2411, 2791, .7f)))

    /** Una foto e una ripresa senza audio, con l'audio forzato: da sole l'orologio dell'audio non partirebbe. */
    @Test fun withoutSound() = both("senza audio", listOf(Piece(0, 1000, 1f, photo, photo = true), Piece(500, 1500, .5f, silent), Piece(1000, 3000, 2f)))

    @Test fun withoutSoundNormal() = both("senza audio, normale", listOf(Piece(0, 1000, 1f, photo, photo = true), Piece(500, 1500, 1f, silent), Piece(1000, 3000, 1f)))

    @Test fun onlyWithoutSound() = both("solo senza audio", listOf(Piece(500, 1500, .5f, silent), Piece(1000, 3000, 2f, silent)))

    /** L'audio di un'altra traccia, rallentato dopo un vuoto, sotto una foto. */
    @Test fun anotherTrack() {
        val under = listOf(Piece(0, 5000, 1f, photo, photo = true))
        val over = Piece(1000, 3000, .5f)
        val wrong = ArrayList<String>()
        for ((what, seen, own) in listOf(Triple("esportata", exported("traccia", composition(under, other = over, at = 700)), delay), Triple("anteprima", previewed(composition(under, other = over, at = 700)), 0.0))) {
            // il fischio a 1,5 s del file: 700 + 500 / 0,5; quello a 2,5: 700 + 1500 / 0,5
            val apart = listOf(1700.0, 3700.0).map { seen.beep(it) - own - it }
            val line = "altra traccia, $what: fischi $apart ms"
            Log.i(TAG, line)
            File(folder, "results.txt").appendText(line + "\n")
            if (apart.any { it.isNaN() || abs(it) > FRAME } || listOf(220, 440, 880).maxBy { seen.tone(it, 2300.0, 2600.0) } != 440) wrong += line
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** Saltando dentro un pezzo rallentato o accelerato si vede il fotogramma giusto, e ripartendo da lì audio e immagine sono insieme. */
    @Test fun jumps() {
        val pieces = listOf(Piece(0, 2000, .5f), Piece(0, 2000, 1f), Piece(1000, 3000, 2f))
        val found = ArrayList<String>()
        val wrong = ArrayList<String>()
        val seen = previewed(composition(pieces), from = 2000, stops = listOf(1000, 3000, 5000, 6500, 1000, 3500)) { at, file ->
            val i = starts(pieces).indexOfLast { it <= at }
            val expected = pieces[i].from + (at - starts(pieces)[i]) * pieces[i].speed
            found += "$at→$file (atteso ${expected.roundToInt()})"
            if (abs(file - expected) > FRAME * pieces[i].speed + 1) wrong += "$at→$file"
        }
        Log.i(TAG, "salti: $found")
        File(folder, "results.txt").appendText("salti: $found\n")
        wrong += check("da 2 s, anteprima", pieces, seen, shift = 2000.0, own = 0.0, whole = false)
        assertEquals(emptyList<String>(), wrong)
    }

    // da qui in poi il montaggio lo fa l'app, con [Montage]

    /** Il montaggio [p] come va all'esportazione o, con [live], all'anteprima; con [stamped] alla fine c'è scritto il tempo che riceve chi disegna. */
    private fun built(p: VideoProject, live: Boolean, stamped: Boolean = true): Composition {
        val sources = Sources(context)
        val c = Montage(p, WIDTH, HEIGHT, { f, t, pose -> Sources.frame(f, t, WIDTH, HEIGHT, pose) }, { emptyList() }, { emptyList() }, true, sources::length, sources::aspect, sources::audio, sources::frameAt, live = live).build()
        if (!stamped) return c
        val first = c.sequences.first()
        val items = first.editedMediaItems.map { it.buildUpon().setEffects(Effects(it.effects.audioProcessors, it.effects.videoEffects + OverlayEffect(ImmutableList.of<TextureOverlay>(Stamp(1))))).build() }
        return Composition.Builder(listOf(EditedMediaItemSequence.Builder(items).experimentalSetForceAudioTrack(first.forceAudioTrack).build()) + c.sequences.drop(1)).setHdrMode(c.hdrMode).build()
    }

    private fun project(pieces: List<Piece>) = VideoProject("p", "", pieces.mapIndexed { i, p -> Clip("c$i", p.file, p.from * 1000L, p.to * 1000L, still = p.photo, speed = p.speed) })

    /** Quello che ha fatto [Montage] con [p]; [pieces] è come deve venire, se non è proprio [p]. */
    private fun montage(name: String, p: VideoProject, pieces: List<Piece>): Seen {
        val made = exported(name, built(p, false))
        assertEquals(emptyList<String>(), check("$name, montaggio esportato", pieces, made, own = delay) + check("$name, montaggio nell'anteprima", pieces, previewed(built(p, true)), own = 0.0,
            early = pieces.maxOf { if (it.from % 10 == 0) 0.0 else 10.0 / it.speed }))
        return made
    }

    @Test fun montageSlowThenFast() {
        val pieces = listOf(Piece(0, 2000, .5f), Piece(0, 2000, 1f), Piece(1000, 3000, 2f))
        montage("lento e veloce", project(pieces), pieces)
    }

    /** Una scritta sopra un pezzo a 2×, e una a cavallo fra lui e quello a 0,5×: si vedono proprio dai loro istanti del montaggio, sul fotogramma giusto della ripresa. */
    @Test fun titlesOverSpeed() {
        val pieces = listOf(Piece(0, 1000, 1f, silent), Piece(0, 4000, 2f, silent), Piece(0, 1000, .5f, silent))
        // blocchi pieni nella metà di sotto, che nella ripresa è nera
        val titles = listOf(Title("sopra", "████████", 1_500_000, 2_000_000, .5f, .75f), Title("a cavallo", "████████", 2_800_000, 3_400_000, .5f, .75f))
        val seen = exported("scritte", built(project(pieces).copy(titles = titles), false, stamped = false)).frames
        val wrong = seen.filter { (at, file, lit) ->
            val i = starts(pieces).indexOfLast { it <= at + .6 }.coerceAtMost(pieces.lastIndex)
            // i tempi scritti nel file sono arrotondati: entro un millesimo dal bordo vale l'uno e l'altro
            val edge = titles.any { abs(it.start / 1000.0 - at) < 1 || abs(it.end / 1000.0 - at) < 1 }
            !edge && (lit != 0) != titles.any { at * 1000 >= it.start && at * 1000 < it.end } || abs(file - (at - starts(pieces)[i]) * pieces[i].speed) > 2
        }
        val shown = seen.filter { it.third != 0 }.map { it.first }
        val line = "scritte: ${seen.size} fotogrammi, accese in ${shown.size}, da %.0f a %.0f e da %.0f a %.0f ms".format(shown.first(), shown.last { it < 2400 }, shown.first { it > 2400 }, shown.last())
        Log.i(TAG, line)
        File(folder, "results.txt").appendText(line + "\n")
        assertEquals(emptyList<Any>(), wrong)
        assertTrue("${seen.size}", seen.size > 170)
    }

    /** Fino a 4×, coi tagli fuori dai fotogrammi: esportando non se ne scrivono più di 60 al secondo. */
    @Test fun montageManyPieces() {
        // nell'anteprima Media3 comincia l'audio di un pezzo dal primo blocco intero, qui di 10 ms: a 0,25× sono fino a 40 di quelli che si sentono
        val pieces = listOf(Piece(1200, 3800, 4f), Piece(333, 1077, .5f), Piece(1201, 3799, 4f), Piece(1411, 1691, .25f), Piece(401, 1859, 2f), Piece(250, 1750, 1.5f), Piece(2411, 2791, .7f))
        val frames = montage("tanti", project(pieces), pieces).frames.map { it.first }
        assertTrue("${frames.size}", frames.count { it < 650 } in 36..42)
    }

    /** Il primo pezzo comincia fra due fotogrammi: parte da quello che si vede lì, e immagine e suono restano insieme fino in fondo. */
    @Test fun montageStartsBetweenFrames() {
        val asked = listOf(Piece(1411, 1691, .25f), Piece(0, 2000, 1f), Piece(1000, 3000, 2f))
        montage("inizio", project(asked), listOf(Piece(1400, 1680, .25f)) + asked.drop(1))
    }

    /**
     * Tutto insieme: A rallentata, normale e accelerata, a due camere, sotto altre tracce che vanno ognuna alla sua velocità. Le altre riprese coprono tutto, così
     * il tempo che si legge è il loro.
     */
    @Test fun montageWithTracks() {
        val whole = PairLook(PairLayout.SECOND)
        val quiet = ClipSound(muted = true)
        val p = VideoProject("p", "", listOf(
            Clip("lenta", take, 0, 2_000_000, speed = .5f), Clip("due", take, 0, 2_000_000, second = SecondView(silent, 1_000_000, whole), speed = 2f), Clip("ultima", take, 0, 4_000_000, speed = 2f),
        ), overlays = listOf(
            Overlay("1", silent, 700_000, 1_000_000, 3_000_000, look = whole, sound = quiet, speed = 2f), Overlay("2", take, 2_000_000, 2_600_000, 3_000_000, look = whole, track = 2, speed = .25f),
            Overlay("3", silent, 5_200_000, 0, 1_000_000, look = whole, speed = 1f),
        ), sounds = listOf())
        val wrong = ArrayList<String>()
        for ((what, seen, own) in listOf(Triple("esportato", exported("tracce", built(p, false)), delay), Triple("anteprima", previewed(built(p, true)), 0.0))) {
            var worst = 0.0
            for ((at, file, now) in seen.frames) {
                val t = (now * 1000L).coerceIn(0, p.length - 1)
                val over = OverlayEdits.all(p, t).lastOrNull()
                val i = Edits.clipAt(p, t)
                val expected = (over?.fileAt(t - over.at) ?: (Edits.fileTime(p, i, t) + (p.clips[i].second?.offset ?: 0))) / 1000.0
                val by = abs(file - expected) / maxOf(1f, over?.speed ?: p.clips[i].speed)
                // al taglio il tempo scritto, che è in millesimi, può essere già di là
                if (by > FRAME && Edits.points(p).none { abs(it - t) <= 1000 }) wrong += "$what: a $at ms si vede $file invece di %.0f".format(expected)
                if (Edits.points(p).none { abs(it - t) <= 1000 }) worst = maxOf(worst, by)
            }
            // l'emulatore nell'anteprima ne disegna pochi: contano quelli che si vedono
            if (seen.frames.size < if (what == "esportato") 200 else 10) wrong += "$what: ${seen.frames.size} fotogrammi"
            // i fischi di A: a 0,5 e 1,5 s del file; quello della traccia 2 è dopo l'inizio, a 2,5, e non c'è
            val expected = listOf(1000.0 to .5f, 3000.0 to .5f, 4250.0 to 2f, 4750.0 to 2f, 5250.0 to 2f, 5750.0 to 2f, 6250.0 to 2f, 6750.0 to 2f)
            val apart = expected.map { (at, _) -> seen.beep(at) - own - at }
            expected.zip(apart).forEach { (e, x) -> if (x.isNaN() || abs(x) > maxOf(FRAME, 12.0 / e.second)) wrong += "$what: il fischio di ${e.first} ms è lontano $x" }
            if (seen.tone(440, 1300.0, 1700.0) < 2 * maxOf(seen.tone(220, 1300.0, 1700.0), seen.tone(880, 1300.0, 1700.0))) wrong += "$what: tono cambiato"
            val line = "tracce, $what: ${seen.frames.size} fotogrammi, immagine fuori posto al più %.1f ms, fischi %s ms".format(worst, apart.map { "%.0f".format(it) })
            Log.i(TAG, line)
            File(folder, "results.txt").appendText(line + "\n")
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** Sedici tagli fuori dai fotogrammi e dai blocchi dell'audio: i fischi non si allontanano strada facendo, esportando e nell'anteprima. */
    private fun drift(what: String, speeds: List<Float>) {
        val pieces = List(16) { i -> (333 + i % 3 * 1000).let { Piece(it, it + 700, speeds[i % speeds.size]) } }
        val wrong = ArrayList<String>()
        for ((where, seen, own) in listOf(Triple("esportato", exported("deriva", built(project(pieces), false)), delay), Triple("anteprima", previewed(built(project(pieces), true)), 0.0))) {
            val apart = pieces.indices.map { i -> (starts(pieces)[i] + 167 / pieces[i].speed).let { seen.beep(it) - own - it } }
            val line = "deriva, $what, $where: ${apart.map { if (it.isNaN()) "?" else "${it.roundToInt()}" }}"
            Log.i(TAG, line)
            File(folder, "results.txt").appendText(line + "\n")
            // gli ultimi quattro contro i primi quattro: due per velocità
            val drift = apart.takeLast(4).average() - apart.take(4).average()
            if (drift.isNaN() || abs(drift) > FRAME) wrong += "$line, spostati di $drift"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun montageDoesNotDriftAtNormalSpeed() = drift("normale", listOf(1f))

    @Test fun montageDoesNotDrift() = drift("alterna", listOf(2f, .5f))

    /**
     * Da guardare, in `files/studio-out`: una ripresa coi decimi di secondo scritti, rallentata con una scritta e un effetto, dissolvenza, normale, e accelerata con un
     * riquadro rallentato. Come la salva l'app, e gli stessi istanti nell'anteprima.
     */
    @Test fun montageToLookAt() {
        val out = File(context.filesDir, "studio-out").apply { mkdirs() }
        val sources = Sources(context)
        fun save(p: VideoProject, name: String): File {
            val work = File(out, name).apply { deleteRecursively(); mkdirs() }
            val made = MontageExport(context, sources, p, false, work).run(Progress { _, _, _ -> })
            return File(out, "$name.mp4").also { made.copyTo(it, true); work.deleteRecursively() }
        }
        val s = 1_000_000L
        val wall = File(out, "velocita.png").also { f ->
            f.outputStream().use { Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 160)) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val clock = save(VideoProject("base", "base", List(8) { Clip("$it", wall, 0, s / 2, still = true) }, titles = List(40) { Title("$it", "%d,%d".format(it / 10, it % 10), it * 100_000L, (it + 1) * 100_000L) }), "velocita-orologio")
        val p = VideoProject("p", "p", listOf(
            Clip("lento", clock, 0, 2 * s, speed = .5f, effects = listOf(Effect(EffectKind.SEPIA, s, 2 * s))),
            Clip("normale", clock, 0, 2 * s, transition = Transition(TransitionKind.DISSOLVE, s)),
            Clip("veloce", clock, 0, 4 * s, speed = 4f),
        ), titles = listOf(Title("t", "da 1 a 3", s, 3 * s, .5f, .85f)), overlays = listOf(Overlay("o", clock, 5 * s, 2 * s, 3 * s, look = PairLook(PairLayout.INSET), speed = .5f)))
        val made = save(p, "velocita")
        val length = MediaMetadataRetriever().use { r ->
            r.setDataSource(made.path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        }
        assertEquals(p.length / 1000.0, length.toDouble(), 60.0)
        val times = listOf(500L, 1500L, 2500L, 3200L, 3700L, 4300L, 4800L, 5500L, 6250L, 6750L)
        MediaMetadataRetriever().use { r ->
            r.setDataSource(made.path)
            for ((i, at) in times.withIndex()) File(out, "velocita-esportato-$i.png").outputStream().use { r.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        previewFrames(p, "velocita-anteprima", times)
    }

    /** Quanto è forte [hz] da [from] a [to], in millesimi. */
    private fun Seen.tone(hz: Int, from: Double, to: Double): Double {
        val a = (from * rate / 1000).toInt().coerceIn(0, sound.size)
        val n = (to * rate / 1000).toInt().coerceIn(a, sound.size) - a
        var re = 0.0
        var im = 0.0
        for (i in 0 until n) {
            re += sound[a + i] * cos(2 * PI * hz * i / rate)
            im += sound[a + i] * sin(2 * PI * hz * i / rate)
        }
        return if (n == 0) 0.0 else hypot(re, im) * 2 / n
    }

    /** Dove comincia il fischio più vicino a [near]. */
    private fun Seen.beep(near: Double): Double = onset(this, near)

    /** Scrive nel fotogramma, a quadretti, il tempo che riceve: la riga [row] ha un bit per colonna. */
    private class Stamp(private val row: Int) : BitmapOverlay() {
        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val b = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(b)
            val paint = Paint()
            val value = (presentationTimeUs / 1000.0).roundToInt()
            for (i in 0 until BITS) {
                paint.color = if (value shr i and 1 == 1) Color.WHITE else Color.BLACK
                canvas.drawRect((i * CELL).toFloat(), row * HEIGHT / 2f, ((i + 1) * CELL).toFloat(), (row + 1) * HEIGHT / 2f, paint)
            }
            return b
        }
    }

    private class Constant(private val speed: Float) : SpeedProvider {
        override fun getSpeed(timeUs: Long) = speed
        override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
    }

    /** Quello che va all'altoparlante, in un canale solo. */
    private class Samples : TeeAudioProcessor.AudioBufferSink {
        @Volatile var rate = 0
        private var channels = 1
        private var float = false
        private var data = FloatArray(1 shl 19)
        private var size = 0
        private var longest = FloatArray(0)

        @Synchronized override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            rate = sampleRateHz
            channels = channelCount
            float = encoding == C.ENCODING_PCM_FLOAT
            // il lettore svuota tutto anche dopo la fine: si tiene il giro più lungo
            longest = all()
            size = 0
        }

        @Synchronized override fun handleBuffer(buffer: ByteBuffer) {
            val b = buffer.order(ByteOrder.nativeOrder())
            while (b.remaining() >= channels * (if (float) 4 else 2)) {
                var sum = 0f
                repeat(channels) { sum += if (float) b.getFloat() else b.getShort() / 32768f }
                if (size == data.size) data = data.copyOf(size * 2)
                data[size++] = sum / channels
            }
        }

        @Synchronized fun all(): FloatArray = if (size > longest.size) data.copyOf(size) else longest
    }

    companion object {
        private const val TAG = "Speed"
        private const val WIDTH = 320
        private const val HEIGHT = 240
        private const val BITS = 16
        private const val CELL = WIDTH / BITS

        /** Quanto dura la ripresa di prova, in millesimi. */
        private const val LENGTH = 4000

        /** Un fotogramma della ripresa di prova, col margine di un arrotondamento. */
        private const val FRAME = 34.0
        private val BEEPS = listOf(500, 1500, 2500, 3500)
        private const val BEEP = 100
        private const val RATE = 48_000
        private val context = InstrumentationRegistry.getInstrumentation().targetContext
        private val folder = File(context.filesDir, "studio-speed")
        private val take = File(folder, "ripresa.mp4")
        private val silent = File(folder, "muta.mp4")
        private val photo = File(folder, "foto.png")

        /** Quanto arriva dopo un suono solo per essere stato compresso: si misura, e non c'entra con la velocità. */
        private var delay = 0.0

        @BeforeClass @JvmStatic fun makeTakes() {
            folder.deleteRecursively()
            folder.mkdirs()
            photo.outputStream().use { Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val pcm = ByteBuffer.allocate(LENGTH * RATE / 1000 * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until LENGTH * RATE / 1000) {
                val ms = i * 1000.0 / RATE
                val on = BEEPS.any { ms >= it && ms < it + BEEP }
                pcm.putShort(((.15 * sin(2 * PI * 440 * i / RATE) + if (on) .5 * sin(2 * PI * 3000 * i / RATE) else 0.0) * 32767).toInt().toShort())
            }
            val picture = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(photo)).setImageDurationMs(LENGTH.toLong()).build()).setDurationUs(LENGTH * 1000L).setFrameRate(30)
                .setEffects(Effects(emptyList(), listOf(OverlayEffect(ImmutableList.of<TextureOverlay>(Stamp(0)))))).build()
            export(Composition.Builder(EditedMediaItemSequence.Builder(picture).build()).build(), silent)
            join(silent, pcm.array(), take)
            // senza velocità, tutta intera: quello che manca qui non c'entra con lei
            val plain = File(folder, "intera.mp4")
            export(Composition.Builder(EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(take))).setDurationUs(LENGTH * 1000L).build()).build()).build(), plain)
            fun lateness(file: File) = decoded(file).let { (samples, rate) -> BEEPS.map { onset(Seen(emptyList(), samples, rate), it.toDouble()) - it }.average() }
            delay = lateness(plain)
            Log.i(TAG, "fischi in ritardo di ${lateness(take)} ms nella ripresa di prova, e di $delay ricodificandola")
        }

        @AfterClass @JvmStatic fun clean() {
            folder.listFiles().orEmpty().filter { it.extension != "txt" }.forEach { it.delete() }
        }

        private fun code(row: Int, pixel: (Int, Int) -> Int): Int = (0 until BITS).sumOf { i ->
            if (Color.green(pixel(i * CELL + CELL / 2, row * HEIGHT / 2 + HEIGHT / 4)) > 127) 1 shl i else 0
        }

        private fun onset(seen: Seen, near: Double): Double {
            val window = seen.rate / 200
            fun strength(ms: Double): Double {
                val a = (ms * seen.rate / 1000).toInt()
                if (a < 0 || a + window > seen.sound.size) return 0.0
                var re = 0.0
                var im = 0.0
                for (i in 0 until window) {
                    re += seen.sound[a + i] * cos(2 * PI * 3000 * i / seen.rate)
                    im += seen.sound[a + i] * sin(2 * PI * 3000 * i / seen.rate)
                }
                return hypot(re, im) * 2 / window
            }
            // la finestra di 5 ms è mezza dentro il fischio quando comincia a metà
            val all = (-120..120).map { near + it }
            return all.firstOrNull { strength(it) > .25 }?.plus(2.5) ?: Double.NaN
        }

        /** Il video di [picture] con l'audio [pcm] non compresso: l'AAC sposterebbe i fischi di qualche centesimo prima ancora di cominciare. */
        private fun join(picture: File, pcm: ByteArray, target: File) {
            val x = MediaExtractor()
            try {
                x.setDataSource(picture.path)
                x.selectTrack(0)
                Mp4Muxer.Builder(SeekableMuxerOutput.of(FileOutputStream(target))).build().use { muxer ->
                    val video = muxer.addTrack(MediaFormatUtil.createFormatFromMediaFormat(x.getTrackFormat(0)))
                    val audio = muxer.addTrack(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelCount(1).build())
                    val buffer = ByteBuffer.allocateDirect(1 shl 20)
                    while (x.sampleTime >= 0) {
                        val n = x.readSampleData(buffer, 0)
                        buffer.position(0).limit(n)
                        muxer.writeSampleData(video, buffer, BufferInfo(x.sampleTime, n, if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) C.BUFFER_FLAG_KEY_FRAME else 0))
                        buffer.clear()
                        x.advance()
                    }
                    // un centesimo per volta
                    val block = RATE / 100 * 2
                    for (at in pcm.indices step block) muxer.writeSampleData(audio, ByteBuffer.allocateDirect(block).put(pcm, at, block).apply { flip() }, BufferInfo(at / block * 10_000L, block, C.BUFFER_FLAG_KEY_FRAME))
                }
            } finally {
                x.release()
            }
        }

        private fun decoded(file: File): Pair<FloatArray, Int> {
            val out = Samples()
            SoundReader(context, file).use { r ->
                r.decode(0, 0, {}, { hz, n -> out.flush(hz, n, C.ENCODING_PCM_16BIT) }) { data, n ->
                    out.handleBuffer(ByteBuffer.allocate(n * 2).order(ByteOrder.nativeOrder()).apply { for (i in 0 until n) putShort(data[i]); flip() })
                }
            }
            return out.all() to out.rate
        }

        private fun export(c: Composition, target: File) {
            val done = CountDownLatch(1)
            val error = AtomicReference<ExportException?>()
            lateinit var transformer: Transformer
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                transformer = Transformer.Builder(context).setAudioMixerFactory(SoftMixer.Factory()).addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = done.countDown()
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        error.set(exportException)
                        done.countDown()
                    }
                }).build()
                transformer.start(c, target.path)
            }
            if (!done.await(100, TimeUnit.SECONDS)) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync { transformer.cancel() }
                throw AssertionError("${target.name}: l'esportazione non finisce")
            }
            error.get()?.let { throw AssertionError("${target.name}: ${it.errorCodeName}", it) }
        }
    }
}
