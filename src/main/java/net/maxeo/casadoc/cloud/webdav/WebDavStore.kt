package net.maxeo.casadoc.cloud.webdav

import net.maxeo.casadoc.cloud.*
import net.maxeo.casadoc.cloud.http.*
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.InputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * WebDAV. Gli id sono percorsi dentro la cartella di partenza («/», «/a/b.txt»), senza codifica.
 *
 * Un server può scrivere sul file vecchio man mano che arriva quello nuovo: si carica con un nome provvisorio e poi si sposta, controllando
 * la versione subito prima, perché pochi accettano condizioni su MOVE. Nextcloud ha per questo il caricamento a pezzi.
 */
class WebDavStore(account: RemoteAccount) : RemoteStore {
    private val http = RemoteHttp(account.trusted)
    private val login = HttpLogin(account.field(RemoteField.USER), account.fields[RemoteField.PASSWORD].orEmpty())
    private val address = account.field(RemoteField.ADDRESS)
    private val start = account.field(RemoteField.FOLDER)

    override val root = "/"
    override val features = setOf(RemoteFeature.RANGE, RemoteFeature.MOVE, RemoteFeature.SPACE)

    /** L'indirizzo vero della cartella di partenza, che finisce con «/»: si scopre alla prima richiesta. */
    @Volatile private var found: HttpUrl? = null

    /** Il nome interno dell'utente di Nextcloud, già codificato; «» se non c'è. */
    @Volatile private var owner: String? = null

    override fun check() {
        list(root)
    }

    private fun base(): HttpUrl = found ?: discover().also { found = it }

    /** Segue lo spostamento dell'indirizzo; se è solo quello di un Nextcloud («https://cloud.esempio.it»), trova da sé la parte WebDAV. */
    private fun discover(): HttpUrl {
        val given = RemoteHttp.address(address).newBuilder().query(null).fragment(null).username("").password("").build()
        val folders = segments(start).joinToString("") { percent(it) + "/" }
        fun at(u: HttpUrl, more: String) = u.newBuilder().encodedPath(u.encodedPath.trimEnd('/') + "/" + more).build()
        var last: RemoteException? = null
        for (more in listOf("", "remote.php/webdav/")) {
            val url = at(given, more)
            try {
                return exchange("PROPFIND", url, body = PROPS, headers = mapOf("Depth" to "0")) { r ->
                    if (r.code != 207) fail(r)
                    at(r.request.url, folders)
                }
            } catch (e: RemoteException) {
                if (more.isEmpty() && e.problem in setOf(RemoteProblem.NOT_FOUND, RemoteProblem.UNSUPPORTED, RemoteProblem.BROKEN, RemoteProblem.FORBIDDEN)) last = e else {
                    // del secondo tentativo conta solo se lì c'era qualcuno: una password sbagliata, per esempio
                    throw last?.takeIf { e.problem in setOf(RemoteProblem.NOT_FOUND, RemoteProblem.UNSUPPORTED, RemoteProblem.BROKEN) } ?: e
                }
            }
        }
        throw last!!
    }

    private fun url(id: String, folder: Boolean = false): HttpUrl {
        val parts = id.split('/').filter { it.isNotEmpty() }
        if (parts.any { !isName(it) }) throw RemoteException(RemoteProblem.UNSUPPORTED, "percorso non ammesso")
        return base().let { b -> b.newBuilder().encodedPath(b.encodedPath + parts.joinToString("/", transform = ::percent) + if (folder && parts.isNotEmpty()) "/" else "").build() }
    }

    private fun nextcloud() = "/remote.php/" in base().encodedPath

    private fun request(method: String, url: HttpUrl, body: RequestBody?, headers: Map<String, String>, auth: Boolean): Request {
        val uri = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        val b = Request.Builder().url(url).method(method, body)
        // senza, OkHttp chiede gzip e il server può cambiare l'ETag o ignorare Range
        b.header("Accept-Encoding", "identity")
        headers.forEach { (k, v) -> b.header(k, v) }
        if (auth) login.header(method, uri)?.let { b.header("Authorization", it) }
        return b.build()
    }

    /** Lo stesso posto, o lo stesso posto passato a https: solo lì vanno le credenziali. */
    private fun ours(from: HttpUrl, to: HttpUrl) =
        from.host == to.host && ((from.scheme == to.scheme && from.port == to.port) || (from.scheme == "http" && to.scheme == "https"))

