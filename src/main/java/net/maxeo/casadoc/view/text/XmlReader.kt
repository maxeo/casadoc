package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.text.TreeNode.Kind
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.File

/** XML come albero, coi nomi scritti come nel file. */
internal object XmlReader {
    fun open(source: File, file: TextFile): PageSource = open(source.content(), file)

    fun open(source: Content, file: TextFile): PageSource {
        if (file.size > Tree.MAX_BYTES) return TextSource(file, Languages.MARKUP, warnings = listOf(tr(R.string.text_too_large_for_tree)))
        return try {
            TreeSource(file, Languages.MARKUP, Tree(tree(source)), null)
        } catch (e: UnreadableException) {
            if (file.size == 0L) TextSource(file) else TextSource(file, Languages.MARKUP, warnings = listOf(why(e)))
        }
    }

    /** Che cosa non va nel file per cui [tree] ha lanciato [e]. */
    fun why(e: UnreadableException): String {
        val problem = e.cause as? SAXParseException
        return when {
            problem != null && problem.lineNumber > 0 -> tr(R.string.text_xml_bad_line, problem.lineNumber)
            problem != null -> tr(R.string.text_xml_bad)
            else -> tr(R.string.text_xml_too_complex)
        }
    }

    /** L'elemento principale, con dentro tutti gli altri. */
    fun tree(source: File): TreeNode = tree(source.content())

    fun tree(source: Content): TreeNode {
        val handler = Handler()
        source.stream().use { Xml.read(it, handler) }
        return handler.root!!
    }

    private class Handler : DefaultHandler() {
        private class Open(val name: String, val attributes: List<String>) {
            val children = ArrayList<TreeNode>(4)
        }

        var root: TreeNode? = null
        private val stack = ArrayList<Open>()
        private val text = StringBuilder()
        private val spaces = ArrayList<String>()
        private var total = 0L

        // un file piccolo può dichiarare entità che si moltiplicano fino a riempire la memoria
        private fun grow(by: Int) {
            total += by
            if (total > Tree.MAX_BYTES * 2) refuse()
        }

        private fun refuse(): Nothing = throw SAXException(UnreadableException("troppo"))

        override fun startPrefixMapping(prefix: String?, uri: String?) {
            spaces += if (prefix.isNullOrEmpty()) "xmlns" else "xmlns:$prefix"
            spaces += uri.orEmpty()
        }

        override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
            if (stack.size >= Tree.MAX_DEPTH) refuse()
            settle()
            val attributes = ArrayList<String>(spaces.size + a.length * 2)
            attributes += spaces
            spaces.clear()
            for (i in 0 until a.length) {
                attributes += a.getQName(i).ifEmpty { a.getLocalName(i) }
                attributes += a.getValue(i)
                grow(a.getValue(i).length)
            }
            stack += Open(qName.ifEmpty { localName }, attributes)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            grow(length)
            text.append(ch, start, length)
        }

        private fun settle() {
            val s = text.trim().toString()
            text.setLength(0)
            if (s.isNotEmpty()) stack.lastOrNull()?.children?.add(TreeNode(Kind.CONTENT, value = s))
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            settle()
            val o = stack.removeAt(stack.size - 1)
            val node = TreeNode(Kind.ELEMENT, o.name, children = o.children, attributes = o.attributes)
            if (stack.isEmpty()) root = node else stack.last().children += node
        }

        override fun fatalError(e: SAXParseException) = throw e
    }
}
