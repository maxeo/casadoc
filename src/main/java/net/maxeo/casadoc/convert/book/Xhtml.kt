package net.maxeo.casadoc.convert.book

import java.net.URI

/**
 * Riscrive un capitolo nell'XHTML severo che vuole un epub: i libri veri mettono capoversi dentro i corsivi, voci fuori dagli elenchi, celle
 * fuori dalle righe, id ripetuti. I lettori passano sopra, i controlli dei negozi no. Il testo resta sempre tutto.
 *
 * [link] dà l'indirizzo di un punto del libro (`c3-nota`) e [image] quello di un'immagine; null se non ci sono.
 */
internal class Xhtml(private val link: (String) -> String?, private val image: (String) -> String?) {
    private val ids = HashSet<String>()
    var hasMath = false
        private set

    fun write(html: String): String {
        val root = Node.parse(html)
        root.children = flow(root.children, Inside())
        return StringBuilder().also { out -> root.children.forEach { write(it, out) } }.toString()
    }

    private class Inside(val link: Boolean = false, val list: String? = null)

    /** Sistema i figli di un elemento, dal basso: chi sta sopra guarda che cosa sono diventati. */
    private fun flow(nodes: List<Node>, inside: Inside): ArrayList<Node> {
        val out = ArrayList<Node>()
        for (n in nodes) out += fix(n, inside)
        return out
    }

    private fun fix(n: Node, inside: Inside): List<Node> {
        if (n.text != null) return listOf(n)
        if (n.name == "math") return listOf(if (Formulas.isValid(n)) n.also { hasMath = true } else Node("span").also { it.children += Node("", text = n.words()) })
        if (n.name == "img") {
            val address = n.attributes["src"]?.let(image)
            val alt = n.attributes["alt"].orEmpty()
            if (address != null) return listOf(Node("img", listOfNotNull(n.attributes["id"]?.let { "id" to it }, "src" to address, "alt" to alt).toMap()))
            return if (alt.isBlank()) emptyList() else listOf(Node("span", mapOf("class" to "missing")).also { it.children += Node("", text = alt) })
        }
        if (n.name == "a") {
            val address = n.attributes["href"]?.let { if (it.startsWith("#")) link(it.drop(1)) else external(it) }
            // un collegamento dentro un altro, o che non porta da nessuna parte, è solo testo
            if (address == null || inside.link) {
                n.name = "span"
                n.attributes = n.attributes - "href"
            } else n.attributes = n.attributes + ("href" to address)
        }
        n.attributes = n.attributes - "data-part"
        n.children = flow(n.children, Inside(inside.link || n.name == "a", when (n.name) {
            "ul", "ol", "dl", "table", "figure", "ruby" -> n.name
            "thead", "tbody", "tfoot", "tr" -> inside.list
            "div", "span" -> if (inside.list == "ruby") "ruby" else null
            else -> if (inside.list == "ruby") "ruby" else null
        }))
        when (n.name) {
            "ul", "ol" -> items(n)
            "dl" -> terms(n)
            "table" -> return table(n)
            "li" -> if (inside.list != "ul" && inside.list != "ol") rename(n, "div") else if (inside.list == "ul") n.attributes = n.attributes - "value"
            "dt", "dd" -> if (inside.list != "dl") rename(n, "div")
            "caption", "thead", "tbody", "tfoot", "tr", "td", "th" -> if (inside.list != "table") rename(n, "div")
            "figcaption" -> if (inside.list != "figure") rename(n, "div")
            "rt", "rp" -> if (inside.list != "ruby") rename(n, "span")
            "ruby" -> if (n.children.none { it.name == "rt" } || n.children.first().name == "rt" || n.children.any { it.any(::isBlock) }) {
                n.children.forEach { if (it.name == "rt" || it.name == "rp") rename(it, "span") }
                rename(n, "span")
            }
            "figure" -> {
                // una sola didascalia, in cima o in fondo
                val captions = n.children.filter { it.name == "figcaption" }
                val solid = n.children.filter { !it.isBlank }
                captions.forEach { if (it !== captions.first() || it !== solid.first() && it !== solid.last()) rename(it, "div") }
            }
        }
        if (n.name in HEADINGS) n.children.forEach(::inline)
        else if (n.name in WORDS && n.children.any { it.any(::isBlock) }) {
            // il corsivo attorno a dei capoversi diventa un blocco in corsivo
            val look = LOOKS[n.name]
            if (look != null) n.attributes = n.attributes + ("class" to (n.classes + look).joinToString(" "))
            if (n.name != "a") rename(n, "div")
        }
        return listOf(n)
    }

