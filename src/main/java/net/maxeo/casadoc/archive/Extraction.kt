package net.maxeo.casadoc.archive

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlin.random.Random

/**
 * Scrive in [folder] i file di un archivio senza mai uscirne, senza sostituire niente e lasciando libero lo spazio di riserva,
 * qualunque misura dichiari l'archivio. Delle cartelle di ogni voce le prime [skip] non si ricreano.
 */
internal class Extraction(private val folder: File, private val skip: Int, private val total: Long, private val progress: Progress) {
    /** Una cartella sul disco, [made] se non c'era. Sa quali file ci si sono scritti, coi nomi che hanno nell'archivio. */
    private class Place(val disk: File, val made: Boolean) {
        private val written = PackedNames()

        /** I pochi che sul disco non si chiamano come dice [Names.forDisk], perché il nome era preso. */
        private val renamed = HashMap<String, String>()

        /** Il file scritto qui per la voce [name], se c'è. */
        fun fileOf(name: String): File? = if (name in written) File(disk, renamed[name] ?: Names.forDisk(name)) else null

        fun wrote(name: String, file: File) {
            written += name
            if (file.name != Names.forDisk(name)) renamed[name] = file.name
        }

        fun lost(name: String) {
            written -= name
            renamed -= name
        }

        fun clear() = written.forEach { File(disk, renamed[it] ?: Names.forDisk(it)).delete() }
    }

    private val root = Place(folder, false)
    private val folders = LinkedHashMap<Folder, Place>()
    private val copies = HashMap<File, Int>()
    private var done = 0L
    private var good = 0
    private val damaged = ArrayList<String>()

    /** Vero se ci si è fermati perché le cartelle sono troppe. */
    var crowded = false
        private set

    init {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cartella non creata")
        if (total > folder.usableSpace - CasadocReader.RESERVE) throw StorageException(NO_SPACE)
    }

    fun folder(f: Folder) {
        place(f)
    }

    private fun place(f: Folder): Place = if (f.depth <= skip) root else folders.getOrPut(f) {
        val parent = place(f.parent!!).disk
        val name = Names.forDisk(f.name)
        val here = File(parent, name).let { if (it.exists() && !it.isDirectory) free(parent, name) else it }
        val made = !here.isDirectory
        if (made) {
            progress.step(done, total, name)
            if (folders.size >= MAX_FOLDERS) {
                crowded = true
                throw CasadocException(UiText(R.string.archive_too_many_folders))
            }
            try {
                Files.createDirectory(here.toPath())
            } catch (e: IOException) {
                throw if (isFull(e, parent)) StorageException(NO_SPACE) else e
            }
        }
        Place(here, made)
    }

    fun file(item: Item, open: () -> InputStream) {
        progress.step(done, total, item.name)
        val before = done
        val place = place(item.parent!!)
        val name = Names.forDisk(item.name)
        // la stessa voce un'altra volta, che senza l'elenco non si sa prima: vale l'ultima, e si toglie quella scritta qui, mai un file che c'era
        val target = place.fileOf(item.name)?.also {
            it.delete()
            good--
        } ?: free(place.disk, name).also { place.wrote(item.name, it) }
        try {
            open().use { input ->
                write(input, target) { n ->
                    done += n
                    progress.step(done, total, item.name)
                }
            }
            if (item.modified > 0) target.setLastModified(item.modified)
            good++
        } catch (e: IOException) {
            target.delete()
            place.lost(item.name)
            if (target.name == name) copies.putIfAbsent(target, 2)
            if (e is StorageException) throw e
            damaged += item.name
            done = before + item.size
        }
    }

    /** I file che non si sono potuti nemmeno raggiungere. */
    fun lost(items: List<Item>) {
        damaged += items.map { it.name }
    }

    fun finish() {
        if (damaged.isNotEmpty()) throw DamagedException(damaged, good == 0)
        progress.step(done, done, "")
    }

    /** Toglie quello che si è scritto: di un'estrazione annullata non resta niente. */
    fun undo() {
        for (p in folders.values + root) p.clear()
        for (p in folders.values.reversed()) if (p.made) p.disk.delete()
    }

    private fun free(parent: File, name: String): File {
        val extension = name.substringAfterLast('.', "").let { if (it.isEmpty() || it.length == name.length - 1) "" else ".$it" }
        // tante voci con lo stesso nome: si riparte dall'ultimo numero dato, senza riprovare quelli prima
        val own = File(parent, name)
        var n = copies[own] ?: 1
        while (true) {
            val file = if (n == 1) own else File(parent, "${name.removeSuffix(extension)} ($n)$extension")
            n++
            // il primo di un nome non si segna: sono tanti, e che c'è lo dice il disco
            if (!file.exists()) return file.also { if (n > 2) copies[own] = n }
        }
    }

