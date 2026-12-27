package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.rtf.RtfReader
import net.maxeo.casadoc.view.text.TextReader
import net.maxeo.casadoc.view.text.WebReader
import net.maxeo.casadoc.view.word.WordPage
import net.maxeo.casadoc.view.word.WordReader
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.DocumentPage
import net.maxeo.casadoc.view.word.model.DocumentSection
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.TabStop
import net.maxeo.casadoc.view.word.model.TextDocument
import net.maxeo.casadoc.view.word.model.TextRun
import java.io.File

/**
 * Documenti Word di prima del 2007. Di quelli di prima del 1997 si legge solo il testo. Molti file con questo nome sono in realtà altro
 * (rtf, pagine web, docx): si guardano i primi byte e si passa il file al lettore giusto.
 */
object DocReader {
    private const val MAX_BLOCKS = 20_000
    private const val HEAD = 1024

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val head = file.head(HEAD)
        val start = String(head, Charsets.ISO_8859_1)
        val text = start.removePrefix("ï»¿").trimStart().lowercase()
        return when {
            start.startsWith("ÐÏ\u0011à") -> read(file, MAX_BLOCKS)
            RtfReader.isRtf(head) -> RtfReader.read(file, MAX_BLOCKS)
            start.startsWith("PK") -> WordReader.open(file, name)
            start.startsWith("Û¥") || start.startsWith("\u009B¥") -> throw UnreadableException(tr(R.string.office_word_too_old))
            // quel lettore riconosce gli archivi web dal nome
            text.startsWith("mime-version:") -> WebReader.open(file, "$name.mht")
            "<html" in text || text.startsWith("<!doctype html") -> WebReader.open(file, name)
            // un testo non ha zeri, se non quando è a due byte
            '\u0000' in start && !start.startsWith("ÿþ") && !start.startsWith("þÿ") -> throw DocFile.damaged()
            else -> TextReader.open(file, name)
        }
    }

    internal fun read(file: File, maxBlocks: Int): WordPage = read(file.content(), maxBlocks)

    internal fun read(file: Content, maxBlocks: Int): WordPage {
        val compound = CompoundFile.open(file)
        try {
            if (compound.exists("EncryptedPackage")) throw UnreadableException(tr(R.string.common_password_protected))
            val doc = DocFile(compound)
            if (doc.old) {
                val warnings = arrayListOf(tr(R.string.office_word_text_only))
                return WordPage(oldText(doc.main, maxBlocks, warnings), warnings, { null }, compound)
            }
            val pictures = DocPictures(compound)
            val parser = DocParser(doc, pictures, maxBlocks)
            parser.parse()
            return WordPage(parser.document, parser.warnings.toList(), pictures::resource, compound)
        } catch (e: IndexOutOfBoundsException) {
            compound.close()
            throw DocFile.damaged()
        } catch (e: Throwable) {
            compound.close()
            throw e
        }
    }

    /** Il testo di un documento di Word 6 o 95: sta tutto di seguito, a un byte per carattere, senza i formati. */
    private fun oldText(main: ByteArray, maxBlocks: Int, warnings: MutableList<String>): TextDocument {
        val from = main.i32(0x18).coerceIn(0, main.size)
        val length = main.i32(0x34).coerceIn(0, main.size - from)
        val blocks = ArrayList<Paragraph>()
        var inlines = ArrayList<Inline>()
        val text = StringBuilder()
        var codes = 0
        fun flush() {
            if (text.isNotEmpty()) inlines += TextRun(text.toString())
            text.setLength(0)
        }
        for (i in from until from + length) {
            val c = DocParser.LATIN[main[i].toInt() and 0xFF]
            when {
                c == '\u0013' -> codes++
                c == '\u0014' || c == '\u0015' -> if (codes > 0) codes--
                codes > 0 -> {}
                c >= ' ' -> text.append(c)
                c == '\r' -> {
                    flush()
                    if (blocks.size >= maxBlocks) {
                        warnings += tr(R.string.office_document_only_start)
                        break
                    }
                    blocks += Paragraph(inlines = inlines)
                    inlines = ArrayList()
                }
                c == '\t' || c == '\u0007' -> {
                    flush()
                    inlines += TabStop
                }
                c == '\u000B' || c == '\u000C' -> {
                    flush()
                    inlines += Break(if (c == '\u000B') Break.Kind.LINE else Break.Kind.PAGE)
                }
            }
        }
        flush()
        if (inlines.isNotEmpty()) blocks += Paragraph(inlines = inlines)
        return TextDocument().also { d -> d.pages += DocumentPage().also { it.sections += DocumentSection(blocks = blocks) } }
    }
}
