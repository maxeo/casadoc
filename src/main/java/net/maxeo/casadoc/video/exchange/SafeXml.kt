package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Gli XML scritti da altri, letti con dei tetti; e quelli scritti da noi. */
internal object SafeXml {
    const val MAX_ELEMENTS = 400_000
    const val MAX_DEPTH = 100
    private const val MAX_ATTRIBUTES = 200

    /** Come scrivono Final Cut Pro, Premiere e tutti gli altri: solo il nome, senza regole né indirizzi. Non può dire niente, quindi si salta. */
    private val BARE = Regex("""<!DOCTYPE\s+(xmeml|fcpxml)\s*>""")
    private val PROLOG = Regex("""\s*(<\?.*?\?>|<!--.*?-->)""", RegexOption.DOT_MATCHES_ALL)

    fun parse(data: ByteArray): XmlNode {
        val text = decode(data)
        var at = afterProlog(text, 0)
        BARE.matchAt(text, at)?.let { at = afterProlog(text, it.range.last + 1) }
        // ogni altro DOCTYPE, anche dopo quello, può portare entità e file esterni: non si guarda nemmeno
        if (text.startsWith("<!", at)) throw UnreadableException(tr(R.string.common_unreadable_way))
        return Tree().also { Xml.read(text.substring(at), it) }.root()
    }

    /** Dove finiscono dichiarazione, commenti e spazi che cominciano a [from]. */
    private fun afterProlog(text: String, from: Int): Int {
        var at = from
        while (true) at = PROLOG.matchAt(text, at)?.range?.last?.plus(1) ?: break
        while (at < text.length && text[at].isWhitespace()) at++
        return at
    }

    /** La codifica la dicono i primi byte o la prima riga; se non si dice è UTF-8. */
    private fun decode(data: ByteArray): String {
        fun at(i: Int) = data.getOrElse(i) { 1 }.toInt() and 255
        val (charset, skip) = when {
            at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> Charsets.UTF_8 to 3
            at(0) == 0xFF && at(1) == 0xFE -> Charsets.UTF_16LE to 2
            at(0) == 0xFE && at(1) == 0xFF -> Charsets.UTF_16BE to 2
            at(0) == '<'.code && at(1) == 0 -> Charsets.UTF_16LE to 0
            at(0) == 0 && at(1) == '<'.code -> Charsets.UTF_16BE to 0
            else -> {
                val head = String(data, 0, minOf(200, data.size), Charsets.ISO_8859_1)
                val latin = Regex("""<\?xml[^>]*encoding\s*=\s*["'](iso-8859-1|windows-1252|us-ascii)["']""", RegexOption.IGNORE_CASE).containsMatchIn(head)
                (if (latin) Charsets.ISO_8859_1 else Charsets.UTF_8) to 0
            }
        }
        return try {
            charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data, skip, data.size - skip)).let(CharBuffer::toString)
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw UnreadableException(tr(R.string.common_file_damaged), e)
        }
    }

    private class Tree : DefaultHandler() {
        private class Open(val node: XmlNode) {
            val children = ArrayList<XmlNode>(4)
            val text = StringBuilder()
        }

        private val stack = ArrayList<Open>()
        private var root: XmlNode? = null
        private var count = 0

        fun root() = root ?: throw UnreadableException(tr(R.string.common_file_damaged))

        override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
            if (stack.size >= MAX_DEPTH || a.length > MAX_ATTRIBUTES) throw SAXException(UnreadableException(tr(R.string.common_unreadable_way)))
            if (count >= MAX_ELEMENTS) throw SAXException(UnreadableException(tr(R.string.office_too_many_parts)))
            stack += Open(XmlNode(localName.ifEmpty { qName.substringAfter(':') }, Array(a.length * 2) { if (it % 2 == 0) Xml.attributeName(a, it / 2) else a.getValue(it / 2) }, count++))
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            stack.lastOrNull()?.text?.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val o = stack.removeAt(stack.size - 1)
            o.node.text = o.text.toString()
            if (o.children.isNotEmpty()) o.node.children = o.children
            val parent = stack.lastOrNull()
            if (parent == null) root = o.node else parent.children += o.node
        }

        // gli errori non finiscono sulla console
        override fun fatalError(e: SAXParseException) = throw e
    }

    /** Senza i caratteri che in XML non si possono scrivere, nemmeno come codice. */
    fun clean(text: String) = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            if (c == 9 || c == 10 || c == 13 || c in 0x20..0xD7FF || c in 0xE000..0xFFFD || c >= 0x10000) appendCodePoint(c)
            i += Character.charCount(c)
        }
    }

    /** Scrive un XML rientrato. */
    class Writer(root: String) {
        private val out = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE $root>\n")
        private var level = 0

        fun node(name: String, vararg attributes: Pair<String, Any?>, inside: (() -> Unit)? = null) {
            indent()
            out.append('<').append(name)
            for ((k, v) in attributes) if (v != null) out.append(' ').append(k).append("=\"").append(escape(v.toString())).append('"')
            if (inside == null) {
                out.append("/>\n")
                return
            }
            out.append(">\n")
            level++
            inside()
            level--
            indent()
            out.append("</").append(name).append(">\n")
        }

        fun text(name: String, value: Any, vararg attributes: Pair<String, Any?>) {
            indent()
            out.append('<').append(name)
            for ((k, v) in attributes) if (v != null) out.append(' ').append(k).append("=\"").append(escape(v.toString())).append('"')
            out.append('>').append(escape(value.toString())).append("</").append(name).append(">\n")
        }

        private fun indent() = repeat(level) { out.append("  ") }

        private fun escape(s: String) = buildString(s.length) {
            for (c in clean(s)) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\n' -> append("&#10;")
                '\r' -> append("&#13;")
                '\t' -> append("&#9;")
                else -> append(c)
            }
        }

        override fun toString() = out.toString()
    }
}

/** Un numero coi punti e senza esponenti, uguale in ogni lingua. */
internal fun plain(value: Double): String = java.math.BigDecimal(value).setScale(6, java.math.RoundingMode.HALF_EVEN).stripTrailingZeros().let { if (it.signum() == 0) "0" else it.toPlainString() }
