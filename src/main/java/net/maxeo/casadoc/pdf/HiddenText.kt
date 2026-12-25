package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.ocr.OcrWord
import java.text.Normalizer
import kotlin.math.hypot

/** Il testo riconosciuto in una scansione, invisibile sotto l'immagine: si cerca, si ascolta e si copia. */
object HiddenText {
    private const val BASELINE = 0.2f

    /** [lines] ha gli angoli nei punti di un'immagine di [width] × [height], che sta in [place]. */
    fun write(out: PDPageContentStream, lines: List<OcrLine>, width: Int, height: Int, place: PhotoPlace) {
        if (lines.isEmpty()) return
        val sx = place.width / width
        val sy = place.height / height
        out.beginText()
        out.setRenderingMode(RenderingMode.NEITHER)
        for (line in lines) for (word in line.words) put(out, word, { place.x + it * sx }, { place.y + place.height - it * sy })
        out.endText()
    }

    // ogni parola va da sola al suo posto, nel verso in cui è scritta, allargata o stretta fino a coprire quella della foto
    private fun put(out: PDPageContentStream, word: OcrWord, px: (Float) -> Float, py: (Float) -> Float) {
        val text = printable(word.text)
        if (text.isEmpty()) return
        val c = word.corners
        val left = px(c[3].x)
        val bottom = py(c[3].y)
        val dx = px(c[2].x) - left
        val dy = py(c[2].y) - bottom
        val width = hypot(dx, dy)
        val height = hypot(px(c[0].x) - left, py(c[0].y) - bottom)
        val natural = PDType1Font.HELVETICA.getStringWidth(text) / 1000f
        if (width <= 0f || height <= 0f || natural <= 0f) return
        val cos = dx / width
        val sin = dy / width
        // la riga di base sta un quinto sopra il fondo del riquadro
        val up = height * BASELINE
        out.setFont(PDType1Font.HELVETICA, 1f)
        out.setTextMatrix(Matrix(cos * width / natural, sin * width / natural, -sin * height, cos * height, left - sin * up, bottom + cos * up))
        // lo spazio cade nel vuoto prima della parola dopo: chi copia non trova le parole attaccate
        out.showText("$text ")
    }

    /** Il carattere standard conosce solo le lettere dell'Europa occidentale: delle altre resta la lettera senza segni, o niente. */
    private fun printable(text: String): String = buildString {
        for (ch in text) {
            if (encodes(ch)) append(ch)
            else Normalizer.normalize(ch.toString(), Normalizer.Form.NFD).firstOrNull()?.takeIf(::encodes)?.let(::append)
        }
    }

    private fun encodes(ch: Char) = !ch.isISOControl() && runCatching { PDType1Font.HELVETICA.encode(ch.toString()) }.isSuccess
}
