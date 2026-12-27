package net.maxeo.casadoc.vault

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import java.io.InputStream

/** Un file da mettere al sicuro, che nel documento sta in [path]; [near] lo tiene nella scheda, così si legge senza aprire niente altro. */
class SealedSource(val path: String, val size: Long, val modified: Long, val near: Boolean = false, val derived: Boolean = false, val open: () -> InputStream) {
    constructor(path: String, bytes: ByteArray, modified: Long, near: Boolean = false, derived: Boolean = false) : this(path, bytes.size.toLong(), modified, near, derived, { bytes.inputStream() })
}

/** Un file di un documento: sta in [place] con la sua [key], o se è piccolo in [data], dentro la scheda. */
class SealedEntry internal constructor(
    val path: String, val size: Long, val modified: Long, val sha256: String,
    /** Fatto dall'app e rifacibile, come una miniatura: portando fuori il documento non esce. */
    val derived: Boolean,
    internal val place: String?, internal val key: ByteArray?, internal val data: ByteArray?,
    /** A che cosa è legato il file cifrato: resta quello con cui è nato anche se la scheda cambia cassaforte. */
    internal val bound: String,
) {
    internal fun json() = JsonObject("path" to JsonText(path), "size" to JsonNumber(size), "modified" to JsonNumber(modified), "sha256" to JsonText(sha256), "derived" to if (derived) JsonBool(true) else null,
        "place" to place?.let(::JsonText), "key" to key?.let { JsonText(it.base64()) }, "data" to data?.let { JsonText(it.base64()) }, "bound" to JsonText(bound))

    internal fun forget() {
        key?.fill(0)
        data?.fill(0)
    }

    internal companion object {
        /** Un percorso che resta nella cartella del documento: la scheda è autentica, ma può venire da una copia fatta altrove. */
        fun validPath(path: String) = path.isNotEmpty() && path.length <= 1000 && path.split('/').all { it.isNotEmpty() && it != "." && it != ".." && '\\' !in it && '\u0000' !in it }

        fun of(o: JsonObject): SealedEntry {
            val place = o["place"].text
            val data = o["data"].text?.unbase64()
            val key = o["key"].text?.unbase64()
            require((place == null) == (key == null) && (place == null) != (data == null))
            require(place == null || VaultKeys.validId(place) && key!!.size == Seals.KEY)
            val size = o.number("size")
            require(size >= 0 && (data == null || data.size.toLong() == size))
            return SealedEntry(o["path"].text!!.also { require(validPath(it)) }, size, o.number("modified"), o["sha256"].text!!, (o["derived"] as? JsonBool)?.value == true, place, key, data, o["bound"].text!!)
        }
    }
}

/** La scheda di un documento. [extra] è di chi usa l'archivio (posizioni, segnalibri); [trashed] è quando è finito nel cestino. */
class SealedItem internal constructor(val id: String, val revision: Long, val entries: List<SealedEntry>, val trashed: Long?, val extra: JsonObject) {
    operator fun get(path: String): SealedEntry? = entries.firstOrNull { it.path == path }

    val size get() = entries.filter { !it.derived }.sumOf { it.size }

    internal fun with(revision: Long, entries: List<SealedEntry> = this.entries, trashed: Long? = this.trashed, extra: JsonObject = this.extra) = SealedItem(id, revision, entries, trashed, extra)

    internal fun bytes(): ByteArray = Json.compact(JsonObject("revision" to JsonNumber(revision), "trashed" to trashed?.let { JsonNumber(it) }, "entries" to JsonArray(entries.map { it.json() }), "extra" to extra)).toByteArray()

    internal companion object {
        fun parse(id: String, bytes: ByteArray): SealedItem {
            val o = Json.parse(String(bytes)) as JsonObject
            val entries = (o["entries"] as JsonArray).items.map { SealedEntry.of(it as JsonObject) }
            require(entries.distinctBy { it.path }.size == entries.size)
            return SealedItem(id, o.number("revision"), entries, (o["trashed"] as? JsonNumber)?.raw?.toLong(), o["extra"] as? JsonObject ?: JsonObject())
        }
    }
}
