package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.SearchStep
import net.maxeo.casadoc.view.Searchable
import net.maxeo.casadoc.view.TextHit

/**
 * Un testo mostrato a parti, coi colori di [language] se c'è. Con [head] la prima parte è un'altra vista dello stesso file (un albero,
 * la pagina): gli interruttori che le scambiano sono nel suo HTML e il testo si carica solo quando lo si guarda.
 */
internal open class TextSource(
    protected val file: TextFile,
    private val language: Language? = null,
    private val numbered: Boolean = language != null,
    private val head: String? = null,
    warnings: List<String> = emptyList(),
) : PageSource(), Searchable {
    private val before = if (head == null) 0 else 1

    // com'era rimasto il colore in fondo a ogni parte: una parte aperta saltando avanti comincia da capo
    private val states = HashMap<Int, PaintState>()

    override val info = PageInfo(Layout.FLOW, "text", List(file.parts + before) { "" }, warnings = warnings, script = true, searchable = file.parts > 1)

    // le parti della pagina vengono dopo l'altra vista, quelle del file cominciano da zero
    override fun search(query: String, from: Int): SearchStep {
        val step = TextSearch.step(query, from - before, file.parts, split, texts = ::texts)
        return SearchStep(step.hits.map { TextHit(it.part + before, it.line, it.column, it.length) }, if (step.next < 0) -1 else step.next + before)
    }

    /** Il testo di una parte come lo scrive [body]; con [split] ogni a capo è una riga della pagina. */
    protected open fun texts(part: Int) = listOf(file.text(part))

    protected open val split = true

    override fun html(part: Int): String = when {
        part < before -> head!!
        file.size == 0L -> "<p class=\"note\">${tr(R.string.common_file_empty)}</p>"
        else -> (if (part == 0) bar() else "") + body(part - before)
    }

    protected open fun bar() = Switches.bar(Switches.WRAP)

    protected open fun body(part: Int): String {
        val lines = CodeLines(if (numbered) file.firstLine(part) else 0, file.startsInside(part))
        states[part + 1] = Painter(lines).paint(file.text(part), language, states[part] ?: PaintState())
        return lines.html()
    }
}

/** Scrive righe di testo colorate, a blocchi di 200: quelli fuori dallo schermo la pagina non li dispone. [first] a zero: senza numeri. */
internal class CodeLines(private val first: Long, private var inside: Boolean = false) {
    private val out = StringBuilder()
    private var count = 0
    private var empty = true

    init {
        open()
    }

    private fun open() {
        // una riga cominciata nella parte prima ha già il suo numero lì
        if (count % BLOCK == 0) {
            if (count > 0) out.append("</pre>")
            out.append("<pre class=\"code\"")
            if (first > 0) out.append(" data-numbered style=\"--n:").append(first + count - 1 + (if (inside) 1 else 0)).append(";--w:").append((first + 5000).toString().length).append("ch\"")
            out.append('>')
        }
        out.append(if (inside) "<span class=\"l i\">" else "<span class=\"l\">")
        inside = false
        empty = true
    }

    fun put(s: String, from: Int, to: Int, kind: String?) {
        var at = from
        while (at < to) {
            // non oltre [to]: cercare ogni volta l'a capo costerebbe il quadrato di una riga lunga
            var end = at
            while (end < to && s[end] != '\n') end++
            if (end > at) {
                if (kind != null) out.append("<i class=\"").append(kind).append("\">")
                out.append(Html.text(s.substring(at, end)))
                if (kind != null) out.append("</i>")
                empty = false
            }
            if (end == to) return
            close()
            count++
            open()
            at = end + 1
        }
    }

    // una riga vuota copiata deve restare una riga
    private fun close() {
        out.append(if (empty) "<br></span>" else "</span>")
    }

    fun html(): String {
        close()
        return out.append("</pre>").toString()
    }

    private companion object {
        const val BLOCK = 200
    }
}
