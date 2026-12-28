package net.maxeo.casadoc.convert

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.print.PdfExport
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.data.Notes
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.Texts
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.SealedWeb
import net.maxeo.casadoc.ui.WebEngine
import net.maxeo.casadoc.ui.pdfPaper
import net.maxeo.casadoc.view.Answer
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageServer
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.SheetPage
import net.maxeo.casadoc.view.sheet.SheetPrint
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Scrive un file in PDF o in HTML con la stessa pagina che lo mostra nel visore: quello che si vede è quello che esce, col testo vero. */
internal object PagePrinter {
    fun pdf(context: Context, source: File, folder: File, progress: Progress): List<UiText> = open(source).use { page ->
        val notes = notes(page)
        Offscreen(context, page, progress).use { it.pdf(source.nameWithoutExtension, File(folder, source.nameWithoutExtension + ".pdf"), notes) }
        notes.all
    }

    fun html(context: Context, source: File, folder: File, progress: Progress): List<UiText> = open(source).use { page ->
        val notes = notes(page)
        // solo word.js cambia la pagina (tabulazioni, sezioni): il resto è già scritto
        val drawn = if (page.info.style == "word") Offscreen(context, page, progress).use { it.html(notes) } else null
        val css = listOf("page.css", page.info.style + ".css").joinToString("\n") { String(asset(context, it)!!) }
        HtmlExport(page.info, css, page::resource).write(File(folder, source.nameWithoutExtension + ".html"), source.nameWithoutExtension, Texts.current.locale.toLanguageTag()) { i ->
            progress.step(i.toLong(), page.info.parts.size.toLong(), page.info.parts[i])
            drawn?.get(i) ?: page.html(i)
        }
        notes.all
    }

    private fun open(source: File): PageSource {
        val page = Readers.open(source, source.name)
        try {
            if (page is SheetPage) return SheetPrint(page)
            // un file che non è quello che dice il nome si aprirebbe come testo o come byte
            if (page.info.style !in STYLES) throw UnreadableException(tr(R.string.common_wrong_type))
            return page
        } catch (e: Throwable) {
            page.close()
            throw e
        }
    }

    private fun notes(page: PageSource) = Notes().also { n -> page.info.warnings.forEach { n.add(UiText.plain(it)) } }

    fun asset(context: Context, name: String): ByteArray? = try {
        context.assets.open("viewer/$name").use { it.readBytes() }
    } catch (_: IOException) {
        null
    }

    private val STYLES = setOf("word", "powerpoint", "book")
}

/**
 * La pagina del visore in una WebView che non è sullo schermo. Si usa da un thread di lavoro, che aspetta e intanto guarda se si è annullato;
 * [page] resta di chi lo ha aperto.
 */
