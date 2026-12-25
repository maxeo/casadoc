package net.maxeo.casadoc.ui

import android.annotation.SuppressLint
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Le pagine dell'app non vanno mai in rete, anche se l'app può: mostrano file di cui non ci si fida. Ogni WebView passa di qui, e il suo
 * WebViewClient risponde a tutte le richieste, con [nothing] a quelle che non sono sue. Lo prova SealedWebTest, sul dispositivo.
 */
object SealedWeb {
    /** Un indirizzo che non esiste in rete: risponde solo il WebViewClient. */
    const val HOST = "appassets.androidplatform.net"
    const val ORIGIN = "https://$HOST"
    private var workers = false

    /** Una porta su cui non risponde nessuno, e che solo il sistema potrebbe aprire. */
    private const val NOWHERE = "http://127.0.0.1:9"
    private const val NO_CALLS = "for (const x of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'WebTransport']) { try { Object.defineProperty(window, x, {value: undefined}); } catch (e) {} }"
    private var closed = false
    private val waiting = ArrayList<() -> Unit>()

    fun seal(view: WebView) {
        view.settings.apply {
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            safeBrowsingEnabled = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
        }
        // le chiamate fra browser vanno per conto loro, senza passare dal proxy
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) WebViewCompat.addDocumentStartJavaScript(view, NO_CALLS, setOf("*"))
        blockWorkers()
    }

    /**
     * Apre [url] in [view] quando la rete è chiusa. blockNetworkLoads ferma i file ma non preconnect e WebSocket: a quelli si dà un proxy che
     * non c'è, valido per tutte le WebView dell'app e solo per loro.
     */
    fun load(view: WebView, url: String) {
        if (closed || !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return view.loadUrl(url)
        waiting += { view.loadUrl(url) }
        if (waiting.size > 1) return
        // senza regole implicite, se no gli indirizzi del telefono stesso salterebbero il proxy
        val config = ProxyConfig.Builder().addProxyRule(NOWHERE).removeImplicitRules().build()
        ProxyController.getInstance().setProxyOverride(config, view.context.mainExecutor) {
            closed = true
            waiting.toList().also { waiting.clear() }.forEach { it() }
        }
    }

    // valgono per tutta l'app, e le loro richieste non passano dal WebViewClient
    @SuppressLint("RequiresFeature")
    private fun blockWorkers() {
        if (workers) return
        workers = true
        ServiceWorkerController.getInstance().apply {
            serviceWorkerWebSettings.apply {
                blockNetworkLoads = true
                allowContentAccess = false
                allowFileAccess = false
            }
            setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse = nothing()
            })
        }
    }

    fun nothing() = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArray(0).inputStream())
}
