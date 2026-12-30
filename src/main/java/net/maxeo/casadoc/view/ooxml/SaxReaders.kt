package net.maxeo.casadoc.view.ooxml

import org.xml.sax.XMLReader
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.SAXParserFactory

/**
 * I lettori XML di tutta l'app. Quello di Android tiene un riferimento nativo per ogni nome diverso che trova, e lo rende solo quando il garbage collector passa a
 * prenderlo; in tutto ce ne stanno 51.200, e finiti quelli l'app si chiude. Con centinaia di letture di fila (le diapositive di una presentazione, i documenti da
 * indicizzare) da solo può passare troppo tardi: ogni [EVERY] lo si chiama.
 */
internal object SaxReaders {
    private const val EVERY = 100

    private val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
    private val made = AtomicInteger()

    fun next(): XMLReader {
        if (made.incrementAndGet() % EVERY == 0) Runtime.getRuntime().gc()
        return synchronized(factory) { factory.newSAXParser() }.xmlReader
    }
}
