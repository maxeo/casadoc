package net.maxeo.casadoc.ui.edit

import android.app.Activity
import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.SealedWeb
import net.maxeo.casadoc.ui.OldWebView
import net.maxeo.casadoc.ui.WebEngine
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.EditorState
import net.maxeo.casadoc.edit.LiveText
import net.maxeo.casadoc.l10n.Texts
import net.maxeo.casadoc.l10n.tr
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/**
 * La WebView con l'editor (assets/editor, costruito da web/). Come nel visore risponde sempre l'app, senza rete. Il testo lo chiede la
 * pagina e lo rimanda lei, sempre come dato: negli script che si eseguono qui ci sono solo comandi.
 */
@SuppressLint("SetJavaScriptEnabled")
class TextPage(context: Context, private val live: LiveText, wrap: Boolean, private val focus: Boolean, private val images: ((String) -> Content?)?, @Volatile private var colors: String, @Volatile private var words: String, private val quiet: Boolean = false) : LiveText.Page {
    // la WebView resta quando la schermata si rifà, per esempio cambiando tema: cambia solo il contesto che ha sotto
    private val base = MutableContextWrapper(context)
    private val main = Handler(Looper.getMainLooper())
    private val assets = context.applicationContext.assets
    private var closed = false
    private var destroyed = false
    private val firstMode = live.mode

    /** L'editor c'è e ha il testo: da qui in poi il più nuovo è il suo. */
    private var ready = false

    /** Il processo che disegna la pagina è caduto: ne serve un'altra. */
    var gone by mutableStateOf(false)
        private set

    @Volatile private var start: String? = JSONObject().put("text", live.text).put("from", live.selection.first).put("to", live.selection.second).put("top", live.top)
        .put("mode", live.mode.script).put("name", live.name).put("markdown", live.markdown).put("formats", live.canLive).put("wrap", wrap).put("focus", focus)
        .put("images", JSONArray(live.images)).toString()

