package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.WordPage
import net.maxeo.casadoc.view.word.model.FontFace
import net.maxeo.casadoc.view.word.model.TextDocument
import java.io.File

/**
 * Testi OpenDocument (odt, ott e, tutti in un file XML, fodt): stili, pagine e colonne, intestazioni, note, elenchi, tabelle, immagini,
 * cornici. Le revisioni si danno per accettate, i commenti non si mostrano.
 */
object OdtReader {
    private const val MAX_BLOCKS = 20_000
    private const val MAX_FLAT = 40L shl 20

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        if (isFlat(file)) {
            if (file.size > MAX_FLAT) throw UnreadableException(tr(R.string.common_file_too_large_here))
            val root = file.stream().buffered().use(Xml::parse)
            val files = OdtFiles(null)
            val context = OdtContext(files, MAX_BLOCKS)
            return WordPage(read(root, root, context), context.warnings.toList(), files::resource)
        }
        // questo resta aperto per le immagini; quello della lettura si chiude, e con lui l'XML
        val pack = OfficePackage.open(file)
        try {
            val files = OdtFiles(pack)
            val context = OdtContext(files, MAX_BLOCKS)
            val document = OfficePackage.open(file).use { read ->
                if (read.xml("META-INF/manifest.xml")?.descendants()?.any { it.name == "encryption-data" } == true) throw UnreadableException(tr(R.string.common_password_protected))
                read(read.xml("content.xml") ?: throw damaged(), read.xml("styles.xml"), context)
            }
            return WordPage(document, context.warnings.toList(), files::resource, pack)
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }

    private fun read(content: XmlNode, common: XmlNode?, context: OdtContext): TextDocument {
        val body = content.child("body")
        val text = body?.child("text") ?: throw if (body == null) damaged() else UnreadableException(tr(R.string.office_not_text_document))
        val styles = OdfStyles(common, content)
        val tab = OdfStyles.pixels(styles.property(styles.chain("paragraph", null), "paragraph-properties", "tab-stop-distance"))
        val document = TextDocument((tab ?: 47.2).coerceIn(4.0, 1000.0))
        OdtPages(context, styles, common, document).read(text)
        document.endnotes += context.endnotes
        for (root in listOfNotNull(common, content).distinct()) fonts(root, context.files, document)
        return document
    }

    // i caratteri che il documento porta con sé
    private fun fonts(root: XmlNode, files: OdtFiles, document: TextDocument) {
        for (face in root.child("font-face-decls")?.children("font-face").orEmpty()) for (source in face.child("font-face-src")?.children("font-face-uri").orEmpty()) {
            val name = (face["font-family"] ?: face["name"])?.trim('\'', '"') ?: continue
            document.fonts += FontFace(name, source["font-weight"] == "bold", source["font-style"] == "italic", files.address(source["href"]) ?: continue)
        }
    }

    private fun isFlat(file: Content): Boolean {
        val head = file.head(64)
        return String(head, Charsets.ISO_8859_1).removePrefix("ï»¿").trimStart().startsWith("<")
    }

    private fun damaged() = UnreadableException(tr(R.string.office_not_opendocument))
}
