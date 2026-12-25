package net.maxeo.casadoc.library

/** Come si scrive un testo in testo.md di una visita: su una riga, coi segni protetti. */
internal object VisitText {
    fun inline(text: String): String {
        val b = StringBuilder(text.length)
        for (c in text.split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }.joinToString(" ")) {
            if (c in "\\*[]`" || b.isEmpty() && c in "#>-+") b.append('\\')
            b.append(c)
        }
        // «1. voce» in testa sarebbe un elenco
        val dot = b.indexOfFirst { it !in '0'..'9' }
        if (dot > 0 && b[dot] == '.') b.insert(dot, '\\')
        return b.toString()
    }
}
