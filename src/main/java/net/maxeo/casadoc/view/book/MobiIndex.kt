package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.nio.charset.Charset

/**
 * Una tabella di un libro Kindle (indice dei capitoli, pezzi del testo): ogni voce ha un nome e dei numeri raccolti per
 * «etichetta», secondo lo schema scritto nel primo blocco.
 */
class MobiIndex(private val db: PalmDatabase, private val at: Int, private val charset: Charset) {
    class Entry(val name: String, private val values: Map<Int, IntArray>) {
        fun value(label: Int, position: Int = 0): Int = values[label]?.getOrNull(position) ?: -1
    }

    private class Rule(val label: Int, val values: Int, val mask: Int, val last: Boolean)

    private val rules = ArrayList<Rule>()
    private var controlBytes = 0
    private var numbers = 0
    private var names = 0
    private val nameRecords = HashMap<Int, ByteArray?>()

    val entries: List<Entry> = read()

    /** Un testo richiamato da una voce: l'etichetta di un capitolo. */
    fun text(offset: Int): String {
        if (offset < 0) return ""
        val b = nameRecords.getOrPut(offset shr 16) { if (offset shr 16 < 1000) db.recordOrNull(names + (offset shr 16)) else null } ?: return ""
        val number = Number(b, offset and 0xFFFF, b.size)
        val size = number.next() ?: return ""
        return if (size > b.size - number.at) "" else String(b, number.at, size, charset)
    }

    private fun read(): List<Entry> {
        val main = db.record(at)
        if (!main.startsWith("INDX")) throw broken()
        val count = main.u32(24).toInt()
        names = at + count + 1
        val schema = main.u32(4).toInt()
        if (!main.startsWith("TAGX", schema)) throw broken()
        val end = minOf(main.size.toLong(), schema + main.u32(schema + 4)).toInt()
        controlBytes = main.u32(schema + 8).toInt().coerceIn(0, 16)
        for (i in schema + 12..end - 4 step 4) rules += Rule(main.u8(i), main.u8(i + 1), main.u8(i + 2), main.u8(i + 3) == 1)

        if (rules.size > MAX_RULES) throw broken()

        val out = ArrayList<Entry>()
        for (r in 1..minOf(count, MAX_RECORDS)) {
            val b = db.record(at + r)
            if (!b.startsWith("INDX")) throw broken()
            val table = b.u32(20).toInt()
            val inside = minOf(b.u32(24).toInt(), (b.size - table - 4) / 2)
            for (i in 0 until inside) {
                val from = b.u16(table + 4 + i * 2)
                val to = if (i + 1 < inside) b.u16(table + 6 + i * 2) else table
                if (from >= to || to > b.size) continue
                val size = b.u8(from)
                if (from + 1 + size > to) continue
                if (out.size >= MAX_ENTRIES) return out
                out += Entry(String(b, from + 1, size, charset), values(b, from + 1 + size, to))
            }
        }
        return out
    }

    private class Pending(val label: Int, val count: Int, val bytes: Int)

    private fun values(b: ByteArray, start: Int, end: Int): Map<Int, IntArray> {
        var control = start
        val number = Number(b, start + controlBytes, end)
        val pending = ArrayList<Pending>()
        for (r in rules) {
            if (r.last) {
                control++
                continue
            }
            val bits = b.u8(control) and r.mask
            if (bits == 0) continue
            // tutti i bit accesi: quanti valori ci sono non ci sta nella maschera, e lo dice un numero a parte
            if (bits == r.mask && Integer.bitCount(r.mask) > 1) pending += Pending(r.label, 0, number.next() ?: break)
            else pending += Pending(r.label, (bits shr Integer.numberOfTrailingZeros(r.mask)) * r.values, 0)
        }
        val out = HashMap<Int, IntArray>()
        for (p in pending) {
            val list = ArrayList<Int>()
            val until = number.at + p.bytes
            while (if (p.bytes > 0) number.at < until else list.size < p.count) list += number.next() ?: break
            out[p.label] = list.toIntArray()
            // più voci possono indicare gli stessi byte
            numbers += list.size
            if (numbers > MAX_NUMBERS) throw broken()
        }
        return out
    }

    /** Numeri di lunghezza variabile: sette bit per byte, l'ultimo byte ha l'ottavo acceso. */
    private class Number(private val b: ByteArray, var at: Int, private val end: Int) {
        fun next(): Int? {
            var n = 0
            for (i in 0 until 5) {
                if (at >= end || at >= b.size) return null
                val c = b.u8(at++)
                n = n shl 7 or (c and 0x7F)
                if (c and 0x80 != 0) return n
            }
            return null
        }
    }

    private fun broken() = UnreadableException(tr(R.string.common_file_damaged))

    private companion object {
        const val MAX_RECORDS = 2000
        const val MAX_ENTRIES = 100_000
        const val MAX_RULES = 1_000
        const val MAX_NUMBERS = 4_000_000
    }
}
