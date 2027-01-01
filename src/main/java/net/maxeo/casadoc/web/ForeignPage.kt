package net.maxeo.casadoc.web

/**
 * Una pagina scritta da altri, senza quello che da solo cerca qualcosa in rete. La regola della cornice ferma immagini, stili e script, ma non i
 * collegamenti aperti in anticipo (`<link rel=preconnect>`, `dns-prefetch`): nessuna regola li riguarda. Perciò di `link` non ne resta nessuno,
 * comunque sia scritto, e quelli dei fogli di stile si riscrivono da capo.
 *
 * Il nome di un tag non si può scrivere in un altro modo, e cambiarlo dovunque si trovi non chiede di capire la pagina come la capirebbe il
 * browser. Fa eccezione una pagina dentro un attributo (`srcdoc`), dove si può: per questo una cornice ha il suo già scritto, e vuoto.
 */
internal object ForeignPage {
    private val RISKY = Regex("<(link|meta|iframe)(?=[\\s/>])", RegexOption.IGNORE_CASE)
    private val MEDIA = Regex("[\\w\\s():,.-]{1,200}")

    // di due attributi uguali vale il primo: questi vincono su quelli della pagina. Un meta non cambia come si legge il resto, un nome inventato sì
    private const val NOTHING = "<meta http-equiv=x "
    private const val EMPTY = "<iframe srcdoc=&#32; "

    /** Quanto può essere lungo il tag di un foglio di stile. */
    private const val LONGEST = 4_000

    fun closed(html: String): String {
        val out = StringBuilder(html.length + 200)
        var at = 0
        while (true) {
            val m = RISKY.find(html, at) ?: break
            out.append(html, at, m.range.first)
            at = m.range.last + 1
            val sheet = if (m.groupValues[1].equals("link", true)) sheet(html, at) else null
            out.append(sheet?.second ?: if (m.groupValues[1].equals("iframe", true)) EMPTY else NOTHING)
            if (sheet != null) at = sheet.first
        }
        return out.append(html, at, html.length).toString()
    }

    /** Se il tag che continua da [from] è un foglio di stile: dove finisce, e come si riscrive. */
    private fun sheet(html: String, from: Int): Pair<Int, String>? {
        val (end, all) = attributes(html, from) ?: return null
        if (!all["rel"].orEmpty().trim().equals("stylesheet", true)) return null
        val href = all["href"]?.takeIf { it.isNotBlank() } ?: return null
        val media = all["media"]?.takeIf(MEDIA::matches)?.let { " media=\"$it\"" }.orEmpty()
        return end to "<link rel=\"stylesheet\" href=\"${href.replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")}\"$media>"
    }

    /**
     * Gli attributi di un tag come li legge un browser, e dove finisce; null se è troppo lungo o non finisce. Anche se fuori dalle virgolette ne
     * comincia un altro: così tanti tag mai chiusi non si rileggono ogni volta fino in fondo.
     */
    private fun attributes(html: String, from: Int): Pair<Int, Map<String, String>>? {
        val last = minOf(html.length, from + LONGEST)
        val all = HashMap<String, String>()
        var i = from
        fun blank() = html[i].let { it == ' ' || it in '\t'..'\r' }
        fun blanks() { while (i < last && blank()) i++ }
        while (true) {
            while (i < last && (blank() || html[i] == '/')) i++
            if (i >= last) return null
            if (html[i] == '>') return i + 1 to all
            val name = i++
            while (i < last && !blank() && html[i] !in "/>=") i++
            val key = html.substring(name, i).lowercase()
            if ('<' in key) return null
            blanks()
            var value = ""
            if (i < last && html[i] == '=') {
                i++
                blanks()
                if (i >= last) return null
                val quote = html[i].takeIf { it == '"' || it == '\'' }
                val start = if (quote == null) i else ++i
                while (i < last && if (quote != null) html[i] != quote else !blank() && html[i] != '>') i++
                if (i >= last) return null
                value = html.substring(start, i)
                if (quote == null && '<' in value) return null
                if (quote != null) i++
            }
            all.putIfAbsent(key, value)
        }
    }
}
