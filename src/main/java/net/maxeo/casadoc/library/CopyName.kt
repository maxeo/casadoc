package net.maxeo.casadoc.library

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** Il nome della copia di un PDF, una foto, un video o un audio: «Modulo (firmato)». La parola fra parentesi della copia di prima si toglie, in italiano o nella lingua di adesso. */
object CopyName {
    private val ITALIAN = listOf("firmato", "modificato", "modificata", "compilato", "dati nascosti", "tagliato")
    private val signed get() = listOf("firmato", tr(R.string.library_suffix_signed))

    /** La parola per una copia di [title]: se era già firmata resta firmata, se no [done]. */
    fun word(title: String, done: String) = if (signed.any { " ($it" in title }) tr(R.string.library_suffix_signed) else done

    /** Il primo nome libero: [name], o con la parola [word] se c'è, e un numero se serve. */
    fun free(name: String, word: String, taken: (String) -> Boolean): String = generateSequence(1) { it + 1 }
        .map { if (word.isEmpty()) { if (it == 1) name else "$name ($it)" } else if (it == 1) "$name ($word)" else "$name ($word $it)" }.first { !taken(it) }

    /** [title] senza la parola di una copia. */
    fun base(title: String): String {
        val words = ITALIAN + tr(R.string.library_suffix_signed) + tr(R.string.library_suffix_edited) + tr(R.string.library_suffix_filled) + tr(R.string.retouch_suffix) + tr(R.string.hide_suffix) + tr(R.string.sound_suffix)
        return title.replace(Regex(" \\((${words.distinct().joinToString("|") { Regex.escape(it) }})( \\d+)?\\)$"), "")
    }
}
