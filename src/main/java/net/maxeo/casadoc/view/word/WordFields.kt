package net.maxeo.casadoc.view.word

/**
 * I campi complessi aperti (`fldChar`), anche a cavallo di più paragrafi. Di quasi tutti si mostra il risultato salvato nel file; PAGE
 * diventa il numero della pagina, HYPERLINK, REF e PAGEREF un collegamento.
 */
internal class WordFields {
    private class Field {
        val code = StringBuilder()
        var separated = false
        var shown = false
        val isPage by lazy { isPage(code.toString()) }
        val link by lazy { link(code.toString()) }
    }

    private var open = ArrayList<Field>()

    /** Il collegamento del campo di cui si sta leggendo il risultato. */
    val link: String? get() = open.lastOrNull { it.separated && it.link != null }?.link

    /** Il numero salvato non si mostra: al suo posto c'è quello della pagina. */
    val inPageNumber: Boolean get() = open.any { it.separated && it.isPage }

    /** Si sta leggendo il codice di un campo, non il suo risultato. */
    val inCode: Boolean get() = open.any { !it.separated }

    fun begin() {
        if (open.size >= MAX_DEPTH) open.clear()
        open += Field()
    }

    fun code(text: String) {
        open.lastOrNull()?.takeIf { !it.separated && it.code.length < MAX_CODE }?.code?.append(text)
    }

    /** Il codice è finito; vero se qui va il numero di pagina. */
    fun separate(): Boolean = open.lastOrNull()?.let {
        it.separated = true
        show(it)
    } == true

    /** Il campo è finito; vero se qui va il numero di pagina. */
    fun end(): Boolean = open.removeLastOrNull()?.let(::show) == true

    fun <T> isolated(read: () -> T): T {
        val old = open
        open = ArrayList()
        try {
            return read()
        } finally {
            open = old
        }
    }

    private fun show(f: Field): Boolean {
        if (f.shown || !f.isPage) return false
        f.shown = true
        return true
    }

    companion object {
        private const val MAX_DEPTH = 16
        private const val MAX_CODE = 10_000
        private val WORDS = Regex("\"([^\"]*)\"|(\\S+)")

        fun isPage(code: String?): Boolean = code != null && code.trim().substringBefore(' ').equals("PAGE", true)

        /** Dove porta un campo: un indirizzo, o `#nome` per un segnalibro. */
        fun link(code: String?): String? {
            val words = WORDS.findAll(code ?: return null).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
            return when (words.firstOrNull()?.uppercase()) {
                "REF", "PAGEREF", "NOTEREF" -> words.getOrNull(1)?.takeIf { "\\h" in words }?.let { "#$it" }
                "HYPERLINK" -> {
                    var address = ""
                    var bookmark = ""
                    var i = 1
                    while (i < words.size) when (words[i++].lowercase()) {
                        "\\l" -> bookmark = "#" + words.getOrElse(i++) { "" }
                        "\\o", "\\t" -> i++
                        "\\m", "\\n" -> {}
                        else -> address = words[i - 1]
                    }
                    (address + bookmark).ifEmpty { null }
                }
                else -> null
            }
        }
    }
}
