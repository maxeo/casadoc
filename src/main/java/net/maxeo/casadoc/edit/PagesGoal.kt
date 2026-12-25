package net.maxeo.casadoc.edit

import java.net.URLDecoder
import java.net.URLEncoder

/** Che cosa diventano le pagine scansionate o fotografate. */
sealed interface PagesGoal {
    /** Un file nuovo. */
    data class New(val place: NewPlace) : PagesGoal

    /** Un allegato del casadoc [document]. */
    data class Attach(val document: String) : PagesGoal

    /** Una copia di un PDF con le pagine in fondo: [item] è un allegato del casadoc [document] o, se è null, il percorso di un file di Documenti. */
    data class Append(val document: String?, val item: String) : PagesGoal

    /** Da tenere mentre l'app è chiusa. */
    fun encoded(): String = when (this) {
        is New -> listOf("new") + place.encoded()
        is Attach -> listOf("attach", document)
        is Append -> listOf("append", document.orEmpty(), item)
    }.joinToString(" ") { URLEncoder.encode(it, "UTF-8") }

    companion object {
        fun decode(text: String): PagesGoal {
            val x = text.split(' ').map { URLDecoder.decode(it, "UTF-8") }
            return when (x[0]) {
                "attach" -> Attach(x[1])
                "append" -> Append(x[1].ifEmpty { null }, x[2])
                else -> New(NewPlace.decode(x.drop(1)))
            }
        }
    }
}
