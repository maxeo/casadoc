package net.maxeo.casadoc.webedit

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.ui.files.AppOutside
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.PhotoDesk
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.library.video
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.PhotoHost
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PhotoWork
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.soundedit.SoundMedia
import net.maxeo.casadoc.soundedit.SoundWork
import net.maxeo.casadoc.studio.MontageWork
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.Spot as ProjectSpot
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.web.DocumentShelf
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import net.maxeo.casadoc.web.Memory
import net.maxeo.casadoc.web.Missing
import net.maxeo.casadoc.web.PhoneShelf
import net.maxeo.casadoc.web.Shelf
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Quello che si apre: una foto o un audio a metà, un montaggio, o un file di quelli che si vedono dal browser. */
internal class Wanted(val draft: String? = null, val project: String? = null, val file: File? = null, val place: PhotoPlace? = null, val title: String = "", val origins: List<File> = emptyList(), val video: Boolean = false, val sound: Boolean = false) {
    val keys get() = setOfNotNull(draft?.let { "draft:$it" }, project?.let { "project:$it" }, place?.key())
}

/** Le sessioni aperte nei browser: come nascono, chi le tiene, e quando si lasciano. Dal thread principale, salvo dove è detto. */
class BrowserEditing(private val app: CasadocApp) : Editing {
    private val editors = app.editors
    private val lens = PhotoLens()
    private val seats = ConcurrentHashMap<String, Seat>()
    private var watching: Job? = null

    init {
        app.inHand += ::documents
    }

    /** Le voci di Documenti aperte in un browser. */
    fun documents(): List<String> = seats.values.filter { it.gone == null }.flatMap { s -> s.keys.filter { it.startsWith("item:") }.map { it.removePrefix("item:").substringBefore('/') } }

    override fun seat(id: String) = seats[id]

    // ---------------------------------------------------------------- che cosa si apre

    /**
     * Le foto a metà che si possono riprendere da qui. Quella di un montaggio torna lì, e si finisce sul telefono; una che ha perso il suo originale non si vede: può
     * essere entrato in Cassaforte, e dentro ce n'è l'immagine. Bloccante.
     */
    private fun drafts() = app.photoDesk.drafts.all().filterValues { (i, _) ->
        val o = i.origin
        i.changed && o.clip == null && if (o.path != null) File(o.path).isFile else (o.document ?: o.item)?.let(app.library::has) == true
    }

    /** Quello che chiede [what]; ricontrolla tutto da capo. Bloccante, non dal thread principale. */
    internal fun wanted(what: JsonObject, shelf: (String) -> Shelf): Wanted {
        val (at, draft, project) = Triple(what["at"].text, what["draft"].text, what["project"].text)
        if (listOfNotNull(at, draft, project).size != 1) throw HttpProblem(400)
        if (draft != null) {
            // solo una che c'è: il nome non diventa un percorso prima
            val info = drafts()[draft]?.first ?: return sounds().keys.find { it.id == draft }?.let {
                Wanted(draft, place = it.origin, title = it.title, origins = listOfNotNull(it.origin.path?.let(::File), (it.origin.document ?: it.origin.item)?.let(app.library::home)), sound = true)
            } ?: throw Missing()
            return Wanted(draft, place = info.origin, title = info.title, origins = listOfNotNull(info.origin.path?.let(::File), info.origin.item?.takeIf { info.origin.document == null }?.let(app.library::home)))
        }
        if (project != null) {
            val known = VideoProjects.validId(project) && (app.montageDesk.projects.isDocument(project) || app.montageDesk.projects.list().any { it.id == project })
            if (!known) throw Missing()
            return Wanted(project = project, origins = if (app.montageDesk.projects.isDocument(project)) listOf(app.library.home(project)) else emptyList())
        }
        val s = shelf(at!!)
        val served = s.serve(at)
        if (served.make != null) {
            // un documento CasaDoc: si apre se è un montaggio
            val id = at.substringAfterLast('/')
            if (app.library.video(id) == null) throw FileProblem(UiText(R.string.edit_not_here))
            return Wanted(project = id, origins = served.origins)
        }
        val file = served.source
        val kind = FileTypes.of(file.name)?.kind
        val title = served.name.substringBeforeLast('.')
        val own = app.library.idOf(file)
        // un allegato di un documento CasaDoc: quello che se ne fa torna lì
        val inner = at.removePrefix("${DocumentShelf.TOP}:a/").takeIf { it != at }
        val place = if (own != null) PhotoPlace(null, item = own) else if (inner != null) PhotoPlace(null, document = inner.substringBefore('/'), item = inner.substringAfter('/')) else PhotoPlace(file.path, AppOutside(app).volumeOf(file).path)
        return when {
            kind == FileKind.PHOTO || SaveFormat.ofLayers(file) != null -> Wanted(file = file, place = place, title = title, origins = served.origins)
            kind == FileKind.AUDIO && SoundMedia.cuts(file) -> Wanted(file = file, place = place, title = title, origins = served.origins, sound = true)
            kind == FileKind.VIDEO -> Wanted(file = file, title = title, origins = served.origins, video = true)
            else -> throw FileProblem(UiText(R.string.edit_not_here))
        }
    }

