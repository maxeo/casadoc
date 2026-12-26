@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.OverlaySettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.google.common.collect.ImmutableList
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.SecondSpan
import net.maxeo.casadoc.video.lookAt
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import kotlin.math.roundToInt

/**
 * Dal progetto alla [Composition] di Media3: la stessa per l'anteprima e per l'esportazione, così si vede quello che si avrà.
 * [width]×[height] è la misura del risultato; [stills] dà il fotogramma fermo di un bordo, per dissolvenza e tendina.
 */
class Montage(
    whole: VideoProject,
    private val width: Int,
    private val height: Int,
    private val stills: (File, Long) -> Bitmap?,
    private val clipAudio: (Clip) -> List<AudioProcessor>,
    private val musicAudio: (Sound) -> List<AudioProcessor>,
    private val hdrToSdr: Boolean,
    /** Quanto dura tutto un file: l'anteprima lo vuole sapere prima. */
    private val lengthOf: (File) -> Long,
    /** La forma di un file come si vede, larghezza su altezza; null se non si sa. */
    private val aspectOf: (File) -> Float?,
    /** Come si passa da HDR a SDR, se serve: con OpenGL, oppure col decodificatore dove lo shader non c'è. */
    private val toneMap: Int = Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL,
    /** Per l'anteprima, che non può farsi aspettare; esportando invece non si salta niente. */
    private val live: Boolean = false,
    /** La disposizione che si sta provando su un pezzo, dal suo id: finché c'è si vede al posto della sua. */
    private val trial: (String) -> PairLook? = { null },
) {
    // un progetto salvato da una versione precedente può avere la musica più lunga del video
    private val project = Edits.fit(whole)
    private val starts = project.starts
    private val pairStill = PairStill(width, height, stills, aspectOf, lengthOf)

    /** Le seconde riprese, per id del pezzo: cambiando solo disposizioni e movimenti la composizione resta questa (vedi [relook]). */
    @Volatile private var seconds = project.clips.mapNotNull { c -> c.second?.let { c.id to it } }.toMap()

    /** I fermi dei bordi, per l'anteprima: si rifanno se cambia la disposizione del loro pezzo. */
    private inner class Edge(val clip: Clip, val at: Long) {
        @Volatile var image = draw()
            private set

        private fun draw() = pairStill.of(clip.copy(second = seconds[clip.id]), at)

        fun renew() {
            image = draw()
        }
    }

    private val edges = ArrayList<Edge>()
    @Volatile private var edition = 0

    /** Prende da [next], uguale a questo in tutto il resto, le disposizioni e i movimenti. I fermi restano quelli di prima fino a [renewEdges]. */
    fun relook(next: VideoProject) {
        val changed = next.clips.associate { it.id to it.second }
        seconds = seconds.mapValues { (id, second) -> changed[id]?.copy(file = second.file) ?: second }
    }

    /** Rifà i fermi dei pezzi con due camere; false se non ce ne sono. Legge dai file: non sul thread principale. */
    fun renewEdges(): Boolean {
        val stale = edges.filter { it.clip.second != null }
        for (e in stale) e.renew()
        edition++
        return stale.isNotEmpty()
    }

    fun build(): Composition {
        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences += EditedMediaItemSequence.Builder(project.clips.mapIndexed(::main)).experimentalSetForceAudioTrack(true).build()
        for (s in project.sounds) {
            val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            if (s.at > 0) b.addGap(s.at)
            val item = MediaItem.Builder().setUri(Uri.fromFile(s.file))
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(s.start).setEndPositionUs(s.end).build()).build()
            b.addItem(EditedMediaItem.Builder(item).setDurationUs(lengthOf(s.file).coerceAtLeast(s.end)).setRemoveVideo(true).setEffects(Effects(musicAudio(s), emptyList())).build())
            sequences += b.build()
        }
        return Composition.Builder(sequences).apply {
            if (hdrToSdr) setHdrMode(toneMap)
        }.build()
    }

    private fun item(c: Clip, file: File, start: Long, end: Long): EditedMediaItem.Builder {
        val m = MediaItem.Builder().setUri(Uri.fromFile(file))
        return if (c.still) {
            m.setImageDurationMs((end - start) / 1000)
            EditedMediaItem.Builder(m.build()).setDurationUs(end - start).setFrameRate(30)
        } else {
            m.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(start).setEndPositionUs(end).build())
            EditedMediaItem.Builder(m.build()).setDurationUs(lengthOf(file).coerceAtLeast(end))
        }
    }

    private fun main(i: Int, c: Clip): EditedMediaItem {
        val looks = ClipLooks(project, i)
        val video = ArrayList<Effect>()
        video += fit()
        val elapsed = local(i)
        val track = c.framing
        val place = pairLook(i, c)?.let { PlaceEffect(aspectOf(c.file), 0, it) } ?: track?.let { PlaceEffect(aspectOf(c.file), framingAt = { t -> it.at(c.start + elapsed(t)) }) }
        if (place == null) video += cross(i, looks, LookEffect.Part.ALL)
        else {
            video += LookEffect(looks, null, null, LookEffect.Part.COLORS, c.still, local = elapsed)
            video += place
            if (c.second != null) video += under(i, c, looks)
            if (looks.crosses) video += cross(i, looks, LookEffect.Part.CROSS)
        }
        titles(i, c)?.let { video += it }
        return item(c, c.file, c.start, c.end).setEffects(Effects(clipAudio(c), video)).build()
    }

    private val ClipLooks.crosses get() = opening?.usesStill == true || closing?.usesStill == true

    /** Dissolvenza e tendina: coi fotogrammi fermi dei bordi vicini, come si vedono nel montaggio. */
    private fun cross(i: Int, looks: ClipLooks, part: LookEffect.Part): LookEffect {
        val before = if (looks.opening?.usesStill == true) project.clips[i - 1].let { still(it, it.end - PairStill.FRAME) } else null
        val after = if (looks.closing?.usesStill == true) project.clips[i + 1].let { still(it, it.start) } else null
        return LookEffect(looks, before, after, part, part == LookEffect.Part.ALL && project.clips[i].still, { edition }, local(i))
    }

    /** L'anteprima prepara i fermi prima, per non fermarsi a leggerli; esportando si leggono al momento, e non restano in memoria. */
    private fun still(c: Clip, at: Long): () -> Bitmap? = if (live) Edge(c, at).also(edges::add).let { { it.image } } else ({ pairStill.of(c, at) })

    /** La disposizione del pezzo a ogni istante del montaggio; dove la seconda ripresa manca si vede solo la prima. Null se è una ripresa sola. */
    private fun pairLook(i: Int, c: Clip): ((Long) -> PairLook)? {
        val s = c.second ?: return null
        val span = checkNotNull(SecondSpan.of(c, lengthOf(s.file)))
        val elapsed = local(i)
        return { time ->
            val at = elapsed(time)
            val look = trial(c.id) ?: (seconds[c.id] ?: s).lookAt(c.start + at)
            if (span.missing(at)) look.copy(layout = PairLayout.FIRST) else look
        }
    }

    /** La seconda ripresa disegnata sotto la prima; dove il suo file non arriva resta il fotogramma più vicino. */
    private fun under(i: Int, c: Clip, looks: ClipLooks): SecondEffect {
        val s = checkNotNull(c.second)
        val span = checkNotNull(SecondSpan.of(c, lengthOf(s.file)))
        val elapsed = local(i)
        val look = checkNotNull(pairLook(i, c))
        val geometry = PairGeometry(width.toFloat() / height)
        return SecondEffect(s.file, aspectOf(s.file), listOf(LookEffect(looks, null, null, LookEffect.Part.COLORS, local = elapsed), PlaceEffect(aspectOf(s.file), 1, look)), live) { time ->
            if (geometry.slot(look(time), 1) == null) null
            else (c.start + elapsed(time) + s.offset).coerceIn(span.from, maxOf(span.from, span.to - PairStill.FRAME))
        }
    }

    /**
     * Il tempo che arriva agli effetti del pezzo [i], portato all'istante dall'inizio del pezzo. Media3 dà agli effetti il tempo del montaggio,
     * sia esportando sia nell'anteprima (provato su Media3 1.9.5).
     */
    private fun local(i: Int): (Long) -> Long {
        val from = starts[i]
        return { it - from }
    }

    private fun fit(): Presentation = Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)

    /** I testi che si vedono durante il pezzo [i]. */
    private fun titles(i: Int, c: Clip): Effect? {
        val from = starts[i]
        val to = from + c.length
        val shown = project.titles.filter { it.end > from && it.start < to }
        if (shown.isEmpty()) return null
        return OverlayEffect(ImmutableList.copyOf<androidx.media3.effect.TextureOverlay>(shown.map { TitleOverlay(it, from, width, height, local(i)) }))
    }

}

