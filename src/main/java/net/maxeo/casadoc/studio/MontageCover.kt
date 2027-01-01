package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.at
import net.maxeo.casadoc.video.colorMatrix
import net.maxeo.casadoc.video.flattened
import net.maxeo.casadoc.video.visible
import java.io.File
import java.io.IOException

/** Un fotogramma del montaggio composto senza farlo suonare: quello vicino all'inizio è l'immagine di un Video CasaDoc. */
object MontageCover {
    private const val SIDE = 1280
    private const val AT = 500_000L

    fun write(sources: Sources, project: VideoProject, target: File) = target.outputStream().use { check(picture(sources, project, null, SIDE).compress(Bitmap.CompressFormat.JPEG, 85, it)) }

    /**
     * Quello che si vede all'istante [at], col lato lungo al più di [side], coi testi e le dissolvenze dei due capi; dentro un passaggio si vede il pezzo che c'è, senza
     * l'altro. Lancia se lì manca il file. Senza [at] è il primo fotogramma buono, e senza testi. Bloccante.
     */
    fun picture(sources: Sources, project: VideoProject, at: Long?, side: Int): Bitmap {
        val moment = Moment(sources, project, at, side)
        val (w, h) = moment.w to moment.h
        val (clip, time, on) = Triple(moment.clip, moment.time, moment.on)
        val whole = moment.whole
        val still = moment.still(strict = false)
        val picture = checkNotNull(still.of(clip, time, on))
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // con gli altri effetti il fotogramma li ha già tutti
        Canvas(out).drawBitmap(picture, 0f, 0f, Paint().apply { if (on.isNotEmpty() && !ClipLooks.baked(clip, on)) colorFilter = ColorMatrixColorFilter(colorMatrix(on)) })
        if (moment.apart) {
            var done = out
            for (o in moment.overs) done = still.above(done, o, o.fileAt(moment.now - o.at), moment.below(o)) ?: done
            Canvas(out).drawBitmap(done.copy(Bitmap.Config.ARGB_8888, false), 0f, 0f, null)
        }
        if (at == null) return out
        val canvas = Canvas(out)
        for (t in whole.titles) if (at >= t.start && at < t.end) TitleArt.draw(t, w, h).let { canvas.drawBitmap(it, t.x * w - it.width / 2f, t.y * h - it.height / 2f, null) }
        canvas.drawColor(Color.argb((dark(project, at) * 255).toInt().coerceIn(0, 255), 0, 0, 0))
        return out
    }

    /** Quanto è scuro il montaggio a [at], per le dissolvenze dei due capi. */
    private fun dark(project: VideoProject, at: Long): Float {
        val (head, tail) = Fades.fit(project.length, project.fadeIn, project.fadeOut)
        return 1 - Fades.level(at, project.length, head, tail)
    }

    /** Che cosa c'è a un istante del montaggio, e quanto è grande l'immagine. */
    private class Moment(private val sources: Sources, private val project: VideoProject, at: Long?, side: Int) {
        // sotto un pezzo che manca si vede quello che c'è
        val whole = project.visible().let { p -> p.copy(overlays = p.overlays.filter { it.file.isFile }) }
        val w: Int
        val h: Int
        val clip: Clip
        /** Quello che le sta sopra si compone uno strato per volta: con più pezzi uno sull'altro, o su un'inquadratura. */
        val apart: Boolean
        /** L'istante del file di [clip], e quello del montaggio. */
        val time: Long
        val now: Long
        val on: List<Effect>
        /** I pezzi sopra, dal più basso. */
        val overs: List<Overlay>

        init {
            val flat = whole.flattened()
            var passed = 0L
            val first = if (at == null) flat.indexOfFirst { it.clip.file.isFile } else flat.indexOfFirst { f -> at < passed + f.clip.length || (f === flat.last()).also { if (!it) passed += f.clip.length } }
            if (at != null && !flat[first].clip.file.isFile) throw IOException("manca il file")
            val pair = whole.clips[flat[first].index].second
            apart = flat[first].overs.isNotEmpty() && (flat[first].overs.size > 1 || pair != null || flat[first].clip.framing != null || flat[first].clip.second == null)
            clip = flat[first].clip.let { if (apart) it.copy(second = pair) else it }
            val plan = checkNotNull(ExportPlan.of(project, sources::info, light = true))
            val scale = minOf(1f, side.toFloat() / maxOf(plan.width, plan.height))
            w = (plan.width * scale).toInt().coerceAtLeast(2)
            h = (plan.height * scale).toInt().coerceAtLeast(2)
            time = clip.fileAt(if (at == null) minOf(AT, clip.length / 2) else (at - passed).coerceIn(0, maxOf(0, clip.length - 1)))
            on = clip.effects.at(time)
            now = flat.take(first).sumOf { it.clip.length } + clip.elapsedAt(time)
            overs = flat[first].overs.filter { now in it.at until it.until }
        }

