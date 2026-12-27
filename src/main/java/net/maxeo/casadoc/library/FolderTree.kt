package net.maxeo.casadoc.library

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text

/** Una cartella della libreria; [parent] null se sta in cima. */
data class LibraryFolder(val id: String, val name: String, val parent: String?)

/** Le cartelle della libreria, che stanno solo nel suo indice: spostare o rinominare non tocca i documenti. */
class FolderTree(all: List<LibraryFolder> = emptyList()) {
    // chi sta in una cartella che non c'è più, o dentro sé stesso, torna in cima
    val all: List<LibraryFolder> = all.distinctBy { it.id }.let { list ->
        val known = list.associateBy { it.id }
        list.map { f ->
            val above = generateSequence(f.parent) { known[it]?.parent }.take(list.size + 1).toList()
            if (f.parent != null && (f.parent !in known || f.id in above)) f.copy(parent = null) else f
        }
    }
    private val byId = this.all.associateBy { it.id }

    operator fun get(id: String?): LibraryFolder? = id?.let(byId::get)

    fun inside(parent: String?): List<LibraryFolder> = all.filter { it.parent == parent }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /** Dalla cima fino a [id] compresa. */
    fun way(id: String?): List<LibraryFolder> = generateSequence(this[id]) { this[it.parent] }.toList().reversed()

    /** La cartella [id] e tutte quelle sotto. */
    fun under(id: String): List<LibraryFolder> = all.filter { f -> way(f.id).any { it.id == id } }

    /** Il percorso di una cartella, o della libreria se [id] è null, come si legge e si copia; [top] è il nome della cima. */
    fun path(id: String?, top: String = "CasaDoc"): String = (listOf(top) + way(id).map { it.name }).joinToString("/")

    /** Se [folder] può finire dentro [target]: non in sé stessa né in una delle sue. */
    fun canMove(folder: String, target: String?): Boolean = way(target).none { it.id == folder }

    fun bytes(): ByteArray = Json.write(JsonObject("folders" to JsonArray(all.map {
        JsonObject("id" to JsonText(it.id), "name" to JsonText(it.name), "parent" to it.parent?.let(::JsonText))
    }))).toByteArray()

    companion object {
        fun parse(text: String) = FolderTree(list(text))

        /** Le cartelle com'è scritto, anche quelle dentro una che lì non c'è. */
        fun list(text: String): List<LibraryFolder> = ((Json.parse(text) as JsonObject)["folders"] as JsonArray).items.mapNotNull { x ->
            (x as? JsonObject)?.let { LibraryFolder(it["id"].text ?: return@mapNotNull null, it["name"].text ?: return@mapNotNull null, it["parent"].text) }
        }
    }
}
