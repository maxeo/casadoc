package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8

/** Delle modifiche di formato scritte da [from] a [to] in [data], che valgono fino al byte [end] del file. */
internal class DocChanges(val data: ByteArray, val from: Int, val to: Int, val end: Int, val style: Int = 0)

/**
 * I formati diretti del testo e dei paragrafi. Stanno in pagine da 512 byte del flusso principale (FKP), e valgono per i byte del file,
 * non per i caratteri: prima si trova la pagina, poi l'intervallo.
 */
internal class DocFormats(private val file: DocFile) {
    private val runs = file.positions(RUNS, 4)
    private val paragraphs = file.positions(PARAGRAPHS, 4)

    /** Il formato del testo al byte [offset]; null se non ne ha uno suo. */
    fun run(offset: Int): DocChanges? {
        val page = page(runs, offset) ?: return null
        val i = interval(page, offset) ?: return null
        val count = file.main.u8(page + 511)
        val end = file.main.i32(page + (i + 1) * 4)
        val at = page + file.main.u8(page + (count + 1) * 4 + i) * 2
        if (at == page) return DocChanges(file.main, 0, 0, end)
        return DocChanges(file.main, at + 1, limit(page, at + 1 + file.main.u8(at)), end)
    }

    fun paragraph(offset: Int): DocChanges? {
        val page = page(paragraphs, offset) ?: return null
        val i = interval(page, offset) ?: return null
        val main = file.main
        val end = main.i32(page + (i + 1) * 4)
        val at = page + main.u8(page + (main.u8(page + 511) + 1) * 4 + i * 13) * 2
        if (at == page || at + 2 > page + 511) return DocChanges(main, 0, 0, end)
        // la lunghezza è in coppie di byte; zero vuol dire che sta nel byte dopo
        val short = main.u8(at)
        val from = if (short == 0) at + 2 else at + 1
        val to = limit(page, if (short == 0) from + main.u8(at + 1) * 2 else from + short * 2 - 1)
        if (from + 2 > to) return DocChanges(main, 0, 0, end)
        return huge(main, from + 2, to, end, main.u16(from)) ?: DocChanges(main, from + 2, to, end, main.u16(from))
    }

    // quando sono troppe le modifiche stanno nel flusso Data
    private fun huge(main: ByteArray, from: Int, to: Int, end: Int, style: Int): DocChanges? {
        DocSprm.each(main, from, to) { s ->
            if (s.code == 0x6646 || s.code == 0x6645) return file.changes(s.int)?.let { DocChanges(it, 0, it.size, end, style) }
        }
        return null
    }

    private fun limit(page: Int, to: Int) = minOf(to, page + 511)

    private fun page(table: DocPositions?, offset: Int): Int? {
        val i = table?.find(offset)?.takeIf { it >= 0 } ?: return null
        val page = (table.data.i32(table.at(i)) and 0x3FFFFF) * 512
        return page.takeIf { it > 0 && it + 512 <= file.main.size }
    }

    private fun interval(page: Int, offset: Int): Int? {
        val count = file.main.u8(page + 511)
        // la pagina intera è di 512 byte: di più intervalli non ce ne stanno
        if (count == 0 || (count + 1) * 4 > 511) return null
        for (i in 0 until count) if (offset < file.main.i32(page + (i + 1) * 4)) return i.takeIf { offset >= file.main.i32(page + it * 4) }
        return null
    }

    private companion object {
        const val RUNS = 12
        const val PARAGRAPHS = 13
    }
}
