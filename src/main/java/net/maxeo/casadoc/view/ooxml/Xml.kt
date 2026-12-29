package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/** Un elemento XML. I nomi sono quelli locali, senza prefisso: nei formati che leggiamo non si confondono mai. */
class XmlNode(val name: String, private val attributes: Array<String>, /** Quale elemento è nel file, contando da zero quelli che si aprono. */ val order: Int = -1) {
    /** Gli elementi dentro, in ordine. */
    var children: List<XmlNode> = emptyList()
        internal set

    /** Il testo scritto direttamente qui, senza quello degli elementi dentro. */
    var text: String = ""
        internal set

    /** Il testo che sta subito dopo la chiusura di questo elemento, dentro il padre: serve dove testo ed elementi si mescolano. */
    var tail: String = ""
        internal set

    /** Il testo prima del primo elemento dentro. */
    var lead: String = ""
        internal set

    /** Un attributo dal nome locale (`val`), o col prefisso per quelli delle relazioni (`r:id`, `r:embed`); null se manca. */
    operator fun get(attribute: String): String? {
        var i = 0
        while (i < attributes.size) {
            if (attributes[i] == attribute) return attributes[i + 1]
            i += 2
        }
        return null
    }

    val attributeNames: List<String> get() = attributes.filterIndexed { i, _ -> i % 2 == 0 }

    fun child(name: String): XmlNode? = children.firstOrNull { it.name == name }

    fun children(name: String): List<XmlNode> = children.filter { it.name == name }

    /** Scende lungo i nomi dati. */
    fun path(vararg names: String): XmlNode? = names.fold(this as XmlNode?) { at, name -> at?.child(name) }

    /** Tutti gli elementi dentro, a ogni profondità, nell'ordine del file. */
    fun descendants(): Sequence<XmlNode> = sequence {
        for (c in children) {
            yield(c)
            yieldAll(c.descendants())
        }
    }

    fun long(attribute: String): Long? = get(attribute)?.trim()?.toLongOrNull()

    fun double(attribute: String): Double? = get(attribute)?.trim()?.toDoubleOrNull()

    /** Un attributo sì/no di OOXML; null se manca. */
    fun bool(attribute: String): Boolean? = get(attribute)?.let { it == "1" || it.equals("true", true) || it.equals("on", true) }
}

object Xml {
    private const val RELATIONSHIPS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val STRICT_RELATIONSHIPS = "http://purl.oclc.org/ooxml/officeDocument/relationships"
    private const val MAX_DEPTH = 1500

    private val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }

    /** Legge un XML man mano, senza tenerlo in memoria: per i fogli grandi. Entità e file esterni non si caricano mai. */
    fun read(input: InputStream, handler: DefaultHandler) = BufferedInputStream(input).let { read(InputSource(it), Doctype.allows(it), handler) }

    fun read(text: String, handler: DefaultHandler) = read(InputSource(StringReader(text)), Doctype.allows(text), handler)

    private fun read(source: InputSource, good: Boolean, handler: DefaultHandler) {
        if (!good) throw UnreadableException(tr(R.string.common_file_damaged))
        val reader = synchronized(factory) { factory.newSAXParser() }.xmlReader
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        try {
            reader.parse(source)
        } catch (e: SAXException) {
            (e.exception as? UnreadableException)?.let { throw it }
            throw UnreadableException(tr(R.string.common_file_damaged), e)
        }
    }

    fun parse(input: InputStream): XmlNode = Tree().also { read(input, it) }.root()

    fun parse(text: String): XmlNode = Tree().also { read(text, it) }.root()

    /** Come [parse], ma di quello che segue il [cut] in memoria non resta niente: per i documenti che non si mostrano interi. */
    fun parse(input: InputStream, cut: Cut): XmlNode = Tree(cut).also { read(input, it) }.root()

    /**
     * Sotto l'elemento [under] della radice, anche dentro i [wrappers], si tiene tutto fino al [max]esimo elemento di [blocks]. Dopo restano
     * solo i `sectPr` diretti e il primo paragrafo che chiude una sezione, che dà il formato della pagina a quello che si vede.
     */
    class Cut(val under: String, val blocks: Set<String>, val wrappers: Set<String>, val max: Int)

    /** Il nome di un attributo come lo vuole [XmlNode.get]. */
    fun attributeName(a: Attributes, i: Int): String {
        val local = a.getLocalName(i).ifEmpty { a.getQName(i).substringAfter(':') }
        return if (a.getURI(i) == RELATIONSHIPS || a.getURI(i) == STRICT_RELATIONSHIPS) "r:$local" else local
    }

    private class Tree(private val cut: Cut? = null) : DefaultHandler() {
        /** [holds]: i suoi elementi si contano e, oltre il [cut], si buttano. */
        private class Open(val node: XmlNode, val holds: Boolean) {
            val children = ArrayList<XmlNode>(4)
            val own = StringBuilder()
            var pending = StringBuilder()
        }

        private val stack = ArrayList<Open>()
        private var root: XmlNode? = null
        private var count = 0
        private var blocks = 0
        private var sectionClosed = false

        fun root() = root ?: throw UnreadableException(tr(R.string.common_file_damaged))

        override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
            if (stack.size > MAX_DEPTH) throw SAXException(UnreadableException(tr(R.string.common_unreadable_way)))
            stack.lastOrNull()?.let(::settle)
            val name = localName.ifEmpty { qName.substringAfter(':') }
            val holds = cut != null && (stack.size == 1 && name == cut.under || stack.lastOrNull()?.holds == true && name in cut.wrappers)
            stack += Open(XmlNode(name, Array(a.length * 2) { if (it % 2 == 0) attributeName(a, it / 2) else a.getValue(it / 2) }, count++), holds)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            stack.lastOrNull()?.pending?.append(ch, start, length)
        }

        // il testo raccolto fin qui va dopo l'ultimo figlio, o in testa
        private fun settle(o: Open) {
            if (o.pending.isEmpty()) return
            val s = o.pending.toString()
            o.own.append(s)
            val last = o.children.lastOrNull()
            if (last == null) o.node.lead = s else last.tail = s
            o.pending = StringBuilder()
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val o = stack.removeAt(stack.size - 1)
            settle(o)
            o.node.text = o.own.toString()
            o.node.children = if (o.children.isEmpty()) emptyList() else o.children
            val parent = stack.lastOrNull()
            if (parent == null) root = o.node else if (!parent.holds || keeps(o.node)) parent.children += o.node
        }

        private fun keeps(node: XmlNode): Boolean {
            val cut = cut!!
            if (blocks < cut.max) {
                if (node.name in cut.blocks) blocks++
                return true
            }
            if (node.name == "sectPr") return true
            if (node.name in cut.wrappers) return node.children.isNotEmpty()
            if (sectionClosed || node.name != "p" || node.path("pPr", "sectPr") == null) return false
            sectionClosed = true
            return true
        }
    }
}
