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
import java.security.MessageDigest
import java.util.UUID

/** Com'è andata un'unione: [added] documenti passati di qui, [same] che c'erano già, [left] che non si leggono e restano nell'altra cassaforte. */
class JoinReport(val added: Int, val same: Int, val left: Int)

/**
 * Porta in [home] i documenti di una cassaforte a parte. I file non si riscrivono: ognuno ha la sua chiave, ed è legato a dove è nato, non a
 * dove sta. Si richiude solo la scheda, con la chiave di qui, e la cartella passa con una rinomina: un documento è sempre in una delle due.
 * Interrotta, si rifà e riprende. Niente di quello che c'è qui cambia: un documento diverso con lo stesso id ne prende un altro.
 */
internal class VaultUnion(private val home: OpenVault) {
    private val store = home.store

    /** Quelle a parte che sono questa stessa cassaforte, se la chiave di qui le apre; le altre aspettano il loro codice. */
    fun joinSame() {
        for (f in VaultPlace(home.folder.root.absoluteFile.parentFile!!, home.folder.disk).waiting()) runCatching {
            // la chiave è cambiata solo se si è rifatto il codice: di solito è ancora quella
            if (f.keys().id == home.keys.id) opened(f)?.use { join(it, Progress(), System.currentTimeMillis()) }
        }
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

    fun join(other: OpenVault, progress: Progress, now: Long): JoinReport = home.folder.working {
        require(other.folder.root.name.startsWith(VaultPlace.WAITING) && other.folder.root != home.folder.root)
        // sempre in quest'ordine: prima quella di casa
        other.folder.working { joined(other, progress, now) }
    }

    private fun joined(other: OpenVault, progress: Progress, now: Long): JoinReport {
        val (folders, new) = matchFolders(other.store.folders().takeIf { it.sane } ?: FolderTree(), store.folders())
        if (new.isNotEmpty()) store.writeFolders(FolderTree(store.folders().all + new))
        val twins = store.items().filter(store::whole).groupByTo(HashMap()) { (it.trashed != null) to digest(it) }
        val kept = HashSet<String>()
        val all = other.store.items()
        var added = 0
        try {
            for ((i, x) in all.withIndex()) {
                progress.step(i.toLong(), all.size.toLong(), "")
                val near = twins[(x.trashed != null) to digest(x)]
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
        return JoinReport(added, kept.size, left.size)
    }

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
}
