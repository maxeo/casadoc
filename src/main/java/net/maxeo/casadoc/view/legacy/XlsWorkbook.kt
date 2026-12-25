package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u32
import net.maxeo.casadoc.view.cfb.u8
import net.maxeo.casadoc.view.excel.ExcelColors
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.format.NumberFormat
import java.io.InputStream
import java.nio.charset.Charset

/** Un foglio dell'elenco: [type] è 0 per le celle, 2 per un grafico. */
internal class XlsSheetEntry(val name: String, val start: Long, val hidden: Boolean, val type: Int)

/** La prima parte di un file BIFF: elenco dei fogli, testi, stili. [stream] riapre il flusso dall'inizio. */
internal class XlsWorkbook(private val stream: () -> InputStream) {
    val sheets = ArrayList<XlsSheetEntry>()
    var strings = emptyList<String>()
        private set
    var date1904 = false
        private set

    /** Da Excel 97 in poi; prima i testi hanno un byte a carattere. */
    val biff8: Boolean
    var charset: Charset = Charsets.ISO_8859_1
        private set
    private var filePass: ByteArray? = null

    private class Font(val bold: Boolean, val italic: Boolean, val underline: Boolean, val strike: Boolean, val size: Double, val color: Int)

    private val fonts = ArrayList<Font>()
    private val formats = HashMap<Int, String>()
    private val palette = HashMap<Int, String>()
    private val looks = ArrayList<ByteArray>()

    /** I colori precisi che Excel aggiunge da 2007, oltre a quelli della tavolozza: riempimento (4, 5) e testo (13) di uno stile. */
    private val exact = HashMap<Pair<Int, Int>, String>()

    init {
        charset = charset("windows-1252")
        records(0).use { r ->
            if (!r.next() || r.id != XlsRecords.BOF) throw UnreadableException(tr(R.string.office_excel_too_old_or_damaged))
            biff8 = r.data.u16(0) == 0x600
            // i fogli fatti a mano da certi programmi non hanno la parte iniziale: comincia subito l'unico foglio
            if (r.data.u16(2) != GLOBALS) sheets += XlsSheetEntry(tr(R.string.office_first_sheet), 0, false, 0)
            else while (r.next() && r.id != XlsRecords.EOF) read(r)
        }
        if (sheets.isEmpty()) throw UnreadableException(tr(R.string.office_no_sheets))
    }

    val styles: List<CellStyle> = looks.mapIndexed(::style).ifEmpty { listOf(CellStyle.DEFAULT) }

    fun records(start: Long) = stream().let { s ->
        try {
            XlsRecords(s, start, filePass?.let(XlsCipher::of))
        } catch (e: Throwable) {
            s.close()
            throw e
        }
    }

    private fun read(r: XlsRecords) {
        val b = r.data
        when (r.id) {
            XlsRecords.FILEPASS -> {
                r.cipher = XlsCipher.of(b)
                filePass = b
            }
            XlsRecords.CODEPAGE -> charset = codePage(b.u16(0))
            XlsRecords.DATEMODE -> date1904 = b.u16(0) == 1
            XlsRecords.BOUNDSHEET -> sheets += XlsSheetEntry(XlsText(r, biff8, charset, 6).text(true), b.u32(0), b.u8(4) and 3 != 0, b.u8(5))
            XlsRecords.FORMAT -> XlsText(r, biff8, charset, 2).text(!biff8).let { formats[b.u16(0)] = it }
            XlsRecords.FONT -> fonts += Font(b.u16(6) >= 600, b.u16(2) and 2 != 0, b.u8(10) != 0, b.u16(2) and 8 != 0, b.u16(0) / 20.0, b.u16(4))
            XlsRecords.PALETTE -> for (i in 0 until minOf(b.u16(0), 56)) palette[8 + i] = "#%02X%02X%02X".format(b.u8(2 + i * 4), b.u8(3 + i * 4), b.u8(4 + i * 4))
            XlsRecords.XF -> looks += b
            XlsRecords.XFEXT -> readColors(b)
            XlsRecords.SST -> {
                val count = b.i32(4)
                val text = XlsText(r, true, charset, 8)
                val all = ArrayList<String>(count.coerceIn(0, 100_000))
                // il numero può mentire: ci si ferma dove finiscono i testi
                try {
                    while (all.size < count) all += text.text()
                } catch (_: UnreadableException) {
                }
                strings = all
            }
        }
    }

