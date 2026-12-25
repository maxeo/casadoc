package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.SlideLimits
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream

/** Una slide come la si trova scorrendo il file. */
internal class OdpPage(val name: String, val id: String?) {
    var title = ""
}

/**
 * Scorre `content.xml` o `styles.xml`. In OpenDocument le slide stanno tutte nello stesso XML, che può essere grande: di quelle del
 * gruppo [wanted] si costruisce l'albero, delle altre si tengono nome e titolo.
 */
internal class OdpContent(private val wanted: IntRange = IntRange.EMPTY) : DefaultHandler() {
    /** Gli stili con un nome (`office:styles`) e quelli automatici. */
    val common = OdpNames()
    val automatic = OdpNames()

    val pages = ArrayList<OdpPage>()

    /** Le slide di [wanted]. */
    val built = HashMap<Int, XmlNode>()

    /** Testi di piè di pagina, intestazione e data, richiamati per nome dalle slide. */
    val declarations = OdpNames()

    /** La prima pagina mastro: vale se una slide non ne nomina una che c'è. */
    var firstMaster: XmlNode? = null
        private set

    private val path = ArrayList<String>()
    private val strings = HashMap<String, String>()
    private val tree = ArrayList<XmlNode>()
    private val children = ArrayList<ArrayList<XmlNode>>()
    private val pending = StringBuilder()
    private var destination: OdpNames? = null

    // il titolo della slide che si sta saltando
    private var titleDepth = -1
    private val title = StringBuilder()

    fun read(input: InputStream) {
        try {
            input.use { Xml.read(it, this) }
        } catch (_: OdsStyles.Enough) {
        }
    }

    override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
        if (path.size > MAX_DEPTH) throw UnreadableException(tr(R.string.common_unreadable_way))
        if (tree.isNotEmpty()) {
            settle()
            push(localName, a)
        } else when (path.lastOrNull()) {
            "styles", "font-face-decls", "master-styles" -> build(common, localName, a)
            "automatic-styles" -> build(automatic, localName, a)
            "presentation" -> if (localName == "page") page(localName, a) else if (localName.endsWith("-decl")) build(declarations, localName, a)
            else -> if (titleDepth < 0 && pages.lastOrNull()?.title?.isEmpty() == true && a.getValue(PRESENTATION, "class") == "title" && a.getValue(PRESENTATION, "placeholder") != "true" && "notes" !in path) titleDepth = path.size
        }
        if (titleDepth >= 0 && localName in BREAKS) title.append(' ')
        path += localName
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (tree.isNotEmpty()) pending.append(ch, start, length)
        else if (titleDepth >= 0 && title.length < MAX_TITLE_TEXT) title.append(ch, start, length)
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        path.removeAt(path.size - 1)
        if (path.size == titleDepth) {
            pages.last().title = SlideLimits.title(title.toString())
            title.setLength(0)
            titleDepth = -1
        }
        if (tree.isEmpty()) return
        settle()
        val node = tree.removeAt(tree.size - 1)
        val own = children.removeAt(children.size - 1)
        own.trimToSize()
        node.children = own
        if (tree.isEmpty()) finished(node) else children.last() += node
    }

    private fun page(name: String, a: Attributes) {
        pages += OdpPage(a.getValue(DRAW, "name").orEmpty(), a.getValue(DRAW, "id") ?: a.getValue("xml:id"))
        if (wanted.isEmpty()) return
        if (pages.size - 1 > wanted.last) throw OdsStyles.Enough
        if (pages.size - 1 in wanted) build(null, name, a)
    }

    private fun build(into: OdpNames?, name: String, a: Attributes) {
        // rileggendo il file per le slide, gli stili ci sono già
        if (into != null && !wanted.isEmpty()) return
        destination = into
        push(name, a)
    }

    private fun push(name: String, a: Attributes) {
        // gli stessi valori tornano migliaia di volte: se ne tiene una copia sola
        fun one(s: String) = if (s.length > 40) s else strings.getOrPut(s) { s }
        tree += XmlNode(one(name), Array(a.length * 2) { one(if (it % 2 == 0) Xml.attributeName(a, it / 2) else a.getValue(it / 2)) })
        children.add(ArrayList(2))
    }

    private fun settle() {
        if (pending.isEmpty()) return
        val s = pending.toString()
        pending.setLength(0)
        val at = tree.last()
        at.text += s
        val last = children.last().lastOrNull()
        if (last == null) at.lead = s else last.tail = s
    }

    private fun finished(node: XmlNode) {
        destination?.add(node) ?: built.set(pages.size - 1, node)
        if (node.name == "master-page" && firstMaster == null) firstMaster = node
    }

    private companion object {
        const val PRESENTATION = "urn:oasis:names:tc:opendocument:xmlns:presentation:1.0"
        const val DRAW = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
        const val MAX_DEPTH = 1000
        const val MAX_TITLE_TEXT = 1000
        val BREAKS = setOf("p", "line-break", "s", "tab")
    }
}
