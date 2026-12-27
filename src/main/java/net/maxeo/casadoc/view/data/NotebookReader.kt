package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.text.CodeLines
import net.maxeo.casadoc.view.text.HtmlSource
import net.maxeo.casadoc.view.text.Language
import net.maxeo.casadoc.view.text.Languages
import net.maxeo.casadoc.view.text.MarkdownHtml
import net.maxeo.casadoc.view.text.Painter
import net.maxeo.casadoc.view.text.TextFile
import net.maxeo.casadoc.view.text.WebPage
import java.io.File
import java.util.Base64

/** Quaderni Jupyter: testo, codice e quello che il codice ha stampato o disegnato. Il codice non si esegue. */
object NotebookReader {
    private const val MAX_BYTES = 40_000_000
    private const val MAX_OUTPUT = 100_000
    private const val CELLS = 30
    private val IMAGES = listOf("image/svg+xml", "image/png", "image/jpeg", "image/gif", "image/webp")
    private val COLORS = Regex("\u001B\\[[0-9;?]{0,30}[A-Za-z]")

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        if (file.size > MAX_BYTES) throw UnreadableException(tr(R.string.data_notebook_too_large))
        val book = try {
            Json.parse(TextFile(file).whole()) as? JsonObject
        } catch (e: JsonException) {
            null
        }
        // la versione 3 teneva le celle dentro un foglio
        val cells = ((book?.get("cells") ?: (book?.get("worksheets").items().firstOrNull() as? JsonObject)?.get("cells")) as? JsonArray)?.items?.filterIsInstance<JsonObject>()
            ?: throw UnreadableException(tr(R.string.data_notebook_damaged))
        val about = book?.get("metadata") as? JsonObject
        val language = listOf("language_info" to "name", "kernelspec" to "language").firstNotNullOfOrNull { (a, b) -> (about?.get(a) as? JsonObject)?.get(b).text } ?: "python"
        val pages = cells.chunked(CELLS).ifEmpty { listOf(emptyList()) }
        return HtmlSource(pages.size, resources = { resource(cells, it) }) { part ->
            if (cells.isEmpty()) "<p class=\"note\">${tr(R.string.data_notebook_empty)}</p>"
            else pages[part].withIndex().joinToString("") { (i, c) -> cell(c, part * CELLS + i, Languages.named(language)) }
        }
    }

    private fun JsonValue?.items() = (this as? JsonArray)?.items.orEmpty()

    // un testo può essere scritto intero o a righe
    private fun JsonValue?.joined(): String = text ?: items().joinToString("") { it.text.orEmpty() }

    private fun cell(c: JsonObject, index: Int, language: Language?): String {
        val source = (c["source"] ?: c["input"]).joined()
        return when (c["cell_type"].text) {
            "markdown" -> MarkdownHtml(source).html()
            "heading" -> MarkdownHtml("#".repeat(((c["level"] as? JsonNumber)?.raw?.toIntOrNull() ?: 1).coerceIn(1, 6)) + " " + source).html()
            "code" -> {
                val count = ((c["execution_count"] ?: c["prompt_number"]) as? JsonNumber)?.raw.orEmpty()
                val outputs = c["outputs"].items().withIndex().joinToString("") { (n, o) -> (o as? JsonObject)?.let { output(it, "$index-$n") }.orEmpty() }
                "<section class=\"cell\"><small>[${Html.text(count.ifEmpty { " " })}]</small><div class=\"box\">${lines(source, language)}</div>$outputs</section>"
            }
            else -> "<div class=\"box\">${lines(source, null)}</div>"
        }
    }

    private fun lines(s: String, language: Language?) = CodeLines(0).also { Painter(it).paint(s, language) }.html()

    private fun output(o: JsonObject, id: String): String {
        val data = data(o)
        return when {
            o["output_type"].text == "stream" -> plain(o["text"].joined(), if ((o["name"] ?: o["stream"]).text == "stderr") "err" else "")
            o["output_type"].text.let { it == "error" || it == "pyerr" } ->
                plain(o["traceback"].items().joinToString("\n") { it.text.orEmpty() }.ifEmpty { "${o["ename"].text}: ${o["evalue"].text}" }, "err")
            IMAGES.any { data[it] != null } -> "<img src=\"res/$id.img\" alt=\"${tr(R.string.data_notebook_image)}\">"
            data["text/html"] != null -> WebPage.frame("res/$id.html")
            data["text/markdown"] != null -> MarkdownHtml(data["text/markdown"].joined()).html()
            else -> plain((data["text/plain"] ?: data["text/latex"]).joined(), "")
        }
    }

    // nella versione 3 i dati stanno nell'uscita stessa, con nomi corti
    private fun data(o: JsonObject): JsonObject = o["data"] as? JsonObject
        ?: JsonObject("image/svg+xml" to o["svg"], "image/png" to o["png"], "image/jpeg" to o["jpeg"], "text/html" to o["html"], "text/plain" to o["text"])

    private fun plain(s: String, kind: String): String {
        if (s.isBlank()) return ""
        val clean = COLORS.replace(s.take(MAX_OUTPUT), "").trimEnd()
        return "<pre class=\"out $kind\">${Html.text(clean)}${if (s.length > MAX_OUTPUT) "\n… ${tr(R.string.data_notebook_output_cut)}" else ""}</pre>"
    }

    private fun resource(cells: List<JsonObject>, name: String): PageResource? {
        val (cell, output) = name.substringBefore('.').split('-').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return null
        val data = data(cells.getOrNull(cell)?.get("outputs").items().getOrNull(output) as? JsonObject ?: return null)
        if (name.endsWith(".html")) return data["text/html"]?.let { PageResource("text/html", WebPage.prepare(TABLES + it.joined()).toByteArray()) }
        val type = IMAGES.firstOrNull { data[it] != null } ?: return null
        val value = data[type].joined()
        return PageResource(type, if (type == "image/svg+xml") value.toByteArray() else try {
            Base64.getMimeDecoder().decode(value)
        } catch (e: IllegalArgumentException) {
            return null
        })
    }

    // le tabelle di pandas, come le mostra Jupyter
    private const val TABLES = "<!doctype html><style>body{margin:0;font:13px sans-serif}table{border-collapse:collapse}th,td{padding:4px 8px;text-align:right}tbody tr:nth-child(odd){background:#f5f5f5}</style>"
}
