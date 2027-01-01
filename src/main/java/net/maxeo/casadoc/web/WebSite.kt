package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.MixedZip
import net.maxeo.casadoc.archive.PasswordException
import net.maxeo.casadoc.content.BytesContent
import net.maxeo.casadoc.content.fill
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.Reader
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.text.TextFile
import net.maxeo.casadoc.webedit.EDIT_ASSETS
import net.maxeo.casadoc.webedit.Routes
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.withLock

/**
 * Le pagine e le azioni che si raggiungono dal browser. L'elenco delle strade è [handle], ed è chiuso: quello che non c'è scritto è 404. Prima di
 * `/api/list` si passa solo se si è entrati ([Access]); una modifica vuole anche il segno della sessione, che un altro sito non può leggere.
 * Senza Android: [picture] e [asset] li dà l'app.
 */
class WebSite(
    private val host: () -> String,
    private val access: Access,
    shelves: List<Shelf>,
    private val entry: () -> Entry,
    /** Il telefono può inquadrare un codice; se no non ha senso mostrarlo. */
    private val scans: () -> Boolean,
    private val asset: (String) -> ByteArray,
    private val texts: () -> JsonObject,
    /** I quadretti di un codice, riga per riga: 1 è nero. */
    private val code: (String) -> List<String>?,
    /** Un'immagine piccola di un file, al più grande così; null se non ne ha. */
    private val picture: (File, Int) -> ByteArray?,
    private val clock: () -> Long,
    /** I file che stanno arrivando: possono essere cominciati prima che il sito si riaccendesse. */
    private val uploads: Uploads = Uploads(clock),
    frames: Frames,
    /** Le frasi dell'editor di testo. */
    private val words: () -> String = { "{}" },
    /** Le pagine di un PDF; null se non si apre. */
    private val leaves: (File) -> Leaves? = { null },
    /** L'app intera mandata a un altro telefono; null dove non c'è, e allora le sue strade sono 404. */
    private val screens: Screens? = null,
    /** Le strade degli editor: passano dagli stessi controlli di queste. */
    private val more: Routes? = null,
) {
    private val inner = InnerShelf(clock)
    private val openings = Openings(host, frames, clock)
    private val shelves = (shelves + inner).associateBy { it.top }
    private val parts = shelves

    /** Quello che ognuno può ancora annullare, dal più vecchio. Più arrivi partiti insieme sono un passo solo. */
    private val steps = ConcurrentHashMap<Guest, ArrayDeque<Step>>()

    /** Le impronte di quello che ognuno ha scritto: riscrivendolo non serve tenerne una copia nel Cestino. */
    private val written = ConcurrentHashMap<Guest, MutableSet<String>>()

    private class Step(val batch: String?, val undo: ArrayList<Undo>)

    private val zips = ConcurrentHashMap<String, Zip>()
    private val sending = ConcurrentHashMap.newKeySet<Passage>()
    private val working = AtomicLong()
    @Volatile private var used = clock()

    private class Listener(val guest: Guest) { var over = false }

    // chi ascolta gli avvisi, dal più vecchio, e quante cose sono cambiate finora: tutto sotto [lock]
    private val lock = ReentrantLock()
    private val news = lock.newCondition()
    private val listeners = ArrayList<Listener>()
    private var changes = 0L

    private class Zip(val guest: Guest, val name: String, val entries: List<Packed>, val until: Long)

    /** Da quanti millisecondi chi è entrato non fa niente. Chi bussa da fuori non conta. */
    val quiet: Long get() = if (busy) 0 else clock() - used

    /** Si sta mandando, ricevendo o spostando qualcosa. */
    val busy: Boolean get() = working.get() > 0

    /** [files] entrano in cassaforte: quello che adesso ne sta uscendo, o ne sta facendo una copia, si ferma. Da qualunque thread. */
    fun forget(files: Collection<File>) {
        for (p in sending) p.forget(files)
        openings.forget(files)
        inner.forget(files)
        more?.forget(files)
        // uno ZIP non ancora chiesto potrebbe contenerli
        zips.clear()
    }

    /** Via quello che non serve più a nessuno. */
    fun tidy() {
        openings.tidy()
        inner.tidy()
        steps.keys.removeAll { !it.inside }
        written.keys.removeAll { !it.inside }
    }

    /** Il sito si spegne: di quello che si guardava non resta niente. */
    fun close() {
        openings.clear()
        inner.clear()
        steps.clear()
        written.clear()
    }

    /** Sul telefono è cambiato qualcosa: le pagine aperte rileggono quello che mostrano. Da qualunque thread. */
    fun moved() = lock.withLock {
        changes++
        news.signalAll()
    }

    // la cornice ha regole sue, più larghe in un punto solo: vedi Openings
    fun handle(r: HttpRequest): HttpResponse = if (r.path.startsWith(Openings.WAY)) answered(r) { framed(r) }.let { if (it.status == 200) it else secured(it) } else secured(answered(r) { route(r) })

    private fun framed(r: HttpRequest) = worked { openings.answer(r) }

    private fun route(r: HttpRequest): HttpResponse = when (r.path) {
        "/" -> read(r) { page() }
        in ASSETS -> read(r) { asset(r.path.drop(1), ASSETS.getValue(r.path)) }
        in EDIT_ASSETS -> read(r) { asset(r.path.drop(1), EDIT_ASSETS.getValue(r.path)) }
        "/api/state" -> read(r) { state(guest(r)) }
        "/api/page" -> knock(r) { waiting(r) }
        "/api/claim" -> knock(r) { claim(r) }
        "/api/login" -> knock(r) { login(r, body(r, 4 * 1024)) }
        "/api/ask" -> knock(r) { ask(r) }
        "/api/list" -> if (r.query["quiet"] == "1") read(r) { known(r); list(r) } else inside(r) { _ -> list(r) }
        "/api/events" -> read(r) { events(known(r)) }
        "/api/search" -> inside(r) { g -> json(listing(search(r, g))) }
        "/api/picture" -> inside(r) { g -> small(r, g) }
        "/api/spots" -> inside(r) { _ -> spots() }
        "/api/text" -> inside(r) { g -> text(r, g) }
        "/api/file" -> inside(r) { g -> r.at().let { file(r, g, shelf(it).serve(it)) } }
        "/api/zip" -> if (r.method == "POST") change(r) { g -> prepare(g, body(r)) } else inside(r) { g -> zip(r, g) }
        "/api/leave" -> change(r) { g -> access.disconnect(g).also { uploads.leave(g) }.let { ok("Set-Cookie" to cookie(SESSION, "", 0)) } }
        "/api/room" -> change(r) { _ -> body(r).let { b -> shelf(b.word("at")).room(b.word("at"), (b["size"] as? JsonNumber)?.raw?.toLongOrNull()?.takeIf { it >= 0 } ?: throw HttpProblem(400)).let { ok() } } }
        "/api/folder" -> change(r) { g -> folder(g, body(r)) }
        "/api/rename" -> change(r) { g -> body(r).let { b -> shelf(b.word("at")).rename(b.word("at"), b.word("name")) }.let { remember(g, it.undo) }.let { ok() } }
        "/api/move" -> change(r) { g -> transfer(g, body(r), move = true) }
        "/api/copy" -> change(r) { g -> transfer(g, body(r), move = false) }
        "/api/trash" -> change(r) { g -> body(r).ats().let { ats -> lasting(g) { progress, _ -> shelf(ats).trash(ats, progress) } } }
        "/api/bin" -> inside(r) { _ -> bin(r) }
        "/api/restore" -> change(r) { g -> body(r).ats().let { ats -> lasting(g) { progress, _ -> shelf(ats).restore(ats, progress) } } }
        "/api/undo" -> change(r) { g -> body(r).let { undo(g) } }
        "/api/part" -> if (r.method == "POST") change(r) { g -> begin(g, body(r)) } else inside(r) { _ -> json(about(part(r.query["id"]))) }
        "/api/part/drop" -> change(r) { _ -> uploads.drop(body(r).word("id")).let { ok() } }
        "/api/upload" -> change(r) { g -> upload(r, g) }
        "/api/open" -> change(r) { g -> open(g, body(r)) }
        "/api/close" -> change(r) { g -> body(r).word("id").let { id -> openings.of(id, g).let { openings.close(id) } }.let { ok() } }
        "/api/archive" -> inside(r) { g -> archive(r, g) }
        "/api/inside" -> change(r) { g -> within(g, body(r)) }
        "/api/leaf" -> inside(r) { g -> leaf(r, g) }
        "/api/edit" -> change(r) { g -> edit(g, body(r)) }
        "/api/screen" -> change(r) { g -> body(r).let { b -> json(screens().start(g, b.number("width"), b.number("height"), b.number("dpi"), (b["take"] as? JsonBool)?.value == true)) } }
        "/api/screen/stop" -> change(r) { g -> body(r).let { screens().stop(g) }.let { ok() } }
        "/api/screen/input" -> change(r) { g -> screens().input(g, body(r)).let { ok() } }
        "/api/screen/frames" -> inside(r) { g -> screens().let { s -> HttpResponse(200, listOf("Content-Type" to "application/octet-stream"), -1) { out -> s.frames(g, out) } } }
        "/api/save" -> change(r) { g -> body(r, MAX_SAVE).let { b -> json(Edits.save(shelf(b.word("at")), b.word("at"), b, written.getOrPut(g) { ConcurrentHashMap.newKeySet() }, Passage { g.inside })) } }
        else -> more?.find(r.path)?.let { way ->
            if (way.change) change(r) { g -> way.serve(r, g, body(r)) } else if (way.quiet) read(r) { way.serve(r, known(r), JsonObject()) } else inside(r) { g -> way.serve(r, g, JsonObject()) }
        } ?: throw HttpProblem(404)
    }

    private fun answered(r: HttpRequest, block: () -> HttpResponse): HttpResponse = try {
        block()
    } catch (e: HttpProblem) {
        HttpResponse.bytes(e.status, TEXT, "${e.status}".toByteArray())
    } catch (e: Missing) {
        problem(404, UiText(R.string.common_file_gone))
    } catch (e: StorageException) {
        problem(507, e.text)
    } catch (e: Exception) {
        // un collegamento caduto si chiude e basta: non c'è nessuno a cui rispondere
        if (e is IOException && e !is ShownProblem && r.body.left > 0) throw e
        problem(if (e is ShownProblem) 409 else 500, explain(e))
    }

    // ---------------------------------------------------------------- chi passa

    private fun read(r: HttpRequest, block: () -> HttpResponse): HttpResponse {
        if (r.method == "POST") throw HttpProblem(405)
        return block()
    }

    /** Chi bussa: non è ancora entrato, ma deve venire dalla pagina, non da un altro sito. */
    private fun knock(r: HttpRequest, block: () -> HttpResponse): HttpResponse {
        if (r.method != "POST") throw HttpProblem(405)
        if (r.headers["origin"] == null || r.headers["content-type"] != "application/json") throw HttpProblem(403)
        return block()
    }

    private fun guest(r: HttpRequest) = access.guest(r.cookie(name(SESSION)), r.remote.hostAddress.orEmpty())

    // la pagina che si aggiorna da sola: non è qualcuno che la usa, e non deve tenere acceso il collegamento
    private fun known(r: HttpRequest) = guest(r) ?: throw HttpProblem(401)

    private fun inside(r: HttpRequest, block: (Guest) -> HttpResponse): HttpResponse = read(r) { entered(r, block) }

    private fun entered(r: HttpRequest, block: (Guest) -> HttpResponse): HttpResponse {
        val g = guest(r) ?: throw HttpProblem(401)
        used = clock()
        return worked { block(g) }
    }

    private fun change(r: HttpRequest, block: (Guest) -> HttpResponse): HttpResponse {
        if (r.method != "POST") throw HttpProblem(405)
        return entered(r) { g ->
            // il browser dice sempre da che pagina parte una modifica, e solo la nostra conosce il segno
            if (r.headers["origin"] == null || !access.signed(g, r.headers["x-casadoc"])) throw HttpProblem(403)
            block(g)
        }
    }

    private inline fun <T> worked(block: () -> T): T {
        working.incrementAndGet()
        try {
            return block()
        } finally {
            used = clock()
            working.decrementAndGet()
        }
    }

    private fun screens() = screens ?: throw HttpProblem(404)
    private fun JsonObject.number(name: String) = (this[name] as? JsonNumber)?.raw?.toIntOrNull() ?: throw HttpProblem(400)

    private fun shelf(at: String) = shelves[at.substringBefore(':')] ?: throw Missing()

    // tutte dalla stessa parte: fra Documenti e Telefono si copia e basta
    private fun shelf(ats: List<String>) = ats.map(::shelf).distinct().singleOrNull() ?: throw HttpProblem(400)

    // ---------------------------------------------------------------- entrare

    private fun name(kind: String) = "casadoc-$kind-${host().substringAfterLast(':')}"

    private fun cookie(kind: String, value: String, seconds: Int?) = "${name(kind)}=$value; Path=/; HttpOnly; SameSite=Strict" + if (seconds == null) "" else "; Max-Age=$seconds"

    private fun page() = asset("page.html", "text/html; charset=utf-8")

    private fun state(g: Guest?) = json(JsonObject(
        "inside" to JsonBool(g != null), "screen" to JsonBool(g != null && screens != null), "sign" to g?.let { JsonText(it.sign) }, "texts" to texts(),
        "scan" to JsonBool(scans()), "password" to JsonBool(entry() == Entry.PASSWORD), "open" to JsonBool(entry() == Entry.OPEN), "shut" to JsonBool(access.shut),
    ))

    private fun waiting(r: HttpRequest): HttpResponse {
        val (secret, text) = access.page(Access.nameOf(r.headers["user-agent"]), r.remote.hostAddress.orEmpty()) ?: throw HttpProblem(429)
        return json(JsonObject("code" to JsonArray(code(text).orEmpty().map(::JsonText)).takeIf { scans() }, "seconds" to JsonNumber(Access.CODE_LIFE / 1000))).with("Set-Cookie" to cookie(WAITING, secret, 180))
    }

    private fun claim(r: HttpRequest) = when (val c = access.claim(r.cookie(name(WAITING)), r.remote.hostAddress.orEmpty())) {
        is Access.Claim.In -> welcome(c.guest)
        is Access.Claim.Wait -> json(JsonObject("left" to JsonNumber(c.left)))
        Access.Claim.Refused -> json(JsonObject("refused" to JsonBool(true)))
        Access.Claim.Gone -> json(JsonObject("gone" to JsonBool(true)))
    }

    private fun welcome(g: Guest) = json(JsonObject("sign" to JsonText(g.sign))).with("Set-Cookie" to cookie(SESSION, g.token, null)).also { used = clock() }

    private fun login(r: HttpRequest, b: JsonObject) = when (val l = access.login(b.word("password"), Access.nameOf(r.headers["user-agent"]), r.remote.hostAddress.orEmpty())) {
        is Access.Login.In -> welcome(l.guest)
        is Access.Login.Slow -> json(JsonObject("slow" to JsonNumber(l.left)))
        Access.Login.Wrong -> json(JsonObject("wrong" to JsonBool(true)))
        Access.Login.Shut -> json(JsonObject("shut" to JsonBool(true)))
        Access.Login.Off -> throw HttpProblem(403)
    }

    private fun ask(r: HttpRequest) = json(JsonObject("number" to access.ask(r.cookie(name(WAITING)), r.remote.hostAddress.orEmpty())?.let { JsonNumber(it.toLong()) }))

    // ---------------------------------------------------------------- guardare

    private fun HttpRequest.at() = query["at"] ?: throw HttpProblem(400)

    private fun list(r: HttpRequest) = r.at().let { json(listing(shelf(it).open(it))) }

    /** Un canale che resta aperto (Server-Sent Events): una riga ogni volta che sul telefono cambia qualcosa, senza dire che cosa. */
    private fun events(g: Guest): HttpResponse {
        val me = Listener(g)
        var seen = 0L
        return HttpResponse(200, listOf("Content-Type" to "text/event-stream"), -1, { lock.withLock { listeners -= me } }) { out ->
            lock.withLock {
                seen = changes
                listeners += me
                // ognuno tiene un collegamento: una pagina nuova prende il posto della più vecchia dello stesso browser
                listeners.filter { it.guest === g }.dropLast(LISTENERS).forEach { it.over = true }
                news.signalAll()
            }
            var line = ":\n\n"
            while (true) {
                out.write(line.toByteArray())
                out.flush()
                // tanti file cambiati insieme sono un avviso solo
                Thread.sleep(GATHER)
                val over = lock.withLock {
                    var left = BEAT * 1_000_000
                    while (changes == seen && !me.over && left > 0) left = news.awaitNanos(left)
                    // senza novità si scrive lo stesso, per accorgersi di chi se n'è andato
                    line = if (changes == seen) ":\n\n" else "data:1\n\n"
                    seen = changes
                    me.over
                }
                if (over || !g.inside) return@HttpResponse
            }
        }
    }

    private fun search(r: HttpRequest, g: Guest): Opened {
        val q = r.query["q"]?.trim().orEmpty()
        if (q.isEmpty() || q.length > 200) throw HttpProblem(400)
        return shelf(r.at()).search(q, Progress { _, _, _ -> if (!g.inside) throw CancellationException() })
    }

    private fun spots() = json(JsonObject(*parts.map { s ->
        s.top to JsonArray(s.spots().map { JsonObject("at" to JsonText(it.at), "name" to JsonText(it.name), "star" to JsonBool(it.star), "total" to JsonNumber(it.total), "free" to JsonNumber(it.free)) })
    }.toTypedArray()))

    private fun bin(r: HttpRequest) = shelf(r.at()).bin().let { bin ->
        json(JsonObject("locked" to JsonBool(bin.locked), "items" to JsonArray(bin.items.map { x ->
            JsonObject("at" to JsonText(x.at), "name" to JsonText(x.name), "folder" to JsonBool(x.folder), "size" to JsonNumber(x.size), "modified" to JsonNumber(x.deleted), "from" to JsonText(x.from),
                "kind" to JsonText(if (x.folder) "folder" else Category.of(x.name)?.name?.lowercase() ?: "other"), "picture" to JsonBool(false))
        })))
    }

    private fun listing(o: Opened) = JsonObject(
        "trail" to JsonArray(o.trail.map { (at, name) -> JsonObject("at" to JsonText(at), "name" to JsonText(name)) }),
        "items" to JsonArray(o.items.map(::item)), "more" to JsonBool(o.more),
    )

    private fun item(x: Item): JsonObject = JsonObject("at" to JsonText(x.at), "name" to JsonText(x.name), "folder" to JsonBool(x.folder), "size" to JsonNumber(x.size), "modified" to JsonNumber(x.modified),
        "kind" to JsonText(when {
            x.folder -> "folder"
            x.document -> "document"
            else -> Category.of(x.name)?.name?.lowercase() ?: "other"
        }),
        "montage" to JsonBool(true).takeIf { x.montage }, "view" to viewOf(x)?.let(::JsonText), "picture" to JsonBool(pictured(x)))

    private fun viewOf(x: Item): String? {
        val extension = FileTypes.extensionOf(x.name)
        val type = FileTypes.of(x.name)
        return when {
            x.folder -> null
            x.document -> "text"
            INLINE[extension]?.startsWith("image/") == true -> "image"
            type?.kind == FileKind.PHOTO -> "picture"
            extension !in INLINE -> if (type?.reader in READABLE) "text" else null
            else -> type?.kind?.name?.lowercase()
        }
    }

    private fun pictured(x: Item) = x.picture != null && (x.document || Category.of(x.name) in PICTURED || FileTypes.of(x.name)?.kind == FileKind.PDF)

    private fun small(r: HttpRequest, g: Guest): HttpResponse = r.at().let { at ->
        ready(g, at) { shelf -> HttpResponse.bytes(200, "image/webp", picture(shelf.picture(at), if (r.query["large"] == "1") LARGE else SMALL) ?: throw HttpProblem(404)) }
    }

    /** Una risposta già tutta in memoria, presa da [at]: se entra in cassaforte mentre la si prepara, o prima che parta, non esce. */
    private fun ready(g: Guest, at: String, make: (Shelf) -> HttpResponse): HttpResponse {
        val shelf = shelf(at)
        val origins = shelf.origins(at)
        val passage = Passage { g.inside }
        passage.from(origins)
        sending += passage
        try {
            val a = make(shelf)
            if (passage.stopped || !origins.first().exists()) throw Missing()
            return HttpResponse(a.status, a.headers, a.length, { sending -= passage }) { out ->
                passage.check()
                a.write(out)
            }
        } catch (e: Throwable) {
            sending -= passage
            throw e
        }
    }

    private fun text(r: HttpRequest, g: Guest): HttpResponse = r.at().let { at -> ready(g, at) { text(it, at) } }

    private fun text(shelf: Shelf, at: String): HttpResponse {
        shelf.note(at)?.let { return HttpResponse.bytes(200, TEXT, it.text.toByteArray()) }
        val s = shelf.serve(at)
        val bytes = s.source.inputStream().use { input -> ByteArray(minOf(s.size, MAX_TEXT).toInt()).let { b -> var n = 0; while (n < b.size) { val k = input.read(b, n, b.size - n); if (k < 0) break; n += k }; b.copyOf(n) } }
        // un file che non è un testo lo diventa: caratteri strani, ma mai una pagina
        return HttpResponse.bytes(200, TEXT, String(bytes, TextFile(bytes).charset).toByteArray(), "X-Cut" to if (s.size > MAX_TEXT) "1" else "0")
    }

    private fun file(r: HttpRequest, g: Guest, s: Served): HttpResponse {
        val type = INLINE[FileTypes.extensionOf(s.name)].takeIf { s.make == null }
        // solo i tipi dell'elenco si mostrano; gli altri si scaricano, qualunque cosa dicano di essere
        val inline = type != null && r.query["save"] != "1"
        val headers = listOf("Content-Type" to if (inline) type!! else "application/octet-stream", "Content-Disposition" to disposition(if (inline) "inline" else "attachment", s.name),
            "Content-Security-Policy" to if (type == PDF && inline) PDF_POLICY else FILE_POLICY, "X-Frame-Options" to if (type == PDF && inline) "SAMEORIGIN" else "DENY")
        // quanto è lungo si sa solo scrivendolo
        if (s.make != null) return if (r.method == "HEAD") throw HttpProblem(405) else made(g, s, headers)
        val tag = "\"${java.lang.Long.toHexString(s.size)}-${java.lang.Long.toHexString(s.modified)}\""
        val range = r.headers["range"]?.takeIf { r.headers["if-range"].let { t -> t == null || t == tag } }?.let { part(it, s.size) }
        val more = headers + ("Accept-Ranges" to "bytes") + ("ETag" to tag)
        if (range != null && range.isEmpty()) return HttpResponse(416, listOf("Content-Range" to "bytes */${s.size}"), 0) {}
        val from = range?.first ?: 0
        val length = if (range == null) s.size else range.last - range.first + 1
        return HttpResponse(if (range == null) 200 else 206, if (range == null) more else more + ("Content-Range" to "bytes $from-${range.last}/${s.size}"), length) { out ->
            out(g) { passage ->
                passage.from(s.origins)
                RandomAccessFile(s.source, "r").use { f ->
                    f.seek(from)
                    pour(passage, length, out) { b, n -> f.read(b, 0, n) }
                }
            }
        }
    }

    /** Un documento: si scrive adesso in una copia di lavoro, e finito di mandarla non c'è più. */
    private fun made(g: Guest, s: Served, headers: List<Pair<String, String>>): HttpResponse {
        val copy = WorkFiles.file("web", "casadoc")
        // già mentre si scrive può entrare in cassaforte
        val passage = Passage { g.inside }
        passage.from(s.origins)
        sending += passage
        var input: InputStream? = null
        fun leave() {
            sending -= passage
            input?.close()
            copy.delete()
        }
        try {
            s.make!!.invoke(copy)
            if (passage.stopped) throw Missing()
            val opened = copy.inputStream().also { input = it }
            val length = copy.length()
            // aperta, si legge anche se il suo nome non c'è più: così non resta niente comunque vada
            copy.delete()
            return HttpResponse(200, headers, length, ::leave) { out -> worked { pour(passage, length, out) { b, n -> opened.read(b, 0, n) } } }
        } catch (e: Throwable) {
            leave()
            throw e
        }
    }

    private fun out(g: Guest, block: (Passage) -> Unit) = worked {
        val passage = Passage { g.inside }
        sending += passage
        try {
            block(passage)
        } finally {
            sending -= passage
        }
    }

    // chi scollega o chiude in cassaforte ferma anche un file già a metà
    private fun pour(passage: Passage, length: Long, out: OutputStream, read: (ByteArray, Int) -> Int) {
        val buffer = ByteArray(64 * 1024)
        var left = length
        while (left > 0) {
            passage.check()
            val n = read(buffer, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw IOException("il file è cambiato")
            out.write(buffer, 0, n)
            left -= n
        }
    }

    // ---------------------------------------------------------------- aprire

    /** Dice come si mostra un file, guardando dentro e non al nome, e prepara quello che serve: un biglietto per la cornice, un archivio aperto. */
    private fun open(g: Guest, b: JsonObject): HttpResponse {
        val at = b.word("at")
        val shelf = shelf(at)
        fun told(kind: String, id: String?, edit: Boolean, vararg more: Pair<String, JsonValue?>) = json(JsonObject("kind" to JsonText(kind), "id" to id?.let(::JsonText), "edit" to JsonBool(edit), *more))
        val note = shelf.note(at)
        if (note != null) {
            val o = openings.page(g, shelf.origins(at)) { Readers.open(BytesContent("${note.title}.md", note.text.toByteArray()), "${note.title}.md") }
            return told("note", o.id, note.canEdit, "items" to JsonArray(note.items.map(::item)), "empty" to JsonBool(note.text.isBlank()))
        }
        val s = shelf.serve(at)
        val head = s.source.inputStream().use { input -> ByteArray(FileTypes.HEAD).let { it.copyOf(input.fill(it)) } }
        val kind = FileTypes.kindOf(head, s.name)
        val edit = shelf !== inner && Edits.can(s.name, kind, s.size)
        // il browser mostra da sé quello che dice il nome: se dentro è altro, lo mostra l'app
        val own = INLINE[FileTypes.extensionOf(s.name)]
        return when (kind) {
            FileKind.PHOTO -> told(if (own?.startsWith("image/") == true) "image" else "picture", null, false)
            FileKind.VIDEO -> told("video", null, false)
            FileKind.AUDIO -> told("audio", null, false)
            FileKind.PDF -> {
                val pages = if ((b["leaves"] as? JsonBool)?.value == true || own != PDF) leaves(s.source) ?: return told("none", null, false) else return told("pdf", null, false)
                told("leaves", openings.leaves(g, s.origins, pages).id, false, "sizes" to JsonArray((0 until pages.count).map { i -> (pages.size(i) ?: (0 to 0)).let { (w, h) -> JsonArray(listOf(JsonNumber(w.toLong()), JsonNumber(h.toLong()))) } }))
            }
            FileKind.ARCHIVE -> try {
                told("archive", openings.archive(g, s.origins, s.source, b["password"].text?.ifEmpty { null }).id, false)
            } catch (e: PasswordException) {
                told("password", null, false, "wrong" to JsonBool(e.wrong))
            }
            FileKind.PAGE -> told("page", openings.page(g, s.origins) { Readers.open(s.source, s.name) }.id, edit)
            FileKind.OTHER -> told("none", null, false)
        }
    }

    private fun archive(r: HttpRequest, g: Guest): HttpResponse {
        val o = openings.of(r.query["id"].orEmpty(), g)
        val a = o.archive ?: throw Missing()
        val all = a.list(r.query["path"].orEmpty())
        return guarded(o, json(JsonObject("more" to JsonBool(a.truncated || all.size > Shelf.MAX_FOUND), "cut" to JsonBool(a.cut), "items" to JsonArray(all.take(Shelf.MAX_FOUND).filter { !namedBackup(it.name) }.map { e ->
            JsonObject("path" to JsonText(e.path), "name" to JsonText(e.name), "folder" to JsonBool(e.folder), "size" to JsonNumber(e.size), "modified" to JsonNumber(e.modified),
                "kind" to JsonText(if (e.folder) "folder" else Category.of(e.name)?.name?.lowercase() ?: "other"), "picture" to JsonBool(false))
        }))))
    }

    /** Estrae un file di un archivio, o l'allegato di una pagina: è un file come gli altri, che si apre e si scarica. */
    private fun within(g: Guest, b: JsonObject): HttpResponse {
        val o = openings.of(b.word("id"), g)
        val path = b["path"].text
        val number = (b["attachment"] as? JsonNumber)?.raw?.toIntOrNull()
        val archive = o.archive
        val item = try {
            if (archive != null && path != null) {
                val e = archive.list(path.substringBeforeLast('/', "")).firstOrNull { it.path == path && !it.folder } ?: throw Missing()
                inner.add(g, archive.diskName(e), o.origins, o.passage) { archive.extract(e, it) }
            } else {
                val page = o.page ?: throw Missing()
                inner.add(g, Library.realName(b.word("name")), o.origins, o.passage) { page.extract(number ?: throw HttpProblem(400), it) }
            }
        } catch (e: PasswordException) {
            return json(JsonObject("password" to JsonBool(true), "wrong" to JsonBool(e.wrong)))
        } catch (e: UnreadableException) {
            throw FileProblem(UiText.plain(e.message.orEmpty()))
        }
        return guarded(o, json(item(item)))
    }

    private fun leaf(r: HttpRequest, g: Guest): HttpResponse {
        val o = openings.of(r.query["id"].orEmpty(), g)
        val index = r.query["n"]?.toIntOrNull() ?: throw HttpProblem(400)
        val all = o.leaves ?: throw Missing()
        if (index !in 0 until all.count) throw Missing()
        return guarded(o, HttpResponse.bytes(200, "image/webp", all.image(index, LARGE) ?: throw HttpProblem(404)))
    }

    /** [a], preparata da [o]: se intanto è entrato in cassaforte non esce. */
    private fun guarded(o: Openings.Opening, a: HttpResponse): HttpResponse {
        if (!o.present) throw Missing()
        return HttpResponse(a.status, a.headers, a.length) { out ->
            o.passage.check()
            a.write(out)
        }
    }

    private fun edit(g: Guest, b: JsonObject): HttpResponse {
        val at = b.word("at")
        return ready(g, at) { shelf ->
            val d = Edits.open(shelf, at, (b["text"] as? JsonBool)?.value == true)
            val id = if (d.table != null) null else openings.editor(g, shelf.origins(at), Edits.start(d, words())).id
            json(JsonObject("digest" to JsonText(d.digest), "base" to JsonText(d.raw), "id" to id?.let(::JsonText), "table" to d.table?.let(Edits::table)))
        }
    }

    // ---------------------------------------------------------------- zip

    private fun prepare(g: Guest, b: JsonObject): HttpResponse {
        val ats = b.ats()
        val pack = shelf(ats).pack(ats)
        val entries = pack.entries
        val now = clock()
        zips.values.removeAll { now > it.until || !it.guest.inside }
        if (zips.size >= 20) throw HttpProblem(429)
        val first = entries.firstOrNull() ?: throw Missing()
        val name = if (ats.size == 1) first.path.substringBefore('/') else "CasaDoc"
        val ticket = java.util.UUID.randomUUID().toString()
        zips[ticket] = Zip(g, Library.realName(name) + ".zip", entries, now + 60_000)
        return json(JsonObject("ticket" to JsonText(ticket), "skipped" to pack.skipped.takeIf { it > 0 }?.let { JsonNumber(it.toLong()) }))
    }

    private fun zip(r: HttpRequest, g: Guest): HttpResponse {
        // un HEAD non deve consumarlo
        if (r.method != "GET") throw HttpProblem(405)
        val z = zips.remove(r.query["ticket"].orEmpty())?.takeIf { it.guest === g && clock() <= it.until } ?: throw HttpProblem(404)
        return HttpResponse(200, listOf("Content-Type" to "application/zip", "Content-Disposition" to disposition("attachment", z.name), "Content-Security-Policy" to FILE_POLICY), -1) { out ->
            out(g) { passage ->
                // chi chiude lo ZIP lo finisce: se qualcosa va storto non si chiude, e il browser vede che è interrotto
                val zip = MixedZip(out.buffered(64 * 1024))
                for (e in z.entries) {
                    passage.check()
                    val s = e.served
                    zip.setLevel(if (s != null && Category.of(s.name).let { it == null || it == Category.DOCUMENTS && s.make == null }) Deflater.BEST_SPEED else Deflater.NO_COMPRESSION)
                    zip.putNextEntry(ZipEntry(if (s == null) "${e.path}/" else e.path).apply { time = e.modified })
                    if (s != null) put(passage, s, zip)
                    zip.closeEntry()
                }
                zip.finish()
                zip.flush()
            }
        }
    }

    private fun put(passage: Passage, s: Served, zip: ZipOutputStream) {
        passage.from(s.origins)
        if (s.make == null) return s.source.inputStream().use { passage.watched(it).copyTo(zip, 64 * 1024) }
        passage.through(WorkFiles.file("web", "casadoc")) { piece ->
            try {
                s.make.invoke(piece)
            } catch (e: Exception) {
                // intanto è finito nel Cestino o in Cassaforte: la risposta è già partita, e si può solo interromperla
                throw IOException("non c'è più", e)
            }
            piece.inputStream().use { passage.watched(it).copyTo(zip, 64 * 1024) }
        }
    }

    // ---------------------------------------------------------------- cambiare

    private fun transfer(g: Guest, b: JsonObject, move: Boolean): HttpResponse {
        val ats = b.ats()
        val to = b.word("to")
        val from = shelf(ats)
        val into = shelf(to)
        if (from !== into && move) throw FileProblem(UiText(R.string.web_only_copy))
        return lasting(g) { progress, passage -> if (from === into) into.transfer(ats, to, move, progress, passage) else across(from.pack(ats), into, to, progress, passage) }
    }

    /** Copia da una parte all'altra. Come per tutto, un nome già preso prende un numero. */
    private fun across(pack: Pack, into: Shelf, to: String, progress: Progress, passage: Passage): Done {
        if (pack.skipped > 0) throw FileProblem(UiText(R.string.web_backup_inside, pack.entries.firstOrNull()?.path?.substringBefore('/').orEmpty()))
        val total = pack.entries.sumOf { it.served?.size ?: 0 }
        into.room(to, total)
        val folders = HashMap<String, String>()
        val made = ArrayList<String>()
        var done = 0L
        var problem: String? = null
        try {
            for (e in pack.entries) {
                progress.step(done, total, e.path)
                val top = '/' !in e.path
                val at = if (top) to else folders[e.path.substringBeforeLast('/')] ?: throw Missing()
                val name = e.path.substringAfterLast('/')
                val s = e.served
                if (s == null) {
                    into.folder(at, name, true).let {
                        folders[e.path] = it
                        if (top) made += it
                    }
                    continue
                }
                passage.from(s.origins)
                // se l'originale non c'è più è entrato in cassaforte, o nel Cestino
                fun sure() {
                    passage.check()
                    if (!s.origins.first().exists()) throw Missing()
                }
                fun put(f: File) = f.inputStream().use { input ->
                    val counted = object : FilterInputStream(passage.watched(input)) {
                        override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also {
                            if (it > 0) done += it
                            progress.step(done, total, name)
                        }
                    }
                    into.receive(at, name, f.length(), s.modified, counted, ::sure)
                }
                val landed = if (s.make == null) put(s.source) else passage.through(WorkFiles.file("web", "casadoc")) { piece ->
                    s.make.invoke(piece)
                    put(piece)
                }
                if (top) made += landed.at
            }
        } catch (e: Exception) {
            // quello che è già arrivato resta, e si può annullare
            if (made.isEmpty()) throw e
            problem = if (e is CancellationException && !passage.stopped) UiText(R.string.common_cancelled).toString() else if (e is Missing || e is CancellationException) UiText(R.string.common_file_gone).toString() else explain(e).toString()
        }
        return Done(made.size, problem) { p, _ -> into.trash(made, p) }
    }

    private fun folder(g: Guest, b: JsonObject): HttpResponse {
        val at = b.word("at")
        val shelf = shelf(at)
        val name = b.word("name")
        // chi carica una cartella intera prima chiede che cosa fare di quella che c'è già
        if ((b["ask"] as? JsonBool)?.value == true) shelf.child(at, name, true)?.let { return json(JsonObject("taken" to JsonText(it.at), "folder" to JsonBool(it.folder))) }
        val made = shelf.folder(at, name, (b["free"] as? JsonBool)?.value == true)
        remember(g, { p, _ -> shelf.trash(listOf(made), p) }, b["batch"].text)
        return json(JsonObject("at" to JsonText(made)))
    }

    /** Tiene come si annulla quello che [g] ha appena fatto. */
    private fun remember(g: Guest, undo: Undo?, batch: String? = null) {
        undo ?: return
        val all = steps.getOrPut(g) { ArrayDeque() }
        synchronized(all) {
            val last = all.lastOrNull()
            if (batch != null && last?.batch == batch) last.undo += undo else all += Step(batch, arrayListOf(undo))
            while (all.size > MAX_STEPS) all.removeFirst()
        }
    }

    private fun undo(g: Guest): HttpResponse {
        val step = steps[g]?.let { all -> synchronized(all) { all.removeLastOrNull() } }
        return lasting(g, keep = false) { progress, passage ->
            if (step == null) throw FileProblem(UiText(R.string.web_nothing_to_undo))
            var done = 0
            var problem: String? = null
            // dall'ultimo: quello che è arrivato dentro una cartella nuova prima di lei
            for (u in step.undo.reversed()) try {
                val d = u(progress, passage)
                done += d.done
                problem = problem ?: d.problem
            } catch (e: Missing) {
                problem = problem ?: UiText(R.string.common_file_gone).toString()
            } catch (e: Exception) {
                if (e !is ShownProblem) throw e
                problem = problem ?: e.text.toString()
            }
            Done(done, problem)
        }
    }

    /** Un'operazione che può durare: una riga di JSON ogni tanto dice a che punto è, l'ultima com'è finita. Se il browser se ne va si annulla. */
    private fun lasting(g: Guest, keep: Boolean = true, block: (Progress, Passage) -> Done) = HttpResponse(200, listOf("Content-Type" to "application/x-ndjson"), -1) { out ->
        out(g) { passage ->
            var shown = 0L
            fun line(o: JsonObject) {
                out.write((Json.compact(o) + "\n").toByteArray())
                out.flush()
            }
            fun ended(count: Int, problem: String?, undo: Boolean = false) = JsonObject("count" to JsonNumber(count.toLong()), "error" to problem?.let(::JsonText), "undo" to JsonBool(undo))
            fun gone() = UiText(R.string.common_file_gone).toString()
            val end = try {
                block(Progress { done, total, _ ->
                    passage.check()
                    val now = clock()
                    if (now - shown > 400) {
                        shown = now
                        try {
                            line(JsonObject("done" to JsonNumber(done), "total" to JsonNumber(total)))
                        } catch (e: IOException) {
                            throw CancellationException()
                        }
                    }
                }, passage).let {
                    if (keep) remember(g, it.undo)
                    ended(it.done, it.problem ?: if (passage.stopped) gone() else null, keep && it.undo != null)
                }
            } catch (e: Missing) {
                ended(0, gone())
            } catch (e: CancellationException) {
                ended(0, if (passage.stopped) gone() else UiText(R.string.common_cancelled).toString())
            } catch (e: Exception) {
                ended(0, explain(e).toString())
            }
            line(end)
        }
    }

    // ---------------------------------------------------------------- ricevere

    private fun part(id: String?) = uploads[id.orEmpty()] ?: throw Missing()

    /** Come va un arrivo: quanti byte ci sono, e se ha già il suo nome. */
    private fun about(p: Uploads.Part) = JsonObject("id" to JsonText(p.id), "have" to JsonNumber(p.have), "size" to JsonNumber(p.size), "name" to JsonText(p.landed?.name ?: p.name),
        "done" to JsonBool(p.landed != null), "error" to p.problem?.let { JsonText(it.toString()) }, "stopped" to p.stopped?.let { JsonText(it.toString()) })

    /** Comincia un arrivo. Con un nome già preso non fa niente e lo dice, finché chi carica non ha scelto. */
    private fun begin(g: Guest, b: JsonObject): HttpResponse {
        val at = b.word("at")
        val shelf = shelf(at)
        val name = b.word("name")
        fun number(name: String) = (b[name] as? JsonNumber)?.raw?.toLongOrNull()?.takeIf { it >= 0 }
        val how = b.word("how")
        if (how !in setOf("ask", "both", "replace")) throw HttpProblem(400)
        if (how == "ask") shelf.child(at, name, false)?.let { return json(JsonObject("taken" to JsonBool(true), "folder" to JsonBool(it.folder), "size" to JsonNumber(it.size), "modified" to JsonNumber(it.modified))) }
        return json(about(uploads.start(g, shelf, at, name, number("size") ?: throw HttpProblem(400), number("modified")?.takeIf { it > 0 }, how == "replace", b["batch"].text.orEmpty().take(100))))
    }

    /** Il resto di un file, da dove si era rimasti: se non è lì dice dove, e si ricomincia da quel punto. */
    private fun upload(r: HttpRequest, g: Guest): HttpResponse {
        if ("content-length" !in r.headers) throw HttpProblem(400)
        val p = part(r.query["id"])
        val from = r.query["from"]?.toLongOrNull()?.takeIf { it >= 0 } ?: throw HttpProblem(400)
        val before = p.landed
        if (!uploads.fill(g, p, from, r.long())) return json(about(p)).let { if (p.landed != null) it else HttpResponse(409, it.headers, it.length, it.closed, it.write) }
        if (before == null) p.landed?.let { remember(g, it.undo, p.batch) }
        return json(about(p))
    }

    // ---------------------------------------------------------------- aiuti

    private fun body(r: HttpRequest, max: Int = MAX_BODY): JsonObject {
        if (r.headers["content-type"] != "application/json") throw HttpProblem(403)
        return try {
            Json.parse(r.small(max).decodeToString(throwOnInvalidSequence = true)) as? JsonObject
        } catch (e: JsonException) {
            null
        } catch (e: CharacterCodingException) {
            null
        } ?: throw HttpProblem(400)
    }

    private fun JsonObject.word(name: String) = this[name].text ?: throw HttpProblem(400)

    private fun JsonObject.ats(): List<String> = (this["at"] as? JsonArray)?.items?.map { it.text ?: throw HttpProblem(400) }?.distinct()?.takeIf { it.isNotEmpty() } ?: throw HttpProblem(400)

    private fun asset(name: String, type: String) = HttpResponse.bytes(200, type, asset(name))

    private fun json(value: JsonValue) = HttpResponse.bytes(200, JSON, Json.compact(value).toByteArray())

    private fun ok(vararg headers: Pair<String, String>) = json(JsonObject()).with(*headers)

    private fun problem(status: Int, text: UiText) = HttpResponse.bytes(status, JSON, Json.compact(JsonObject("error" to JsonText(text.toString()))).toByteArray())

    private fun explain(e: Exception) = (e as? ShownProblem)?.text ?: UiText(if (e is IOException) R.string.files_failed_io else R.string.files_failed)

    /** Le regole che valgono per ogni risposta; quelle di un file, più strette, le ha già lui. */
    private fun secured(r: HttpResponse): HttpResponse {
        val own = r.headers.map { it.first }.toSet()
        return r.with(*RULES.filter { it.first !in own }.toTypedArray())
    }

    companion object {
        private const val SESSION = "in"
        private const val WAITING = "out"
        private const val TEXT = "text/plain; charset=utf-8"
        private const val JSON = "application/json; charset=utf-8"
        private const val PDF = "application/pdf"
        private const val SMALL = 320
        private const val LARGE = 1600
        private const val MAX_TEXT = 1L shl 20
        // qualche migliaio di file scelti insieme
        private const val MAX_BODY = 1 shl 20
        // un testo di un megabyte due volte, coi suoi segni scritti per esteso
        private const val MAX_SAVE = 8 shl 20
        private const val MAX_STEPS = 20
        // un browser apre al più sei collegamenti verso lo stesso posto
        private const val LISTENERS = 3
        private const val GATHER = 300L
        private const val BEAT = 10_000L
        /** Quello che chiunque può leggere: la pagina, senza niente del telefono. */
        private val ASSETS = listOf("page.css" to "text/css; charset=utf-8", "screen.css" to "text/css; charset=utf-8", "icon.svg" to "image/svg+xml").plus(
            listOf("page", "base", "door", "files", "list", "detail", "actions", "uploads", "look", "edit", "table", "screen").map { "$it.js" to "text/javascript; charset=utf-8" }).associate { (name, type) -> "/$name" to type }
        private val READABLE = setOf(Reader.TEXT, Reader.CSV, Reader.WEB)
        private val PICTURED = setOf(Category.PHOTOS, Category.VIDEOS, Category.AUDIO)

        private val RULES = listOf(
            "Content-Security-Policy" to "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; media-src 'self' blob:; connect-src 'self'; frame-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
            "X-Frame-Options" to "DENY", "X-Content-Type-Options" to "nosniff", "Referrer-Policy" to "no-referrer", "Cache-Control" to "no-store",
            "Cross-Origin-Resource-Policy" to "same-origin", "Cross-Origin-Opener-Policy" to "same-origin",
        )

        // un file aperto da solo sta in una pagina a parte, senza script e senza la sessione di chi guarda
        private const val FILE_POLICY = "sandbox; default-src 'none'; style-src 'unsafe-inline'; img-src data:; media-src 'self'; frame-ancestors 'none'"
        // il lettore di PDF dei browser non parte in una pagina chiusa così; un PDF non è una pagina, e i suoi script non vedono il sito
        private const val PDF_POLICY = "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'self'"

        /** Quello che un browser mostra da sé, col tipo che gli si dice: HTML non c'è, e SVG solo come immagine. */
        private val INLINE = mapOf(
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "jpe" to "image/jpeg", "jfif" to "image/jpeg", "png" to "image/png", "apng" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
            "bmp" to "image/bmp", "avif" to "image/avif", "ico" to "image/x-icon", "svg" to "image/svg+xml",
            "mp4" to "video/mp4", "m4v" to "video/mp4", "mov" to "video/mp4", "webm" to "video/webm", "mkv" to "video/x-matroska", "3gp" to "video/3gpp",
            "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/ogg", "wav" to "audio/wav", "flac" to "audio/flac",
            "pdf" to PDF,
        )

        /** Un nome qualunque in un'intestazione: semplice per chi è vecchio, intero e codificato per gli altri. */
        internal fun disposition(how: String, name: String): String {
            val plain = name.map { if (it in ' '..'~' && it !in "\"\\%;/") it else '_' }.joinToString("")
            val full = name.toByteArray().joinToString("") { b -> (b.toInt() and 0xff).let { c -> if (c.toChar() in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._") "${c.toChar()}" else "%%%02X".format(c) } }
            return "$how; filename=\"$plain\"; filename*=UTF-8''$full"
        }

        /** Un intervallo solo, `bytes=da-a`; null se non si capisce (allora si manda tutto), vuoto se è fuori dal file. */
        internal fun part(text: String, size: Long): LongRange? {
            val m = Regex("bytes=(\\d{0,18})-(\\d{0,18})").matchEntire(text) ?: return null
            val (a, b) = m.destructured
            if (a.isEmpty()) return if (b.isEmpty()) null else if (b.toLong() == 0L || size == 0L) LongRange.EMPTY else maxOf(0, size - b.toLong()) until size
            val from = a.toLong()
            val to = if (b.isEmpty()) size - 1 else minOf(b.toLong(), size - 1)
            if (b.isNotEmpty() && b.toLong() < from) return null
            return if (from >= size) LongRange.EMPTY else from..to
        }
    }
}
