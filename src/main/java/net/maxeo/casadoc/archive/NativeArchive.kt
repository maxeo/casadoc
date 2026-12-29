package net.maxeo.casadoc.archive

import me.zhanghai.android.libarchive.ArchiveException
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import me.zhanghai.android.libarchive.Archive as Lib
import me.zhanghai.android.libarchive.ArchiveEntry as LibEntry

/**
 * Un archivio letto con libarchive, che va solo in avanti: l'elenco si fa una volta all'apertura, poi ogni lettura riparte
 * dall'inizio. Fra una lettura e l'altra non resta aperto niente.
 */
internal class NativeArchive private constructor(private val file: Content, private val password: String?, tree: EntryTree, truncated: Boolean, beyond: Boolean, override val cut: Boolean) :
    TreeArchive(tree, truncated, beyond) {
    override fun each(items: List<Item>, use: (Item, () -> InputStream) -> Unit) {
        if (items.isEmpty()) return
        Pass(file, password).use { pass ->
            var i = 0
            while (i < items.size && pass.next()) if (pass.index == items[i].index) use(items[i++]) { pass.content() }
        }
    }

    override fun stream(use: (Found, () -> InputStream) -> Unit) = Pass(file, password).use { all(it, use) }

    private fun all(pass: Pass, use: (Found, () -> InputStream) -> Unit): Boolean {
        val room = Room(file)
        while (true) {
            val more = try {
                pass.next()
            } catch (e: IOException) {
                // tagliato o rovinato da qui in poi
                return false
            } catch (e: CasadocException) {
                return false
            }
            if (!more) return true
            val found = pass.found() ?: continue
            if (found.size > room.total) throw StorageException(Extraction.NO_SPACE)
            if (!room.believes(found)) return false
            use(found) { pass.content() }
        }
    }

    /** Lo spazio che c'è in tutto, per non dare retta alle misure di un archivio fatto apposta. */
    private class Room(private val file: Content) {
        // di un contenuto senza file si guarda la memoria dell'app
        val total = (file.file ?: File(System.getProperty("java.io.tmpdir").orEmpty())).totalSpace.takeIf { it > 0 } ?: Long.MAX_VALUE
        private var all = 0L

        /** Falso se le voci fin qui insieme non ci stanno e l'archivio è troppo piccolo per averle davvero. */
        fun believes(found: Found): Boolean {
            all += found.size
            return all <= total || all / MAX_RATIO <= file.size
        }
    }

    override fun close() {}

    companion object {
        fun open(file: Content, password: String?, max: Int = MAX_ENTRIES): NativeArchive = try {
            Pass(file, password).use { pass ->
                val tree = EntryTree()
                var empty = true
                var truncated = false
                var beyond = false
                var cut = false
                try {
                    val room = Room(file)
                    while (pass.next()) {
                        if (pass.index >= max || tree.full) {
                            truncated = true
                            beyond = true
                            break
                        }
                        val found = pass.found() ?: continue
                        tree.add(found)
                        empty = false
                        // più grande della memoria del telefono: per andare oltre bisognerebbe scompattarlo, e non finirebbe più
                        if (found.size > room.total) break
                        // lo stesso per tanti file che insieme non ci stanno, se l'archivio è troppo piccolo per averli davvero
                        if (!room.believes(found)) {
                            truncated = true
                            break
                        }
                    }
                } catch (e: IOException) {
                    // un archivio tagliato a metà mostra quello che si legge
                    if (empty) throw e
                    cut = true
                } catch (e: CasadocException) {
                    if (empty) throw e
                    cut = true
                }
                NativeArchive(file, password, tree.close(), truncated, beyond, cut)
            }
        } catch (e: IOException) {
            throw CasadocException(BROKEN)
        } catch (e: LinkageError) {
            // manca il codice nativo: le prove sul PC e i telefoni a 32 bit
            throw CasadocException(UiText(R.string.archive_cannot_open))
        }

        private const val MAX_RATIO = 1000
        private val BROKEN = UiText(R.string.archive_broken)
    }
}

/** Una lettura dell'archivio dall'inizio, voce per voce. */
private class Pass(private val file: Content, private val password: String?) : AutoCloseable {
    private var archive = 0L
    private val entry = LibEntry.new1()
    private var raw = false
    private var input: ContentInput? = null

    /** La posizione della voce corrente. */
    var index = -1
        private set

    init {
        try {
            try {
                open()
            } catch (e: ArchiveException) {
                // un file solo compresso (.gz, .xz…) non è un archivio; si prova così solo se è compresso, o andrebbe bene tutto
                if (Lib.filterCount(archive) < 2) throw e
                runCatching { Lib.free(archive) }
                raw = true
                open()
            }
        } catch (e: ArchiveException) {
            close()
            throw failure(e)
        }
    }

    private fun open() {
        archive = Lib.readNew()
        // senza, i nomi accentati di 7z, rar e simili non arrivano
        Lib.setCharset(archive, "UTF-8".toByteArray())
        // quello che a questa libreria manca lo segnala con un'eccezione, e il resto funziona
        for (f in FILTERS) runCatching { Lib.readSupportFilterByCode(archive, f) }
        if (raw) Lib.readSupportFormatRaw(archive) else for (f in FORMATS) runCatching { Lib.readSupportFormatByCode(archive, f) }
        password?.let { Lib.readAddPassphrase(archive, it.toByteArray()) }
        start()
        // gli archivi veri hanno una compressione, al massimo due; il conto comprende anche il file com'è
        if (Lib.filterCount(archive) > MAX_FILTERS + 1) throw ArchiveException(Lib.ERRNO_FATAL, "too many filters")
    }

