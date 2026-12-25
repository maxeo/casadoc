package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.Area
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.DocumentPage
import net.maxeo.casadoc.view.word.model.Note
import net.maxeo.casadoc.view.word.model.Pictures
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/** Le immagini e i caratteri di un documento, chiesti dalla pagina per nome. Nei `.fodt` stanno dentro l'XML, scritti in base64. */
internal class OdtFiles(private val pack: OfficePackage?) {
    private val inside = ArrayList<String>()

    /** L'indirizzo di un'immagine; null se è fuori dal documento o manca. */
    fun image(node: XmlNode): String? {
        node.child("binary-data")?.text?.takeIf { it.isNotBlank() }?.let {
            inside += it
            return "res/$INSIDE${inside.size - 1}"
        }
        return address(node["href"])
    }

    fun address(href: String?): String? {
        val name = name(href ?: return null)
        // gli oggetti hanno accanto un'anteprima che può essere in un formato che si vede solo in LibreOffice
        return if (pack?.has(name) == true && !name.endsWith(".svm")) "res/" + name.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } else null
    }

    fun resource(name: String): PageResource? {
        if (name.startsWith(INSIDE)) return inside.getOrNull(name.drop(INSIDE.length).toIntOrNull() ?: -1)?.let { Pictures.resource(Base64.getMimeDecoder().decode(it)) }
        if (pack == null || pack.size(name) > Pictures.MAX_BYTES || !pack.has(name)) return null
        val extension = name.substringAfterLast('.').lowercase()
        if (extension == "ttf" || extension == "otf") return pack.bytes(name)?.let { PageResource("font/$extension", it) }
        return pack.bytes(name)?.let(Pictures::resource)
    }

    private fun name(href: String): String {
        val plain = try {
            URLDecoder.decode(href.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            href
        }
        return if (pack?.has(href) == true) href else OfficePackage.resolve("", plain)
    }

    private companion object {
        const val INSIDE = "inside-"
    }
}

/** Quello che i pezzi del lettore hanno in comune mentre leggono: dove si è nella pagina, note, limiti e avvisi. */
internal class OdtContext(val files: OdtFiles, private val maxBlocks: Int) {
    val warnings = LinkedHashSet<String>()
    var area = Area(DocumentPage())
    val footnotes = ArrayList<Note>()
    val endnotes = ArrayList<Note>()

    /** I segnalibri trovati fra un paragrafo e l'altro: vanno al prossimo. */
    val bookmarks = ArrayList<String>()

    /** Quante tabelle, caselle e note ci sono attorno a quello che si sta leggendo. */
    private var depth = 0
    private var count = 0
    var limitReached = false
        private set

    /** Conta un paragrafo o una tabella; falso quando sono troppi. */
    fun countBlock(): Boolean {
        if (count >= maxBlocks) {
            if (!limitReached) warnings += tr(R.string.office_document_too_long, Formats.number(maxBlocks.toLong()))
            limitReached = true
        }
        count++
        return !limitReached
    }

    /** Legge quello che sta dentro una cella, una casella o una nota larga [width]. */
    fun inside(width: Double, read: () -> List<Block>): List<Block> {
        if (depth >= MAX_DEPTH) {
            warnings += tr(R.string.office_nested_parts_not_shown)
            return emptyList()
        }
        val old = area
        area = area.inside().copy(columnWidth = maxOf(24.0, width))
        depth++
        try {
            return read()
        } finally {
            depth--
            area = old
        }
    }

    private companion object {
        const val MAX_DEPTH = 10
    }
}
