package net.maxeo.casadoc.view.card.barcode

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.Writer
import com.google.zxing.WriterException
import com.google.zxing.datamatrix.DataMatrixWriter
import com.google.zxing.datamatrix.encoder.SymbolShapeHint
import com.google.zxing.oned.ITFWriter
import com.google.zxing.oned.UPCEWriter

/** I codici che scrive la stessa libreria che li legge (code/CodeReader). */
internal object OtherCodes {
    /** ISO 16022, quadrato; tiene i caratteri ISO-8859-1. */
    fun dataMatrix(data: ByteArray) = written(DataMatrixWriter(), BarcodeFormat.DATA_MATRIX, String(data, Charsets.ISO_8859_1), mapOf(EncodeHintType.DATA_MATRIX_SHAPE to SymbolShapeHint.FORCE_SQUARE))

    /** ISO 16390: le cifre vanno a coppie; con meno di sei i lettori lo scambiano per altro. */
    fun itf(data: ByteArray) = digits(data)?.takeIf { it.length >= 6 && it.length % 2 == 0 }?.let { written(ITFWriter(), BarcodeFormat.ITF, it) }

    /** Il numero intero: 0 o 1, sei cifre e quella di controllo. */
    fun upcE(data: ByteArray) = digits(data)?.takeIf { it.length == 8 }?.let { written(UPCEWriter(), BarcodeFormat.UPC_E, it) }

    private fun digits(data: ByteArray) = String(data, Charsets.US_ASCII).takeIf { t -> t.all { it in '0'..'9' } }

    // senza bordi: li mette Barcode. Quello che non ci sta la libreria lo dice con un'eccezione
    private fun written(writer: Writer, format: BarcodeFormat, text: String, hints: Map<EncodeHintType, Any> = emptyMap()): Modules? {
        val flat = format != BarcodeFormat.DATA_MATRIX
        val m = try {
            writer.encode(text, format, 0, 0, if (flat) hints + (EncodeHintType.MARGIN to 0) else hints)
        } catch (e: IllegalArgumentException) {
            return null
        } catch (e: WriterException) {
            return null
        }
        return Modules(m.width, if (flat) 1 else m.height).also { for (y in 0 until it.height) for (x in 0 until it.width) it[x, y] = m.get(x, y) }
    }
}
