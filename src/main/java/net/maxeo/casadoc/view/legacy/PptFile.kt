package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import java.io.Closeable
import java.io.InputStream

/**
 * Il flusso «PowerPoint Document». Ogni salvataggio può aggiungere in fondo solo quello che è cambiato, con un indice di dove stanno i
 * suoi pezzi: si parte dall'ultimo e si risale, e di ogni pezzo vale il primo che si trova, così le versioni superate non compaiono.
 */
internal class PptFile(val container: CompoundFile) : Closeable {
    /** Il posto di ogni pezzo (documento, slide, mastri, note) dal suo numero. */
    private val places = HashMap<Int, Long>()
    private val length = container.size(STREAM)
    val document: PptRecord

    init {
        var documentId = 0
        var at = lastEdit()
        // ogni salvataggio ha un indice suo: tutti insieme non sono più lunghi del file
        var left = length
        while (at in 0..<length) {
            val edit = record(at, SMALL)?.takeIf { it.type == PptRecord.USER_EDIT && it.size >= 28 } ?: break
            if (edit.size >= 32 && edit.i32(28) != 0) throw encrypted()
            if (documentId == 0) documentId = edit.i32(16)
            record(edit.i32(12).toLong() and MASK, DIRECTORY)?.takeIf { it.type == PptRecord.PERSIST_DIRECTORY }?.let {
                left -= it.size
                directory(it)
            }
            if (left < 0) break
            val previous = edit.i32(8).toLong() and MASK
            // i salvataggi vanno all'indietro: uno che non lo fa sarebbe un giro senza fine
            if (previous == 0L || previous >= at) break
            at = previous
        }
        document = part(documentId)?.takeIf { it.type == PptRecord.DOCUMENT } ?: throw damaged()
    }

    /** Il pezzo numero [id]; null se non c'è. */
    fun part(id: Int): PptRecord? = places[id]?.let { record(it, MAX_PART) }

    override fun close() = container.close()

    private fun directory(r: PptRecord) {
        var at = 0
        while (at + 4 <= r.size) {
            val entry = r.i32(at)
            at += 4
            val first = entry and 0xFFFFF
            for (i in 0 until (entry ushr 20)) {
                if (at + 4 > r.size) return
                places.putIfAbsent(first + i, r.i32(at).toLong() and MASK)
                at += 4
            }
        }
    }

    /** Dove comincia l'ultimo salvataggio: lo dice «Current User»; se manca si cerca fra i record. */
    private fun lastEdit(): Long {
        if (container.exists(USER) && container.size(USER) >= 20) {
            val user = container.bytes(USER, 1 shl 20)
            if (user.size >= 20 && user.u16(2) == 4086) {
                if (user.i32(12) == ENCRYPTED) throw encrypted()
                val at = user.i32(16).toLong() and MASK
                if (record(at, SMALL)?.type == PptRecord.USER_EDIT) return at
            }
        }
        var last = -1L
        var at = 0L
        container.stream(STREAM).buffered(64 * 1024).use { input ->
            val header = ByteArray(PptRecord.HEADER)
            while (fill(input, header) == header.size) {
                if (header.u16(2) == PptRecord.USER_EDIT) last = at
                val size = header.i32(4).toLong() and MASK
                if (!skip(input, size)) break
                at += header.size + size
            }
        }
        return last
    }

    /** Il record che comincia in [at]; null se è fuori dal flusso o più lungo di [limit]. */
    private fun record(at: Long, limit: Int): PptRecord? {
        if (at < 0 || at + PptRecord.HEADER > length) return null
        container.stream(STREAM).use { input ->
            if (!skip(input, at)) return null
            val header = ByteArray(PptRecord.HEADER)
            if (fill(input, header) < header.size) return null
            val size = minOf(header.i32(4).toLong() and MASK, length - at - header.size)
            if (size > limit) return null
            val data = header.copyOf(header.size + size.toInt())
            val body = ByteArray(size.toInt())
            val n = fill(input, body)
            body.copyInto(data, header.size)
            return PptRecord.read(data, 0, header.size + n)
        }
    }

    companion object {
        private const val STREAM = "PowerPoint Document"
        private const val USER = "Current User"
        private const val MASK = 0xFFFFFFFFL
        private const val ENCRYPTED = 0xF3D1C4DF.toInt()
        private const val SMALL = 1024
        private const val DIRECTORY = 16 shl 20
        private const val MAX_PART = 40 shl 20

        fun open(container: CompoundFile): PptFile {
            if (container.exists("EncryptedPackage") || container.exists("EncryptedSummary")) throw encrypted()
            if (!container.exists(STREAM)) throw UnreadableException(if (container.exists("PP40")) tr(R.string.office_powerpoint_too_old) else tr(R.string.office_no_presentation))
            return try {
                PptFile(container)
            } catch (e: IndexOutOfBoundsException) {
                throw damaged()
            }
        }

        fun damaged() = UnreadableException(tr(R.string.common_file_damaged))

        private fun encrypted() = UnreadableException(tr(R.string.common_password_protected))

        fun fill(input: InputStream, into: ByteArray): Int {
            var n = 0
            while (n < into.size) {
                val r = input.read(into, n, into.size - n)
                if (r < 0) break
                n += r
            }
            return n
        }

        fun skip(input: InputStream, count: Long): Boolean {
            var left = count
            while (left > 0) {
                val n = input.skip(left)
                if (n <= 0) return false
                left -= n
            }
            return true
        }
    }
}