@SuppressLint("SetJavaScriptEnabled")
private class Offscreen(private val context: Context, private val page: PageSource, private val progress: Progress) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val news = LinkedBlockingQueue<() -> Unit>()
    private val server = PageServer({ Eager(page) }) { name -> PagePrinter.asset(context, name)?.let { if (name == "page.js") SOON.toByteArray() + it else it } }
    private var view: WebView? = null
    private var export: PdfExport? = null
    private var ready = false
    private val warnings = ArrayList<String>()

    /** Disegna tutto il file e aspetta che le immagini ci siano. */
    private fun draw(notes: Notes) {
        // la pagina non partirebbe, e si aspetterebbe per sempre
        if (WebEngine.tooOld(context)) throw UnreadableException(tr(R.string.common_webview_old))
        main.post { failing { create() } }
        await { ready }
        ready = false
        run("viewer.drawAll()")
        await { ready }
        ready = false
        run("(async () => { await document.fonts.ready; await Promise.all([...document.images].map(i => i.decode().catch(() => {}))); host.settled(document.getElementById('warnings').textContent); })()")
        await { ready }
        // la pagina aggiunge il suo se il file è troppo lungo per disegnarlo tutto
        (warnings - page.info.warnings.flatMap { it.lines() }.toSet()).filter { it.isNotBlank() }.forEach { notes.add(UiText.plain(it)) }
    }

    fun pdf(title: String, target: File, notes: Notes) {
        draw(notes)
        var written: Boolean? = null
        val info = page.info
        main.post {
            failing {
                val margin = if (info.style == "workbook") SheetPrint.MARGIN else 0
                export = PdfExport(view!!.createPrintDocumentAdapter(title), pdfPaper(info.layout == Layout.FLOW, info.width, info.height, margin)).also { x ->
                    x.write(target) { ok -> news += { written = ok } }
                }
            }
        }
        await { written != null }
        if (written != true || target.length() == 0L) throw IOException("pdf")
    }

    /** L'HTML di ogni parte dopo che gli script l'hanno sistemata. */
    fun html(notes: Notes): List<String> {
        draw(notes)
        val parts = arrayOfNulls<String>(page.info.parts.size)
        collect = { i, html -> parts[i] = html }
        run("document.querySelectorAll('#root > .part').forEach((p, i) => host.part(i, p.innerHTML))")
        await { parts.all { it != null } }
        return parts.map { it!! }
    }

    private var collect: (Int, String) -> Unit = { _, _ -> }

    private fun create() {
        val w = WebView(context.applicationContext)
        view = w
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
        }
        SealedWeb.seal(w)
        w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        w.addJavascriptInterface(Host(), "host")
        w.webViewClient = Client()
        w.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, WIDTH, HEIGHT)
        SealedWeb.load(w, "${SealedWeb.ORIGIN}/index.html")
    }

    private fun run(script: String) {
        main.post { view?.evaluateJavascript(script, null) }
    }

    // un errore nel thread dell'interfaccia chiuderebbe l'app: lo riceve chi aspetta
    private inline fun failing(work: () -> Unit) = try {
        work()
    } catch (e: Exception) {
        news += { throw e }
    }

    private inline fun await(done: () -> Boolean) {
        while (!done()) {
            progress.step(0, 0, "")
            news.poll(200, TimeUnit.MILLISECONDS)?.invoke()
        }
    }

    override fun close() {
        val closed = CountDownLatch(1)
        main.post {
            export?.cancel()
            view?.destroy()
            view = null
            closed.countDown()
        }
        // si aspetta: una stampa già in coda aprirebbe il file mentre chi ha annullato cancella la cartella, e ne resterebbe uno vuoto
        closed.await(5, TimeUnit.SECONDS)
        // le risposte in corso leggono ancora il file
        server.close()
    }

    /** Il file intero, con le immagini da caricare subito: quelle lontane, senza uno schermo, non arriverebbero mai. */
    private class Eager(private val page: PageSource) : PageSource() {
        override val info get() = page.info
        override fun html(part: Int) = page.html(part).replace(" loading=\"lazy\"", "")
        override fun resource(name: String): PageResource? = page.resource(name)
    }

    /** I nomi sono quelli che chiama page.js. */
    @Suppress("unused")
    private inner class Host {
        @JavascriptInterface fun begin(layout: String, ownReading: Boolean) = ""
        @JavascriptInterface fun opened(json: String) {
            val error = JSONObject(json).optString("error")
            news += { if (error.isNotEmpty()) throw UnreadableException(error) else ready = true }
        }
        @JavascriptInterface fun drawn() {
            news += { ready = true }
        }
        @JavascriptInterface fun settled(shown: String) {
            news += {
                warnings += shown.lines()
                ready = true
            }
        }
        @JavascriptInterface fun part(index: Int, html: String) {
            news += { collect(index, html) }
        }
        @JavascriptInterface fun place(at: Int, json: String) {}
        @JavascriptInterface fun panel(open: Boolean) {}
        @JavascriptInterface fun hits(at: Int, count: Int) {}
        @JavascriptInterface fun tap() {}
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            val answer = if (url.scheme == "https" && url.host == SealedWeb.HOST) server.answer(url.path.orEmpty().removePrefix("/"), url.queryParameterNames.associateWith { url.getQueryParameter(it).orEmpty() })
            else Answer(404, "text/plain", ByteArray(0))
            return WebResourceResponse(answer.type, "utf-8", answer.status, if (answer.status == 200) "OK" else "Not found", answer.headers, answer.bytes.inputStream())
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            view.destroy()
            if (this@Offscreen.view === view) this@Offscreen.view = null
            news += { throw UnreadableException(tr(R.string.common_file_too_large)) }
            return true
        }
    }

    private companion object {
        const val WIDTH = 1080
        const val HEIGHT = 1920

        // una pagina che non si vede non riceve fotogrammi e i suoi timer vanno a un secondo l'uno: qui «al prossimo fotogramma» è subito
        const val SOON = """{
  const channel = new MessageChannel(), queue = [], later = window.setTimeout;
  const soon = f => { queue.push(f); channel.port2.postMessage(0); return 0; };
  channel.port1.onmessage = () => queue.shift()();
  window.requestAnimationFrame = f => soon(() => f(performance.now()));
  window.setTimeout = (f, ms, ...rest) => ms > 0 ? later(f, ms, ...rest) : soon(() => f(...rest));
}
"""
    }
}
