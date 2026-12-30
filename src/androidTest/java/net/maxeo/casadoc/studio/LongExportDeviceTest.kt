package net.maxeo.casadoc.studio

import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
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
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Quanto ci mettono esportazione e anteprima di 30 secondi 1080p con certi effetti: i tempi vanno nel log (`LongExport`), da confrontare sulla stessa
 * macchina. Il file è `long.mp4` in `files/studio-samples` (vedi [MontageDeviceTest]).
 */
@RunWith(AndroidJUnit4::class)
class LongExportDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L
    private val file = File(context.filesDir, "studio-samples/long.mp4")

    internal fun measure(name: String, vararg effects: Effect) {
        assumeTrue("manca long.mp4", file.canRead())
        val project = VideoProject(name, name, listOf(Clip("c", file, 0, 30 * s, effects = effects.toList())))
        File(out, "$name.mp4").delete()
        val started = System.currentTimeMillis()
        MontageExport(context, sources, project, false, out).run(Progress { _, _, _ -> })
        Log.i("LongExport", "$name: esportazione ${System.currentTimeMillis() - started} ms")
        preview(name, project)
    }

    /** Quanti fotogrammi al secondo arrivano sullo schermo guardando dieci secondi. */
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun preview(name: String, project: VideoProject) {
        val plan = ExportPlan.of(project, sources::info, false)!!
        val reader = ImageReader.newInstance(plan.width, plan.height, PixelFormat.RGBA_8888, 3)
        val count = AtomicInteger()
        val worker = HandlerThread("frames").apply { start() }
        reader.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.use { count.incrementAndGet() } }, Handler(worker.looper))
        val main = InstrumentationRegistry.getInstrumentation()
        lateinit var player: CompositionPlayer
        val ready = CompletableFuture<Unit>()
        main.runOnMainSync {
            val montage = Montage(project, plan.width, plan.height, { f, t, pose -> Sources.frame(f, t, plan.width, plan.height, pose) }, { emptyList() }, { emptyList() }, true, sources::length, sources::aspect, { sources.info(it)?.audio == true }, sources::frameAt, live = true)
            player = CompositionPlayer.Builder(context).build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) ready.complete(Unit) }
            })
            player.setVideoSurface(reader.surface, Size(plan.width, plan.height))
            player.setComposition(montage.build())
            player.prepare()
        }
        try {
            ready.get(90, TimeUnit.SECONDS)
            count.set(0)
            var from = 0L
            main.runOnMainSync { from = player.currentPosition; player.play() }
            val started = System.currentTimeMillis()
            Thread.sleep(10_000)
            var to = 0L
            main.runOnMainSync { player.pause(); to = player.currentPosition }
            val seconds = (System.currentTimeMillis() - started) / 1000.0
            Log.i("LongExport", "$name: anteprima %.1f fotogrammi al secondo, avanzata di %d ms in %.1f s".format(count.get() / seconds, to - from, seconds))
        } finally {
            main.runOnMainSync { player.release() }
            reader.close()
            worker.quitSafely()
        }
    }

    @Test fun plain() = measure("lungo-niente")

    /** Un colore e basta: si ricodifica, con lo shader semplice. È il «prima» degli altri. */
    @Test fun sepia() = measure("lungo-seppia", Effect(EffectKind.SEPIA, 0, 30 * s))

    @Test fun vignette() = measure("lungo-vignettatura", Effect(EffectKind.VIGNETTE, 0, 30 * s, .5f))
}
