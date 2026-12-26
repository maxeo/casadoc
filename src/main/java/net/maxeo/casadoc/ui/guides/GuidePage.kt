package net.maxeo.casadoc.ui.guides

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color
import android.os.Handler
import android.os.Looper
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.SealedWeb
import org.json.JSONObject
import java.io.IOException

/** A che punto è la guida, come lo dice la pagina. [say] è la frase del passo, o quella della fine. */
data class GuideStep(val n: Int, val total: Int, val done: Boolean, val mine: Boolean, val paused: Boolean, val still: Boolean, val say: String)

/**
 * Il telefono animato di una guida: la pagina di assets/guides in una WebView senza rete, come i visori. L'app dice lingua, tema e guida;
 * la pagina risponde con lo stato a ogni passo. Resta viva girando il telefono: cambia solo il contesto che ha sotto.
 */
@SuppressLint("SetJavaScriptEnabled")
class GuidePage(context: Context, private val guide: String, private val lang: String, @Volatile private var dark: Boolean, private val still: Boolean) {
    /** Guida e lingua: cambiando lingua serve una pagina nuova. */
    val key = "$guide/$lang"
    private val base = MutableContextWrapper(context)
    private val main = Handler(Looper.getMainLooper())
    private val assets = context.applicationContext.assets
    private var closed = false
    private var ready = false

    var step by mutableStateOf<GuideStep?>(null)
        private set

    /** Il processo che disegna la pagina è caduto: ne serve un'altra. */
    var gone by mutableStateOf(false)
        private set

    val view = WebView(base).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT)
        // per TalkBack il telefono è un'immagine sola, descritta dall'app
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        settings.apply {
            javaScriptEnabled = true
            setSupportZoom(false)
            // il telefono finto è un disegno: le sue scritte non crescono col carattere del sistema
            textZoom = 100
        }
        SealedWeb.seal(this)
        addJavascriptInterface(Host(), "host")
        webViewClient = Client()
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) AppLog.warning("CasadocGuides", LogEvent.JAVASCRIPT)
                return true
            }
        }
        SealedWeb.load(this, "${SealedWeb.ORIGIN}/index.html")
    }

    /** La pagina dentro [box], la cornice della schermata che la mostra, tolta da quella di prima. */
    fun attach(box: ViewGroup) {
        (view.parent as? ViewGroup)?.removeView(view)
        base.baseContext = box.context
        box.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Via da [box]: girando lo schermo la schermata nuova può averla già presa, e allora resta lì. */
    fun detach(box: ViewGroup? = null) {
        val parent = view.parent as? ViewGroup ?: return
        if (box != null && parent !== box) return
        parent.removeView(view)
        base.baseContext = base.baseContext.applicationContext
    }

    /** play (ferma, riprende o rivede), next, prev. */
    fun command(c: String) = run("app.cmd('$c')")

    /** Fuori dallo schermo l'animazione si ferma; tornando riparte se andava. */
    fun visible(shown: Boolean) {
        if (shown) view.onResume() else view.onPause()
        run(if (shown) "app.show()" else "app.hide()")
    }

    fun paint(dark: Boolean) {
        if (dark == this.dark) return
        this.dark = dark
        run("app.dark($dark)")
    }

    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        detach()
        view.destroy()
    }

    private fun run(script: String) {
        if (ready && !closed) view.evaluateJavascript(script, null)
    }

    private inner class Host {
        @JavascriptInterface fun start(): String = JSONObject().put("lang", lang).put("guide", guide).put("dark", dark).put("still", still).toString()

        @JavascriptInterface fun state(json: String) = main.post {
            if (closed) return@post
            ready = true
            val o = JSONObject(json)
            step = GuideStep(o.getInt("n"), o.getInt("total"), o.getBoolean("done"), o.getBoolean("mine"), o.getBoolean("paused"), o.getBoolean("still"), o.getString("say"))
        }
    }

    private inner class Client : WebViewClient() {
        // risponde sempre l'app, e solo coi file delle guide
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            val path = if (url.scheme == "https" && url.host == SealedWeb.HOST) url.path.orEmpty().removePrefix("/") else ""
            val type = TYPES[path.substringAfterLast('.')]
            val bytes = if (type == null || !SAFE.matches(path)) null else try {
                assets.open("guides/$path").use { it.readBytes() }
            } catch (e: IOException) {
                null
            }
            return if (bytes == null) SealedWeb.nothing() else WebResourceResponse(type, "utf-8", 200, "OK", emptyMap(), bytes.inputStream())
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // la distrugge close, quando la si sostituisce
            ready = false
            gone = true
            return true
        }
    }

    private companion object {
        val SAFE = Regex("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*\\.[a-z]+")
        val TYPES = mapOf("html" to "text/html", "js" to "text/javascript", "css" to "text/css", "json" to "application/json", "webp" to "image/webp")
    }
}
