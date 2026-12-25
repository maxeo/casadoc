package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Block

/** Paragrafi e tabelle di un contenitore: il corpo, una cella, un'intestazione, una nota, una casella di testo. */
internal class BlockReader(private val context: WordContext) {
    private var depth = 0

    fun read(parent: XmlNode, inherited: TableText? = null): List<Block> = ArrayList<Block>().also { all(parent, it, inherited) }

    /** Aggiunge a [target] quello che c'è in [node], se è un blocco. */
    fun read(node: XmlNode, target: MutableList<Block>, inherited: TableText?) {
        if (context.limitReached) return
        when (node.name) {
            "p" -> if (context.countBlock()) context.paragraphs.read(node, inherited)?.let(target::add)
            "tbl" -> when {
                depth >= MAX_DEPTH -> context.warn(tr(R.string.office_nested_tables_not_shown))
                context.countBlock() -> {
                    depth++
                    target += context.tables.read(node)
                    depth--
                }
            }
            "bookmarkStart" -> node["name"]?.let(context.bookmarks::add)
            in WRAPPERS -> all(node, target, inherited)
        }
    }

    private fun all(parent: XmlNode, target: MutableList<Block>, inherited: TableText?) {
        for (node in parent.children) {
            if (context.limitReached) return
            read(node, target, inherited)
        }
    }

    private companion object {
        const val MAX_DEPTH = 6
    }
}
