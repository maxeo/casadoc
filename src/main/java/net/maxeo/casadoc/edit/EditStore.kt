package net.maxeo.casadoc.edit

import android.net.Uri
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.replace
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import java.io.File

/** Leggere e riscrivere il file che si modifica, dovunque stia. Tutto bloccante. */
class EditStore(private val app: CasadocApp) {
    fun fileOf(t: EditTarget): File = when (t) {
        is EditTarget.Phone -> File(t.path)
        is EditTarget.Attachment -> app.library.attachment(t.document, t.item) ?: throw CasadocException(UiText(R.string.library_attachment_gone))
        is EditTarget.LibraryFile -> app.library.file(t.id) ?: throw CasadocException(UiText(R.string.common_file_gone))
        is EditTarget.Shared -> File(t.copy)
        is EditTarget.Remote -> File(t.copy)
    }

    /** Il contenuto, se non passa [limit] byte; [tooLong] è quello che si dice se li passa. */
    fun read(t: EditTarget, limit: Int = EditableText.MAX_BYTES, tooLong: UiText = EditableText.TOO_LONG): ByteArray {
        if (t is EditTarget.Shared) return readShared(t, limit, tooLong)
        val file = fileOf(t)
        if (!file.isFile) throw CasadocException(UiText(R.string.common_named_file_gone, file.name))
        if (file.length() > limit) throw CasadocException(tooLong)
        return file.readBytes()
    }

    private fun readShared(t: EditTarget.Shared, most: Int = Int.MAX_VALUE - 1, tooLong: UiText = EditableText.TOO_LONG): ByteArray {
        val input = app.contentResolver.openInputStream(Uri.parse(t.uri)) ?: throw CasadocException(UiText(R.string.common_file_gone))
        val limit = most + 1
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
        if (bytes.size >= limit) throw CasadocException(tooLong)
        return bytes
    }

    /** Se intanto il file l'ha cambiato qualcun altro; di quello di un'altra app si riprende la copia. */
    fun changedOutside(t: EditTarget, digest: String): Boolean = when (t) {
        is EditTarget.Phone -> !SafeFile.isStill(File(t.path), digest)
        is EditTarget.Attachment, is EditTarget.LibraryFile, is EditTarget.Remote -> false
        is EditTarget.Shared -> readShared(t).let { now ->
            (SafeFile.digest(now) != digest).also { if (it) File(t.copy).writeBytes(now) }
        }
    }

    /** Dove sta adesso il file scritto; null se il contenuto non era più quello di impronta [expected]. */
    fun write(t: EditTarget, bytes: ByteArray, expected: String?): EditTarget? =
        if (t is EditTarget.Remote) writeRemote(t, bytes, expected == null) else t.takeIf { writeHere(t, bytes, expected) }

    private fun writeRemote(t: EditTarget.Remote, bytes: ByteArray, force: Boolean): EditTarget? {
        val entry = app.remotes.use(t.account) { it.replace(t.folder, t.entry, bytes, force) } ?: return null
        val copy = File(t.copy)
        // chi guarda la copia vede quello che ha salvato; se Android l'ha buttata intanto non importa
        app.remotes.cache.edited(copy)
        if (copy.parentFile?.isDirectory == true) runCatching { copy.writeBytes(bytes) }
        return t.copy(entry = entry)
    }

    private fun writeHere(t: EditTarget, bytes: ByteArray, expected: String?): Boolean = when (t) {
        is EditTarget.Remote -> false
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

    private companion object {
        val REFUSED = UiText(R.string.edit_refused)
    }
}
