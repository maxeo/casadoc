package net.maxeo.casadoc.archive

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.Measured
import net.maxeo.casadoc.content.ZipSource
import net.maxeo.casadoc.content.input
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry

/** Uno zip normale: ogni file si legge da solo, senza passare da quelli prima. */
internal class ZipArchive private constructor(private val zip: ZipSource, private val entries: List<ZipEntry>, tree: EntryTree, truncated: Boolean) : TreeArchive(tree, truncated) {
    override val direct get() = true

    override fun each(items: List<Item>, use: (Item, () -> InputStream) -> Unit) = items.forEach { i -> use(i) { entries[i.index].let { Measured(zip.stream(it) ?: throw IOException(), it, wrapped = true) } } }

    override fun close() = zip.close()

    companion object {
        /** null se non è uno zip o è uno di quelli che Java non sa leggere: cifrato, compresso in modi rari, rovinato. */
        fun open(file: Content): ZipArchive? {
            var zip: ZipSource? = null
            try {
                val directory = ZipDirectory.read(file)?.takeIf { it.plain } ?: return null
                zip = ZipSource.open(file, directory.charset)
                val entries = zip.entries().take(MAX_ENTRIES + 1).toList()
                val items = entries.take(MAX_ENTRIES).mapIndexedNotNull { i, e ->
                    if (e.name in directory.special) return@mapIndexedNotNull null
                    Names.split(e.name)?.let { Item(i, it, e.isDirectory, maxOf(0, e.size), maxOf(0, e.time)) }
                }
                return ZipArchive(zip, entries, EntryTree(items), entries.size > MAX_ENTRIES)
            } catch (e: Exception) {
                // IOException, ma anche IllegalArgumentException per i nomi: Android rifiuta gli zip con «..» dentro
                zip?.close()
                return null
            }
        }
    }
}

/** Quello che ZipFile non dice e serve sapere prima di usarlo, letto dall'indice in fondo al file. */
internal class ZipDirectory(val plain: Boolean, val charset: java.nio.charset.Charset, val special: Set<String>) {
    private class Record(val name: ByteArray, val utf8: Boolean, val special: Boolean)

    companion object {
        private const val END = 22

        fun read(file: Content): ZipDirectory? {
            val start = file.input().use { f ->
                if (f.length() < END || f.read() != 'P'.code || f.read() != 'K'.code) return null
                start(f) ?: return null
            }
            var plain = true
            val records = ArrayList<Record>()
            file.input().use { f ->
                f.seek(start)
                val input = DataInputStream(BufferedInputStream(f.rest(), 1 shl 16))
                val h = ByteArray(46)
                while (records.size <= TreeArchive.MAX_ENTRIES) {
                    input.readFully(h, 0, 4)
                    if (h.int(0) != 0x02014b50L) break
                    input.readFully(h, 4, 42)
                    val name = ByteArray(h.short(28)).also(input::readFully)
                    var extra = h.short(30) + h.short(32)
                    while (extra > 0) extra -= input.skipBytes(extra).also { if (it <= 0) return null }
                    val flags = h.short(8)
                    if (flags and 1 != 0 || h.short(10) != ZipEntry.STORED && h.short(10) != ZipEntry.DEFLATED) plain = false
                    // fatto su Unix o su un Mac: i 16 bit alti sono il modo del file, dove collegamenti e dispositivi si riconoscono
                    val type = if (h[5].toInt() == 3 || h[5].toInt() == 19) (h.int(38) ushr 28).toInt() else 0
                    records += Record(name, flags and 0x800 != 0, type != 0 && type != 8 && type != 4)
                }
            }
            val charset = if (records.all { it.utf8 || Names.isUtf8(it.name) }) Charsets.UTF_8 else Names.LEGACY
            return ZipDirectory(plain, charset, records.filter { it.special }.map { String(it.name, if (it.utf8) Charsets.UTF_8 else charset) }.toSet())
        }

        /** Dove comincia l'indice; anche per gli zip oltre i 4 GB o i 65.535 file. */
        private fun start(f: ContentInput): Long? {
            val tail = ByteArray(minOf(f.length(), END + 65_535L).toInt())
            val from = f.length() - tail.size
            f.seek(from)
            f.readFully(tail)
            val at = (tail.size - END downTo 0).firstOrNull { tail.int(it) == 0x06054b50L } ?: return null
            if (tail.short(at + 10) != 0xffff && tail.int(at + 12) != 0xffffffffL && tail.int(at + 16) != 0xffffffffL) return (from + at - tail.int(at + 12)).takeIf { it >= 0 }
            if (at < 20 || tail.int(at - 20) != 0x07064b50L) return null
            val big = ByteArray(56)
            f.seek(tail.long(at - 12))
            f.readFully(big)
            return big.long(48).takeIf { big.int(0) == 0x06064b50L && it >= 0 }
        }

        private fun ByteArray.short(at: Int) = (this[at].toInt() and 255) or (this[at + 1].toInt() and 255 shl 8)
        private fun ByteArray.int(at: Int) = short(at).toLong() or (short(at + 2).toLong() shl 16)
        private fun ByteArray.long(at: Int) = int(at) or (int(at + 4) shl 32)
    }
}
