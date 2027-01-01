package net.maxeo.casadoc.archive

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.Progress
import java.io.File

/** Apre e crea gli archivi. Gli zip normali li legge Java, tutto il resto libarchive. */
object Archives {
    /** Che tipo di archivio sia lo dicono i primi byte, non il nome: tanti .cbr sono zip. */
    fun open(file: File, password: String? = null): Archive = open(file.content(), password)

    fun open(file: Content, password: String? = null): Archive =
        (if (password == null) ZipArchive.open(file) else null) ?: NativeArchive.open(file, password)

    /**
     * Mette [files], cartelle comprese, in un archivio nuovo. Si scrive accanto a [target] con un nome provvisorio: se si annulla
     * o va storto non resta niente. La password c'è solo per gli zip. [only] dice che cosa ci entra.
     */
    fun create(files: List<File>, target: File, format: ArchiveFormat, password: String?, progress: Progress, level: CompressionLevel = CompressionLevel.NORMAL, only: (File) -> Boolean = { true }) =
        write(Compressor.collect(files, only), target, format, password, progress, level)

    /** Come [create], con le voci già decise. */
    fun write(sources: List<Source>, target: File, format: ArchiveFormat, password: String?, progress: Progress, level: CompressionLevel = CompressionLevel.NORMAL) =
        Compressor(sources, target, format, level, password?.takeIf { it.isNotEmpty() }, progress).run()

    /**
     * Una voce da scrivere, col percorso [name] dentro l'archivio; senza [file] è una cartella. Con [make] il file ancora non c'è: lo si fa
     * quando tocca a lui e poi si butta, e [size] è solo una stima.
     */
    class Source(val name: String, val file: File?, val size: Long, val modified: Long, val make: ((File) -> Unit)? = null)
}
