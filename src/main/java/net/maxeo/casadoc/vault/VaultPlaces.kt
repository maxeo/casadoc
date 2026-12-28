package net.maxeo.casadoc.vault

import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text

/** A che punto si era nei file di una cassaforte aperta. Stanno nella scheda di ogni documento: qui si raccolgono, e [flush] le scrive tutte insieme. */
class VaultPlaces(private val store: SealedStore) {
    private val changed = HashMap<String, JsonObject>()

    private fun all(item: String): JsonObject = changed[item] ?: runCatching { store.item(item).extra[PLACES] as? JsonObject }.getOrNull() ?: JsonObject()

    @Synchronized fun get(item: String, path: String, kind: String): String? = (all(item)[path] as? JsonObject)?.get(kind).text

    @Synchronized fun put(item: String, path: String, kind: String, value: String?) {
        val now = all(item)
        val here = now[path] as? JsonObject ?: JsonObject()
        if (here[kind].text == value) return
        val next = if (value == null) here.without(kind) else here.with(kind, JsonText(value))
        changed[item] = if (next.fields.isEmpty()) now.without(path) else now.with(path, next)
    }

    val dirty @Synchronized get() = changed.isNotEmpty()

    /** Un punto che non si riesce a scrivere si perde, e basta. */
    fun flush() {
        // si scrive senza tenere fermo nessuno: chi chiude guarda [dirty] dal thread principale
        for ((item, places) in synchronized(this) { changed.toMap() }) {
            runCatching { store.folder.working { store.item(item).let { store.edit(item, it.revision, extra = it.extra.with(PLACES, places)) } } }
            // cambiato mentre si scriveva: lo prende il prossimo giro
            synchronized(this) { if (changed[item] === places) changed -= item }
        }
    }

    private companion object {
        const val PLACES = "places"
    }
}
