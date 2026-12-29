package net.maxeo.casadoc.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.print.PdfExport
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.view.Answer
import net.maxeo.casadoc.view.PageServer
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** Quello che la pagina dice del file aperto (PageServer.opened). */
class OpenedPage(json: JSONObject) {
    /** Perché non si apre, da mostrare così com'è. */
    val error: String? = json.optString("error").ifEmpty { null }
    val layout: String = json.optString("layout")
    val parts: List<String> = json.optJSONArray("parts")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
    val attachments: List<String> = json.optJSONArray("attachments")?.let { a -> List(a.length()) { a.getJSONObject(it).getString("name") } }.orEmpty()
    val locate: Boolean = json.optBoolean("locate")
    /** Un testo lungo: cerca il lettore, non la WebView. */
    val searchable: Boolean = json.optBoolean("searchable")
    val ownReading: Boolean = json.optBoolean("ownReading")
    val width: Double = json.optDouble("width", 0.0)
    val height: Double = json.optDouble("height", 0.0)

    // di un foglio si disegna solo il pezzo che si guarda: non c'è niente di intero da stampare
    val printable: Boolean get() = error == null && layout != "sheet" && layout != "canvas"

    /** Un disegno svg, emf o wmf: si stampa come una foto, intero su un foglio. */
    val drawing: Boolean = error == null && json.optString("style") == "svg"
}

