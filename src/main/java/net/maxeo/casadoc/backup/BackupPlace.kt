package net.maxeo.casadoc.backup

import android.content.Context
import android.media.MediaScannerConnection
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.ui.files.Delivery
import net.maxeo.casadoc.ui.files.SavePlace
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Dove finisce una copia. [keep] scrive un file provvisorio, lo rilegge con [verify] e solo allora gli dà il suo nome; se qualcosa va storto lo toglie. */
sealed interface BackupPlace {
    fun keep(name: String, size: Long, write: (OutputStream) -> Unit, verify: (InputStream) -> Unit): String

    /**
     * Una cartella del telefono, per chi ha dato l'accesso ai file; senza [context] Android non la rilegge (una cartella dell'app). [own] è il
     * nome del file provvisorio di chi ne usa sempre uno suo: così toglie solo quello.
     */
    class Folder(private val context: Context?, private val folder: File, private val own: String? = null) : BackupPlace {
        override fun keep(name: String, size: Long, write: (OutputStream) -> Unit, verify: (InputStream) -> Unit): String {
            if (!folder.isDirectory && !folder.mkdirs()) throw CasadocException(UiText(R.string.common_cannot_write_there))
            // quello che resta di una copia fermata con l'app chiusa: intera non è mai, e occupa quanto la libreria
            if (own != null) File(folder, own).delete()
            else folder.listFiles { f -> f.isFile && f.name.endsWith(Backups.EXTENSION + ".part") }?.forEach { it.delete() }
            if (folder.usableSpace < size + RESERVE) throw noSpace(size)
            val part = if (own != null) File(folder, own) else FileNames.free(folder, "$name.part", false)
            try {
                FileOutputStream(part).use {
                    write(it)
                    it.fd.sync()
                }
                part.inputStream().use(verify)
                val target = FileNames.free(folder, name, false)
                if (!part.renameTo(target)) throw IOException("il nome finale non si è potuto dare")
                // se no dal computer, col cavo, non si vede
                if (context != null) MediaScannerConnection.scanFile(context, arrayOf(target.path), null, null)
                return target.name
            } finally {
                part.delete()
            }
        }
    }

    companion object {
        /**
         * La copia nel posto scelto col selettore. In una cartella del telefono si scrive lì; in Download o in un collegamento si crea e si
         * verifica in [work], poi la si porta, e in [work] non resta niente. Dà il nome che ha preso.
         */
        fun keepIn(to: SavePlace, context: Context?, delivery: Delivery, work: File, progress: Progress, name: String, size: Long, write: (OutputStream) -> Unit, verify: (InputStream) -> Unit): String {
            if (to is SavePlace.Phone) return Folder(context, to.folder).keep(name, size, write, verify)
            val stage = File(work, "backup-" + java.util.UUID.randomUUID())
            try {
                val made = File(stage, Folder(null, stage).keep(name, size, write, verify))
                return delivery.deliverFile(made, to, progress).let { if (to == SavePlace.Downloads) it.shown else made.name }
            } finally {
                stage.deleteRecursively()
            }
        }

        private const val RESERVE = 16L * 1024 * 1024
        private fun noSpace(size: Long) = StorageException(UiText(R.string.backup_no_space, net.maxeo.casadoc.l10n.Formats.size(size)))
    }
}
