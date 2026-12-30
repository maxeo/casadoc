package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.convert.media.SoundReader
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.FramingTrack
import net.maxeo.casadoc.video.Freeze
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.VideoProject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Il fermo immagine e le dissolvenze agli estremi nel video esportato e nell'anteprima, con riprese fatte qui: rettangoli colorati e un tono
 * fisso. Le misure vanno nel registro (`Ends`); i video e i fotogrammi restano in `files/studio-ends` finché non parte un altro giro.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class EndsDeviceTest {
    private val sources = Sources(context)
    private val made = (context.applicationContext as CasadocApp).made

    private fun export(name: String, p: VideoProject, format: SaveFormat = SaveFormat.MP4): File {
        folder.listFiles().orEmpty().filter { it.name.startsWith(name) }.forEach { it.delete() }
        return MontageExport(context, sources, p.copy(name = name), false, folder, format).run(Progress { _, _, _ -> })
    }

    private fun frames(video: File, times: List<Long>): List<Bitmap> = MediaMetadataRetriever().use { r ->
        r.setDataSource(video.path)
        times.map { at ->
            val b = r.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST)!!.copy(Bitmap.Config.ARGB_8888, false)
            File(folder, "${video.nameWithoutExtension}-${at / 1000}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            b
        }
    }

    /** Il colore medio di un quadretto intorno a ([x], [y]), da 0 a 1. */
    private fun Bitmap.patch(x: Float, y: Float): IntArray {
        val cx = (x * width).toInt()
        val cy = (y * height).toInt()
        val sum = IntArray(3)
        var n = 0
        for (py in cy - 4..cy + 4) for (px in cx - 4..cx + 4) {
            val c = getPixel(px, py)
            sum[0] += Color.red(c)
            sum[1] += Color.green(c)
            sum[2] += Color.blue(c)
            n++
        }
        return IntArray(3) { sum[it] / n }
    }

    /** Quanto sono diversi due fotogrammi, sul canale peggiore di una griglia di punti. */
    private fun apart(a: Bitmap, b: Bitmap): Int = GRID.maxOf { (x, y) ->
        val p = a.patch(x, y)
        val q = b.patch(x, y)
        (0..2).maxOf { abs(p[it] - q[it]) }
    }

    /** Il punto è dentro un campo di un colore solo, non sul confine fra due. */
    private fun Bitmap.flat(x: Float, y: Float): Boolean {
        val cx = (x * width).toInt()
        val cy = (y * height).toInt()
        val pixels = (cy - 6..cy + 6).flatMap { py -> (cx - 6..cx + 6).map { getPixel(it, py) } }
        return listOf<(Int) -> Int>(Color::red, Color::green, Color::blue).all { channel -> pixels.maxOf(channel) - pixels.minOf(channel) <= FLAT }
    }

    /**
     * Quanto è diverso il tono fra due fotogrammi: come [apart], ma solo dove [a] ha un colore uniforme. Sui confini fra i campi la foto,
     * compressa una volta di più, sfuma il colore di un paio di punti, e lì si misurerebbe quello.
     */
    private fun toneApart(a: Bitmap, b: Bitmap): Int {
        val points = GRID.filter { (x, y) -> a.flat(x, y) }
        assertTrue("troppo pochi punti uniformi: ${points.size}", points.size >= 6)
        return points.maxOf { (x, y) ->
            val p = a.patch(x, y)
            val q = b.patch(x, y)
            (0..2).maxOf { abs(p[it] - q[it]) }
        }
    }

    private fun brightest(b: Bitmap): Int {
        val pixels = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return pixels.maxOf { maxOf(Color.red(it), Color.green(it), Color.blue(it)) }
    }

    private fun light(b: Bitmap) = GRID.sumOf { (x, y) -> b.patch(x, y).sum() } / (GRID.size * 3f)

    private fun log(line: String) {
        Log.i(TAG, line)
        File(folder, "results.txt").appendText(line + "\n")
    }

    /** Fa il fermo come l'editor: fotografa i file e mette la foto nel progetto. */
    private fun frozen(p: VideoProject, at: Long): VideoProject {
        val second = p.clips.getOrNull(net.maxeo.casadoc.video.Edits.clipAt(p, at))?.second
        val length = second?.let { sources.length(it.file) } ?: 0
        val point = Freeze.point(p, at, length)!!
        val picture = FreezeShot.take(context, sources, made, point.file, point.time)!!
        val other = point.other?.let { FreezeShot.take(context, sources, made, second!!.file, it)!! }
        var n = 0
        return Freeze.insert(p, at, picture, other, length, { "f${n++}" })!!
    }

    /** Prima, dentro e dopo il fermo: la ripresa è immobile, quindi i tre fotogrammi devono essere uguali. */
    private fun sameTone(name: String, p: VideoProject, at: Long) {
        val with = frozen(p, at)
        val (before, inside, after) = frames(export("fermo-$name", with), listOf(at - 200_000, at + Freeze.LENGTH / 2, at + Freeze.LENGTH + 200_000))
        val first = toneApart(before, inside)
        val last = toneApart(after, inside)
        val line = "fermo $name: prima-dentro $first, dentro-dopo $last, prima-dopo ${toneApart(before, after)}; coi confini ${apart(before, inside)} (su 255)"
        log(line)
        assertTrue(line, first <= TONE && last <= TONE)
    }

    private fun clip(effects: List<Effect> = emptyList(), speed: Float = 1f, pose: Pose = Pose(), framing: FramingTrack? = null, second: SecondView? = null) =
        Clip("a", take, 0, LENGTH, effects = effects, speed = speed, pose = pose, framing = framing, second = second)

    @Test fun freezeKeepsTheTone() = sameTone("liscio", VideoProject("p", "", listOf(clip())), SECOND)

    @Test fun freezeInAFastClip() = sameTone("2x", VideoProject("p", "", listOf(clip(speed = 2f))), SECOND)

    @Test fun freezeInASlowClip() = sameTone("05x", VideoProject("p", "", listOf(clip(speed = .5f))), 3 * SECOND)

    @Test fun freezeOnATurnedFilteredFramedClip() = sameTone("girato", VideoProject("p", "", listOf(clip(
        effects = listOf(Effect(EffectKind.SEPIA, 0, LENGTH), Effect(EffectKind.VIGNETTE, 0, LENGTH)), pose = Pose(90, true),
        framing = FramingTrack(Framing(.4f, .6f, 1.6f), emptyList()),
    ))), SECOND)

    @Test fun freezeOnTwoViews() = sameTone("due", VideoProject("p", "", listOf(clip(
        second = SecondView(other, 0, PairLook(PairLayout.HALVES)), effects = listOf(Effect(EffectKind.VIVID, 0, LENGTH)),
    ))), SECOND)

    /** Una ripresa HDR, coi campioni in `files/studio-samples`: il fermo ha il tono del fotogramma esportato senza fermo. */
    @Test fun freezeOnAnHdrTake() {
        val hdr = File(context.filesDir, "studio-samples/hdr.mp4")
        assumeTrue(hdr.exists())
        val p = VideoProject("p", "", listOf(Clip("a", hdr, 0, sources.length(hdr))))
        val at = sources.length(hdr) / 2
        val plain = frames(export("hdr-senza", p), listOf(at)).single()
        val inside = frames(export("hdr-fermo", frozen(p, at)), listOf(at + Freeze.LENGTH / 2)).single()
        // il campione ha grana dappertutto: si guarda la media in mezzo ai suoi tre campi, verde, giallo e celeste
        val fields = listOf(.25f to .3f, .42f to .3f, .92f to .2f).map { (x, y) -> plain.patch(x, y).toList() to inside.patch(x, y).toList() }
        val apart = fields.maxOf { (a, b) -> a.zip(b).maxOf { (p, q) -> abs(p - q) } }
        val line = "fermo hdr: senza fermo contro dentro $apart (su 255) $fields"
        log(line)
        assertTrue(line, fields.map { it.first }.distinct().size == 3 && apart <= TONE)
    }

    private val faded get() = VideoProject("p", "", listOf(clip()),
        titles = listOf(Title("t", "████████", 0, LENGTH, .5f, .2f)), overlays = listOf(Overlay("o", other, 0, 0, LENGTH, look = PairLook(PairLayout.INSET, .25f, .7f))),
        fadeIn = SECOND, fadeOut = SECOND)

    /** Con una scritta e una traccia sopra fin dall'inizio: il primo e l'ultimo fotogramma sono neri lo stesso. */
    @Test fun blackAtBothEnds() {
        val video = export("estremi", faded)
        val length = sources.length(video)
        val (first, half, full, last) = frames(video, listOf(0, SECOND / 2, 2 * SECOND, length - 1000))
        val line = "estremi: primo ${brightest(first)}, ultimo ${brightest(last)}, a mezzo secondo ${light(half)} contro ${light(full)} a due"
        log(line)
        assertTrue(line, brightest(first) <= BLACK && brightest(last) <= BLACK)
        assertTrue(line, light(half) / light(full) in .4f..0.62f)
        val sound = decoded(video)
        val levels = listOf(.02, .5, 2.0, 3.5, 3.98).map { sound.level(it) }
        log("estremi, audio a 0,02 0,5 2 3,5 3,98 s: ${levels.joinToString { "%.3f".format(it) }}")
        check(levels)
    }

    private fun check(levels: List<Float>) {
        val (start, rising, full, falling, end) = levels
        assertTrue("$levels", start < full * .1f && end < full * .12f)
        assertTrue("$levels", rising / full in .4f..0.6f && falling / full in .4f..0.6f)
    }

    /** L'anteprima dà gli stessi fotogrammi del video esportato. */
    @Test fun previewMatchesTheExport() {
        // lo zero per ultimo: un salto dove si è già non ridisegna niente
        val times = listOf(500L, 2000, 3500, 0)
        previewFrames(faded, "ends-anteprima", times)
        val exported = frames(export("confronto", faded), times.map { it * 1000 })
        val shown = times.indices.map { BitmapFactory.decodeFile(File(context.filesDir, "studio-out/ends-anteprima-$it.png").path) }
        val differences = times.indices.map { apart(shown[it], exported[it]) }
        log("anteprima contro esportazione a $times ms: $differences (su 255)")
        assertTrue("$differences", differences.all { it <= TONE + 8 })
    }

    /** Anche partendo da metà: la dissolvenza in fondo sta al suo posto. */
    @Test fun previewSoundFadesAtTheRightTime() {
        val p = VideoProject("p", "", listOf(clip()), fadeIn = SECOND, fadeOut = SECOND)
        val whole = previewed(p, 0)
        val levels = listOf(.02, .5, 2.0, 3.5, 3.98).map { whole.level(it) }
        log("anteprima, audio: ${levels.joinToString { "%.3f".format(it) }}")
        check(levels)
        val late = previewed(p, 2000)
        val after = listOf(.2, 1.5, 1.98).map { late.level(it) }
        log("anteprima da 2 s, audio a 2,2 3,5 3,98 s: ${after.joinToString { "%.3f".format(it) }}")
        assertTrue("$after", after[1] / after[0] in .4f..0.6f && after[2] < after[0] * .15f)
    }

    /** La musica sfuma per conto suo, e tagliata dalla fine del video sfuma lì. */
    @Test fun aSoundFadesAlone() {
        val p = VideoProject("p", "", listOf(clip().copy(sound = net.maxeo.casadoc.video.ClipSound(muted = true))),
            sounds = listOf(Sound("m", tone, SECOND, 0, 6 * SECOND, duck = false, fadeIn = SECOND, fadeOut = SECOND)))
        val sound = decoded(export("musica", p))
        val levels = listOf(.5, 1.5, 2.5, 3.5, 3.98).map { sound.level(it) }
        log("musica da 1 s, a 0,5 1,5 2,5 3,5 3,98 s: ${levels.joinToString { "%.3f".format(it) }}")
        val (silence, rising, full, falling, end) = levels
        assertTrue("$levels", silence < full * .05f && rising / full in .4f..0.6f && falling / full in .4f..0.6f && end < full * .12f)
    }

    /** Un audio più corto delle due dissolvenze messe insieme: sale e scende, senza mai superare il suo volume. */
    @Test fun aVeryShortSoundStillFades() {
        val p = VideoProject("p", "", listOf(clip().copy(sound = net.maxeo.casadoc.video.ClipSound(muted = true))),
            sounds = listOf(Sound("m", tone, SECOND, 0, 400_000, duck = false, fadeIn = 2 * SECOND, fadeOut = 2 * SECOND)))
        val sound = decoded(export("corto", p))
        val levels = listOf(1.02, 1.2, 1.38, 1.6).map { sound.level(it) }
        log("audio di 0,4 s: ${levels.joinToString { "%.3f".format(it) }}")
        assertTrue("$levels", levels[1] > levels[0] && levels[1] > levels[2] && levels[1] <= FULL * 1.1f && levels[3] < .01f)
    }

    /** Lo stesso esportando il solo audio. */
    @Test fun theSoundAloneFadesToo() {
        val sound = decoded(export("solo", VideoProject("p", "", listOf(clip()), fadeIn = SECOND, fadeOut = SECOND), SaveFormat.M4A))
        val levels = listOf(.02, .5, 2.0, 3.5, 3.98).map { sound.level(it) }
        log("solo audio: ${levels.joinToString { "%.3f".format(it) }}")
        check(levels)
    }

    /** L'immagine del documento non è nera perché il video comincia dal nero. */
    @Test fun theCoverIsNotBlack() {
        val cover = File(folder, "copertina.jpg")
        MontageCover.write(sources, faded, cover)
        val b = BitmapFactory.decodeFile(cover.path)
        assertTrue("${light(b)}", light(b) > 40)
    }

    /** L'audio in un canale solo, con quanti campioni al secondo. */
    private class Heard(val samples: FloatArray, val rate: Int) {
        /** La forza nei 40 ms intorno a [at] secondi. */
        fun level(at: Double): Float {
            val from = ((at - .02) * rate).toInt().coerceIn(0, samples.size)
            val to = ((at + .02) * rate).toInt().coerceIn(0, samples.size)
            if (to <= from) return 0f
            var sum = 0.0
            for (i in from until to) sum += samples[i] * samples[i]
            return sqrt(sum / (to - from)).toFloat()
        }
    }

    private class Samples : TeeAudioProcessor.AudioBufferSink {
        @Volatile var rate = 0
        private var channels = 1
        private var float = false
        private var data = FloatArray(1 shl 19)
        private var size = 0

        @Synchronized override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            rate = sampleRateHz
            channels = channelCount
            float = encoding == C.ENCODING_PCM_FLOAT
            // alla fine il lettore svuota di nuovo: quello che si è sentito resta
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

        @Synchronized fun all() = Heard(data.copyOf(size), rate)
    }

    private fun decoded(file: File): Heard {
        val out = Samples()
        SoundReader(context, file).use { r ->
            r.decode(0, 0, {}, { hz, n -> out.flush(hz, n, C.ENCODING_PCM_16BIT) }) { data, n ->
                out.handleBuffer(ByteBuffer.allocate(n * 2).order(ByteOrder.nativeOrder()).apply { for (i in 0 until n) putShort(data[i]); flip() })
            }
        }
        return out.all()
    }

    /** Quello che va all'altoparlante suonando l'anteprima di [p] da [from] millesimi. */
    private fun previewed(p: VideoProject, from: Long): Heard {
        val main = InstrumentationRegistry.getInstrumentation()
        val out = Samples()
        val ended = CountDownLatch(1)
        val ready = CountDownLatch(1)
        val problem = AtomicReference<PlaybackException?>()
        lateinit var player: CompositionPlayer
        main.runOnMainSync {
            val montage = Montage(p, 320, 240, { f, t, pose -> Sources.frame(f, t, 320, 240, pose) }, { emptyList() }, { emptyList() }, true, sources::length, sources::aspect,
                { sources.info(it)?.audio == true }, sources::frameAt, live = true)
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
            player.setComposition(montage.build(), from)
            player.prepare()
        }
        try {
            assertTrue("il lettore non è mai pronto", ready.await(60, TimeUnit.SECONDS))
            main.runOnMainSync { player.play() }
            assertTrue("il lettore non arriva in fondo", ended.await(100, TimeUnit.SECONDS))
            assertNull(problem.get())
        } finally {
            main.runOnMainSync { player.release() }
        }
        return out.all()
    }

    companion object {
        private const val TAG = "Ends"
        private const val SECOND = 1_000_000L
        private const val LENGTH = 4 * SECOND
        private const val RATE = 48_000
        private const val FULL = .212f

        /** Quanto possono differire i colori fra la ripresa e il fermo, su 255: la compressione e poco altro. */
        private const val TONE = 6
        private const val FLAT = 12
        private const val BLACK = 12
        private val GRID = (1..5).flatMap { x -> (1..5).map { y -> x / 6f to y / 6f } }
        private val context = InstrumentationRegistry.getInstrumentation().targetContext
        private val folder = File(context.filesDir, "studio-ends")
        private val take = File(folder, "ripresa.mp4")
        private val other = File(folder, "altra.mp4")
        private val tone = File(folder, "tono.wav")

        /** Campi di colori diversi, con un grigio e un color pelle: su questi si vede un tono che cambia. */
        private fun picture(file: File, colors: List<Int>) {
            val b = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            colors.forEachIndexed { i, color -> c.drawRect((i % 3) * 213.34f, (i / 3) * 240f, (i % 3 + 1) * 213.34f, (i / 3 + 1) * 240f, Paint().apply { this.color = color }) }
            file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        private fun wav(file: File, seconds: Int) {
            val data = seconds * RATE * 2
            val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
            b.put("data".toByteArray()).putInt(data)
            for (i in 0 until seconds * RATE) b.putShort((.3 * sin(2 * PI * 440 * i / RATE) * 32767).toInt().toShort())
            file.writeBytes(b.array())
        }

        /** Un video di [LENGTH] con [picture] ferma e il tono sotto. */
        private fun video(picture: File, target: File) {
            val image = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(picture)).setImageDurationMs(LENGTH / 1000).build()).setDurationUs(LENGTH).setFrameRate(30).build()
            val sound = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(tone))).setDurationUs(LENGTH).build()
            val composition = Composition.Builder(EditedMediaItemSequence.Builder(image).build(), EditedMediaItemSequence.Builder(sound).build()).build()
            val done = CountDownLatch(1)
            val error = AtomicReference<ExportException?>()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                Transformer.Builder(context).addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = done.countDown()
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        error.set(exportException)
                        done.countDown()
                    }
                }).build().start(composition, target.path)
            }
            assertTrue(done.await(100, TimeUnit.SECONDS))
            assertEquals(null, error.get()?.errorCodeName)
        }

        @BeforeClass @JvmStatic fun makeTakes() {
            folder.deleteRecursively()
            folder.mkdirs()
            File(context.filesDir, "studio-out").mkdirs()
            val first = File(folder, "colori.png")
            val second = File(folder, "altri.png")
            picture(first, listOf(0xFFC8372D.toInt(), 0xFF2E9E4F.toInt(), 0xFF2A5DB0.toInt(), 0xFF808080.toInt(), 0xFFD9A07B.toInt(), 0xFFE8D44D.toInt()))
            picture(second, listOf(0xFF7A3FA0.toInt(), 0xFF30B0B8.toInt(), 0xFFB0B0B0.toInt(), 0xFF5A3A28.toInt(), 0xFFF08030.toInt(), 0xFF404040.toInt()))
            wav(tone, 6)
            video(first, take)
            video(second, other)
        }

        @AfterClass @JvmStatic fun clean() {
            take.delete()
            other.delete()
        }
    }
}
