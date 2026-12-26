package net.maxeo.casadoc.pages

import net.maxeo.casadoc.pdf.PhotoPlace
import kotlin.math.max
import kotlin.math.min

/** Il formato della pagina: sempre A4, girato come la foto, o grande quanto la foto. */
enum class PageFit(val code: String) { A4("a4"), PHOTO("photo") }

/** Il bordo bianco intorno all'immagine, in settantaduesimi di pollice: circa uno e due centimetri. */
enum class Margin(val code: String, val points: Float) { NONE("none", 0f), SMALL("small", 28f), WIDE("wide", 57f) }

/**
 * Quanti punti e quanta compressione. Normale è quel che si è sempre fatto; le altre misure vengono dalle prove su pagine di testo e foto
 * (docs/scanner.md per le scansioni): leggera sta sotto la metà del peso e si legge ancora bene a schermo, alta regge la stampa.
 */
enum class Quality(val code: String, val side: Int, val jpeg: Int, val scanSide: Int, val scanJpeg: Int) {
    LIGHT("light", 1400, 72, 1654, 62),
    NORMAL("normal", 2000, 85, 2339, 75),
    HIGH("high", 2800, 92, 3508, 85),
}

/** Il foglio del PDF: uguale per tutte le pagine. I valori di partenza danno il PDF di sempre. */
data class SheetSetup(val fit: PageFit = PageFit.A4, val margin: Margin = Margin.NONE, val quality: Quality = Quality.NORMAL) {
    fun side(scan: Boolean) = if (scan) quality.scanSide else quality.side
    fun jpeg(scan: Boolean) = if (scan) quality.scanJpeg else quality.jpeg

    /** Dove va un'immagine di [width] × [height] punti sulla sua pagina. */
    fun place(scan: Boolean, width: Int, height: Int): PhotoPlace {
        if (fit == PageFit.A4 && margin == Margin.NONE) return if (scan) PhotoPlace.scan(width, height) else PhotoPlace.of(width, height)
        val m = margin.points
        if (fit == PageFit.A4) {
            val (pw, ph) = if (width > height) LONG to SHORT else SHORT to LONG
            // una foto piccola non si ingrandisce oltre un punto per pixel; una scansione riempie lo spazio
            val scale = min((pw - 2 * m) / width, (ph - 2 * m) / height).let { if (scan) it else min(it, 1f) }
            val w = width * scale
            val h = height * scale
            return PhotoPlace(pw, ph, (pw - w) / 2, (ph - h) / 2, w, h)
        }
        val scale = (LONG / max(width, height)).let { if (scan) it else min(it, 1f) }
        val w = width * scale
        val h = height * scale
        return PhotoPlace(w + 2 * m, h + 2 * m, m, m, w, h)
    }

    fun encoded() = "${fit.code} ${margin.code} ${quality.code}"

    companion object {
        private const val SHORT = 595.28f
        private const val LONG = 841.89f

        fun decode(text: String?): SheetSetup {
            val w = text.orEmpty().split(' ')
            return SheetSetup(
                PageFit.entries.firstOrNull { it.code == w.getOrNull(0) } ?: PageFit.A4,
                Margin.entries.firstOrNull { it.code == w.getOrNull(1) } ?: Margin.NONE,
                Quality.entries.firstOrNull { it.code == w.getOrNull(2) } ?: Quality.NORMAL,
            )
        }
    }
}
