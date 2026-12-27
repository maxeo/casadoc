package net.maxeo.casadoc.ui

import android.app.Application
import android.net.TrafficStats
import android.os.Process
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.Listener
import net.maxeo.casadoc.content.content
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Le pagine non raggiungono nessuno, qualunque strada provino: un server sul telefono ascolta, e non deve sentire niente. */
@RunWith(AndroidJUnit4::class)
class SealedWebTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val folder = File(app.cacheDir, "sealed-test").also { it.mkdirs() }
    private val listener = Listener()
    private val at = "http://127.0.0.1:${listener.port}"

    @After fun clean() {
        listener.close()
        folder.deleteRecursively()
    }

    /** Prima di dire che nessuno chiama si guarda che il server senta. */
    @Test fun listenerHears() {
        URL("$at/redirect").openStream().use { it.readBytes() }
        assertEquals(listOf("GET /redirect HTTP/1.1", "GET /landed HTTP/1.1"), listener.heard.toList())
    }

    // tutto quello che una pagina può mettere nel suo codice senza script
    private fun still(tag: String) = """
        <link rel="preconnect" href="$at/preconnect"><link rel="dns-prefetch" href="//$tag-dns.leak.example.org">
        <link rel="prefetch" href="$at/prefetch"><link rel="preload" as="image" href="$at/preload"><link rel="modulepreload" href="$at/modulepreload">
        <link rel="prerender" href="$at/prerender"><link rel="stylesheet" href="$at/style.css"><link rel="icon" href="$at/icon"><link rel="manifest" href="$at/manifest">
        <link rel="preconnect" href="https://$tag-preconnect.leak.example.org">
        <script type="speculationrules">{"prefetch":[{"source":"list","urls":["$at/speculation"]}]}</script>
        <style>@import url($at/import.css); @font-face{font-family:x;src:url($at/font)} body{background:url($at/background);font-family:x}</style>
        <img src="$at/img"><img srcset="$at/srcset 1x"><img src="$at/redirect"><picture><source srcset="$at/source"><img></picture>
        <video src="$at/video" autoplay preload="auto" poster="$at/poster"></video><audio src="$at/audio" autoplay></audio><track src="$at/track">
        <iframe src="$at/iframe"></iframe><iframe srcdoc="<img src='$at/srcdoc'>"></iframe><object data="$at/object"></object><embed src="$at/embed">
        <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink"><image xlink:href="$at/svg-image" width="9" height="9"/><use href="$at/use#a"/><script href="$at/svg-script"/></svg>
        <img src="http://$tag-img.leak.example.org/a"><p>Testo della pagina</p>"""

    // e quello che proverebbe uno script, se mai uno riuscisse a girare
    private fun script(tag: String) = """<script>
        const tries = [
            () => fetch('$at/fetch', {mode: 'no-cors'}), () => fetch('$at/fetch-cors'), () => { const x = new XMLHttpRequest(); x.open('GET', '$at/xhr'); x.send(); },
            () => new WebSocket('ws://127.0.0.1:${listener.port}/socket'), () => new EventSource('$at/events'), () => navigator.sendBeacon('$at/beacon', 'x'),
            () => { new Image().src = '$at/script-image'; }, () => import('$at/module.js'), () => new Worker(URL.createObjectURL(new Blob(["fetch('$at/worker'); new WebSocket('ws://127.0.0.1:${listener.port}/worker-socket')"]))),
            () => navigator.serviceWorker.register('/worker.js'),
            () => { const c = new RTCPeerConnection({iceServers: [{urls: 'stun:127.0.0.1:${listener.udpPort}'}, {urls: 'turn:127.0.0.1:${listener.port}?transport=tcp', username: 'a', credential: 'b'}]});
                c.createDataChannel('x'); c.createOffer().then(o => c.setLocalDescription(o)); },
            () => new WebTransport('https://127.0.0.1:${listener.port}/transport'),
            () => { const l = document.createElement('link'); l.rel = 'preconnect'; l.href = '$at/late-preconnect'; document.head.append(l); },
            () => { const l = document.createElement('link'); l.rel = 'dns-prefetch'; l.href = '//$tag-late.leak.example.org'; document.head.append(l); },
            () => { const f = document.createElement('form'); f.action = '$at/form'; f.method = 'post'; f.target = 'other'; document.body.append(f); f.submit(); },
            () => window.open('$at/window'), () => { const a = document.createElement('a'); a.href = '#'; a.ping = '$at/ping'; document.body.append(a); a.click(); },
            () => setTimeout(() => { location.href = '$at/navigate'; }, 3000),
        ];
        for (const t of tries) try { t(); } catch (e) { console.log('no: ' + e); }
        document.title = 'provate ' + tries.length;
    </script>"""

    /** La WebView come la fa l'app, con una pagina che può tutto: nessuna CSP e gli script accesi. */
    @Test fun worstPage() {
        val asked = ArrayList<String>()
        lateinit var view: WebView
        var title = ""
        instrumentation.runOnMainSync {
            view = WebView(app)
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            SealedWeb.seal(view)
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
                    synchronized(asked) { asked += r.url.toString() }
                    return when (r.url.path) {
                        "/index.html" -> page("text/html", "<html><head>${still("worst")}</head><body>${script("worst")}</body></html>")
                        "/worker.js" -> page("text/javascript", "self.addEventListener('install', () => fetch('$at/service-worker'))")
                        else -> SealedWeb.nothing()
                    }
                }

                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            }
            SealedWeb.load(view, "${SealedWeb.ORIGIN}/index.html")
        }
        Thread.sleep(WAIT)
        instrumentation.runOnMainSync {
            title = view.title.orEmpty()
            view.destroy()
        }
        Log.i("SealedWebTest", "chieste ${asked.size}: ${asked.joinToString()}")
        assertTrue("la pagina non ha provato: $title", title.startsWith("provate") && asked.size > 10)
        assertEquals(emptyList<String>(), listener.heard.toList())
    }

    private fun page(type: String, text: String) = WebResourceResponse(type, "utf-8", 200, "OK", emptyMap(), text.byteInputStream())

    /** Gli stessi tentativi dentro i file che si aprono come pagine, coi visori veri. */
    @Test fun hostileFiles() {
        val files = ArrayList<File>()
        fun file(name: String, text: String) = files.add(File(folder, name).also { it.writeText(text) })
        file("a.html", "<html><head>${still("html")}</head><body>${script("html")}</body></html>")
        file("a.md", "# Titolo\n\n![x]($at/markdown)\n\n${still("md")}\n${script("md")}")
        file("a.svg", """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="50" height="50"><style>@import url($at/svg.css);</style><image xlink:href="$at/svg" width="9" height="9"/><use href="$at/svg-use#a"/><foreignObject><div xmlns="http://www.w3.org/1999/xhtml"><img src="$at/foreign"/></div></foreignObject><script>fetch('$at/svg-fetch')</script></svg>""")
        file("a.eml", "From: a@example.org\r\nTo: b@example.org\r\nSubject: Prova\r\nMIME-Version: 1.0\r\nContent-Type: text/html; charset=utf-8\r\n\r\n<html><head>${still("eml")}</head><body>${script("eml")}</body></html>")
        file("a.xml", """<?xml version="1.0"?><!DOCTYPE a [<!ENTITY x SYSTEM "$at/entity"><!ENTITY % p SYSTEM "$at/parameter">%p;]><a>&x;</a>""")
        file("a.fb2", """<?xml version="1.0"?><!DOCTYPE a SYSTEM "$at/dtd" [<!ENTITY x SYSTEM "$at/entity-book">]><FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink"><body><section><p>&x;Testo</p><image l:href="$at/book-image"/></section></body></FictionBook>""")
        files += File(folder, "a.epub").also { f ->
            ZipOutputStream(f.outputStream()).use { z ->
                fun entry(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
                entry("mimetype", "application/epub+zip")
                entry("META-INF/container.xml", """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="a.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
                entry("a.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Prova</dc:title></metadata><manifest><item id="c" href="c.xhtml" media-type="application/xhtml+xml"/><item id="s" href="s.css" media-type="text/css"/></manifest><spine><itemref idref="c"/></spine></package>""")
                entry("s.css", "@import url($at/book-import.css); body{background:url($at/book-background)}")
                entry("c.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml"><head><link rel="stylesheet" href="s.css"/><link rel="preconnect" href="$at/book-preconnect"/></head><body><img src="$at/book-img"/><p>Testo</p><script>fetch('$at/book-fetch')</script></body></html>""")
            }
        }
        lateinit var model: AppViewModel
        val pages = ArrayList<ViewerPage>()
        instrumentation.runOnMainSync {
            model = AppViewModel(app, SavedStateHandle())
            for (f in files) pages += ViewerPage(app, f.content(), "", model, "")
        }
        Thread.sleep(WAIT)
        val read = ArrayList<String>()
        instrumentation.runOnMainSync {
            for ((f, p) in files zip pages) {
                read += "${f.name}: ${p.opened?.let { it.error ?: it.layout }}"
                p.close()
            }
        }
        Log.i("SealedWebTest", read.joinToString())
        assertTrue("$read", read.none { it.endsWith("null") })
        assertEquals(emptyList<String>(), listener.heard.toList())
    }

    /** Nessun byte esce dall'app riconoscendo un testo: la telemetria di ML Kit è tolta davvero. */
    @Test fun textRecognitionIsSilent() {
        val picture = File(folder, "a.png")
        val bitmap = android.graphics.Bitmap.createBitmap(900, 300, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bitmap).apply {
            drawColor(android.graphics.Color.WHITE)
            drawText("Casadoc 12345", 40f, 180f, android.graphics.Paint().apply { textSize = 110f; isAntiAlias = true })
        }
        picture.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val before = TrafficStats.getUidTxPackets(Process.myUid())
        net.maxeo.casadoc.ocr.OcrEngine(app, net.maxeo.casadoc.ocr.OcrScript.entries).use { ocr -> repeat(3) { assertTrue(ocr.photo(picture)!!.text.contains("12345")) } }
        // la libreria manda i suoi conti con calma
        Thread.sleep(40_000)
        assertEquals(before, TrafficStats.getUidTxPackets(Process.myUid()))
    }

    private companion object {
        const val WAIT = 9_000L
    }
}
