package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.SecondSpan
import net.maxeo.casadoc.video.at
import net.maxeo.casadoc.video.lookAt
import net.maxeo.casadoc.video.FramePatch
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.ZoneTimes
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.video.under
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Il fotogramma fermo di un pezzo come si vede nel montaggio, con le due riprese e l'inquadratura: serve a dissolvenza e tendina. */
internal class PairStill(
    private val width: Int,
    private val height: Int,
    private val frame: (File, Long, Pose) -> Bitmap?,
    private val aspectOf: (File) -> Float?,
    private val lengthOf: (File) -> Long,
    /** La striscia A è nascosta: al suo posto c'è il nero. */
    private val dark: Boolean = false,
    /** Vedi [net.maxeo.casadoc.video.VideoProject.fill]. */
    private val fill: Boolean = false,
    /** Se una zona nascosta non si riesce a disegnare è un errore; se no l'immagine resta nera. */
    private val strict: Boolean = false,
) {
    /** La forma del pezzo dritto. */
    private fun aspect(file: File, pose: Pose) = pose.aspect(aspectOf(file))

    private val geometry = PairGeometry(width.toFloat() / height)

    /**
     * Le riprese di un fermo prima di comporle, grandi quanto lui: già girate, ritoccate, coperte, coi loro effetti e ritagliate. [shape] è la forma di ognuna dentro le bande
     * nere; [look] null se è una sola. Con [clear] attraverso quella davanti si vede l'altra.
     */
    class Parts(val first: Bitmap?, val other: Bitmap?, val shape: Float?, val otherShape: Float?, val look: PairLook?, val clear: Boolean)

    /**
     * All'istante [at] del file di [c], dove sono accesi gli effetti [on]. I soli colori li mette chi disegna il fermo; se c'è dell'altro, o la
     * seconda ripresa ha i suoi ([own]), qui si mettono tutti, su ognuna prima di comporle, come nel video (vedi [ClipLooks.baked]).
     */
    fun of(c: Clip, at: Long, on: List<Effect> = emptyList(), own: List<Effect>? = c.second?.effects?.at(at)): Bitmap? = compose(c, at, parts(c, at, on, own))

    fun parts(c: Clip, at: Long, on: List<Effect> = emptyList(), own: List<Effect>? = c.second?.effects?.at(at)): Parts {
        val front = c.second?.lookAt(at)?.front
        val baked = ClipLooks.baked(c, on)
        fun picture(file: File, time: Long, pose: Pose, all: List<Effect>, top: Boolean, zones: List<HiddenZone>, patches: List<FramePatch>, keep: Keep?, black: Boolean): Bitmap? {
            val plain = frame(file, time, pose)?.let { retouched(it, patches, zones, at, c, pose, aspect(file, pose)) }?.let { hidden(it, file, time, at, zones, c, aspect(file, pose)) }
            val look = if (top) all else all.filter { it.kind != EffectKind.KEY }
            val looked = if (plain == null || !baked || look.isEmpty()) plain else LookPictures.render(plain, look, aspect(file, pose), at)
            // dopo le zone nascoste e i colori, come nel video
            return if (looked == null || keep == null) looked else KeepPictures.cut(looked, keep.at(at), aspect(file, pose), black, strict)
        }
        val first = if (dark) null else picture(c.file, at, c.pose, on, front == 0, c.zones, c.patches, c.keep, black = c.second == null)
        val shape = aspect(c.file, c.pose)
        val second = c.second ?: return Parts(first, null, shape, null, null, false)
        val span = checkNotNull(SecondSpan.of(c, if (c.still) 0 else lengthOf(second.file)))
        val look = second.lookAt(at).let { if (span.missing(at - c.start)) it.copy(layout = PairLayout.FIRST) else it }
        val clear = front != null && ((if (front == 1) own ?: on else on).any { it.kind == EffectKind.KEY } || (if (front == 1) second.keep else c.keep) != null)
        val pose = second.pose ?: c.pose
        val other = if (geometry.slot(look, 1) == null) null else picture(second.file, (at + second.offset).coerceIn(span.from, maxOf(span.from, span.to - FRAME)), pose, own ?: on, front == 1, second.zones, second.patches, second.keep, black = false)
        return Parts(first, other, shape, aspect(second.file, pose), look, clear)
    }

    private fun compose(c: Clip, at: Long, parts: Parts): Bitmap? {
        val (first, other) = parts.first to parts.other
        val (shape, otherShape) = parts.shape to parts.otherShape
        val track = c.framing
        val look = parts.look
        if (look == null && track == null && !dark && !fill) return first
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        if (look == null) {
            if (track != null || fill) draw(canvas, first, shape, PairRect.FULL, track?.at(at) ?: Framing(), null, framed = true)
            else if (first != null) canvas.drawBitmap(first, 0f, 0f, null)
            return out
        }
        val clear = parts.clear
        if (look.soft) return blend(look, first to shape, other to otherShape)
        // il riquadro va sopra, qualunque delle due sia
        val upper = if (look.layout == PairLayout.INSET && look.swapped) 0 else 1
        for (i in listOf(1 - upper, upper)) {
            // attraverso la seconda a tutto schermo si vede la prima, anche lei intera
            val rect = geometry.slot(if (clear && i == 0 && look.layout == PairLayout.SECOND) look.copy(layout = PairLayout.FIRST) else look, i) ?: continue
            // delle due metà basta tagliare quella disegnata sopra
            val halves = look.layout == PairLayout.HALVES
            draw(canvas, if (i == 0) first else other, if (i == 0) shape else otherShape, rect, look.framing(i),
                look.takeIf { it.layout == PairLayout.INSET && i == upper }, halves, geometry.region(look, i).takeIf { halves && i == upper }, framed = fill && look.framing(i) == Framing())
        }
        return out
    }

    /** [b] coi [patches] del pezzo [c] all'istante [at]: prima delle zone, che se no scoprirebbero. */
    private fun retouched(b: Bitmap, patches: List<FramePatch>, zones: List<HiddenZone>, at: Long, c: Clip, pose: Pose, shape: Float?): Bitmap {
        if (patches.isEmpty()) return b
        return try {
            val now = PatchEdits.shown(patches, zones, at, c.start, c.end)
            if (now.isNotEmpty() && shape == null) throw IOException("aspect")
            PatchPictures.draw(b, now, pose, shape)
        } catch (e: Exception) {
            if (strict) throw e
            AppLog.error("CasadocStudio", LogEvent.TRIM, e)
            b
        }
    }

    /**
     * [b], il fotogramma di [file] all'istante [time], con le [zones] del pezzo [c] coperte prima di tutto il resto; [at] è lo stesso istante coi tempi del pezzo. Chi
     * legge i fotogrammi dà il più vicino, che può essere quello prima o quello dopo: si copre dovunque la zona possa essere.
     */
    private fun hidden(b: Bitmap, file: File, time: Long, at: Long, zones: List<HiddenZone>, c: Clip, shape: Float?): Bitmap {
        if (zones.isEmpty()) return b
        return try {
            val near = if (Sources.isPhoto(file)) time..time else Sources.near(file, time)
            ZonePictures.cover(b, ZoneTimes.around(zones, at, near.first - (time - at), near.last - (time - at), c.start, c.end), shape)
        } catch (e: Exception) {
            if (strict) throw e
            AppLog.error("CasadocStudio", LogEvent.TRIM, e)
            Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        }
    }

    /**
     * Il pezzo [o] sopra [below], che è già tutto il video, a [time] del suo file: come [of], con quello che c'è sotto al posto della prima ripresa.
     * [aspect] è la forma di quello che c'è sotto, senza le bande nere; null se il fotogramma è pieno.
     */
    fun above(below: Bitmap?, o: Overlay, time: Long, aspect: Float? = null): Bitmap? = over(below, o, aspect) { c -> of(c, time) }

    /** La ripresa di [o] da comporre sopra al resto: come [above], con [Parts.first] vuota. */
    fun partsAbove(o: Overlay, time: Long, aspect: Float? = null): Parts = over(null, o, aspect) { c -> parts(c, time) }

    private fun <T> over(below: Bitmap?, o: Overlay, aspect: Float?, make: PairStill.(Clip) -> T): T {
        // le foto non hanno una durata: valgono quanto il pezzo
        // quello che c'è sotto è già composto: niente pose né riempimento, che valgono solo per il pezzo sopra
        val still = PairStill(width, height, { file, t, pose -> if (file == BELOW) below else frame(file, t, pose) }, { if (it == BELOW) aspect else aspectOf(it) }, { if (o.still) o.end else lengthOf(it) }, fill = fill, strict = strict)
        return still.make(Clip(o.id, BELOW, o.start, o.end, second = o.under(o, o.at), speed = o.speed))
    }

    /** Con la maschera sfumata le due riprese si mescolano punto per punto, con la formula dello shader. */
    private fun blend(look: PairLook, first: Pair<Bitmap?, Float?>, second: Pair<Bitmap?, Float?>): Bitmap {
        val halves = look.layout == PairLayout.HALVES
        val top = if (!halves && look.swapped) 0 else 1
        val layers = listOf(first, second).mapIndexed { i, (b, shape) ->
            val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            // quella sopra può avere del trasparente
            if (b == null || halves || i != top) canvas.drawColor(Color.BLACK)
            val rect = checkNotNull(geometry.slot(look, i))
            if (b != null) {
                val part = geometry.crop(rect, shape ?: geometry.aspect, look.framing(i), framed = fill && look.framing(i) == Framing(), fill = halves)
                val move = Matrix().apply {
                    setRectToRect(RectF(part.left * b.width, part.top * b.height, part.right * b.width, part.bottom * b.height),
                        RectF(rect.left * width, rect.top * height, rect.right * width, rect.bottom * height), Matrix.ScaleToFit.FILL)
                }
                // oltre il suo posto l'immagine continua: nella sfumatura si vedono tutte e due
                val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(move) } }
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            }
            IntArray(width * height).also {
                out.getPixels(it, 0, width, 0, 0, width, height)
                out.recycle()
            }
        }
        val (over, under) = if (halves) layers[0] to layers[1] else layers[top] to layers[1 - top]
        val ink = if (halves || look.border == PairBorder.NONE || look.feather > 0) null else if (look.border == PairBorder.ACCENT) PairLook.ACCENT.toInt() else Color.WHITE
        val thick = border(width, height) / height
        for (y in 0 until height) for (x in 0 until width) {
            val point = PairPoint((x + .5f) / width, (y + .5f) / height)
            val edge = ink != null && geometry.outside(look, point) > -thick
            val i = y * width + x
            val part = geometry.cover(look, point, 1f / height) * if (edge) 1f else (over[i] ushr 24) / 255f
            if (part <= 0) {
                over[i] = under[i]
                continue
            }
            val a = if (edge) checkNotNull(ink) else over[i]
            val b = under[i]
            fun mix(shift: Int) = ((a shr shift and 255) * part + (b shr shift and 255) * (1 - part)).roundToInt() shl shift
            over[i] = Color.BLACK or mix(16) or mix(8) or mix(0)
        }
        return Bitmap.createBitmap(over, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun draw(canvas: Canvas, b: Bitmap?, shape: Float?, rect: PairRect, framing: Framing, inset: PairLook?, halves: Boolean = false, region: List<PairPoint>? = null, framed: Boolean = false) {
        if (b == null) return
        val part = geometry.crop(rect, shape ?: geometry.aspect, framing, framed, fill = halves)
        val to = RectF(rect.left * width, rect.top * height, rect.right * width, rect.bottom * height)
        val from = Rect((part.left * b.width).roundToInt(), (part.top * b.height).roundToInt(), (part.right * b.width).roundToInt(), (part.bottom * b.height).roundToInt())
        canvas.save()
        val outline = Path()
        if (region != null) {
            region.forEachIndexed { i, p -> if (i == 0) outline.moveTo(p.x * width, p.y * height) else outline.lineTo(p.x * width, p.y * height) }
            outline.close()
            canvas.clipPath(outline)
        }
        if (inset != null) {
            val r = minOf(to.width(), to.height()) / 2 * geometry.radius(inset)
            outline.addRoundRect(to, r, r, Path.Direction.CW)
            canvas.clipPath(outline)
        }
        canvas.drawBitmap(b, from, to, Paint(Paint.FILTER_BITMAP_FLAG))
        if (inset != null && inset.border != PairBorder.NONE) canvas.drawPath(outline, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = border(this@PairStill.width, this@PairStill.height) * 2 // metà cade fuori dal riquadro
            color = if (inset.border == PairBorder.ACCENT) PairLook.ACCENT.toInt() else Color.WHITE
        })
        canvas.restore()
    }

    companion object {
        /** Poco più di un fotogramma: quanto prima della fine si prende l'ultimo. */
        const val FRAME = 34_000L

        private val BELOW = File("")
    }
}
