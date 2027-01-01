package net.maxeo.casadoc.ui.files

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.files.index.IndexQuery
import net.maxeo.casadoc.files.index.Indexer
import net.maxeo.casadoc.files.index.Snippet
import net.maxeo.casadoc.files.index.TextHit
import java.io.File

/** La parte di «cerca» in «Telefono» che guarda dentro i file: quello che trova va sotto i file trovati per nome. */
class InsideSearch(val indexer: Indexer, /** I file che qui si possono far vedere. */ private val sees: (FileEntry) -> Boolean = { true }) {
    /** Dove si è trovato, per percorso; anche di file trovati già per nome. */
    private var hits by mutableStateOf<Map<String, TextHit>>(emptyMap())
    private var query = ""

    /** I file trovati solo per quello che contengono. */
    private var only by mutableStateOf<Set<String>>(emptySet())

    fun clear() {
        hits = emptyMap()
        only = emptySet()
    }

    suspend fun find(roots: List<File>, query: String, category: Category?) {
        val found = if (indexer.searching) withContext(Dispatchers.IO) { roots.flatMap { root -> indexer.find(root, query, category) { ensureActive() } } }.filter { sees(it.entry) } else emptyList()
        this.query = query
        hits = found.associateBy { it.entry.path }
    }

    /** I file [named], trovati per nome, e sotto quelli trovati solo dentro. */
    fun after(named: List<FileEntry>, order: SortOrder): List<FileEntry> {
        val taken = named.mapTo(HashSet()) { it.path }
        val inside = hits.values.map { it.entry }.filter { it.path !in taken }
        only = inside.mapTo(HashSet()) { it.path }
        return named + FileList.sort(inside, order)
    }

    fun isOnlyInside(e: FileEntry) = e.path in only

    fun snippet(e: FileEntry): Snippet? = hits[e.path]?.snippet

    /** Che cosa cercare nel visore di [e]. */
    fun wordFor(e: FileEntry): String? = snippet(e)?.let { IndexQuery.forViewer(query, it) }
}