    /** Un file da aggiungere, chiamato col suo posto; solo quelli che un progetto può usare. Bloccante. */
    private fun fileAt(shelf: (String) -> Shelf): (String) -> File = { at ->
        val s = try {
            shelf(at).serve(at)
        } catch (e: Missing) {
            throw FileProblem(UiText(R.string.common_file_gone))
        }
        val base = checkNotNull(app.library.projects).base
        if (s.make != null || ProjectPlace.spot(s.source, base).let { it !is ProjectSpot.Phone && it !is ProjectSpot.Document }) throw FileProblem(UiText(R.string.studio_cannot_use, s.name))
        s.source
    }

    /** Come si chiama dal browser un posto, al contrario di [wanted]; null se da lì non si vede. Bloccante. */
    private fun atOf(shelf: (String) -> Shelf): (PhotoPlace) -> String? = { p ->
        val at = when {
            p.path != null -> p.volume?.let { root -> "${PhoneShelf.TOP}:${Memory(File(root), "").id}/${File(p.path).relativeTo(File(root)).invariantSeparatorsPath}" }
            p.document != null -> "${DocumentShelf.TOP}:a/${p.document}/${p.item}"
            else -> p.item?.let { "${DocumentShelf.TOP}:i/$it" }
        }
        // passa dagli stessi controlli di quando lo si chiede
        at?.takeIf { runCatching { shelf(it).serve(it).source == app.soundDesk.fileOf(p) }.getOrDefault(false) }
    }

    override suspend fun open(guest: Guest, what: JsonObject, shelf: (String) -> Shelf): Opening {
        val w = withContext(Dispatchers.IO) { wanted(what, shelf) }
        val fresh = (what["fresh"] as? JsonBool)?.value == true
        // ricaricando la pagina si ritrova la sessione di prima
        seats.values.firstOrNull { it.guest === guest && it.holds(w.keys) }?.let { return Opening.Ready(it) }
        editors.holder(w.keys)?.let { return Opening.Held(it.browser) }
        if (w.file != null && !w.video) {
            val left = withContext(Dispatchers.IO) { left(w) }
            for (id in left) {
                editors.holder(setOf("draft:$id"))?.let { return Opening.Held(it.browser) }
                if (!fresh) return Opening.Unfinished(id)
            }
            // si ricomincia da capo, e quello che c'era si butta: l'ha chiesto chi sta al browser
            left.forEach(if (w.sound) app.soundDesk::delete else app.photoDesk::delete)
            // mentre si leggevano le bozze può averla aperta un altro
            editors.holder(w.keys)?.let { return Opening.Held(it.browser) }
        }
        if (seats.values.count { it.gone == null } >= MOST) throw FileProblem(UiText(R.string.edit_too_many))
        return editors.opening(w.keys, guest.name) {
            val seat = if (w.sound) sound(guest, w, shelf) else if (w.video || w.project != null) video(guest, w, shelf) else photo(guest, w, shelf)
            seat.origins = w.origins
            Opening.Ready(enter(seat))
        }
    }

