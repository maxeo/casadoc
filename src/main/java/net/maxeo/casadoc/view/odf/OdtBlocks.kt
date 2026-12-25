package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Block

/** Paragrafi, elenchi, tabelle, indici e sezioni di un contenitore: il testo, una cella, un'intestazione, una nota, una casella. */
internal class OdtBlocks(private val context: OdtContext, private val styles: OdfStyles) {
    val lists = OdtLists(styles)
    val frames = OdtFrames(context, styles, this)
    private val paragraphs = OdtParagraphs(context, styles, this)
    private val tables = OdtTables(context, styles, this)

    fun read(parent: XmlNode): List<Block> = ArrayList<Block>().also { all(parent, it) }

    /** Aggiunge a [target] quello che c'è in [node], se è un blocco. */
    fun read(node: XmlNode, target: MutableList<Block>) {
        if (context.limitReached) return
        when (node.name) {
            "p", "h" -> if (context.countBlock()) target += paragraphs.read(node)
            "list" -> list(node, target)
            "table" -> if (context.countBlock()) target += tables.read(node)
            "section" -> if (node["display"] != "none") all(node, target)
            "bookmark", "bookmark-start", "reference-mark", "reference-mark-start" -> node["name"]?.let(context.bookmarks::add)
            "soft-page-break" -> context.area.top = null
            // gli indici: il testo già composto sta in «index-body», il resto dice come rifarlo
            in WRAPPERS -> all(node, target)
            in OdtFrames.NAMES -> frames.block(node)?.let(target::add)
        }
    }

    /** Legge una parte con elenchi suoi. */
    fun <T> isolated(read: () -> T): T {
        val old = lists.item
        lists.item = null
        try {
            return read()
        } finally {
            lists.item = old
        }
    }

    private fun all(parent: XmlNode, target: MutableList<Block>) {
        for (node in parent.children) {
            if (context.limitReached) return
            read(node, target)
        }
    }

    private fun list(node: XmlNode, target: MutableList<Block>) {
        val outer = lists.item
        val style = node["style-name"] ?: outer?.style ?: paragraphStyle(node)
        val depth = if (outer == null) 0 else outer.depth + 1
        val numbering = if (outer?.numbering != null && style == outer.style) outer.numbering else lists.numbering(node, style)
        for (item in node.children) if (item.name == "list-item" || item.name == "list-header") {
            lists.item = OdtLists.Item(style, depth, numbering, item["start-value"]?.toIntOrNull(), item.name == "list-item")
            all(item, target)
        }
        lists.item = outer
    }

    // chi non lo scrive nell'elenco lo ha messo nello stile del paragrafo
    private fun paragraphStyle(node: XmlNode): String? = node.descendants().firstOrNull { it.name == "p" || it.name == "h" }?.get("style-name")
        ?.let { styles.chain("paragraph", it) }?.lastOrNull { it["list-style-name"] != null }?.get("list-style-name")

    private companion object {
        val WRAPPERS = setOf("table-of-content", "illustration-index", "table-index", "object-index", "user-index", "alphabetical-index", "bibliography", "index-body", "index-title", "numbered-paragraph")
    }
}
