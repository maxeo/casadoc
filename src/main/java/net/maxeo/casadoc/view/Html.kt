package net.maxeo.casadoc.view

/** Quello che serve a tutti i lettori per scrivere HTML senza che il contenuto del file diventi codice. */
object Html {
    fun text(s: String): String = escape(s, false)

    fun attribute(s: String): String = escape(s, true)

    private fun escape(s: String, quotes: Boolean): String {
        if (s.none { it == '&' || it == '<' || it == '>' || it == '"' || it == '\'' }) return s
        return buildString(s.length + 16) {
            for (c in s) when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                quotes && c == '"' -> append("&quot;")
                quotes && c == '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    /** L'indirizzo di un collegamento, se è di quelli che si possono aprire fuori dall'app. */
    fun link(address: String): String? = address.trim().takeIf { a -> LINKS.any { a.startsWith(it, ignoreCase = true) } }?.let(::attribute)

    /** Un numero in un attributo o in uno stile: al più tre decimali e mai la virgola. */
    fun number(n: Double): String {
        if (n.isNaN() || n.isInfinite()) return "0"
        val rounded = Math.round(n * 1000)
        return if (rounded % 1000 == 0L) (rounded / 1000).toString() else java.math.BigDecimal.valueOf(rounded, 3).stripTrailingZeros().toPlainString()
    }

    private val LINKS = listOf("http://", "https://", "mailto:", "tel:")
}
