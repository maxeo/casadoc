package net.maxeo.casadoc.web

import net.maxeo.casadoc.archive.Archive
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.view.PageServer
import net.maxeo.casadoc.view.PageSource
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import net.maxeo.casadoc.view.Answer as Drawn

/** Le pagine di un PDF come immagini, per i browser che non hanno un lettore loro. */
interface Leaves : Closeable {
    val count: Int

    /** Larghezza e altezza della pagina [index]; null se è rovinata. */
    fun size(index: Int): Pair<Int, Int>?
    fun image(index: Int, side: Int): ByteArray?
}

/** I file dell'app che girano nella cornice: i visori, l'editor e quello che li collega alla pagina. */
class Frames(val viewer: (String) -> ByteArray?, val editor: (String) -> ByteArray?, val own: (String) -> ByteArray)

/**
 * I file aperti coi visori dell'app. Quello che viene da un file non è fidato: gira in una cornice con un'origine tutta sua, che non ha i biscotti
 * di chi è entrato e può chiamare solo `/view/<biglietto>/…`, cioè il suo file. Il biglietto è a caso, lo dà la pagina a chi è già entrato, vale
 * finché quello resta dentro, e fa solo leggere. Un pezzo di pagina scritto da altri non esegue niente di suo: in quella cornice parte solo
 * lo script nostro che ne misura l'altezza. Da qualunque thread.
 */
class Openings(private val host: () -> String, private val frames: Frames, private val clock: () -> Long) {
    class Opening internal constructor(val id: String, val guest: Guest, internal val origins: List<File>, private val inside: Closeable) {
        internal val passage = Passage { guest.inside }.also { it.from(origins) }
        @Volatile internal var used = 0L
        internal val page get() = inside as? PageServer
        val archive get() = inside as? Archive
        val leaves get() = inside as? Leaves
        internal val start get() = (inside as? Start)?.script

        /** L'originale è ancora al suo posto. */
        internal val present get() = !passage.stopped && origins.first().exists()

        // chi legge adesso si aspetta: non da chi sta chiudendo un file in Cassaforte, che ha la libreria ferma
        internal fun close() {
            thread(name = "web-close", isDaemon = true) { runCatching { inside.close() } }
        }
    }

    /** Quello con cui comincia l'editor. */
    private class Start(val script: String) : Closeable {
        override fun close() {}
    }

    private val open = ConcurrentHashMap<String, Opening>()

    private fun add(guest: Guest, origins: List<File>, inside: Closeable): Opening {
        val o = Opening(UUID.randomUUID().toString(), guest, origins, inside)
        o.used = clock()
        open[o.id] = o
        tidy()
        open.values.filter { it.guest === guest }.sortedByDescending { it.used }.drop(MOST).forEach { close(it.id) }
        return o
    }

    fun page(guest: Guest, origins: List<File>, make: () -> PageSource) = add(guest, origins, PageServer(make) { null })

    fun archive(guest: Guest, origins: List<File>, file: File, password: String?) = add(guest, origins, Archives.open(file, password))

    fun leaves(guest: Guest, origins: List<File>, leaves: Leaves) = add(guest, origins, leaves)

    /** L'editor di testo: [start] è quello che legge appena parte. */
    fun editor(guest: Guest, origins: List<File>, start: JsonObject) = add(guest, origins, Start("window.began = ${Json.compact(start)};\n"))

    /** Quello di [id], se è di [guest] e c'è ancora. */
    fun of(id: String, guest: Guest): Opening = (open[id]?.takeIf { it.guest === guest } ?: throw Missing()).also {
        if (!it.present) throw Missing()
        it.used = clock()
    }

    fun close(id: String) {
        open.remove(id)?.close()
    }

    /** Dei [files] entrano in cassaforte: chi li mostra smette. */
    fun forget(files: Collection<File>) {
        for (o in open.values) {
            o.passage.forget(files)
            if (o.passage.stopped) close(o.id)
        }
    }

    /** Via quelli di chi non è più dentro, e quelli dimenticati aperti. */
    fun tidy() {
        val now = clock()
        for (o in open.values) if (!o.guest.inside || now - o.used > KEEP) close(o.id)
    }

    fun clear() = open.keys.toList().forEach(::close)

    // ---------------------------------------------------------------- la cornice

    /** Una richiesta della cornice. Non ha biscotti: vale il biglietto, che sta nell'indirizzo. */
    fun answer(r: HttpRequest): HttpResponse {
        if (r.method != "GET") throw HttpProblem(405)
        val way = r.path.removePrefix(WAY)
        val o = open[way.substringBefore('/')]?.takeIf { it.guest.inside } ?: throw HttpProblem(401)
        val path = way.substringAfter('/', NOWHERE)
        if (!o.present || o.page == null && o.start == null) throw Missing()
        o.used = clock()
        val base = "http://${host()}$WAY${o.id}/"
        val a = if (path.isEmpty()) index(o, base) else file(o, path, r.query, base)
        // intanto può essere entrato in cassaforte, o finito nel Cestino
        if (!o.present) throw Missing()
        return HttpResponse(a.status, a.headers.toList() + ("Content-Type" to a.type) + RULES, a.bytes.size.toLong()) { out ->
            o.passage.check()
            out.write(a.bytes)
        }
    }

