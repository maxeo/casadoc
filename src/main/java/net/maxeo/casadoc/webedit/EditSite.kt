package net.maxeo.casadoc.webedit

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.commands.BadCommand
import net.maxeo.casadoc.commands.Commands
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.PhotoCommands
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.soundedit.SoundCommands
import net.maxeo.casadoc.soundedit.SoundPauses
import net.maxeo.casadoc.studio.VideoCommands
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import net.maxeo.casadoc.web.HttpRequest
import net.maxeo.casadoc.web.HttpResponse
import net.maxeo.casadoc.web.Missing
import net.maxeo.casadoc.web.Shelf
import net.maxeo.casadoc.web.WebSite
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Un salvataggio in corso, o l'ultimo finito: [code] è quello della richiesta. */
class Saving(val code: String?, private val here: () -> Boolean) {
    @Volatile var at = 0L to 1000L
        private set

    /** L'ultima riga da mandare. */
    @Volatile var end: JsonObject? = null
    val over = CountDownLatch(1)
    val progress = Progress { done, total, _ ->
        if (!here()) throw CancellationException()
        at = done to total
    }

    fun stop() = progress.cancel()
}

/** Com'è andato un tentativo di aprire. */
sealed interface Opening {
    class Ready(val seat: Seat) : Opening

    /** Lo sta modificando [browser], o il telefono se è null. */
    class Held(val browser: String?) : Opening

    /** C'è già una modifica a metà. */
    class Unfinished(val draft: String) : Opening
}

/** Chi tiene le sessioni. Quello che è `suspend` si chiama dal thread principale. */
interface Editing {
    suspend fun open(guest: Guest, what: JsonObject, shelf: (String) -> Shelf): Opening
    suspend fun claim(guest: Guest, what: JsonObject, shelf: (String) -> Shelf): Boolean
    suspend fun close(seat: Seat, keep: Boolean)
    fun seat(id: String): Seat?

    /** Butta la modifica a metà [draft]; falso se non c'è, o se da lì non si vede. */
    suspend fun drop(draft: String, shelf: (String) -> Shelf): Boolean

    /** Bloccante. */
    fun unfinished(shelf: (String) -> Shelf): JsonObject
    fun forget(files: Collection<File>)
}

/**
 * Gli editor dal browser. Le strade sono solo quelle di [find]; una sessione vale solo per chi l'ha aperta, e per gli altri è come se non ci fosse. I comandi sono
 * quelli di [BrowserCommands], coi limiti che ha anche l'app.
 */
class EditSite(private val editing: Editing, shelves: List<Shelf>, private val clock: () -> Long, private val main: CoroutineDispatcher = Dispatchers.Main) : Routes {
    private val shelves = shelves.associateBy { it.top }
    private fun shelf(at: String): Shelf = shelves[at.substringBefore(':')] ?: throw Missing()

