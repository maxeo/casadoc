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

/**
 * Scrive in [folder] i file di un archivio senza mai uscirne, senza sostituire niente e lasciando libero lo spazio di riserva,
 * qualunque misura dichiari l'archivio. Delle cartelle di ogni voce le prime [skip] non si ricreano.
 */
internal class Extraction(private val folder: File, private val skip: Int, private val total: Long, private val progress: Progress) {
    private val created = ArrayList<File>()
    private val folders = HashMap<List<String>, File>()
    private val copies = HashMap<File, Int>()
    private var done = 0L
    private var good = 0
    private val damaged = ArrayList<String>()

    init {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cartella non creata")
        if (total > folder.usableSpace - CasadocReader.RESERVE) throw StorageException(NO_SPACE)
    }

    fun folder(path: List<String>): File = if (path.size <= skip) folder else folders.getOrPut(path) {
        val parent = folder(path.dropLast(1))
        val name = Names.forDisk(path.last())
        val here = File(parent, name).let { if (it.exists() && !it.isDirectory) free(parent, name) else it }
        if (!here.isDirectory) {
            progress.step(done, total, name)
            if (folders.size >= MAX_FOLDERS) throw CasadocException(UiText(R.string.archive_too_many_folders))
            if (!here.mkdir()) throw IOException("Cartella non creata")
            created += here
        }
        here
    }

    fun file(item: Item, open: () -> InputStream) {
        progress.step(done, total, item.path.last())
        val before = done
        val target = free(folder(item.path.dropLast(1)), Names.forDisk(item.path.last()))
        created += target
        try {
            open().use { input ->
                write(input, target) { n ->
                    done += n
                    progress.step(done, total, item.path.last())
                }
            }
            if (item.modified > 0) target.setLastModified(item.modified)
            good++
        } catch (e: IOException) {
            target.delete()
            created.removeAt(created.lastIndex)
            if (e is StorageException) throw e
            damaged += item.path.last()
            done = before + item.size
        }
    }

    /** I file che non si sono potuti nemmeno raggiungere. */
    fun lost(items: List<Item>) {
        damaged += items.map { it.path.last() }
    }

    fun finish() {
        if (damaged.isNotEmpty()) throw DamagedException(damaged, good == 0)
        progress.step(done, done, "")
    }

    /** Toglie quello che si è scritto: di un'estrazione annullata non resta niente. */
    fun undo() = created.asReversed().forEach { it.delete() }

    private fun free(parent: File, name: String): File {
        val extension = name.substringAfterLast('.', "").let { if (it.isEmpty() || it.length == name.length - 1) "" else ".$it" }
        // tante voci con lo stesso nome: si riparte dall'ultimo numero dato, senza riprovare quelli prima
        val own = File(parent, name)
        var n = copies[own] ?: 1
        while (true) {
            val file = if (n == 1) own else File(parent, "${name.removeSuffix(extension)} ($n)$extension")
            n++
            if (!file.exists()) return file.also { copies[own] = n }
        }
    }

    companion object {
        private const val MAX_FOLDERS = 50_000
        val NO_SPACE = UiText(R.string.common_no_space_on_phone)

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
                throw if (e is IOException && target.absoluteFile.parentFile!!.usableSpace < CasadocReader.RESERVE) StorageException(NO_SPACE) else e
            }
        }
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