    private fun index(o: Opening, base: String): Drawn {
        val editing = o.start != null
        val page = (if (editing) frames.editor("index.html") else frames.viewer("index.html"))!!.decodeToString()
        val scripts = "<script src=\"host.js\"></script>" + if (editing) "<script src=\"start.js\"></script>" else ""
        // la regola sta nell'intestazione: quella scritta nella pagina è per la WebView dell'app
        val html = POLICY.replace(page, "").let { it.substring(0, it.indexOf("<script")) + scripts + it.substring(it.indexOf("<script")) }
        return Drawn(200, HTML, html.toByteArray(), mapOf("Content-Security-Policy" to "sandbox allow-scripts; default-src 'none'; script-src $base; style-src $base 'unsafe-inline'; img-src $base data: blob:; font-src $base data:; " +
            "media-src $base data: blob:; connect-src $base; frame-src $base; worker-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors http://${host()}"))
    }

    private fun file(o: Opening, path: String, query: Map<String, String>, base: String): Drawn {
        val type = TYPES[path.substringAfterLast('.')].takeIf { ASSET.matches(path) }
        val asset = when {
            path == "host.js" -> frames.own("frame.js")
            path == "start.js" && o.start != null -> o.start!!.toByteArray()
            // nella cornice non si può guardare dentro un'altra: la sua altezza la dice lei
            path == "foreign.js" && o.page != null -> frames.own("foreign.js")
            type == null || path == "index.html" || path == "texts.js" -> null
            else -> if (o.start != null) frames.editor(path) else frames.viewer(path)
        }
        if (asset != null) return Drawn(200, type!!, asset, STILL)
        val a = o.page?.answer(path, query) ?: throw Missing()
        if (a.type != "text/html") return Drawn(a.status, if (path == "texts.js") "text/javascript; charset=utf-8" else a.type.takeIf { t -> t.all { it in ' '..'~' } } ?: "application/octet-stream", a.bytes, STILL)
        val html = a.bytes.decodeToString()
        if (path.startsWith("part/")) return Drawn(a.status, HTML, html.replace(SEALED, "sandbox=\"allow-scripts\"").toByteArray(), STILL)
        val at = BASE.find(html) ?: return Drawn(a.status, HTML, a.bytes, STILL)
        return foreign(html, at.range.last + 1, base)
    }

    /** Una pagina scritta da altri: di script parte solo il nostro, che ha un numero suo, e nemmeno un `link` può cercare qualcosa in rete. */
    private fun foreign(html: String, at: Int, base: String): Drawn {
        val nonce = UUID.randomUUID().toString()
        val rest = LINK.replace(html.substring(at)) { m -> if (m.value.let { SHEET.containsMatchIn(it) && REL.findAll(it).count() == 1 }) m.value else "<x-link" + m.value.drop(5) }
        val text = LINK.replace(html.substring(0, at)) { "<x-link" + it.value.drop(5) } + "<script nonce=\"$nonce\">" + frames.own("inner.js").decodeToString() + "</script>" + rest
        return Drawn(200, HTML, text.toByteArray(), mapOf("Content-Security-Policy" to "sandbox allow-scripts; default-src 'none'; script-src 'nonce-$nonce'; img-src $base data:; style-src $base 'unsafe-inline'; " +
            "font-src $base data:; media-src $base data:; base-uri $base; form-action 'none'"))
    }

    companion object {
        /** Dove comincia ogni strada della cornice. */
        const val WAY = "/view/"
        private const val NOWHERE = "\u0000"
        private const val MOST = 6
        private const val KEEP = 2 * 3_600_000L
        private const val HTML = "text/html; charset=utf-8"
        private val ASSET = Regex("[a-z0-9-]+\\.(js|css|html)")
        private val TYPES = mapOf("js" to "text/javascript; charset=utf-8", "css" to "text/css; charset=utf-8", "html" to HTML)
        private val POLICY = Regex("<meta http-equiv=\"Content-Security-Policy\"[^>]*>")
        private const val SEALED = "sandbox=\"allow-same-origin allow-top-navigation-by-user-activation\""

        // lo mettono WebPage.prepare e le email, e quello che la pagina avesse di suo l'hanno già tolto
        private val BASE = Regex("<base (?:href=\"[^\"<>]*\" )?target=\"_top\">")
        private val LINK = Regex("<link(?=[\\s>/])[^>]*", RegexOption.IGNORE_CASE)
        private val REL = Regex("rel\\s*=", RegexOption.IGNORE_CASE)
        private val SHEET = Regex("\\srel\\s*=\\s*(?:\"stylesheet\"|'stylesheet'|stylesheet(?=[\\s/]|$))", RegexOption.IGNORE_CASE)

        // quello che non è la pagina, aperto da solo, non fa niente
        private val STILL = mapOf("Content-Security-Policy" to "sandbox; default-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:")

        // la cornice per il browser è un altro sito: senza questi non riceverebbe nemmeno il suo file
        private val RULES = listOf("Access-Control-Allow-Origin" to "*", "Cross-Origin-Resource-Policy" to "cross-origin", "X-Content-Type-Options" to "nosniff", "Referrer-Policy" to "no-referrer",
            "Cache-Control" to "no-store", "X-DNS-Prefetch-Control" to "off")
    }
}
