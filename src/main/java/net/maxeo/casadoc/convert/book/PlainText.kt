package net.maxeo.casadoc.convert.book

/** Un capitolo come testo semplice: una riga vuota fra i capoversi, un trattino o il numero davanti alle voci degli elenchi. */
internal object PlainText {
    private val BLOCKS = setOf("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "ul", "ol", "dl", "dt", "dd", "table", "caption", "pre", "figure", "figcaption", "aside")

    fun of(html: String): String = Writer().apply { children(Node.parse(html)) }.finish()

    private class Writer {
        private val out = StringBuilder()
        private var breaks = 0
        private var space = false
        private val lists = ArrayList<Int?>()
        private var preformatted = false

        fun finish() = out.trim('\n', ' ').toString()

        fun children(n: Node) = n.children.forEach(::node)

        private fun node(n: Node) {
            when {
                n.text != null -> if (preformatted) raw(n.text) else words(n.text)
                "hidden" in n.classes || n.name == "rp" -> {}
                n.name == "br" -> feed(1)
                n.name == "hr" -> {
                    feed(2)
                    raw("* * *")
                    feed(2)
                }
                n.name == "rt" -> {
                    raw("(")
                    children(n)
                    raw(")")
                }
                n.name == "li" -> {
                    feed(1)
                    val number = lists.lastOrNull()
                    raw("  ".repeat(maxOf(0, lists.size - 1)) + if (number == null) "- " else "$number. ")
                    if (number != null) lists[lists.size - 1] = number + 1
                    children(n)
                    feed(1)
                }
                n.name == "ul" || n.name == "ol" -> {
                    feed(if (lists.isEmpty()) 2 else 1)
                    lists += if (n.name == "ul") null else n.attributes["start"]?.toIntOrNull() ?: 1
                    children(n)
                    lists.removeAt(lists.size - 1)
                    feed(if (lists.isEmpty()) 2 else 1)
                }
                n.name == "tr" -> {
                    feed(1)
                    n.children.filter { it.name == "td" || it.name == "th" }.forEachIndexed { i, cell ->
                        if (i > 0) raw("\t")
                        raw(cell.words().split(' ', '\n', '\r', '\t', '\u00a0').filter(String::isNotEmpty).joinToString(" "))
                    }
                    feed(1)
                }
                n.name in BLOCKS -> {
                    // dentro una voce il primo capoverso resta accanto al suo trattino
                    val apart = if (lists.isEmpty()) 2 else 1
                    if (!atItem()) feed(apart)
                    val before = preformatted
                    preformatted = preformatted || n.name == "pre"
                    children(n)
                    preformatted = before
                    feed(apart)
                }
                else -> children(n)
            }
        }

        private fun atItem() = breaks == 0 && (out.endsWith("- ") || out.endsWith(". ") && out.substring(maxOf(0, out.length - 8)).trimStart().dropLast(2).substringAfterLast('\n').trim().let { it.isNotEmpty() && it.all(Char::isDigit) })

        private fun feed(n: Int) {
            breaks = maxOf(breaks, n)
            space = false
        }

        private fun raw(s: String) {
            if (s.isEmpty()) return
            flush()
            out.append(s)
        }

        private fun flush() {
            if (out.isNotEmpty()) repeat(breaks) { out.append('\n') }
            breaks = 0
            if (space && out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
            space = false
        }

        private fun words(s: String) {
            for (c in s) if (c == ' ' || c == '\n' || c == '\r' || c == '\t') space = true else {
                // uno spazio appena dopo un a capo non serve
                if (breaks > 0) space = false
                flush()
                out.append(c)
            }
        }
    }
}
