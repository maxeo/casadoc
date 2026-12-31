package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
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
import net.maxeo.casadoc.photoedit.CutTap
import net.maxeo.casadoc.photoedit.PhotoCommands
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.PhotoHost
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.PhotoWatcher
import net.maxeo.casadoc.photoedit.PhotoWork
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.ProjectJson
import net.maxeo.casadoc.photoedit.SaveChoice
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import net.maxeo.casadoc.web.namedBackup
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.IntBuffer

/** I nomi di un'immagine a livelli: la bozza, e il file da cui viene o che si riscrive. */
internal fun PhotoWork.keys(): Set<String> = setOf("draft:$id") + listOfNotNull(info.origin.takeIf { it.clip == null }?.key(), info.target?.key())
internal fun PhotoPlace.key(): String? = if (path != null) "file:$path" else item?.takeIf { document == null }?.let { "item:$it" } ?: document?.let { "item:$it/$item" }

/** Un'immagine a livelli aperta in un browser. */
class PhotoSeat(
    private val app: CasadocApp, id: String, guest: Guest, clock: () -> Long, private val lens: PhotoLens,
    /** Il file che il browser chiama così; bloccante, e lancia se non c'è o non si può. */
    private val fileAt: (String) -> File,
    make: (PhotoHost) -> PhotoWork,
) : Seat(id, guest, app.scope, clock), PhotoHost, PhotoWatcher {
    private val desk = app.photoDesk
    val work = make(this).also {
        it.host = this
        it.watch(this)
    }
    override val keys get() = work.keys()

    // ---------------------------------------------------------------- quello che si vede

    private var box: Box? = null
    private var side = STILL
    private var plain = false
    private var sharpening: Job? = null

    override fun changed() = moved()

    override fun redraw() {
        if (!channel.listening || gone != null) return
        draw(still = false)
        sharpening?.cancel()
        sharpening = scope.launch {
            delay(REST)
            draw(still = true)
        }
    }

    private fun draw(still: Boolean) {
        val now = revision
        val look = PhotoLens.Look(if (plain) work.start else work.shown, work.store, box, minOf(side, if (still) STILL else MOVING), if (still) 92 else 82)
        lens.ask(this, look) { s ->
            if (gone == null) channel.picture(JsonObject("revision" to JsonNumber(now), "still" to JsonBool(still), "box" to JsonArray(listOf(s.box.left, s.box.top, s.box.right, s.box.bottom).map { JsonNumber(it) }),
                "width" to JsonNumber(s.width.toLong()), "height" to JsonNumber(s.height.toLong())), s.bytes)
        }
    }

    override fun view(what: JsonObject): Boolean {
        val numbers = (what["box"] as? JsonArray)?.items?.map { (it as? JsonNumber)?.double?.takeIf(Double::isFinite) ?: return false }
        if (what["box"] != null && (numbers?.size != 4 || numbers[2] <= numbers[0] || numbers[3] <= numbers[1])) return false
        box = numbers?.let { Box(it[0], it[1], it[2], it[3]) }
        side = ((what["side"] as? JsonNumber)?.double?.takeIf(Double::isFinite)?.toInt() ?: STILL).coerceIn(64, STILL)
        plain = (what["plain"] as? JsonBool)?.value == true
        // testi e forme in prova si disegnano fini quanto si vedono
        work.zoom = (side / (box?.let { maxOf(it.right - it.left, it.bottom - it.top) } ?: maxOf(work.project.width, work.project.height).toDouble())).toFloat().coerceIn(0.05f, 4f)
        redraw()
        return true
    }

    override fun shot(): () -> Map<String, JsonValue?> {
        val (project, info) = work.project to work.info
        val (undo, redo, selected) = Triple(work.history.canUndo, work.history.canRedo, work.selected)
        return {
            mapOf("kind" to JsonText("photo"), "draft" to JsonText(work.id), "title" to JsonText(info.title), "undo" to JsonBool(undo), "redo" to JsonBool(redo), "changed" to JsonBool(info.changed),
                "format" to info.format?.let { JsonText(it.name) }, "over" to JsonBool(info.format != null && info.target != null), "lost" to JsonArray(info.lost.map { JsonText(it.name) }).takeIf { info.lost.isNotEmpty() },
                "selected" to selected?.let(::JsonText), "project" to ProjectJson.write(project))
        }
    }

    override fun picture(layer: String): ByteArray? = runCatching { small(layer) }.getOrNull()

    private fun small(layer: String): ByteArray? {
        val ref = (runBlocking { withContext(Dispatchers.Main) { if (gone == null) work.project.find(layer)?.content as? Picture else null } } ?: return null).pixels
        val f = work.store.file(ref)
        val level = (0 until f.levelCount).firstOrNull { maxOf(f.widthAt(it), f.heightAt(it)) <= SMALL } ?: (f.levelCount - 1)
        val (w, h) = f.widthAt(level) to f.heightAt(level)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        b.copyPixelsFromBuffer(IntBuffer.wrap(work.store.read(ref, level, 0, 0, w, h).also(RetouchPhoto::multiply)))
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    // ---------------------------------------------------------------- modificare

    override suspend fun act(orders: List<JsonValue>, live: Boolean) {
        val all = orders.map(PhotoCommands::read)
        if (all.any { it.command.name !in BrowserCommands.photo }) throw HttpProblem(403)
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

    override fun keep(w: PhotoWork) = desk.keep(w)
    override suspend fun <T> waiting(label: UiText, block: () -> T): T = withContext(Dispatchers.IO) { block() }
    override fun <T> reading(name: String, use: (File, String) -> T): T = fileAt(name).let { use(it, it.nameWithoutExtension) }
    override fun bring(w: PhotoWork, file: File): PixelRef = PhotoFiles.bring(app, RetouchPhoto.open(app, file), w.store, w.project.wide, Progress())
    override fun cut(w: PhotoWork, p: PhotoProject, layer: String, tap: CutTap, near: Boolean) = app.cutouts.cut(w, p, layer, tap, near)

    // ---------------------------------------------------------------- salvare

    @Volatile private var saving = false

    override fun save(how: JsonObject, progress: Progress): String {
        val format = how["format"]?.let { f -> SaveFormat.entries.find { it.name == f.text } ?: throw HttpProblem(400) }
        fun whole(name: String, range: IntRange) = how[name]?.let { v -> (v as? JsonNumber)?.double?.takeIf { it % 1.0 == 0.0 && it.toInt() in range }?.toInt() ?: throw HttpProblem(400) }
        val name = how["name"]?.let { n -> n.text?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 } ?: throw HttpProblem(400) }
        // il nome diventa quello di un file: le stesse regole di quando se ne rinomina uno
        name?.let { FileNames.problem(it)?.let { why -> throw FileProblem(why) } }
        if (name?.startsWith('.') == true || name != null && namedBackup(name)) throw FileProblem(UiText(R.string.web_name_reserved, name.take(60)))
        val (project, info) = runBlocking {
            withContext(Dispatchers.Main) {
                if (saving) throw FileProblem(UiText(R.string.files_busy))
                gone?.let { throw SeatGone(it) }
                saving = true
                work.settle()
                work.project to work.info
            }
        }
        try {
            val over = format == null
            val choice = SaveChoice(format ?: info.format ?: throw FileProblem(UiText(R.string.edit_save_as)), whole("quality", 1..100) ?: 92, whole("side", 1..PhotoProject.LONGEST), (how["place"] as? JsonBool)?.value != false, name = name)
            val place = desk.write(work, project, choice, progress) { temp ->
                gone?.let { throw SeatGone(it) }
                // intanto il file l'ha cambiato qualcun altro: il suo resta, e il nostro va accanto
                if (over && info.target != null && desk.rewrite(info, temp)) info.target else desk.fresh(info, temp, choice)
            }
            if (place.path != null) PhoneStorage(app).scan(listOf(File(place.path)))
            runBlocking {
                withContext(Dispatchers.Main) {
                    if (gone == null) desk.saved(work, project, place, choice)
                    if (place.path != null) app.files.changed()
                    app.changed()
                }
            }
            return desk.fileOf(place)?.name.orEmpty()
        } finally {
            saving = false
        }
    }

    // ---------------------------------------------------------------- finire

    override suspend fun release(to: String?): Any? {
        if (saving || work.waiting.isNotEmpty()) return null
        work.settle()
        rest()
        handed(to)
        desk.flush()
        return work
    }

    private suspend fun rest() {
        work.unwatch(this)
        sharpening?.cancel()
        withContext(Dispatchers.IO) { lens.leave(this@PhotoSeat, work.store) }
        app.cutouts.rest()
    }

    override suspend fun close(keep: Boolean) {
        val lost = gone != null
        // finché si sta scrivendo un file i punti servono
        while (saving) delay(100)
        if (passed || !work.open) return
        if (!lost) work.settle()
        rest()
        finish(UiText(R.string.edit_closed))
        // senza niente di cambiato non c'è niente da riprendere
        desk.leave(work, keep && !lost && work.info.changed)
        desk.flush()
    }

    companion object {
        /** Il lato lungo mentre qualcosa si muove, e da fermi. */
        const val MOVING = 1600
        const val STILL = 2560
        private const val REST = 250L
        private const val SMALL = 256
    }
}
