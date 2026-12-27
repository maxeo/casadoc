package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.matchFolders
import net.maxeo.casadoc.library.sane
import java.io.File
import java.io.IOException
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException

/**
 * Com'è andata un'unione: [added] documenti passati di qui, [same] che c'erano già, [left] che non si leggono e restano nell'altra cassaforte.
 * [stuck] sono le cartelle rimaste solo per quelli: aprirle col loro codice non cambierebbe niente.
 */
class JoinReport(val added: Int, val same: Int, val left: Int, val stuck: Set<File> = emptySet()) {
    internal operator fun plus(o: JoinReport) = JoinReport(added + o.added, same + o.same, left + o.left, stuck + o.stuck)
}

/**
 * Porta in [home] i documenti di una cassaforte a parte. I file non si riscrivono: ognuno ha la sua chiave, ed è legato a dove è nato, non a
 * dove sta. Si richiude solo la scheda, con la chiave di qui, e la cartella passa con una rinomina: un documento è sempre in una delle due.
 * Interrotta, si rifà e riprende. Niente di quello che c'è qui cambia: un documento diverso con lo stesso id ne prende un altro, e uno che
 * sembra già qui si salta solo se quello di qui si rilegge intero.
 */
internal class VaultUnion(private val home: OpenVault) {
    private val store = home.store

    /** Com'era un documento di qui quando lo si è riletto. */
    private class Seen(val revision: Long, val intact: Boolean)

    /** Quelle a parte che sono questa stessa cassaforte, se la chiave di qui le apre; le altre aspettano il loro codice. */
    fun joinSame(progress: Progress, now: Long): JoinReport {
        require(VaultKeys.validId(home.folder.root.name))
        var all = JoinReport(0, 0, 0)
        var failed: Exception? = null
        for (f in VaultPlace(home.folder.root.absoluteFile.parentFile!!, home.folder.disk).waiting()) try {
            // la chiave è cambiata solo se si è rifatto il codice: di solito è ancora quella
            progress.step(0, 0, "")
            if (f.keys().id == home.keys.id) opened(f)?.use { all += join(it, progress, now) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!store.isOpen) throw VaultException(VaultProblem.CLOSED, e)
            // una rovinata aspetta e basta; per un guaio del disco si va avanti con le altre, e poi lo si dice
            if (e !is VaultException) failed = failed ?: e
        }
        failed?.let { throw it }
        return all
    }

    private fun opened(f: VaultFolder): OpenVault? = f.copies().firstNotNullOfOrNull { k ->
        val key = store.withKey { it.copyOf() }
        val previous = k.previous?.let { Seals.open(key, Seals.about(k.id, "previous"), it) ?: return@firstNotNullOfOrNull null }
        val other = SealedStore(f, k.id, key, previous)
        try {
            other.load(tidy = false)
        } catch (e: Exception) {
            other.close()
            throw e
        }
        if (other.report.foldersLost && other.items().isEmpty()) null.also { other.close() } else OpenVault(f, k, other)
    }

    /** Rileggere può essere lungo, e si fa senza fermare nessuno; coi blocchi in mano si guarda solo che le revisioni siano ancora quelle. */
    fun join(other: OpenVault, progress: Progress, now: Long): JoinReport {
        require(other.folder.root.name.startsWith(VaultPlace.WAITING) && other.folder.root != home.folder.root)
        val wanted = other.store.items().mapTo(HashSet(), ::likeness)
        val seen = HashMap<String, Seen>()
        fun unseen() = store.items().filter { likeness(it) in wanted && seen[it.id]?.revision != it.revision }
        for (n in 1..TRIES) {
            reread(unseen(), seen, progress)
            // sempre in quest'ordine: prima quella di casa. Chi cambia di continuo alla fine non conta come uguale, e quello che arriva gli resta accanto
            home.folder.working { other.folder.working { if (n < TRIES && unseen().isNotEmpty()) null else joined(other, seen, progress, now) } }?.let { return it }
        }
        error("mai")
    }

    private fun reread(all: List<SealedItem>, seen: MutableMap<String, Seen>, progress: Progress) {
        val total = all.sumOf { x -> x.entries.sumOf { it.size } }
        var done = 0L
        for (x in all) {
            progress.step(done, total, "")
            seen[x.id] = Seen(x.revision, intact(x) { n ->
                done += n
                progress.step(minOf(done, total), total, "")
            })
        }
    }