    // [quiet]: la tastiera non impara le parole che si scrivono qui
    val view = object : WebView(base) {
        override fun onCreateInputConnection(attributes: EditorInfo): InputConnection? =
            super.onCreateInputConnection(attributes).also { if (quiet) attributes.imeOptions = attributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
    }.apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        settings.apply {
            javaScriptEnabled = true
            setSupportZoom(false)
        }
        SealedWeb.seal(this)
        addJavascriptInterface(Host(), "host")
        webViewClient = Client()
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) AppLog.warning("CasadocEditor", LogEvent.JAVASCRIPT)
                return true
            }
        }
        SealedWeb.load(this, "${SealedWeb.ORIGIN}/index.html")
    }

    fun attach(context: Context) {
        base.baseContext = context
        view.settings.textZoom = (context.resources.configuration.fontScale * 100).toInt()
    }

    fun detach() {
        (view.parent as? ViewGroup)?.removeView(view)
        base.baseContext = base.baseContext.applicationContext
    }

    fun paint(colors: String) {
        if (colors == this.colors) return
        this.colors = colors
        run("colors")
    }

    /** L'app ha cambiato lingua: la pagina resta, col testo e la storia. */
    fun speak(words: String) {
        if (words == this.words) return
        this.words = words
        run("words")
    }

    override fun run(command: String, argument: String?) {
        val searching = command == "search" && !live.state.searching
        if (ready) view.evaluateJavascript("editor.$command(${argument?.let(JSONObject::quote).orEmpty()})", null)
        // la tastiera deve sapere se adesso scrive parole o codice
        if (command == "mode") main.postDelayed({ if (!closed) keyboard()?.restartInput(view) }, 100)
        if (searching) {
            view.requestFocus()
            main.postDelayed({ if (!closed) keyboard()?.showSoftInput(view, 0) }, 100)
        }
    }

    override suspend fun send() {
        if (!ready) return
        // la pagina chiama Host.text prima di rispondere; se è bloccata si va avanti con l'ultimo testo arrivato
        withTimeoutOrNull(SEND_TIMEOUT) {
            suspendCancellableCoroutine { c -> view.evaluateJavascript("editor.send()") { main.post { if (c.isActive) c.resume(Unit) } } }
        }
    }

    override fun close() {
        if (destroyed) return
        destroyed = true
        closed = true
        ready = false
        main.removeCallbacksAndMessages(null)
        detach()
        view.destroy()
    }

    private fun keyboard() = view.context.getSystemService(InputMethodManager::class.java)

    private fun begin() {
        if (ready) return
        ready = true
        start = null
        // cambiato mentre la pagina si apriva
        if (live.mode != firstMode) live.show(live.mode)
        if (!focus) return
        view.requestFocus()
        keyboard()?.showSoftInput(view, 0)
    }

    private fun onMain(block: () -> Unit) {
        main.post { if (!closed) block() }
    }

    private inner class Host {
        @JavascriptInterface fun start(): String = start.orEmpty()

        @JavascriptInterface fun colors(): String = colors

        @JavascriptInterface fun words(): String = words

        @JavascriptInterface fun text(text: String, from: Int, to: Int, top: Int) = onMain { live.received(text, from, to, top) }

        @JavascriptInterface fun state(json: String) = onMain {
            val o = JSONObject(json)
            val formats = o.getJSONArray("formats")
            live.state = EditorState(o.getBoolean("undo"), o.getBoolean("redo"), o.getBoolean("search"), List(formats.length()) { formats.getString(it) }.toSet())
            begin()
        }
    }

    private inner class Client : WebViewClient() {
        // risponde sempre l'app: fuori da qui non c'è niente
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            val path = if (url.scheme == "https" && url.host == SealedWeb.HOST) url.path.orEmpty().removePrefix("/") else ""
            val type = TYPES[path.substringAfterLast('.').lowercase()]
            val bytes = if (type == null) null else try {
                val image = path.removePrefix("images/")
                when {
                    // il correttore di Android è un'altra app: quello che si scrive qui non lo deve ricevere
                    path in PAGES -> assets.open("editor/$path").use { it.readBytes() }.let { b -> if (quiet && path == "editor.js") String(b).replace(SPELLING, "spellcheck:\"false\"").toByteArray() else b }
                    path.startsWith("images/") && image in live.images && type.startsWith("image/") -> images?.invoke(image)?.stream()?.use { it.readBytes() }
                    else -> null
                }
            } catch (e: IOException) {
                null
            }
            return if (bytes == null) SealedWeb.nothing()
            else WebResourceResponse(type, "utf-8", 200, "OK", if (quiet) mapOf("Cache-Control" to "no-store") else emptyMap(), bytes.inputStream())
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // la distrugge close, quando non è più sullo schermo
            closed = true
            ready = false
            gone = true
            return true
        }
    }

    private companion object {
        const val SEND_TIMEOUT = 2000L
        const val SPELLING = "spellcheck:\"true\""
        val PAGES = setOf("index.html", "editor.js", "editor.css")
        val TYPES = mapOf("html" to "text/html", "js" to "text/javascript", "css" to "text/css", "jpg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp")
    }
}

/** I colori del tema coi nomi che usa web/src/editor.css. */
@Composable
private fun pageColors(): String {
    val c = MaterialTheme.colorScheme
    return remember(c) {
        val json = JSONObject().put("dark", c.background.luminance() < 0.5f)
        for ((name, color) in listOf("sheet" to c.background, "panel" to c.surfaceContainerHigh, "text" to c.onBackground, "muted" to c.onSurfaceVariant, "accent" to c.primary,
            "on-accent" to c.onPrimary, "line" to c.outlineVariant, "tint" to c.primaryContainer)) json.put(name, "#%06x".format(color.toArgb() and 0xffffff))
        json.toString()
    }
}

