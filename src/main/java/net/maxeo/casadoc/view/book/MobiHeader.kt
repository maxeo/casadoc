package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * L'intestazione di un libro nel blocco [base], che nei file misti (Mobipocket più KF8) è quello dove comincia la metà KF8:
 * i numeri di blocco scritti dentro contano da lì.
 */
class MobiHeader(private val db: PalmDatabase, val base: Int) {
    private val b = db.record(base)
    private val length = if (b.startsWith("MOBI", 16)) b.u32(20).toInt().coerceIn(0, b.size) else 0

    val compression = b.u16(0)
    val textLength = b.u32(4)
    val records = b.u16(8)
    val encrypted = b.u16(12) != 0
    val isMobi = length > 0
    val version = if (isMobi) b.u32(36).toInt() else 0
    val charset: Charset = if (isMobi && b.u32(28) == 65001L) Charsets.UTF_8 else charset("windows-1252")
    val uid = b.u32(32)
    val firstImage = field(108)
    private val huffman = field(112)
    private val huffmanCount = field(116)

    // da qui in poi il significato dipende dalla versione
    val fdst = field(192)
    private val extra = if (isMobi && length >= 0xE4 && version >= 5) b.u16(242) else 0
    val contents = field(244)
    val fragments = field(248)
    val skeletons = field(252)

    private val exth = HashMap<Int, ByteArray>()
    private val authors = ArrayList<String>()

    init {
        val at = 16 + length
        if (isMobi && b.u32(128) and 0x40 != 0L && b.startsWith("EXTH", at)) {
            var i = at + 12
            for (n in 0 until minOf(2000, b.u32(at + 8).toInt())) {
                val size = b.u32(i + 4).toInt()
                if (size < 8 || i + size > b.size) break
                val data = b.copyOfRange(i + 8, i + size)
                if (b.u32(i).toInt() == AUTHOR) authors += text(data) else exth.putIfAbsent(b.u32(i).toInt(), data)
                i += size
            }
        }
    }

    val title: String = Book.oneLine(exth[TITLE]?.let(::text) ?: fullName() ?: db.name.replace('_', ' '))
    val author: String get() = authors.filter { it.isNotBlank() }.take(4).joinToString(", ") { Book.oneLine(it) }
    val language: String? get() = exth[LANGUAGE]?.let(::text)?.trim()

    /** Dove comincia la metà KF8 di un file misto. */
    val boundary: Int get() = exth[BOUNDARY]?.index(0) ?: -1

    /** La copertina, contata dalla prima immagine. */
    val cover: Int get() = exth[COVER]?.index(0) ?: -1

    private fun field(at: Int) = if (at + 4 <= 16 + length) b.index(at) else -1

    private fun fullName(): String? {
        val at = b.u32(84).toInt()
        val size = b.u32(88).toInt()
        return if (isMobi && at > 0 && size in 1..2000 && at + size <= b.size) text(b.copyOfRange(at, at + size)).takeIf { it.isNotBlank() } else null
    }

    private fun text(data: ByteArray) = Entities.decode(String(data, charset).trim('\u0000'))

    /** Tutto il testo del libro, così com'è nel file. */
    fun text(): ByteArray {
        if (textLength > MAX_TEXT) throw UnreadableException(tr(R.string.common_file_too_large_here))
        val method = when (compression) {
            MobiText.PLAIN -> MobiText { data, size -> data.copyOf(size) }
            MobiText.PALMDOC -> MobiText.palmDoc
            MobiText.HUFFMAN -> HuffmanText(db.record(base + huffman), (1 until minOf(huffmanCount, 1000)).map { db.record(base + huffman + it) })
            else -> throw UnreadableException(tr(R.string.book_unknown_compression))
        }
        val out = ByteArrayOutputStream(textLength.toInt() + 4096)
        for (i in 1..records) {
            val data = db.recordOrNull(base + i) ?: if (out.size() > 0) break else db.record(base + i)
            val part = method.unpack(data, data.size - MobiText.trailing(data, extra))
            out.write(part, 0, part.size)
            if (out.size() > MAX_TEXT) throw UnreadableException(tr(R.string.common_file_too_large_here))
        }
        return out.toByteArray()
    }

    private companion object {
        const val AUTHOR = 100
        const val BOUNDARY = 121
        const val COVER = 201
        const val TITLE = 503
        const val LANGUAGE = 524
        const val MAX_TEXT = 48 shl 20
    }
}