    private fun start() {
        file.file?.let { return Lib.readOpenFileName(archive, it.path.toByteArray(), 64 * 1024) }
        feed()
        Lib.readSetCallbackData<Any?>(archive, null)
        Lib.readOpen1(archive)
    }

    /** I byte di un contenuto senza file, passati a libarchive a richiesta. */
    private fun feed() {
        input?.close()
        val from = file.input().also { input = it }
        val bytes = ByteArray(64 * 1024)
        val buffer = ByteBuffer.allocateDirect(bytes.size)
        Lib.readSetReadCallback<Any?>(archive) { _, _ ->
            val n = answer { from.read(bytes) }
            if (n <= 0) null else buffer.apply { clear(); put(bytes, 0, n); flip() }
        }
        Lib.readSetSeekCallback<Any?>(archive) { _, _, offset, whence ->
            answer {
                from.seek(offset + when (whence) { SEEK_CUR -> from.filePointer; SEEK_END -> from.length(); else -> 0 })
                from.filePointer
            }
        }
    }

    // dalle richiamate può uscire solo questa eccezione
    private inline fun <T> answer(action: () -> T): T = try {
        action()
    } catch (e: IOException) {
        throw ArchiveException(Lib.ERRNO_FATAL, e.message.orEmpty(), e)
    }

    /** Va alla voce dopo; falso se sono finite. */
    fun next(): Boolean {
        LibEntry.clear(entry)
        val more = try {
            Lib.readNextHeader2(archive, entry) != 0L
        } catch (e: ArchiveException) {
            when {
                // un avviso (un nome scritto male): la voce c'è lo stesso
                LibEntry.filetypeIsSet(entry) || LibEntry.pathname(entry) != null -> true
                Lib.readHasEncryptedEntries(archive) == 1 || says(e, "encrypt") -> throw locked()
                else -> throw failure(e)
            }
        }
        if (more) index++
        return more
    }

    /** La voce corrente; null se è da saltare: collegamenti, dispositivi, nomi senza senso. */
    fun found(): Found? {
        val type = LibEntry.filetype(entry)
        val folder = type == LibEntry.AE_IFDIR
        if (!folder && type != LibEntry.AE_IFREG && type != 0) return null
        val size = maxOf(0, LibEntry.size(entry))
        if (size == 0L && LibEntry.hardlink(entry) != null) return null
        // mai pathnameUtf8: un nome che non è UTF-8 farebbe chiudere l'app
        val name = if (raw) file.name.substringBeforeLast('.') else LibEntry.pathname(entry)?.let(Names::decode) ?: tr(R.string.archive_file_number, index + 1)
        return Names.split(name)?.let { Found(index, it, folder, size, maxOf(0, LibEntry.mtime(entry)) * 1000) }
    }

    fun content() = object : InputStream() {
        private val size = if (LibEntry.sizeIsSet(entry)) LibEntry.size(entry) else 0L
        private var read = 0L

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val buffer = ByteBuffer.wrap(b, off, len)
            try {
                Lib.readData(archive, buffer)
            } catch (e: ArchiveException) {
                throw if (LibEntry.isEncrypted(entry) || says(e, "passphrase", "encrypt")) locked() else failure(e)
            }
            val n = buffer.position() - off
            read += n
            // di un rar tagliato la libreria non si lamenta: dà meno byte e basta
            if (n == 0 && read < size) throw IOException("truncated")
            return if (n > 0) n else -1
        }
    }

    // libarchive decifra solo gli zip
    private fun locked(): Exception = if (Lib.format(archive) and Lib.FORMAT_BASE_MASK == Lib.FORMAT_ZIP) PasswordException(password != null)
        else CasadocException(UiText(R.string.archive_locked_type))

    // per esempio i rar 4 «solidi»
    private fun failure(e: ArchiveException): Exception = if (says(e, "unavailable", "unsupported", "not supported")) CasadocException(UiText(R.string.archive_compression_unknown)) else IOException(e)

    private fun says(e: ArchiveException, vararg words: String) = words.any { e.message.orEmpty().contains(it, true) }

    override fun close() {
        LibEntry.free(entry)
        if (archive != 0L) runCatching { Lib.free(archive) }
        archive = 0
        runCatching { input?.close() }
    }

    private companion object {
        // come in stdio.h
        const val SEEK_CUR = 1
        const val SEEK_END = 2

        const val MAX_FILTERS = 3
        val FILTERS = listOf(Lib.FILTER_GZIP, Lib.FILTER_BZIP2, Lib.FILTER_COMPRESS, Lib.FILTER_LZMA, Lib.FILTER_XZ, Lib.FILTER_LZIP, Lib.FILTER_LZ4, Lib.FILTER_ZSTD)

        // non tutti: «mtree» per esempio è un testo che fa leggere altri file del telefono
        val FORMATS = listOf(Lib.FORMAT_ZIP, Lib.FORMAT_7ZIP, Lib.FORMAT_RAR, Lib.FORMAT_RAR_V5, Lib.FORMAT_TAR, Lib.FORMAT_ISO9660, Lib.FORMAT_CAB, Lib.FORMAT_CPIO, Lib.FORMAT_AR, Lib.FORMAT_LHA, Lib.FORMAT_EMPTY)
    }
}
