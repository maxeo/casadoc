package net.maxeo.casadoc.backup

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Dove finisce una copia. [keep] scrive un file provvisorio, lo rilegge con [verify] e solo allora gli dà il suo nome; se qualcosa va storto lo toglie. */
sealed interface BackupPlace {
    fun keep(name: String, size: Long, write: (OutputStream) -> Unit, verify: (InputStream) -> Unit): String

    /** Una cartella del telefono, per chi ha dato l'accesso ai file. */
    class Folder(private val context: Context, private val folder: File) : BackupPlace {
        override fun keep(name: String, size: Long, write: (OutputStream) -> Unit, verify: (InputStream) -> Unit): String {
            if (!folder.isDirectory && !folder.mkdirs()) throw CasadocException(UiText(R.string.common_cannot_write_there))
            // quello che resta di una copia fermata con l'app chiusa: intera non è mai, e occupa quanto la libreria
            folder.listFiles { f -> f.isFile && f.name.endsWith(Backups.EXTENSION + ".part") }?.forEach { it.delete() }
            if (folder.usableSpace < size + RESERVE) throw noSpace(size)
            val part = FileNames.free(folder, "$name.part", false)
            try {
                FileOutputStream(part).use {
                    write(it)
                    it.fd.sync()
                }
                part.inputStream().use(verify)
                val target = FileNames.free(folder, name, false)
                if (!part.renameTo(target)) throw IOException("il nome finale non si è potuto dare")
                // se no dal computer, col cavo, non si vede
                MediaScannerConnection.scanFile(context, arrayOf(target.path), null, null)
                return target.name
            } finally {
                part.delete()
            }
        }
    }

    /** Un file appena creato col selettore di Android: sul telefono, su una chiavetta o in un'altra app. */
    class Document(private val context: Context, private val uri: Uri) : BackupPlace {
        private val resolver = context.contentResolver

        override fun keep(name: String, size: Long, write: (OutputStream) -> Unit, verify: (InputStream) -> Unit): String {
            // scegliendo un file che c'è già Android propone di sovrascriverlo: potrebbe essere l'ultima copia buona
            if (written(uri)) throw CasadocException(UiText(R.string.backup_file_exists))
            val wanted = display(uri) ?: name
            // il nome provvisorio si dà se chi tiene il file lo permette; se no una copia rimasta a metà si riconosce comunque dal contenuto
            // «.tmp» e non «.part»: se poi il nome vero non si può ridare, questa copia è buona e nella cartella proposta non va tolta come un resto
            val renamed = rename(uri, "$wanted.tmp")
            // l'indirizzo può restare lo stesso anche col nome cambiato
            var now = renamed ?: uri
            var done = false
            try {
                val target = resolver.openFileDescriptor(now, "w") ?: throw CasadocException(UiText(R.string.common_cannot_write_there))
                val regular = OsConstants.S_ISREG(Os.fstat(target.fileDescriptor).st_mode)
                ParcelFileDescriptor.AutoCloseOutputStream(target).use { out ->
                    if (regular) Os.fstatvfs(target.fileDescriptor).let { if (it.f_blocks > 0 && it.f_bavail * it.f_frsize < size + RESERVE) throw noSpace(size) }
                    write(out)
                    if (regular) out.fd.sync()
                }
                (resolver.openInputStream(now) ?: throw IOException("la copia non si rilegge")).use(verify)
                if (renamed != null) now = rename(now, wanted) ?: now
                done = true
                return display(now) ?: wanted
            } catch (e: ErrnoException) {
                throw IOException(e)
            } finally {
                if (!done) try {
                    DocumentsContract.deleteDocument(resolver, now)
                } catch (e: Exception) {
                    AppLog.warning("CasadocBackup", LogEvent.BACKUP_CLEANUP, e)
                }
            }
        }

        private fun rename(from: Uri, name: String): Uri? = try {
            DocumentsContract.renameDocument(resolver, from, name)
        } catch (e: Exception) {
            null
        }

        private fun column(uri: Uri, name: String): String? = try {
            resolver.query(uri, arrayOf(name), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null }
        } catch (e: Exception) {
            null
        }

        private fun display(uri: Uri) = column(uri, DocumentsContract.Document.COLUMN_DISPLAY_NAME)

        // non tutti dicono la misura: allora si guarda se c'è un primo byte
        private fun written(uri: Uri): Boolean = column(uri, DocumentsContract.Document.COLUMN_SIZE)?.toLongOrNull()?.let { it > 0 } ?: try {
            resolver.openInputStream(uri)?.use { it.read() >= 0 } ?: false
        } catch (e: IOException) {
            false
        }
    }

    private companion object {
        const val RESERVE = 16L * 1024 * 1024
        fun noSpace(size: Long) = StorageException(UiText(R.string.backup_no_space, net.maxeo.casadoc.l10n.Formats.size(size)))
    }
}
