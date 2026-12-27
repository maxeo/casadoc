package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.content.readBytes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.InflaterInputStream

/** Un carattere dentro un file: dà le tabelle che si chiedono, senza tenere il resto in memoria. */
internal class FontFace(private val read: (String) -> ByteArray?, val type: String, val bytes: () -> ByteArray?) {
    fun table(tag: String): ByteBuffer? = runCatching { read(tag) }.getOrNull()?.let(ByteBuffer::wrap)
}

/** Apre i contenitori dei caratteri: ttf e otf, raccolte ttc, woff e woff2. */
internal object FontFile {
    private const val MAX_TABLE = 8 shl 20
    private const val MAX_FONT = 48L shl 20
    private const val MAX_WOFF2 = 200L shl 20

    private class Table(val tag: String, val offset: Long, val length: Int, val original: Int = length, val sum: Int = 0)

    fun faces(file: File): List<FontFace> = faces(file.content())

    fun faces(file: Content): List<FontFace> {
        val head = part(file, 0, minOf(48, file.size).toInt()) ?: throw damaged()
        if (head.limit() < 12) throw damaged()
        val signature = tag(head)
        val whole = { if (file.size <= MAX_FONT) file.readBytes() else null }
        return try {
            when (signature) {
                "ttcf" -> List(head.getInt(8).coerceIn(0, 1000)) { i ->
                    val at = part(file, 12 + i * 4L, 4)?.getInt(0) ?: throw damaged()
                    collected(file, tables(file, at.toLong() and 0xFFFFFFFFL))
                }.ifEmpty { throw damaged() }
                "wOFF" -> listOf(woff(file, head.getShort(12).toInt() and 0xFFFF).let { FontFace(it, "font/woff", whole) })
                "wOF2" -> listOf(woff2(file, head).let { FontFace(it::get, "font/woff2", whole) })
                "\u0000\u0001\u0000\u0000", "OTTO", "true" -> {
                    val tables = tables(file, 0)
                    listOf(FontFace({ tag -> tables.firstOrNull { it.tag == tag }?.let { bytes(file, it) } }, if (signature == "OTTO") "font/otf" else "font/ttf", whole))
                }
                else -> throw UnreadableException(tr(R.string.common_wrong_type))
            }
        } catch (e: IndexOutOfBoundsException) {
            throw damaged()
        }
    }

    private fun damaged() = UnreadableException(tr(R.string.common_file_damaged))

    private fun part(file: Content, offset: Long, length: Int): ByteBuffer? = file.input().use { f ->
        if (offset < 0 || length < 0 || offset + length > f.length()) return null
        f.seek(offset)
        ByteBuffer.wrap(ByteArray(length).also(f::readFully))
    }

    private fun tag(b: ByteBuffer, at: Int = 0) = String(b.array(), at, 4, Charsets.ISO_8859_1)

    private fun bytes(file: Content, t: Table) = if (t.length in 0..MAX_TABLE) part(file, t.offset, t.length)?.array() else null

    private fun tables(file: Content, at: Long): List<Table> {
        val count = part(file, at, 6)?.getShort(4)?.toInt()?.and(0xFFFF) ?: throw damaged()
        val b = part(file, at + 12, count * 16) ?: throw damaged()
        return List(count) { i -> Table(tag(b, i * 16), b.getInt(i * 16 + 8).toLong() and 0xFFFFFFFFL, b.getInt(i * 16 + 12), sum = b.getInt(i * 16 + 4)) }
    }

    /** Un carattere di una raccolta: il browser non sa sceglierlo, quindi gli si dà un file con le sole tabelle sue. */
    private fun collected(file: Content, tables: List<Table>) = FontFace({ tag -> tables.firstOrNull { it.tag == tag }?.let { bytes(file, it) } }, "font/ttf") {
        val size = 12L + tables.size * 16 + tables.sumOf { (it.length.toLong() and 0xFFFFFFFFL) + 3 }
        if (size > MAX_FONT) null else {
            val b = ByteBuffer.allocate(size.toInt())
            val outline = if (tables.any { it.tag == "CFF " || it.tag == "CFF2" }) 0x4F54544F else 0x00010000
            val power = Integer.highestOneBit(maxOf(1, tables.size))
            b.putInt(outline).putShort(tables.size.toShort()).putShort((power * 16).toShort()).putShort(Integer.numberOfTrailingZeros(power).toShort()).putShort(((tables.size - power) * 16).toShort())
            var at = 12 + tables.size * 16
            file.input().use { f ->
                for (t in tables) {
                    b.put(t.tag.toByteArray(Charsets.ISO_8859_1)).putInt(t.sum).putInt(at).putInt(t.length)
                    f.seek(t.offset)
                    f.readFully(b.array(), at, t.length)
                    at = (at + t.length + 3) / 4 * 4
                }
            }
            b.array().copyOf(at)
        }
    }

    private fun woff(file: Content, count: Int): (String) -> ByteArray? {
        val b = part(file, 44, count * 20) ?: throw damaged()
        val tables = List(count) { i -> Table(tag(b, i * 20), b.getInt(i * 20 + 4).toLong() and 0xFFFFFFFFL, b.getInt(i * 20 + 8), b.getInt(i * 20 + 12)) }
        return { tag ->
            tables.firstOrNull { it.tag == tag }?.let { t ->
                val data = bytes(file, t)
                if (data == null || t.length == t.original) data else if (t.original !in 0..MAX_TABLE) null else InflaterInputStream(data.inputStream()).use { exactly(it, t.original) }
            }
        }
    }

    /** Nei woff2 le tabelle sono un flusso solo: si tengono le due che servono. Una raccolta, o dati rovinati, non ne danno. */
    private fun woff2(file: Content, head: ByteBuffer): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        if (tag(head, 4) == "ttcf") return out
        runCatching {
            file.stream().buffered().use { input ->
                exactly(input, 48)
                val tables = List(head.getShort(12).toInt() and 0xFFFF) {
                    val flags = input.read()
                    val known = flags and 63
                    val tag = if (known == 63) String(exactly(input, 4), Charsets.ISO_8859_1) else when (known) { 0 -> "cmap"; 5 -> "name"; 10 -> "glyf"; 11 -> "loca"; else -> "" }
                    val length = variable(input)
                    // glyf e loca sono riscritte se la versione è 0, le altre se non lo è
                    val changed = if (tag == "glyf" || tag == "loca") flags shr 6 != 3 else flags shr 6 != 0
                    tag to if (changed) variable(input) else length
                }
                require(tables.sumOf { it.second } <= MAX_WOFF2)
                BrotliInputStream(input).use { data ->
                    for ((tag, length) in tables) {
                        if (tag == "cmap" || tag == "name") out[tag] = exactly(data, length.toInt().also { require(it <= MAX_TABLE) }) else skip(data, length)
                        if (out.size == 2) break
                    }
                }
            }
        }
        return out
    }

    private fun variable(input: InputStream): Long {
        var v = 0L
        repeat(5) {
            val b = input.read()
            require(b >= 0)
            v = v shl 7 or (b and 0x7F).toLong()
            if (b and 0x80 == 0) return v
        }
        throw IllegalArgumentException()
    }

    private fun exactly(input: InputStream, length: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(length, 1 shl 16))
        copy(input, length.toLong()) { b, n -> out.write(b, 0, n) }
        return out.toByteArray()
    }

    private fun skip(input: InputStream, length: Long) = copy(input, length) { _, _ -> }

    private fun copy(input: InputStream, length: Long, each: (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(1 shl 14)
        var left = length
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            require(n > 0)
            each(buffer, n)
            left -= n
        }
    }
}
