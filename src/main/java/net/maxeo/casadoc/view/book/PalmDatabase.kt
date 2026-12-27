package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.Closeable
import java.io.File

/** Il contenitore dei libri per Palm e Kindle: un elenco di blocchi numerati, letti uno alla volta. */
class PalmDatabase private constructor(private val file: ContentInput, val name: String, val kind: String, private val offsets: LongArray) : Closeable {
    val size: Int get() = offsets.size

    fun record(index: Int): ByteArray {
        if (index !in offsets.indices) throw UnreadableException(tr(R.string.common_file_damaged))
        val from = offsets[index]
        val to = if (index + 1 < offsets.size) offsets[index + 1] else file.length()
        if (from > to || to > file.length() || to - from > MAX_RECORD) throw UnreadableException(tr(R.string.book_incomplete))
        val out = ByteArray((to - from).toInt())
        file.seek(from)
        file.readFully(out)
        return out
    }

    /** Come [record], ma null se il blocco non c'è o è rovinato. */
    fun recordOrNull(index: Int): ByteArray? = try {
        record(index)
    } catch (e: UnreadableException) {
        null
    }

    override fun close() = file.close()

    companion object {
        private const val HEADER = 78
        private const val MAX_RECORD = 64L shl 20

        fun open(source: File): PalmDatabase = open(source.content())

        fun open(source: Content): PalmDatabase {
            if (source.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
            val file = source.input()
            try {
                val head = ByteArray(HEADER)
                if (file.length() < HEADER) throw UnreadableException(tr(R.string.book_not_a_book))
                file.readFully(head)
                val count = head.u16(76)
                if (count == 0 || HEADER + count * 8L > file.length()) throw UnreadableException(tr(R.string.book_not_a_book))
                val list = ByteArray(count * 8)
                file.readFully(list)
                return PalmDatabase(file, String(head, 0, 32, Charsets.ISO_8859_1).substringBefore('\u0000'), String(head, 60, 8, Charsets.ISO_8859_1), LongArray(count) { list.u32(it * 8) })
            } catch (e: Throwable) {
                file.close()
                throw e
            }
        }
    }
}

/** Numeri scritti dal byte più grande; fuori dal blocco valgono zero, così un'intestazione corta non è un errore. */
internal fun ByteArray.u8(at: Int) = if (at in indices) this[at].toInt() and 0xFF else 0

internal fun ByteArray.u16(at: Int) = u8(at) shl 8 or u8(at + 1)

internal fun ByteArray.u32(at: Int) = u16(at).toLong() shl 16 or u16(at + 2).toLong()

/** Un numero che indica un blocco; -1 quando manca (0xFFFFFFFF). */
internal fun ByteArray.index(at: Int): Int = if (at + 4 > size) -1 else u32(at).let { if (it > 0xFFFFFF) -1 else it.toInt() }

internal fun ByteArray.startsWith(s: String, at: Int = 0) = at >= 0 && size >= at + s.length && s.indices.all { this[at + it] == s[it].code.toByte() }
