package net.maxeo.casadoc.format

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Un casadoc letto e controllato. [digest] dipende solo dal contenuto (non da come è compresso o ordinato). */
class CasadocContent(val manifest: Manifest, val text: String?, val visit: Visit?, val files: List<String>, val digest: String)

/** Lettura interrotta da chi la aspettava. */
class CasadocCancelled : Exception()

/** La memoria del telefono non basta o non risponde: il messaggio si mostra così com'è. */
class StorageException(override val text: UiText) : IOException(), ShownProblem {
    override val message get() = text.toString()
}

/**
 * Apre un casadoc a flusso controllando tutto mentre legge (specifica, §6): firma, contenitore, nomi, tipi delle voci,
 * doppioni, misure contate sui byte veri, tipi dai primi byte, manifesto, elenchi, visit.json. Con una cartella estrae
 * anche i file; chi chiama la crea vuota, la butta se qualcosa va storto e la mette al suo posto solo alla fine.
 * Un lettore vale per un file solo.
 */
class CasadocReader(
    private val folder: File? = null,
    /** I byte liberi dove si estrae: un archivio che ne chiede di più si ferma prima di scriverli. */
    private val freeSpace: () -> Long = { Long.MAX_VALUE },
    /** Chiamata man mano coi byte decompressi finora; false per smettere. */
    private val progress: (Long) -> Boolean = { true },
) {
    private val seen = HashSet<String>()
    private val folders = HashSet<String>()
    private val images = ArrayList<String>()
    private val audio = ArrayList<String>()
    private val attachments = ArrayList<String>()
    private val hashes = ArrayList<String>()
    private val files = ArrayList<String>()
    private val buffer = ByteArray(64 * 1024)
    private var manifest: ByteArray? = null
    private var text: ByteArray? = null
    private var visit: ByteArray? = null
    private var foreign: String? = null   // la prima voce che una visita non può avere
    private var brokenVideo = false   // video.json non è JSON
    private var small = 0L
    private var total = 0L

    fun read(source: InputStream): CasadocContent {
        val input = Source(source)
        try {
            val head = ByteArray(CasadocFormat.MAGIC.size + 1)
            var at = 0
            while (at < head.size) {
                val n = input.read(head, at, head.size - at)
                if (n < 0) break
                at += n
            }
            if (at < head.size || CasadocFormat.MAGIC.indices.any { head[it] != CasadocFormat.MAGIC[it] })
                refuse(R.string.format_not_casadoc)
            val container = head.last().toInt() and 0xff
            if (container != CasadocFormat.CONTAINER_VERSION)
                refuse(R.string.format_container_version, container, CasadocFormat.CONTAINER_VERSION)
            val brotli = BrotliInputStream(input)
            val tar = TarReader(brotli)
            while (true) entry(tar, tar.next() ?: break)
            drain(brotli)
        } catch (e: StorageException) {
            throw e
        } catch (e: IOException) {
            if (input.failure != null) refuse(R.string.format_unreadable_to_end)
            refuse(R.string.format_broken)
        } catch (e: RuntimeException) {
            // il decompressore, su dati costruiti apposta, può inciampare anche così
            refuse(R.string.format_broken)
        }
        return finish()
    }

    // dopo la fine del TAR di solito c'è solo qualche blocco vuoto: si legge per accorgersi di uno stream troncato
    private fun drain(input: InputStream) {
        var left = 1024 * 1024
        while (left > 0) {
            val n = input.read(buffer)
            if (n < 0) return
            left -= n
        }
    }

    private fun refuse(@StringRes problem: Int, vararg args: Any): Nothing = throw CasadocException(UiText(problem, *args))

    private fun entry(tar: TarReader, e: TarEntry) {
        val name = e.name
        val label = CasadocFormat.short(name.map { if (it in ' '..'~') it else '?' }.joinToString(""))
        if (name.isEmpty() || ".." in name || '\\' in name || name.startsWith('/') || ':' in name || name.any { it !in ' '..'~' })
            refuse(R.string.format_path_forbidden, label)
        if (seen.size + folders.size >= MAX_ENTRIES) refuse(R.string.format_too_many_files, MAX_ENTRIES)
        if (e.type == '5') {
            if (name.trimEnd('/') !in TOP_FOLDERS && !CasadocFormat.validExtensionPath(name)) refuse(R.string.format_unexpected_folder, label)
            directory(name.trimEnd('/'), label)
            return
        }
        if (e.type != '0') refuse(R.string.format_only_plain_files, label)
        if (!seen.add(name.lowercase()) || name.lowercase() in folders) refuse(R.string.format_repeated_entry, label)
        val rest = name.substringAfter('/', "")
        val extension = rest.substringAfterLast('.').lowercase()
        when {
            name == CasadocFormat.MANIFEST -> manifest = small(tar, e, label, CasadocFormat.MAX_JSON_BYTES)
            name == CasadocFormat.TEXT -> text = small(tar, e, label, CasadocFormat.MAX_TEXT_BYTES)
            name.startsWith("images/") && CasadocFormat.validImageName(rest) -> {
                foreign = foreign ?: name
                if (CasadocFormat.sniffImage(copy(tar, e, label, CasadocFormat.MAX_SMALL_BYTES)) != extension)
                    refuse(R.string.format_not_really_image, label, extension)
                images += rest
            }
            name.startsWith("audio/") && CasadocFormat.validAudioName(rest) -> {
                if (CasadocFormat.sniffAudio(copy(tar, e, label, null)) != extension) refuse(R.string.format_not_really_audio, label, extension)
                audio += rest
            }
            name.startsWith("attachments/") && CasadocFormat.validAttachmentName(rest) -> {
                foreign = foreign ?: name
                copy(tar, e, label, null)
                attachments += rest
            }
            CasadocFormat.validExtensionPath(name) && '/' in rest && !name.endsWith('/') -> {
                foreign = foreign ?: name
                copy(tar, e, label, null)
            }
            CasadocFormat.validExtraJson(name) -> {
                val data = small(tar, e, label, CasadocFormat.MAX_JSON_BYTES)
                try {
                    Json.parse(CasadocFormat.utf8(data, tr(R.string.library_quoted, label)))
                } catch (x: JsonException) {
                    if (name != CasadocFormat.VIDEO) refuse(R.string.format_not_json, label)
                    brokenVideo = true
                } catch (x: CasadocException) {
                    if (name != CasadocFormat.VIDEO) throw x
                    brokenVideo = true
                }
                if (name == CasadocFormat.VISIT) visit = data else foreign = foreign ?: name
            }
            else -> refuse(R.string.format_unexpected_entry, label)
        }
        files += name
    }

    private fun directory(path: String, label: String) {
        val key = path.lowercase()
        if (key in seen) refuse(R.string.format_repeated_entry, label)
        if (folders.add(key) && '/' in path) directory(path.substringBeforeLast('/'), label)
        if (folder != null) store { File(folder, path).mkdirs() }
    }

    private fun small(tar: TarReader, e: TarEntry, label: String, max: Long): ByteArray {
        val out = ByteArrayOutputStream(minOf(e.size, max).toInt())
        copy(tar, e, label, max, out)
        return out.toByteArray()
    }

    /** Copia la voce nella cartella (e in [memory]) contando i byte veri; dà i primi 16. */
    private fun copy(tar: TarReader, e: TarEntry, label: String, max: Long?, memory: OutputStream? = null): ByteArray {
        if (max != null) {
            if (e.size > max) refuse(R.string.format_entry_too_big, label, max / 1024 / 1024)
            small += e.size
            if (small > CasadocFormat.MAX_SMALL_BYTES)
                refuse(R.string.format_together_too_big, CasadocFormat.MAX_SMALL_BYTES / 1024 / 1024)
        }
        if ('/' in e.name) directory(e.name.substringBeforeLast('/'), label)
        // la misura dell'intestazione è quella che si leggerà: se non ci sta si smette prima di scrivere
        if (folder != null && e.size > freeSpace() - RESERVE) throw StorageException(UiText(NO_SPACE))
        val sha = MessageDigest.getInstance("SHA-256")
        val head = ByteArray(minOf(e.size, 16L).toInt())
        var at = 0L
        val out = if (folder == null) null else store { FileOutputStream(File(folder, e.name)) }
        try {
            while (true) {
                val n = tar.read(buffer)
                if (n < 0) break
                if (at < head.size) buffer.copyInto(head, at.toInt(), 0, minOf(n, head.size - at.toInt()))
                sha.update(buffer, 0, n)
                memory?.write(buffer, 0, n)
                if (out != null) store { out.write(buffer, 0, n) }
                at += n
                total += n
                if (!progress(total)) throw CasadocCancelled()
            }
            if (out != null) store { out.fd.sync() }
        } finally {
            runCatching { out?.close() }
        }
        hashes += entryHash(e.name, e.size, sha.digest())
        return head
    }

    private fun finish(): CasadocContent {
        val parsed = Manifest.parse(manifest ?: refuse(R.string.format_file_missing, CasadocFormat.MANIFEST))
        if (text == null && parsed.kind == CasadocFormat.KIND_NOTES) refuse(R.string.format_file_missing, CasadocFormat.TEXT)
        // di un video col montaggio rovinato si vedono ancora le riprese
        if (brokenVideo && parsed.kind != CasadocFormat.KIND_VIDEO) refuse(R.string.format_not_json, CasadocFormat.VIDEO)
        var visita: Visit? = null
        if (parsed.kind == CasadocFormat.KIND_VISIT) {
            foreign?.let { refuse(R.string.format_visit_only_files, CasadocFormat.short(it)) }
            visita = Visit.parse(visit ?: refuse(R.string.format_visit_file_missing), parsed)
        }
        agree("audio", "audio", parsed.audio.map { it.file } + visita?.listening?.values.orEmpty(), audio)
        agree("allegati", "attachments", parsed.attachments.map { it.file }, attachments)
        return CasadocContent(parsed, text?.let { CasadocFormat.utf8(it, CasadocFormat.TEXT) }, visita, files, digestOf(hashes))
    }

    /** Ogni file della cartella è nell'elenco del manifesto, e viceversa. */
    private fun agree(list: String, folder: String, items: List<String>, files: List<String>) {
        val listed = items.map { it.substringAfter('/').lowercase() }.toSet()
        val present = files.map { it.lowercase() }.toSet()
        (present - listed).firstOrNull()?.let { refuse(R.string.format_not_listed, "$folder/${CasadocFormat.short(it)}", list) }
        (listed - present).firstOrNull()?.let { refuse(R.string.format_listed_but_missing, "$folder/${CasadocFormat.short(it)}") }
    }

    private inline fun <T> store(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw StorageException(UiText(if (freeSpace() < RESERVE) NO_SPACE else R.string.format_cannot_save))
    }

    /** Ricorda se a rompersi è la lettura del file di partenza, e non il suo contenuto. */
    private class Source(private val input: InputStream) : InputStream() {
        var failure: Exception? = null
            private set

        override fun read(): Int = guard { input.read() }

        override fun read(b: ByteArray, off: Int, len: Int): Int = guard { input.read(b, off, len) }

        private inline fun guard(block: () -> Int): Int = try {
            block()
        } catch (e: Exception) {
            failure = e
            throw IOException(e)
        }
    }

    companion object {
        /** Il formato non mette un limite: questo ferma gli archivi fatti per riempire memoria e disco di file vuoti. */
        const val MAX_ENTRIES = 50_000

        /** Lo spazio che si lascia sempre libero sul telefono. */
        const val RESERVE = 64L * 1024 * 1024
        val NO_SPACE = R.string.format_no_space
        private val TOP_FOLDERS = setOf("images", "audio", "attachments", "extensions")

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

        internal fun entryHash(name: String, size: Long, sha: ByteArray) = "$name|$size|${hex(sha)}"

        internal fun digestOf(hashes: List<String>): String =
            hex(MessageDigest.getInstance("SHA-256").digest(hashes.sorted().joinToString("\n").toByteArray()))
    }
}