    companion object {
        private const val MAX_FOLDERS = 50_000
        val NO_SPACE = UiText(R.string.common_no_space_on_phone)

        /** Vero se [e] viene dal telefono pieno: anche di file, che possono finire i posti prima dei byte. */
        private fun isFull(e: IOException, folder: File) = folder.usableSpace < CasadocReader.RESERVE || "No space left on device" in e.message.orEmpty()

        /** Copia [input] in [target], che se non riesce non resta. */
        fun write(input: InputStream, target: File, wrote: (Int) -> Unit = {}) {
            try {
                RoomyOutput(target).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        wrote(n)
                    }
                }
            } catch (e: Throwable) {
                target.delete()
                throw if (e is IOException && isFull(e, target.absoluteFile.parentFile!!)) StorageException(NO_SPACE) else e
            }
        }
    }
}

/**
 * Un insieme di nomi, uno in fila all'altro in un solo array: possono essere centinaia di migliaia, e come stringhe in una mappa peserebbero tre
 * volte tanto. Un nome non contiene mai il carattere zero, che qui li separa.
 */
internal class PackedNames {
    private var bytes = ByteArray(32)
    private var end = 0

    /** Dove comincia ogni nome in [bytes], più uno; 0 è un posto libero, [GONE] uno tolto. */
    private var slots = IntArray(8)
    private var used = 0

    operator fun contains(name: String) = find(name.toByteArray()) >= 0

    operator fun plusAssign(name: String) {
        val b = name.toByteArray()
        if (find(b) >= 0) return
        if ((used + 1) * 4 > slots.size * 3) {
            val old = slots
            slots = IntArray(old.size * 2)
            used = 0
            for (at in old) if (at > 0) put(at, hash(bytes, at - 1))
        }
        if (end + b.size + 1 > bytes.size) bytes = bytes.copyOf(maxOf(end + b.size + 1, bytes.size + bytes.size / 2))
        b.copyInto(bytes, end)
        put(end + 1, hash(bytes, end))
        end += b.size + 1
    }

    operator fun minusAssign(name: String) {
        val i = find(name.toByteArray())
        if (i >= 0) slots[i] = GONE
    }

    fun forEach(use: (String) -> Unit) {
        for (at in slots) if (at > 0) use(String(bytes, at - 1, bytes.indexOfZero(at - 1) - at + 1))
    }

    private fun put(at: Int, hash: Int) {
        var i = hash and slots.size - 1
        while (slots[i] != 0) i = i + 1 and slots.size - 1
        slots[i] = at
        used++
    }

    private fun find(name: ByteArray): Int {
        var i = hash(name, 0) and slots.size - 1
        while (slots[i] != 0) {
            if (slots[i] > 0 && same(name, slots[i] - 1)) return i
            i = i + 1 and slots.size - 1
        }
        return -1
    }

    private fun same(name: ByteArray, at: Int): Boolean {
        for (i in name.indices) if (bytes[at + i] != name[i]) return false
        return bytes[at + name.size] == 0.toByte()
    }

    // il moltiplicatore cambia ogni volta: nomi scelti apposta per finire tutti nello stesso posto non se ne possono preparare
    private fun hash(b: ByteArray, from: Int): Int {
        var h = 1
        var i = from
        while (i < b.size && b[i] != 0.toByte()) h = h * SALT + b[i++]
        return h xor (h ushr 15)
    }

    private fun ByteArray.indexOfZero(from: Int): Int {
        var i = from
        while (this[i] != 0.toByte()) i++
        return i
    }

    private companion object {
        const val GONE = -1
        val SALT = Random.nextInt() or 1
    }
}

/** Un file in scrittura che si ferma prima di riempire il telefono. */
internal class RoomyOutput(private val file: File, stream: OutputStream = file.outputStream()) : FilterOutputStream(stream) {
    private var size = 0L

    init {
        check()
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (size ushr 22 != (size + len) ushr 22) check()
        out.write(b, off, len)
        size += len
    }

    private fun check() {
        if (file.usableSpace < CasadocReader.RESERVE) {
            out.close()
            throw StorageException(Extraction.NO_SPACE)
        }
    }
}