    /** Le modifiche a metà di quello che si apre. Bloccante. */
    private fun left(w: Wanted): Set<String> = if (w.sound) sounds().keys.filter { it.origin.key() == w.place!!.key() }.mapTo(HashSet()) { it.id }
        else drafts().filter { (_, d) -> (d.first.origin.key() == w.place!!.key() || d.first.target?.key() == w.place.key()) }.keys

    /** Gli audio a metà che si possono riprendere da qui: quelli di cui c'è ancora tutto. Bloccante. */
    private fun sounds() = app.soundDesk.unfinished()

    private suspend fun sound(guest: Guest, w: Wanted, shelf: (String) -> Shelf): Seat {
        val desk = app.soundDesk
        if (w.draft != null) desk.flush()
        val make = withContext(Dispatchers.IO) { if (w.draft != null) desk.resume(w.draft) else desk.fresh(w.file!!, w.title, w.place!!) }
        return SoundSeat(app, newId(), guest, SystemClock::elapsedRealtime, fileAt(shelf), atOf(shelf), make)
    }

    private suspend fun photo(guest: Guest, w: Wanted, shelf: (String) -> Shelf): Seat {
        val desk = app.photoDesk
        val make: (PhotoHost) -> PhotoWork = if (w.draft != null) {
            desk.flush()
            val (project, info) = withContext(Dispatchers.IO) { desk.drafts.load(w.draft) } ?: throw FileProblem(UiText(R.string.photo_damaged));
            { host -> PhotoWork(host, w.draft, PixelStore(desk.drafts.folder(w.draft)), project, info) }
        } else {
            val file = w.file!!
            val born: PhotoDesk.Born = withContext(NonCancellable + Dispatchers.IO) {
                desk.begin(UUID.randomUUID().toString()) { store, folder, progress ->
                    if (SaveFormat.ofLayers(file) != null) desk.layered(file, w.title, w.place!!, true, store, progress) else desk.plain(file, w.title, w.place!!, store, folder, progress)
                }
            };
            { host -> PhotoWork(host, born.id, born.store, born.project, born.info) }
        }
        return PhotoSeat(app, newId(), guest, SystemClock::elapsedRealtime, lens, fileAt(shelf), atOf(shelf), make)
    }

    private suspend fun video(guest: Guest, w: Wanted, shelf: (String) -> Shelf): Seat {
        val projects = app.montageDesk.projects
        app.montageDesk.flush()
        val (project, document, names) = withContext(Dispatchers.IO) {
            val p = if (w.project != null) projects.load(w.project) ?: throw FileProblem(UiText(R.string.common_damaged_or_unreadable)) else {
                val clip = MontageWork.clipOf(w.file!!) { Sources(app).length(it) } ?: throw FileProblem(UiText(R.string.studio_cannot_use, w.file.name))
                projects.create(w.title, listOf(clip))
            }
            Triple(p, projects.isDocument(p.id), projects.names(p.id))
        }
        return VideoSeat(app, newId(), guest, SystemClock::elapsedRealtime, fileAt(shelf), { atOf(shelf)(PhotoPlace(it.path, AppOutside(app).volumeOf(it).path)) }) { host -> MontageWork(host, project, document).also { it.names = names } }
    }

    private fun newId() = UUID.randomUUID().toString()

    private fun enter(seat: Seat): Seat {
        // mentre si apriva è stato scollegato: non resta aperta per nessuno
        seat.touched = SystemClock.elapsedRealtime()
        seats[seat.id] = seat
        editors.enter(seat)
        watch()
        return seat
    }

