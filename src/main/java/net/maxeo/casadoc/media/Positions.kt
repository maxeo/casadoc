package net.maxeo.casadoc.media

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
            if (store.isFile) store.forEachLine { row ->
                val (key, at) = row.split(' ', limit = 2).takeIf { it.size == 2 } ?: return@forEachLine
                at.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.let { map[key] = it }
            }
        } catch (e: IOException) {
            // si ricomincia dall'inizio: niente di grave
        }
        known = map
    }

    /** Il secondo da cui riprendere, 0 se dall'inizio. */
    @Synchronized
    fun get(file: File): Double = load()[keyOf(file)] ?: 0.0

    /** Ricorda [seconds]; appena cominciato o ormai finito vale dall'inizio. */
    @Synchronized
    fun put(file: File, seconds: Double, duration: Double) {
        val map = load()
        val key = keyOf(file)
        val before = map.remove(key)
        val worth = seconds >= 3 && (duration <= 0 || duration - seconds > maxOf(1.5, minOf(30.0, duration * 0.02)))
        if (worth) map[key] = seconds else if (before == null) return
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

    private fun keyOf(file: File) = MessageDigest.getInstance("SHA-256").digest("${file.name}|${file.length()}".toByteArray())
        .take(12).joinToString("") { "%02x".format(it) }

    companion object {
        const val MAX = 500
    }
}
