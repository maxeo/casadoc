package net.maxeo.casadoc.edit

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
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

    /** Un file di un'altra app; [copy] è la copia che si sta guardando. */
    data class Shared(val uri: String, val copy: String) : EditTarget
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
            "path" to (t as? EditTarget.Phone)?.let { JsonText(it.path) },
            "document" to (t as? EditTarget.Attachment)?.let { JsonText(it.document) }, "item" to (t as? EditTarget.Attachment)?.let { JsonText(it.item) },
            "library" to (t as? EditTarget.LibraryFile)?.let { JsonText(it.id) },
            "uri" to (t as? EditTarget.Shared)?.let { JsonText(it.uri) }, "copy" to (t as? EditTarget.Shared)?.let { JsonText(it.copy) })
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
            val uri = o["uri"].text
            val path = o["path"].text
            val library = o["library"].text
            val target = when {
                path != null -> EditTarget.Phone(path)
                uri != null -> EditTarget.Shared(uri, o["copy"].text!!)
                library != null -> EditTarget.LibraryFile(library)
                else -> EditTarget.Attachment(o["document"].text!!, o["item"].text!!)
            }
            Draft(target, o["name"].text!!, o["type"].text.orEmpty(), o["digest"].text!!, TextEncoding(Charset.forName(o["charset"].text!!), (o["bom"] as JsonBool).value),
                o["separator"].text?.firstOrNull(), (o["dirty"] as JsonBool).value, all.substringAfter('\n'))
        }.getOrNull()
    }
}
