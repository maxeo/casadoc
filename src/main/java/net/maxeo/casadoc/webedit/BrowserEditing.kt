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
import net.maxeo.casadoc.photoedit.DraftInfo
import net.maxeo.casadoc.photoedit.PhotoHost
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PhotoWork
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.studio.MontageWork
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.web.DocumentShelf
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import net.maxeo.casadoc.web.Missing
import net.maxeo.casadoc.web.Shelf
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Quello che si apre: una foto a metà, un montaggio, o un file di quelli che si vedono dal browser. */
internal class Wanted(val draft: String? = null, val project: String? = null, val file: File? = null, val place: PhotoPlace? = null, val title: String = "", val origins: List<File> = emptyList(), val video: Boolean = false) {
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
     * Le foto a metà che [reach] può riprendere, fra quelle che vuole [which]. Quella di un montaggio torna lì, e si finisce sul telefono; una che ha perso il suo
     * originale non si vede, nemmeno se adesso c'è un altro file col suo nome: può essere entrato in Cassaforte, e dentro ce n'è l'immagine. Bloccante.
     */
    private fun drafts(reach: Reach, which: (DraftInfo) -> Boolean = { true }) = app.photoDesk.drafts.all().filterValues { (i, _) -> i.changed && i.origin.clip == null && which(i) && reach.draft(i) }
    private fun DraftInfo.on(place: PhotoPlace) = origin.key() == place.key() || target?.key() == place.key()

    /** Quello che chiede [what]; ricontrolla tutto da capo. Bloccante, non dal thread principale. */
    internal fun wanted(what: JsonObject, shelf: (String) -> Shelf): Wanted {
        val (at, draft, project) = Triple(what["at"].text, what["draft"].text, what["project"].text)
        if (listOfNotNull(at, draft, project).size != 1) throw HttpProblem(400)
        if (draft != null) {
            // solo una che c'è: il nome non diventa un percorso prima
            val info = app.photoDesk.drafts.all()[draft]?.first?.takeIf { it.changed && it.origin.clip == null && Reach(app, shelf).draft(it) } ?: throw Missing()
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
            kind == FileKind.VIDEO -> Wanted(file = file, title = title, origins = served.origins, video = true)
            else -> throw FileProblem(UiText(R.string.edit_not_here))
        }
    }

    override suspend fun open(guest: Guest, what: JsonObject, shelf: (String) -> Shelf): Opening {
        val reach = Reach(app, shelf)
        val w = withContext(Dispatchers.IO) { wanted(what, shelf) }
        val fresh = (what["fresh"] as? JsonBool)?.value == true
        // ricaricando la pagina si ritrova la sessione di prima
        seats.values.firstOrNull { it.guest === guest && it.holds(w.keys) }?.let { return Opening.Ready(it) }
        editors.holder(w.keys)?.let { return Opening.Held(it.browser) }
        if (w.file != null && !w.video) {
            val left = withContext(Dispatchers.IO) { drafts(reach) { it.on(w.place!!) } }.keys
            for (id in left) {
                editors.holder(setOf("draft:$id"))?.let { return Opening.Held(it.browser) }
                if (!fresh) return Opening.Unfinished(id)
            }
            // si ricomincia da capo, e quello che c'era si butta: l'ha chiesto chi sta al browser
            left.forEach(app.photoDesk::delete)
            // mentre si leggevano le bozze può averla aperta un altro
            editors.holder(w.keys)?.let { return Opening.Held(it.browser) }
        }
        if (seats.values.count { it.gone == null } >= MOST) throw FileProblem(UiText(R.string.edit_too_many))
        return editors.opening(w.keys, guest.name) {
            val seat = if (w.video || w.project != null) video(guest, w, reach) else photo(guest, w, reach)
            seat.origins = w.origins
            Opening.Ready(enter(seat))
        }
    }

    private suspend fun photo(guest: Guest, w: Wanted, reach: Reach): Seat {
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
        return PhotoSeat(app, newId(), guest, SystemClock::elapsedRealtime, lens, reach, make)
    }

    private suspend fun video(guest: Guest, w: Wanted, reach: Reach): Seat {
        val projects = app.montageDesk.projects
        app.montageDesk.flush()
        val (project, document, names) = withContext(Dispatchers.IO) {
            val p = if (w.project != null) projects.load(w.project) ?: throw FileProblem(UiText(R.string.common_damaged_or_unreadable)) else {
                val clip = MontageWork.clipOf(w.file!!) { Sources(app).length(it) } ?: throw FileProblem(UiText(R.string.studio_cannot_use, w.file.name))
                projects.create(w.title, listOf(clip))
            }
            Triple(p, projects.isDocument(p.id), projects.names(p.id))
        }
        return VideoSeat(app, newId(), guest, SystemClock::elapsedRealtime, reach) { host -> MontageWork(host, project, document).also { it.names = names } }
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
        val reach = Reach(app, shelf)
        val w = withContext(Dispatchers.IO) { wanted(what, shelf) }
        val keys = w.keys + withContext(Dispatchers.IO) { if (w.place == null || w.draft != null) emptySet() else drafts(reach) { it.on(w.place) }.keys.map { "draft:$it" } }
        if (seats.values.any { it.guest === guest && it.holds(keys) }) return true
        return when (val c = editors.claim(keys, guest.name)) {
            Editors.Claim.Free -> true
            Editors.Claim.Refused -> false
            is Editors.Claim.Given -> {
                val seat = when (val work = c.work) {
                    is PhotoWork -> PhotoSeat(app, newId(), guest, SystemClock::elapsedRealtime, lens, reach) { work }
                    is MontageWork -> VideoSeat(app, newId(), guest, SystemClock::elapsedRealtime, reach) { work }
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

    override fun unfinished(shelf: (String) -> Shelf): JsonObject {
        val photos = drafts(Reach(app, shelf)).entries.sortedByDescending { it.value.second }
        return JsonObject(
            "photos" to JsonArray(photos.map { (id, d) -> JsonObject("draft" to JsonText(id), "title" to JsonText(d.first.title), "changed" to JsonNumber(d.second)) }),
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
