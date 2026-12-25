package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.view.Html
import java.util.Base64

/** Dove porta un collegamento dentro il libro. */
class Target(val part: Int, val anchor: String? = null) {
    /** L'`id` dell'elemento nella pagina: i capitoli stanno tutti nella stessa, e i loro id si ripetono. */
    val id: String get() = if (anchor.isNullOrEmpty()) "c$part" else "c$part-$anchor"
}

/** Quello che un formato sa e la pulizia no: a che cosa corrispondono gli indirizzi scritti in un capitolo. */
interface BookAddresses {
    /** L'indirizzo (`res/…`) dell'immagine di [tag]; null se manca. */
    fun image(tag: Tag): String?

    fun target(tag: Tag): Target?

    fun styles(tag: Tag): BookStyles? = null
}

/** Come si traduce un elemento del formato: l'elemento HTML e, se serve, una classe di book.css. */
class Element(val name: String, val style: String? = null)

/**
 * Riscrive un capitolo con soli elementi e attributi ammessi, chiusi nell'ordine giusto: niente script, stili, moduli, cornici ed
 * eventi. Il testo resta sempre, anche quello degli elementi che non si conoscono.
 */
class BookHtml private constructor(private val source: String, private val part: Int, private val elements: Map<String, Element>, private val addresses: BookAddresses) : Markup.Handler {
    private val out = StringBuilder(source.length + 256)
    private val stack = ArrayList<String>()
    private val styles = BookStyles()
    private var inHead = false
    private var full = false

    private var svgDepth = 0
    private val lastSvgEnd by lazy { source.lastIndexOf("</svg", ignoreCase = true) }
    private var svgStart = 0
    private var svgImage: Tag? = null
    private var svgDrawn = false

    override fun open(tag: Tag) {
        val name = tag.name
        if (name == "link" && tag["rel"].orEmpty().contains("stylesheet", true)) addresses.styles(tag)?.let(styles::addAll)
        if (name == "head" && !tag.empty) inHead = true
        if (name == "body") inHead = false
        if (inHead || full) return
        if (svgDepth > 0 || name == "svg") return svg(tag)
        if (name == "math" || "math" in stack && name !in BLOCKS) return math(tag)
        // una formula non chiusa finisce al capoverso dopo
        if ("math" in stack) popTo(stack.indexOf("math"))
        if (out.length > MAX_LENGTH) {
            full = true
            return
        }
        if (name == "img" || name == "image") return image(tag, tag["alt"])
        val element = elements[name]
        if (element == null || stack.size >= MAX_DEPTH) {
            // resta il posto dove porta un collegamento
            anchor(tag)?.let { out.append("<span").append(it).append("></span>") }
            return
        }
        val size = if (name == "font") fontSize(tag["size"]) ?: return else null
        val target = if (name == "a") addresses.target(tag) else null
        val link = if (name == "a" && target == null) tag["href"]?.let(Html::link) else null
        if (name == "a" && target == null && link == null) {
            // solo un segnaposto, che nei mobi spesso resta aperto
            anchor(tag)?.let { out.append("<span").append(it).append("></span>") }
            return
        }
        makeRoom(element.name)
        if (tag.empty && element.name !in VOID && element.name !in CELLS && anchor(tag) == null) return
        out.append('<').append(element.name)
        anchor(tag)?.let(out::append)
        val classes = listOfNotNull(element.style, size, note(tag)) + styles.classes(tag).filter { it != "hidden" || element.name != "aside" }
        if (classes.isNotEmpty()) out.append(" class=\"").append(classes.distinct().joinToString(" ")).append('"')
        if (target != null) out.append(" href=\"#").append(Html.attribute(target.id)).append("\" data-part=\"").append(target.part).append('"')
        if (link != null) out.append(" href=\"").append(link).append('"')
        for (n in NUMBERS) tag[n]?.trim()?.toIntOrNull()?.takeIf { it in 1..MAX_NUMBER && allowed(n, element.name) }?.let { out.append(' ').append(n).append("=\"").append(it).append('"') }
        if (element.name == "ol") tag["type"]?.takeIf { it in LIST_TYPES }?.let { out.append(" type=\"").append(it).append('"') }
        tag["dir"]?.lowercase()?.takeIf { it == "rtl" || it == "ltr" }?.let { out.append(" dir=\"").append(it).append('"') }
        tag["lang"]?.takeIf(::isLanguage)?.let { out.append(" lang=\"").append(it).append('"') }
        out.append('>')
        if (element.name in VOID) return
        if (tag.empty) out.append("</").append(element.name).append('>') else stack += element.name
    }

