package net.maxeo.casadoc.view.text

import androidx.annotation.PluralsRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageResource

/** Un nodo di un albero di dati. Una foglia ha [value], un contenitore [children]. */
internal class TreeNode(
    val kind: Kind,
    /** La chiave in un oggetto JSON, il nome di un elemento XML. */
    val name: String? = null,
    val value: String = "",
    val children: List<TreeNode>? = null,
    /** Gli attributi XML: nome e valore alternati. */
    val attributes: List<String> = emptyList(),
) {
    enum class Kind { OBJECT, ARRAY, TEXT, NUMBER, WORD, ELEMENT, CONTENT, ERROR }
}

/**
 * Scrive un albero come `<details>` annidati. Ogni volta scrive al più [BUDGET] nodi: gli altri sono segnaposto (`data-load`) che
 * text.js chiede quando si aprono, o quando si cerca. I figli tanti stanno in blocchi da [STEP].
 */
internal class Tree(private val root: TreeNode) {
    private class Stub(val node: TreeNode, val from: Int, val to: Int, val depth: Int)

    private val stubs = ArrayList<Stub>()
    private var left = 0

    fun html(): String {
        left = BUDGET
        return StringBuilder("<div class=\"tree\">").also { node(root, null, 0, it) }.append("</div>").toString()
    }

    /** Quello che manca dentro un segnaposto: `node/N`. */
    fun resource(name: String): PageResource? {
        val stub = name.removePrefix("node/").toIntOrNull()?.let(stubs::getOrNull) ?: return null
        left = BUDGET
        return PageResource("text/html", StringBuilder().also { range(stub.node, stub.from, stub.to, stub.depth, it) }.toString().toByteArray())
    }

    private fun node(n: TreeNode, index: Int?, depth: Int, out: StringBuilder) {
        left--
        val children = n.children
        if (children.isNullOrEmpty()) {
            out.append("<p>")
            head(n, index, out)
            out.append("</p>")
            return
        }
        // una foglia sola dentro un elemento XML sta sulla sua riga
        if (n.kind == TreeNode.Kind.ELEMENT && children.size == 1 && children[0].kind == TreeNode.Kind.CONTENT && children[0].value.length < 200) {
            out.append("<p>")
            head(n, index, out)
            out.append(' ')
            value(children[0], out)
            out.append("</p>")
            return
        }
        group(n, 0, children.size, depth, depth < OPEN_LEVELS, out) { head(n, index, out) }
    }

    private inline fun group(n: TreeNode, from: Int, to: Int, depth: Int, open: Boolean, out: StringBuilder, summary: () -> Unit) {
        val ready = left > 0
        out.append(if (ready) if (open) "<details open>" else "<details>" else "<details data-load=\"node/${stubs.size}\">").append("<summary>")
        summary()
        out.append("</summary><div>")
        if (ready) range(n, from, to, depth + 1, out) else stubs += Stub(n, from, to, depth + 1)
        out.append("</div></details>")
    }

    private fun range(n: TreeNode, from: Int, to: Int, depth: Int, out: StringBuilder) {
        val children = n.children!!
        if (to - from <= STEP) {
            for (i in from until to) node(children[i], if (n.kind == TreeNode.Kind.ARRAY) i else null, depth, out)
            return
        }
        var step = STEP
        while ((to - from) / step > STEP) step *= STEP
        for (i in from until to step step) {
            val end = minOf(to, i + step)
            // il primo blocco si vede subito
            group(n, i, end, depth - 1, i == 0 && depth <= OPEN_LEVELS, out) { out.append("<u>").append(count(i)).append(" … ").append(count(end - 1)).append("</u>") }
        }
    }

    private fun head(n: TreeNode, index: Int?, out: StringBuilder) {
        if (n.kind == TreeNode.Kind.ELEMENT) {
            out.append("<b class=\"g\">").append(Html.text(n.name.orEmpty())).append("</b>")
            for (i in n.attributes.indices step 2) out.append(" <b>").append(Html.text(short(n.attributes[i]))).append("</b>=<i class=\"s\">").append(linked(short(n.attributes[i + 1]))).append("</i>")
            if (n.children!!.size > 1) out.append(" <u>").append(quantity(R.plurals.text_tree_items, n.children.size)).append("</u>")
            return
        }
        if (n.name != null) out.append("<b>").append(Html.text(short(n.name))).append("</b>: ")
        else if (index != null) out.append("<u>").append(index).append("</u>: ")
        value(n, out)
    }

    private fun value(n: TreeNode, out: StringBuilder) {
        when (n.kind) {
            TreeNode.Kind.OBJECT -> out.append("{ } <u>").append(quantity(R.plurals.text_tree_fields, n.children!!.size)).append("</u>")
            TreeNode.Kind.ARRAY -> out.append("[ ] <u>").append(quantity(R.plurals.text_tree_items, n.children!!.size)).append("</u>")
            TreeNode.Kind.TEXT -> out.append("<i class=\"s\">\"").append(linked(short(n.value))).append("\"</i>")
            TreeNode.Kind.NUMBER -> out.append("<i class=\"n\">").append(Html.text(short(n.value))).append("</i>")
            TreeNode.Kind.WORD -> out.append("<i class=\"k\">").append(Html.text(n.value)).append("</i>")
            TreeNode.Kind.CONTENT -> out.append("<span>").append(linked(short(n.value))).append("</span>")
            TreeNode.Kind.ERROR -> out.append("<em>").append(Html.text(short(n.value))).append("</em>")
            TreeNode.Kind.ELEMENT -> Unit
        }
    }

    private fun linked(s: String) = if (s.startsWith("http") && s.none { it.isWhitespace() }) Html.link(s)?.let { "<a href=\"$it\">${Html.text(s)}</a>" } ?: Html.text(s) else Html.text(s)

    private fun short(s: String) = if (s.length <= LONGEST) s else s.take(LONGEST) + trCount(R.plurals.text_tree_cut, s.length, count(s.length), tr(R.string.common_text))

    private fun quantity(@PluralsRes words: Int, n: Int) = trCount(words, n, count(n))

    private fun count(n: Int) = Formats.number(n.toLong())

    companion object {
        /** Oltre questa misura l'albero non starebbe nella memoria di un telefono. */
        const val MAX_BYTES = 8_000_000L
        const val MAX_DEPTH = 200
        private const val BUDGET = 3000
        private const val STEP = 500
        private const val OPEN_LEVELS = 2
        private const val LONGEST = 2000
    }
}

/** Un file di dati: l'albero e, dietro l'interruttore, il testo com'è. */
internal class TreeSource(file: TextFile, language: Language?, private val tree: Tree, note: String?) :
    TextSource(file, language, head = Switches.bar(Switches.views("tree" to tr(R.string.text_view_tree), "text" to tr(R.string.common_text)), Switches.WRAP) + "<div class=\"head\">" + (note?.let { "<p class=\"hint\">${Html.text(it)}</p>" } ?: "") + tree.html() + "</div>") {
    override fun resource(name: String) = tree.resource(name)
}
