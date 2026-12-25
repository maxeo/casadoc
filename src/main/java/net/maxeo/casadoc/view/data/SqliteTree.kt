package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.PlainCells
import java.util.BitSet

/** Un valore binario, di cui si dice solo quanto è grande. */
internal class SqliteBlob(val size: Long)

/**
 * L'albero di una tabella: all'inizio se ne segnano le pagine con le righe, senza leggerle, poi se ne leggono quante ne servono.
 * Una pagina si visita una volta sola, così un file rovinato con degli anelli non blocca niente.
 */
internal class SqliteTree(private val file: SqliteFile, root: Int, maxPages: Int = Int.MAX_VALUE) {
    /** Pagina, e cella dentro la pagina più uno; zero per tutte le celle. */
    private var steps = LongArray(16)
    private var rows = IntArray(16)
    var stepCount = 0
        private set
    var rowCount = 0L
        private set

    /** Se ci si è fermati al limite di pagine. */
    var truncated = false
        private set

    /** Se una parte dell'albero non si legge: ci sono solo le righe prima. */
    var damaged = false
        private set
    var pagesRead = 0
        private set

    init {
        val seen = BitSet()
        fun visit(number: Int, depth: Int) {
            if (truncated) return
            if (pagesRead == maxPages) {
                truncated = true
                return
            }
            if (depth > MAX_DEPTH || number < 1 || seen[number]) throw SqliteFile.damaged()
            seen.set(number)
            pagesRead++
            val page = file.page(number)
            val start = headerOf(number)
            val type = page[start].toInt()
            val count = page.big16(start + 3)
            when (type) {
                TABLE_LEAF, INDEX_LEAF -> if (count > 0) add(number.toLong() shl 16, count)
                TABLE_INTERIOR, INDEX_INTERIOR -> {
                    for (i in 0 until count) {
                        visit(page.big32(cell(page, start, i)), depth + 1)
                        // le tabelle WITHOUT ROWID sono indici: hanno righe anche nei nodi
                        if (type == INDEX_INTERIOR && !truncated) add(number.toLong() shl 16 or (i + 1L), 1)
                    }
                    visit(page.big32(start + 8), depth + 1)
                }
                else -> throw SqliteFile.damaged()
            }
        }
        try {
            visit(root, 0)
        } catch (_: UnreadableException) {
            damaged = true
        } catch (_: IndexOutOfBoundsException) {
            damaged = true
        }
    }

    private fun add(step: Long, count: Int) {
        if (stepCount == steps.size) {
            steps = steps.copyOf(stepCount * 2)
            rows = rows.copyOf(stepCount * 2)
        }
        rows[stepCount] = count
        steps[stepCount++] = step
        rowCount += count
    }

    /** Quante righe ci sono nel passo [step]. */
    fun rowsAt(step: Int): Int = rows[step]

    /** Dà a [action] ogni riga dei passi [range]: il suo numero (0 nelle tabelle senza) e i valori, che sono null, Long, Double, String o [SqliteBlob]. */
    fun read(range: IntRange, action: (rowId: Long, values: List<Any?>) -> Unit) {
        val reader = Records()
        for (s in range) {
            val number = (steps[s] shr 16).toInt()
            val only = (steps[s] and 0xffff).toInt()
            val page = file.page(number)
            if (only > 0) reader.read(page, number, only - 1, action)
            else for (i in 0 until page.big16(headerOf(number) + 3)) reader.read(page, number, i, action)
        }
    }

    private fun headerOf(number: Int) = if (number == 1) 100 else 0

    private fun cell(page: ByteArray, start: Int, i: Int) = page.big16(start + (if (page[start] == TABLE_LEAF.toByte() || page[start] == INDEX_LEAF.toByte()) 8 else 12) + i * 2)