    /**
     * Una richiesta coi suoi 401 e i reindirizzamenti; la risposta resta aperta. Il corpo che si manda una volta sola non si ripete.
     */
    private fun follow(method: String, first: HttpUrl, body: RequestBody?, headers: Map<String, String>, send: (Request) -> Response): Response {
        var url = first
        var auth = true
        var tries = 0
        while (true) {
            val request = request(method, url, body, headers, auth)
            val r = send(request)
            val again = body?.isOneShot() != true && tries++ < 6
            when (r.code) {
                401 -> {
                    val more = auth && r.use { login.learn(it.headers("WWW-Authenticate"), request.header("Authorization")) }
                    if (!more || !again) throw RemoteException(RemoteProblem.AUTH, "401 $method")
                }
                301, 302, 307, 308 -> {
                    val to = r.use { it.header("Location")?.let(url::resolve) } ?: throw RemoteException(RemoteProblem.BROKEN, "reindirizzamento senza meta")
                    if (!again || (url.isHttps && !to.isHttps)) throw RemoteException(RemoteProblem.UNSUPPORTED, "reindirizzamento $method")
                    if (!ours(url, to)) {
                        // altrove si va solo a prendere un contenuto, e senza credenziali
                        if (method != "GET") throw RemoteException(RemoteProblem.UNSUPPORTED, "reindirizzato a un altro server")
                        auth = false
                    }
                    url = to
                }
                else -> return r
            }
        }
    }

    private fun <T> exchange(method: String, url: HttpUrl, body: RequestBody? = null, headers: Map<String, String> = emptyMap(), quick: Boolean = true, use: (Response) -> T): T {
        var call: Call? = null
        val r = follow(method, url, body, headers) { q ->
            // le copie e la chiusura di un caricamento grande possono far aspettare
            val (c, response) = http.open(q, if (quick) 1 else 10, quick)
            call = c
            response
        }
        return remotely({ call?.cancel() }) { r.use(use) }
    }

    /** La risposta di una richiesta che deve solo riuscire. */
    private fun ask(method: String, url: HttpUrl, body: RequestBody? = null, headers: Map<String, String> = emptyMap(), quick: Boolean = true, on412: RemoteProblem = RemoteProblem.CONFLICT) =
        exchange(method, url, body, headers, quick) { r -> if (r.code == 207 && method != "PROPFIND") partial(r) else if (!r.isSuccessful) fail(r, on412) }

    private fun fail(r: Response, on412: RemoteProblem = RemoteProblem.CONFLICT): Nothing = throw RemoteException(problem(r.code, on412), "${r.code} ${r.request.method}")

    private fun problem(code: Int, on412: RemoteProblem = RemoteProblem.CONFLICT) = when (code) {
        401 -> RemoteProblem.AUTH
        403 -> RemoteProblem.FORBIDDEN
        // 409: manca la cartella in cui si scrive
        404, 409, 410 -> RemoteProblem.NOT_FOUND
        412 -> on412
        423, 429, 502, 503, 504 -> RemoteProblem.BUSY
        507 -> RemoteProblem.FULL
        200, 405, 413, 415, 501 -> RemoteProblem.UNSUPPORTED
        else -> RemoteProblem.BROKEN
    }

    /** DELETE e MOVE di una cartella possono riuscire a metà: la risposta dice che cosa è rimasto. */
    private fun partial(r: Response) {
        var worst = 0
        RemoteXml.read(r.body!!.byteStream(), setOf("response")) { n -> n.text("status")?.let { worst = maxOf(worst, code(it)) } }
        if (worst >= 400) throw RemoteException(problem(worst), "$worst dentro ${r.request.method}")
    }

    private fun code(status: String) = status.trim().split(' ').getOrNull(1)?.toIntOrNull() ?: 0

    /** Le voci di una PROPFIND: percorso e proprietà trovate. */
    private fun properties(url: HttpUrl, depth: Int, body: RequestBody = PROPS): List<Pair<String, RemoteNode>> = exchange("PROPFIND", url, body, mapOf("Depth" to "$depth")) { r ->
        if (r.code != 207) fail(r)
        val out = ArrayList<Pair<String, RemoteNode>>()
        RemoteXml.read(r.body!!.byteStream(), setOf("response")) { n ->
            val prop = n.children.filter { it.name == "propstat" }.firstOrNull { p -> p.text("status").let { it == null || code(it) == 200 } }?.child("prop")
            if (out.size >= MAX_ENTRIES) throw RemoteException(RemoteProblem.BROKEN, "elenco troppo lungo")
            if (prop != null) out += path(n.text("href").orEmpty()) to prop
        }
        out
    }

    /** Il percorso di un href, che può essere un indirizzo intero; ancora codificato, perché una «/» scritta %2F non deve dividere. */
    private fun path(href: String) = (if ("://" in href.substringBefore('?')) "/" + href.substringAfter("://").substringAfter('/', "") else href).substringBefore('?').trimEnd('/')

