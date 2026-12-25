package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Un collegamento com'è nell'elenco; con [locked] i suoi segreti non si aprono più e vanno chiesti di nuovo. */
data class SavedRemote(val account: RemoteAccount, val locked: Boolean = false)

/** I collegamenti salvati in [file], coi segreti cifrati da [secrets]. Bloccante. */
class RemoteAccounts(private val file: File, private val secrets: RemoteSecrets) {
    /** Quello che non si capisce si tiene com'è: lo può aver scritto una versione più nuova dell'app. */
    private fun rows(): List<JsonObject> {
        if (!file.isFile) return emptyList()
        return try {
            ((Json.parse(file.readText()) as? JsonObject)?.get("accounts") as? JsonArray)?.items?.filterIsInstance<JsonObject>()
        } catch (e: Exception) {
            if (e is IOException) throw e
            null
        } ?: emptyList<JsonObject>().also { file.renameTo(File(file.path + ".damaged")) }
    }

    @Synchronized fun list(): List<SavedRemote> = rows().mapNotNull(::read)

    fun find(id: String): SavedRemote? = list().firstOrNull { it.account.id == id }

    private fun read(o: JsonObject): SavedRemote? {
        val id = o["id"].text ?: return null
        val kind = RemoteKind.entries.firstOrNull { it.name == o["kind"].text } ?: return null
        var locked = false
        val fields = LinkedHashMap<RemoteField, String>()
        fun each(name: String, take: (RemoteField, String) -> Unit) = (o[name] as? JsonObject)?.fields?.forEach { (key, value) ->
            val field = RemoteField.entries.firstOrNull { it.name == key }
            val text = value.text
            if (field != null && text != null) take(field, text)
        }
        each("fields") { f, text -> fields[f] = text }
        each("secrets") { f, text -> secrets.open(text, "$id/${f.name}").let { if (it == null) locked = true else fields[f] = it } }
        return SavedRemote(RemoteAccount(id, kind, o["name"].text.orEmpty(), fields, o["trusted"].text), locked)
    }

    /** Aggiunge [account] in fondo, o lo mette al posto di quello con lo stesso id. */
    @Synchronized fun save(account: RemoteAccount) {
        val (hidden, plain) = account.fields.filterValues { it.isNotEmpty() }.entries.partition { it.key.secret }
        val row = JsonObject(listOfNotNull("id" to JsonText(account.id), "kind" to JsonText(account.kind.name), "name" to JsonText(account.name),
            "fields" to JsonObject(plain.associate { it.key.name to JsonText(it.value) }),
            "secrets" to JsonObject(hidden.associate { it.key.name to JsonText(secrets.seal(it.value, "${account.id}/${it.key.name}")) }),
            account.trusted?.let { "trusted" to JsonText(it) }).toMap<String, JsonValue>())
        val all = rows()
        write(if (all.any { it["id"].text == account.id }) all.map { if (it["id"].text == account.id) row else it } else all + row)
    }

    /** Cambia solo il nome: i segreti restano come sono, anche se non si aprono. */
    @Synchronized fun rename(id: String, name: String) = write(rows().map { if (it["id"].text == id) it.with("name", JsonText(name)) else it })

    @Synchronized fun remove(id: String) = write(rows().filter { it["id"].text != id })

    private fun write(rows: List<JsonObject>) {
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".new")
        FileOutputStream(temp).use {
            it.write(Json.write(JsonObject("version" to JsonText("1"), "accounts" to JsonArray(rows))).toByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
