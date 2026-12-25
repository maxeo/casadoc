package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.view.PageSource
import java.io.File

/** Scrive un file di prova, lo passa a [use] e lo cancella. */
internal fun <T> withFile(name: String, bytes: ByteArray, use: (File) -> T): T {
    val folder = File.createTempFile("casadoc", "").apply { delete(); mkdirs() }
    try {
        return use(File(folder, name).apply { writeBytes(bytes) })
    } finally {
        folder.deleteRecursively()
    }
}

internal fun <T> withText(name: String, text: String, use: (PageSource) -> T): T = withFile(name, text.toByteArray()) { f -> TextReader.open(f, name).use(use) }

internal fun PageSource.all() = info.parts.indices.joinToString("") { html(it) }

/** Il testo che si legge in un pezzo di HTML scritto da noi. */
internal fun plain(html: String) = html.replace(Regex("<br></span>|</span>(?=<span|</pre>)"), "\n").replace(Regex("<[^>]*>"), "").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
