package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Salva in PNG gli istanti [times], in millesimi, come li disegna il lettore dell'anteprima; con [later] i fermi dei bordi si leggono a mano a mano, come nell'app. [every] riceve ogni fotogramma arrivato, e alla fine il montaggio va da capo a fondo. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun previewFrames(project: VideoProject, name: String, times: List<Long>, hardware: Int = Int.MAX_VALUE, later: Boolean = false, every: ((Bitmap) -> Unit)? = null): ExportPlan {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val sources = Sources(context)
    val out = File(context.filesDir, "studio-out")
    val plan = ExportPlan.of(project, sources::info, false)!!
    val reader = ImageReader.newInstance(plan.width, plan.height, PixelFormat.RGBA_8888, 3)
    val drawn = LinkedBlockingQueue<Bitmap>()
    val worker = HandlerThread("frames").apply { start() }
    reader.setOnImageAvailableListener({ r ->
        r.acquireLatestImage()?.use { image ->
            val plane = image.planes[0]
            val wide = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
            wide.copyPixelsFromBuffer(plane.buffer)
            drawn += Bitmap.createBitmap(wide, 0, 0, image.width, image.height).also { every?.invoke(it) }
        }
    }, Handler(worker.looper))
    val main = InstrumentationRegistry.getInstrumentation()
    lateinit var player: CompositionPlayer
    val playing = AtomicBoolean()
    lateinit var montage: Montage
    val ready = CompletableFuture<Unit>()
    main.runOnMainSync {
        montage = Montage(project, plan.width, plan.height, { f, t, pose -> Sources.frame(f, t, plan.width, plan.height, pose) }, { emptyList() }, { emptyList() }, true, sources::length, sources::aspect, { sources.info(it)?.audio == true }, sources::frameAt, live = true, edgesLater = later, hardware = hardware,
            watching = if (every == null) null else LayersEffect.Watching(Pace(), playing::get, {}))
        player = CompositionPlayer.Builder(context).build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = playing.set(isPlaying)
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) ready.complete(Unit) }
            override fun onPlayerError(error: PlaybackException) { ready.completeExceptionally(error) }
        })
        player.setVideoSurface(reader.surface, Size(plan.width, plan.height))
        player.setComposition(montage.build())
        player.prepare()
    }
    try {
        // un salto chiesto prima che sia pronto non disegna niente
        ready.get(90, TimeUnit.SECONDS)
        times.forEachIndexed { i, at ->
            while (montage.tend(at * 1000) != Montage.Tended.NOTHING) Unit
            // cercando il primo istante, dove si è già, non si ridisegna: può essere già arrivato
            if (i > 0) drawn.clear()
            main.runOnMainSync { player.seekTo(at) }
            var last = drawn.poll(20, TimeUnit.SECONDS) ?: error("niente a $at")
            while (true) last = drawn.poll(2500, TimeUnit.MILLISECONDS) ?: break
            File(out, "$name-$i.png").outputStream().use { last.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        if (every != null) {
            main.runOnMainSync { player.seekTo(0); player.play() }
            // finché non arriva in fondo, anche su un emulatore lento
            for (i in 0 until 100) {
                Thread.sleep(200)
                var over = false
                main.runOnMainSync { over = player.playbackState == Player.STATE_ENDED || player.currentPosition >= project.length / 1000 - 60 }
                if (over) break
            }
        }
    } finally {
        main.runOnMainSync { player.release() }
        reader.close()
        worker.quitSafely()
    }
    return plan
}
