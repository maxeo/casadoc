package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import net.maxeo.casadoc.format.isUnspaced
import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.ocr.OcrWord
import kotlin.math.hypot

/** Il testo riconosciuto in una scansione, invisibile sotto l'immagine: si cerca, si ascolta e si copia. */
object HiddenText {
    private const val BASELINE = 0.2f

    /** Quanto vuoto resta almeno fra due parole, in altezze della riga. */
    private const val GAP = 0.05f

    /** [letters] è quello nascosto del documento; [lines] ha gli angoli nei punti di un'immagine di [width] × [height], che sta in [place]. */
    fun write(out: PDPageContentStream, letters: Lettering, lines: List<OcrLine>, width: Int, height: Int, place: PhotoPlace) {
        if (lines.isEmpty()) return
        val sx = place.width / width
        val sy = place.height / height
        out.beginText()
        out.setRenderingMode(RenderingMode.NEITHER)
        for (line in lines) line.words.forEachIndexed { i, word -> put(out, letters, word, line.words.getOrNull(i + 1), { place.x + it * sx }, { place.y + place.height - it * sy }) }
        out.endText()
    }

    // ogni parola va da sola al suo posto, nel verso in cui è scritta, allargata o stretta fino a coprire quella della foto
    private fun put(out: PDPageContentStream, letters: Lettering, word: OcrWord, next: OcrWord?, px: (Float) -> Float, py: (Float) -> Float) {
        val text = word.text.filterNot(Char::isISOControl)
        if (text.isEmpty()) return
        val c = word.corners
        val left = px(c[3].x)
        val bottom = py(c[3].y)
        val dx = px(c[2].x) - left
        val dy = py(c[2].y) - bottom
        val whole = hypot(dx, dy)
        val height = hypot(px(c[0].x) - left, py(c[0].y) - bottom)
        val natural = letters.width(text)
        if (whole <= 0f || height <= 0f || natural <= 0f) return
        val cos = dx / whole
        val sin = dy / whole
        // i riquadri di due parole vicine si toccano, o si accavallano di poco: la parola si ferma prima, se no chi rilegge il PDF in ordine di posto trova lo spazio dentro quella dopo
        val room = next?.let { (px(it.corners[3].x) - left) * cos + (py(it.corners[3].y) - bottom) * sin - height * GAP }
        val width = if (room != null && room > whole / 10) minOf(whole, room) else whole
        // la riga di base sta un quinto sopra il fondo del riquadro
        val up = height * BASELINE
        out.setTextMatrix(Matrix(cos * width / natural, sin * width / natural, -sin * height, cos * height, left - sin * up, bottom + cos * up))
        // lo spazio cade nel vuoto prima della parola dopo: chi copia non trova le parole attaccate. In cinese e giapponese non ci va
        letters.show(out, if (next != null && text.last().isUnspaced && next.text.first().isUnspaced) text else "$text ", 1f)
    }
}