    private inner class Records {
        // le pagine di traboccamento sono ognuna di una riga sola: seguirne di più di quante il file ne ha vuol dire girare in tondo
        private var overflows = 0
        private var at = 0
        private var page = ByteArray(0)

        // quanto testo si può ancora tenere: una tabella di testi enormi non deve riempire la memoria
        private var room = MAX_TEXTS

        fun read(page: ByteArray, number: Int, i: Int, action: (Long, List<Any?>) -> Unit) {
            val start = headerOf(number)
            this.page = page
            at = cell(page, start, i)
            val type = page[start].toInt()
            if (type == INDEX_INTERIOR) at += 4
            val size = varint()
            val rowId = if (type == TABLE_LEAF) varint() else 0
            val payload = Payload(page, at, size, if (type == TABLE_LEAF) file.usable - 35 else (file.usable - 12) * 64 / 255 - 23)
            action(rowId, values(payload))
        }

        private fun varint(): Long {
            var n = 0L
            for (i in 0 until 8) {
                val b = page[at++].toInt()
                n = n shl 7 or (b and 0x7f).toLong()
                if (b >= 0) return n
            }
            return n shl 8 or (page[at++].toLong() and 0xff)
        }

        private fun values(payload: Payload): List<Any?> {
            page = payload.bytes(0, minOf(9, payload.size.toInt()))
            at = 0
            val headerSize = varint()
            if (headerSize !in 1..minOf(payload.size, MAX_HEADER)) throw SqliteFile.damaged()
            val first = at
            page = payload.bytes(0, headerSize.toInt())
            at = first
            val out = ArrayList<Any?>()
            var from = headerSize
            while (at < headerSize) {
                val type = varint()
                val size = when {
                    type < 0 || type == 10L || type == 11L -> throw SqliteFile.damaged()
                    type < 12 -> SIZES[type.toInt()].toLong()
                    else -> (type - 12) / 2
                }
                if (from + size > payload.size) throw SqliteFile.damaged()
                out += when {
                    type == 0L -> null
                    type < 7 -> integer(payload.bytes(from, size.toInt()))
                    type == 7L -> Double.fromBits(integer(payload.bytes(from, 8)))
                    type < 10 -> type - 8
                    type % 2 == 0L -> SqliteBlob(size)
                    else -> text(payload, from, size)
                }
                from += size
            }
            return out
        }

        private fun integer(b: ByteArray): Long = b.fold(if (b[0] < 0) -1L else 0L) { n, x -> n shl 8 or (x.toLong() and 0xff) }

        private fun text(payload: Payload, from: Long, size: Long): String {
            val most = if (room > 0) PlainCells.MAX_TEXT else SHORT_TEXT
            val text = String(payload.bytes(from, minOf(size, most * 4L).toInt()), file.charset)
            val shown = if (text.length > most) text.take(most) + "…" else text
            room -= shown.length
            return shown
        }

        /** Il contenuto di una riga: l'inizio sta nella pagina, il resto in una catena di altre, di cui si leggono solo i pezzi chiesti. */
        private inner class Payload(private val home: ByteArray, private val start: Int, val size: Long, most: Int) {
            private val local: Int
            private var link = 0
            private var linkIndex = -1L

            init {
                if (size !in 1..file.pageCount.toLong() * file.pageSize) throw SqliteFile.damaged()
                val least = (file.usable - 12) * 32 / 255 - 23
                local = if (size <= most) size.toInt() else (least + ((size - least) % (file.usable - 4)).toInt()).let { if (it <= most) it else least }
            }

            fun bytes(from: Long, count: Int): ByteArray {
                val out = ByteArray(count)
                var done = 0
                if (from < local) {
                    done = minOf(count, local - from.toInt())
                    home.copyInto(out, 0, start + from.toInt(), start + from.toInt() + done)
                }
                val unit = file.usable - 4
                while (done < count) {
                    val position = from + done - local
                    val data = follow(position / unit)
                    val inside = (position % unit).toInt()
                    val n = minOf(count - done, unit - inside)
                    data.copyInto(out, done, 4 + inside, 4 + inside + n)
                    done += n
                }
                return out
            }

            private fun follow(index: Long): ByteArray {
                while (linkIndex < index) {
                    if (++overflows > file.pageCount) throw SqliteFile.damaged()
                    link = if (linkIndex < 0) home.big32(start + local) else file.page(link).big32(0)
                    linkIndex++
                }
                return file.page(link)
            }
        }
    }

    private companion object {
        const val INDEX_INTERIOR = 2
        const val TABLE_INTERIOR = 5
        const val INDEX_LEAF = 10
        const val TABLE_LEAF = 13
        const val MAX_DEPTH = 40
        const val MAX_HEADER = 200_000L
        const val MAX_TEXTS = 24 shl 20
        const val SHORT_TEXT = 100
        val SIZES = intArrayOf(0, 1, 2, 3, 4, 6, 8, 8, 0, 0)
    }
}
