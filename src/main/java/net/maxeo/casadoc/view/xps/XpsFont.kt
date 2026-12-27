package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.book.startsWith
import net.maxeo.casadoc.view.book.u16
import net.maxeo.casadoc.view.book.u32
import java.io.ByteArrayOutputStream

/**
 * Un carattere TrueType o OpenType. XPS indica i disegni delle lettere per numero, cosa che una pagina web non sa fare: [web] ne dà
 * una copia dove ogni disegno ha anche un codice suo nell'area privata (da [PRIVATE] in su), e con le sole tabelle che servono,
 * perché i caratteri ridotti delle stampanti virtuali sono spesso incompleti e i browser li rifiutano.
 */
internal class XpsFont(private val b: ByteArray) {
    private class Table(val at: Int, val size: Int)

    private val tables = HashMap<String, Table>()
    private val start = if (b.startsWith("ttcf")) b.u32(12).toInt() else 0
    private val codes = HashMap<Int, Int>()

    // tabelle rovinate possono dire gli stessi caratteri migliaia di volte
    private var tries = 0

    val glyphs: Int
    private val unitsPerEm: Int
    private val ascender: Int
    private val descender: Int
    private val metrics: Int

    init {
        if (!isFont(b)) throw broken()
        for (i in 0 until b.u16(start + 4)) {
            val at = start + 12 + i * 16
            if (at + 16 > b.size) break
            val table = Table(b.u32(at + 8).toInt(), b.u32(at + 12).toInt())
            if (table.at >= 0 && table.size >= 0 && table.at.toLong() + table.size <= b.size) tables[String(b, at, 4, Charsets.ISO_8859_1)] = table
        }
        for (needed in listOf("head", "hhea", "hmtx", "maxp")) if (needed !in tables) throw broken()
        if ("glyf" !in tables && "CFF " !in tables) throw broken()
        glyphs = b.u16(at("maxp") + 4)
        unitsPerEm = b.u16(at("head") + 18).takeIf { it in 16..16384 } ?: throw broken()
        ascender = b.u16(at("hhea") + 4).toShort().toInt()
        descender = b.u16(at("hhea") + 6).toShort().toInt()
        metrics = b.u16(at("hhea") + 34)
        if (metrics == 0 || glyphs == 0) throw broken()
        readCodes()
    }

    private fun at(table: String) = tables.getValue(table).at

    /** Il numero del disegno di un carattere; 0 se non c'è. */
    fun glyph(code: Int): Int = codes[code] ?: codes[0xF000 + code] ?: 0

    /** La larghezza di un disegno rispetto alla grandezza del carattere. */
    fun advance(glyph: Int): Double = b.u16(at("hmtx") + minOf(glyph, metrics - 1) * 4).toDouble() / unitsPerEm

    val ascent get() = ascender.toDouble() / unitsPerEm
    val descent get() = -descender.toDouble() / unitsPerEm

    // ---------------------------------------------------------------- da carattere a disegno

    private fun readCodes() {
        val cmap = tables["cmap"] ?: return
        val subtables = (0 until minOf(b.u16(cmap.at + 2), 50)).map { cmap.at + 4 + it * 8 }
        // prima le tabelle Unicode complete, poi quelle a 16 bit, poi il resto
        val order = subtables.sortedBy { at -> listOf(3 to 10, 0 to 4, 3 to 1, 0 to 3, 3 to 0, 1 to 0).indexOf(b.u16(at) to b.u16(at + 2)).let { if (it < 0) 9 else it } }
        for (at in order) {
            val t = cmap.at + b.u32(at + 4).toInt()
            when (b.u16(t)) {
                0 -> for (c in 0 until 256) put(c, if (t + 6 + c < b.size) b[t + 6 + c].toInt() and 0xFF else 0)
                4 -> format4(t)
                6 -> for (i in 0 until b.u16(t + 8)) put(b.u16(t + 6) + i, b.u16(t + 10 + i * 2))
                12 -> format12(t)
            }
            if (codes.isNotEmpty()) return
        }
    }

    private fun put(code: Int, glyph: Int) {
        tries++
        if (glyph in 1 until glyphs) codes.putIfAbsent(code, glyph)
    }

    private fun format4(t: Int) {
        val count = b.u16(t + 6) / 2
        for (s in 0 until count) {
            val end = b.u16(t + 14 + s * 2)
            val from = b.u16(t + 16 + (count + s) * 2)
            val delta = b.u16(t + 16 + (2 * count + s) * 2)
            val rangeAt = t + 16 + (3 * count + s) * 2
            val range = b.u16(rangeAt)
            if (tries > MAX_TRIES) return
            if (from > end) continue
            for (c in from..minOf(end, 0xFFFE)) {
                val g = if (range == 0) c + delta else b.u16(rangeAt + range + (c - from) * 2).let { if (it == 0) 0 else it + delta }
                put(c, g and 0xFFFF)
            }
        }
    }

