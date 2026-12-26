package net.maxeo.casadoc.edit

import net.maxeo.casadoc.format.CasadocFormat

/** Un testo o un indirizzo condiviso da un'altra app, come nota: il titolo e il testo in Markdown. */
class SharedNote private constructor(val title: String?, val text: String) {
    companion object {
        // senza i caratteri che chiuderebbero il collegamento, o che in Markdown hanno un senso
        private val ADDRESS = Regex("https?://[^\\s()\\[\\]<>*\\\\]+", RegexOption.IGNORE_CASE)
        private val TRAILING = charArrayOf('.', ',', ';', ':', '!', '?', '"', '\'', '»', '”')
        private const val MAX_TITLE = 60

        /** Null se non c'è niente da tenere; [title] è null se non se ne trova uno. */
        fun of(subject: String?, shared: String?): SharedNote? {
            val text = shared.orEmpty().replace("\r\n", "\n").trim()
            val named = subject?.let(::line).orEmpty()
            if (text.isEmpty() && named.isEmpty()) return null
            val first = text.lineSequence().map(::line).firstOrNull { it.isNotEmpty() }.orEmpty()
            val title = named.ifEmpty { if (ADDRESS.matches(first)) first.substringAfter("://").substringBefore('/').substringBefore('?').removePrefix("www.") else short(first) }
            return SharedNote(title.take(CasadocFormat.MAX_TITLE).ifEmpty { null }, linked(text))
        }

        private fun line(s: String) = s.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()

        // fino all'ultima parola intera
        private fun short(s: String) = if (s.length <= MAX_TITLE) s else s.take(MAX_TITLE).let { it.substringBeforeLast(' ', it) }.trimEnd() + "…"

        // un indirizzo da solo in Markdown non si tocca: si scrive come collegamento, se non lo è già
        private fun linked(text: String) = ADDRESS.replace(text) { m ->
            val address = m.value.trimEnd(*TRAILING)
            val before = text.getOrNull(m.range.first - 1)
            if (before == '(' || before == '[' || before == '<') m.value else "[$address]($address)" + m.value.drop(address.length)
        }
    }
}
