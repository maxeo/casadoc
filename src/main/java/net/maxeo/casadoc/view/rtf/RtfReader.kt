package net.maxeo.casadoc.view.rtf

import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.legacy.DocReader
import net.maxeo.casadoc.view.word.WordPage
import java.io.File

/** Documenti RTF: caratteri e colori, paragrafi, elenchi, tabelle, immagini, forme, note, intestazioni e sezioni. */
object RtfReader {
    private const val MAX_BLOCKS = 20_000

    fun open(file: File, name: String): PageSource {
        val head = file.inputStream().use { s -> ByteArray(64).let { b -> b.copyOf(maxOf(0, s.read(b))) } }
        // con questo nome ci sono anche documenti Word di altri formati
        if (!isRtf(head)) return DocReader.open(file, name)
        return read(file, MAX_BLOCKS)
    }

    /** Se un file che comincia con [head] è un RTF. */
    fun isRtf(head: ByteArray): Boolean = String(head, Charsets.ISO_8859_1).removePrefix("ï»¿").trimStart().startsWith("{\\rt")

    internal fun read(file: File, maxBlocks: Int): WordPage {
        val pictures = RtfPictures(file)
        val parser = file.inputStream().buffered(1 shl 16).use { RtfParser(RtfTokens(it), pictures, maxBlocks).also(RtfParser::parse) }
        return WordPage(parser.document, parser.warnings.toList(), pictures::resource)
    }
}