    private val ways = mapOf(
        "commands" to look { r, _ -> json(commands(r.query["kind"])) },
        "texts" to look { r, _ -> json(editTexts(r.query["kind"].orEmpty()) ?: throw HttpProblem(400)) },
        "unfinished" to look { _, _ -> json(editing.unfinished(::shelf)) },
        "state" to look { r, g -> state(seat(r.query["id"], g)) },
        "picture" to look { r, g -> seat(r.query["id"], g).let { s -> image("image/png", s.picture(r.query["layer"] ?: throw HttpProblem(400))) } },
        "selection" to look { r, g -> seat(r.query["id"], g).let { s -> image("image/png", s.selection(box(r.query["box"]), (r.query["side"] ?: "1200").toIntOrNull() ?: throw HttpProblem(400))) } },
        "point" to look { r, g -> seat(r.query["id"], g).let { s -> json(s.point(Spot(number(r.query["x"]), number(r.query["y"]))) ?: throw HttpProblem(404)) } },
        "bars" to look { r, g -> seat(r.query["id"], g).let { s -> json(s.bars(r.query["layer"] ?: throw HttpProblem(400)) ?: throw HttpProblem(404)) } },
        "sample" to look { r, g -> seat(r.query["id"], g).let { s ->
            val effects = when (r.query["kind"]) { "filter" -> false; "style" -> true; else -> throw HttpProblem(400) }
            image("image/jpeg", s.sample(effects, r.query["name"]))
        } },
        "frame" to look { r, g -> seat(r.query["id"], g).let { s ->
            val at = (r.query["at"] ?: "0").toLongOrNull()?.takeIf { it >= 0 } ?: throw HttpProblem(400)
            image("image/jpeg", s.frame(r.query["file"] ?: throw HttpProblem(400), at, (r.query["side"] ?: "160").toIntOrNull() ?: throw HttpProblem(400), r.query["piece"]))
        } },
        "pieces" to look { r, g -> seat(r.query["id"], g).let { s ->
            val at = (r.query["at"] ?: "0").toLongOrNull()?.takeIf { it >= 0 } ?: throw HttpProblem(400)
            image("application/octet-stream", s.pieces(at, (r.query["side"] ?: "1600").toIntOrNull() ?: throw HttpProblem(400)))
        } },
        "formats" to look { r, g -> seat(r.query["id"], g).let { s -> json(s.formats(r.query["light"] == "1", r.query["compact"] == "1") ?: throw HttpProblem(404)) } },
        "hear" to Route(change = false, quiet = true) { r, g, _ -> answered { hear(seat(r.query["id"], g), g, r) } },
        "wave" to look { r, g -> seat(r.query["id"], g).let { s -> image("application/octet-stream", s.wave(r.query["file"] ?: throw HttpProblem(400))) } },
        "pauses" to look { r, g -> seat(r.query["id"], g).let { s ->
            val floor = number(r.query["floor"]).toFloat().takeIf { it in SoundPauses.FLOOR } ?: throw HttpProblem(400)
            val least = r.query["least"]?.toLongOrNull()?.takeIf { it in SoundPauses.LEAST } ?: throw HttpProblem(400)
            json(s.pauses(r.query["piece"], floor, least) ?: throw HttpProblem(404))
        } },
        "stream" to Route(change = false, quiet = true) { r, g, _ -> answered { stream(seat(r.query["id"], g), g) } },
        "open" to change(::open),
        "claim" to change { g, b -> json(JsonObject("given" to JsonBool(there { editing.claim(g, b, ::shelf) }))) },
        "answer" to change { g, b -> seat(b, g).let { s -> there { s.answer(b.word("asks"), b.yes("give")) } }.let { json(JsonObject()) } },
        "do" to change(::act),
        "step" to change { g, b -> seat(b, g).let { s ->
            s.once(code(b)) { if (!there { alive(s); s.step(b.word("way")) }) throw HttpProblem(400) }
            state(s)
        } },
        "view" to change { g, b -> seat(b, g).let { s ->
            seen(s, b)
            if (!there { alive(s); s.view(b) }) throw HttpProblem(400)
            json(JsonObject())
        } },
        "watch" to change { g, b -> watch(seat(b, g), g, b.time("at")) },
        "reached" to change { g, b -> seat(b, g).let { s -> there { s.reached(b.time("at")) } }.let { json(JsonObject()) } },
        "save" to change { g, b -> save(seat(b, g), g, b) },
        "drop" to change { _, b -> if (!there { editing.drop(b.word("draft"), ::shelf) }) throw Missing() else json(JsonObject()) },
        "close" to change { g, b -> seat(b, g).let { s -> there { if (b.yes("leaving")) leave(s) else editing.close(s, keep = !b.yes("discard")) } }.let { json(JsonObject()) } },
    )

    override fun find(path: String): Route? = if (path.startsWith(ROOT)) ways[path.removePrefix(ROOT)] else null

    override fun forget(files: Collection<File>) = editing.forget(files)

    // ---------------------------------------------------------------- chi, e su che cosa

    private fun look(block: (HttpRequest, Guest) -> HttpResponse) = Route(change = false) { r, g, _ -> answered { block(r, g) } }
    private fun change(block: (Guest, JsonObject) -> HttpResponse) = Route(change = true) { _, g, b -> answered { block(g, b) } }

    private fun answered(block: () -> HttpResponse) = try {
        block()
    } catch (e: BadCommand) {
        json(JsonObject("command" to JsonText(e.command), "field" to e.field?.let(::JsonText)), 400)
    } catch (e: SeatGone) {
        json(JsonObject("error" to JsonText(e.text.toString())), 410)
    }

    private fun <T> there(block: suspend () -> T): T = runBlocking { withContext(main) { block() } }

