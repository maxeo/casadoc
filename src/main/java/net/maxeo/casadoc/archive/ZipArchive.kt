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
import java.util.BitSet
import java.util.zip.ZipEntry

/**
 * Uno zip normale: ogni file si legge da solo, senza passare da quelli prima. [special] sono i nomi dei collegamenti e dei dispositivi, [odd] le
 * posizioni delle voci che nell'archivio hanno un nome diverso da quello ripulito.
 */
internal class ZipArchive private constructor(private val zip: ZipSource, private val special: Set<String>, private val odd: BitSet, tree: EntryTree, beyond: Boolean) : TreeArchive(tree, beyond, beyond) {
    override val direct get() = true

    // le ZipEntry non si tengono, che pesano più dell'elenco: si richiedono col nome, o scorrendo l'indice se il nome ripulito non basta
    override fun each(items: List<Item>, use: (Item, () -> InputStream) -> Unit) {
        if (items.none { odd[it.index] }) return items.forEach { i -> use(i) { content(zip.entry(i.path) ?: throw IOException()) } }
        var next = 0
        for ((i, e) in zip.entries().withIndex()) {
            if (next == items.size) return
            if (i == items[next].index) use(items[next++]) { content(e) }
        }
    }

    override fun stream(use: (Found, () -> InputStream) -> Unit): Boolean {
        val entries = zip.entries().iterator()
        var i = 0
        while (true) {
            val e = try {
                if (entries.hasNext()) entries.next() else return true
            } catch (e: Exception) {
                // un nome che Java non accetta: più in là non si va
                return false
            }
            found(i++, e, special)?.let { f -> use(f) { content(e) } }
        }
    }

    override fun wholeSize() = zip.entries().sumOf { maxOf(0, it.size) }

    private fun content(e: ZipEntry): InputStream = Measured(zip.stream(e) ?: throw IOException(), e, wrapped = true)

    override fun close() = zip.close()

    companion object {
        /** null se non è uno zip o è uno di quelli che Java non sa leggere: cifrato, compresso in modi rari, rovinato. */
        fun open(file: Content, max: Int = MAX_ENTRIES): ZipArchive? {
            var zip: ZipSource? = null
            try {
                val directory = ZipDirectory.read(file)?.takeIf { it.plain } ?: return null
                zip = ZipSource.open(file, directory.charset)
                val tree = EntryTree()
                val odd = BitSet()
                var beyond = false
                for ((i, e) in zip.entries().withIndex()) {
                    if (i >= max || tree.full) {
                        beyond = true
                        break
                    }
                    val found = found(i, e, directory.special) ?: continue
                    if (e.name != found.path.joinToString("/", postfix = if (found.folder) "/" else "")) odd.set(i)
                    tree.add(found)
                }
                return ZipArchive(zip, directory.special, odd, tree.close(), beyond)
            } catch (e: Exception) {
                // IOException, ma anche IllegalArgumentException per i nomi: Android rifiuta gli zip con «..» dentro
                zip?.close()
                return null
            }
        }

        /** null se è una voce da saltare. */
        private fun found(i: Int, e: ZipEntry, special: Set<String>) =
            if (e.name in special) null else Names.split(e.name)?.let { Found(i, it, e.isDirectory, maxOf(0, e.size), maxOf(0, e.time)) }
    }
}

/** Quello che ZipFile non dice e serve sapere prima di usarlo, letto dall'indice in fondo al file. */
internal class ZipDirectory(val plain: Boolean, val charset: java.nio.charset.Charset, val special: Set<String>) {
    private class Record(val name: ByteArray, val utf8: Boolean)

    companion object {
        private const val END = 22

        fun read(file: Content): ZipDirectory? {
            val start = file.input().use { f ->
                if (f.length() < END || f.read() != 'P'.code || f.read() != 'K'.code) return null
                start(f) ?: return null
            }
            var plain = true
            var modern = true
            val special = ArrayList<Record>()
            file.input().use { f ->
                f.seek(start)
                val input = DataInputStream(BufferedInputStream(f.rest(), 1 shl 16))
                val h = ByteArray(46)
                // tutte, anche oltre quelle che si mostrano: si estraggono lo stesso, ma i collegamenti no
                while (true) {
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
                    val utf8 = flags and 0x800 != 0
                    if (!utf8 && modern && !Names.isUtf8(name)) modern = false
                    if (type != 0 && type != 8 && type != 4) special += Record(name, utf8)
                }
            }
            val charset = if (modern) Charsets.UTF_8 else Names.LEGACY
            return ZipDirectory(plain, charset, special.mapTo(HashSet()) { String(it.name, if (it.utf8) Charsets.UTF_8 else charset) })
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
