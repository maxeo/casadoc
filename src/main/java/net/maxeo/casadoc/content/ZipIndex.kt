package net.maxeo.casadoc.content

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException

/**
 * Uno zip letto da un canale: in memoria sta solo l'indice, e ogni voce si legge quando serve. Le misure valgono quelle dell'indice, così un
 * descrittore in coda alla voce non conta; misura e CRC si controllano in fondo, e se non tornano la lettura finisce con un errore.
 * Rifiuta quello che rifiuta ZipFile: voci cifrate, compresse in modi rari, indici che non tornano.
 */
internal class ZipIndex private constructor(private val input: ContentInput, private val records: List<Record>, private val directory: Long) : ZipSource {
    private class Record(val entry: ZipEntry, val local: Long)

    // con due voci dello stesso nome vale l'ultima, come per ZipFile
    private val byName = records.associateBy { it.entry.name }

    override val count get() = records.size
    override fun entries() = records.asSequence().map { it.entry }
    override fun entry(name: String): ZipEntry? = (byName[name] ?: byName["$name/"])?.entry

    override fun stream(entry: ZipEntry): InputStream? {
        // di due voci con lo stesso nome si vuole proprio quella data
        val r = byName[entry.name]?.takeIf { it.entry === entry } ?: records.firstOrNull { it.entry === entry } ?: byName[entry.name] ?: return null
        val h = ByteArray(30)
        fully(r.local, h)
        if (h.int(0) != LOCAL) throw ZipException("voce fuori posto")
        val from = r.local + 30 + h.short(26) + h.short(28)
        if (from + r.entry.compressedSize > directory) throw ZipException("voce tagliata")
        val raw = Piece(from, r.entry.compressedSize)
        return Checked(if (r.entry.method == ZipEntry.STORED) raw else Unpacked(raw), r.entry)
    }

    override fun close() = synchronized(input) { input.close() }

    private fun fully(at: Long, into: ByteArray) = synchronized(input) {
        input.seek(at)
        try {
            input.readFully(into)
        } catch (e: EOFException) {
            throw ZipException("zip tagliato")
        }
    }

