@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.PixelFormat
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.PassthroughShaderProgram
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
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Prova di come si comporta Media3: i tempi che arrivano agli effetti, nell'esportazione e nell'anteprima. */
@RunWith(AndroidJUnit4::class)
class MontageProbeTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val samples = File(context.filesDir, "studio-samples")
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }

    private class Probe(val name: String) : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = object : PassthroughShaderProgram() {
            var first = -1L
            var count = 0
            override fun queueInputFrame(glObjectsProvider: androidx.media3.common.GlObjectsProvider, inputTexture: androidx.media3.common.GlTextureInfo, presentationTimeUs: Long) {
                if (first < 0 || count % 15 == 0) Log.i("StudioProbe", "$name t=$presentationTimeUs")
                if (first < 0) first = presentationTimeUs
                count++
                super.queueInputFrame(glObjectsProvider, inputTexture, presentationTimeUs)
            }
        }
    }

    private fun clip(name: String, from: Long, to: Long, probe: String) = EditedMediaItem.Builder(
        MediaItem.Builder().setUri(Uri.fromFile(File(samples, name))).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(from).setEndPositionUs(to).build()).build(),
    ).setDurationUs(Sources(context).length(File(samples, name))).setEffects(Effects(emptyList(), listOf(androidx.media3.effect.Presentation.createForWidthAndHeight(640, 360, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT), Probe(probe)))).build()

    private fun composition() = Composition.Builder(
        EditedMediaItemSequence.Builder(clip("land.mp4", 1_000_000, 3_000_000, "A"), clip("portrait.mp4", 2_000_000, 4_000_000, "B")).experimentalSetForceAudioTrack(true).build(),
    ).build()

    @Test fun timesInExport() {
        assumeTrue(File(samples, "land.mp4").isFile)
        val thread = HandlerThread("t").apply { start() }
        val done = CountDownLatch(1)
        var error: Exception? = null
        Handler(thread.looper).post {
            Transformer.Builder(context).setLooper(thread.looper).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) = done.countDown()
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    error = exportException
                    done.countDown()
                }
            }).build().start(composition(), File(out, "probe.mp4").path)
        }
        done.await(5, TimeUnit.MINUTES)
        thread.quitSafely()
        Log.i("StudioProbe", "export done error=$error")
        error?.let { throw it }
    }

    @Test fun timesInPreview() {
        assumeTrue(File(samples, "land.mp4").isFile)
        val reader = ImageReader.newInstance(640, 360, PixelFormat.RGBA_8888, 4)
        val readerThread = HandlerThread("r").apply { start() }
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(readerThread.looper))
        val main = Handler(Looper.getMainLooper())
        val ready = CountDownLatch(1)
        lateinit var player: CompositionPlayer
        var error: PlaybackException? = null
        main.post {
            player = CompositionPlayer.Builder(context).build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    Log.i("StudioProbe", "state=$state")
                    if (state == Player.STATE_READY) ready.countDown()
                }
                override fun onPlayerError(e: PlaybackException) {
                    error = e
                    Log.e("StudioProbe", "error", e)
                    ready.countDown()
                }
            })
            player.setVideoSurface(reader.surface, Size(640, 360))
            player.setComposition(composition())
            player.prepare()
        }
        ready.await(30, TimeUnit.SECONDS)
        main.post { player.play() }
        Thread.sleep(1500)
        for (at in listOf(2_500L, 500L, 3_200L, 1_000L, 2_000L)) {
            main.post {
                Log.i("StudioProbe", "seek $at")
                player.seekTo(at)
            }
            Thread.sleep(700)
        }
        Thread.sleep(1500)
        main.post { player.release() }
        Thread.sleep(500)
        readerThread.quitSafely()
        Log.i("StudioProbe", "preview error=$error")
        error?.let { throw it }
    }
}
