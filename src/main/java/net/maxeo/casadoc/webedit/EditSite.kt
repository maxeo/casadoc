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
import net.maxeo.casadoc.studio.VideoCommands
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import net.maxeo.casadoc.web.HttpRequest
import net.maxeo.casadoc.web.HttpResponse
import net.maxeo.casadoc.web.Missing
import net.maxeo.casadoc.web.Shelf
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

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

    /** Bloccante. */
    fun unfinished(): JsonObject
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
        "unfinished" to look { _, _ -> json(editing.unfinished()) },
        "state" to look { r, g -> state(seat(r.query["id"], g)) },
        "picture" to look { r, g -> small(seat(r.query["id"], g), r.query["layer"] ?: throw HttpProblem(400)) },
        "stream" to Route(change = false, quiet = true) { r, g, _ -> answered { stream(seat(r.query["id"], g), g) } },
        "open" to change(::open),
        "claim" to change { g, b -> json(JsonObject("given" to JsonBool(there { editing.claim(g, b, ::shelf) }))) },
        "answer" to change { g, b -> seat(b, g).let { s -> there { s.answer(b.word("asks"), b.yes("give")) } }.let { json(JsonObject()) } },
        "do" to change(::act),
        "step" to change { g, b -> seat(b, g).let { s ->
            if (!there { alive(s); s.step(b.word("way")) }) throw HttpProblem(400)
            state(s)
        } },
        "view" to change { g, b -> seat(b, g).let { s ->
            seen(s, b)
            if (!there { alive(s); s.view(b) }) throw HttpProblem(400)
            json(JsonObject())
        } },
        "save" to change { g, b -> save(seat(b, g), g, b) },
        "close" to change { g, b -> seat(b, g).let { s -> there { editing.close(s, keep = !b.yes("discard")) } }.let { json(JsonObject()) } },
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
        return s
    }

    private fun seat(b: JsonObject, g: Guest) = seat(b["id"].text, g)
    private fun alive(s: Seat) = s.gone?.let { throw SeatGone(it) } ?: Unit
    private fun JsonObject.word(name: String) = this[name].text ?: throw HttpProblem(400)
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
            else -> throw HttpProblem(400)
        }
    }

    private fun open(g: Guest, b: JsonObject): HttpResponse = when (val o = there { editing.open(g, b, ::shelf) }) {
        is Opening.Ready -> state(o.seat)
        is Opening.Held -> json(JsonObject("held" to JsonObject("by" to JsonText(if (o.browser == null) "phone" else "browser"), "name" to o.browser?.let(::JsonText))))
        is Opening.Unfinished -> json(JsonObject("unfinished" to JsonText(o.draft)))
    }

    private fun state(s: Seat) = json(there { alive(s); s.state() }())

    private fun act(g: Guest, b: JsonObject): HttpResponse {
        val s = seat(b, g)
        seen(s, b)
        val orders = (b["orders"] as? JsonArray)?.items?.takeIf { it.size in 1..MOST } ?: throw HttpProblem(400)
        val live = b.yes("live")
        there { alive(s); s.act(orders, live) }
        s.touched = clock()
        return if (live) json(JsonObject("revision" to JsonNumber(s.revision))) else state(s)
    }

    private fun small(s: Seat, layer: String) = s.picture(layer)?.let { HttpResponse.bytes(200, "image/png", it) } ?: throw HttpProblem(404)

    /** Il canale delle immagini e degli avvisi: resta aperto. */
    private fun stream(s: Seat, g: Guest) = HttpResponse(200, listOf("Content-Type" to "application/octet-stream"), -1) { out ->
        s.channel.write(out, { g.inside }) { there { if (s.gone == null) s.redraw() } }
        s.touched = clock()
    }

    /** Salvare può durare: una riga di JSON ogni tanto dice a che punto è, l'ultima com'è finita. Se il browser se ne va si annulla. */
    private fun save(s: Seat, g: Guest, b: JsonObject) = HttpResponse(200, listOf("Content-Type" to "application/x-ndjson"), -1) { out ->
        val shown = AtomicLong()
        fun line(o: JsonObject) {
            out.write((Json.compact(o) + "\n").toByteArray())
            out.flush()
        }
        val end = try {
            val name = s.save(b, Progress { done, total, _ ->
                if (!g.inside || s.gone != null) throw CancellationException()
                val now = clock()
                if (now - shown.get() > 400) {
                    shown.set(now)
                    s.touched = now
                    try {
                        line(JsonObject("done" to JsonNumber(done), "total" to JsonNumber(total)))
                    } catch (e: IOException) {
                        throw CancellationException()
                    }
                }
            })
            if (name == null) JsonObject("error" to JsonText(UiText(R.string.edit_saves_itself).toString())) else JsonObject("name" to JsonText(name))
        } catch (e: HttpProblem) {
            JsonObject("error" to JsonText(UiText(R.string.files_failed).toString()))
        } catch (e: CancellationException) {
            JsonObject("error" to JsonText((s.gone ?: UiText(R.string.common_cancelled)).toString()))
        } catch (e: Exception) {
            JsonObject("error" to JsonText(((e as? ShownProblem)?.text ?: UiText(if (e is IOException) R.string.files_failed_io else R.string.files_failed)).toString()))
        }
        line(end)
    }

    private fun json(value: net.maxeo.casadoc.format.JsonValue, status: Int = 200) = HttpResponse.bytes(status, "application/json; charset=utf-8", Json.compact(value).toByteArray())

    companion object {
        const val ROOT = "/api/edit/"
        /** Quanti comandi in una volta. */
        private const val MOST = 100
    }
}
