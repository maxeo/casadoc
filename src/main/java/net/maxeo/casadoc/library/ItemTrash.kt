package net.maxeo.casadoc.library

import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.format.text
import java.io.File
import java.util.UUID

// Le registrazioni e gli allegati eliminati da un casadoc. Nel cestino sono `trash/<id nuovo>/` con `file/<nome>`, come un file qualsiasi, e
// in `info.json` da dove vengono. Il file sta sempre in un posto solo e si sposta soltanto quando la voce del cestino, vuota, c'è già:
// fermandosi in mezzo, una voce senza file dice dove cercarlo, e [finishItem] al prossimo avvio mette a posto.

/** Da dove viene una voce: il casadoc [document] col suo titolo, l'elenco, il posto [at] che aveva e la sua voce intera del manifesto. */
internal class ItemOrigin(val document: String, val title: String, val list: Library.Collection, val at: Int, val entry: JsonObject) {
    val path get() = entry["file"].text.orEmpty()
    val name get() = Library.nameOf(ManifestItem("", path, entry["titolo"].text.orEmpty(), entry))

    fun json() = JsonObject("document" to JsonText(document), "title" to JsonText(title), "list" to JsonText(list.field), "at" to JsonNumber(at.toLong()), "entry" to entry)

    companion object {
        private val ID = Regex("[A-Za-z0-9-]{1,64}")

        /** Null se non è scritto bene: può venire da una copia di sicurezza, e i percorsi non devono uscire dal casadoc. */
        fun of(o: JsonObject): ItemOrigin? {
            val document = o["document"].text?.takeIf(ID::matches) ?: return null
            val list = Library.Collection.entries.firstOrNull { it.field == o["list"].text } ?: return null
            val entry = o["entry"] as? JsonObject ?: return null
            val file = entry["file"].text ?: return null
            val fine = if (list == Library.Collection.AUDIO) file.startsWith("audio/") && CasadocFormat.validAudioName(file.removePrefix("audio/"))
            else file.startsWith("attachments/") && CasadocFormat.validAttachmentName(file.removePrefix("attachments/"))
            if (!fine) return null
            return ItemOrigin(document, o["title"].text.orEmpty(), list, (o["at"] as? JsonNumber)?.double?.toInt()?.coerceAtLeast(0) ?: 0, entry)
        }
    }
}

private fun JsonObject.isItem(id: String) = this["id"].text == id

/** Toglie una registrazione o un allegato da un casadoc e lo mette nel cestino. [step] è per le prove, chiamato prima di ogni passo. */
fun Library.trashItem(id: String, list: Library.Collection, item: String, step: () -> Unit = {}) = atomically {
    val m = editable(id)
    val all = items(m.raw, list.field)
    val at = all.indexOfFirst { it is JsonObject && it.isItem(item) }
    if (at < 0) return@atomically
    val origin = ItemOrigin(id, m.title, list, at, all[at] as JsonObject)
    if (!fileIn(id, origin.path).isFile) return@atomically deleteItem(id, list, item)
    val temp = temporary()
    val home = File(trash, UUID.randomUUID().toString())
    val now = String(moment()).toLong()
    write(File(temp.also { it.mkdirs() }, Library.INFO), Library.Info(now, emptyList(), edited = true, touched = true, folderOf(id), now, origin.json()).bytes())
    write(File(temp, Library.DELETED), "$now".toByteArray())
    trash.mkdirs()
    step()
    move(temp, home)
    val left = all.filterIndexed { i, _ -> i != at }
    orUndo(id, home) {
        step()
        save(id, if (left.isEmpty()) m.raw.without(list.field) else m.raw.with(list.field, JsonArray(left)))
        step()
        bin(home, origin)
    }
}

