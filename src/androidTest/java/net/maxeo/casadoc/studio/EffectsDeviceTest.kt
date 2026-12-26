package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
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
import net.maxeo.casadoc.video.ColorKey
import net.maxeo.casadoc.video.ColorTuning
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.at
import net.maxeo.casadoc.video.flattened
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Gli effetti esportati davvero, coi file messi in `files/studio-samples` dell'app (vedi [MontageDeviceTest]): `room.mp4`, una ripresa qualunque,
 * e `green.mp4`, qualcosa davanti a uno sfondo verde. I video fatti restano in `files/studio-out`, da guardare sul PC.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class EffectsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val samples = File(context.filesDir, "studio-samples")
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L

    private fun f(name: String) = File(samples, name).also { assumeTrue("manca $name", it.canRead()) }

    private fun export(name: String, clips: List<Clip>) {
        File(out, "$name.mp4").delete()
        MontageExport(context, sources, VideoProject(name, name, clips), false, out).run(Progress { _, _, _ -> })
    }

    /** Quello che si poteva fare prima degli effetti con l'intensità: due esportazioni, per sapere se il codificatore è sempre uguale a sé stesso. */
    @Test fun comePrima() {
        val old = listOf(EffectKind.GRAY, EffectKind.SEPIA, EffectKind.BRIGHTER, EffectKind.VIVID, EffectKind.FILM, EffectKind.BLUR)
        val clips = old.mapIndexed { i, kind ->
            Clip("c$i", f("room.mp4"), 0, s, effects = listOf(Effect(kind, 0, s)), transition = if (i == 0) null else Transition(TransitionKind.entries[i % 6], s / 2),
                second = if (i % 2 == 0) null else SecondView(f("green.mp4"), 0, PairLayout.INSET, .7f, .3f, i == 3))
        }
        for (i in 1..2) export("prima$i", clips)
    }

    /** Un secondo per ogni effetto, a metà e pieno; [EffectKind.KEY] va da solo, sotto. */
    @Test fun ognunoEsportato() {
        for (kind in EffectKind.entries - EffectKind.KEY) {
            val tuning = if (kind == EffectKind.COLOR) ColorTuning(.2f, .3f, .4f, .8f) else ColorTuning()
            export("fx-${kind.name.lowercase()}", listOf(.5f, 1f).mapIndexed { i, amount ->
                Clip("c$i", f("room.mp4"), 0, s / 2, effects = listOf(Effect(kind, 0, s, amount, tuning)))
            })
        }
    }

    /** Il verde tolto dalla ripresa nel riquadro, che sia la seconda o la prima; senza riquadro non cambia niente. */
    @Test fun ilColoreTolto() {
        fun clip(id: String, first: String, second: String, look: PairLook) = Clip(id, f(first), 0, s / 2, second = SecondView(f(second), 0, look),
            effects = listOf(Effect(EffectKind.KEY, 0, s, key = ColorKey(0x16A034)), Effect(EffectKind.VIGNETTE, 0, s, .3f)))
        val look = PairLook(PairLayout.INSET, .6f, .55f, size = .8f, border = PairBorder.NONE)
        export("chiave", listOf(clip("a", "room.mp4", "green.mp4", look), clip("b", "green.mp4", "room.mp4", look.copy(swapped = true)),
            clip("c", "room.mp4", "green.mp4", look.copy(shape = PairShape.CIRCLE, border = PairBorder.WHITE)).copy(transition = Transition(TransitionKind.DISSOLVE, s / 5)),
            clip("d", "room.mp4", "green.mp4", look.copy(layout = PairLayout.HALVES))))
    }

    /** Dissolvenze e tendine verso un pezzo con effetti che non sono solo colori: il fermo li deve avere già. */
    @Test fun nelleTransizioni() {
        val all = listOf(EffectKind.MOSAIC, EffectKind.VIGNETTE, EffectKind.SEPIA)
        export("bordi", listOf(TransitionKind.DISSOLVE, TransitionKind.WIPE, TransitionKind.STREAK, TransitionKind.BLUR).mapIndexed { i, kind ->
            Clip("c$i", f("room.mp4"), 0, s, effects = if (i % 2 == 0) all.map { Effect(it, 0, s, .8f) } else emptyList(), transition = Transition(kind, s / 2).takeIf { i > 0 })
        } + Clip("p", f("room.mp4"), 0, s, effects = all.map { Effect(it, 0, s, .8f) }, transition = Transition(TransitionKind.WIPE, s / 2)))
    }

    /**
     * Gli stessi istanti dal lettore dell'anteprima e dal video esportato: il fotogramma dev'essere lo stesso, grana compresa. Il lettore disegna alla
     * misura dell'esportazione, se no si confronterebbero due immagini rimpicciolite in modo diverso.
     */
    @Test fun anteprimaEdEsportazione() {
        val kinds = listOf(EffectKind.GRAIN, EffectKind.MOSAIC, EffectKind.GLOW, EffectKind.SHARPEN, EffectKind.SPLIT, EffectKind.VIGNETTE, EffectKind.COLOR)
        val clips = kinds.mapIndexed { i, kind -> Clip("c$i", f("room.mp4"), 0, s / 2, effects = listOf(Effect(kind, 0, s, .7f, if (kind == EffectKind.COLOR) ColorTuning(.2f, .3f, .4f, .8f) else ColorTuning()))) } +
            Clip("k", f("room.mp4"), 0, s / 2, second = SecondView(f("green.mp4"), 0, PairLook(size = .8f, x = .5f, y = .5f)), effects = listOf(Effect(EffectKind.KEY, 0, s, key = ColorKey(0x16A034)), Effect(EffectKind.GRAIN, 0, s)))
        val project = VideoProject("confronto", "confronto", clips)
        export("confronto", clips)
        frames(project, "anteprima", clips.indices.map { it * 500L + 200 })
    }

    /**
     * I pezzi della striscia B coi loro effetti, la sfumatura, l'opacità e un colore tolto: l'anteprima, l'esportazione e il fermo che serve alla
     * copertina devono dare la stessa immagine. A ha i suoi effetti, e una dissolvenza a metà.
     */
    @Test fun suiPezziDiB() {
        val look = PairLook(size = .8f, x = .5f, y = .5f, border = PairBorder.NONE)
        val key = Effect(EffectKind.KEY, 0, s, key = ColorKey(0x16A034))
        fun on(vararg all: EffectKind) = all.map { Effect(it, 0, s, .8f) }
        val parts = listOf(
            look.copy(feather = 1f, opacity = .5f) to on(EffectKind.SEPIA, EffectKind.MOSAIC),
            look to listOf(key),
            look.copy(layout = PairLayout.SECOND) to listOf(key),
            look.copy(feather = .6f, opacity = .6f) to on(EffectKind.GLOW) + key,
            look.copy(shape = PairShape.CIRCLE, border = PairBorder.WHITE) to listOf(key),
            look.copy(shape = PairShape.CIRCLE, border = PairBorder.WHITE, opacity = .7f) to listOf(key),
            look.copy(layout = PairLayout.HALVES, feather = .5f) to on(EffectKind.GRAY, EffectKind.VIGNETTE) + key,
        )
        val overlays = parts.mapIndexed { i, (l, effects) -> Overlay("o$i", f("green.mp4"), i * s / 2, 0, s / 2, look = l, effects = effects) }
        val a = Clip("a", f("room.mp4"), 0, 2 * s, effects = listOf(Effect(EffectKind.VIGNETTE, 0, 2 * s)))
        val project = VideoProject("striscia-b", "striscia-b", listOf(a, a.copy(id = "b", effects = emptyList(), transition = Transition(TransitionKind.DISSOLVE, s / 5))), overlays = overlays)
        File(out, "striscia-b.mp4").delete()
        MontageExport(context, sources, project, false, out).run(Progress { _, _, _ -> })
        val plan = frames(project, "b-anteprima", List(8) { it * 500L + 250 })
        val still = PairStill(plan.width, plan.height, { file, t -> Sources.frame(file, t, plan.width, plan.height) }, sources::aspect, sources::length)
        for (part in project.flattened()) {
            val i = overlays.indexOf(part.over ?: continue)
            val at = part.clip.start + 250_000
            val picture = still.of(part.clip, at, part.clip.effects.at(at))!!
            File(out, "b-fermo-$i.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Salva in PNG gli istanti [times], in millesimi, come li disegna il lettore dell'anteprima. */
    private fun frames(project: VideoProject, name: String, times: List<Long>): ExportPlan {
        val plan = ExportPlan.of(project, sources::info, false)!!
        val reader = ImageReader.newInstance(plan.width, plan.height, PixelFormat.RGBA_8888, 3)
        val drawn = LinkedBlockingQueue<Bitmap>()
        val worker = HandlerThread("frames").apply { start() }
        reader.setOnImageAvailableListener({ r ->
            r.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val wide = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
                wide.copyPixelsFromBuffer(plane.buffer)
                drawn += Bitmap.createBitmap(wide, 0, 0, image.width, image.height)
            }
        }, Handler(worker.looper))
        val main = InstrumentationRegistry.getInstrumentation()
        lateinit var player: CompositionPlayer
        val ready = CompletableFuture<Unit>()
        main.runOnMainSync {
            val montage = Montage(project, plan.width, plan.height, { f, t -> Sources.frame(f, t, plan.width, plan.height) }, { emptyList() }, { emptyList() }, true, sources::length, sources::aspect, { sources.info(it)?.audio == true }, live = true)
            player = CompositionPlayer.Builder(context).build()
            player.addListener(object : Player.Listener {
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
                drawn.clear()
                main.runOnMainSync { player.seekTo(at) }
                var last = drawn.poll(20, TimeUnit.SECONDS) ?: error("niente a $at")
                while (true) last = drawn.poll(700, TimeUnit.MILLISECONDS) ?: break
                File(out, "$name-$i.png").outputStream().use { last.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        } finally {
            main.runOnMainSync { player.release() }
            reader.close()
            worker.quitSafely()
        }
        return plan
    }
}
