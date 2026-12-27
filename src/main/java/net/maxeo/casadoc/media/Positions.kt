package net.maxeo.casadoc.media

import net.maxeo.casadoc.cloud.Remotes
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.KeepsPlace
import net.maxeo.casadoc.content.leavesTraces
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * A che punto si era rimasti in ogni file. Un file si riconosce da nome e misura, così si ritrova anche spostato o tirato fuori
 * di nuovo da un archivio; qui se ne scrive solo l'impronta. Si tengono gli ultimi [MAX].
 */
class Positions(private val store: File) {
    private var known: LinkedHashMap<String, Double>? = null

    private fun load() = known ?: LinkedHashMap<String, Double>().also { map ->
        try {
            if (store.isFile) store.forEachLine { row -> parse(row)?.let { (key, at) -> map[key] = at } }
        } catch (e: IOException) {
            // si ricomincia dall'inizio: niente di grave
        }
        known = map
    }

    private fun parse(row: String): Pair<String, Double>? {
        val (key, at) = row.split(' ', limit = 2).takeIf { it.size == 2 } ?: return null
        return at.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.let { key to it }
    }

    /** Le righe del file, per la copia di sicurezza. */
    @Synchronized
    fun lines(): List<String> = load().map { "${it.key} ${it.value}" }

    /** Aggiunge quelle di una copia; dove qui ce n'è già una vale la nostra. */
    @Synchronized
    fun add(lines: List<String>) {
        val map = load()
        // vanno prima: sono le più vecchie, e le prime a uscire
        val own = LinkedHashMap(map)
        map.clear()
        for (row in lines) parse(row)?.takeIf { (key, _) -> KEY.matches(key) && key !in own }?.let { (key, at) -> map[key] = at }
        map.putAll(own)
        save(map)
    }

    /** Il secondo da cui riprendere, 0 se dall'inizio. */
    @Synchronized
    fun get(file: File): Double = load()[keyOf(file)] ?: 0.0

    fun get(content: Content): Double = if (content.leavesTraces) get(content.file!!) else (content as? KeepsPlace)?.place(KeepsPlace.SECONDS)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: 0.0

    /** Ricorda [seconds]; appena cominciato o ormai finito vale dall'inizio. */
    @Synchronized
    fun put(file: File, seconds: Double, duration: Double) {
        val map = load()
        val key = keyOf(file)
        val before = map.remove(key)
        if (worth(seconds, duration)) map[key] = seconds else if (before == null) return
        save(map)
    }

    /** Quel file entra in cassaforte: il punto non resta fuori. */
    @Synchronized
    fun forget(file: File) {
        val map = load()
        if (map.remove(keyOf(file)) != null) save(map)
    }

    fun put(content: Content, seconds: Double, duration: Double) {
        if (content.leavesTraces) put(content.file!!, seconds, duration)
        else (content as? KeepsPlace)?.keep(KeepsPlace.SECONDS, if (worth(seconds, duration)) "$seconds" else null)
    }

    private fun worth(seconds: Double, duration: Double) = seconds >= 3 && (duration <= 0 || duration - seconds > maxOf(1.5, minOf(30.0, duration * 0.02)))

    private fun save(map: LinkedHashMap<String, Double>) {
        while (map.size > MAX) map.remove(map.keys.first())
        try {
            store.parentFile?.mkdirs()
            val temp = File(store.path + ".part")
            temp.writeText(map.entries.joinToString("\n") { "${it.key} ${it.value}" })
            if (!temp.renameTo(store)) temp.copyTo(store, overwrite = true).also { temp.delete() }
        } catch (e: IOException) {
            // senza spazio non si ricorda
        }
    }

    private fun keyOf(file: File) = MessageDigest.getInstance("SHA-256").digest("${file.name}|${Remotes.streamOf(file)?.entry?.size ?: file.length()}".toByteArray())
        .take(12).joinToString("") { "%02x".format(it) }

    companion object {
        const val MAX = 500
        private val KEY = Regex("[0-9a-f]{24}")
    }
}
