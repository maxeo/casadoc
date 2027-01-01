package net.maxeo.casadoc.files

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import java.io.File
import java.util.concurrent.CancellationException

/** Le parti del cestino: i due cestini e, dentro quello di Casadoc, i documenti e i file del telefono. */
enum class TrashPart(@StringRes val label: Int) {
    ANDROID(R.string.files_trash_android), CASADOC(R.string.files_trash_casadoc), DOCUMENTS(R.string.common_documents), FILES(R.string.files_trash_phone_files);

    fun holds(t: TrashItem): Boolean = when (this) {
        ANDROID -> t.uri != null
        CASADOC -> t.uri == null
        DOCUMENTS -> t.document != null
        FILES -> t.uri == null && t.document == null
    }
}

/** Quante voci ci sono nel cestino e quanto occupano, in tutto e per ogni parte. */
class TrashTotals(items: List<TrashItem>) {
    class Part(val count: Int, val size: Long)

    val whole = part(items)
    private val parts = TrashPart.entries.associateWith { p -> part(items.filter(p::holds)) }

    /** Si dividono solo se ci sono sia documenti sia file del telefono. */
    val split = get(TrashPart.DOCUMENTS).count > 0 && get(TrashPart.FILES).count > 0

    operator fun get(p: TrashPart): Part = parts.getValue(p)

    private fun part(items: List<TrashItem>) = Part(items.size, items.sumOf { it.entry.size })
}

/** Il cestino mentre si fa pulizia: occupa spazio finché non si svuota, e svuotandolo va via tutto, non solo quello che ci è arrivato adesso ([just], gli id). */
class TrashHeap(val items: List<TrashItem>, just: Set<String>) {
    private val fresh = items.filter { it.id in just }
    val size = items.sumOf { it.entry.size }

    /** Quanto pesa quello appena eliminato, se nel cestino c'era già altro; null se non c'è niente da distinguere. */
    val arrived = if (fresh.isEmpty() || fresh.size == items.size) null else fresh.sumOf { it.entry.size }
}

/** Il cestino di Android, che si raggiunge solo dal suo indice dei file. */
interface SystemTrash {
    /** Gli indirizzi di [files] nell'indice, facendoci prima mettere quelli che mancano; chi non c'è neanche dopo non è nel risultato. */
    fun find(files: List<File>): Map<File, String>

    /** Vero solo se [file] è davvero passato nel cestino; se no è rimasto dov'era. */
    fun put(file: File, uri: String): Boolean

    /** Rimette in [folder] i file che ci stavano e sono ancora lì sotto, nascosti; dà dove sono finiti. */
    fun release(folder: File): List<File>
}

/**
 * Manda dei file nel cestino giusto: quelli sciolti della memoria interna in quello di Android, tutto il resto e quello che
 * Android non accetta in quello di Casadoc. [system] è null se il telefono non ne ha uno (prima di Android 11).
 */
class Trashing(private val volumeOf: (File) -> File, private val primary: File, private val system: SystemTrash?) {
    class Result {
        var done = 0
            internal set

        /** Quelli finiti nel cestino di Casadoc: Android non sa ancora che si sono spostati. */
        val moved = ArrayList<File>()

        /** Il primo che non si è riuscito a eliminare. */
        var refused: Exception? = null
            internal set
        var cancelled = false
            internal set
    }

    /** Mette nel cestino di Casadoc quello che c'era in [file] prima di riscriverlo: un file che resta dov'è, Android nel suo non lo può avere. */
    fun keep(file: File, bytes: ByteArray) = Trash(volumeOf(file)).keep(file, bytes)

    fun put(files: List<File>, progress: Progress): Result {
        val result = Result()
        val quiet = HashMap<File, Boolean>()
        try {
            for (group in files.chunked(GROUP)) {
                progress.step(result.done.toLong(), files.size.toLong(), group[0].name)
                val uris = group.filter { suits(it, quiet) }.takeIf { it.isNotEmpty() }?.let { system?.find(it) }.orEmpty()
                for (f in group) {
                    progress.step(result.done.toLong(), files.size.toLong(), f.name)
                    try {
                        if (uris[f]?.let { system!!.put(f, it) } != true) {
                            if (f.isDirectory && !f.isLink()) keepApart(f)
                            Trash(volumeOf(f)).put(f)
                            result.moved += f
                        }
                        result.done++
                    } catch (e: Exception) {
                        result.refused = result.refused ?: e
                    }
                }
            }
        } catch (e: CancellationException) {
            result.cancelled = true
        }
        return result
    }

    // i file di una cartella già eliminati per conto loro restano voci a sé: se no se ne andrebbero con lei. I giorni ripartono, perché
    // il cestino di Casadoc può tenerli meno di quello di Android
    private fun keepApart(folder: File) {
        for (file in system?.release(folder).orEmpty()) try {
            Trash(volumeOf(file)).put(file)
        } catch (e: FileProblem) {
            // va con la cartella
        }
    }

    /** Se [file] può andare nel cestino di Android: niente cartelle, altre memorie, né quello che è nascosto alla Galleria. */
    fun suits(file: File): Boolean = suits(file, HashMap())

    private fun suits(file: File, quiet: MutableMap<File, Boolean>): Boolean =
        system != null && !file.isLink() && file.isFile && volumeOf(file) == primary && !file.name.startsWith('.') &&
            // ci mette davanti la scadenza, e un nome che così diventa troppo lungo lo taglia
            file.name.toByteArray().size <= MAX_NAME && !isQuiet(file.parentFile, quiet)

    private fun isQuiet(folder: File?, known: MutableMap<File, Boolean>): Boolean = when {
        folder == null || !folder.startsWith(primary) -> true
        folder == primary -> File(folder, NO_MEDIA).exists()
        else -> known[folder] ?: (folder.name.startsWith('.') || File(folder, NO_MEDIA).exists() || isQuiet(folder.parentFile, known)).also { known[folder] = it }
    }

    private companion object {
        const val GROUP = 50
        const val NO_MEDIA = ".nomedia"
        // 255 byte meno «.trashed-1234567890-»
        const val MAX_NAME = 235
    }
}