    /** Se tutti i file di [x] si rileggono e sono quelli che dice la scheda. Un errore del disco non vuol dire che non lo siano: si lancia, e ci si riprova. */
    private fun intact(x: SealedItem, step: (Int) -> Unit): Boolean = try {
        x.entries.all { e ->
            val sha = MessageDigest.getInstance("SHA-256")
            val size = store.stream(x.id, e.path).use { it.pour(DigestOutputStream(Nowhere, sha), step) }
            size == e.size && sha.digest().hex() == e.sha256
        }
    } catch (e: IOException) {
        when {
            // chiusa, le chiavi sono azzerate: anche un file sano sembrerebbe rovinato
            !store.isOpen -> throw VaultException(VaultProblem.CLOSED, e)
            e is VaultException && (e.problem == VaultProblem.DAMAGED || e.problem == VaultProblem.GONE) -> false
            x.entries.any { it.place != null && !File(File(home.folder.items, x.id), it.place).exists() } -> false
            else -> throw e
        }
    }

    private fun joined(other: OpenVault, seen: Map<String, Seen>, progress: Progress, now: Long): JoinReport {
        // intanto l'ha già unita qualcun altro
        if (!other.folder.root.isDirectory) return JoinReport(0, 0, 0)
        val (folders, new) = matchFolders(other.store.folders().takeIf { it.sane } ?: FolderTree(), store.folders())
        if (new.isNotEmpty()) store.writeFolders(FolderTree(store.folders().all + new))
        val twins = store.items().filter { x -> seen[x.id]?.let { it.intact && it.revision == x.revision } ?: false }.groupByTo(HashMap(), ::likeness)
        val kept = HashSet<String>()
        val all = other.store.items()
        var added = 0
        try {
            for (x in all) {
                progress.step(0, 0, "")
                if (!File(other.folder.items, x.id).isDirectory) continue
                val near = twins[likeness(x)]
                val twin = near?.firstOrNull { it.id == x.id } ?: near?.firstOrNull()
                if (twin != null) {
                    near!! -= twin
                    kept += x.id
                    continue
                }
                val id = if (store.free(x.id)) x.id else UUID.randomUUID().toString()
                // nel cestino i giorni ripartono da adesso, come per la libreria: se no sparirebbe alla prima pulizia
                val moved = x.with(maxOf(x.revision, store.revision(id)), x.entries.map { refiled(it, folders) }, x.trashed?.let { now })
                store.take(File(other.folder.items, x.id), SealedItem.parse(id, moved.bytes()))
                other.store.left(x.id)
                added++
            }
        } finally {
            // le schede ci sono già: se il catalogo non si scrive adesso, si vedono lo stesso
            if (added > 0) runCatching { store.saveCatalog() }
        }
        val left = other.folder.itemNames() - kept
        if (left.isEmpty()) {
            val gone = home.folder.temp()
            home.folder.disk.move(other.folder.root, gone)
            other.close()
            runCatching { home.folder.disk.delete(gone) }
        }
        return JoinReport(added, kept.size, left.size, if (left.isEmpty()) emptySet() else setOf(other.folder.root))
    }

    /** Due documenti con questa uguale sono lo stesso, se i file sono davvero quelli delle schede. */
    private fun likeness(x: SealedItem) = (x.trashed != null) to digest(x)

    // le cose dell'app non contano, come nel ripristino della libreria: la stessa carta spostata in un'altra cartella è la stessa carta
    private fun digest(x: SealedItem) = MessageDigest.getInstance("SHA-256")
        .digest(x.entries.filter { !it.derived && it.path != Library.INFO }.map { "${it.path}|${it.size}|${it.sha256}" }.sorted().joinToString("\n").toByteArray()).hex()

    /** La cartella in cui sta il documento, che di qui può avere un altro id. */
    private fun refiled(e: SealedEntry, folders: Map<String, String>): SealedEntry {
        if (e.path != Library.INFO || e.data == null) return e
        val info = try {
            Json.parse(String(e.data)) as? JsonObject
        } catch (_: JsonException) {
            null
        }
        val from = info?.get("folder").text ?: return e
        val to = folders[from]?.takeIf { it != from } ?: return e
        val data = Json.write(info!!.with("folder", JsonText(to))).toByteArray()
        return SealedEntry(e.path, data.size.toLong(), e.modified, MessageDigest.getInstance("SHA-256").digest(data).hex(), e.derived, null, null, data, e.bound)
    }

    private companion object {
        const val TRIES = 3
    }
}
