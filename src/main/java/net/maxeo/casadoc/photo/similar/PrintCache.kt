package net.maxeo.casadoc.photo.similar

import net.maxeo.casadoc.files.FileEntry
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Una foto già guardata; [print] manca se non si è riusciti a leggerla: non si riprova finché il file non cambia. */
class Known(val path: String, val size: Long, val modified: Long, val print: PhotoPrint?) {
    fun matches(e: FileEntry) = size == e.size && modified == e.modified
}

/** Le impronte su disco, una dietro l'altra: quelle nuove si aggiungono in fondo, così un giro interrotto non va perso. */
class PrintCache(private val file: File) {
    /** Tutte quelle scritte, per percorso; se il file è rovinato valgono quelle fino a lì, e [rewrite] rimette in ordine. */
    fun read(): Pair<Map<String, Known>, Boolean> {
        val all = HashMap<String, Known>()
        var clean = true
        if (file.isFile) try {
            DataInputStream(file.inputStream().buffered(1 shl 16)).use { d ->
                if (d.readInt() != VERSION) return emptyMap<String, Known>() to false
                while (true) {
                    val start = d.read()
                    if (start < 0) break
                    if (start != START) throw IOException()
                    val k = one(d)
                    // di una foto cambiata vale l'ultima scritta
                    if (all.put(k.path, k) != null) clean = false
                }
            }
        } catch (e: IOException) {
            clean = false
        }
        return all to (clean && file.isFile)
    }

    /** Riscrive il file con sole queste. */
    fun rewrite(all: Collection<Known>) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        try {
            DataOutputStream(part.outputStream().buffered(1 shl 16)).use { d ->
                d.writeInt(VERSION)
                all.forEach { write(d, it) }
            }
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            part.delete()
            throw e
        }
    }

    /** Per aggiungerne in fondo a un file già in ordine. */
    fun append() = Adding(DataOutputStream(FileOutputStream(file, true).buffered(1 shl 16)))

    class Adding(private val out: DataOutputStream) : Closeable by out {
        fun add(k: Known) = write(out, k)
    }

    private companion object {
        /** Da alzare quando cambia il conto delle impronte: quelle vecchie si rifanno. */
        const val VERSION = 0x43530001
        const val START = 0x5A

        fun write(d: DataOutputStream, k: Known) {
            d.writeByte(START)
            val path = k.path.toByteArray()
            d.writeInt(path.size)
            d.write(path)
            d.writeLong(k.size)
            d.writeLong(k.modified)
            val p = k.print
            d.writeByte(if (p == null) 0 else 1 or (if (p.graphic) 2 else 0) or (if (p.lossless) 4 else 0))
            if (p == null) return
            d.writeInt(p.width)
            d.writeInt(p.height)
            d.writeLong(p.taken)
            d.writeFloat(p.sharpness)
            d.write(p.luma)
            d.write(p.chroma)
        }

        fun one(d: DataInputStream): Known {
            val length = d.readInt()
            if (length !in 1..20_000) throw IOException()
            val path = String(bytes(d, length))
            val size = d.readLong()
            val modified = d.readLong()
            val flags = d.readByte().toInt()
            if (flags == 0) return Known(path, size, modified, null)
            val (w, h) = d.readInt() to d.readInt()
            if (w <= 0 || h <= 0) throw IOException()
            val taken = d.readLong()
            val sharpness = d.readFloat()
            return Known(path, size, modified, PhotoPrint(w, h, taken, sharpness, flags and 2 != 0, flags and 4 != 0, bytes(d, PhotoPrint.SIDE * PhotoPrint.SIDE), bytes(d, PhotoPrint.COLORS * PhotoPrint.COLORS * 2)))
        }

        private fun bytes(d: DataInputStream, n: Int) = ByteArray(n).also(d::readFully)
    }
}
