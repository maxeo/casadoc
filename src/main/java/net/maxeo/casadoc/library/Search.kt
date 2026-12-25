package net.maxeo.casadoc.library

import java.text.Normalizer

/** Ricerca senza maiuscole né accenti: «perche» trova «Perché». */
object Search {
    /** Ogni carattere nella sua forma semplice, uno per uno: le posizioni restano quelle del testo di partenza. */
    fun fold(s: String): String {
        val out = CharArray(s.length)
        for (i in s.indices) out[i] = fold(s[i])
        return String(out)
    }

    private fun fold(c: Char): Char = when {
        c < '\u0080' -> c.lowercaseChar()
        c == '’' || c == '‘' -> '\''
        c.isSurrogate() -> c
        else -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0].lowercaseChar()
    }

    /** Le parti di [text] che corrispondono a [query] (già trovate da sinistra, senza sovrapporsi). */
    fun find(text: String, query: String): List<IntRange> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val folded = fold(text)
        val out = ArrayList<IntRange>()
        var at = folded.indexOf(q)
        while (at >= 0) {
            out += at until at + q.length
            at = folded.indexOf(q, at + q.length)
        }
        return out
    }

    /** Vero se il testo contiene tutte le parole della domanda. */
    fun matches(text: String, query: String): Boolean {
        val folded = fold(text)
        return fold(query).split(' ').filter { it.isNotEmpty() }.all { it in folded }
    }
}
