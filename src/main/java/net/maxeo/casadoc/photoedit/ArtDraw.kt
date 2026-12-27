package net.maxeo.casadoc.photoedit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.RetouchPhoto
import java.nio.IntBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Disegna testi e forme nei punti di un livello, alla grandezza a cui si vedono: ingrandendoli si ridisegnano, e i bordi restano netti. */
object ArtDraw {
    private class Drawn(val box: Box, val draw: (Canvas) -> Unit)

    /** [art] in un livello nuovo o rifatto; [way] porta le sue misure ai punti dell'immagine. */
    fun picture(store: PixelStore, art: Art, way: Affine, wide: Boolean): Picture = make(art, way, wide, 1.0, MOST) { w, h, rows ->
        store.create(w, h).use { out ->
            rows { pixels, count -> out.rows(pixels, count) }
            out.finish()
        }
    }

    /** Come [picture], per lo schermo, dove l'immagine è ingrandita [zoom] volte: subito, e solo in memoria. */
    fun quick(store: PixelStore, art: Art, way: Affine, wide: Boolean, zoom: Double): Picture = make(art, way, wide, min(1.0, zoom), QUICK) { w, h, rows ->
        val all = IntArray(w * h)
        var top = 0
        rows { pixels, count ->
            System.arraycopy(pixels, 0, all, top * w, w * count)
            top += count
        }
        store.loose(w, h, all, 4)
    }

    /** Le misure di [l] portate ai punti dell'immagine. */
    fun way(l: Picture) = l.made!!.by.inverse().then(l.place)

    /** I punti di [l] non sono più grandi quanto si vedono. */
    fun stale(l: Layer): Boolean = (l.content as? Picture)?.let { c -> c.made != null && c.made.art != Ink && abs(c.place.zoom - 1) > 0.02 && !tooLarge(c.made.art, way(c)) } == true

    private fun tooLarge(a: Art, way: Affine) = drawn(a).box.let { b -> b.width * way.zoom * b.height * way.zoom > MOST }

    /** [rgb] com'è nei punti di un'immagine. */
    fun color(rgb: Int, wide: Boolean): Int {
        val c = Color.valueOf(rgb or (255 shl 24)).convert(ColorSpace.get(if (wide) ColorSpace.Named.DISPLAY_P3 else ColorSpace.Named.SRGB))
        fun part(v: Float) = (v * 255).roundToInt().coerceIn(0, 255)
        return part(c.red()) or (part(c.green()) shl 8) or (part(c.blue()) shl 16) or (255 shl 24)
    }

    private fun make(art: Art, way: Affine, wide: Boolean, shrink: Double, most: Double, write: (Int, Int, ((IntArray, Int) -> Unit) -> Unit) -> PixelRef): Picture {
        val d = drawn(art)
        val b = d.box
        val whole = way.zoom * shrink
        val z = min(whole, sqrt(most / max(1.0, b.width * b.height))).coerceAtLeast(1e-4)
        // se è dritto i suoi punti cadono proprio su quelli dell'immagine
        val straight = z == way.zoom && abs(way.b) + abs(way.d) < 1e-9 && way.a > 0 && way.e > 0
        val (dx, dy) = if (straight) way.c - floor(way.c) to way.f - floor(way.f) else 0.0 to 0.0
        val left = floor(b.left * z + dx).toInt()
        val top = floor(b.top * z + dy).toInt()
        val w = (ceil(b.right * z + dx).toInt() - left).coerceAtLeast(1)
        val h = (ceil(b.bottom * z + dy).toInt() - top).coerceAtLeast(1)
        val ref = write(w, h) { rows ->
            val high = min(256, h)
            val strip = Bitmap.createBitmap(w, high, Bitmap.Config.ARGB_8888, true, ColorSpace.get(if (wide) ColorSpace.Named.DISPLAY_P3 else ColorSpace.Named.SRGB))
            val pixels = IntArray(w * high)
            val canvas = Canvas(strip)
            for (y in 0 until h step high) {
                strip.eraseColor(0)
                canvas.save()
                canvas.translate((dx - left).toFloat(), (dy - top - y).toFloat())
                canvas.scale(z.toFloat(), z.toFloat())
                d.draw(canvas)
                canvas.restore()
                strip.copyPixelsToBuffer(IntBuffer.wrap(pixels))
                val count = min(high, h - y)
                RetouchPhoto.divide(pixels, w * count)
                rows(pixels, count)
            }
            strip.recycle()
        }
        val by = Affine.move(left - dx, top - dy).then(Affine.scale(1 / z))
        val place = if (straight && abs(way.a - way.e) < 1e-9) Affine.move(left + floor(way.c), top + floor(way.f)) else by.then(way)
        return Picture(ref, place, Made(art, by))
    }

    private fun drawn(a: Art): Drawn = when (a) {
        is Words -> words(a)
        is Figure -> figure(a)
        Ink -> Drawn(Box(0.0, 0.0, 1.0, 1.0)) {}
    }

    private fun opaque(rgb: Int) = rgb or (255 shl 24)
    private fun Paint.shaded(size: Float) = setShadowLayer(size * 0.1f, size * 0.03f, size * 0.05f, 0xb0000000.toInt())

    // ---------------------------------------------------------------- testi

