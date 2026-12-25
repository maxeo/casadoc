package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * Riscrive uno zip cambiando il contenuto di alcune voci: le altre si copiano come sono, ancora compresse, con le loro date e nello stesso
 * ordine. `ZipOutputStream` le ricomprimerebbe tutte.
 */
class ZipPatch(private val file: File) {
    private class Entry(val name: String, val record: ByteArray, val local: Long, var end: Long = 0)

    private val entries = ArrayList<Entry>()
    private val directory: Long
    private val tail: ByteArray

    init {
        RandomAccessFile(file, "r").use { f ->
            val size = minOf(f.length(), 22L + 0xFFFF).toInt()
            val last = ByteArray(size).also {
                f.seek(f.length() - size)
                f.readFully(it)
            }
            val at = (size - 22 downTo 0).firstOrNull { int(last, it) == END && it + 22 + short(last, it + 20) == size } ?: unusual()
            tail = last.copyOfRange(at, size)
            val count = short(tail, 10)
            directory = int(tail, 16).toLong() and MASK
            val length = int(tail, 12).toLong() and MASK
            // qualcosa davanti allo zip, zip divisi e zip64 non li scrive nessun programma d'ufficio
            if (short(tail, 4) != 0 || short(tail, 8) != count || count == 0xFFFF || directory + length != f.length() - size + at) unusual()
            val all = ByteArray(length.toInt()).also {
                f.seek(directory)
                f.readFully(it)
            }
            var i = 0
            repeat(count) {
                if (i + 46 > all.size || int(all, i) != CENTRAL) unusual()
                val record = all.copyOfRange(i, i + 46 + short(all, i + 28) + short(all, i + 30) + short(all, i + 32))
                val local = int(record, 42).toLong() and MASK
                if (short(record, 8) and 1 != 0 || local >= directory || int(record, 20) == -1 || int(record, 24) == -1) unusual()
                entries += Entry(String(record, 46, short(record, 28), Charsets.UTF_8), record, local)
                i += record.size
            }
            // due voci con lo stesso nome: non si sa quale leggono gli altri programmi
            if (i != all.size || entries.distinctBy { it.name.lowercase() }.size != count) unusual()
            // fra una voce e l'altra non resta niente fuori: quello che c'è si porta con quella prima
            val ordered = entries.sortedBy { it.local }
            if (ordered.isEmpty() || ordered[0].local != 0L) unusual()
            ordered.forEachIndexed { n, e -> e.end = ordered.getOrNull(n + 1)?.local ?: directory }
        }
    }

    /** Scrive in [out] lo zip con i contenuti nuovi di [changed]. */
    fun write(changed: Map<String, ByteArray>, out: OutputStream) {
        check(entries.map { it.name }.containsAll(changed.keys))
        val places = HashMap<Entry, Long>()
        val records = HashMap<Entry, ByteArray>()
        var at = 0L
        RandomAccessFile(file, "r").use { f ->
            val buffer = ByteArray(64 * 1024)
            for (e in entries.sortedBy { it.local }) {
                places[e] = at
                val data = changed[e.name]
                if (data == null) {
                    f.seek(e.local)
                    var left = e.end - e.local
                    while (left > 0) {
                        val n = f.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (n < 0) unusual()
                        out.write(buffer, 0, n)
                        left -= n
                    }
                    at += e.end - e.local
                } else {
                    val (local, record) = replaced(e, data)
                    out.write(local)
                    records[e] = record
                    at += local.size
                }
            }
        }
        val start = at
        for (e in entries) {
            val record = (records[e] ?: e.record).copyOf()
            order(record).putInt(42, places.getValue(e).toInt())
            out.write(record)
            at += record.size
        }
        val end = tail.copyOf()
        order(end).putInt(12, (at - start).toInt()).putInt(16, start.toInt())
        out.write(end)
    }

    // la voce intera, intestazione e dati, e la sua riga nell'indice: nome, date e attributi restano
    private fun replaced(e: Entry, data: ByteArray): Pair<ByteArray, ByteArray> {
        val packed = ByteArrayOutputStream(data.size / 4 + 64)
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        DeflaterOutputStream(packed, deflater).use { it.write(data) }
        deflater.end()
        val crc = CRC32().apply { update(data) }.value.toInt()
        // nell'indice i campi aggiuntivi riguardano date e zip64 dei dati di prima: senza, vale tutto lo stesso
        val nameLength = short(e.record, 28)
        val record = e.record.copyOf(46 + nameLength)
        // resta solo il segno dei nomi in UTF-8: le misure stanno già davanti
        val flags = (short(e.record, 8) and 0x800).toShort()
        order(record).putShort(6, 20).putShort(8, flags).putShort(10, 8).putInt(16, crc).putInt(20, packed.size()).putInt(24, data.size).putShort(30, 0).putShort(32, 0)
        val local = ByteBuffer.allocate(30 + nameLength + packed.size()).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(LOCAL).putShort(20).putShort(flags).putShort(8).put(e.record, 12, 4).putInt(crc).putInt(packed.size()).putInt(data.size)
            .putShort(nameLength.toShort()).putShort(0).put(e.record, 46, nameLength).put(packed.toByteArray())
        return local.array() to record
    }

    private companion object {
        const val LOCAL = 0x04034b50
        const val CENTRAL = 0x02014b50
        const val END = 0x06054b50
        const val MASK = 0xFFFFFFFFL

        fun order(b: ByteArray): ByteBuffer = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        fun int(b: ByteArray, at: Int) = order(b).getInt(at)
        fun short(b: ByteArray, at: Int) = order(b).getShort(at).toInt() and 0xFFFF
        fun unusual(): Nothing = throw NotEditable(UiText(R.string.officeedit_unusual))
    }
}