    private fun seat(id: String?, g: Guest): Seat {
        val s = editing.seat(id ?: throw HttpProblem(400))
        // di un'altra sessione non si dice nemmeno che c'è
        if (s == null || s.guest !== g) throw SeatGone(UiText(R.string.edit_closed))
        alive(s)
        s.touched = clock()
        s.leaving = false
        s.met = true
        return s
    }

    private fun seat(b: JsonObject, g: Guest) = seat(b["id"].text, g)
    private fun alive(s: Seat) = s.gone?.let { throw SeatGone(it) } ?: Unit
    private fun JsonObject.word(name: String) = this[name].text ?: throw HttpProblem(400)
    private fun JsonObject.time(name: String) = (this[name] as? JsonNumber)?.raw?.toLongOrNull()?.takeIf { it >= 0 } ?: throw HttpProblem(400)
    private fun code(b: JsonObject) = b["once"]?.let { c -> c.text?.takeIf { it.length in 1..64 } ?: throw HttpProblem(400) }
    private fun number(text: String?) = text?.toDoubleOrNull()?.takeIf(Double::isFinite) ?: throw HttpProblem(400)
    private fun box(text: String?) = text?.split(',')?.map(::number)?.let { b -> if (b.size == 4 && b[0] < b[2] && b[1] < b[3]) Box(b[0], b[1], b[2], b[3]) else throw HttpProblem(400) }
    private fun JsonObject.yes(name: String) = (this[name] as? JsonBool)?.value == true

    private fun seen(s: Seat, b: JsonObject) {
        (b["seen"] as? JsonNumber)?.raw?.toLongOrNull()?.takeIf { it >= 0 }?.let(s.channel::seen)
    }

    // ---------------------------------------------------------------- le strade

    private fun commands(kind: String?): JsonArray {
        fun of(all: Commands<*>, phone: Map<String, PhoneOnly>) = JsonArray(all.all.map { c -> phone[c.name]?.let { c.describe().with("phone", JsonText(it.name.lowercase())) } ?: c.describe() })
        return when (kind) {
            "photo" -> of(PhotoCommands, BrowserCommands.photoNot)
            "video" -> of(VideoCommands, BrowserCommands.videoNot)
            "audio" -> of(SoundCommands, BrowserCommands.audioNot)
            else -> throw HttpProblem(400)
        }
    }

    private fun open(g: Guest, b: JsonObject): HttpResponse = when (val o = there { editing.open(g, b, ::shelf) }) {
        is Opening.Ready -> state(o.seat)
        is Opening.Held -> json(JsonObject("held" to JsonObject("by" to JsonText(if (o.browser == null) "phone" else "browser"), "name" to o.browser?.let(::JsonText))))
        is Opening.Unfinished -> json(JsonObject("unfinished" to JsonText(o.draft)))
    }

    /** Chiusa o ricaricata non si distingue: coi passi da annullare si resta pronti per un poco, e intanto chi chiede il comando lo ha subito. */
    private fun leave(s: Seat) {
        alive(s)
        s.step("settle")
        s.channel.left()
        s.leaving = true
    }

    private fun state(s: Seat) = json(there { alive(s); s.state() }())

    private fun act(g: Guest, b: JsonObject): HttpResponse {
        val s = seat(b, g)
        seen(s, b)
        val orders = (b["orders"] as? JsonArray)?.items?.takeIf { it.size in 1..MOST } ?: throw HttpProblem(400)
        val live = b.yes("live")
        s.once(code(b)) { there { alive(s); s.act(orders, live) } }
        s.touched = clock()
        return if (live) json(JsonObject("revision" to JsonNumber(s.revision))) else state(s)
    }

    private fun image(type: String, bytes: ByteArray?) = HttpResponse.bytes(200, type, bytes ?: throw HttpProblem(404))