    fun typeface(f: Face, bold: Boolean, italic: Boolean): Typeface = Typeface.create(f.family, (if (bold) Typeface.BOLD else 0) or if (italic) Typeface.ITALIC else 0)

    /** Il testo sta intorno a (0, 0): cambiandolo resta centrato dov'è. */
    private fun words(a: Words): Drawn {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = a.size
            typeface = typeface(a.face, a.bold, a.italic)
            isSubpixelText = true
            isLinearText = true
        }
        val text = a.text.ifEmpty { " " }
        val wide = ceil(text.split('\n').maxOf { Layout.getDesiredWidth(it, paint) }).toInt().coerceAtLeast(1)
        fun layout(p: TextPaint) = StaticLayout.Builder.obtain(text, 0, text.length, p, wide).setIncludePad(false).setLineSpacing(0f, a.spacing)
            .setAlignment(when (a.align) { Align.START -> Layout.Alignment.ALIGN_NORMAL; Align.CENTER -> Layout.Alignment.ALIGN_CENTER; Align.END -> Layout.Alignment.ALIGN_OPPOSITE }).build()
        val fill = layout(TextPaint(paint).apply {
            color = opaque(a.color)
            if (a.shadow && a.back == null && a.outline == 0f) shaded(a.size)
        })
        val stroke = if (a.outline == 0f) null else layout(TextPaint(paint).apply {
            color = opaque(a.outlineColor)
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = a.size * a.outline * 0.3f
            if (a.shadow && a.back == null) shaded(a.size)
        })
        val (w, h) = fill.width.toFloat() to fill.height.toFloat()
        val padX = a.size * 0.35f
        val padY = a.size * 0.2f
        // il corsivo e il contorno escono dal riquadro delle lettere, l'ombra ancora un po'; il resto della cornice resta attaccato al testo
        val out = a.size * (a.outline * 0.15f + if (a.shadow) 0.16f else 0f)
        val edgeX = if (a.back != null) max(padX + (if (a.shadow) a.size * 0.16f else 0f), out) else out + a.size * 0.15f
        val edgeY = if (a.back != null) max(padY + (if (a.shadow) a.size * 0.16f else 0f), out) else out + a.size * 0.05f
        return Drawn(Box(-w / 2.0 - edgeX, -h / 2.0 - edgeY, w / 2.0 + edgeX, h / 2.0 + edgeY)) { c ->
            if (a.back != null) c.drawRoundRect(RectF(-w / 2 - padX, -h / 2 - padY, w / 2 + padX, h / 2 + padY), a.size * 0.18f, a.size * 0.18f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = opaque(a.back)
                if (a.shadow) shaded(a.size)
            })
            c.save()
            c.translate(-w / 2, -h / 2)
            stroke?.draw(c)
            fill.draw(c)
            c.restore()
        }
    }

    // ---------------------------------------------------------------- forme

    private fun figure(a: Figure): Drawn {
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = a.thick
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = opaque(a.color)
            if (a.shadow) shaded(a.thick * 5)
        }
        val edge = a.thick * (if (a.kind == FigureKind.ARROW) 2.6 else 0.5) + (if (a.shadow) a.thick * 2.0 else 0.0) + 1
        val area = RectF(min(0f, a.width), min(0f, a.height), max(0f, a.width), max(0f, a.height))
        return Drawn(Box(area.left - edge, area.top - edge, area.right + edge, area.bottom + edge)) { c ->
            when (a.kind) {
                FigureKind.LINE -> c.drawLine(0f, 0f, a.width, a.height, line)
                FigureKind.ARROW -> arrow(c, a, line)
                else -> {
                    val fill = a.fill?.let { f ->
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = opaque(f)
                            if (a.shadow && a.thick == 0f) shaded(min(area.width(), area.height()) * 0.2f)
                        }
                    }
                    val r = min(area.width(), area.height()) / 2 * a.round
                    // l'ombra del bordo non deve cadere sul riempimento
                    for (p in listOfNotNull(line.takeIf { a.shadow && a.thick > 0 }, fill, (if (a.shadow && fill != null) Paint(line).apply { clearShadowLayer() } else line).takeIf { a.thick > 0 }))
                        if (a.kind == FigureKind.ELLIPSE) c.drawOval(area, p) else c.drawRoundRect(area, r, r, p)
                }
            }
        }
    }

    private fun arrow(c: Canvas, a: Figure, line: Paint) {
        val long = hypot(a.width, a.height)
        if (long < 0.01f) return
        val (x, y) = a.width / long to a.height / long
        val head = min(a.thick * 4.2f, long)
        val half = head * 0.55f
        // asta e punta insieme, se no l'ombra di una cadrebbe sull'altra
        val path = Path()
        line.getFillPath(Path().apply {
            moveTo(0f, 0f)
            lineTo(a.width - x * head * 0.8f, a.height - y * head * 0.8f)
        }, path)
        path.op(Path().apply {
            moveTo(a.width, a.height)
            lineTo(a.width - x * head - y * half, a.height - y * head + x * half)
            lineTo(a.width - x * head + y * half, a.height - y * head - x * half)
            close()
        }, Path.Op.UNION)
        c.drawPath(path, Paint(line).apply { style = Paint.Style.FILL })
    }

    private const val MOST = 60_000_000.0
    private const val QUICK = 1_500_000.0
}
