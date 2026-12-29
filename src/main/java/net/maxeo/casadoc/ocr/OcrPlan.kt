package net.maxeo.casadoc.ocr

import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.PdfText
import kotlin.math.max
import kotlin.math.sqrt

/** Quali pagine riconoscere, in che ordine e a che misura. */
object OcrPlan {
    /** Le pagine di un PDF senza testo proprio: solo queste passano dal riconoscimento. Quelle non lette non lo sono: potrebbero averne. */
    fun missing(pages: List<PageText>): List<Int> = pages.indices.filter { pages[it].read && pages[it].text.isBlank() }

    /** Prima quella che si guarda e le successive, poi quelle prima. */
    fun queue(missing: Collection<Int>, from: Int): List<Int> = missing.sorted().partition { it >= from }.let { (next, before) -> next + before }

    /** Il PDF col testo riconosciuto al posto delle pagine che non ne avevano, o di tutte quelle dove se ne è trovato se [whole]; le altre, e quelle non lette, restano come sono. */
    fun merge(own: PdfText, found: Map<Int, PageText>, whole: Boolean = false): PdfText = if (found.isEmpty()) own else
        PdfText(own.pages.mapIndexed { i, p -> if (!p.read) p else if (p.text.isBlank() || whole && !found[i]?.text.isNullOrBlank()) found[i] ?: p else p }, own.title, own.author, own.program, own.created, own.window)

    /** Il lato lungo in punti dell'immagine di una pagina di [width] × [height] settantaduesimi di pollice: 200 punti per pollice, entro [MAX_PIXELS]. */
    fun side(width: Int, height: Int): Int = (max(width, height) * scale(width, height, 200f / 72f)).toInt().coerceIn(MIN_SIDE, MAX_SIDE)

    /** Di quanto ingrandire [width] × [height] senza passare [MAX_PIXELS], al più [wanted] volte. */
    fun scale(width: Int, height: Int, wanted: Float = 1f): Float = minOf(wanted, sqrt(MAX_PIXELS / (width.toFloat() * height)))

    /** Un A4 a 200 punti per pollice ne ha 3,9 milioni; ognuno occupa quattro byte. */
    const val MAX_PIXELS = 8_000_000f

    /** Il riconoscitore non accetta immagini con un lato più corto di così. */
    const val MIN_SIDE = 32
    private const val MAX_SIDE = 8000
}