    /** L'audio com'è adesso, come un file WAV che non c'è: il browser ne chiede i pezzi che gli servono, e si calcolano mentre si mandano. */
    private fun hear(s: Seat, g: Guest, r: HttpRequest): HttpResponse {
        val stream = s.hear(r.query["v"]?.toLongOrNull() ?: throw HttpProblem(400)) ?: throw HttpProblem(404)
        val range = r.headers["range"]?.let { WebSite.part(it, stream.size) }
        val headers = listOf("Content-Type" to "audio/wav", "Accept-Ranges" to "bytes")
        if (range != null && range.isEmpty()) return HttpResponse(416, listOf("Content-Range" to "bytes */${stream.size}"), 0) {}
        val from = range?.first ?: 0
        val length = if (range == null) stream.size else range.last - range.first + 1
        return HttpResponse(if (range == null) 200 else 206, if (range == null) headers else headers + ("Content-Range" to "bytes $from-${range.last}/${stream.size}"), length) { out ->
            stream.write(from, length, object : OutputStream() {
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    // un originale entrato in Cassaforte, o chi è uscito: da subito non esce più niente
                    if (s.gone != null || !g.inside) throw IOException()
                    out.write(b, off, len)
                }
            })
        }
    }

    /** Il canale delle immagini e degli avvisi: resta aperto. */
    private fun stream(s: Seat, g: Guest) = HttpResponse(200, listOf("Content-Type" to "application/octet-stream"), -1) { out ->
        s.channel.write(out, { g.inside }) { there { if (s.gone == null) s.redraw() } }
        s.touched = clock()
    }

    /** Il montaggio che va, per MSE. La risposta comincia quando ci sono i primi byte: prima, un errore si può ancora dire. */
    private fun watch(s: Seat, g: Guest, at: Long): HttpResponse {
        val (film, revision) = there { alive(s); s.film(at) to s.revision }
        if (film == null) throw HttpProblem(400)
        val alive = { g.inside && s.gone == null }
        val type = film.start(alive) ?: run { alive(s); throw HttpProblem(409) }
        return HttpResponse(200, listOf("Content-Type" to type, "X-From" to "${film.from}", "X-Offset" to "${film.offset}", "X-Revision" to "$revision"), -1, film::close) { film.write(it, alive) }
    }

    /**
     * Salvare può durare: due volte al secondo una riga di JSON dice a che punto è, l'ultima com'è finita. Se il browser se ne va, o ne chiede un altro, si
     * annulla: quello nuovo aspetta che il vecchio abbia tolto i suoi file.
     */
    private fun save(s: Seat, g: Guest, b: JsonObject): HttpResponse {
        val code = code(b)
        return HttpResponse(200, listOf("Content-Type" to "application/x-ndjson"), -1) { out ->
            fun line(o: JsonObject) {
                out.write((Json.compact(o) + "\n").toByteArray())
                out.flush()
            }
            val here = { g.inside && s.gone == null }
            val mine = Saving(code, here)
            val before = s.saving.getAndSet(mine)
            before?.stop()
            thread(name = "web-save") {
                try {
                    before?.over?.await()
                    // la stessa richiesta, rimandata quando il file era già fatto
                    mine.end = before?.end?.takeIf { code != null && before.code == code && it["name"] != null } ?: saved(s, b, mine.progress)
                } finally {
                    mine.over.countDown()
                }
            }
            try {
                while (!mine.over.await(TICK, TimeUnit.MILLISECONDS)) {
                    if (!here()) mine.stop()
                    val (done, total) = mine.at
                    line(JsonObject("done" to JsonNumber(done), "total" to JsonNumber(total)))
                    s.touched = clock()
                }
                line(mine.end ?: JsonObject("error" to JsonText(UiText(R.string.files_failed).toString())))
            } catch (e: IOException) {
                mine.stop()
                throw e
            }
        }
    }

    private fun saved(s: Seat, b: JsonObject, progress: Progress) = try {
        progress.step(0, 1000, "")
        val made = s.save(b, progress)
        if (made == null) JsonObject("error" to JsonText(UiText(R.string.edit_saves_itself).toString())) else JsonObject("name" to JsonText(made.name), "at" to made.at?.let(::JsonText))
    } catch (e: HttpProblem) {
        JsonObject("error" to JsonText(UiText(R.string.files_failed).toString()))
    } catch (e: CancellationException) {
        JsonObject("error" to JsonText((s.gone ?: UiText(R.string.common_cancelled)).toString()))
    } catch (e: Exception) {
        JsonObject("error" to JsonText(((e as? ShownProblem)?.text ?: UiText(if (e is IOException) R.string.files_failed_io else R.string.files_failed)).toString()))
    }

    private fun json(value: net.maxeo.casadoc.format.JsonValue, status: Int = 200) = HttpResponse.bytes(status, "application/json; charset=utf-8", Json.compact(value).toByteArray())

    companion object {
        const val ROOT = "/api/edit/"
        /** Quanti comandi in una volta. */
        private const val MOST = 100
        private const val TICK = 500L
    }
}