    private fun entry(id: String, p: RemoteNode): RemoteEntry {
        val folder = p.child("resourcetype")?.child("collection") != null
        return RemoteEntry(
            id, id.substringAfterLast('/'), folder,
            if (folder) null else p.text("getcontentlength")?.toLongOrNull()?.takeIf { it >= 0 },
            p.text("getlastmodified")?.let { runCatching { Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(it)).toEpochMilli() }.getOrNull() },
            // Apache dà «debole» l'ETag di un file appena scritto e poi forte: è lo stesso
            if (folder) null else p.text("getetag")?.removePrefix("W/")?.takeIf { it.isNotEmpty() && it.length < 1000 },
            if (folder) null else p.text("getcontenttype")?.substringBefore(';')?.takeIf { it.isNotEmpty() },
        )
    }

    override fun list(folder: String, next: String?): RemotePage {
        val at = url(folder, true)
        val all = properties(at, 1)
        val own = unpercent(at.encodedPath).trimEnd('/')
        // la cartella stessa è fra le risposte; dietro un proxy può avere un altro percorso, ma è sempre la prima
        val self = all.indexOfFirst { unpercent(it.first) == own }.coerceAtLeast(0)
        if (all.isEmpty() || all[self].second.child("resourcetype")?.child("collection") == null) throw RemoteException(RemoteProblem.NOT_FOUND, "non è una cartella")
        return RemotePage(all.filterIndexed { i, _ -> i != self }.mapNotNull { (path, p) ->
            val name = unpercent(path.substringAfterLast('/'))
            if (isName(name)) entry("${folder.trimEnd('/')}/$name", p) else null
        })
    }

    override fun entry(id: String): RemoteEntry =
        entry(id, properties(url(id, id == root), 0).firstOrNull()?.second ?: throw RemoteException(RemoteProblem.NOT_FOUND, "nessuna risposta"))

    private fun entryOrNull(id: String) = try {
        entry(id)
    } catch (e: RemoteException) {
        if (e.problem == RemoteProblem.NOT_FOUND) null else throw e
    }

    override fun read(id: String, from: Long): InputStream {
        var call: Call? = null
        val r = follow("GET", url(id), null, if (from > 0) mapOf("Range" to "bytes=$from-") else emptyMap()) { q -> http.open(q).let { call = it.first; it.second } }
        if (r.code == 416) {
            r.close()
            return ByteArray(0).inputStream()
        }
        if (r.code != 200 && r.code != 206) r.use { fail(it) }
        return RemoteHttp.content(call!!, r, from)
    }

    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?): RemoteEntry {
        val id = replacing?.id ?: "${folder.trimEnd('/')}/${checkedName(name)}"
        // serve anche a rinfrescare l'accesso Digest: il caricamento non si può ripetere
        ready(id, replacing)
        val data = ExactSource(source, size)
        // Nextcloud scrive un PUT sopra il file di prima, e se la rete cade lo lascia rovinato; coi pezzi lo tocca solo alla fine, e a
        // differenza di un MOVE gli lascia condivisioni e versioni
        if (nextcloud() && (replacing != null || size > CHUNKED) && owner().isNotEmpty()) {
            inChunks(id, data, replacing)
            return entry(id)
        }
        val part = "${id.substringBeforeLast('/')}/${partName()}"
        try {
            put(url(part), data)
            ready(id, replacing)
            ask("MOVE", url(part), headers = mapOf("Destination" to url(id).toString(), "Overwrite" to if (replacing == null) "F" else "T"), quick = false, on412 = if (replacing == null) RemoteProblem.EXISTS else RemoteProblem.CONFLICT)
        } catch (e: Exception) {
            tidy { ask("DELETE", url(part)) }
            throw e
        }
        return entry(id)
    }

    /** Il posto è libero, o c'è ancora la voce da sostituire. */
    private fun ready(id: String, replacing: RemoteEntry?) {
        val now = entryOrNull(id)
        if (replacing == null) {
            if (now != null) throw RemoteException(RemoteProblem.EXISTS, "c'è già")
        } else if (now == null || now.folder || changed(replacing, now)) throw RemoteException(RemoteProblem.CONFLICT, "cambiato nel frattempo")
    }

    private fun put(url: HttpUrl, data: ExactSource, headers: Map<String, String> = emptyMap(), on412: RemoteProblem = RemoteProblem.CONFLICT) =
        ask("PUT", url, RemoteHttp.body(data, BINARY), headers, quick = false, on412 = on412)

    /** Un proxy davanti a Nextcloud di solito rifiuta le richieste grandi: oltre [CHUNKED] il file va a pezzi e lo mette insieme il server. */
    private fun inChunks(id: String, data: ExactSource, replacing: RemoteEntry?) {
        // i pezzi vogliono la destinazione nell'indirizzo nuovo, anche se si è entrati da quello vecchio «/remote.php/webdav/»
        val target = url(id).let { it.newBuilder().encodedPath(it.encodedPath.replaceFirst("/remote.php/webdav/", "/remote.php/dav/files/${owner()}/")).build() }.toString()
        val box = base().newBuilder().encodedPath("${dav()}uploads/${owner()}/casadoc-" + UUID.randomUUID() + "/").build()
        val to = mapOf("Destination" to target)
        ask("MKCOL", box, headers = to)
        try {
            var n = 0
            val chunk = maxOf(CHUNK, data.size / 9000 + 1)
            do {
                val piece = ExactSource(data, minOf(chunk, data.left))
                put(box.newBuilder().addPathSegment("%05d".format(++n)).build(), piece, to + ("OC-Total-Length" to "${data.size}"))
            } while (data.left > 0)
            ready(id, replacing)
            val condition = replacing?.version?.let { mapOf("If" to "<$target> ([$it])") }.orEmpty()
            ask("MOVE", box.newBuilder().addPathSegment(".file").build(), headers = to + condition + mapOf("Overwrite" to if (replacing == null) "F" else "T", "OC-Total-Length" to "${data.size}"), quick = false, on412 = if (replacing == null) RemoteProblem.EXISTS else RemoteProblem.CONFLICT)
        } catch (e: Exception) {
            tidy { ask("DELETE", box) }
            throw e
        }
    }

    /** I caricamenti a pezzi vogliono il nome interno dell'utente, che non è sempre quello con cui entra. */
    private fun owner(): String = owner ?: run {
        val user = properties(base().newBuilder().encodedPath(dav()).build(), 0, "$XML<d:propfind xmlns:d=\"DAV:\"><d:prop><d:current-user-principal/></d:prop></d:propfind>".toRequestBody(TEXT))
            .firstOrNull()?.second?.child("current-user-principal")?.text("href")?.substringAfter("/principals/users/", "")?.trimEnd('/')
        user.orEmpty().also { owner = it }
    }

    private fun dav() = base().encodedPath.substringBefore("/remote.php/") + "/remote.php/dav/"

    override fun createFolder(folder: String, name: String): RemoteEntry {
        val id = "${folder.trimEnd('/')}/${checkedName(name)}"
        if (entryOrNull(id) != null) throw RemoteException(RemoteProblem.EXISTS, "c'è già")
        ask("MKCOL", url(id, true))
        return entry(id)
    }

    override fun rename(entry: RemoteEntry, name: String) = relocate(entry, "${entry.id.substringBeforeLast('/')}/${checkedName(name)}")

    override fun move(entry: RemoteEntry, folder: String) = relocate(entry, "${folder.trimEnd('/')}/${entry.name}")

    private fun relocate(entry: RemoteEntry, id: String): RemoteEntry {
        if (id == entry.id) return entry(id)
        if (entry.folder) checkNotInside(entry.id, id)
        // non tutti i server guardano Overwrite
        if (entryOrNull(id) != null) throw RemoteException(RemoteProblem.EXISTS, "c'è già")
        ask("MOVE", url(entry.id, entry.folder), headers = mapOf("Destination" to url(id, entry.folder).toString(), "Overwrite" to "F"), quick = false, on412 = RemoteProblem.EXISTS)
        return entry(id)
    }

    override fun delete(entry: RemoteEntry) {
        if (entry.id == root) throw RemoteException(RemoteProblem.UNSUPPORTED, "la cartella di partenza non si cancella")
        ask("DELETE", url(entry.id, entry.folder), quick = false)
    }

    override fun space(): RemoteSpace? {
        val p = properties(base(), 0, "$XML<d:propfind xmlns:d=\"DAV:\"><d:prop><d:quota-used-bytes/><d:quota-available-bytes/></d:prop></d:propfind>".toRequestBody(TEXT)).firstOrNull()?.second
        val used = p?.text("quota-used-bytes")?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        // Nextcloud usa numeri negativi per «senza limite» e «non si sa»
        return RemoteSpace(used, p.text("quota-available-bytes")?.toLongOrNull()?.takeIf { it >= 0 }?.let { used + it })
    }

    override fun close() = http.close()

    private companion object {
        const val CHUNKED = 50L * 1024 * 1024
        const val CHUNK = 20L * 1024 * 1024
        const val XML = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
        val TEXT = "application/xml; charset=utf-8".toMediaType()
        val BINARY = "application/octet-stream".toMediaType()
        val PROPS = "$XML<d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:getetag/><d:getcontenttype/></d:prop></d:propfind>".toRequestBody(TEXT)
    }
}
