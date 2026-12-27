package net.maxeo.casadoc.ui

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.archive.Archive
import net.maxeo.casadoc.archive.ArchiveEntry
import net.maxeo.casadoc.archive.PasswordException
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.photo.Thumbnails
import java.io.File
import java.util.UUID

/**
 * Le miniature delle foto dentro un archivio, solo delle righe che si stanno guardando. Un archivio che si legge solo dall'inizio
 * si scorre una volta per tante foto insieme, comprese le prossime della cartella. Si usa dal thread principale.
 */
class ArchiveThumbnails(private val context: Context, private val archive: Archive, private val file: File, private val scope: CoroutineScope) {
    private class Waiting(val entry: ArchiveEntry) {
        val answer = CompletableDeferred<Bitmap?>()
        @Volatile var wanted = true
    }

    private val name = "${file.path}|${file.lastModified()}|${file.length()}"
    private val queue = LinkedHashSet<Waiting>()
    private var running: Job? = null
    private var off = !archive.direct && file.length() > MAX_SEQUENTIAL

    fun has(e: ArchiveEntry) = !e.folder && e.size in 1..MAX_PHOTO && FileTypes.of(e.name)?.kind == FileKind.PHOTO

    /** La miniatura di [e]; null se non viene. [around] sono le voci della stessa cartella. */
    suspend fun of(e: ArchiveEntry, around: List<ArchiveEntry>): Bitmap? {
        if (!has(e)) return null
        Thumbnails.known(context, id(e), SIDE)?.let { return it }
        if (off || Thumbnails.failed(id(e), SIDE)) return null
        // scorrendo in fretta le righe passano e basta
        delay(100)
        val w = Waiting(e)
        queue += w
        if (running?.isActive != true) running = scope.launch { work(around) }
        try {
            return w.answer.await()
        } finally {
            w.wanted = false
            queue -= w
        }
    }

    private suspend fun work(around: List<ArchiveEntry>) {
        // le righe arrivate insieme si fanno insieme
        delay(50)
        while (queue.isNotEmpty() && !off) {
            val turn = queue.take(if (archive.direct) 3 else Int.MAX_VALUE)
            val entries = turn.map { it.entry }.associateByTo(LinkedHashMap()) { it.path }
            if (!archive.direct) {
                val from = around.indexOfFirst { it.path in entries }
                if (from >= 0) around.subList(from, around.size).asSequence().filter(::has).take(AHEAD).forEach { entries.putIfAbsent(it.path, it) }
            }
            val made = try {
                make(entries.values.toList(), turn)
            } catch (e: PasswordException) {
                off = true
                emptyMap()
            } catch (e: CancellationException) {
                // non le guarda più nessuno; se invece si chiude la schermata finisce anche il giro
                kotlin.coroutines.coroutineContext[Job]?.let { if (!it.isActive) throw e }
                emptyMap()
            }
            for (w in turn) {
                queue -= w
                w.answer.complete(made[w.entry.path])
            }
        }
        for (w in queue.toList()) w.answer.complete(null)
    }

    private suspend fun make(entries: List<ArchiveEntry>, turn: List<Waiting>): Map<String, Bitmap> = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "extract/${UUID.randomUUID()}")
        lateinit var progress: Progress
        // anche se le foto si rivelano molto più grandi di quanto dice l'indice
        val limit = entries.sumOf { it.size + (1L shl 20) }
        progress = Progress { done, _, _ -> if (done > limit || turn.none { it.wanted }) progress.cancel() }
        val out = HashMap<String, Bitmap>()
        try {
            try {
                archive.extract(entries, folder, progress)
            } catch (e: PasswordException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // rovinato in parte: valgono quelle che ci sono
            }
            for (e in entries) {
                val photo = File(folder, archive.diskName(e))
                if (photo.isFile) Thumbnails.of(context, photo, SIDE, id(e))?.let { out[e.path] = it }
                photo.delete()
            }
        } finally {
            folder.deleteRecursively()
        }
        out
    }

    private fun id(e: ArchiveEntry) = "$name|${e.path}"

    private companion object {
        const val SIDE = 160
        const val AHEAD = 40
        const val MAX_PHOTO = 30L shl 20

        /** Oltre, rileggere dall'inizio un archivio per qualche miniatura costerebbe troppo. */
        const val MAX_SEQUENTIAL = 300L shl 20
    }
}
