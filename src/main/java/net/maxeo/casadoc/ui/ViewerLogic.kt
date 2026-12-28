package net.maxeo.casadoc.ui

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.KeepsPlace
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.l10n.tr
import java.io.File
import kotlin.math.ceil

// Quello che il visore a pagine decide senza Android, così si prova sul PC.

/** Dove si era arrivati nei file guardati da quando l'app è accesa: la nota la scrive e la rilegge page.js. */
object ReadingPlaces {
    private const val MAX = 200
    // la cassaforte dimentica da un altro thread
    private val places = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>) = size > MAX
    })

    operator fun get(file: File): String = places[key(file)].orEmpty()

    operator fun set(file: File, place: String) {
        places[key(file)] = place
    }

    operator fun get(content: Content): String = (if (content.leavesTraces) content.file?.let(::get) else (content as? KeepsPlace)?.place(KeepsPlace.PAGE)).orEmpty()

    operator fun set(content: Content, place: String) {
        if (content.leavesTraces) content.file?.let { set(it, place) } else (content as? KeepsPlace)?.keep(KeepsPlace.PAGE, place)
    }

    fun forget(file: File) {
        synchronized(places) { places.keys.removeAll { it.startsWith("${file.path}|") } }
    }

    // un file cambiato non è più quello di prima
    private fun key(file: File) = "${file.path}|${file.lastModified()}"
}

/** L'avviso della WebView per uno script di una pagina scritta da altri, che la cornice ferma apposta: non è un errore del visore. */
fun blockedOnPurpose(message: String) = message.startsWith("Blocked script execution in ")

/** Le voci dell'indice; vuoto se non serve. Le slide si riconoscono anche dal numero, il resto solo da un titolo. */
fun indexEntries(layout: String, parts: List<String>): List<String> {
    val titled = parts.count { it.isNotBlank() }
    if (parts.size < 2 || layout == "sheet" || layout == "canvas" || layout != "slides" && titled < 2) return emptyList()
    val name = if (layout == "slides") R.string.audio_slide_number else R.string.audio_part_number
    return parts.mapIndexed { i, title -> title.trim().ifEmpty { tr(name, i + 1) } }
}

/** La carta di un PDF, larghezza e altezza in millesimi di pollice, per pagine misurate in pixel (96 per pollice); null se la misura non si sa. */
fun paperSize(width: Double, height: Double): Pair<Int, Int>? {
    // sotto i 2 cm o sopra i 5 metri non è una pagina
    if (width !in 75.0..19_000.0 || height !in 75.0..19_000.0) return null
    // un filo in più: se l'arrotondamento la facesse più stretta, ogni pagina ne lascerebbe una bianca dietro
    return ceil(width * 1000 / 96).toInt() + 2 to ceil(height * 1000 / 96).toInt() + 2
}

/** Le grandezze del testo, in percentuale di quella del telefono. */
val TEXT_SIZES = listOf(80 to R.string.viewer_text_small, 100 to R.string.viewer_text_normal, 125 to R.string.viewer_text_large, 150 to R.string.viewer_text_larger, 200 to R.string.viewer_text_largest)
