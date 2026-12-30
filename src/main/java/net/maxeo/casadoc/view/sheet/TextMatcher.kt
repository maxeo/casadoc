package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.view.Html

/** Trova [term] dentro un testo, senza badare alle maiuscole né al tipo di spazio (in francese quello delle migliaia non è il solito), e lo evidenzia. */
class TextMatcher(term: String) {
    private val term = plain(term)

    /** Dove comincia ogni volta che c'è, senza sovrapporsi. */
    fun offsets(shown: String): List<Int> {
        val text = plain(shown)
        var at = if (term.isEmpty()) -1 else text.indexOf(term, ignoreCase = true)
        if (at < 0) return emptyList()
        val out = ArrayList<Int>(2)
        while (at >= 0) {
            out += at
            at = text.indexOf(term, at + term.length, ignoreCase = true)
        }
        return out
    }

    private val ascii = this.term.takeIf { t -> t.isNotEmpty() && t.all { it.code < 128 } }?.lowercase()?.toByteArray()

    /**
     * Quante volte c'è nei primi [length] byte di [text], senza farne una stringa; -1 se non si può dire perché lì o nel testo cercato
     * ci sono lettere non ASCII.
     */
    fun countAscii(text: ByteArray, length: Int): Int {
        val wanted = ascii ?: return -1
        for (i in 0 until length) if (text[i] < 0) return -1
        var count = 0
        var at = 0
        while (at + wanted.size <= length) {
            var i = 0
            while (i < wanted.size && lower(text[at + i]) == wanted[i]) i++
            if (i == wanted.size) {
                count++
                at += wanted.size
            } else at++
        }
        return count
    }

    private fun lower(b: Byte): Byte = if (b >= 'A'.code && b <= 'Z'.code) (b + 32).toByte() else b

    /** L'HTML di [text] con le volte trovate evidenziate; [active] è quella corrente, -1 se non è qui. */
    fun markup(text: String, active: Int): String = buildString {
        var from = 0
        offsets(text).forEachIndexed { i, at ->
            append(Html.text(text.substring(from, at)))
            append(if (i == active) "<mark class=\"sky-xlsx-hit sky-xlsx-hit-active\">" else "<mark class=\"sky-xlsx-hit\">")
            from = at + term.length
            append(Html.text(text.substring(at, from))).append("</mark>")
        }
        append(Html.text(text.substring(from)))
    }

    private fun plain(s: String) = s.replace('\u00A0', ' ').replace('\u202F', ' ')
}