    private fun format12(t: Int) {
        for (i in 0 until minOf(b.u32(t + 12), 20_000L).toInt()) {
            val at = t + 16 + i * 12
            if (at + 12 > b.size || tries > MAX_TRIES) return
            val from = b.u32(at)
            val to = minOf(b.u32(at + 4), 0x10FFFFL, from + glyphs)
            for (c in from..to) put(c.toInt(), (b.u32(at + 8) + c - from).coerceAtMost(0xFFFFFF).toInt())
        }
    }

    // ---------------------------------------------------------------- copia per la pagina

    fun web(): ByteArray {
        val out = sortedMapOf<String, ByteArray>()
        for (name in COPIED) tables[name]?.let { out[name] = b.copyOfRange(it.at, it.at + it.size) }
        out["cmap"] = cmap()
        out["name"] = Writer().u16(0, 0, 6).bytes
        out["post"] = Writer().u32(0x00030000, 0, 0, 0, 0, 0, 0, 0).bytes
        // sempre utilizzabile: OS/2 minima, versione 0
        out["OS/2"] = Writer().u16(0, unitsPerEm / 2, 400, 5, 0).u16(*IntArray(11)).u16(0, 0, 0, 0, 0).u32(0, 0, 0, 0).u32(0x20202020).u16(0x40, 0x20, 0xFFFF)
            .u16(ascender, descender, 0, maxOf(0, ascender), maxOf(0, -descender)).bytes

        val file = Writer()
        val power = Integer.highestOneBit(out.size)
        file.u32(b.u32(start)).u16(out.size, power * 16, Integer.numberOfTrailingZeros(power), (out.size - power) * 16)
        var at = 12 + out.size * 16
        for ((name, table) in out) {
            file.text(name).u32(checksum(table), at.toLong(), table.size.toLong())
            at += table.size + 3 and 3.inv()
        }
        for (table in out.values) file.raw(table).pad()
        return file.bytes
    }

    private fun checksum(t: ByteArray): Long {
        var sum = 0L
        for (i in t.indices step 4) sum = sum + t.u32(i) and 0xFFFFFFFFL
        return sum
    }

    // un codice privato per ogni disegno, più quelli veri: la prima tabella è per i codici a 16 bit, la seconda li ha tutti
    private fun cmap(): ByteArray {
        val runs = ArrayList<IntArray>()
        for ((code, glyph) in codes.toSortedMap()) {
            if (code >= PRIVATE) break
            val last = runs.lastOrNull()
            if (last != null && code == last[1] + 1 && glyph == last[2] + code - last[0]) last[1] = code else runs += intArrayOf(code, code, glyph)
        }
        val short = runs.filter { it[1] < 0xFFFF }.take(MAX_RUNS) + intArrayOf(0xFFFF, 0xFFFF, 0)
        val power = Integer.highestOneBit(short.size)
        val four = Writer().u16(4, 16 + short.size * 8, 0, short.size * 2, power * 2, Integer.numberOfTrailingZeros(power), (short.size - power) * 2)
            .u16(*short.map { it[1] }.toIntArray()).u16(0).u16(*short.map { it[0] }.toIntArray()).u16(*short.map { it[2] - it[0] and 0xFFFF }.toIntArray()).u16(*IntArray(short.size)).bytes
        val all = runs + intArrayOf(PRIVATE, PRIVATE + glyphs - 1, 0)
        val twelve = Writer().u16(12, 0).u32(16L + all.size * 12, 0, all.size.toLong())
        for (r in all) twelve.u32(r[0].toLong(), r[1].toLong(), r[2].toLong())
        return Writer().u16(0, 2, 3, 1).u32(20).u16(3, 10).u32(20L + four.size).raw(four).raw(twelve.bytes).bytes
    }

    private class Writer {
        private val out = ByteArrayOutputStream()
        val bytes: ByteArray get() = out.toByteArray()

        fun u16(vararg v: Int) = apply { for (n in v) { out.write(n shr 8); out.write(n) } }
        fun u32(vararg v: Long) = apply { for (n in v) u16((n shr 16).toInt(), n.toInt()) }
        fun raw(b: ByteArray) = apply { out.write(b, 0, b.size) }
        fun text(s: String) = raw(s.toByteArray(Charsets.ISO_8859_1))
        fun pad() = apply { while (out.size() % 4 != 0) out.write(0) }
    }

    private fun broken() = UnreadableException(tr(R.string.office_font_unreadable))

    companion object {
        /** Dove cominciano i codici dei disegni: un piano di Unicode riservato agli usi privati. */
        const val PRIVATE = 0xF0000
        private const val MAX_TRIES = 3_000_000
        private const val MAX_RUNS = 8000
        private val COPIED = listOf("head", "hhea", "hmtx", "maxp", "glyf", "loca", "cvt ", "fpgm", "prep", "CFF ")

        fun isFont(b: ByteArray) = b.startsWith("OTTO") || b.startsWith("true") || b.startsWith("ttcf") || b.size > 12 && b.u32(0) == 0x00010000L
    }
}
