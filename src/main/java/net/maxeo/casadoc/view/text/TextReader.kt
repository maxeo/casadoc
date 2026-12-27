package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.view.PageSource
import java.io.File

/** Testi, dati e codice: riconosce la codifica e sceglie dal nome chi li mostra. */
object TextReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val text = TextFile(file)
        return when (val extension = FileTypes.extensionOf(name)) {
            "json", "json5", "jsonc", "jsonl", "ndjson", "webmanifest", "har", "geojson", "gltf" -> JsonReader.open(text, name, extension)
            "xml", "xsd", "xsl", "xslt", "plist", "rss", "atom", "opml", "wsdl", "svg" -> XmlReader.open(file, text)
            "md", "markdown" -> MarkdownReader.open(text)
            "log" -> LogSource(text)
            "srt", "vtt", "sub", "ass", "ssa", "lrc" -> SubtitleReader.open(text)
            "m3u", "m3u8", "pls" -> PlaylistReader.open(text)
            "pem", "crt", "cer", "key", "pub", "asc" -> CertificateReader.open(text) ?: CertificateReader.binary(file) ?: TextSource(text)
            else -> TextSource(text, Languages.of(name))
        }
    }
}
