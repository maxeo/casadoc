package net.maxeo.casadoc.cloud.http

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXNotRecognizedException
import org.xml.sax.SAXNotSupportedException
import org.xml.sax.ext.DefaultHandler2
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/** Un elemento della risposta di un server. I nomi sono senza prefisso. */
internal class RemoteNode(val name: String) {
    val children = ArrayList<RemoteNode>(2)
    val content = StringBuilder()
    val text get() = content.toString().trim()

    fun child(name: String) = children.firstOrNull { it.name == name }

    fun text(name: String) = child(name)?.text
}

/**
 * Le risposte XML di WebDAV e S3. Il server non è fidato: niente DOCTYPE (quindi niente entità, interne o esterne), e profondità, numero di
 * elementi e testo, di ognuno e di tutti insieme, hanno un limite.
 */
internal object RemoteXml {
    private const val MAX_DEPTH = 40
    private const val MAX_NODES = 60_000
    private const val MAX_TEXT = 100_000

    /** Il testo di tutta la risposta: una base, più quello che serve a ogni voce, e mai più di [MAX_ALL]. */
    private const val MIN_ALL = 8L shl 20
    private const val PER_ITEM = 1000L
    private const val MAX_ALL = 64L shl 20
    private val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }

    /** Legge tutto; gli elementi [each] passano da [item] appena chiusi e non restano in memoria. */
    fun read(input: InputStream, each: Set<String> = emptySet(), item: (RemoteNode) -> Unit = {}): RemoteNode {
        val handler = Handler(each, item)
        val reader = synchronized(factory) { factory.newSAXParser() }.xmlReader
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.entityResolver = handler
        try {
            reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        } catch (_: SAXNotRecognizedException) {
        } catch (_: SAXNotSupportedException) {
        }
        try {
            reader.parse(InputSource(input))
        } catch (e: SAXException) {
            throw e.exception as? RemoteException ?: RemoteException(RemoteProblem.BROKEN, "XML non valido", e)
        }
        return handler.root ?: throw RemoteException(RemoteProblem.BROKEN, "XML vuoto")
    }

    private class Handler(private val each: Set<String>, private val item: (RemoteNode) -> Unit) : DefaultHandler2() {
        private val stack = ArrayList<RemoteNode>()
        private var nodes = 0
        private var items = 0
        private var all = 0L
        var root: RemoteNode? = null

        private fun refuse(why: String): Nothing = throw SAXException(RemoteException(RemoteProblem.BROKEN, why))

        override fun startDTD(name: String?, publicId: String?, systemId: String?) = refuse("XML con DOCTYPE")

        override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?) = InputSource(StringReader(""))

        override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
            if (stack.size >= MAX_DEPTH || ++nodes > MAX_NODES) refuse("XML enorme")
            val node = RemoteNode(localName.ifEmpty { qName.substringAfter(':') })
            stack.lastOrNull()?.children?.add(node)
            stack += node
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            val at = stack.lastOrNull()?.content ?: return
            if (at.length + length > MAX_TEXT) refuse("valore enorme")
            all += length
            if (all > minOf(MIN_ALL + PER_ITEM * items, MAX_ALL)) refuse("risposta enorme")
            at.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val node = stack.removeAt(stack.size - 1)
            if (stack.isEmpty()) root = node
            if (node.name !in each || stack.isEmpty()) return
            stack.last().children.removeAt(stack.last().children.size - 1)
            // il conto riparte: a limitare le voci è chi le riceve
            nodes = stack.size
            items++
            try {
                item(node)
            } catch (e: RemoteException) {
                throw SAXException(e)
            }
        }
    }
}