    private fun rename(n: Node, name: String) {
        n.name = name
        n.attributes = n.attributes.filterKeys { it in ANYWHERE }
    }

    private fun isBlock(n: Node) = n.text == null && n.name in BLOCKS

    // in un titolo ci stanno solo parole: quello che era un blocco va a capo
    private fun inline(n: Node) {
        n.children.forEach(::inline)
        if (!isBlock(n)) return
        if (n.name == "hr") n.name = "br" else rename(n, "span")
        if (n.name == "span") n.attributes = n.attributes + ("class" to (n.classes + "line").joinToString(" "))
    }

    private fun items(n: Node) {
        val out = ArrayList<Node>()
        for (c in n.children) when {
            c.name == "li" -> out += c
            c.isBlank -> {}
            // un elenco dentro l'altro senza la sua voce va in quella prima
            else -> (out.lastOrNull() ?: Node("li").also { out += it }).children += c
        }
        n.children = out
    }

    private fun terms(n: Node) {
        val kept = n.children.filter { !it.isBlank }
        val order = kept.joinToString("") { if (it.name == "dt") "t" else if (it.name == "dd") "d" else "x" }
        if (Regex("(t+d+)+").matches(order)) n.children = ArrayList(kept)
        else {
            kept.forEach { if (it.name == "dt" || it.name == "dd") rename(it, "div") }
            rename(n, "div")
        }
    }

    private fun table(n: Node): List<Node> {
        val before = ArrayList<Node>()
        val sections = ArrayList<Node>()
        var caption: Node? = null
        fun rows(nodes: List<Node>, to: Node) {
            for (c in nodes) when {
                c.isBlank -> {}
                c.name == "tr" -> {
                    c.children.filter { it.name != "td" && it.name != "th" && !it.isBlank }.forEach { before += loose(it) }
                    c.children = ArrayList(c.children.filter { it.name == "td" || it.name == "th" })
                    if (c.children.isNotEmpty()) to.children += c
                }
                c.name == "td" || c.name == "th" -> (to.children.lastOrNull()?.takeIf { "loose" in it.classes } ?: Node("tr", mapOf("class" to "loose")).also { to.children += it }).children += c
                else -> before += loose(c)
            }
        }
        for (c in n.children) when (c.name) {
            "caption" -> if (caption == null) caption = c else before += loose(c)
            "thead", "tbody", "tfoot" -> {
                val rows = c.children
                c.children = ArrayList()
                rows(rows, c)
                sections += c
            }
            else -> {
                val body = sections.lastOrNull()?.takeIf { it.name == "tbody" } ?: Node("tbody").also { sections += it }
                rows(listOf(c), body)
            }
        }
        sections.removeAll { it.children.isEmpty() }
        for (name in listOf("thead", "tfoot")) sections.filter { it.name == name }.drop(1).forEach { it.name = "tbody" }
        if (sections.isEmpty()) return before + listOfNotNull(caption?.let(::loose))
        if (caption?.any { it.name == "table" } == true) before += loose(caption).also { caption = null }
        n.children = ArrayList(listOfNotNull(caption) + sections.filter { it.name == "thead" } + sections.filter { it.name == "tbody" } + sections.filter { it.name == "tfoot" })
        return before + n
    }

    private fun loose(n: Node): Node = if (n.text != null) Node("p").also { it.children += n } else n.also { if (it.name in TABLE) rename(it, "div") }

    private fun external(address: String): String? {
        val s = address.trim().replace("&amp;", "&").replace(" ", "%20")
        return try {
            URI(s).takeIf { it.isAbsolute && (it.scheme.lowercase() !in setOf("http", "https") || !it.host.isNullOrEmpty()) }?.toASCIIString()
        } catch (_: java.net.URISyntaxException) {
            null
        }
    }

