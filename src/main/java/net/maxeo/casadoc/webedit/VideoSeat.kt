package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.studio.Copied
import net.maxeo.casadoc.studio.DuckCurves
import net.maxeo.casadoc.studio.MontageCover
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.MontageHost
import net.maxeo.casadoc.studio.MontageMedia
import net.maxeo.casadoc.studio.MontageWatcher
import net.maxeo.casadoc.studio.MontageWork
import net.maxeo.casadoc.studio.SaveEstimate
import net.maxeo.casadoc.studio.SourceMedia
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.VideoCommands
import net.maxeo.casadoc.studio.abilities
import net.maxeo.casadoc.ui.studio.label
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.ProjectNames
import net.maxeo.casadoc.video.SaveAbilities
import net.maxeo.casadoc.video.SaveChoice
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SaveGroup
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.heard
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import java.io.ByteArrayOutputStream
import java.io.File

/** I nomi di un montaggio: se è un Video CasaDoc è anche una voce di Documenti. */
internal fun MontageWork.keys(): Set<String> = setOf("project:${project.id}") + listOfNotNull("item:${project.id}".takeIf { document })

/** Un montaggio aperto in un browser. Si salva a ogni passo, come sul telefono. */
class VideoSeat(
    private val app: CasadocApp, id: String, guest: Guest, clock: () -> Long,
    private val reach: Reach,
    make: (MontageHost) -> MontageWork,
) : Seat(id, guest, app.scope, clock), MontageHost, MontageWatcher {
    private val desk = app.montageDesk
    private val sources = Sources(app)
    private val reached = Reached(reach)

    // i comandi che guardano dentro i file vedono solo quelli che vede il browser
    private val whole = SourceMedia(app, sources)
    override val media: MontageMedia = object : MontageMedia by whole {
        private fun shut(f: File) = f in reached.closed(work.project)
        override fun info(file: File) = if (shut(file)) null else whole.info(file)
        override fun light(file: File, still: Boolean, start: Long, end: Long, effects: List<Effect>) = if (shut(file)) throw FileProblem(UiText(R.string.common_file_gone)) else whole.light(file, still, start, end, effects)
        override fun freeze(p: VideoProject, at: Long) = whole.freeze(reached.open(p), at)
    }
    override var copied: Copied? = null

    // un fotogramma per volta: leggerne due insieme non fa prima
    @OptIn(ExperimentalCoroutinesApi::class)
    private val frames = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    val work = make(this).also {
        it.host = this
        it.watch(this)
    }
    override val keys get() = work.keys()
    override val using get() = work.files + copied?.files.orEmpty()
    override fun lost() = reached.lost(using)

    // le immagini fatte per i passi da annullare e per il pezzo copiato non si buttano
    private val holding = app.made.hold { work.files + copied?.files.orEmpty() }

    override fun changed() = moved()

    // ---------------------------------------------------------------- quello che si vede

    private var at = 0L
    private var side = PhotoSeat.MOVING
    private var drawing: Job? = null

    override fun redraw() {
        if (!channel.listening || gone != null) return
        // quello chiesto prima e non ancora cominciato si salta
        drawing?.cancel()
        val (now, project) = revision to work.project
        val time = at.coerceIn(0, maxOf(0, project.length - 1))
        drawing = frames.launch {
            if (project.clips.isEmpty()) return@launch
            val b = runCatching { app.made.using { MontageCover.picture(sources, reached.open(project), time, side) } }.getOrNull() ?: return@launch
            val out = ByteArrayOutputStream(1 shl 18)
            b.compress(Bitmap.CompressFormat.JPEG, 85, out)
            if (gone == null) channel.picture(JsonObject("revision" to JsonNumber(now), "still" to JsonBool(true), "at" to JsonNumber(time), "width" to JsonNumber(b.width.toLong()), "height" to JsonNumber(b.height.toLong())), out.toByteArray())
        }
    }

    override fun view(what: JsonObject): Boolean {
        fun whole(name: String, other: Long) = if (what[name] == null) other else (what[name] as? JsonNumber)?.double?.takeIf { it.isFinite() && it >= 0 && it < 1e15 }?.toLong()
        at = whole("at", at) ?: return false
        side = (whole("side", PhotoSeat.MOVING.toLong()) ?: return false).coerceIn(64, PhotoSeat.STILL.toLong()).toInt()
        redraw()
        return true
    }

    // ascoltare le voci di tutto il montaggio è lungo: si rifà solo se cambiano
    private class Ducked(val voices: Any, val curves: DuckCurves)
    @Volatile private var ducked: Ducked? = null

    private fun curves(p: VideoProject, check: () -> Unit): DuckCurves {
        if (p.sounds.none { it.ducks }) return DuckCurves.NONE
        val voices = DuckCurves.voices(p)
        return ducked?.takeIf { it.voices == voices }?.curves ?: DuckCurves.compute(app, p, check).also { ducked = Ducked(voices, it) }
    }

    private var film: MontageFilm? = null

    override fun film(at: Long): Film {
        val project = reached.open(work.project)
        if (project.clips.isEmpty()) throw FileProblem(UiText(R.string.studio_export_failed))
        val before = film?.also { it.close() }
        return MontageFilm(app, sources, project, at.coerceIn(0, maxOf(0, project.length - 1)), { check -> curves(project, check) }, before).also { film = it }
    }

    override fun reached(at: Long) {
        film?.reached(at)
    }

    override fun shot(): () -> Map<String, JsonValue?> {
        val (project, names) = work.project to work.names
        val (undo, redo, saved) = Triple(work.history.canUndo, work.history.canRedo, work.saved)
        return {
            val closed = reached.closed(project)
            mapOf("kind" to JsonText("video"), "title" to JsonText(project.name), "undo" to JsonBool(undo), "redo" to JsonBool(redo), "saved" to JsonBool(saved), "document" to JsonBool(work.document),
                "length" to JsonNumber(project.length), "project" to VideoProjects.write(project, Tags),
                "files" to JsonObject(project.files.associate { f -> VideoCommands.tag(f) to about(f, names[f] ?: f.name, f in closed) }))
        }
    }

    // i percorsi non escono dal telefono: ogni file ha un codice
    private object Tags : ProjectNames("file", VideoCommands::tag, { throw UnsupportedOperationException() })

    private fun about(f: File, name: String, closed: Boolean): JsonObject {
        // di uno chiuso non si dice nemmeno come si chiama
        if (closed || !f.isFile) return JsonObject("name" to JsonText(if (closed) tr(R.string.common_file) else name), "missing" to JsonBool(true))
        val photo = Sources.isPhoto(f)
        val info = runCatching { sources.info(f) }.getOrNull()
        return JsonObject("name" to JsonText(name), "photo" to JsonBool(photo), "length" to JsonNumber(sources.length(f)).takeIf { !photo }, "audio" to JsonBool(info?.audio == true),
            "width" to info?.shown?.let { JsonNumber(it.first.toLong()) }, "height" to info?.shown?.let { JsonNumber(it.second.toLong()) })
    }

    private val reading = Any()

    override fun frame(file: String, at: Long, side: Int, piece: String?): ByteArray? {
        val p = now { work.project }
        val f = p.media.find { VideoCommands.tag(it) == file }?.takeIf { it.isFile && it !in reached.closed(p) } ?: return null
        // uno per volta: ognuno apre un decodificatore
        val b = synchronized(reading) { if (gone != null) null else Thumbs.frame(sources, p, f, at, side.coerceIn(32, 640), piece) } ?: return null
        // intanto il file può essersene andato
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray().takeIf { gone == null }
    }

    override fun pieces(at: Long, side: Int): ByteArray? {
        val (number, p) = now { revision to work.project }
        if (p.clips.isEmpty()) return null
        val made = synchronized(reading) {
            if (gone != null) null else runCatching { app.made.using { MontageCover.pieces(sources, reached.open(p), at.coerceIn(0, p.length - 1), side.coerceIn(64, PhotoSeat.STILL)) } }.getOrNull()
        } ?: return null
        // intanto un file può essersene andato
        return PieceWriter.write(made, number, at).takeIf { gone == null }
    }

    private fun <T> now(block: suspend () -> T): T = runBlocking { withContext(Dispatchers.Main) {
        gone?.let { throw SeatGone(it) }
        block()
    } }

    // ---------------------------------------------------------------- esportare

    /** I formati di questo telefono per il montaggio [p]; un Video CasaDoc nuovo si fa solo dal telefono. */
    private fun offered(p: VideoProject) = p.heard(sources::audio).let { heard -> SaveGroup.entries.flatMap { abilities.formats(it, heard, document = true) } }.filter { SaveAbilities.fits(it, p) }

    override fun formats(light: Boolean, compact: Boolean): JsonObject {
        val p = reached.open(now { work.project })
        val missing = p.clips.isEmpty() || p.media.any { !it.isFile }
        return JsonObject("missing" to JsonBool(missing), "formats" to JsonArray(if (missing) emptyList() else offered(p).map { f ->
            val e = SaveEstimate.of(app, p, SaveChoice(f, light, compact), sources)
            JsonObject("name" to JsonText(f.name), "group" to JsonText(f.group.name), "extension" to JsonText(f.extension), "possible" to JsonBool(e.possible), "bytes" to JsonNumber(e.bytes),
                "width" to e.plan?.let { JsonNumber((e.shrunk?.first ?: it.width).toLong()) }, "height" to e.plan?.let { JsonNumber((e.shrunk?.second ?: it.height).toLong()) },
                "plain" to e.plan?.let { JsonBool(it.plainCut) }, "sdr" to e.plan?.let { JsonBool(it.losesHdr) },
                "losses" to e.exchange?.let { x -> JsonArray(x.losses.map { JsonObject("name" to JsonText(UiText(it.kind.label).toString()), "count" to JsonNumber(it.count.toLong())) }) })
        }))
    }

    /** Il file nuovo va dove lo mette il telefono, e intanto lì si vede a che punto è. */
    override fun save(how: JsonObject, progress: Progress): Saved? {
        // i passi si salvano da soli: qui si esporta
        if (how["format"] == null) return null
        fun yes(name: String) = (how[name] as? JsonBool)?.value == true
        val format = SaveFormat.entries.find { it.name == how["format"].text } ?: throw HttpProblem(400)
        val choice = SaveChoice(format, yes("light"), yes("compact"))
        val project = now {
            if (app.files.state.value != null) throw FileProblem(UiText(R.string.files_busy))
            work.settle()
            // un decodificatore in meno da dividere
            film?.close()
            work.project
        }.let(reached::open)
        if (project.clips.isEmpty()) throw FileProblem(UiText(R.string.studio_export_failed))
        if (project.media.any { !it.isFile }) throw FileProblem(UiText(R.string.studio_missing_export))
        if (format !in offered(project)) throw HttpProblem(400)
        // il file prende il nome del montaggio
        if (unseen(project.name.ifBlank { "Video" })) throw FileProblem(UiText(R.string.web_name_reserved, project.name.take(60)))
        val made = now {
            app.files.alongside(UiText(if (format.group == SaveGroup.VIDEO) R.string.studio_exporting else R.string.saveas_saving), { _, _ -> }) { shown ->
                withContext(Dispatchers.IO) {
                    // chi annulla può stare al telefono o al browser
                    val both = Progress { done, total, name ->
                        shown.step(done, total, name)
                        progress.step(done, total, name)
                    }
                    app.made.using {
                        if (format.group == SaveGroup.PROJECT) SaveEstimate.writeProject(app, project, format, both)
                        else MontageExport(app, Sources(app), project, choice.light, format = format, codec = abilities.codec(choice)).run(both)
                    }
                }
            }
        }
        app.files.changed()
        return Saved(made.name, reach.at(made))
    }

    // ---------------------------------------------------------------- modificare

    override suspend fun act(orders: List<JsonValue>, live: Boolean) {
        val all = orders.map(VideoCommands::read)
        if (all.any { it.command.name !in BrowserCommands.video }) throw HttpProblem(403)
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

    override fun save(w: MontageWork, p: VideoProject) = desk.save(w, p)
    override suspend fun <T> waiting(label: UiText, block: () -> T): T = withContext(Dispatchers.IO) { block() }
    override fun file(name: String) = reach.file(name)

    // la fotocamera del telefono non si accende dalla rete: il comando è già stato rifiutato
    override fun record() = throw HttpProblem(403)

    // ---------------------------------------------------------------- finire

    override suspend fun release(to: String?): Any? {
        rest()
        handed(to)
        desk.flush()
        // chi lo riceve dice le sue solo quando l'ha preso
        scope.launch {
            delay(PASSING)
            holding.close()
        }
        return work
    }

    private fun rest() {
        work.settle()
        work.unwatch(this)
        frames.cancel()
        film?.close()
    }

    override suspend fun close(keep: Boolean) {
        if (passed || !work.open) return
        rest()
        holding.close()
        desk.flush()
        work.open = false
        finish(UiText(R.string.edit_closed))
        if (work.document) desk.finish(work.project.id)
        withContext(Dispatchers.IO) { app.made.tidy() }
    }

    private companion object {
        const val PASSING = 10_000L
    }
}
