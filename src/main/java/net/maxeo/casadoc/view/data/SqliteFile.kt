package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.nio.charset.Charset

// i numeri di SQLite hanno il byte più importante per primo
internal fun ByteArray.big16(at: Int): Int = (this[at].toInt() and 0xff shl 8) or (this[at + 1].toInt() and 0xff)

internal fun ByteArray.big32(at: Int): Int = (big16(at) shl 16) or big16(at + 2)

/**
 * Un database SQLite come pagine numerate da 1, lette quando servono. Se accanto c'è il registro (`-wal`) con modifiche concluse e non
 * ancora riportate nel file, valgono quelle.
 */
internal class SqliteFile private constructor(private val file: ContentInput, private val log: ContentInput?) : Closeable {
    /** Dove sta nel registro l'ultima versione di ogni pagina. */
    private val logged = HashMap<Int, Long>()
    private var loggedCount = 0

    val pageSize: Int

    /** Quanto di ogni pagina è usato: in fondo ci può essere spazio riservato alle estensioni. */
    val usable: Int
    val charset: Charset
    val pageCount: Int

    private val recent = object : LinkedHashMap<Int, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>) = size > maxOf(16, CACHE / pageSize)
    }

    init {
        val fromLog = readLog()
        val header = ByteArray(100)
        val first = logged[1]
        if (first != null) log!!.apply { seek(first) }.readFully(header) else file.apply { seek(0) }.let { if (it.length() < 100) throw notDatabase() else it.readFully(header) }
        if (!String(header, 0, 16, Charsets.ISO_8859_1).equals(MAGIC)) throw notDatabase()
        val size = header.big16(16).let { if (it == 1) 65536 else it }
        if (size < 512 || size and (size - 1) != 0) throw damaged()
        if (fromLog != null && fromLog != size) logged.clear()
        pageSize = size
        usable = size - (header[20].toInt() and 0xff)
        if (usable < 480) throw damaged()
        charset = when (header.big32(56)) {
            2 -> Charsets.UTF_16LE
            3 -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        pageCount = maxOf((file.length() + size - 1) / size, if (logged.isEmpty()) 0L else loggedCount.toLong()).coerceAtMost(Int.MAX_VALUE - 1L).toInt()
    }

    /** I byte della pagina [number]; non vanno cambiati. */
    fun page(number: Int): ByteArray {
        if (number !in 1..pageCount) throw damaged()
        return recent.getOrPut(number) {
            val data = ByteArray(pageSize)
            val at = logged[number]
            val source = if (at != null) log!! else file
            source.seek(at ?: ((number - 1L) * pageSize))
            var done = 0
            while (done < pageSize) {
                val n = source.read(data, done, pageSize - done)
                if (n < 0) break
                done += n
            }
            if (done == 0) throw damaged()
            data
        }
    }

    override fun close() {
        file.close()
        log?.close()
    }

    /** Segna le pagine del registro fino all'ultima modifica conclusa; dà la loro misura, null se non c'è niente di buono. */
    private fun readLog(): Int? {
        if (log == null || log.length() < 32) return null
        log.seek(0)
        val header = ByteArray(32).also(log::readFully)
        val magic = header.big32(0)
        if (magic and 1.inv() != 0x377f0682) return null
        val size = header.big32(8)
        if (size !in 512..65536 || size and (size - 1) != 0) return null
        val sum = Checksum(magic and 1 == 1)
        sum.add(header, 24)
        if (!sum.matches(header, 24)) return null

        val pending = HashMap<Int, Long>()
        val frame = ByteArray(24)
        val data = ByteArray(size)
        val input = DataInputStream(BufferedInputStream(log.rest(), 256 * 1024))
        var at = 32L
        try {
            while (true) {
                input.readFully(frame)
                input.readFully(data)
                // il registro si riusa dall'inizio: dopo l'ultimo pezzo buono ci sono quelli di prima, con altri segni
                if (frame.big32(8) != header.big32(16) || frame.big32(12) != header.big32(20)) break
                sum.add(frame, 8)
                sum.add(data, size)
                if (!sum.matches(frame, 16)) break
                pending[frame.big32(0)] = at + 24
                at += 24 + size
                val count = frame.big32(4)
                if (count > 0) {
                    logged += pending
                    pending.clear()
                    loggedCount = count
                }
            }
        } catch (_: EOFException) {
            // un pezzo scritto a metà non conta
        }
        return size
    }

    private class Checksum(private val big: Boolean) {
        private var a = 0
        private var b = 0

        fun add(data: ByteArray, count: Int) {
            for (i in 0 until count step 8) {
                a += word(data, i) + b
                b += word(data, i + 4) + a
            }
        }

        fun matches(data: ByteArray, at: Int) = data.big32(at) == a && data.big32(at + 4) == b

        private fun word(data: ByteArray, at: Int) = data.big32(at).let { if (big) it else Integer.reverseBytes(it) }
    }

    companion object {
        private const val MAGIC = "SQLite format 3\u0000"
        private const val CACHE = 2 shl 20

        fun open(file: File): SqliteFile = open(file.content())

        fun open(file: Content): SqliteFile {
            val log = file.file?.let { File(it.path + "-wal") }?.takeIf { it.isFile && it.length() > 32 }
            if (file.size == 0L && log == null) throw UnreadableException(tr(R.string.common_file_empty))
            val input = file.input()
            var second: ContentInput? = null
            try {
                second = log?.content()?.input()
                return SqliteFile(input, second)
            } catch (e: Throwable) {
                input.close()
                second?.close()
                throw e
            }
        }

        // un database cifrato (SQLCipher) è tutto cifrato, anche l'intestazione: non si distingue da un file di altro tipo
        private fun notDatabase() = UnreadableException(tr(R.string.data_database_unreadable))

        fun damaged() = UnreadableException(tr(R.string.data_database_damaged))
    }
}
