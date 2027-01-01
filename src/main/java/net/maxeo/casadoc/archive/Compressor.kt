package net.maxeo.casadoc.archive

import me.zhanghai.android.libarchive.ArchiveException
import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.Archives.Source
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import me.zhanghai.android.libarchive.Archive as Lib
import me.zhanghai.android.libarchive.ArchiveEntry as LibEntry

/** Crea un archivio (vedi [Archives.create]). */
internal class Compressor(private val sources: List<Source>, private val target: File, private val format: ArchiveFormat, private val level: CompressionLevel, private val password: String?, private val progress: Progress) {
    /** Chi scrive un formato. */
    private interface Output : AutoCloseable {
        /** Comincia una voce, una cartella se [folder]; dopo, i suoi byte passano da [write]. */
        fun begin(name: String, modified: Long, folder: Boolean, size: Long)
        fun write(b: ByteArray, n: Int)
        fun finish()
    }

    fun run() {
        if (password != null && format != ArchiveFormat.ZIP) throw CasadocException(UiText(R.string.archive_password_zip_only))
        val part = File(target.absoluteFile.parentFile, ".${UUID.randomUUID()}.part")
        val total = sources.sumOf { it.size }
        try {
            (if (format == ArchiveFormat.ZIP && password == null) JavaZip(part, level) else NativeOutput(part, format, level, password)).use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                for (s in sources) {
                    val title = s.name.substringAfterLast('/')
                    progress.step(done, total, title)
                    s.make?.invoke(s.file!!)
                    val size = if (s.make == null) s.size else s.file!!.length()
                    out.begin(s.name, s.modified, s.file == null, size)
                    if (s.file == null) continue
                    s.file.inputStream().use { input ->
                        // un file che cresce mentre lo si legge si ferma alla misura che si è già scritta
                        var left = size
                        while (left > 0) {
                            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                            if (n < 0) throw CasadocException(UiText(R.string.archive_changed_while_reading, title.take(60)))
                            out.write(buffer, n)
                            left -= n
                            done += n
                            progress.step(minOf(done, total), total, title)
                        }
                    }
                    if (s.make != null) s.file.delete()
                }
                out.finish()
            }
            progress.step(total, total, "")
            if (target.exists()) throw CasadocException(UiText(R.string.archive_exists_here, target.name.take(60)))
            if (!part.renameTo(target)) throw IOException("Nome non cambiato")
        } catch (e: ArchiveException) {
            throw IOException(e)
        } catch (e: LinkageError) {
            throw CasadocException(UiText(R.string.archive_cannot_create_type))
        } finally {
            part.delete()
        }
    }

    private class JavaZip(part: File, level: CompressionLevel) : Output {
        private val out = ZipOutputStream(RoomyOutput(part).buffered(64 * 1024)).apply { numberOf(level, best = 9)?.let(::setLevel) }

        override fun begin(name: String, modified: Long, folder: Boolean, size: Long) = out.putNextEntry(ZipEntry(if (folder) "$name/" else name).apply { time = modified })

        override fun write(b: ByteArray, n: Int) = out.write(b, 0, n)

        override fun finish() = out.finish()

        override fun close() {
            try {
                out.close()
            } catch (e: IOException) {
                // finish ha già detto se era andata bene
            }
        }
    }

    private class NativeOutput(private val part: File, format: ArchiveFormat, level: CompressionLevel, password: String?) : Output {
        private val archive = Lib.writeNew()
        private var finished = false
        private var written = 0L

        init {
            try {
                Lib.setCharset(archive, "UTF-8".toByteArray())
                when (format) {
                    ArchiveFormat.ZIP -> {
                        Lib.writeSetFormatZip(archive)
                        Lib.writeSetPassphrase(archive, password!!.toByteArray())
                        Lib.writeSetFormatOption(archive, "zip".toByteArray(), "encryption".toByteArray(), "aes256".toByteArray())
                        format("zip", level, best = 9)
                    }
                    ArchiveFormat.SEVEN_ZIP -> {
                        // il 7z si prepara in un file provvisorio, che senza questo finirebbe dove l'app non può scrivere
                        android.system.Os.setenv("TMPDIR", System.getProperty("java.io.tmpdir")!!, true)
                        Lib.writeSetFormat7zip(archive)
                        if (level == CompressionLevel.STORE) Lib.writeSetFormatOption(archive, "7zip".toByteArray(), "compression".toByteArray(), "store".toByteArray())
                        else format("7zip", level, BEST_LZMA)
                    }
                    ArchiveFormat.TAR_GZ -> {
                        Lib.writeSetFormatPaxRestricted(archive)
                        Lib.writeAddFilterGzip(archive)
                        filter("gzip", level, best = 9)
                    }
                    ArchiveFormat.TAR_XZ -> {
                        Lib.writeSetFormatPaxRestricted(archive)
                        Lib.writeAddFilterXz(archive)
                        filter("xz", level, BEST_LZMA)
                    }
                    ArchiveFormat.TAR -> Lib.writeSetFormatPaxRestricted(archive)
                }
                Lib.writeOpenFileName(archive, part.path.toByteArray())
            } catch (e: ArchiveException) {
                close()
                throw e
            }
        }

        private fun format(module: String, level: CompressionLevel, best: Int) {
            numberOf(level, best)?.let { Lib.writeSetFormatOption(archive, module.toByteArray(), LEVEL, it.toString().toByteArray()) }
        }

        private fun filter(module: String, level: CompressionLevel, best: Int) {
            numberOf(level, best)?.let { Lib.writeSetFilterOption(archive, module.toByteArray(), LEVEL, it.toString().toByteArray()) }
        }

        override fun begin(name: String, modified: Long, folder: Boolean, size: Long) {
            val entry = LibEntry.new1()
            try {
                LibEntry.setPathname(entry, name.toByteArray())
                LibEntry.setFiletype(entry, if (folder) LibEntry.AE_IFDIR else LibEntry.AE_IFREG)
                LibEntry.setPerm(entry, if (folder) 493 else 420) // 755 e 644
                LibEntry.setSize(entry, size)
                LibEntry.setMtime(entry, modified / 1000, 0)
                Lib.writeHeader(archive, entry)
            } finally {
                LibEntry.free(entry)
            }
        }

        override fun write(b: ByteArray, n: Int) {
            if (written ushr 22 != (written + n) ushr 22 && part.usableSpace < net.maxeo.casadoc.format.CasadocReader.RESERVE) throw StorageException(Extraction.NO_SPACE)
            written += n
            val buffer = ByteBuffer.wrap(b, 0, n)
            while (buffer.hasRemaining()) {
                val at = buffer.position()
                Lib.writeData(archive, buffer)
                if (buffer.position() == at) throw IOException("Scrittura ferma")
            }
        }

        override fun finish() {
            Lib.writeClose(archive)
            finished = true
        }

        override fun close() {
            // annullando non deve mettersi a comprimere quello che ha già
            if (!finished) runCatching { Lib.writeFail(archive) }
            runCatching { Lib.free(archive) }
        }
    }

    companion object {
        /** Le voci di [files], con tutto quello che c'è nelle cartelle. */
        fun collect(files: List<File>, only: (File) -> Boolean = { true }): List<Source> {
            val sources = ArrayList<Source>()
            val names = HashSet<String>()
            for (f in files) {
                // da cartelle diverse possono arrivare due nomi uguali
                val name = generateSequence(1) { it + 1 }.map { if (it == 1) f.name else "${f.nameWithoutExtension} ($it)" + if (f.extension.isEmpty()) "" else ".${f.extension}" }.first { it !in names }
                names += name
                collect(f, name, sources, only)
            }
            return sources
        }

        private fun collect(f: File, name: String, into: MutableList<Source>, only: (File) -> Boolean) {
            if (Files.isSymbolicLink(f.toPath()) || !only(f)) return
            if (f.isDirectory) {
                into += Source(name, null, 0, f.lastModified())
                val children = f.listFiles() ?: throw CasadocException(UiText(R.string.archive_folder_unreadable, f.name.take(60)))
                for (x in children.sortedBy { it.name }) collect(x, "$name/${x.name}", into, only)
            } else if (f.isFile) into += Source(name, f, f.length(), f.lastModified())
            else if (!f.exists()) throw CasadocException(UiText(R.string.common_named_file_gone, f.name.take(60)))
        }

        /** Oltre, 7z e xz vorrebbero centinaia di MB di memoria, che un telefono può non avere. */
        private const val BEST_LZMA = 7
        private val LEVEL = "compression-level".toByteArray()

        /** Il livello come lo vogliono i compressori; null per il loro solito. */
        private fun numberOf(level: CompressionLevel, best: Int): Int? = when (level) { CompressionLevel.STORE -> 0; CompressionLevel.FAST -> 1; CompressionLevel.NORMAL -> null; CompressionLevel.BEST -> best }
    }
}