    override fun close(name: String, start: Int) {
        if (name == "head") inHead = false
        if (inHead) return
        if (svgDepth > 0) {
            if (name == "svg" && --svgDepth == 0) endSvg(source.indexOf('>', start).let { if (it < 0) source.length else it + 1 })
            return
        }
        val element = if (name == "math" || name in MATH && "math" in stack) name else elements[name]?.name ?: return
        val at = stack.lastIndexOf(element)
        if (at < 0) return
        // una chiusura persa dentro una cella non chiude quello che sta fuori dalla tabella
        if (element != "table" && element !in ROWS && stack.subList(at + 1, stack.size).any { it == "table" }) return
        popTo(at)
    }

    override fun text(s: String) {
        if (inHead || full) return
        if (svgDepth == 0) out.append(Html.text(s)) else if (s.isNotBlank()) svgDrawn = true
    }

    override fun style(css: String) {
        if (svgDepth == 0) styles.add(css)
    }

    private fun finish(): String {
        popTo(0)
        return out.toString()
    }

    private fun popTo(size: Int) {
        while (stack.size > size) out.append("</").append(stack.removeAt(stack.size - 1)).append('>')
    }

    // le chiusure che l'HTML lascia sottintese
    private fun makeRoom(name: String) {
        when (name) {
            "li" -> closeInside(setOf("li"), setOf("ul", "ol"))
            "dt", "dd" -> closeInside(setOf("dt", "dd"), setOf("dl"))
            "td", "th" -> closeInside(CELLS, setOf("tr", "table"))
            "tr" -> closeInside(setOf("tr"), setOf("table"))
            "thead", "tbody", "tfoot" -> closeInside(setOf("thead", "tbody", "tfoot", "caption"), setOf("table"))
            "a" -> closeInside(setOf("a"), CELLS)
        }
        if (name in BLOCKS) closeInside(setOf("p"), BARRIERS)
        if (name in HEADINGS) closeInside(HEADINGS, BARRIERS)
    }

    private fun closeInside(names: Set<String>, barriers: Set<String>) {
        for (i in stack.indices.reversed()) {
            if (stack[i] in names) return popTo(i)
            if (stack[i] in barriers) return
        }
    }

    private fun anchor(tag: Tag): String? = (tag["id"] ?: tag["name"]?.takeIf { tag.name == "a" })?.takeIf { it.isNotBlank() }?.let { " id=\"${Html.attribute(Target(part, it).id)}\"" }

    private fun note(tag: Tag): String? {
        val type = tag["epub:type"] ?: tag["type"]?.takeIf { it == "note" && tag.name == "a" } ?: return null
        return when {
            "noteref" in type || type == "note" -> "noteref"
            "footnote" in type || "endnote" in type || "rearnote" in type -> "note-text"
            else -> null
        }
    }

    // i mobi non hanno altro per distinguere un titolo dal testo
    private fun fontSize(size: String?): String? {
        val n = size?.trim()?.removePrefix("+")?.toIntOrNull() ?: return null
        val step = if (size.trim()[0].isDigit()) n - 3 else n
        return if (step >= 3) "larger" else if (step == 2) "large" else if (step < 0) "small" else null
    }

    private fun image(tag: Tag, alt: String?) {
        val address = addresses.image(tag)
        if (address == null) {
            if (!alt.isNullOrBlank()) out.append("<span class=\"missing\">").append(Html.text(alt)).append("</span>")
            return
        }
        out.append("<img").append(anchor(tag).orEmpty()).append(" src=\"").append(address).append("\" alt=\"").append(Html.attribute(alt.orEmpty())).append("\" loading=\"lazy\">")
    }