/** La WebView con un file, che riparte da [place]; le risposte della pagina arrivano su [Host] e da lì sul thread dell'interfaccia. */
@SuppressLint("SetJavaScriptEnabled")
class ViewerPage(private val context: Context, private val file: Content, type: String, private val model: AppViewModel, @Volatile private var place: String,
    /** Da dove si legge, se non basta aprire [file]: mentre lo si modifica. */
    private val source: () -> PageSource = { Readers.open(file, file.name, type) },
    /** Un'altra interfaccia per la pagina, `reader`: quella del lettore di libri. */
    reader: Any? = null) {
    var opened by mutableStateOf<OpenedPage?>(null)
        private set

    /** Il processo che disegna la pagina è caduto: ecco perché. Serve una [ViewerPage] nuova. */
    var problem by mutableStateOf<String?>(null)
        private set

    /** È caduto mentre l'app era dietro alle altre: si può riaprire senza dire niente. */
    var lost by mutableStateOf(false)
        private set

    /** Il risultato mostrato e quanti sono; null mentre si cerca. */
    var hits by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** Il conto di [hits] può ancora crescere. */
    var more by mutableStateOf(false)
        private set

    /** La parte che si sta guardando, o il foglio. */
    var part by mutableIntStateOf(0)
        private set

    /** Sopra la pagina c'è un suo pannello, come l'indice di un libro: Indietro chiude quello, con [closePanel]. */
    var panel by mutableStateOf(false)
        private set

    /** Il testo di PAPER adattato allo schermo invece delle pagine. */
    var fluid by mutableStateOf(place.isNotEmpty() && JSONObject(place).optBoolean("fluid"))
        private set

    /** Cresce ogni volta che ci si sposta. */
    var moves by mutableIntStateOf(0)
        private set
    var onTap = {}
    var onPick: (Int) -> Unit = {}
    var onPlace: (String) -> Unit = {}

    /** Vedi [LocalOpenInner]. */
    var openInner: ((String, (File) -> Unit) -> Unit)? = null

    /** Leggendo ad alta voce, quello che si sente è fuori dallo schermo e non lo si sta seguendo. */
    var away by mutableStateOf(false)
        private set

    /** Il punto toccato mentre si legge ad alta voce: la parte e la lettera. */
    var onReading: (Int, Int) -> Unit = { _, _ -> }

    // le parti di cui si aspettano le lettere
    private val asked = HashMap<Int, CompletableDeferred<PartLetters>>()

    /** Il paragrafo o la cella toccati mentre si modifica. */
    var onEdit: (String) -> Unit = {}

    private val main = Handler(Looper.getMainLooper())
    private var closed = false
    private var whenDrawn: (() -> Unit)? = null
    // nei fogli e nei testi lunghi cerca il lettore, che vede anche quello che non è disegnato; nel resto la WebView.
    // [byReader] è la strada dell'ultima ricerca: in un testo lungo la pagina può rimandare alla WebView (un albero, un filtro)
    private var byReader = false
    private var sought = ""
    private val assets = context.applicationContext.assets
    private val server = PageServer(source) { name ->
        try {
            assets.open("viewer/$name").use { it.readBytes() }
        } catch (e: IOException) {
            null
        }
    }
    private val preferences = context.getSharedPreferences("viewer", Context.MODE_PRIVATE)

    val view = WebView(context)

    // quella scelta nelle impostazioni del telefono: Android la mette da solo
    private val systemZoom = view.settings.textZoom

    /** La grandezza del testo di FLOW, una di [TEXT_SIZES]: vale per tutti i file. */
    var textSize by mutableIntStateOf(preferences.getInt(TEXT_SIZE, 100))
        private set

    init {
        view.apply {
            // con l'altezza «quanto basta» per la pagina 100% varrebbe zero
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(0xFF202124.toInt())
            settings.apply {
                javaScriptEnabled = true
                // i libri ricordano il punto di lettura e l'aspetto del testo (book.js)
                domStorageEnabled = file.leavesTraces
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                // pagine, slide e fogli hanno misure loro: il testo più grande uscirebbe dai bordi
                textZoom = 100
            }
            SealedWeb.seal(this)
            addJavascriptInterface(Host(), "host")
            if (reader != null) addJavascriptInterface(reader, "reader")
            webViewClient = Client()
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR && !blockedOnPurpose(message.message())) AppLog.warning("CasadocViewer", LogEvent.JAVASCRIPT)
                    return true
                }
            }
            setFindListener { at, count, done -> if (done) hits = at to count }
            SealedWeb.load(this, "${SealedWeb.ORIGIN}/index.html")
        }
    }

    fun run(script: String) {
        if (!closed) view.evaluateJavascript(script, null)
    }

    fun find(text: String) {
        hits = null
        more = false
        sought = text
        val sheet = opened?.layout == "sheet"
        // i segni della ricerca di prima, se erano della WebView
        if (!sheet && !closed && (text.isEmpty() || opened?.searchable == true)) view.clearMatches()
        byReader = sheet || opened?.searchable == true
        when {
            byReader -> run("viewer.find(${JSONObject.quote(text)})")
            // la pagina può lasciare le parti che aveva tenuto per la ricerca
            text.isEmpty() -> run("viewer.find('')")
            else -> findInView()
        }
    }

    private fun findInView() = drawn {
        run("viewer.leave()")
        view.findAllAsync(sought)
    }

    /** Le lettere della parte [part], per ritrovarci quello che si legge ad alta voce (read.js). */
    suspend fun letters(part: Int): PartLetters {
        val answer = asked.getOrPut(part) { CompletableDeferred() }
        run("viewer.read('letters', $part)")
        return answer.await()
    }

    /** Segna quello che si sente: nella parte [part] le lettere del paragrafo e, se si sa, della parola. */
    fun mark(part: Int, paragraph: IntRange, word: IntRange?, playing: Boolean) =
        run("viewer.read('mark', $part, ${paragraph.first}, ${paragraph.last}, ${word?.first ?: -1}, ${word?.last ?: -1}, $playing)")

    fun unmark() = run("viewer.read('mark', -1, 0, 0, -1, -1, false)")

    /** Torna su quello che si sente, e da lì lo segue. */
    fun backToReading() = run("viewer.read('back')")

    fun stopReading() {
        away = false
        run("viewer.read('stop')")
    }

    fun step(by: Int) = if (byReader) run("viewer.step($by)") else {
        run("viewer.leave()")
        view.findNext(by > 0)
    }

    fun locate(reference: String) = run("viewer.locate(${JSONObject.quote(reference)})")

    /** Da qui in poi un tocco sceglie che cosa correggere. */
    fun edit() = run("viewer.edit()")

    /** Mette in risalto quello che si corregge e lo porta in vista; vuoto per niente. */
    fun choose(id: String) = run("viewer.choose(${JSONObject.quote(id)})")

    /** Rilegge il file da [source] e ridisegna, restando dove si è. Bloccante. */
    fun refresh() {
        server.replace(source)
        onMain { run("viewer.refresh()") }
    }

    fun closePanel() = run("viewer.closePanel()")

    fun fluid(on: Boolean) {
        fluid = on
        run("viewer.fluid($on)")
    }

    /** Scorrimento normale, miniature o presentazione, su una slide. */
    fun mode(mode: ViewerMode, index: Int) {
        part = index
        run("viewer.mode('${mode.script}', $index)")
    }

    fun resizeText(percent: Int) {
        textSize = percent
        preferences.edit().putInt(TEXT_SIZE, percent).apply()
        run("viewer.hold()")
        view.settings.textZoom = systemZoom * percent / 100
    }

    fun print(title: String) = drawn {
        val manager = context.getSystemService(PrintManager::class.java)
        if (manager == null) model.say(UiText(R.string.common_cannot_print))
        else if (opened?.drawing == true) view.evaluateJavascript("(d => d.naturalWidth > d.naturalHeight)(document.querySelector('.drawing'))") { wide ->
            if (!closed) manager.print(title, view.createPrintDocumentAdapter(title), PrintAttributes.Builder().setMediaSize(paperTurn(wide == "true")).build())
        }
        else manager.print(title, view.createPrintDocumentAdapter(title), PrintAttributes.Builder().apply {
            if (opened?.layout == "slides") setMediaSize(PrintAttributes.MediaSize.ISO_A4.asLandscape())
        }.build())
    }

    /** Scrive il PDF in [target], su carta grande come le pagine del file; [done] riceve vero se è riuscito. Dà come annullare. */
    fun pdf(title: String, target: File, done: (Boolean) -> Unit): () -> Unit {
        val page = opened!!
        val attributes = pdfPaper(page.layout == "flow", page.width, page.height)
        var export: PdfExport? = null
        var cancelled = false
        // sulla carta ci vanno le pagine vere, anche se sullo schermo c'è il testo adattato
        val adapted = fluid
        if (adapted) fluid(false)
        drawn {
            if (!cancelled) export = PdfExport(view.createPrintDocumentAdapter(title), attributes).also {
                it.write(target) { ok ->
                    onMain {
                        if (adapted) fluid(true)
                        done(ok)
                    }
                }
            }
        }
        return {
            cancelled = true
            export?.cancel()
            if (adapted) fluid(true)
        }
    }

    // le slide si disegnano solo quando si guardano: prima di cercare o stampare servono tutte
    private fun drawn(then: () -> Unit) {
        whenDrawn = then
        run("viewer.drawAll()")
    }

    private var destroyed = false

    fun close() {
        if (destroyed) return
        destroyed = true
        closed = true
        main.removeCallbacksAndMessages(null)
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
        release()
    }

    // può essere ancora in corso la lettura: chiudere aspetta che finisca
    private fun release() {
        thread { server.close() }
    }

    private fun onMain(block: () -> Unit) {
        main.post { if (!closed) block() }
    }

    private inner class Host {
        /** La pagina sta per disegnare le parti: riceve il punto da cui ripartire, vuoto se è la prima volta o se lo ricorda lei. */
        @JavascriptInterface fun begin(layout: String, ownReading: Boolean): String {
            if (layout == "flow") onMain { view.settings.textZoom = if (ownReading) systemZoom else systemZoom * textSize / 100 }
            return if (ownReading) "" else place
        }

        @JavascriptInterface fun panel(open: Boolean) = onMain { panel = open }

        @JavascriptInterface fun opened(json: String) = onMain { opened = OpenedPage(JSONObject(json)) }

        @JavascriptInterface fun hits(at: Int, count: Int) = onMain {
            more = false
            hits = at to count
        }

        /** Trovati fin qui: la ricerca del lettore va avanti. */
        @JavascriptInterface fun searching(at: Int, count: Int) = onMain {
            more = true
            hits = at to count
        }

        /** La vista che si guarda non è quella di testo: cerca la WebView. */
        @JavascriptInterface fun browser() = onMain {
            byReader = false
            findInView()
        }

        @JavascriptInterface fun edit(id: String) = onMain { onEdit(id) }

        @JavascriptInterface fun tap() = onMain { onTap() }

        @JavascriptInterface fun place(at: Int, json: String) = onMain {
            part = at
            if (json == place) return@onMain
            place = json
            moves++
            onPlace(json)
        }

        /** Una miniatura toccata. */
        @JavascriptInterface fun picked(index: Int) = onMain { onPick(index) }

        /** La cella chiesta non c'è, o non si vede. */
        @JavascriptInterface fun missing(hidden: Boolean) = onMain { model.say(if (hidden) UiText(R.string.viewer_cell_hidden) else UiText(R.string.viewer_cell_missing)) }

        /** L'ingrandimento di prima: la pagina da sola non può rimetterlo. [left] e [top] sono in pixel della pagina. */
        @JavascriptInterface fun zoom(by: Float, left: Float, top: Float) = onMain {
            view.zoomBy(by.coerceIn(1f, 10f))
            view.postDelayed({
                @Suppress("DEPRECATION") val scale = view.scale
                if (!closed) view.scrollTo((left * scale).toInt(), (top * scale).toInt())
            }, 100)
        }

        @JavascriptInterface fun letters(part: Int, text: String, top: Int) = onMain { asked.remove(part)?.complete(PartLetters(text, top)) }

        @JavascriptInterface fun away(on: Boolean) = onMain { away = on }

        @JavascriptInterface fun reading(part: Int, letter: Int) = onMain { onReading(part, letter) }

        /** Scorre una pagina ingrandita, che da sola muoverebbe solo quello che c'è sotto; in pixel della pagina. */
        @JavascriptInterface fun scroll(left: Float, top: Float) = onMain {
            @Suppress("DEPRECATION") val scale = view.scale
            ObjectAnimator.ofPropertyValuesHolder(view, PropertyValuesHolder.ofInt("scrollX", (left * scale).toInt()), PropertyValuesHolder.ofInt("scrollY", (top * scale).toInt())).setDuration(300).start()
        }

        @JavascriptInterface fun drawn() = onMain {
            val then = whenDrawn
            whenDrawn = null
            then?.invoke()
        }

        /** Un file dentro il file, come l'allegato di un'email. */
        @JavascriptInterface fun attachment(index: Int) = onMain {
            val name = opened?.attachments?.getOrNull(index) ?: return@onMain
            // si apre da una copia sua: di un contenuto senza file la fa chi lo mostra, se può
            val open = openInner ?: if (file.leavesTraces) { n, write -> model.openInner(n, from = file.file, write = write) } else return@onMain model.say(UiText(R.string.common_attachment_unavailable))
            open(name) { target ->
                try {
                    server.extract(index, target)
                } catch (e: UnreadableException) {
                    throw CasadocException(UiText.plain(e.message!!))
                }
            }
        }
    }

    private inner class Client : WebViewClient() {
        // risponde sempre l'app: fuori da qui non c'è niente
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            val answer = if (url.scheme == "https" && url.host == SealedWeb.HOST) server.answer(url.path.orEmpty().removePrefix("/"), url.queryParameterNames.associateWith { url.getQueryParameter(it).orEmpty() })
            else Answer(404, "text/plain", ByteArray(0))
            return WebResourceResponse(answer.type, "utf-8", answer.status, if (answer.status == 200) "OK" else "Not found", if (file.leavesTraces) answer.headers else answer.headers + ("Cache-Control" to "no-store"), answer.bytes.inputStream())
        }

        // i collegamenti scritti nel file si aprono fuori, e solo se toccati
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.hasGesture() && request.url.scheme in setOf("http", "https", "mailto", "tel")) try {
                context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: ActivityNotFoundException) {
                model.say(UiText(R.string.common_no_app_for_link))
            }
            return true
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (closed) return true
            // da qui la WebView non si può più usare; la distrugge close, quando non è più sullo schermo
            closed = true
            lost = !detail.didCrash() && view.windowVisibility != View.VISIBLE
            problem = if (detail.didCrash()) tr(R.string.viewer_crashed)
            else tr(R.string.viewer_no_memory)
            release()
            return true
        }
    }

    private companion object {
        const val TEXT_SIZE = "textSize"
    }
}

/** Le lettere di una parte della pagina e, di queste, la prima che si vede; -1 se la parte è già passata. */
class PartLetters(val text: String, val top: Int)

/** Come si guardano le slide; [script] è il nome in page.js. */
enum class ViewerMode(val script: String) { SCROLL(""), OVERVIEW("overview"), PRESENTING("presenting") }
