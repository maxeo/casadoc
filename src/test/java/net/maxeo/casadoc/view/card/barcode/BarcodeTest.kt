package net.maxeo.casadoc.view.card.barcode

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.common.HybridBinarizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

/** I codici disegnati si rileggono con ZXing, come farebbe un lettore vero che li guarda. */
class BarcodeTest {
    private companion object {
        // quanti byte stanno, con la correzione M, in ognuna delle 40 versioni
        val QR_LENGTHS = listOf(14, 26, 42, 62, 84, 106, 122, 152, 180, 213, 251, 287, 331, 362, 412, 450, 504, 560, 624, 666, 711, 779, 857, 911, 997, 1059, 1125, 1190, 1264, 1370, 1452, 1538, 1628, 1722, 1809, 1911, 1989, 2099, 2213, 2331)
    }

    private class Picture(private val rows: Array<ByteArray>) : LuminanceSource(rows[0].size, rows.size) {
        override fun getRow(y: Int, row: ByteArray?) = rows[y].copyInto(row?.takeIf { it.size >= width } ?: ByteArray(width))

        override fun getMatrix() = ByteArray(width * height).also { all -> rows.forEachIndexed { y, r -> r.copyInto(all, y * width) } }
    }

    // si rilegge l'SVG, non i quadretti: così si prova quello che si vede davvero
    private fun read(code: Barcode, format: BarcodeFormat, data: ByteArray, scale: Int = 3, pure: Boolean = false): String {
        val svg = code.svg(data)!!
        val (width, height) = Regex("viewBox=\"0 0 (\\d+) (\\d+)\"").find(svg)!!.destructured.toList().map { it.toInt() }
        val rows = Array(height * scale) { ByteArray(width * scale) { -1 } }
        for (m in Regex("M(\\d+) (\\d+)h(\\d+)v(\\d+)h-").findAll(svg)) {
            val (x, y, w, h) = m.groupValues.drop(1).map { it.toInt() * scale }
            for (j in y until y + h) rows[j].fill(0, x, x + w)
        }
        val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(format), DecodeHintType.CHARACTER_SET to "ISO-8859-1", DecodeHintType.TRY_HARDER to true) + if (pure) mapOf(DecodeHintType.PURE_BARCODE to true) else emptyMap()
        return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(Picture(rows))), hints).text
    }

    private fun check(code: Barcode, format: BarcodeFormat, lengths: Iterable<Int>, pure: Boolean = false, scale: Int = 3) {
        val random = Random(3)
        for (n in lengths) {
            val text = String(CharArray(n) { (32 + random.nextInt(95)).toChar() })
            val seen = runCatching { read(code, format, text.toByteArray(Charsets.ISO_8859_1), scale, pure) }.getOrElse { "$it" }
            assertEquals("$code di $n caratteri", text, seen)
        }
    }

    private val boarding = "M1BIANCHI/ADA         EABC123 RMIMXPXX 0042 358Y012A0001 100"

    @Test fun boardingPass() {
        for ((code, format) in listOf(Barcode.QR to BarcodeFormat.QR_CODE, Barcode.AZTEC to BarcodeFormat.AZTEC, Barcode.PDF417 to BarcodeFormat.PDF_417, Barcode.CODE128 to BarcodeFormat.CODE_128)) assertEquals(boarding, read(code, format, boarding.toByteArray()))
    }

    // le misure dei biglietti veri, cercando il codice nell'immagine come fa una fotocamera
    @Test fun qr() = check(Barcode.QR, BarcodeFormat.QR_CODE, QR_LENGTHS.filter { it <= 700 })

    // tutte le 40 versioni, quadretto per quadretto: nei codici enormi pieni di caratteri a caso ZXing non sempre trova gli angoli
    @Test fun qrVersions() = check(Barcode.QR, BarcodeFormat.QR_CODE, QR_LENGTHS, pure = true)

    @Test fun aztec() = check(Barcode.AZTEC, BarcodeFormat.AZTEC, listOf(1, 2, 5, 10, 20, 31, 32, 40, 53, 60, 75, 90, 120, 160, 200, 260, 330, 420, 520, 640, 780, 900, 1050, 1200, 1350))

    @Test fun aztecSpecial() {
        // zeri e uni di fila, dove si infilano i bit contrari
        for (b in listOf(0x01, 0xff, 0x80, 0x7f)) String(CharArray(70) { b.toChar() }).let { assertEquals(it, read(Barcode.AZTEC, BarcodeFormat.AZTEC, it.toByteArray(Charsets.ISO_8859_1))) }
    }

    @Test fun pdf417() = check(Barcode.PDF417, BarcodeFormat.PDF_417, listOf(1, 5, 6, 7, 12, 30, 60, 100, 160, 300, 500, 700))

    @Test fun code128() {
        check(Barcode.CODE128, BarcodeFormat.CODE_128, listOf(1, 2, 7, 20, 40))
        for (x in listOf("12", "123", "1234", "12345", "AB123456CD", "0012345678905", "A1234567", "99999999Z")) assertEquals(x, read(Barcode.CODE128, BarcodeFormat.CODE_128, x.toByteArray()))
    }

    // coi quadretti di tre punti ZXing non sempre trova i più piccoli
    @Test fun dataMatrix() = check(Barcode.DATA_MATRIX, BarcodeFormat.DATA_MATRIX, listOf(1, 2, 3, 5, 8, 13, 20, 33, 50, 80, 130, 200, 400, 800, 1200), scale = 8)

    @Test fun tooMuch() {
        assertNull(Barcode.DATA_MATRIX.svg(ByteArray(4000) { 65 }))
        assertNull(Barcode.QR.svg(ByteArray(2332)))
        assertNull(Barcode.AZTEC.svg(ByteArray(4000)))
        assertNull(Barcode.PDF417.svg(ByteArray(3000)))
        assertNull(Barcode.CODE128.svg("perché".toByteArray()))
        assertNull(Barcode.QR.svg(ByteArray(0)))
    }
}