    /** Un pezzo del canale, che più voci aperte insieme si dividono. */
    private inner class Piece(private var at: Long, private var left: Long) : InputStream() {
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left <= 0) return -1
            val n = synchronized(input) {
                input.seek(at)
                input.read(b, off, minOf(len.toLong(), left).toInt())
            }
            if (n < 0) throw ZipException("zip tagliato")
            at += n
            left -= n
            return n
        }
    }

    private class Unpacked(private val raw: InputStream) : InputStream() {
        private val inflater = Inflater(true)
        private val buffer = ByteArray(16 * 1024)
        private var ended = false
        private var closed = false

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (closed) throw IOException("chiuso")
            if (len == 0) return 0
            try {
                while (true) {
                    val n = inflater.inflate(b, off, len)
                    if (n > 0) return n
                    if (inflater.finished()) return -1
                    if (inflater.needsDictionary()) throw ZipException("voce rovinata")
                    if (!inflater.needsInput()) continue
                    if (ended) throw ZipException("voce tagliata")
                    val got = raw.read(buffer)
                    // zlib senza intestazione può volere un byte in più dopo la fine
                    if (got < 0) {
                        ended = true
                        buffer[0] = 0
                    }
                    inflater.setInput(buffer, 0, if (got < 0) 1 else got)
                }
            } catch (e: DataFormatException) {
                throw ZipException("voce rovinata")
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            inflater.end()
        }
    }

    /** Dà al più la misura dichiarata; in fondo controlla che i byte siano quelli. */
    private class Checked(private val source: InputStream, private val entry: ZipEntry) : InputStream() {
        private val crc = CRC32()
        private var left = entry.size
        private var good = false

        // readBytes prenota subito quanto si dice qui, e la misura dichiarata può essere falsa
        override fun available() = minOf(left, 1L shl 20).toInt()
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left > 0) {
                val n = source.read(b, off, minOf(len.toLong(), left).toInt())
                if (n < 0) throw ZipException("voce più corta di quanto dice")
                crc.update(b, off, n)
                left -= n
                return n
            }
            if (!good) {
                if (source.read() >= 0) throw ZipException("voce più lunga di quanto dice")
                if (crc.value != entry.crc) throw ZipException("voce rovinata")
                good = true
            }
            return -1
        }

        override fun close() = source.close()
    }

    /** Dov'è l'indice; [before] sono i byte che stanno davanti allo zip, che i suoi indirizzi non contano. */
    private class Place(val from: Long, val size: Long, val count: Long, val before: Long)

    companion object {
        private const val LOCAL = 0x04034b50L
        private const val CENTRAL = 0x02014b50L
        private const val END = 0x06054b50L
        private const val END64 = 0x06064b50L
        private const val LOCATOR = 0x07064b50L
        private const val FULL = 0xffffffffL

        /** Oltre, un indice è fatto apposta per riempire la memoria: gli zip d'ufficio si fermano a 20.000 voci, gli archivi ne mostrano altrettante. */
        private const val MAX_INDEX = 64L shl 20
        private const val MAX_ENTRIES = 300_000L

        fun open(content: Content, charset: Charset = Charsets.UTF_8): ZipIndex {
            val input = content.input()
            try {
                return read(input, charset)
            } catch (e: Throwable) {
                input.close()
                throw if (e is EOFException) ZipException("zip tagliato") else e
            }
        }

        private fun read(input: ContentInput, charset: Charset): ZipIndex {
            val place = place(input)
            if (place.size > MAX_INDEX || place.count > MAX_ENTRIES || place.count > place.size / 46) throw ZipException("indice troppo grande")
            val b = ByteArray(place.size.toInt())
            input.seek(place.from)
            input.readFully(b)
            val records = ArrayList<Record>(place.count.toInt())
            var at = 0
            while (at < b.size) {
                if (at + 46 > b.size || b.int(at) != CENTRAL) throw ZipException("indice rovinato")
                val name = b.short(at + 28)
                val extra = b.short(at + 30)
                val next = at + 46 + name + extra + b.short(at + 32)
                if (next > b.size) throw ZipException("indice rovinato")
                val flags = b.short(at + 8)
                if (flags and 1 != 0) throw ZipException("voce cifrata")
                val method = b.short(at + 10)
                if (method != ZipEntry.STORED && method != ZipEntry.DEFLATED) throw ZipException("compressione sconosciuta")
                val entry = ZipEntry(text(b, at + 46, name, if (flags and 0x800 != 0) Charsets.UTF_8 else charset))
                var packed = b.int(at + 20)
                var size = b.int(at + 24)
                var local = b.int(at + 42)
                if (packed == FULL || size == FULL || local == FULL) {
                    // ZIP64: nel campo aggiuntivo ci sono, in quest'ordine, solo i numeri che qui non ci stavano
                    val field = field(b, at + 46 + name, extra, 1)
                    var i = field?.first ?: 0
                    fun big() = if (field == null || i + 8 > field.last + 1) throw ZipException("zip64 rovinato") else b.long(i).also { i += 8 }
                    if (size == FULL) size = big()
                    if (packed == FULL) packed = big()
                    if (local == FULL) local = big()
                }
                if (size < 0 || packed < 0 || local < 0 || method == ZipEntry.STORED && size != packed) throw ZipException("misure impossibili")
                local += place.before
                if (local + 30 > place.from) throw ZipException("voce fuori posto")
                entry.method = method
                entry.crc = b.int(at + 16)
                entry.size = size
                entry.compressedSize = packed
                time(b.short(at + 14), b.short(at + 12))?.let { entry.time = it }
                // le date precise dei programmi di Unix e Windows vincono su quella vecchia, come per ZipFile
                if (extra > 0) entry.extra = b.copyOfRange(at + 46 + name, at + 46 + name + extra)
                records += Record(entry, local)
                if (records.size > place.count) throw ZipException("indice con altre voci")
                at = next
            }
            if (records.size.toLong() != place.count) throw ZipException("indice con altre voci")
            return ZipIndex(input, records, place.from)
        }

        private fun place(input: ContentInput): Place {
            val size = input.length()
            if (size < 22) throw ZipException("non è uno zip")
            val tail = ByteArray(minOf(size, 22 + 65_535L).toInt())
            val start = size - tail.size
            input.seek(start)
            input.readFully(tail)
            // il commento può contenere la firma: vale quella da cui il commento arriva giusto in fondo
            val at = (tail.size - 22 downTo 0).firstOrNull { tail.int(it) == END && it + 22 + tail.short(it + 20) == tail.size } ?: throw ZipException("non è uno zip")
            val end = start + at
            var length = tail.int(at + 12)
            var from = tail.int(at + 16)
            var count = tail.short(at + 10).toLong()
            var limit = end
            if (end >= 20 && (length == FULL || from == FULL || count == 0xffffL)) {
                val locator = ByteArray(20)
                input.seek(end - 20)
                input.readFully(locator)
                if (locator.int(0) == LOCATOR) {
                    limit = locator.long(8)
                    if (limit < 0 || limit > end - 20 - 56) throw ZipException("zip64 rovinato")
                    val big = ByteArray(56)
                    input.seek(limit)
                    input.readFully(big)
                    if (big.int(0) != END64) throw ZipException("zip64 rovinato")
                    count = big.long(32)
                    length = big.long(40)
                    from = big.long(48)
                }
            }
            if (length < 0 || from < 0 || count < 0 || length > limit || limit - length < from) throw ZipException("indice rovinato")
            return Place(limit - length, length, count, limit - length - from)
        }

        private fun text(b: ByteArray, at: Int, length: Int, charset: Charset) = try {
            charset.newDecoder().decode(ByteBuffer.wrap(b, at, length)).toString()
        } catch (e: CharacterCodingException) {
            throw ZipException("nome illeggibile")
        }

        /** Dove sta nei campi aggiuntivi il contenuto di quello di tipo [id]. */
        private fun field(b: ByteArray, from: Int, length: Int, id: Int): IntRange? {
            var at = from
            while (at + 4 <= from + length) {
                val next = at + 4 + b.short(at + 2)
                if (next > from + length) return null
                if (b.short(at) == id) return at + 4 until next
                at = next
            }
            return null
        }

        private fun time(day: Int, time: Int): Long? = try {
            LocalDateTime.of((day shr 9) + 1980, day shr 5 and 15, day and 31, time shr 11, time shr 5 and 63, minOf(59, (time and 31) * 2)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } catch (e: DateTimeException) {
            null
        }

        private fun ByteArray.short(at: Int) = (this[at].toInt() and 255) or (this[at + 1].toInt() and 255 shl 8)
        private fun ByteArray.int(at: Int) = short(at).toLong() or (short(at + 2).toLong() shl 16)
        private fun ByteArray.long(at: Int) = int(at) or (int(at + 4) shl 32)
    }
}