/** Un testo, bianco con l'ombra, che si vede solo nel suo tratto. [from] è l'inizio del pezzo nel montaggio. */
private class TitleOverlay(private val title: Title, private val from: Long, width: Int, height: Int, private val local: (Long) -> Long) : BitmapOverlay() {
    private val bitmap: Bitmap = draw(title.text, width, height)
    private val on = StaticOverlaySettings.Builder().setBackgroundFrameAnchor(title.x * 2 - 1, 1 - title.y * 2).build()
    private val off = StaticOverlaySettings.Builder().setAlphaScale(0f).build()

    override fun getBitmap(presentationTimeUs: Long) = bitmap

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val t = from + local(presentationTimeUs)
        return if (t >= title.start && t < title.end) on else off
    }

    private companion object {
        fun draw(text: String, width: Int, height: Int): Bitmap {
            val size = minOf(width, height) * 0.075f
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = size
                typeface = Typeface.DEFAULT_BOLD
                setShadowLayer(size * 0.3f, 0f, size * 0.08f, 0xAA000000.toInt())
            }
            val most = (width * 0.9f).roundToInt()
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, most).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            val pad = (size * 0.4f).roundToInt()
            val w = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) }.roundToInt().coerceAtLeast(1) + 2 * pad
            val b = Bitmap.createBitmap(w, layout.height + 2 * pad, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.translate(pad + (w - 2 * pad - most) / 2f, pad.toFloat())
            layout.draw(c)
            return b
        }
    }
}
