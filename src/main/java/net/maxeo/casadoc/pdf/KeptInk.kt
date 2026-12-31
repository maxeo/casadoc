package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import java.util.Calendar

/**
 * Una firma che si vede sulla pagina, in ogni programma, e che CasaDoc può ancora cambiare: è un disegno a parte, coi suoi tratti annotati fra i
 * dati privati della pagina (PieceInfo). [field] è lo spazio per la firma in cui sta, null se la si è messa a mano dove [mark] dice.
 */
class KeptInk(val field: String?, val mark: Mark) {
    companion object {
        private val PIECE = COSName.getPDFName("PieceInfo")
        private val APP = COSName.getPDFName("CasaDoc")
        private val PRIVATE = COSName.getPDFName("Private")
        private val DRAWING = COSName.getPDFName("Drawing")
        private val FIELD = COSName.getPDFName("Field")
        private val BOX = COSName.getPDFName("Box")
        private val TURN = COSName.getPDFName("Turn")
        private val PEN = COSName.getPDFName("Pen")
        private val STROKES = COSName.getPDFName("Strokes")

        /** Quelle di [pdf]; se intanto la pagina è stata girata, quella firma resta com'è. */
        fun read(pdf: PDDocument): List<KeptInk> = pdf.pages.flatMapIndexed { i, page -> entries(page).mapNotNull { runCatching { read(it, page, i) }.getOrNull() } }

        private fun read(entry: COSDictionary, page: PDPage, index: Int): KeptInk? {
            if (entry.getInt(TURN) != page.rotation || entry.getDictionaryObject(DRAWING) !is COSStream) return null
            val box = numbers(entry.getDictionaryObject(BOX)).takeIf { it.size == 4 } ?: return null
            val raw = (entry.getDictionaryObject(STROKES) as COSArray).map { s -> numbers(s).let { n -> List(n.size / 2) { Spot(n[it * 2], n[it * 2 + 1]) } } }
            val signature = Signature.of(raw, entry.getFloat(PEN)) ?: return null
            return KeptInk(entry.getString(FIELD), Mark(0, index, box[0], box[1], box[2], box[3], Content.Ink(raw, signature)))
        }

        /** Disegna la firma di [mark] in modo da poterla cambiare. */
        internal fun draw(pdf: PDDocument, mark: Mark, field: String?) {
            val ink = mark.content as Content.Ink
            val signature = ink.signature ?: return
            val page = pdf.getPage(mark.page)
            val drawing = PDFormXObject(pdf).apply {
                bBox = page.cropBox
                resources = PDResources()
            }
            drawing.cosObject.createOutputStream(COSName.FLATE_DECODE).use { bytes ->
                PDPageContentStream(pdf, drawing, bytes).use { PdfEditing.ink(it, mark, signature, PdfEditing.frame(page)) }
            }
            PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true).use { it.drawForm(drawing) }
            val entry = COSDictionary().apply {
                setItem(DRAWING, drawing)
                if (field != null) setString(FIELD, field)
                setItem(BOX, array(listOf(mark.left, mark.top, mark.width, mark.height)))
                setInt(TURN, page.rotation)
                setFloat(PEN, pen(ink.raw, signature))
                setItem(STROKES, COSArray().also { all -> for (s in ink.raw) if (s.isNotEmpty()) all.add(array(s.flatMap { listOf(it.x, it.y) })) })
            }
            put(page, entries(page) + entry)
        }

        /** La penna è scritta rispetto alla firma ritagliata: qui serve con le misure dei tratti, anche per una firma che è solo una riga o un punto. */
        private fun pen(raw: List<List<Spot>>, signature: Signature): Float {
            val all = raw.flatten()
            val width = all.maxOf { it.x } - all.minOf { it.x }
            val height = all.maxOf { it.y } - all.minOf { it.y }
            val part = if (width >= height) signature.pen else signature.pen * signature.aspect
            return if (maxOf(width, height) == 0f) 1f else part * maxOf(width, height) / (1 - 2 * part)
        }

        /** Toglie dalla pagina le firme di cui [which] riconosce lo spazio. */
        internal fun erase(pdf: PDDocument, which: (String?) -> Boolean) {
            for (page in pdf.pages) {
                val (gone, kept) = entries(page).partition { which(it.getString(FIELD)) }
                if (gone.isEmpty()) continue
                for (x in gone) (x.getDictionaryObject(DRAWING) as? COSStream)?.createOutputStream()?.use { }
                put(page, kept)
            }
        }

        /** Le firme restano sulla pagina, e non si cambiano più. */
        internal fun settle(pdf: PDDocument) {
            for (page in pdf.pages) if (entries(page).isNotEmpty()) put(page, emptyList())
        }

        private fun entries(page: PDPage): List<COSDictionary> {
            val app = (page.cosObject.getDictionaryObject(PIECE) as? COSDictionary)?.getDictionaryObject(APP) as? COSDictionary
            val all = app?.getDictionaryObject(PRIVATE) as? COSArray ?: return emptyList()
            return (0 until all.size()).mapNotNull { all.getObject(it) as? COSDictionary }
        }

        private fun put(page: PDPage, all: List<COSDictionary>) {
            val piece = page.cosObject.getDictionaryObject(PIECE) as? COSDictionary ?: COSDictionary().also { page.cosObject.setItem(PIECE, it) }
            if (all.isNotEmpty()) piece.setItem(APP, COSDictionary().apply {
                setDate(COSName.LAST_MODIFIED, Calendar.getInstance())
                setItem(PRIVATE, COSArray().also { a -> all.forEach(a::add) })
            }) else {
                piece.removeItem(APP)
                if (piece.size() == 0) page.cosObject.removeItem(PIECE)
            }
        }

        private fun array(all: List<Float>) = COSArray().also { a -> for (x in all) a.add(COSFloat(x)) }

        private fun numbers(x: Any?) = (x as? COSArray)?.let { a -> List(a.size()) { (a.getObject(it) as COSNumber).floatValue() } }.orEmpty()
    }
}
