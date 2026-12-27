package net.maxeo.casadoc.view.cfb

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.InputStream

/**
 * Il contenitore OLE/CFB dei vecchi file di Microsoft (doc, xls, ppt, msg): cartelle e flussi dentro un file, in sola lettura.
 *
 * Un percorso è fatto di nomi separati da `/`, senza distinguere maiuscole; quello vuoto è la radice. [size], [bytes] e [stream]
 * di un flusso che non c'è danno [UnreadableException]: prima si chiede [exists]. Un flusso si legge un settore alla volta e, se
 * il file è tagliato, finisce prima della sua [size]. In memoria stanno solo le tabelle dei settori e l'elenco dei nomi.
 */
class CompoundFile private constructor(private val file: ContentInput) : Closeable {
    private class Entry(val name: String, val type: Int, val left: Int, val right: Int, val child: Int, val start: Int, val size: Long) {
        // LinkedHashMap: l'elenco resta nell'ordine del file
        val children = LinkedHashMap<String, Entry>()
        val folder get() = type != STREAM
    }

    private val length = file.length()
    private val sectorSize: Int
    private val miniCutoff: Long
    private val sectorCount: Int
    private val fat: IntArray
    private val miniFat: IntArray
    private val miniSectors: IntArray
    private val root: Entry

    init {
        val header = ByteArray(512)
        if (length < 512) throw notCompound()
        file.readFully(header)
        if (!isCompound(header)) throw notCompound()
        val shift = header.u16(30)
        if (shift != 9 && shift != 12) throw damaged()
        sectorSize = 1 shl shift
        miniCutoff = header.u32(56)
        // il primo settore viene dopo l'intestazione, che ne occupa uno
        sectorCount = ((length + sectorSize - 1) / sectorSize - 1).coerceIn(0, Int.MAX_VALUE.toLong() / 2).toInt()
        fat = table(fatSectors(header), sectorCount)
        miniFat = table(chain(header.i32(60), sectorCount), Int.MAX_VALUE)
        val entries = entries(chain(header.i32(48), sectorCount), header.u16(26) == 3)
        root = entries.firstOrNull()?.takeIf { it.type == ROOT } ?: throw damaged()
        miniSectors = chain(root.start, ((minOf(root.size, length) + sectorSize - 1) / sectorSize).toInt())
        link(entries)
    }

    /** I nomi di quello che c'è in una cartella; niente se la cartella non c'è. */
    fun list(path: String = ""): List<String> = entry(path)?.children?.values?.map { it.name }.orEmpty()

    fun exists(path: String): Boolean = entry(path) != null

    fun isFolder(path: String): Boolean = entry(path)?.folder == true

    /** Quanto è lungo un flusso, mai più del file che lo contiene. */
    fun size(path: String): Long = flow(path).size

    /** Tutto un flusso in memoria; oltre [limit] byte dà [UnreadableException]. */
    fun bytes(path: String, limit: Int = 64 shl 20): ByteArray {
        if (size(path) > limit) throw UnreadableException(tr(R.string.common_file_too_large))
        return stream(path).use { it.readBytes() }
    }

    fun stream(path: String): InputStream = flow(path).let { if (it.size < miniCutoff) ChainStream(it, miniFat, MINI_SECTOR) else ChainStream(it, fat, sectorSize) }

    override fun close() = file.close()

    private fun entry(path: String): Entry? {
        var at = root
        for (name in path.split('/')) if (name.isNotEmpty()) at = at.children[name.uppercase()] ?: return null
        return at
    }

    private fun flow(path: String) = entry(path)?.takeIf { !it.folder } ?: throw UnreadableException(tr(R.string.office_part_missing))

    // ---------------------------------------------------------------- settori

    /** Legge fino a [count] byte dal settore [sector]; quelli oltre la fine del file mancano. */
    private fun read(sector: Int, from: Int, into: ByteArray, at: Int, count: Int): Int {
        if (sector !in 0 until sectorCount) return -1
        synchronized(file) {
            file.seek((sector + 1L) * sectorSize + from)
            var done = 0
            while (done < count) {
                val n = file.read(into, at + done, count - done)
                if (n < 0) break
                done += n
            }
            return if (done == 0) -1 else done
        }
    }

    /** I settori con la tabella (FAT): i primi 109 li elenca l'intestazione, gli altri una catena di settori (DIFAT). */
    private fun fatSectors(header: ByteArray): IntArray {
        val perSector = sectorSize / 4
        // quanti ne servono per tutto il file: di più li può dichiarare solo un file rovinato
        val needed = (sectorCount + perSector - 1) / perSector
        val sectors = ArrayList<Int>()
        for (i in 0 until 109) if (sectors.size < needed) header.i32(76 + i * 4).let { if (it >= 0) sectors += it }
        var next = header.i32(68)
        var steps = 0
        val data = ByteArray(sectorSize)
        while (sectors.size < needed && next >= 0 && steps++ <= needed) {
            data.fill(-1)
            if (read(next, 0, data, 0, sectorSize) < 0) break
            for (i in 0 until perSector - 1) if (sectors.size < needed) data.i32(i * 4).let { if (it >= 0) sectors += it }
            next = data.i32(sectorSize - 4)
        }
        return sectors.toIntArray()
    }

