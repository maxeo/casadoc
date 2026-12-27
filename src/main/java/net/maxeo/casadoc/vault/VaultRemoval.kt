package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.LibraryFolder
import java.io.IOException

/**
 * Toglie la cassaforte: tutto torna nella libreria, un documento alla volta, e solo quando riletta dal disco è vuota se ne va anche lei. Dove
 * ci si ferma si riprende, perché quello che è già uscito non c'è più da portare e le cartelle già rifatte si riconoscono dal nome.
 */
class VaultRemoval(private val vault: OpenVault, private val library: Library, private val moves: VaultMoves) {
    fun run(progress: Progress = Progress()) {
        val store = vault.store
        val places = folders(store)
        val items = store.items()
        // ogni byte passa due volte: scrivendolo e rileggendolo
        val total = items.sumOf { it.size } * 2
        var before = 0L
        var failure: IOException? = null
        for (x in items) {
            progress.step(before, total, "")
            try {
                moves.moveOut(store, x.id, places[folderOf(store, x)], Progress { done, _, _ -> progress.step(before + done, total, "") }, trashed = x.trashed != null)
            } catch (e: IOException) {
                // uno rovinato resta dov'è e non ferma gli altri; un disco pieno sì
                if (e is StorageException || e is VaultException && e.problem != VaultProblem.DAMAGED) throw e
                failure = failure ?: e
            }
            before += x.size * 2
        }
        failure?.let { throw it }
        vault.folder.vanish(store)
    }

    /** Le cartelle di là con quelle di qui: una con lo stesso nome nello stesso posto è la stessa. */
    private fun folders(store: SealedStore): Map<String?, String> {
        val inside = store.folders()
        val places = HashMap<String?, String>()
        fun add(f: LibraryFolder, parent: String?) {
            val there = library.folders().inside(parent).firstOrNull { it.name.equals(f.name, ignoreCase = true) }?.id ?: library.createFolder(f.name, parent)
            places[f.id] = there
            inside.inside(f.id).forEach { add(it, there) }
        }
        inside.inside(null).forEach { add(it, null) }
        return places
    }

    private fun folderOf(store: SealedStore, x: SealedItem): String? = if (x[Library.INFO] == null) null else
        runCatching { (Json.parse(String(store.stream(x.id, Library.INFO).use { it.readBytes() })) as JsonObject)["folder"].text }.getOrNull()
}
