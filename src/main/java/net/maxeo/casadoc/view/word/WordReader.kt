package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.PackageImages
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.word.model.FontFace
import net.maxeo.casadoc.view.word.model.TextDocument
import java.io.File
import kotlin.experimental.xor

/**
 * Documenti Word (docx): pagine e colonne dalle sezioni, intestazioni, note, stili, elenchi, tabelle, immagini, grafici, caselle di testo.
 * Le revisioni si danno per accettate, i commenti non si mostrano.
 */
object WordReader {
    /** Una parte scritta male non deve far durare la lettura per sempre, né riempire la pagina. */
    const val MAX_BLOCKS = 20_000

    /** Con [marked] ogni paragrafo dice quale è nel file ([WordPage]). */
    fun open(file: File, name: String, marked: Boolean = false): PageSource = open(file.content(), name, marked)

    fun open(file: Content, name: String, marked: Boolean = false): PageSource {
        // questo resta aperto per le immagini; quello della lettura si chiude, e con lui l'XML
        val pack = OfficePackage.open(file)
        try {
            val images = PackageImages(pack)
            val read = OfficePackage.open(file).use { read(it, images) }
            return WordPage(read.document, read.warnings, { name ->
                read.charts[name]?.let { PageResource("image/svg+xml", it.toByteArray()) } ?: read.fonts[name]?.let { key -> font(pack, name, key) } ?: images.resource(name)
            }, pack, marked)
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }

    internal class Read(val document: TextDocument, val warnings: List<String>, val fonts: Map<String, String>, val charts: Map<String, String>)

    internal fun read(pack: OfficePackage, images: PackageImages, maxBlocks: Int = MAX_BLOCKS): Read {
        val main = pack.related("", "officeDocument") ?: "word/document.xml"
        // un blocco in più di quelli che si mostrano, così si sa che il documento continua; il resto non si tiene in memoria
        val cut = Xml.Cut("body", setOf("p", "tbl"), WRAPPERS, maxBlocks + 1)
        val body = pack.open(main)?.use { Xml.parse(it, cut) }?.takeIf { it.name == "document" }?.child("body") ?: throw UnreadableException(tr(R.string.office_not_word))
        val context = WordContext(pack, main, images, maxBlocks)
        val document = TextDocument((context.settings?.child("defaultTabStop").twips("val") ?: DEFAULT_TAB).coerceIn(4.0, 1000.0))
        PagesReader(context, document).read(body)
        document.endnotes += context.notes.endnotes
        return Read(document, context.warnings.toList(), embeddedFonts(pack, main, document), context.charts)
    }

    // i caratteri dentro il file: nome della voce e chiave con cui sono offuscati
    private fun embeddedFonts(pack: OfficePackage, main: String, document: TextDocument): Map<String, String> {
        val table = pack.related(main, "fontTable") ?: return emptyMap()
        val keys = HashMap<String, String>()
        for (font in pack.xml(table)?.children("font").orEmpty()) for (kind in FONT_KINDS) {
            val node = font.child("embed$kind") ?: continue
            val part = pack.relationship(table, node["r:id"])?.takeIf { !it.external && pack.has(it.target) }?.target ?: continue
            keys[part] = node["fontKey"].orEmpty().filter { it.isLetterOrDigit() }
            document.fonts += FontFace(font["name"] ?: continue, "Bold" in kind, "Italic" in kind, "res/$part")
        }
        return keys
    }

    private fun font(pack: OfficePackage, name: String, key: String): PageResource? {
        if (pack.size(name) > MAX_FONT) return null
        val bytes = pack.bytes(name) ?: return null
        val mask = key.chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.asReversed()
        // i primi 32 byte sono confusi con la chiave, letta al contrario
        if (mask.size == 16) for (i in 0 until minOf(32, bytes.size)) bytes[i] = bytes[i] xor mask[i % 16]
        return PageResource("font/ttf", bytes)
    }

    private val FONT_KINDS = listOf("Regular", "Bold", "Italic", "BoldItalic")
    private const val DEFAULT_TAB = 47.2
    private const val MAX_FONT = 30L shl 20
}
