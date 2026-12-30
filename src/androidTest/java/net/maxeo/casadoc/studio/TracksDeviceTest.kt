package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * Tante tracce insieme, coi campioni `V1.mp4`…`V5.mp4` (Full HD, 12 secondi) e `S1.m4a`…`S3.m4a` messi dove dice [MontageDeviceTest]. I video e i
 * fotogrammi restano in `files/studio-out`, da confrontare sul PC.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class TracksDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val samples = File(context.filesDir, "studio-samples")
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private fun f(name: String) = File(samples, name).also { assumeTrue("manca $name", it.canRead()) }

    /** Ogni traccia col suo modo di stare sopra: riquadro con effetti, metà di quello che c'è sotto, cerchio sfumato, riquadro trasparente. */
    private fun project(name: String, tracks: Int, length: Long, sounds: Int = 0): VideoProject {
        val look = PairLook(size = .42f, border = PairBorder.WHITE)
        val looks = listOf(look.copy(x = .25f, y = .3f), look.copy(layout = PairLayout.HALVES, split = .6f, tilt = 20f), look.copy(shape = PairShape.CIRCLE, x = .7f, y = .7f, feather = .5f, border = PairBorder.NONE),
            look.copy(shape = PairShape.SQUARE, x = .45f, y = .6f, opacity = .6f))
        val effects = listOf(EffectKind.SEPIA, EffectKind.VIGNETTE, EffectKind.MOSAIC, EffectKind.GRAY)
        return VideoProject(name, name, listOf(Clip("a", f("V1.mp4"), 0, length)),
            sounds = List(sounds) { Sound("s$it", f("S${it + 1}.m4a"), 0, 0, length, duck = false, track = it + 1) },
            overlays = List(tracks - 1) { i -> Overlay("o$i", f("V${i + 2}.mp4"), i * s / 4, s / 2, s / 2 + length - i * s / 4, look = looks[i], effects = listOf(Effect(effects[i], 0, 12 * s, .8f)), track = i + 1) })
    }

    private fun export(p: VideoProject): Long {
        File(out, "${p.name}.mp4").delete()
        val from = SystemClock.elapsedRealtime()
        val made = MontageExport(context, sources, p, false, out).run(Progress { _, _, _ -> })
        assertTrue(abs(sources.length(made) - p.length) < 300_000)
        return SystemClock.elapsedRealtime() - from
    }

    /** Anteprima, esportazione e fermo della copertina devono dare la stessa immagine; anche coi soli decodificatori software. */
    private fun same(tracks: Int) {
        val p = project("strati$tracks", tracks, 2 * s)
        export(p)
        val times = listOf(100L, 400, 650, 900, 1500)
        val plan = previewFrames(p, "strati$tracks-anteprima", times)
        previewFrames(p, "strati$tracks-software", times, hardware = 0)
        val still = PairStill(plan.width, plan.height, { file, t, pose -> Sources.frame(file, t, plan.width, plan.height, pose) }, sources::aspect, sources::length)
        times.forEachIndexed { i, ms ->
            val at = ms * 1000
            var done = still.of(p.clips[0], at)
            for ((k, o) in p.overlays.withIndex()) if (at in o.at until o.until) done = still.above(done, o, o.start + at - o.at, if (k == 0) sources.aspect(p.clips[0].file) else null)
            File(out, "strati$tracks-fermo-$i.png").outputStream().use { done!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun treTracce() = same(3)

    @Test fun cinqueTracce() = same(5)

    @Test fun copertina() = MontageCover.write(sources, project("copertina", 5, 2 * s), File(out, "copertina.jpg"))

    /** Tre audio forti insieme: sul PC si controlla che ci siano tutti e che non siano tagliati. */
    @Test fun treAudio() {
        export(project("audio3", 1, 4 * s, 3))
    }

    /** Cinque video e tre audio, e gli stessi con la sola B: quanto ci mette a esportare. */
    @Test fun esportaCinque() = exported(5)

    @Test fun esportaDue() = exported(2)

    private fun exported(tracks: Int) {
        val p = project("tecnica$tracks", tracks, 2 * s, 3)
        Log.i("StudioTest", "$tracks tracce: esportati 2 s in ${export(p)} ms")
    }

    /** Quanti fotogrammi al secondo dà l'anteprima, grande come nell'app: deve arrivare in fondo. */
    @Test fun guardaCinque() = watched(5)

    @Test fun guardaDue() = watched(2)

    private fun watched(tracks: Int) {
        val p = project("tecnica", tracks, 4 * s, 3)
        val pace = Pace()
        val slowed = AtomicInteger()
        val size = Size(1280, 720)
        val drawn = AtomicInteger()
        val worker = HandlerThread("frames").apply { start() }
        val reader = ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, 3)
        reader.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.use { drawn.incrementAndGet() } }, Handler(worker.looper))
        val problem = AtomicReference<PlaybackException?>()
        val ended = CountDownLatch(1)
        val main = InstrumentationRegistry.getInstrumentation()
        lateinit var player: CompositionPlayer
        main.runOnMainSync {
            player = CompositionPlayer.Builder(context).setAudioMixerFactory(SoftMixer.Factory()).build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.countDown() }
                override fun onPlayerError(error: PlaybackException) { problem.set(error); ended.countDown() }
            })
            player.setVideoSurface(reader.surface, size)
            player.setComposition(Montage(p, size.width, size.height, { f, t, pose -> Sources.frame(f, t, size.width, size.height, pose) }, { emptyList() }, { emptyList() }, true, sources::length, sources::aspect, sources::audio, sources::frameAt, live = true,
                watching = LayersEffect.Watching(pace, { true }, { if (it) slowed.incrementAndGet() })).build())
            player.prepare()
            player.play()
        }
        try {
            val from = SystemClock.elapsedRealtime()
            val done = ended.await(90, TimeUnit.SECONDS)
            Log.i("StudioTest", "$tracks tracce, in fondo $done, anteprima ${size.width}x${size.height}: ${drawn.get()} fotogrammi in ${SystemClock.elapsedRealtime() - from} ms, insieme ${pace.budget}, con qualcuno fermo $slowed")
            assertNull(problem.get())
            assertTrue(done)
        } finally {
            main.runOnMainSync { player.release() }
            reader.close()
            worker.quitSafely()
        }
    }
}
