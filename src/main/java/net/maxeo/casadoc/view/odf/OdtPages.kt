package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.odf.OdfStyles.Companion.color
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.pixels
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.Area
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.DocumentPage
import net.maxeo.casadoc.view.word.model.DocumentSection
import net.maxeo.casadoc.view.word.model.Lists
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.TextDocument
import kotlin.math.max

/**
 * Divide il testo in fogli e sezioni. Un paragrafo o una tabella il cui stile nomina una pagina modello comincia un foglio; anche un salto di
 * pagina, se dopo questa pagina ne vuole una diversa (la prima pagina, e poi le altre). Una `section` a colonne diventa una sezione.
 */
internal class OdtPages(private val context: OdtContext, private val styles: OdfStyles, common: XmlNode?, private val document: TextDocument) {
    private val blocks = OdtBlocks(context, styles)

    // intestazioni e piè di pagina hanno gli stili automatici di styles.xml
    private val edges = OdtBlocks(context, OdfStyles(common, common))

    /** Le colonne del testo che si sta raccogliendo. */
    private class Columns(val count: Int = 1, val gap: Double = 0.0, val line: Boolean = false)

    private var page: DocumentPage? = null
    private var master: XmlNode? = null
    private var pageColumns = Columns()
    private var columns = Columns()
    private var target = ArrayList<Block>()
    private var number = 1

    // un salto scritto dopo un paragrafo vale per quello che segue
    private var breakAfter = false

    fun read(text: XmlNode) {
        children(text)
        flush()
        if (page == null) start(null, null)
    }

    private fun children(parent: XmlNode) {
        for (node in parent.children) {
            if (context.limitReached) return
            if (node.name == "section") section(node) else if (node.name in CONTENT || node.name in OdtFrames.NAMES) block(node)
        }
    }

    private fun section(node: XmlNode) {
        if (node["display"] == "none") return
        val own = columns(styles.chain("section", node["style-name"]).lastOrNull()?.path("section-properties", "columns"))
        if (own.count == 1 || columns.count > 1) return children(node)
        val outer = columns
        flush()
        // la pagina comincia prima della sezione: nasce con le colonne sue
        if (page == null) chain(node).let { start(master(it), it) }
        columns = own
        children(node)
        flush()
        columns = outer
        page?.let { context.area = area(it, false) }
    }

    // la pagina modello può stare nel primo paragrafo di una sezione, di un elenco o di un indice
    private fun chain(node: XmlNode): List<XmlNode> {
        val first = if (node.name in STYLED) node else node.descendants().firstOrNull { it.name in STYLED }
        return styles.chain(if (first?.name == "table") "table" else "paragraph", first?.get("style-name"))
    }

    private fun master(chain: List<XmlNode>) = chain.lastOrNull()?.get("master-page-name")?.takeIf { it.isNotEmpty() }

    private fun block(node: XmlNode) {
        val chain = chain(node)
        val wanted = master(chain)
        val group = if (chain.lastOrNull()?.get("family") == "table") "table-properties" else "paragraph-properties"
        val breaks = breakAfter || styles.property(chain, group, "break-before") == "page"
        breakAfter = styles.property(chain, group, "break-after") == "page"
        val next = master?.get("next-style-name")?.takeIf { breaks && it != master?.get("name") }
        val broken = target.isNotEmpty() || page != null
        when {
            page == null -> start(wanted, chain)
            wanted != null || next != null -> {
                flush()
                start(wanted ?: next, chain)
            }
        }
        if (columns !== pageColumns || context.area.page !== page) context.area = area(page!!, context.area.top != null && context.area.page === page)
        val size = target.size
        blocks.read(node, target)
        // il salto fatto dal foglio nuovo non si ripete, quello scritto altrove si aggiunge
        val read = target.getOrNull(size) as? Paragraph ?: return
        val shown = breaks && broken && wanted == null && next == null
        if (read.pageBreak != shown) target[size] = Paragraph(read.css, read.level, read.marker, shown, read.tabs, read.bookmarks, read.inlines)
        if (shown) context.area.top = null
        for (p in target.subList(size, target.size)) if (p is Paragraph) number += (if (p.pageBreak) 1 else 0) + p.inlines.count { it is Break && it.kind == Break.Kind.PAGE }
    }

    private fun flush() {
        if (target.isNotEmpty()) {
            val page = page ?: start(null, null)
            page.sections += DocumentSection(columns.count, columns.gap, columns.line, target)
            page.footnotes += context.footnotes
            context.footnotes.clear()
        }
        target = ArrayList()
    }