    /** [guest] chiede quello che dice [what] a chi lo sta modificando; se glielo passa, qui c'è già la sua sessione. */
    override suspend fun claim(guest: Guest, what: JsonObject, shelf: (String) -> Shelf): Boolean {
        val w = withContext(Dispatchers.IO) { wanted(what, shelf) }
        val keys = w.keys + withContext(Dispatchers.IO) { if (w.place == null || w.draft != null) emptySet() else left(w).map { "draft:$it" } }
        if (seats.values.any { it.guest === guest && it.holds(keys) }) return true
        return when (val c = editors.claim(keys, guest.name)) {
            Editors.Claim.Free -> true
            Editors.Claim.Refused -> false
            is Editors.Claim.Given -> {
                val seat = when (val work = c.work) {
                    is PhotoWork -> PhotoSeat(app, newId(), guest, SystemClock::elapsedRealtime, lens, fileAt(shelf), atOf(shelf)) { work }
                    is MontageWork -> VideoSeat(app, newId(), guest, SystemClock::elapsedRealtime, fileAt(shelf), { atOf(shelf)(PhotoPlace(it.path, AppOutside(app).volumeOf(it).path)) }) { work }
                    is SoundWork -> SoundSeat(app, newId(), guest, SystemClock::elapsedRealtime, fileAt(shelf), atOf(shelf)) { work }
                    else -> return false
                }
                seat.origins = w.origins
                enter(seat)
                true
            }
        }
    }

    // ---------------------------------------------------------------- quando si lasciano

    override suspend fun close(seat: Seat, keep: Boolean) {
        // tolta dopo: finché non è tutto sul disco non la apre nessun altro
        try {
            seat.close(keep)
        } finally {
            seats -= seat.id
            editors.leave(seat)
        }
    }

    /** Un browser che non ascolta e non chiede niente se n'è andato. */
    private fun watch() {
        if (watching?.isActive == true) return
        watching = app.scope.launch {
            while (seats.isNotEmpty()) {
                delay(EVERY)
                for (s in seats.values.toList()) {
                    val away = !s.channel.listening && SystemClock.elapsedRealtime() - s.touched > AWAY
                    if (s.gone != null || !s.guest.inside || away) close(s, keep = true)
                }
            }
        }
    }

    override fun forget(files: Collection<File>) {
        for (s in seats.values) if (s.origins.any { o -> files.any { it.startsWith(o) || o.startsWith(it) } }) s.forget()
    }

    // ---------------------------------------------------------------- quello che è rimasto a metà

    override fun unfinished(): JsonObject {
        val photos = drafts().entries.sortedByDescending { it.value.second }
        return JsonObject(
            "photos" to JsonArray(photos.map { (id, d) -> JsonObject("draft" to JsonText(id), "title" to JsonText(d.first.title), "changed" to JsonNumber(d.second)) }),
            "sounds" to JsonArray(sounds().entries.sortedByDescending { it.value }.map { (d, at) -> JsonObject("draft" to JsonText(d.id), "title" to JsonText(d.title), "changed" to JsonNumber(at)) }),
            "projects" to JsonArray(app.montageDesk.projects.list().map { p -> JsonObject("project" to JsonText(p.id), "title" to JsonText(p.name), "changed" to JsonNumber(p.changed), "document" to JsonBool(false)) }),
        )
    }

    companion object {
        /** Quante sessioni insieme, fra tutti i browser: ognuna tiene aperti i suoi file. */
        const val MOST = 4

        /** Dopo quanto silenzio si pensa che il browser se ne sia andato. */
        const val AWAY = 60_000L
        private const val EVERY = 5_000L

        /** Qualcuno sta guardando l'app: il servizio che tiene acceso il collegamento non conta. */
        fun onScreen(): Boolean = RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <= RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}
