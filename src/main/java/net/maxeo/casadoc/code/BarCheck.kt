package net.maxeo.casadoc.code

import com.google.zxing.ReaderException
import com.google.zxing.ResultPoint
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.oned.Code128Reader
import com.google.zxing.oned.Code39Reader
import com.google.zxing.oned.EAN13Reader
import com.google.zxing.oned.EAN8Reader
import com.google.zxing.oned.ITFReader
import com.google.zxing.oned.OneDReader
import com.google.zxing.oned.UPCAReader
import com.google.zxing.oned.UPCEReader
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * ZXing legge un codice a barre da una riga sola, e una riga presa in mezzo a un altro codice, o in un punto rovinato, a volte «è» un
 * codice che non esiste. Un codice vero ha barre alte: lo stesso si legge anche un poco sopra e un poco sotto.
 */
internal object BarCheck {
    // di quanto ci si sposta, in parti della lunghezza del codice
    private val SHIFTS = floatArrayOf(-.05f, -.03f, -.015f, .015f, .03f, .05f)

    private fun reader(format: CodeFormat): OneDReader? = when (format) {
        CodeFormat.EAN13 -> EAN13Reader()
        CodeFormat.EAN8 -> EAN8Reader()
        CodeFormat.UPCA -> UPCAReader()
        CodeFormat.UPCE -> UPCEReader()
        CodeFormat.CODE39 -> Code39Reader()
        CodeFormat.ITF -> ITFReader()
        CodeFormat.CODE128 -> Code128Reader()
        else -> null
    }

    /** Falso se il codice a barre letto fra [points] non si ritrova sulle righe vicine. */
    fun holds(image: Gray, format: CodeFormat, text: String, points: List<ResultPoint>): Boolean {
        // lo standard vuole l'UPC-E solo con lo zero davanti: ZXing accetta anche l'uno, ed è da lì che inventa
        if (format == CodeFormat.UPCE && !text.startsWith('0')) return false
        val reader = reader(format) ?: return true
        if (points.size < 2) return true
        val from = points[0]
        val to = points[1]
        val dx = to.x - from.x
        val dy = to.y - from.y
        val length = hypot(dx, dy)
        if (length < 8) return true
        val again = SHIFTS.count { shift ->
            // la riga spostata di lato, un quinto più lunga da ogni parte per il bordo bianco
            val x = from.x - dy * shift - dx * .2f
            val y = from.y + dx * shift - dy * .2f
            val count = ceil(length * 1.4f).toInt()
            val row = ByteArray(count) {
                val t = it * 1.4f / count
                // la media di tre punti lungo la barra toglie il disturbo di una foto al buio
                val across = (-1..1).sumOf { side -> between(image, x + dx * t - side * dy / length, y + dy * t + side * dx / length).toInt() and 0xff }
                (across / 3).toByte()
            }
            reads(reader, row, text) || reads(reader, row.reversedArray(), text)
        }
        // con la cifra di controllo ne bastano meno, e con quella lunga di Code 128 una
        return again >= if (format.weak) 4 else if (format == CodeFormat.CODE128) 1 else 3
    }

    // il grigio fra quattro punti, così una riga un poco storta non si sgrana; fuori dall'immagine è bianco
    private fun between(image: Gray, x: Float, y: Float): Byte {
        if (x < 0 || y < 0 || x > image.width - 1 || y > image.height - 1) return -1
        val left = x.toInt()
        val top = y.toInt()
        val right = minOf(left + 1, image.width - 1)
        val bottom = minOf(top + 1, image.height - 1)
        val upper = image.at(left, top) * (1 - x + left) + image.at(right, top) * (x - left)
        val lower = image.at(left, bottom) * (1 - x + left) + image.at(right, bottom) * (x - left)
        return (upper * (1 - y + top) + lower * (y - top)).toInt().toByte()
    }

    private fun reads(reader: OneDReader, row: ByteArray, text: String): Boolean = try {
        val bits = GlobalHistogramBinarizer(CodeReader.source(Gray(row.size, 1, row))).getBlackRow(0, null)
        reader.decodeRow(0, bits, emptyMap<com.google.zxing.DecodeHintType, Any>()).text == text
    } catch (e: ReaderException) {
        false
    }
}
