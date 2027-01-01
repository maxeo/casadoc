package net.maxeo.casadoc.files

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * Una voce del cestino: [file] è dove sta adesso, [origin] da dove viene, [deleted] quando ci è finita; [uri] solo per
 * quelle del cestino di Android, [document] solo per i documenti e le cartelle della libreria, [documents] quanti ne ha una di quelle cartelle. [entry] è letto insieme all'elenco: la schermata non deve aspettare il disco.
 */
class TrashItem(
    internal val home: File, val file: File, val origin: File, val deleted: Long, val uri: String? = null, val document: String? = null,
    val entry: FileEntry = FileEntry.of(file), val documents: Int? = null,
    /** Fra i documenti protetti dal blocco (lock/AppLock.kt). */
    val locked: Boolean = false,
    /** Il titolo del casadoc da cui viene, per una registrazione o un allegato. */
    val inside: String? = null,
) {
    val id: String get() = home.path
}

/**
 * Il cestino di una memoria: sta nella memoria stessa, così buttare e riprendere sono solo cambi di nome, istantanei anche
 * per una cartella enorme. Ogni voce è una cartella `<id>/` con `info.json` (scritto prima di spostare: se l'app muore in
 * mezzo il percorso d'origine c'è già) e `file/<nome>`.
 */
class Trash(private val volume: File, private val now: () -> Long = System::currentTimeMillis) {
    private val root get() = File(volume, "$FOLDER/cestino")

    /** Sposta [file] nel cestino. Se non si può, il file resta dov'è. */
    fun put(file: File) = enter(file) { if (!Renames.rename(file, it)) throw IOException() }

    /** Mette nel cestino [bytes], quello che c'era in [file] prima di riscriverlo. [file] resta dov'è. */
    fun keep(file: File, bytes: ByteArray) = enter(file) { copy ->
        try {
            FileOutputStream(copy).use {
                it.write(bytes)
                it.fd.sync()
            }
        } catch (e: IOException) {
            copy.delete()
            throw e
        }
    }

    private fun enter(file: File, move: (File) -> Unit) {
        if (!file.present()) throw FileProblem(UiText(R.string.common_named_file_gone, file.name))
        if (owns(file) || FileTree.isReserved(file) || volume.path == file.path || volume.path.startsWith(file.path + File.separator)) throw FileProblem(UiText(R.string.files_cannot_be_deleted, file.name))
        val home = File(root, UUID.randomUUID().toString())
        val inside = File(home, "file")
        if (!inside.mkdirs()) throw FileProblem(UiText(R.string.files_trash_not_ready, file.name))
        try {
            // relativo alla memoria: una scheda SD messa in un altro telefono ha un altro percorso
            File(home, INFO).writeText(Json.write(JsonObject("path" to JsonText(file.relativeTo(volume).invariantSeparatorsPath), "deleted" to JsonNumber(now()))))
            move(File(inside, file.name))
        } catch (e: IOException) {
            // solo la cartella appena fatta, mai il file: se è vuota va via, se no resta nel cestino
            if (inside.list()?.isEmpty() == true) FileTree.delete(home)
            throw FileProblem(UiText(R.string.files_delete_failed, file.name))
        }
    }

    /** Dal più recente. */
    fun list(): List<TrashItem> = root.listFiles().orEmpty().mapNotNull { home ->
        val file = File(home, "file").listFiles()?.firstOrNull() ?: return@mapNotNull null
        val info = runCatching { Json.parse(File(home, INFO).readText()) as? JsonObject }.getOrNull()
        // un percorso che esce dalla memoria non l'ha scritto l'app
        val origin = info?.get("path").text?.let { File(volume, it) }?.takeIf { it.normalize().startsWith(volume) && it.normalize() != volume } ?: File(volume, file.name)
        TrashItem(home, file, origin, (info?.get("deleted") as? JsonNumber)?.double?.toLong() ?: home.lastModified())
    }.sortedByDescending { it.deleted }

    /** Rimette [item] dov'era, con un altro nome se intanto il posto è stato preso; dà dove è finito. */
    fun restore(item: TrashItem): File {
        val folder = item.origin.parentFile ?: volume
        if (!folder.isDirectory && !folder.mkdirs()) throw FileProblem(UiText(R.string.files_folder_not_recreated, folder.name))
        val target = synchronized(Renames) { FileNames.free(folder, item.origin.name, item.file.isDirectory).takeIf { Renames.rename(item.file, it) } } ?: throw FileProblem(UiText(R.string.files_restore_failed, item.origin.name))
        FileTree.delete(item.home)
        return target
    }

    fun delete(item: TrashItem, step: (String) -> Unit = {}) = try {
        FileTree.delete(item.home, step)
    } catch (e: IOException) {
        throw FileProblem(UiText(R.string.files_delete_failed, item.origin.name))
    }

    /** Via quello che sta nel cestino da più di [days] giorni e gli avanzi di operazioni interrotte. */
    fun tidy(days: Int = KEEP_DAYS) {
        // null vuol dire che non si è riusciti a leggere, non che è vuota
        for (home in root.listFiles().orEmpty()) if (File(home, "file").list()?.isEmpty() == true && home.lastModified() < now() - DAY) runCatching { FileTree.delete(home) }
        for (item in list()) if (item.deleted < now() - days * DAY) runCatching { delete(item) }
    }

    companion object {
        /** Da dove viene un file del cestino di Android: `.trashed-<scadenza>-<nome>`, nella sua cartella o (da Android 17) sotto `.trash-storage/`. */
        fun systemOrigin(file: File) = File(file.invariantSeparatorsPath.replaceFirst("/.trash-storage/", "/")).let { it.resolveSibling(it.name.replaceFirst(Regex("^\\.trashed-\\d+-"), "")) }

        /**
         * Quando [file] è finito nel cestino di Android, che dice solo la scadenza, in secondi: [expires] nel suo indice, o quella nel
         * nome se lì manca. Tiene i file sempre [KEEP_DAYS] giorni.
         */
        fun systemDeleted(file: File, expires: Long): Long {
            val end = expires.takeIf { it > 0 } ?: Regex("^\\.trashed-(\\d+)-").find(file.name)?.groupValues?.get(1)?.toLongOrNull() ?: return file.lastModified()
            return end * 1000 - KEEP_DAYS * DAY
        }

        /** La cartella dell'app in ogni memoria: cestino e lavori in corso. Non si mostra mai fra i file. */
        const val FOLDER = ".Casadoc"
        /** Quanti giorni tiene i file il cestino di Android, sempre, e il nostro se non si sceglie altro. */
        const val KEEP_DAYS = 30
        private const val INFO = "info.json"
        const val DAY = 86_400_000L

        /** Un file del cestino di Android, o la cartella in cui da Android 17 li tiene: si vedono nel cestino, non fra i file. */
        fun isSystem(file: File) = file.name.startsWith(".trashed-") || file.name == ".trash-storage"

        fun owns(file: File): Boolean = generateSequence(file) { it.parentFile }.any { it.name == FOLDER }
    }
}

/** Cambi di nome sul disco. Chi cerca un nome libero e poi lo prende tiene il blocco su questo oggetto: due insieme sceglierebbero lo stesso. */
internal object Renames {
    /** Sposta [from] in [to] senza copiare, prendendo il posto di un file che ci fosse già; falso se non si può (un'altra memoria). */
    fun rename(from: File, to: File): Boolean = try {
        java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        true
    } catch (e: IOException) {
        false
    }
}
