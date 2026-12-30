package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.OverlaySettings
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.StaticOverlaySettings
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.TitleAlign
import net.maxeo.casadoc.video.TitleBack
import net.maxeo.casadoc.video.TitleStyle
import kotlin.math.floor
import kotlin.math.roundToInt

/** Il disegno di una scritta, lo stesso per il video e per l'anteprima nel foglio. */
internal object TitleArt {
    /** La scritta di un fotogramma [width]×[height], stretta intorno alle parole: va messa col suo centro in [Title.x], [Title.y]. */
    fun draw(title: Title, width: Int, height: Int): Bitmap {
        val style = title.style ?: TitleStyle()
        val size = minOf(width, height) * 0.075f * style.size
        val color = Color.rgb(Color.red(style.color), Color.green(style.color), Color.blue(style.color))
        // dietro a una scritta scura l'ombra e il riquadro sono chiari, se no sparisce
        val dark = Color.luminance(color) < .2f
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            typeface = if (style.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (style.back == TitleBack.SHADOW) setShadowLayer(size * 0.3f, 0f, size * 0.08f, if (dark) 0xAAFFFFFF.toInt() else 0xAA000000.toInt())
        }
        val most = (width * 0.9f).roundToInt()
        val align = when (style.align) {
            TitleAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TitleAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
            TitleAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        fun layout(wide: Int, how: Layout.Alignment) = StaticLayout.Builder.obtain(title.text, 0, title.text.length, paint, wide).setAlignment(how).build()
        var made = layout(most, Layout.Alignment.ALIGN_CENTER)
        val pad = (size * 0.4f).roundToInt()
        val words = (0 until made.lineCount).maxOf { made.getLineWidth(it) }.roundToInt().coerceAtLeast(1)
        // a sinistra e a destra le righe si allineano fra loro, non al bordo del fotogramma
        val column = if (style.align == TitleAlign.CENTER) most else (words + 1).coerceAtMost(most).also { made = layout(it, align) }
        val w = minOf(words, column) + 2 * pad
        // un testo lunghissimo non fa un'immagine più alta del video
        val h = minOf(made.height + 2 * pad, height)
        val b = Bitmap.createBitmap(w, h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (style.back == TitleBack.BOX) {
            val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = if (dark) 0xCCFFFFFF.toInt() else 0xB0000000.toInt() }
            c.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), size * .3f, size * .3f, box)
        }
        c.translate(pad + (w - 2 * pad - column) / 2f, pad.toFloat())
        made.draw(c)
        return b
    }
}

/**
 * Le scritte di un pezzo, [titles], disegnate quando servono: in memoria c'è solo l'immagine di quelle che si vedono adesso, per quante siano
 * in tutto (mille sottotitoli). [from] è l'inizio del pezzo nel montaggio.
 */
internal class TitleOverlay(
    private val titles: List<Title>, private val from: Long, private val width: Int, private val height: Int, private val local: (Long) -> Long,
) : BitmapOverlay() {
    private var shown: List<Title>? = null
    private var bitmap = EMPTY
    private var settings: OverlaySettings = OFF

    private fun at(presentationTimeUs: Long) {
        val t = from + local(presentationTimeUs)
        val now = titles.filter { t >= it.start && t < it.end }
        if (now == shown) return
        shown = now
        if (now.isEmpty()) {
            bitmap = EMPTY
            settings = OFF
            return
        }
        val arts = now.map { TitleArt.draw(it, width, height) }
        val single = now.singleOrNull()
        if (single != null) {
            bitmap = handed(arts[0], now)
            settings = place(single.x, single.y)
            return
        }
        // più scritte insieme: un'immagine sola grande quanto il posto che occupano, dentro il fotogramma
        val corners = now.indices.map { floor(now[it].x * width - arts[it].width / 2f).toInt() to floor(now[it].y * height - arts[it].height / 2f).toInt() }
        val left = corners.minOf { it.first }.coerceIn(0, width - 1)
        val top = corners.minOf { it.second }.coerceIn(0, height - 1)
        val right = now.indices.maxOf { corners[it].first + arts[it].width }.coerceIn(left + 1, width)
        val bottom = now.indices.maxOf { corners[it].second + arts[it].height }.coerceIn(top + 1, height)
        bitmap = Bitmap.createBitmap(right - left, bottom - top, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        arts.forEachIndexed { i, art -> canvas.drawBitmap(art, (corners[i].first - left).toFloat(), (corners[i].second - top).toFloat(), null) }
        bitmap = handed(bitmap, now)
        settings = place((left + right) / 2f / width, (top + bottom) / 2f / height)
    }

    /**
     * [art] come va data a Media3, che moltiplica per la trasparenza quello che riceve: un'immagine di Android l'ha già fatto, e i colori chiari
     * escono coi bordi sporchi. Le scritte di sempre restano come sono sempre state.
     */
    private fun handed(art: Bitmap, shown: List<Title>): Bitmap {
        if (shown.all { it.style == null }) return art
        val pixels = IntArray(art.width * art.height)
        art.getPixels(pixels, 0, art.width, 0, 0, art.width, art.height)
        return Bitmap.createBitmap(art.width, art.height, Bitmap.Config.ARGB_8888).apply {
            isPremultiplied = false
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun place(x: Float, y: Float) = StaticOverlaySettings.Builder().setBackgroundFrameAnchor(x * 2 - 1, 1 - y * 2).build()

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        at(presentationTimeUs)
        return bitmap
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        at(presentationTimeUs)
        return settings
    }

    private companion object {
        val EMPTY: Bitmap by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }
        val OFF: OverlaySettings = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
    }
}