// se un passo non riesce il manifesto torna com'era, e il file dove lui dice
private fun Library.orUndo(id: String, home: File, block: () -> Unit) {
    val manifest = fileIn(id, CasadocFormat.MANIFEST)
    val before = manifest.readBytes()
    try {
        block()
    } catch (e: Exception) {
        runCatching { write(manifest, before) }
        runCatching { finishItem(home) }
        throw e
    }
}

private fun Library.bin(home: File, from: ItemOrigin) {
    val target = File(home, "${Library.FILE}/${from.name}")
    target.parentFile?.mkdirs()
    relocate(fileIn(from.document, from.path), target)
}

/** Mette a posto una voce del cestino rimasta senza file: se il casadoc lo cita è ancora suo, e la voce non serve; se no lo si porta qui. */
internal fun Library.finishItem(home: File) {
    if (plain(home) != null) return
    val from = readInfo(File(home, Library.INFO))?.item?.let(ItemOrigin::of) ?: return
    val m = runCatching { manifest(from.document) }.getOrNull() ?: return
    if (items(m.raw, from.list.field).any { it is JsonObject && it["file"].text == from.path }) remove(home)
    else if (fileIn(from.document, from.path).isFile) bin(home, from)
}

internal fun Library.trashedItem(home: File, from: ItemOrigin, folder: String?, tree: FolderTree): TrashedEntry {
    val title = runCatching { manifest(from.document).title }.getOrDefault(from.title)
    val at = if (exists(from.document)) folderOf(from.document) else tree[folder]?.id
    return TrashedEntry(home.name, plain(home)?.name ?: from.name, weight(home), deleted(home), "${tree.path(at)}/${title.replace('/', '-')}", file = true, document = title)
}

/** Rimette [home] nel suo casadoc e ne dà il titolo. Null se non viene da un casadoc, o se lì non può tornare: allora è un file come gli altri. */
internal fun Library.restoreItem(home: File, step: () -> Unit): String? {
    val info = readInfo(File(home, Library.INFO)) ?: return null
    val from = info.item?.let(ItemOrigin::of) ?: return null
    val file = plain(home) ?: throw CasadocException(Library.GONE)
    // il casadoc può essere sparito, di sola lettura o già pieno: si guarda prima di toccare qualcosa
    val back = runCatching {
        val m = editable(from.document)
        val own = fitting(m.raw, from)
        val all = items(m.raw, from.list.field)
        val raw = m.raw.with(from.list.field, JsonArray(all.toMutableList().apply { add(from.at.coerceAtMost(size), own.entry) }))
        checked(raw)
        Triple(m.title, own, raw)
    }.getOrNull()
    if (back == null) {
        write(File(home, Library.INFO), info.copy(item = null).bytes())
        return null
    }
    val (title, own, raw) = back
    // prima dove andrà, poi il file: se ci si ferma in mezzo si sa dove cercarlo
    if (own !== from) write(File(home, Library.INFO), info.copy(item = own.json()).bytes())
    orUndo(own.document, home) {
        val target = fileIn(own.document, own.path)
        target.parentFile?.mkdirs()
        step()
        relocate(file, target)
        step()
        save(own.document, raw)
    }
    step()
    remove(home)
    return title
}

// la stessa voce, con un id e un percorso nuovi se nel casadoc intanto li ha presi un'altra
private fun Library.fitting(m: JsonObject, from: ItemOrigin): ItemOrigin {
    val all = items(m, from.list.field).filterIsInstance<JsonObject>()
    var entry = from.entry
    if (all.any { it.isItem(entry["id"].text.orEmpty()) }) entry = entry.with("id", JsonText(UUID.randomUUID().toString()))
    if (fileIn(from.document, from.path).exists() || all.any { it["file"].text.equals(from.path, ignoreCase = true) }) {
        val extension = from.path.substringAfter('/').substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        entry = entry.with("file", JsonText("${from.path.substringBefore('/')}/${UUID.randomUUID()}$extension"))
    }
    return if (entry === from.entry) from else ItemOrigin(from.document, from.title, from.list, from.at, entry)
}