        /** Il pezzo di A da solo, con la sua altra ripresa se ne ha una. */
        val alone: Clip get() = clip.copy(second = whole.clips.find { it.id == clip.id }?.second)

        fun still(strict: Boolean) = PairStill(w, h, { f, t, pose -> Sources.frame(f, t, w, h, pose) }, sources::aspect, sources::length, project.hiddenFirst, project.fill, strict = strict)

        /** La forma di quello che c'è sotto [o], senza le bande nere; null se il fotogramma è pieno. */
        fun below(o: Overlay) = if (clip.framing == null && !project.fill && Tracks.restsOnFirst(whole, o)) clip.pose.aspect(sources.aspect(clip.file)) else null
    }

    /**
     * Quello che si vede a [at] in pezzi: le riprese una per una, come le compone [picture], coi loro effetti e con le zone nascoste già coperte, e i testi già disegnati. Chi li
     * riceve può spostarli da sé. Se una zona non si può coprire lancia. Bloccante.
     */
    internal fun pieces(sources: Sources, project: VideoProject, at: Long, side: Int): Pieces {
        val moment = Moment(sources, project, at, side)
        val still = moment.still(strict = true)
        val clip = moment.alone
        val parts = still.parts(clip, moment.time, moment.on)
        // i soli colori valgono per tutto il pezzo composto, bordo compreso: dati a ogni parte fanno lo stesso
        val tone = if (moment.on.isNotEmpty() && !ClipLooks.baked(clip, moment.on)) ColorMatrixColorFilter(colorMatrix(moment.on)) else null
        fun toned(b: Bitmap?) = if (b == null || tone == null) b else Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { Canvas(it).drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = tone }) }
        fun ink(color: Int) = toned(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { setPixel(0, 0, color) })!!.getPixel(0, 0)
        val first = Pieces.Layer(clip.id, parts.look, toned(parts.first), toned(parts.other), parts.shape, parts.otherShape, parts.clear, clip.framing?.at(moment.time), ink(Color.WHITE), ink(PairLook.ACCENT.toInt()), ink(Color.BLACK), over = false)
        val above = moment.overs.map { o ->
            val p = still.partsAbove(o, o.fileAt(moment.now - o.at), moment.below(o))
            Pieces.Layer(o.id, p.look, null, p.other, p.shape, p.otherShape, p.clear, null, Color.WHITE, PairLook.ACCENT.toInt(), Color.BLACK, over = true)
        }
        return Pieces(moment.w, moment.h, project.fill, dark(project, at), listOf(first) + above, moment.whole.titles.filter { at >= it.start && at < it.end }.map { it.id to TitleArt.draw(it, moment.w, moment.h) })
    }
}

/** Un istante del montaggio in pezzi, da comporre altrove: vedi [MontageCover.pieces]. [dark] da 0 a 1; [titles] le scritte, dalla più bassa. */
internal class Pieces(val width: Int, val height: Int, val fill: Boolean, val dark: Float, val layers: List<Layer>, val titles: List<Pair<String, Bitmap>>) {
    /**
     * Le riprese del pezzo [id]; con [over] sta sopra a tutto quello che viene prima, che fa da prima ripresa. [framing] è l'inquadratura di una ripresa sola. [white], [accent] e
     * [ground] sono i colori del bordo e dello sfondo, coi colori del pezzo.
     */
    class Layer(val id: String, val look: PairLook?, val first: Bitmap?, val other: Bitmap?, val shape: Float?, val otherShape: Float?, val clear: Boolean, val framing: Framing?,
        val white: Int, val accent: Int, val ground: Int, val over: Boolean)
}
