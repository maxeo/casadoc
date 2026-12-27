package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.util.Matrix
import java.io.IOException

/** Che cosa c'è su una pagina: niente immagini che contano, solo foto o scansioni, oppure immagini insieme a testo, disegni o campi. */
enum class SheetKind { TEXT, PHOTO, MIXED }

/**
 * Com'è fatta una pagina di un PDF. Di una [SheetKind.PHOTO] si sa anche dove stanno le immagini, in parti della pagina come la si vede:
 * [left], [top], [right] e [bottom] da 0 a 1; [side] è quanti punti avrebbe il lato lungo della pagina con le immagini alla loro misura vera.
 */
class SheetContents(val kind: SheetKind, val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f, val side: Int = 0) {
    companion object {
        /** Le immagini più piccole di così, in parti della pagina, sono loghi e fregi. */
        private const val SMALL = 0.1f

        fun of(page: PDPage): SheetContents = Reader(page).run {
            try {
                walk(PDFStreamParser(page), page.resources?.cosObject, Matrix(), 0)
            } catch (e: IOException) {
                // una pagina che non si riesce a seguire: nel dubbio si avverte
                return SheetContents(SheetKind.MIXED)
            }
            result()
        }
    }

    private class Reader(private val page: PDPage) {
        private val crop = page.cropBox
        private var text = false
        private var drawing = false
        private var x0 = Float.MAX_VALUE
        private var y0 = Float.MAX_VALUE
        private var x1 = -Float.MAX_VALUE
        private var y1 = -Float.MAX_VALUE
        private var largest = 0f
        private var density = 0f
        private var drawn = 0

        fun result(): SheetContents {
            if (largest < SMALL) return SheetContents(SheetKind.TEXT)
            val fields = page.cosObject.array(COSName.ANNOTS)?.let { all -> (0 until all.size()).any { (all.getObject(it) as? COSDictionary)?.getCOSName(COSName.SUBTYPE)?.name != "Popup" } } == true
            if (text || drawing || fields) return SheetContents(SheetKind.MIXED)
            fun across(x: Float) = ((x - crop.lowerLeftX) / crop.width).coerceIn(0f, 1f)
            fun down(y: Float) = (1 - (y - crop.lowerLeftY) / crop.height).coerceIn(0f, 1f)
            // dai punti del foglio a come lo si vede, girato in senso orario
            val (a, b) = listOf(across(x0) to down(y1), across(x1) to down(y0)).map { (x, y) ->
                when (((page.rotation % 360) + 360) % 360) { 90 -> 1 - y to x; 180 -> 1 - x to 1 - y; 270 -> y to 1 - x; else -> x to y }
            }
            return SheetContents(SheetKind.PHOTO, minOf(a.first, b.first), minOf(a.second, b.second), maxOf(a.first, b.first), maxOf(a.second, b.second), (maxOf(crop.width, crop.height) * density).toInt())
        }

        private fun image(at: Matrix, width: Int, height: Int) {
            // un'immagine occupa sempre il quadrato da 0 a 1; transformPoint di pdfbox usa classi di Android, che sul PC non ci sono
            fun ends(row: Int) = listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f).map { (x, y) -> x * at.getValue(0, row) + y * at.getValue(1, row) + at.getValue(2, row) }
            val across = ends(0)
            val up = ends(1)
            val l = across.min().coerceIn(crop.lowerLeftX, crop.upperRightX)
            val r = across.max().coerceIn(crop.lowerLeftX, crop.upperRightX)
            val d = up.min().coerceIn(crop.lowerLeftY, crop.upperRightY)
            val u = up.max().coerceIn(crop.lowerLeftY, crop.upperRightY)
            if (r <= l || u <= d) return
            x0 = minOf(x0, l)
            x1 = maxOf(x1, r)
            y0 = minOf(y0, d)
            y1 = maxOf(y1, u)
            // le strisce di uno scanner contano insieme
            largest = (x1 - x0) * (y1 - y0) / (crop.width * crop.height)
            density = maxOf(density, width / at.scalingFactorX.coerceAtLeast(0.01f), height / at.scalingFactorY.coerceAtLeast(0.01f))
        }

        fun walk(parser: PDFStreamParser, resources: COSDictionary?, start: Matrix, depth: Int) {
            var now = start
            var mode = 0
            val saved = ArrayDeque<Pair<Matrix, Int>>()
            Drawings.read(parser) { op, args ->
                when (op) {
                    "q" -> saved.addLast(now to mode)
                    "Q" -> saved.removeLastOrNull()?.let { now = it.first; mode = it.second }
                    "cm" -> matrix(args)?.let { now = it.multiply(now) }
                    // 3 è il testo nascosto sotto una scansione, 7 quello che fa solo da contorno
                    "Tr" -> mode = (args.lastOrNull() as? COSNumber)?.intValue() ?: 0
                    "Tj", "TJ", "'", "\"" -> if (mode != 3 && mode != 7 && args.any(::written)) text = true
                    // un fondo colorato prima delle immagini ci sta sotto
                    "f", "F", "f*" -> if (largest > 0) drawing = true
                    "S", "s", "B", "B*", "b", "b*", "sh" -> drawing = true
                    "BI" -> image(now, 0, 0)
                    "Do" -> {
                        val x = resources?.dictionary(COSName.XOBJECT)?.getDictionaryObject(args.lastOrNull() as? COSName ?: return@read) as? COSStream ?: return@read
                        if (++drawn > 20_000 || depth > 12) throw IOException("troppi disegni")
                        when (x.getCOSName(COSName.SUBTYPE)) {
                            COSName.IMAGE -> image(now, x.getInt(COSName.WIDTH, 0), x.getInt(COSName.HEIGHT, 0))
                            COSName.FORM -> walk(PDFStreamParser(x), x.dictionary(COSName.RESOURCES) ?: resources, x.array(COSName.MATRIX)?.let { m -> matrix(m.toList()) }?.multiply(now) ?: now, depth + 1)
                        }
                    }
                }
            }
        }

        private fun written(x: COSBase): Boolean = when (x) {
            is COSString -> x.bytes.any { it != 32.toByte() }
            is COSArray -> x.any(::written)
            else -> false
        }

        private fun matrix(x: List<COSBase>): Matrix? {
            val n = x.map { (it as? COSNumber)?.floatValue() ?: return null }
            return if (n.size < 6) null else Matrix(n[0], n[1], n[2], n[3], n[4], n[5])
        }
    }
}
