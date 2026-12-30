package net.maxeo.casadoc.view

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.zip.ZipException

/** La risposta a una richiesta della pagina. */
class Answer(val status: Int, val type: String, val bytes: ByteArray, val headers: Map<String, String> = emptyMap())

/**
 * Risponde alla pagina del visore: `open` legge il file, poi `part/N`, `res/nome`, `search` per i testi lunghi e, per i fogli, `sheet`, `window`, `find`, `goto`, `locate`;
 * `texts.js` sono i testi dei moduli ([PageTexts]). Il resto sono i file di assets/viewer, letti da [asset]. Lo usano la WebView dell'app e l'anteprima sul PC (PreviewTest).
 */
class PageServer(private val open: () -> PageSource, private val asset: (String) -> ByteArray?) : Closeable {
    private var source: PageSource? = null
    @Volatile private var closed = false

    @Synchronized fun answer(path: String, query: Map<String, String> = emptyMap()): Answer = try {
        when {
            closed || ".." in path -> missing()
            path == "open" -> json(opened())
            path.startsWith("part/") -> Answer(200, "text/html", source!!.html(path.removePrefix("part/").toInt()).toByteArray(), NOTHING)
            path.startsWith("res/") -> source?.resource(path.removePrefix("res/"))?.let { Answer(200, it.type, it.bytes, FOREIGN) } ?: missing()
            path == "search" -> json(found((source as Searchable).search(query["text"].orEmpty(), query["from"]?.toInt() ?: 0)))
            path == "sheet" -> json(box(sheet().select(query.getValue("index").toInt())))
            path == "window" -> sheet().window(view(query), query["range"].orEmpty())
                ?.let { json(JsonObject("range" to JsonText(it.range), "html" to JsonText(it.html))) } ?: Answer(200, "application/json", "null".toByteArray())
            path == "find" -> json(JsonNumber(sheet().find(query["text"].orEmpty()).toLong()))
            path == "elsewhere" -> json(elsewhere(sheet().elsewhere(query["text"].orEmpty())))
            path == "goto" -> json(box(sheet().goTo(query.getValue("hit").toInt())))
            path == "locate" -> sheet().locate(query["reference"].orEmpty())?.let { json(box(it.box).with("cell", JsonText(it.name))) } ?: Answer(200, "application/json", "null".toByteArray())
            path == "texts.js" -> Answer(200, "text/javascript", PageTexts.script().toByteArray(), mapOf("Cache-Control" to "no-store"))
            else -> asset(path)?.let { Answer(200, mime(path), it) } ?: missing()
        }
    } catch (e: Exception) {
        failed(e)
    } catch (e: OutOfMemoryError) {
        source = null
        json(JsonObject("error" to JsonText(tr(R.string.common_file_too_large))))
    } catch (e: StackOverflowError) {
        failed(e)
    }

    /** Scrive un allegato del file aperto in [target]. */
    @Synchronized fun extract(index: Int, target: File) = source!!.extract(index, target)

    /** Mette al posto del file aperto quello che dà [next], per esempio dopo una modifica: la pagina poi richiede quello che mostra. */
    @Synchronized fun replace(next: () -> PageSource) {
        if (closed) return
        val old = source
        source = next()
        old?.close()
    }

    /** Aspetta la lettura in corso; quelle in coda non cominciano più. */
    override fun close() {
        closed = true
        synchronized(this) {
            source?.close()
            source = null
        }
    }

    private fun opened(): JsonObject {
        val info = (source ?: open().also { source = it }).info
        return JsonObject(
            "layout" to JsonText(info.layout.name.lowercase()),
            "style" to JsonText(info.style),
            "script" to JsonBool(info.script),
            "locate" to JsonBool(info.locate),
            "searchable" to JsonBool(info.searchable),
            "ownReading" to JsonBool(info.ownReading),
            "width" to number(info.width),
            "height" to number(info.height),
            "parts" to JsonArray(info.parts.map(::JsonText)),
            "warnings" to JsonArray(info.warnings.map(::JsonText)),
            "attachments" to JsonArray(info.attachments.map { JsonObject("name" to JsonText(it.name), "size" to JsonNumber(it.size)) }),
        )
    }

    private fun sheet() = source as SheetSource

    private fun found(step: SearchStep) = JsonObject(
        "hits" to JsonArray(step.hits.map { h -> JsonArray(listOf(h.part, h.line, h.column, h.length).map { JsonNumber(it.toLong()) }) }),
        "next" to JsonNumber(step.next.toLong()),
    )

    private fun elsewhere(e: Elsewhere) = JsonObject(
        "found" to JsonArray(e.found.map { (sheet, count) -> JsonArray(listOf(sheet, count).map { JsonNumber(it.toLong()) }) }),
        "done" to JsonBool(e.done),
        "failed" to JsonBool(e.failed),
    )

    private fun view(q: Map<String, String>) = Box(q.getValue("left").toDouble(), q.getValue("top").toDouble(), q.getValue("width").toDouble(), q.getValue("height").toDouble())

    private fun box(b: Box) = JsonObject("left" to number(b.left), "top" to number(b.top), "width" to number(b.width), "height" to number(b.height))

    private fun number(n: Double) = JsonNumber(Html.number(n))

    private fun json(v: JsonValue) = Answer(200, "application/json", Json.compact(v).toByteArray(), NOTHING)

    private fun missing() = Answer(404, "text/plain", ByteArray(0))

    private fun failed(e: Throwable): Answer {
        AppLog.error("CasadocViewer", LogEvent.PAGE, e)
        return json(JsonObject("error" to JsonText(when {
            e is UnreadableException -> e.message!!
            e is ZipException || e is IOException -> tr(R.string.common_file_damaged)
            else -> tr(R.string.common_damaged_or_unreadable)
        })))
    }

    private fun mime(path: String) = when (path.substringAfterLast('.')) {
        "html" -> "text/html"
        "css" -> "text/css"
        "js" -> "text/javascript"
        "svg" -> "image/svg+xml"
        "woff2" -> "font/woff2"
        else -> "application/octet-stream"
    }

    private companion object {
        // le legge solo page.js: aperte da sole non sono una pagina
        val NOTHING = mapOf("Content-Security-Policy" to "default-src 'none'", "X-Content-Type-Options" to "nosniff")

        // quello che viene dal file non esegue niente e non chiama nessuno, neanche dentro una cornice
        val FOREIGN = mapOf("Content-Security-Policy" to "default-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; font-src 'self' data:; media-src 'self' data:", "X-Content-Type-Options" to "nosniff")
    }
}