    private fun table(sectors: IntArray, limit: Int): IntArray {
        val perSector = sectorSize / 4
        val table = IntArray(minOf(sectors.size.toLong() * perSector, limit.toLong()).toInt()) { END }
        val data = ByteArray(sectorSize)
        sectors.forEachIndexed { s, sector ->
            data.fill(-1)
            read(sector, 0, data, 0, sectorSize)
            for (i in 0 until perSector) if (s * perSector + i < table.size) table[s * perSector + i] = data.i32(i * 4)
        }
        return table
    }

    /** I settori di una catena, al più [limit]: un anello si ferma lì. */
    private fun chain(start: Int, limit: Int): IntArray {
        var out = IntArray(16)
        var n = 0
        var at = start
        while (n < limit && at in 0 until sectorCount) {
            if (n == out.size) out = out.copyOf(minOf(n * 2, limit))
            out[n++] = at
            at = if (at < fat.size) fat[at] else END
        }
        return out.copyOf(n)
    }

    // ---------------------------------------------------------------- cartelle

    private fun entries(sectors: IntArray, old: Boolean): List<Entry> {
        val out = ArrayList<Entry>()
        val data = ByteArray(sectorSize)
        for (sector in sectors) {
            data.fill(0)
            if (read(sector, 0, data, 0, sectorSize) < 0) break
            for (at in 0 until sectorSize step 128) {
                val name = String(data, at, (data.u16(at + 64) - 2).coerceIn(0, 62), Charsets.UTF_16LE)
                // nella versione 3 la metà alta della misura può essere sporca
                val size = if (old) data.u32(at + 120) else data.i64(at + 120)
                out += Entry(name, data.u8(at + 66), data.i32(at + 68), data.i32(at + 72), data.i32(at + 76), data.i32(at + 116), if (size < 0) 0 else minOf(size, length))
            }
            // un anello nella catena delle cartelle ripeterebbe sempre le stesse
            if (out.size >= MAX_ENTRIES) break
        }
        return out
    }

    /** Mette ogni voce nella sua cartella. Una voce già vista non si ripete: così gli anelli finiscono. */
    private fun link(entries: List<Entry>) {
        val seen = BooleanArray(entries.size)
        seen[0] = true
        val folders = ArrayDeque(listOf(root))
        while (folders.isNotEmpty()) {
            val folder = folders.removeFirst()
            val found = ArrayList<Int>()
            val todo = ArrayDeque(listOf(folder.child))
            while (todo.isNotEmpty()) {
                val i = todo.removeLast()
                if (i !in entries.indices || seen[i]) continue
                seen[i] = true
                val e = entries[i]
                if (e.type == STREAM || e.type == STORAGE) found += i
                todo += e.left
                todo += e.right
            }
            for (i in found.sorted()) {
                val e = entries[i]
                if (folder.children.putIfAbsent(e.name.uppercase(), e) == null && e.folder) folders += e
            }
        }
    }

    // ---------------------------------------------------------------- flussi

    /** Un flusso letto settore per settore; quelli corti stanno a pezzetti da 64 byte dentro il flusso della radice. */
    private inner class ChainStream(entry: Entry, private val table: IntArray, private val unit: Int) : InputStream() {
        private var sector = entry.start
        private var offset = 0
        private var left = entry.size
        private val one = ByteArray(1)

        override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one.u8(0)

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left <= 0 || !settle()) return -1
            val want = minOf(len.toLong(), left, (unit - offset).toLong()).toInt()
            val n = if (unit == sectorSize) read(sector, offset, b, off, want) else {
                val at = sector.toLong() * MINI_SECTOR + offset
                val inside = (at / sectorSize).toInt()
                if (inside < miniSectors.size) read(miniSectors[inside], (at % sectorSize).toInt(), b, off, want) else -1
            }
            if (n < 0) left = 0
            else {
                offset += n
                left -= n
            }
            return n
        }

        override fun skip(n: Long): Long {
            var done = 0L
            while (done < n && left > 0 && settle()) {
                val step = minOf(n - done, left, (unit - offset).toLong())
                offset += step.toInt()
                left -= step
                done += step
            }
            return done
        }

        override fun available(): Int = if (left > 0) minOf(left, (unit - offset).toLong()).toInt() else 0

        /** Finito un settore passa al prossimo; falso se la catena si interrompe. */
        private fun settle(): Boolean {
            if (offset == unit) {
                sector = if (sector in table.indices) table[sector] else END
                offset = 0
            }
            return sector >= 0
        }
    }

    companion object {
        private const val STORAGE = 1
        private const val STREAM = 2
        private const val ROOT = 5
        private const val END = -2
        private const val MINI_SECTOR = 64
        private const val MAX_ENTRIES = 200_000
        private val MAGIC = intArrayOf(0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1)

        /** Se i primi byte di un file sono quelli di questo contenitore. */
        fun isCompound(start: ByteArray): Boolean = start.size >= MAGIC.size && MAGIC.indices.all { start.u8(it) == MAGIC[it] }

        fun open(file: File): CompoundFile = open(file.content())

        fun open(file: Content): CompoundFile {
            val input = file.input()
            try {
                return CompoundFile(input)
            } catch (e: Throwable) {
                input.close()
                throw if (e is EOFException || e is IndexOutOfBoundsException) damaged(e) else e
            }
        }

        private fun notCompound() = UnreadableException(tr(R.string.office_wrong_type_or_damaged))

        private fun damaged(cause: Throwable? = null) = UnreadableException(tr(R.string.common_file_damaged), cause)
    }
}