    private fun start(name: String?, chain: List<XmlNode>?): DocumentPage {
        val node = styles.masters[name ?: "Standard"] ?: styles.masters.values.firstOrNull()
        master = node
        val layout = styles.layouts[node?.get("page-layout-name")]
        val properties = layout?.child("page-layout-properties")
        val header = node?.let { it.child("header-first").takeIf { _ -> page == null } ?: it.child("header") }?.takeIf { it["display"] != "false" }
        val footer = node?.let { it.child("footer-first").takeIf { _ -> page == null } ?: it.child("footer") }?.takeIf { it["display"] != "false" }
        val new = geometry(properties, if (header == null) 0.0 else edge(layout, "header-style", "margin-bottom"), if (footer == null) 0.0 else edge(layout, "footer-style", "margin-top"))
        chain?.let { styles.property(it, "paragraph-properties", "page-number")?.toIntOrNull() }?.takeIf { it > 0 }?.let { number = it }
        new.number = Lists.number(number++, OdtLevel.format(properties?.get("num-format") ?: "1"))
        context.area = Area(new, top = new.headerDistance)
        new.header = header?.let(edges::read).orEmpty()
        context.area = Area(new, top = new.height - new.marginBottom)
        new.footer = footer?.let(edges::read).orEmpty()
        context.footnotes.clear()
        pageColumns = columns(properties?.child("columns"))
        columns = pageColumns
        page = new
        document.pages += new
        context.area = area(new, true)
        return new
    }

    private fun area(page: DocumentPage, first: Boolean): Area {
        val text = page.width - page.marginLeft - page.marginRight
        return Area(page, max(24.0, (text - columns.gap * (columns.count - 1)) / columns.count), inColumns = columns.count > 1, top = max(page.marginTop, page.headerDistance).takeIf { first }, shifted = page.sections.isNotEmpty())
    }

    private fun columns(node: XmlNode?): Columns {
        val count = (node?.get("column-count")?.toIntOrNull() ?: 1).coerceIn(1, MAX_COLUMNS)
        // il divario può essere scritto nelle singole colonne: metà alla fine di una e metà all'inizio dell'altra
        val gap = pixels(node?.get("column-gap")) ?: node?.children("column")?.maxOfOrNull { 2 * max(pixels(it["start-indent"]) ?: 0.0, pixels(it["end-indent"]) ?: 0.0) } ?: 0.0
        return Columns(count, gap.coerceIn(0.0, 600.0), node?.child("column-sep").let { it != null && it["style"] != "none" })
    }

    // quanto prende l'intestazione, con lo spazio che la separa dal testo
    private fun edge(layout: XmlNode?, style: String, gap: String): Double {
        val p = layout?.path(style, "header-footer-properties") ?: return 0.0
        val height = pixels(p["height"])
        return if (height != null) height else (pixels(p["min-height"]) ?: 0.0) + (pixels(p[gap]) ?: 0.0)
    }

    private fun geometry(p: XmlNode?, header: Double, footer: Double): DocumentPage {
        fun side(name: String) = (pixels(p?.get("margin-$name") ?: p?.get("margin")) ?: DEFAULT_MARGIN).coerceIn(0.0, 1333.0)
        val width = (pixels(p?.get("page-width")) ?: A4_WIDTH).coerceIn(133.0, 4000.0)
        // un file rovinato può avere margini che non lasciano posto al testo
        val narrow = side("left") + side("right") > width * 0.6
        return DocumentPage(
            width = width,
            height = (pixels(p?.get("page-height")) ?: A4_HEIGHT).coerceIn(133.0, 4000.0),
            marginTop = side("top") + header.coerceIn(0.0, 1000.0),
            marginRight = if (narrow) width * 0.3 else side("right"),
            marginBottom = side("bottom") + footer.coerceIn(0.0, 1000.0),
            marginLeft = if (narrow) width * 0.3 else side("left"),
            headerDistance = side("top"),
            footerDistance = side("bottom"),
            background = color(p?.get("background-color")),
        )
    }

    private companion object {
        const val DEFAULT_MARGIN = 75.6
        const val A4_WIDTH = 793.7
        const val A4_HEIGHT = 1122.5
        const val MAX_COLUMNS = 6
        val STYLED = setOf("p", "h", "table")
        val CONTENT = setOf("p", "h", "table", "list", "bookmark", "bookmark-start", "reference-mark", "reference-mark-start", "soft-page-break", "table-of-content", "illustration-index", "table-index", "object-index", "user-index", "alphabetical-index", "bibliography", "numbered-paragraph")
    }
}
