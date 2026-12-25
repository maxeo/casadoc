package net.maxeo.casadoc.edit

import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import java.io.File
import java.nio.charset.Charset

/** Il file che si sta modificando. */
sealed interface EditTarget {
    /** Un file del telefono, dov'è. */
    data class Phone(val path: String) : EditTarget

    /** Un allegato di un casadoc della libreria. */
    data class Attachment(val document: String, val item: String) : EditTarget

    /** Un file di Documenti. */
    data class LibraryFile(val id: String) : EditTarget

    /** Un file di un collegamento, com'era [entry] quando lo si è aperto o salvato, nella cartella [folder]; [copy] è quello scaricato che si sta guardando. */
    data class Remote(val account: String, val folder: String, val entry: RemoteEntry, val copy: String) : EditTarget

    /** Un file di un'altra app; [copy] è la copia che si sta guardando. */
    data class Shared(val uri: String, val copy: String) : EditTarget

    /** Quello che serve a una bozza per ritrovarlo con [of]. */
    fun fields(): Array<Pair<String, JsonValue?>> = when (this) {
        is Phone -> arrayOf("path" to JsonText(path))
        is Attachment -> arrayOf("document" to JsonText(document), "item" to JsonText(item))
        is LibraryFile -> arrayOf("library" to JsonText(id))
        is Shared -> arrayOf("uri" to JsonText(uri), "copy" to JsonText(copy))
        is Remote -> arrayOf("copy" to JsonText(copy), "remote" to JsonObject("account" to JsonText(account), "folder" to JsonText(folder), "id" to JsonText(entry.id), "name" to JsonText(entry.name),
            "size" to entry.size?.let(::JsonNumber), "modified" to entry.modified?.let(::JsonNumber), "version" to entry.version?.let(::JsonText)))
    }

    companion object {
        fun of(o: JsonObject): EditTarget {
            val uri = o["uri"].text
            val path = o["path"].text
            val library = o["library"].text
            val remote = o["remote"] as? JsonObject
            return when {
                remote != null -> Remote(remote["account"].text!!, remote["folder"].text!!, RemoteEntry(remote["id"].text!!, remote["name"].text!!, false,
                    (remote["size"] as? JsonNumber)?.raw?.toLong(), (remote["modified"] as? JsonNumber)?.raw?.toLong(), remote["version"].text), o["copy"].text!!)
                path != null -> Phone(path)
                uri != null -> Shared(uri, o["copy"].text!!)
                library != null -> LibraryFile(library)
                else -> Attachment(o["document"].text!!, o["item"].text!!)
            }
        }
    }
}

/** Un testo che si sta scrivendo, con quello che serve per riprenderlo dopo che l'app è stata chiusa. */
class Draft(
    val target: EditTarget, val name: String, val type: String,
    /** L'impronta del file quando lo si è aperto o salvato. */
    val digest: String,
    val encoding: TextEncoding,
    /** Il separatore della tabella; null se si modifica come testo. */
    val separator: Char?,
    /** Diverso da quello che c'è nel file. */
    val dirty: Boolean,
    val text: String,
) {
    fun write(file: File) {
        val t = target
        val head = JsonObject("name" to JsonText(name), "type" to JsonText(type), "digest" to JsonText(digest), "charset" to JsonText(encoding.charset.name()),
            "bom" to JsonBool(encoding.bom), "separator" to separator?.let { JsonText(it.toString()) }, "dirty" to JsonBool(dirty),
            *t.fields())
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".new")
        temp.writeText(Json.compact(head) + "\n" + text)
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }

    companion object {
        /** La bozza in [file], o null se non c'è o non si legge. */
        fun read(file: File): Draft? = runCatching {
            if (!file.isFile) return null
            val all = file.readText()
            val o = Json.parse(all.substringBefore('\n')) as JsonObject
            Draft(EditTarget.of(o), o["name"].text!!, o["type"].text.orEmpty(), o["digest"].text!!, TextEncoding(Charset.forName(o["charset"].text!!), (o["bom"] as JsonBool).value),
                o["separator"].text?.firstOrNull(), (o["dirty"] as JsonBool).value, all.substringAfter('\n'))
        }.getOrNull()
    }
}
