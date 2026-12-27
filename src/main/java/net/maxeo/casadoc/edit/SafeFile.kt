package net.maxeo.casadoc.edit

import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.isLink
import net.maxeo.casadoc.files.present
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Creare e riscrivere un file del telefono senza mai lasciarlo a metà. Tutto bloccante. */
object SafeFile {
    private val TEMPORARY = Regex("\\.casadoc-[0-9a-f-]{36}\\.tmp")
    private const val HOUR = 3_600_000L

    fun digest(bytes: ByteArray): String = digest(bytes.inputStream())

    fun digest(input: InputStream): String {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    /** Un file nuovo e vuoto in [folder]; se il nome è già preso si ferma, senza toccare quello che c'è. */
    fun create(folder: File, name: String): File {
        FileNames.problem(name)?.let { throw FileProblem(it) }
        val file = File(folder, name)
        if (file.present()) throw FileProblem(UiText(R.string.files_name_taken, name))
        try {
            Files.createFile(file.toPath())
        } catch (e: FileAlreadyExistsException) {
            throw FileProblem(UiText(R.string.files_name_taken, name))
        } catch (e: IOException) {
            throw FileProblem(UiText(R.string.edit_cannot_create_here))
        }
        return file
    }

    /** Se [file] ha ancora il contenuto di impronta [digest]. */
    fun isStill(file: File, digest: String): Boolean = file.isFile && file.inputStream().use { digest(it) } == digest

    /**
     * Mette [bytes] al posto del contenuto di [file]: si scrivono in un file accanto, che prende il suo nome solo quando è intero.
     * Dà falso, senza cambiare niente, se il contenuto non è più quello di impronta [expected]; con null si sovrascrive comunque.
     */
    fun replace(file: File, bytes: ByteArray, expected: String?): Boolean = replace(file, bytes.size.toLong(), { it.write(bytes) }) { expected == null || isStill(it, expected) }

    /** Come l'altra, con [size] byte scritti da [write]; [still] guarda il file di prima all'ultimo momento, e se dice di no resta quello. */
    fun replace(file: File, size: Long, write: (FileOutputStream) -> Unit, still: (File) -> Boolean): Boolean {
        // di un collegamento si cambia il file a cui porta
        val target = if (file.isLink()) file.canonicalFile else file
        val folder = target.parentFile
        if (folder == null || !folder.isDirectory) throw FileProblem(UiText(R.string.edit_folder_gone))
        if (folder.roomLeft() < size + FileOperations.RESERVE) throw FileProblem(FileOperations.NO_SPACE)
        tidy(folder)
        val temp = File(folder, ".casadoc-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use {
                write(it)
                it.fd.sync()
            }
            // si guarda all'ultimo momento, col file nuovo già pronto
            if (!still(target)) return false
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return true
        } catch (e: IOException) {
            throw FileProblem(UiText(R.string.edit_cannot_save_here, file.name))
        } finally {
            temp.delete()
        }
    }

    // gli avanzi di un salvataggio interrotto dalla chiusura dell'app
    private fun tidy(folder: File) {
        val old = System.currentTimeMillis() - HOUR
        folder.listFiles { f -> TEMPORARY.matches(f.name) && f.lastModified() < old }?.forEach { it.delete() }
    }
}
