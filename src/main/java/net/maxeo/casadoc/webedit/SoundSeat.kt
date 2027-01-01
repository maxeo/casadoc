package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.soundedit.SoundChapters
import net.maxeo.casadoc.soundedit.SoundCommands
import net.maxeo.casadoc.soundedit.SoundExport
import net.maxeo.casadoc.soundedit.SoundHost
import net.maxeo.casadoc.soundedit.SoundJson
import net.maxeo.casadoc.soundedit.SoundMedia
import net.maxeo.casadoc.soundedit.SoundPauses
import net.maxeo.casadoc.soundedit.SoundProject
import net.maxeo.casadoc.soundedit.SoundStream
import net.maxeo.casadoc.soundedit.SoundTags
import net.maxeo.casadoc.soundedit.SoundWatcher
import net.maxeo.casadoc.soundedit.SoundWork
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import java.io.ByteArrayOutputStream
import java.io.File

/** I nomi di un audio che si taglia: la bozza, e il file da cui viene. */
internal fun SoundWork.keys(): Set<String> = setOf("draft:$id") + listOfNotNull(origin.key())

/** Un audio aperto in un browser: si ascolta là, e il telefono resta muto. */
class SoundSeat(
    private val app: CasadocApp, id: String, guest: Guest, clock: () -> Long, private val reach: Reach,
    make: (SoundHost) -> SoundWork,
) : Seat(id, guest, app.scope, clock), SoundHost, SoundWatcher {
    private val desk = app.soundDesk
    override val media: SoundMedia = desk

    val work = make(this).also {
        it.host = this
        it.watch(this)
    }
    override val keys get() = work.keys()
    override val using get() = work.files + work.file
    override fun lost() = desk.fileOf(work.origin)?.isFile != true || work.files.any { !reach.stays(it) }

    /** Il suono che si ascolta, col suo numero: cambia solo quando cambia l'audio, o quando di un file si sa quello che serve a regolarlo, [known]; intanto il browser può chiedere ancora pezzi di quello di prima. */
    private class Heard(val number: Long, val project: SoundProject, val known: Set<File>) {
        var stream: SoundStream? = null
    }

    @Volatile private var heard = listOf(Heard(1, work.project, known(work.project)))

    private fun known(p: SoundProject) = p.pieces.filter { !it.quiet && (it.level || it.speed != 1f) }.mapTo(HashSet()) { it.file }.filterTo(HashSet()) { desk.map(it) != null }

    init {
        // avvisa subito: prima dev'esserci tutto
        desk.measure(work)
    }

    override fun changed() {
        val (last, known) = heard.last() to known(work.project)
        if (last.project != work.project || last.known != known) heard = (heard + Heard(last.number + 1, work.project, known)).takeLast(2)
        moved()
    }

    // non c'è niente da disegnare: l'onda la fa la pagina
    override fun redraw() = Unit
    override fun view(what: JsonObject) = true

    override fun shot(): () -> Map<String, JsonValue?> {
        val (project, chapters) = work.project to work.chapters
        val (undo, redo, changed) = Triple(work.history.past.isNotEmpty(), work.history.future.isNotEmpty(), work.changed)
        val (number, reading, copied) = Triple(heard.last().number, work.reading, work.copied.sumOf { it.length })
        return {
            mapOf("kind" to JsonText("audio"), "draft" to JsonText(work.id).takeIf { changed }, "title" to JsonText(work.title), "undo" to JsonBool(undo), "redo" to JsonBool(redo), "changed" to JsonBool(changed),
                "length" to JsonNumber(project.length), "sound" to JsonNumber(number), "copied" to JsonNumber(copied), "reading" to reading?.let { JsonNumber(it.toString()) },
                "at" to reach.at(work.origin)?.let(::JsonText), "project" to SoundJson.write(project, SoundCommands::tag),
                "files" to JsonObject(project.files.associate { f -> SoundCommands.tag(f) to JsonObject("name" to JsonText(nameOf(f)), "missing" to JsonBool(!f.isFile), "wave" to JsonBool(desk.maps.known(f) != null)) }),
                "chapters" to JsonArray(SoundChapters.of(project, chapters).map { JsonObject("at" to JsonNumber(it.at), "title" to JsonText(it.title)) }))
        }
    }

    // un file di Documenti si chiama con un codice: il nome vero è il suo titolo
    private fun nameOf(f: File) = if (f == work.file) work.title else app.library.ownerOf(f)?.let { id -> runCatching { app.library.open(id).manifest.title }.getOrNull() } ?: f.name

    private fun <T> now(block: suspend () -> T): T = runBlocking { withContext(Dispatchers.Main) {
        gone?.let { throw SeatGone(it) }
        block()
    } }

    private fun named(tag: String) = now { work.project.files.find { SoundCommands.tag(it) == tag } }

    override fun hear(number: Long): SoundStream? {
        val h = heard.find { it.number == number } ?: return null
        return synchronized(h) { h.stream ?: SoundStream(desk.mix(h.project, exact = false)).also { h.stream = it } }
    }

    override fun wave(file: String): ByteArray? = named(file)?.let(desk.maps::known)?.peaks

    override fun pauses(piece: String?, floor: Float, least: Long): JsonObject? {
        val p = now { work.project }
        if (piece != null && p.find(piece) == null) return null
        val reading = p.files.any { desk.map(it) == null }
        return JsonObject("reading" to JsonBool(reading), "spans" to JsonArray(if (reading) emptyList() else SoundPauses.find(p, desk::map, floor, least, piece).map { JsonArray(listOf(JsonNumber(it.first), JsonNumber(it.last))) }))
    }

    /** La copertina del file di partenza, rifatta qui: quello che c'è dentro un file non si manda com'è. */
    override fun picture(layer: String): ByteArray? {
        if (layer != "cover") return null
        val b = SoundTags.of(work.file).cover ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= COVER) sample *= 2
        val picture = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    // ---------------------------------------------------------------- salvare

    override fun formats(light: Boolean, compact: Boolean): JsonObject {
        val p = now { work.project }
        val missing = p.files.any { !it.isFile }
        val mix = if (missing) null else desk.mix(p, exact = false)
        return JsonObject("missing" to JsonBool(missing), "like" to JsonText(SoundExport.like(work.file).name), "formats" to JsonArray(if (mix == null) emptyList() else SoundExport.formats().map { f ->
            JsonObject("name" to JsonText(f.name), "extension" to JsonText(f.extension), "bytes" to JsonNumber(SoundExport.bytes(f, p.length, mix.rate, mix.channels)), "title" to JsonText(desk.named(work, f)))
        }))
    }

    override fun save(how: JsonObject, progress: Progress): Saved? {
        val format = SoundExport.formats().find { it.name == how["format"].text } ?: throw HttpProblem(400)
        val name = how["name"].text?.let(Library::cleanTitle)?.takeIf { it.isNotBlank() }
        if (name != null && unseen(name)) throw FileProblem(UiText(R.string.web_name_reserved, name.take(60)))
        val project = now {
            if (app.files.state.value != null) throw FileProblem(UiText(R.string.files_busy))
            work.settle()
            work.project
        }
        val place = now {
            app.files.alongside(UiText(R.string.saveas_saving), { _, _ -> }) { shown ->
                withContext(Dispatchers.IO) {
                    // chi annulla può stare al telefono o al browser
                    desk.save(work, project, format, name, Progress { done, total, n ->
                        shown.step(done, total, n)
                        progress.step(done, total, n)
                    })
                }
            }
        }
        now { work.savedNow(project) }
        if (place.path != null) app.files.changed() else app.changed()
        val title = if (place.document != null) app.library.open(place.document).manifest.let { m -> (m.audio + m.attachments).find { it.id == place.item }?.let(Library::nameOf) } else place.path?.let { File(it).name } ?: place.item?.let(app.library::file)?.name
        return Saved(title ?: "", reach.at(place))
    }

    // ---------------------------------------------------------------- modificare

    override suspend fun act(orders: List<JsonValue>, live: Boolean) {
        val all = orders.map(SoundCommands::read)
        if (all.any { it.command.name !in BrowserCommands.audio }) throw HttpProblem(403)
        for (o in all) try {
            work.run(o, live)?.join()
        } catch (e: FileProblem) {
            work.cancel()
            throw e
        }
    }

    override fun step(way: String): Boolean {
        when (way) {
            "undo" -> work.undo()
            "redo" -> work.redo()
            "settle" -> work.settle()
            "cancel" -> work.cancel()
            else -> return false
        }
        return true
    }

    override fun keep(w: SoundWork) = desk.keep(w)
    override fun file(name: String) = reach.file(name)
    override fun measure(w: SoundWork) = desk.measure(w)

    // ---------------------------------------------------------------- finire

    override suspend fun release(to: String?): Any? {
        // finché si scrive il file resta a chi l'ha chiesto
        if (saving.get()?.over?.count == 1L) return null
        work.settle()
        work.unwatch(this)
        handed(to)
        desk.flush()
        return work
    }

    override suspend fun close(keep: Boolean) {
        if (passed || !work.open) return
        work.unwatch(this)
        desk.leave(work, keep && !dropped)
        finish(UiText(R.string.edit_closed))
    }

    private companion object {
        const val COVER = 400
    }
}
