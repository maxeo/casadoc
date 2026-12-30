package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.sheet.SheetBuilder
import net.maxeo.casadoc.view.sheet.SheetFinder
import net.maxeo.casadoc.view.sheet.SheetGeometry
import net.maxeo.casadoc.view.sheet.SheetSearch
import net.maxeo.casadoc.view.sheet.ShownCells
import net.maxeo.casadoc.view.sheet.TextMatcher
import net.maxeo.casadoc.view.sheet.Workbook
import net.maxeo.casadoc.view.sheet.formula.Calculator
import java.io.FilterInputStream
import java.io.InputStream

/**
 * La ricerca in una cartella con fogli divisi. Ha un pacchetto suo, perché gira mentre si guarda il foglio aperto. Un foglio diviso si
 * legge una volta sola dall'inizio alla fine, contando le celle man mano e senza tenerle: ogni parte si sa appena la si è passata.
 */
internal class ExcelSearch(
    private val names: List<String>,
    private val entries: List<ExcelPackage.Entry>,
    private val date1904: Boolean,
    private val open: (OfficePackage) -> ExcelPackage,
    private val file: Content,
) : SheetFinder {
    private class Stopped : RuntimeException(null, null, false, false)

    override fun find(query: String, from: Int, stopped: () -> Boolean, found: (sheet: Int, count: Int) -> Unit) {
        OfficePackage.open(file).use { pack ->
            val excel = open(pack).also { it.date1904 = date1904 }
            val matcher = TextMatcher(query)
            val book = Workbook(names, date1904) { excel.read(entries[it]) }
            val calculator = Calculator(book)
            val cells = ShownCells(date1904, calculator::result)
            val surrogates by lazy(LazyThreadSafetyMode.NONE) { if (excel.strings != null) null else surrogates(excel, query, matcher, stopped) }
            // i fogli nell'ordine del giro che comincia da quello aperto; le parti di un foglio diviso si leggono insieme
            val sheets = entries.indices.groupBy { entries[it].part }.values.toList()
            val first = sheets.indexOfFirst { from in it }
            for (k in sheets.indices) {
                if (stopped()) return
                val parts = sheets[(first + k) % sheets.size]
                val entry = entries[parts.first()]
                if (entry.cut != null) {
                    split(excel, parts, matcher, { surrogates }, stopped, found)
                    continue
                }
                val index = parts.first()
                var total = 0
                try {
                    val sheet = book.sheet(index)
                    cells.each(sheet, SheetGeometry(sheet), index) { _, _, text -> total += matcher.offsets(text).size }
                } catch (e: UnreadableException) {
                    // il foglio aprendolo dirà che è rovinato: qui non ha risultati
                }
                found(index, minOf(total, SheetSearch.MAX_HITS))
            }
        }
    }

    private fun split(
        excel: ExcelPackage, parts: List<Int>, matcher: TextMatcher, surrogates: () -> ((Int) -> String)?,
        stopped: () -> Boolean, found: (sheet: Int, count: Int) -> Unit,
    ) {
        val cut = entries[parts.first()].cut!!
        val part = entries[parts.first()].part
        val builder = SheetBuilder(excel.styles.cells)
        val header = excel.repeatsHeader(cut, excel.tables(part))
        // in un pezzo le formule senza risultato sono vuote: si chiede una volta che cosa ne fa il calcolo
        val nothing = Calculator(Workbook(listOf("")) { SheetBuilder().apply { formula(1, 1, "") }.build() }).result(0, 1, 1)
        val cells = ShownCells(date1904) { _, _, _ -> nothing }
        val totals = IntArray(parts.size)
        var title = 0
        var current = 0

        fun publish(n: Int) = found(parts[n], minOf(totals[n] + if (header && n > 0) title else 0, SheetSearch.MAX_HITS))

        fun count() {
            if (stopped()) throw Stopped()
            if (excel.strings == null) surrogates()?.let { text -> builder.resolveShared(text) }
            val sheet = builder.build()
            cells.each(sheet, SheetGeometry(sheet), 0) { row, _, text ->
                val n = matcher.offsets(text).size
                var at = current
                while (at + 1 < parts.size && row >= cut.pieces[at + 1].first) at++
                while (at > 0 && row < cut.pieces[at].first) at--
                while (current < at) publish(current++)
                totals[at] += n
                if (row == 1) title += n
            }
            builder.clearCells()
        }

        val input = object : FilterInputStream(excel.pack.open(part)!!) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (stopped()) throw Stopped()
                return super.read(b, off, len)
            }
        }
        try {
            ExcelSheetHandler(builder, excel.strings, excel.styles, date1904, Int.MAX_VALUE, null, 0, 0, { null }, ::count).read(input)
        } catch (e: Stopped) {
            return
        } catch (e: UnreadableException) {
            // di un file tagliato a metà vale quello che c'è, come nelle parti
            if (cut.tail >= 0) throw e
        }
        count()
        // tutte di nuovo: un file con le righe in disordine aggiunge anche a parti già date
        for (n in parts.indices) publish(n)
    }

    /**
     * Con tantissimi testi condivisi non si tengono: di ognuno si ricorda solo quante volte contiene quello che si cerca, e al suo posto
     * si mette il testo cercato ripetuto altrettante volte.
     */
    private fun surrogates(excel: ExcelPackage, query: String, matcher: TextMatcher, stopped: () -> Boolean): (Int) -> String {
        var counts = ShortArray(1 shl 16)
        excel.stringsPart?.let(excel.pack::open)?.use { input ->
            readStrings(input, MAX_TEXTS, { true }) { n, text ->
                if (n and 0xFFF == 0 && stopped()) throw Stopped()
                val count = matcher.offsets(text).size
                if (count == 0) return@readStrings
                if (n >= counts.size) counts = counts.copyOf(maxOf(n + 1, counts.size * 2))
                counts[n] = minOf(count, Short.MAX_VALUE.toInt()).toShort()
            }
        }
        val repeated = HashMap<Int, String>()
        return { n -> counts.getOrElse(n) { 0 }.toInt().let { k -> if (k == 0) "" else repeated.getOrPut(k) { query.repeat(k) } } }
    }

    private companion object {
        const val MAX_TEXTS = 50_000_000
    }
}
