package net.maxeo.casadoc.studio

import android.graphics.PixelFormat
import android.media.ImageReader
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.transformer.CompositionPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.audio.SpeechFile
import net.maxeo.casadoc.convert.media.SoundReader
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** I livelli di musica e voce registrata nel video esportato e nell'anteprima: la musica è un tono a 5 kHz, la voce uno a 500 Hz. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class VoiceMixDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val folder = File(context.filesDir, "studio-voice").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L
    private val rate = 48_000

    /** Un file di [seconds] secondi coi campioni che dà [at]. */
    private fun sound(name: String, seconds: Int, at: (Double) -> Double) = File(folder, name).also { file ->
        val pcm = ByteBuffer.allocate(seconds * rate * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until seconds * rate) pcm.putShort((at(i.toDouble() / rate) * 32767).toInt().toShort())
        SpeechFile(file, 128_000).use { it.add(pcm.array(), pcm.capacity(), rate); it.finish() }
    }

    private val music by lazy { sound("musica.m4a", 8) { .2 * sin(2 * PI * 5000 * it) } }
    // si parla da 1 a 3 s
    private val voice by lazy { sound("voce.m4a", 4) { if (it in 1.0..3.0) .2 * sin(2 * PI * 500 * it) else 0.0 } }

    private class Heard(val mono: FloatArray, val rate: Int) {
        /** Quanto è forte il tono [hz] da [from] a [to] secondi, in dB. */
        fun tone(hz: Int, from: Double, to: Double): Double {
            val a = (from * rate).toInt()
            val n = (to * rate).toInt() - a
            var re = 0.0
            var im = 0.0
            for (i in 0 until n) {
                re += mono[a + i] * cos(2 * PI * hz * i / rate)
                im += mono[a + i] * sin(2 * PI * hz * i / rate)
            }
            return 20 * log10(2 * sqrt(re * re + im * im) / n + 1e-6)
        }

        fun level(from: Double, to: Double): Double {
            val part = mono.copyOfRange((from * rate).toInt(), (to * rate).toInt())
            return 10 * log10(part.sumOf { (it * it).toDouble() } / part.size + 1e-12)
        }
    }

    private class Collector {
        private var data = FloatArray(1 shl 20)
        private var size = 0
        @Synchronized fun add(v: Float) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = v
        }
        private var longest = FloatArray(0)

        /** Il lettore svuota tutto anche dopo la fine: si tiene il giro più lungo. */
        @Synchronized fun restart() {
            longest = all()
            size = 0
        }
        @Synchronized fun all() = if (size > longest.size) data.copyOf(size) else longest
    }

    private fun project(vararg sounds: Sound): VideoProject {
        val photo = File(folder, "foto.png").also { MontageExport.writeBlank(it) }
        return VideoProject("mix", "mix", listOf(Clip("a", photo, 0, 8 * s, still = true)), sounds = sounds.toList())
    }

    private fun exported(p: VideoProject): Heard {
        File(folder, "mix.mp4").delete()
        val made = MontageExport(context, sources, p, false, folder).run(Progress { _, _, _ -> })
        val out = Collector()
        var rate = 0
        var channels = 1
        SoundReader(context, made).use { r ->
            r.decode(0, 0, {}, { hz, n -> rate = hz; channels = n }) { data, n ->
                for (f in 0 until n / channels) out.add((0 until channels).sumOf { data[f * channels + it].toInt() } / (32768f * channels))
            }
        }
        return Heard(out.all(), rate)
    }

    /** Quello che il lettore dell'anteprima manda all'altoparlante. */
    private fun previewed(p: VideoProject): Heard {
        val curves = DuckCurves.compute(context, p) { }
        val out = Collector()
        var rate = 0
        var channels = 1
        var encoding = C.ENCODING_PCM_16BIT
        val tee = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
            override fun flush(sampleRateHz: Int, channelCount: Int, format: Int) {
                rate = sampleRateHz
                channels = channelCount
                encoding = format
                out.restart()
            }

            override fun handleBuffer(buffer: ByteBuffer) {
                val b = buffer.order(ByteOrder.nativeOrder())
                val float = encoding == C.ENCODING_PCM_FLOAT
                while (b.remaining() >= channels * (if (float) 4 else 2)) {
                    var sum = 0f
                    repeat(channels) { sum += if (float) b.getFloat() else b.getShort() / 32768f }
                    out.add(sum / channels)
                }
            }
        })
        val reader = ImageReader.newInstance(320, 180, PixelFormat.RGBA_8888, 3)
        reader.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.close() }, android.os.Handler(android.os.Looper.getMainLooper()))
        val ended = CountDownLatch(1)
        val problem = AtomicReference<PlaybackException?>()
        lateinit var player: CompositionPlayer
        instrumentation.runOnMainSync {
            player = CompositionPlayer.Builder(context).setAudioMixerFactory(SoftMixer.Factory())
                .setAudioSink(DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(tee)).build()).build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.countDown() }
                override fun onPlayerError(error: PlaybackException) { problem.set(error); ended.countDown() }
            })
            player.setVideoSurface(reader.surface, Size(320, 180))
            player.setComposition(Montage(p, 320, 180, { _, _, _ -> null }, { listOf(ClipSoundProcessor(it.sound)) }, curves::processors, true, sources::length, sources::aspect, sources::audio, sources::frameAt, live = true).build())
            player.prepare()
            player.play()
        }
        try {
            assertTrue(ended.await(60, TimeUnit.SECONDS))
            assertNull(problem.get())
        } finally {
            instrumentation.runOnMainSync { player.release() }
            reader.close()
        }
        return Heard(out.all(), rate)
    }

    private val song get() = Sound("m", music, 0, 0, 8 * s)
    // nel montaggio si parla da 3 a 5 s
    private val said get() = Sound("v", voice, 2 * s, 0, 4 * s, duck = false, track = 2, recorded = true)

    private fun Heard.dip(what: String) = (tone(5000, 3.5, 4.5) - tone(5000, .5, 1.5)).also { Log.i("VoiceMix", "$what: musica sotto la voce $it dB, voce ${tone(500, 3.5, 4.5)} dB") }

    @Test fun laMusicaSiAbbassaSottoLaVoceRegistrata() {
        val p = project(song, said)
        val video = exported(p)
        val live = previewed(p)
        assertEquals(-14.0, video.dip("esportato"), 1.0)
        assertEquals(-14.0, live.dip("anteprima"), 1.0)
        // e dopo torna su
        assertEquals(video.tone(5000, .5, 1.5), video.tone(5000, 6.5, 7.5), .5)
        for (hz in listOf(500, 5000)) for (at in listOf(.5, 3.5, 6.5)) if (hz == 5000 || at == 3.5) assertEquals("$hz Hz a $at s", video.tone(hz, at, at + 1), live.tone(hz, at, at + 1), 1.0)
    }

    @Test fun senzaVoceRegistrataOMutaNonSiAbbassa() {
        assertEquals(0.0, exported(project(song, said.copy(recorded = false))).dip("audio qualunque"), .5)
        val muted = exported(project(song, said).copy(mutedSounds = setOf(2)))
        assertEquals(0.0, muted.dip("traccia muta"), .5)
    }

    @Test fun unaVoceNonSiAbbassaSottoUnAltra() {
        val high = sound("alta.m4a", 8) { .2 * sin(2 * PI * 5000 * it) }
        // duck acceso apposta: per una voce registrata non conta
        val p = project(Sound("w", high, 0, 0, 8 * s, duck = true, recorded = true), said)
        assertEquals(0.0, exported(p).dip("due voci"), .5)
    }

    @Test fun ilRumoreSiRiduceSenzaSpostareLaVoce() {
        val random = Random(1)
        val noisy = sound("rumore.m4a", 8) { .01 * random.nextGaussian() + if (it in 3.0..5.0 && (it * 5).toInt() % 2 == 0) .2 * sin(2 * PI * 500 * it) else 0.0 }
        fun made(clean: Boolean) = Sound("v", noisy, 0, 0, 8 * s, duck = false, recorded = true, clean = clean)
        val before = exported(project(made(false)))
        val after = exported(project(made(true)))
        val live = previewed(project(made(true)))
        Log.i("VoiceMix", "rumore: ${before.level(6.0, 7.5)} dB, pulito ${after.level(6.0, 7.5)}, anteprima ${live.level(6.0, 7.5)}; voce ${before.level(3.0, 5.0)}, ${after.level(3.0, 5.0)}")
        assertTrue(after.level(6.0, 7.5) < before.level(6.0, 7.5) - 6)
        assertEquals(after.level(6.0, 7.5), live.level(6.0, 7.5), 2.0)
        assertEquals(before.level(3.0, 5.0), after.level(3.0, 5.0), 1.5)
        // i colpi di voce restano al loro posto: il primo va da 3,2 a 3,4 s, e prima c'è una pausa
        for (h in listOf(after, live)) assertTrue("${h.level(3.03, 3.17)} e ${h.level(3.23, 3.37)}", h.level(3.03, 3.17) < h.level(3.23, 3.37) - 15)
    }
}