    private fun write(n: Node, out: StringBuilder) {
        if (n.text != null) {
            out.append(escape(n.text))
            return
        }
        out.append('<').append(n.name)
        if (n.name == "math") out.append(" xmlns=\"http://www.w3.org/1998/Math/MathML\"")
        for ((k, v) in n.attributes) when (k) {
            "id" -> idOf(v).let { if (ids.add(it)) attribute("id", it, out) }
            "class" -> (v.split(' ').filter { it.isNotEmpty() && it != "loose" }).let { if (it.isNotEmpty()) attribute("class", it.joinToString(" "), out) }
            "lang" -> {
                attribute("lang", v, out)
                attribute("xml:lang", v, out)
            }
            "href", "src", "alt", "dir", "colspan", "rowspan", "start", "type", "value" -> attribute(k, v, out)
        }
        if (n.name in VOID) {
            out.append("/>")
            return
        }
        out.append('>')
        n.children.forEach { write(it, out) }
        out.append("</").append(n.name).append('>')
    }

    private fun attribute(name: String, value: String, out: StringBuilder) {
        out.append(' ').append(name).append("=\"").append(escape(value)).append('"')
    }

    companion object {
        private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        private val BLOCKS = HEADINGS + setOf("p", "div", "ul", "ol", "li", "dl", "dt", "dd", "table", "blockquote", "pre", "hr", "figure", "figcaption", "aside")
        private val LOOKS = mapOf("i" to "italic", "em" to "italic", "cite" to "italic", "b" to "bold", "strong" to "bold", "u" to "underline", "s" to "strike", "small" to "small", "code" to "mono", "kbd" to "mono", "samp" to "mono", "pre" to "mono")

        /** Gli elementi che dentro hanno solo parole. */
        private val WORDS = LOOKS.keys + setOf("p", "a", "span", "sup", "sub", "q", "var", "abbr", "dfn", "mark")
        private val TABLE = setOf("caption", "thead", "tbody", "tfoot", "tr", "td", "th")
        private val VOID = setOf("br", "hr", "img")
        private val ANYWHERE = setOf("id", "class", "lang", "dir")

        /** L'id come lo ammette l'XML. */
        fun idOf(id: String) = id.map { if (it.isLetterOrDigit() || it == '-' || it == '_' || it == '.') it else '_' }.joinToString("")

        fun escape(s: String): String = buildString(s.length + 16) {
            s.forEachIndexed { i, c ->
                when {
                    c == '&' -> append("&amp;")
                    c == '<' -> append("&lt;")
                    c == '>' -> append("&gt;")
                    c == '"' -> append("&quot;")
                    c < ' ' && c != '\n' && c != '\t' && c != '\r' || c >= '\uFFFE' -> {}
                    c.isHighSurrogate() && s.getOrNull(i + 1)?.isLowSurrogate() != true || c.isLowSurrogate() && s.getOrNull(i - 1)?.isHighSurrogate() != true -> append('\uFFFD')
                    else -> append(c)
                }
            }
        }
    }
}

/** Se una formula è scritta come vuole MathML: una frazione ha due parti, un numero non contiene altro. */
private object Formulas {
    private val PARTS = mapOf("mfrac" to 2, "msub" to 2, "msup" to 2, "mroot" to 2, "munder" to 2, "mover" to 2, "msubsup" to 3, "munderover" to 3)
    private val LEAVES = setOf("mi", "mn", "mo", "mtext", "ms", "mspace")

    fun isValid(n: Node): Boolean {
        val children = n.children.filter { !it.isBlank }
        return when (n.name) {
            in LEAVES -> children.all { it.text != null } && (n.name != "mspace" || children.isEmpty())
            else -> children.none { it.text != null } && (PARTS[n.name]?.let { it == children.size } ?: true) && children.all(::isValid) &&
                children.all { (it.name == "mtr") == (n.name == "mtable") && (it.name == "mtd") == (n.name == "mtr") && it.name != "math" }
        }
    }
}