/**
 * Le frasi della pagina nella lingua dell'app; [label] è il nome del campo per TalkBack. Le chiavi di «phrases» sono quelle di CodeMirror
 * (`$` è il suo segnaposto) e, in italiano, quelle di web/src/casadoc-editor.ts.
 */
internal fun pageWords(label: String): String = JSONObject().put("lang", Texts.current.locale.toLanguageTag()).put("label", label).put("empty", tr(R.string.edit_write_here)).put("phrases", JSONObject(PHRASES.mapValues { tr(it.value) })).toString()

private val PHRASES = mapOf(
    "Find" to R.string.edit_find, "Replace" to R.string.edit_replace_with, "next" to R.string.edit_find_next, "previous" to R.string.edit_find_previous,
    "match case" to R.string.edit_match_case, "regexp" to R.string.edit_regex, "by word" to R.string.edit_whole_word, "replace" to R.string.edit_replace, "replace all" to R.string.edit_replace_all,
    "close" to R.string.edit_close_find, "current match" to R.string.edit_current_match, "on line" to R.string.edit_on_line, "replaced match on line $" to R.string.edit_replaced_on_line,
    "replaced $ matches" to R.string.edit_replaced_count, "Go to line" to R.string.edit_go_to_line, "go" to R.string.edit_go, "Selection deleted" to R.string.edit_selection_deleted,
    "replace all matches" to R.string.edit_replace_all_label, "Fatto" to R.string.edit_task_done, "Da fare" to R.string.edit_task_to_do, "collegamento" to R.string.edit_link,
)

/** L'editor di [live] a tutta altezza; con [focus] si comincia subito a scrivere. [images] è la cartella delle immagini del documento. */
@Composable
fun TextEditor(live: LiveText, label: String, wrap: Boolean, focus: Boolean, images: File? = null) =
    TextEditor(live, label, wrap, focus, images?.let { folder -> { name -> File(folder, name).content() } }, quiet = false)

/** Come sopra, con le immagini da dovunque; [quiet] se il testo non deve lasciare tracce. */
@Composable
fun TextEditor(live: LiveText, label: String, wrap: Boolean, focus: Boolean, images: ((String) -> Content?)?, quiet: Boolean) {
    val context = LocalContext.current
    // il testo resta com'è: senza l'editor non lo tocca nessuno
    if (remember { WebEngine.tooOld(context) }) return OldWebView()
    val colors = pageColors()
    val words = pageWords(label)
    var falls by remember(live) { mutableIntStateOf(0) }
    // caduta due volte: si aspetta che lo chieda chi scrive, se no potrebbe ricominciare all'infinito
    var stopped by remember(live) { mutableStateOf(false) }
    if (stopped) return Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(18.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(stringResource(R.string.edit_crashed), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Button({ stopped = false }) { Text(stringResource(R.string.common_retry)) }
    }
    val page = remember(live, falls) { (live.page as? TextPage)?.takeIf { !it.gone } ?: TextPage(context, live, wrap, focus || falls > 0, images, colors, words, quiet).also { live.page = it } }
    LaunchedEffect(page.gone) {
        if (!page.gone) return@LaunchedEffect
        stopped = falls > 0
        falls++
    }
    val window = LocalView.current
    // la tastiera di una WebView non se ne va da sola con lei
    DisposableEffect(window) {
        onDispose { (window.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, window).hide(WindowInsetsCompat.Type.ime()) } }
    }
    LaunchedEffect(page, colors) { page.paint(colors) }
    LaunchedEffect(page, words) { page.speak(words) }
    key(page) {
        AndroidView({
            page.attach(context)
            (page.view.parent as? ViewGroup)?.removeView(page.view)
            page.view
            // senza ritaglio il testo che scorre passa sopra l'intestazione
        }, Modifier.fillMaxSize().clipToBounds())
        DisposableEffect(Unit) { onDispose { if (page.gone) page.close() else page.detach() } }
    }
}
