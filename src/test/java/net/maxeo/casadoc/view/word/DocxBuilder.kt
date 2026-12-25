package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.PackageImages
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.TextDocument
import net.maxeo.casadoc.view.word.model.TextRun
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Costruisce i docx delle prove: si scrive solo l'XML che conta, il resto del pacchetto lo mette lei. */
class DocxBuilder(private val body: String, private val page: String = LETTER) {
    private val parts = LinkedHashMap<String, ByteArray>()
    private val relations = StringBuilder()

    fun part(type: String, content: String, id: String = "rId_$type", name: String = "$type.xml") = apply {
        val tag = ROOTS[type] ?: type
        parts["word/$name"] = "<w:$tag $NAMESPACES>$content</w:$tag>".toByteArray()
        relate(id, type, name)
    }

    fun file(type: String, name: String, bytes: ByteArray, id: String) = apply {
        parts["word/$name"] = bytes
        relate(id, type, name)
    }

    fun link(id: String, address: String) = apply { relations.append("<Relationship Id=\"$id\" Type=\"$TYPES/hyperlink\" Target=\"$address\" TargetMode=\"External\"/>") }

    private fun relate(id: String, type: String, name: String) {
        relations.append("<Relationship Id=\"$id\" Type=\"$TYPES/$type\" Target=\"$name\"/>")
    }

    fun save(): File {
        val file = File.createTempFile("prova", ".docx").apply { deleteOnExit() }
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            put("[Content_Types].xml", "<Types><Default Extension=\"xml\" ContentType=\"application/xml\"/></Types>".toByteArray())
            put("_rels/.rels", "<Relationships><Relationship Id=\"r\" Type=\"$TYPES/officeDocument\" Target=\"word/document.xml\"/></Relationships>".toByteArray())
            put("word/document.xml", "<w:document $NAMESPACES><w:body>$body$page</w:body></w:document>".toByteArray())
            put("word/_rels/document.xml.rels", "<Relationships>$relations</Relationships>".toByteArray())
            for ((name, bytes) in parts) put(name, bytes)
        }
        return file
    }

    internal fun result(maxBlocks: Int = WordReader.MAX_BLOCKS): WordReader.Read = OfficePackage.open(save()).use { WordReader.read(it, PackageImages(it), maxBlocks) }

    fun read(): TextDocument = result().document

    fun html(): String = WordReader.open(save(), "prova.docx").use { it.html(0) }

    companion object {
        private const val TYPES = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        private const val NAMESPACES = "xmlns:w=\"w\" xmlns:r=\"$TYPES\" xmlns:wp=\"wp\" xmlns:a=\"a\" xmlns:pic=\"pic\" xmlns:wps=\"wps\" xmlns:wpg=\"wpg\" xmlns:mc=\"mc\" xmlns:v=\"v\" xmlns:o=\"o\" xmlns:w10=\"w10\" xmlns:m=\"m\""
        private val ROOTS = mapOf("header" to "hdr", "footer" to "ftr", "fontTable" to "fonts")

        const val LETTER = "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\"/></w:sectPr>"

        fun paragraph(text: String, properties: String = "", run: String = "") =
            "<w:p><w:pPr>$properties</w:pPr><w:r><w:rPr>$run</w:rPr><w:t xml:space=\"preserve\">$text</w:t></w:r></w:p>"

        fun cell(text: String, properties: String = "") = "<w:tc><w:tcPr>$properties</w:tcPr>${paragraph(text)}</w:tc>"

        fun section(inner: String = "") = "<w:p><w:pPr><w:sectPr>$inner<w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\"/></w:sectPr></w:pPr></w:p>"

        fun field(code: String, result: String) = "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\"> $code </w:instrText></w:r>" +
            "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>$result</w:t></w:r><w:r><w:fldChar w:fldCharType=\"end\"/></w:r>"
    }
}

/** I paragrafi del corpo, sezione dopo sezione. */
val TextDocument.paragraphs: List<Paragraph> get() = pages.flatMap { it.sections }.flatMap { it.blocks }.filterIsInstance<Paragraph>()

val Paragraph.runs: List<TextRun> get() = inlines.filterIsInstance<TextRun>()
val Paragraph.text: String get() = runs.joinToString("") { it.text }

inline fun <reified T : Inline> Paragraph.only(): T = inlines.filterIsInstance<T>().single()