    /** Un disegno scritto nel capitolo diventa un'immagine, dove non può eseguire niente; se fa solo da cornice a una foto, resta la foto. */
    private fun svg(tag: Tag) {
        if (tag.name == "svg") {
            if (svgDepth == 0) {
                if (lastSvgEnd < tag.end) return
                svgStart = tag.start
                svgImage = null
                svgDrawn = false
            }
            if (!tag.empty) svgDepth++
        } else if (tag.name == "image" || tag.name == "img") svgImage = svgImage ?: tag
        else if (tag.name in SHAPES) svgDrawn = true
    }

    private fun endSvg(end: Int) {
        val image = svgImage
        if (image != null) return image(image, null)
        if (!svgDrawn || end - svgStart > MAX_SVG) return
        var svg = source.substring(svgStart, end)
        if (!svg.startsWith("<svg", true)) return
        if ("http://www.w3.org/2000/svg" !in svg.substringBefore('>')) svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"" + svg.substring(4)
        out.append("<img src=\"data:image/svg+xml;base64,").append(Base64.getEncoder().encodeToString(svg.toByteArray())).append("\" alt=\"\">")
    }

    // dentro una formula solo elementi di formule: mescolati agli altri cambierebbero significato
    private fun math(tag: Tag) {
        if (tag.name !in MATH || tag.empty || stack.size >= MAX_DEPTH) return
        out.append('<').append(tag.name).append('>')
        stack += tag.name
    }

    companion object {
        private const val MAX_DEPTH = 150
        private const val MAX_LENGTH = 16_000_000
        private const val MAX_SVG = 1_000_000
        private const val MAX_NUMBER = 1000

        private val NUMBERS = listOf("colspan", "rowspan", "start", "value")
        private val LIST_TYPES = setOf("1", "a", "A", "i", "I")
        private val VOID = setOf("br", "hr")
        private val CELLS = setOf("td", "th")
        private val ROWS = setOf("tr", "thead", "tbody", "tfoot", "td", "th", "caption")
        private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        private val BARRIERS = setOf("td", "th", "li", "dd", "table", "blockquote")
        private val BLOCKS = HEADINGS + setOf("p", "div", "ul", "ol", "dl", "table", "blockquote", "pre", "hr", "figure", "aside")
        private val SHAPES = setOf("path", "rect", "circle", "ellipse", "line", "polyline", "polygon", "use", "text")
        private val MATH = "math mrow mi mn mo mtext ms msup msub msubsup mfrac msqrt mroot munder mover munderover mtable mtr mtd mspace mstyle mpadded mphantom".split(' ').toSet()

        /** Gli elementi ammessi di HTML e che cosa diventano. */
        val HTML: Map<String, Element> = HashMap<String, Element>().apply {
            for (n in "p div span h1 h2 h3 h4 h5 h6 b i em strong u s sub sup small br hr blockquote q cite ul ol li dl dt dd table thead tbody tfoot tr td th caption pre code kbd samp var a figure figcaption aside ruby rt rp abbr dfn mark".split(' ')) put(n, Element(n))
            for (n in listOf("section", "article", "main", "header", "footer", "nav", "address", "details")) put(n, Element("div"))
            put("font", Element("span"))
            put("center", Element("div", "center"))
            put("strike", Element("s"))
            put("del", Element("s"))
            put("ins", Element("u"))
            put("tt", Element("code"))
            put("summary", Element("p"))
        }

        private fun allowed(attribute: String, element: String) = when (attribute) {
            "colspan", "rowspan" -> element in CELLS
            "start" -> element == "ol"
            else -> element == "li"
        }

        fun isLanguage(s: String) = s.length in 2..20 && s.all { it.isLetterOrDigit() || it == '-' } && s[0].isLetter()

        fun clean(source: String, part: Int, addresses: BookAddresses, elements: Map<String, Element> = HTML): String = BookHtml(source, part, elements, addresses).also { Markup.read(source, it) }.finish()
    }
}
