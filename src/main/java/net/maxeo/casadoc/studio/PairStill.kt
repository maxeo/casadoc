package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.SecondSpan
import net.maxeo.casadoc.video.lookAt
import net.maxeo.casadoc.video.textured
import java.io.File
import kotlin.math.roundToInt

/** Il fotogramma fermo di un pezzo come si vede nel montaggio, con le due riprese e l'inquadratura: serve a dissolvenza e tendina. */
internal class PairStill(
    private val width: Int,
    private val height: Int,
    private val frame: (File, Long) -> Bitmap?,
    private val aspectOf: (File) -> Float?,
    private val lengthOf: (File) -> Long,
) {
    private val geometry = PairGeometry(width.toFloat() / height)

    /**
     * All'istante [at] del file di [c], dove sono accesi gli effetti [on]. I soli colori li mette chi disegna il fermo; se c'è dell'altro qui si
     * mettono tutti, su ogni ripresa prima di comporle, come nel video.
     */
    fun of(c: Clip, at: Long, on: List<Effect> = emptyList()): Bitmap? {
        fun picture(file: File, time: Long, top: Boolean): Bitmap? {
            val look = if (top) on else on.filter { it.kind != EffectKind.KEY }
            val plain = frame(file, time)
            return if (plain == null || !on.textured) plain else LookPictures.render(plain, look, aspectOf(file), at)
        }
        val inset = c.second?.lookAt(at)?.let { look -> listOf(0, 1).find(look::inset) }
        val first = picture(c.file, at, inset == 0)
        val second = c.second
        val track = c.framing
        if (second == null && track == null) return first
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        if (second == null) {
            draw(canvas, first, c.file, PairRect.FULL, checkNotNull(track).at(at), null)
            return out
        }
        val span = checkNotNull(SecondSpan.of(c, lengthOf(second.file)))
        val look = second.lookAt(at).let { if (span.missing(at - c.start)) it.copy(layout = PairLayout.FIRST) else it }
        val other = if (geometry.slot(look, 1) == null) null else picture(second.file, (at + second.offset).coerceIn(span.from, maxOf(span.from, span.to - FRAME)), inset == 1)
        // il riquadro va sopra, qualunque delle due sia
        val upper = if (look.layout == PairLayout.INSET && look.swapped) 0 else 1
        for (i in listOf(1 - upper, upper)) {
            val rect = geometry.slot(look, i) ?: continue
            // delle due metà basta tagliare quella disegnata sopra
            val halves = look.layout == PairLayout.HALVES
            draw(canvas, if (i == 0) first else other, if (i == 0) c.file else second.file, rect, look.framing(i),
                look.takeIf { it.layout == PairLayout.INSET && i == upper }, halves, geometry.region(look, i).takeIf { halves && i == upper })
        }
        return out
    }

    private fun draw(canvas: Canvas, b: Bitmap?, file: File, rect: PairRect, framing: Framing, inset: PairLook?, halves: Boolean = false, region: List<PairPoint>? = null) {
        if (b == null) return
        val part = geometry.crop(rect, aspectOf(file) ?: geometry.aspect, framing, framed = false, fill = halves)
        val to = RectF(rect.left * width, rect.top * height, rect.right * width, rect.bottom * height)
        val from = Rect((part.left * b.width).roundToInt(), (part.top * b.height).roundToInt(), (part.right * b.width).roundToInt(), (part.bottom * b.height).roundToInt())
        canvas.save()
        val shape = Path()
        if (region != null) {
            region.forEachIndexed { i, p -> if (i == 0) shape.moveTo(p.x * width, p.y * height) else shape.lineTo(p.x * width, p.y * height) }
            shape.close()
            canvas.clipPath(shape)
        }
        if (inset != null) {
            val r = minOf(to.width(), to.height()) / 2 * geometry.radius(inset)
            shape.addRoundRect(to, r, r, Path.Direction.CW)
            canvas.clipPath(shape)
        }
        canvas.drawBitmap(b, from, to, Paint(Paint.FILTER_BITMAP_FLAG))
        if (inset != null && inset.border != PairBorder.NONE) canvas.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = border(this@PairStill.width, this@PairStill.height) * 2 // metà cade fuori dal riquadro
            color = if (inset.border == PairBorder.ACCENT) PairLook.ACCENT.toInt() else Color.WHITE
        })
        canvas.restore()
    }

    companion object {
        /** Poco più di un fotogramma: quanto prima della fine si prende l'ultimo. */
        const val FRAME = 34_000L
    }
}
