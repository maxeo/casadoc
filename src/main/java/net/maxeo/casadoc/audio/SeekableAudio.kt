package net.maxeo.casadoc.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.format.WebmOpus
import net.maxeo.casadoc.library.Library
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Le registrazioni fatte dal browser sono WebM scritti a flusso, senza indice: Android li ascolta dall'inizio, ma spostarsi
 * riporta a zero. Qui gli stessi pacchetti Opus si riversano in un Ogg, dove ci si sposta sempre: niente ricodifica, il
 * documento non cambia, la copia sta nella cache e se ne tiene una sola.
 */
object SeekableAudio {
    private const val HEAD = 64 * 1024
    private const val BETWEEN = "_"

    // accanto alla copia, di che file è
    private const val FROM = ".from"
    private val CUES = byteArrayOf(0x1c, 0x53, 0xbb.toByte(), 0x6b)

    /** True se è un WebM che non dice dove sta il suo indice. */
    fun needed(file: File): Boolean {
        if (!file.name.endsWith(".webm", ignoreCase = true)) return false
        val head = ByteArray(minOf(file.length(), HEAD.toLong()).toInt())
        RandomAccessFile(file, "r").use { it.readFully(head) }
        return (0..head.size - CUES.size).none { i -> CUES.indices.all { head[i + it] == CUES[it] } }
    }

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    // comincia col suo documento, che resta lo stesso se il file cambia nome
    private fun owner(file: File) = hash(Library.ownerIn(file.path)) + BETWEEN
    private fun nameOf(file: File) = owner(file) + hash("${file.path}|${file.length()}|${file.lastModified()}")

    /** Toglie la copia fatta per [file], anche quando aveva un altro nome. */
    fun forget(file: File, folder: File) {
        val own = owner(file)
        folder.listFiles { f -> f.name.startsWith(own) }?.forEach { it.delete() }
    }

    /** I file di cui c'è la copia. */
    fun sources(folder: File): List<File> = folder.listFiles { f -> f.name.endsWith(FROM) }.orEmpty().map { File(it.readText()) }

    /** Toglie le copie di [files], e quelle che non dicono di chi sono. */
    fun drop(files: Set<File>, folder: File) {
        for (f in files) forget(f, folder)
        folder.listFiles { f -> !File(folder, f.name.substringBeforeLast('.') + FROM).isFile }?.forEach { it.delete() }
    }

    /** Butta quella di prima della 0.4.14: dal nome non si sa di che documento è. */
    fun tidy(folder: File) {
        folder.listFiles { f -> BETWEEN !in f.name }?.forEach { it.delete() }
    }

    /** La copia in cui ci si può spostare, fatta adesso se non c'è già; null se questo audio non si può riversare. */
    suspend fun copy(file: File, folder: File): File? = withContext(Dispatchers.IO) {
        val name = nameOf(file)
        val done = File(folder, "$name.ogg")
        if (done.isFile) return@withContext done
        folder.deleteRecursively()
        folder.mkdirs()
        // l'Ogg è appena più grande; il telefono non si riempie per una comodità
        if (folder.usableSpace < file.length() * 5 / 4 + 128L * 1024 * 1024) return@withContext null
        val partial = File(folder, "$name.part")
        try {
            File(folder, name + FROM).writeText(file.path)
            val job = currentCoroutineContext()
            file.inputStream().buffered(256 * 1024).use { from ->
                partial.outputStream().buffered(256 * 1024).use { to -> WebmOpus.toOgg(from, to) { job.ensureActive() } }
            }
            if (partial.renameTo(done)) done else null
        } catch (e: WebmOpus.Unsupported) {
            null
        } finally {
            partial.delete()
        }
    }
}
