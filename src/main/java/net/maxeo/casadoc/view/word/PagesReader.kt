package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.DocumentPage
import net.maxeo.casadoc.view.word.model.DocumentSection
import net.maxeo.casadoc.view.word.model.Lists
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.TextDocument
import kotlin.math.abs
import kotlin.math.max

/**
 * Divide il corpo in sezioni e le sezioni in pagine. Un `sectPr` chiude la sezione che lo precede: se va a pagina nuova o cambia formato
 * apre un foglio, se è continua si aggiunge a quello di prima con le sue colonne. Intestazione, piè di pagina e note sono del foglio.
 */
internal class PagesReader(private val context: WordContext, private val document: TextDocument) {
    private val headers = HashMap<String, String>()
    private val footers = HashMap<String, String>()
    private val parts = HashMap<String, List<Block>>()
    private var page: DocumentPage? = null
    private var number = 1

    fun read(body: XmlNode) {
        // il sectPr sta in fondo alla sua sezione: si guardano tutti prima, così immagini e forme sanno in che colonna cadono
        val sections = body.children.mapNotNull(::closing) + body.child("sectPr")
        var index = 0
        enter(sections[0], true)
        var blocks = ArrayList<Block>()
        for (node in body.children) {
            val before = blocks.size
            context.blocks.read(node, blocks, null)
            val properties = closing(node) ?: continue
            // Word non mostra il paragrafo vuoto che porta solo la fine della sezione
            val last = blocks.lastOrNull()
            if (blocks.size == before + 1 && last is Paragraph && last.inlines.isEmpty() && last.marker == null) blocks.removeAt(before)
            add(blocks, properties)
            blocks = ArrayList()
            index++
            enter(sections[index], false)
        }
        if (blocks.isNotEmpty() || page == null) add(blocks, sections.last())
    }

    private fun closing(node: XmlNode) = if (node.name == "p") node.path("pPr", "sectPr") else null

    private fun enter(properties: XmlNode?, first: Boolean) {
        val page = geometry(properties)
        val columns = columns(properties)
        val text = page.width - page.marginLeft - page.marginRight
        val continued = !first && properties.value("type") == "continuous"
        val top = max(page.marginTop, page.headerDistance).takeIf { !continued || context.area.top != null }
        context.area = Area(page, max(24.0, (text - columns.columnGap * (columns.columns - 1)) / columns.columns), inColumns = columns.columns > 1, top = top, shifted = continued)
    }

    private fun columns(properties: XmlNode?, blocks: List<Block> = emptyList()): DocumentSection {
        val cols = properties?.child("cols")
        return DocumentSection((cols?.integer("num") ?: 1).coerceIn(1, MAX_COLUMNS), (cols.twips("space") ?: DEFAULT_DISTANCE).coerceIn(0.0, 667.0), cols?.bool("sep") == true, blocks)
    }

    private fun add(blocks: List<Block>, properties: XmlNode?) {
        remember(properties, "headerReference", headers)
        remember(properties, "footerReference", footers)
        val next = geometry(properties)
        val old = page
        val current = if (old != null && properties.value("type") == "continuous" && abs(old.width - next.width) < 1 && abs(old.height - next.height) < 1) old else start(next, properties)
        current.sections += columns(properties, blocks)
        current.footnotes += context.notes.takeFootnotes()
        // le interruzioni scritte nel testo fanno avanzare il numero delle pagine dopo; quelle dovute al testo che trabocca non si conoscono
        for (p in blocks) if (p is Paragraph) number += (if (p.pageBreak) 1 else 0) + p.inlines.count { it is Break && it.kind == Break.Kind.PAGE }
    }

    private fun start(next: DocumentPage, properties: XmlNode?): DocumentPage {
        val numbering = properties?.child("pgNumType")
        numbering?.integer("start")?.let { number = it.coerceIn(0, 100_000) }
        val kind = if (properties.isOn("titlePg")) "first" else "default"
        next.number = Lists.number(number, numbering?.get("fmt") ?: "decimal")
        next.header = part(headers[kind], next, next.headerDistance)
        next.footer = part(footers[kind], next, next.height - next.marginBottom)
        page = next
        document.pages += next
        number++
        return next
    }

    // quelli che mancano in una sezione restano quelli della sezione prima
    private fun remember(properties: XmlNode?, name: String, references: MutableMap<String, String>) {
        for (r in properties?.children(name).orEmpty()) references[r["type"] ?: "default"] = r["r:id"] ?: continue
    }

    // una volta sola, anche se la usano più pagine
    private fun part(id: String?, page: DocumentPage, top: Double): List<Block> = if (id == null) emptyList() else parts.getOrPut(id) {
        val name = context.relationship(id)?.takeIf { !it.external && (it.type == "header" || it.type == "footer") }?.target
        val root = name?.let(context::xml) ?: return@getOrPut emptyList()
        context.inPart(name, Area(page, top = top)) { context.blocks.read(root) }
    }

    private fun geometry(properties: XmlNode?): DocumentPage {
        val size = properties?.child("pgSz")
        val margins = properties?.child("pgMar")
        fun side(name: String, default: Double) = (margins.twips(name) ?: default).coerceIn(0.0, 1333.0)
        // sopra e sotto un margine negativo vuol dire «fisso anche se l'intestazione è più alta»: conta quanto è grande
        fun edge(name: String) = abs(margins.twips(name) ?: DEFAULT_MARGIN).coerceAtMost(1333.0)
        val width = (size.twips("w") ?: A4_WIDTH).coerceIn(133.0, 4000.0)
        val left = side("left", DEFAULT_MARGIN)
        val right = side("right", DEFAULT_MARGIN)
        // un file rovinato può avere margini che non lasciano posto al testo
        val narrow = left + right > width * 0.6
        return DocumentPage(
            width = width,
            height = (size.twips("h") ?: A4_HEIGHT).coerceIn(133.0, 4000.0),
            marginTop = edge("top"),
            marginRight = if (narrow) width * 0.3 else right,
            marginBottom = edge("bottom"),
            marginLeft = if (narrow) width * 0.3 else left,
            headerDistance = side("header", DEFAULT_DISTANCE),
            footerDistance = side("footer", DEFAULT_DISTANCE),
        )
    }

    private companion object {
        const val A4_WIDTH = 11906 / TWIPS_PER_PIXEL
        const val A4_HEIGHT = 16838 / TWIPS_PER_PIXEL
        const val DEFAULT_MARGIN = 96.0
        const val DEFAULT_DISTANCE = 48.0
        const val MAX_COLUMNS = 6
    }
}
