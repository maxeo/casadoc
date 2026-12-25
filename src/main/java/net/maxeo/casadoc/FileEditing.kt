package net.maxeo.casadoc

import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.CsvTable
import net.maxeo.casadoc.edit.Draft
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.EditableText
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.SafeFile
import net.maxeo.casadoc.edit.TextFiles
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.ui.files.FileJobs
import java.io.File

/**
 * La modifica dei file di testo e delle tabelle: apre, tiene la bozza e salva, dovunque stia il file (telefono, Documenti, allegato di un
 * casadoc, un'altra app). Ce n'è uno aperto per volta, [session].
 */
class FileEditing(
    private val app: CasadocApp, private val saved: SavedStateHandle, private val scope: CoroutineScope, private val say: (UiText) -> Unit,
) {
    var session by mutableStateOf<FileEditSession?>(null)
        private set

    /** Cresce quando un file cambia restando al suo posto: chi lo mostra lo rilegge. */
    var version by mutableIntStateOf(0)
        private set

    private val draft = File(app.filesDir, "draft/draft.txt")
    private val draftLock = Mutex()
    private var opening = false

    init {
        // una bozza rimasta da quando l'app è stata chiusa; se non c'era niente da salvare si riapre solo se è stato Android a chiuderla
        opening = true
        scope.launch {
            try {
                val left = withContext(Dispatchers.IO) { Draft.read(draft) }
                if (left != null && (left.dirty || saved.get<Boolean>(OPEN) == true)) resume(left) else if (left != null) forget()
            } finally {
                opening = false
            }
        }
    }

    // ---------------------------------------------------------------- aprire

    /** Che cosa si modifica toccando «Modifica» su un file del telefono; null se non si può. */
    fun targetOf(x: File, kind: FileKind): EditTarget? =
        if (TextFiles.canEdit(x.name, "", kind) && x.canWrite()) EditTarget.Phone(x.path) else null

    /** Lo stesso per il file di Documenti [id]. */
    fun targetOf(id: String, x: File, kind: FileKind): EditTarget? = if (TextFiles.canEdit(x.name, "", kind)) EditTarget.LibraryFile(id) else null

    fun targetOf(d: Document, a: ManifestItem, kind: FileKind?): EditTarget? =
        if (kind != null && d.canEdit && TextFiles.canEdit(a.file, a.type, kind)) EditTarget.Attachment(d.id, a.id) else null

    /** Un file di un'altra app: solo se chi lo ha mandato lascia davvero scriverci. Bloccante. */
    fun sharedTarget(uri: Uri, copy: File, kind: FileKind): EditTarget? {
        if (!TextFiles.canEdit(copy.name, "", kind)) return null
        if (app.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED) return null
        // aperto in lettura e scrittura non si svuota: è solo una prova
        val writable = runCatching { app.contentResolver.openFileDescriptor(uri, "rw")?.use { true } }.getOrNull() == true
        return if (writable) EditTarget.Shared(uri.toString(), copy.path) else null
    }

    /** Apre un file in modifica; [name] è quello da mostrare. */
    fun open(target: EditTarget, name: String, type: String = "") {
        if (opening || session != null) return
        opening = true
        scope.launch {
            try {
                show(load(target, name, type))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(FileJobs.explain(e))
            } finally {
                opening = false
            }
        }
    }

    private class Loaded(val target: EditTarget, val name: String, val type: String, val content: EditableText, val digest: String, val table: CsvTable?, val note: UiText?)

    private suspend fun load(target: EditTarget, name: String, type: String): Loaded = withContext(Dispatchers.IO) {
        val bytes = read(target)
        val content = EditableText.read(bytes)
        var table: CsvTable? = null
        var note: UiText? = null
        if (TextFiles.isTable(name, type)) {
            val separator = CsvTable.separatorOf(fileOf(target), FileTypes.extensionOf(name))
            table = separator?.let { CsvTable.parse(content.text, it) }
            if (table == null) note = UiText(if (separator == null) R.string.edit_columns_by_spaces else R.string.edit_table_too_large)
        }
        Loaded(target, name, type, content, SafeFile.digest(bytes), table, note)
    }

    private fun show(x: Loaded) {
        session = FileEditSession(x.target, x.name, x.type, x.content.encoding, x.digest, x.content.text, x.content.text, x.table, app.settings.markdownCode, scope, ::keep)
        saved[OPEN] = true
        keep()
        x.note?.let(say)
    }

    private suspend fun resume(d: Draft) {
        // quello che c'è nel file serve solo per sapere se la bozza è diversa; se intanto è cambiato lo si dirà salvando
        val now = withContext(Dispatchers.IO) { runCatching { read(d.target) }.getOrNull()?.takeIf { SafeFile.digest(it) == d.digest }?.let { runCatching { EditableText.read(it).text }.getOrNull() } }
        if (now == null && !d.dirty) return forget()
        val table = d.separator?.let { withContext(Dispatchers.Default) { CsvTable.parse(d.text, it) } }
        session = FileEditSession(d.target, d.name, d.type, d.encoding, d.digest, now, d.text, table, app.settings.markdownCode, scope, ::keep)
        saved[OPEN] = true
        if (d.dirty) say(UiText(R.string.edit_draft_resumed, d.name.take(40)))
    }

    // ---------------------------------------------------------------- file nuovi

    /** Crea un file in una cartella del telefono e lo apre. */
    fun create(folder: File, kind: NewFile, typed: String) {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { SafeFile.create(folder, kind.fileName(typed)) }
                changed(file)
                open(EditTarget.Phone(file.path), file.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(FileJobs.explain(e))
            }
        }
    }

    // ---------------------------------------------------------------- bozza

    /** Scrive la bozza di adesso; finisce anche se la schermata si chiude. */
    private fun keep() {
        val s = session ?: return
        app.scope.launch {
            draftLock.withLock {
                // chiuso mentre si aspettava: la bozza non serve più
                if (session !== s) return@withLock
                val now = s.draft()
                withContext(Dispatchers.IO) { runCatching { now.write(draft) } }
            }
        }
    }

    fun flush() {
        val s = session ?: return
        app.scope.launch {
            s.collect()
            keep()
        }
    }

    private fun forget() {
        saved[OPEN] = false
        app.scope.launch { draftLock.withLock { withContext(Dispatchers.IO) { draft.delete() } } }
    }

    // ---------------------------------------------------------------- salvare e chiudere

    /** Salva; [force] anche sopra un file cambiato nel frattempo, [close] poi chiude. */
    fun save(force: Boolean = false, close: Boolean = false) {
        val s = session ?: return
        if (s.saving) return
        s.saving = true
        s.clash = null
        app.scope.launch {
            try {
                s.collect()
                val text = s.raw()
                val (bytes, encoding) = withContext(Dispatchers.Default) { s.encoding.encode(text) }
                if (bytes.size > EditableText.MAX_BYTES) throw CasadocException(UiText(R.string.edit_text_over_limit))
                if (!withContext(Dispatchers.IO) { write(s.target, bytes, s.digest.takeUnless { force }) }) {
                    s.clash = FileEditSession.Clash(close)
                    return@launch
                }
                val converted = encoding != s.encoding
                s.saved(text, encoding, SafeFile.digest(bytes))
                say(UiText(if (converted) R.string.edit_saved_as_utf8 else R.string.document_saved))
                when (val t = s.target) {
                    is EditTarget.Phone -> {
                        version++
                        changed(File(t.path))
                    }
                    // il contenuto nuovo sta in un file nuovo: chi lo mostra se ne accorge da sé
                    is EditTarget.Attachment -> app.changed()
                    is EditTarget.LibraryFile -> {
                        version++
                        app.changed()
                    }
                    is EditTarget.Shared -> version++
                }
                // scritto dell'altro mentre si salvava: resta aperto
                if (close) s.collect()
                if (close && !s.dirty) close() else keep()
            } catch (e: Exception) {
                say(FileJobs.explain(e))
            } finally {
                s.saving = false
            }
        }
    }

    /** Chiude senza salvare. */
    fun close() {
        val s = session ?: return
        s.end()
        session = null
        forget()
        val t = s.target
        // cambiato da un'altra app mentre era aperto qui: chi lo mostra ha ancora quello di prima
        scope.launch { if (withContext(Dispatchers.IO) { runCatching { changedOutside(t, s.digest) }.getOrDefault(false) }) version++ }
    }

    // ---------------------------------------------------------------- dove sta il file

    private fun fileOf(t: EditTarget): File = when (t) {
        is EditTarget.Phone -> File(t.path)
        is EditTarget.Attachment -> app.library.attachment(t.document, t.item) ?: throw CasadocException(UiText(R.string.library_attachment_gone))
        is EditTarget.LibraryFile -> app.library.file(t.id) ?: throw CasadocException(UiText(R.string.common_file_gone))
        is EditTarget.Shared -> File(t.copy)
    }

    private fun read(t: EditTarget): ByteArray {
        if (t is EditTarget.Shared) return readShared(t)
        val file = fileOf(t)
        if (!file.isFile) throw CasadocException(UiText(R.string.common_named_file_gone, file.name))
        if (file.length() > EditableText.MAX_BYTES) throw CasadocException(EditableText.TOO_LONG)
        return file.readBytes()
    }

    private fun readShared(t: EditTarget.Shared): ByteArray {
        val input = app.contentResolver.openInputStream(Uri.parse(t.uri)) ?: throw CasadocException(UiText(R.string.common_file_gone))
        val limit = EditableText.MAX_BYTES + 1
        val bytes = input.use { s ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (out.size() < limit) {
                val n = s.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        if (bytes.size >= limit) throw CasadocException(EditableText.TOO_LONG)
        return bytes
    }

    private fun changedOutside(t: EditTarget, digest: String): Boolean = when (t) {
        is EditTarget.Phone -> !SafeFile.isStill(File(t.path), digest)
        is EditTarget.Attachment, is EditTarget.LibraryFile -> false
        is EditTarget.Shared -> readShared(t).let { now ->
            (SafeFile.digest(now) != digest).also { if (it) File(t.copy).writeBytes(now) }
        }
    }

    // falso se il contenuto non è più quello di impronta [expected]
    private fun write(t: EditTarget, bytes: ByteArray, expected: String?): Boolean = when (t) {
        is EditTarget.Phone -> SafeFile.replace(File(t.path), bytes, expected)
        is EditTarget.Attachment -> app.library.replaceAttachment(t.document, t.item, bytes) { expected == null || SafeFile.isStill(it, expected) }
        is EditTarget.LibraryFile -> app.library.replaceFile(t.id, bytes) { expected == null || SafeFile.isStill(it, expected) }
        is EditTarget.Shared -> writeShared(t, bytes, expected)
    }

    // accanto a un file di un'altra app non si può scrivere: si riscrive lui, e si rilegge per essere sicuri. La bozza intanto resta
    private fun writeShared(t: EditTarget.Shared, bytes: ByteArray, expected: String?): Boolean {
        val uri = Uri.parse(t.uri)
        val whole = try {
            if (expected != null && SafeFile.digest(readShared(t)) != expected) return false
            (app.contentResolver.openOutputStream(uri, "wt") ?: throw CasadocException(REFUSED)).use { it.write(bytes) }
            readShared(t).contentEquals(bytes)
        } catch (e: SecurityException) {
            throw CasadocException(UiText(R.string.edit_no_longer_writable))
        } catch (e: java.io.IOException) {
            throw CasadocException(REFUSED)
        }
        if (!whole) throw CasadocException(REFUSED)
        File(t.copy).let { if (it.parentFile?.isDirectory == true) it.writeBytes(bytes) }
        return true
    }

    /** Un file del telefono è nuovo o cambiato: Foto, Galleria e gli elenchi di «Telefono» lo devono sapere. */
    fun changed(file: File) {
        MediaScannerConnection.scanFile(app, arrayOf(file.path), null, null)
        app.files.changed()
    }

    private companion object {
        const val OPEN = "fileEditing"
        val REFUSED = UiText(R.string.edit_refused)
    }
}