    private fun readColors(b: ByteArray) {
        var at = 20
        repeat(b.u16(18)) {
            if (at + 12 > b.size) return
            // 2 vuol dire un colore scritto per esteso; quelli del tema restano come nella tavolozza
            if (b.u16(at + 4) == 2) exact[b.u16(14) to b.u16(at)] = "#%02X%02X%02X".format(b.u8(at + 8), b.u8(at + 9), b.u8(at + 10))
            at += maxOf(4, b.u16(at + 2))
        }
    }

    private fun codePage(number: Int): Charset {
        val name = when (number) {
            1200 -> "UTF-16LE"
            10000, 32768 -> "x-MacRoman"
            in 1250..1258, 874 -> "windows-$number"
            else -> "IBM$number"
        }
        return runCatching { charset(name) }.getOrDefault(charset("windows-1252"))
    }

    // ---------------------------------------------------------------- stili

    private fun color(index: Int): String? = when (index) {
        in 0..63 -> palette[index] ?: COLORS.resolve { if (it == "indexed") "$index" else null }
        else -> null
    }

    private fun border(line: Int, color: Int) = LINES.getOrNull(line)?.let { "$it ${color(color) ?: "#000000"}" }

    private fun style(index: Int, b: ByteArray): CellStyle {
        // il quinto carattere non esiste: dopo il quarto i numeri saltano di uno
        val font = b.u16(0).let { fonts.getOrNull(if (it > 4) it - 1 else it) }
        val format = b.u16(2)
        // riempimento pieno: dei motivi a righe si prende il colore di sotto
        val pattern: Int
        val fore: Int
        val back: Int
        val borders: List<String?>
        if (biff8) {
            if (b.size < 20) return CellStyle.DEFAULT
            val sides = b.i32(10)
            val more = b.i32(14)
            pattern = more ushr 26
            fore = b.u16(18) and 0x7f
            back = b.u16(18) shr 7 and 0x7f
            borders = listOf(
                border(sides and 15, sides shr 16 and 0x7f), border(sides shr 4 and 15, sides shr 23 and 0x7f),
                border(sides shr 8 and 15, more and 0x7f), border(sides shr 12 and 15, more shr 7 and 0x7f),
            )
        } else {
            if (b.size < 16) return CellStyle.DEFAULT
            val low = b.u16(10)
            val high = b.u16(12)
            pattern = low and 0x3f
            fore = b.u16(8) and 0x7f
            back = b.u16(8) shr 7 and 0x7f
            borders = listOf(
                border(high shr 3 and 7, b.u16(14) and 0x7f), border(high shr 6 and 7, b.u16(14) shr 7 and 0x7f),
                border(high and 7, high shr 9 and 0x7f), border(low shr 6 and 7, low shr 9 and 0x7f),
            )
        }
        val alignment = b.u8(6)
        return CellStyle(
            numberFormat = formats[format] ?: NumberFormat.builtIn(format) ?: CellStyle.GENERAL,
            bold = font?.bold == true, italic = font?.italic == true, underline = font?.underline == true, strike = font?.strike == true,
            fontSize = font?.size?.takeIf { it in 1.0..409.0 && it != USUAL_SIZE },
            fontColor = exact[index to 13] ?: font?.let { color(it.color) }?.takeIf { it != "#000000" },
            fillColor = when (pattern) {
                0 -> null
                1 -> exact[index to 4] ?: color(fore)
                else -> exact[index to 5] ?: color(back)
            },
            horizontalAlign = when (alignment and 7) {
                1 -> "left"
                2, 6 -> "center"
                3 -> "right"
                5, 7 -> "justify"
                else -> null
            },
            verticalAlign = when (alignment shr 4 and 7) {
                0 -> "top"
                1 -> "middle"
                else -> "bottom"
            },
            wrap = alignment and 8 != 0,
            indent = if (biff8) b.u8(8) and 15 else 0,
            borderLeft = borders[0], borderRight = borders[1], borderTop = borders[2], borderBottom = borders[3],
        )
    }

    private companion object {
        const val GLOBALS = 5
        const val USUAL_SIZE = 11.0
        val COLORS = ExcelColors(null)

        /** Le linee dei bordi nell'ordine dei loro numeri. */
        val LINES = listOf(
            null, "1px solid", "2px solid", "1px dashed", "1px dotted", "3px solid", "3px double", "1px dotted", "2px dashed", "1px dashed", "2px dashed", "1px dashed", "2px dashed", "2px dashed",
        )
    }
}
