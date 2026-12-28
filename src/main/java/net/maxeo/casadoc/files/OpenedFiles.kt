package net.maxeo.casadoc.files

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import java.io.File
import java.io.IOException

/** Un collegamento a un file aperto: dov'è, mai una sua copia. [key] dice se due sono lo stesso. */
sealed interface OpenedFile {
    val key: String

    data class OnPhone(val path: String) : OpenedFile {
        override val key get() = "phone:$path"
    }

    /** Una voce di Documenti. Il nome si chiede ogni volta alla libreria: qui non si scrive. */
    data class InLibrary(val id: String) : OpenedFile {
        override val key get() = "library:$id"
    }

    /** Un file di un'altra app, che ha lasciato a CasaDoc il permesso di rileggerlo. */
    data class Shared(val uri: String, val name: String) : OpenedFile {
        override val key get() = "shared:$uri"
    }
}

/**
 * L'elenco degli ultimi file aperti, dal più recente, in un file della cartella privata. Non sa niente di blocco e Cassaforte: chi lo usa
 * (`RecentFiles`) decide che cosa ci può stare. Bloccante, da qualunque thread; le funzioni che tolgono danno quello che è uscito.
 */
class OpenedFiles(private val store: File) {
    private var known: List<OpenedFile>? = null

    @Synchronized fun all(): List<OpenedFile> = known ?: read().also { known = it }

    /** Mette [x] in cima, anche se c'era già. */
    @Synchronized fun add(x: OpenedFile): List<OpenedFile> {
        val next = listOf(x) + all().filter { it.key != x.key }
        save(next.take(MAX))
        return next.drop(MAX)
    }

    @Synchronized fun remove(which: (OpenedFile) -> Boolean): List<OpenedFile> {
        val (gone, kept) = all().partition(which)
        if (gone.isNotEmpty()) save(kept)
        return gone
    }

    private fun read(): List<OpenedFile> = try {
        if (!store.isFile) emptyList() else (Json.parse(store.readText()) as? JsonArray)?.items.orEmpty().mapNotNull { (it as? JsonObject)?.let(::parse) }.distinctBy { it.key }.take(MAX)
    } catch (e: IOException) {
        emptyList()
    } catch (e: JsonException) {
        emptyList()
    }

    private fun parse(o: JsonObject): OpenedFile? = o["path"].text?.let { OpenedFile.OnPhone(it) } ?: o["document"].text?.let { OpenedFile.InLibrary(it) }
        ?: o["uri"].text?.let { OpenedFile.Shared(it, o["name"].text.orEmpty()) }

    private fun save(list: List<OpenedFile>) {
        known = list
        val temp = File(store.path + ".part")
        try {
            if (list.isEmpty()) {
                // spento o svuotato, sul disco non resta nemmeno un nome
                store.delete()
                return
            }
            store.parentFile?.mkdirs()
            temp.writeText(Json.write(JsonArray(list.map {
                when (it) {
                    is OpenedFile.OnPhone -> JsonObject("path" to JsonText(it.path))
                    is OpenedFile.InLibrary -> JsonObject("document" to JsonText(it.id))
                    is OpenedFile.Shared -> JsonObject("uri" to JsonText(it.uri), "name" to JsonText(it.name))
                }
            })))
            if (!temp.renameTo(store)) temp.copyTo(store, overwrite = true)
        } catch (e: IOException) {
            // senza spazio non si ricorda; ma quello di prima può avere un file che adesso non ci deve più stare
            store.delete()
        } finally {
            temp.delete()
        }
    }

    companion object {
        const val MAX = 30
    }
}
