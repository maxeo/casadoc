package net.maxeo.casadoc.webedit

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import net.maxeo.casadoc.soundedit.SoundDraft
import net.maxeo.casadoc.soundedit.SoundMedia
import net.maxeo.casadoc.soundedit.SoundWork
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
import java.util.WeakHashMap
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

    /** Le voci di Documenti aperte in un browser, o usate da un montaggio, da una foto o da un audio che lo sono. */
    fun documents(): List<String> = seats.values.filter { it.gone == null }.flatMap { s ->
        s.keys.filter { it.startsWith("item:") }.map { it.removePrefix("item:").substringBefore('/') } + s.using.mapNotNull(app.library::ownerOf)
    }.distinct()

    override fun seat(id: String) = seats[id]

    // ---------------------------------------------------------------- che cosa si apre

    /**
     * Le foto a metà che [reach] può riprendere, fra quelle che vuole [which]. Quella di un montaggio torna lì, e si finisce sul telefono; una che ha perso il suo
     * originale non si vede, nemmeno se adesso c'è un altro file col suo nome: può essere entrato in Cassaforte, e dentro ce n'è l'immagine. Bloccante.
     */
    private fun drafts(reach: Reach, which: (DraftInfo) -> Boolean = { true }) = app.photoDesk.drafts.all().filterValues { (i, _) -> i.changed && i.origin.clip == null && which(i) && reach.draft(i) }
    /** Gli audio a metà che [reach] può riprendere, con la data: quelli di cui c'è ancora tutto. Bloccante. */
    private fun sounds(reach: Reach): Map<SoundDraft, Long> = app.soundDesk.unfinished().filterKeys(reach::draft)

    /** Le modifiche a metà di quello che si apre con [w]. Bloccante. */
    private fun left(reach: Reach, w: Wanted): Set<String> = if (w.sound) sounds(reach).keys.filter { it.origin.key() == w.place!!.key() }.mapTo(HashSet()) { it.id } else drafts(reach) { it.on(w.place!!) }.keys
    private fun DraftInfo.on(place: PhotoPlace) = origin.key() == place.key() || target?.key() == place.key()

    /** Quello che chiede [what]; ricontrolla tutto da capo. Bloccante, non dal thread principale. */
    internal fun wanted(what: JsonObject, shelf: (String) -> Shelf): Wanted {
        val (at, draft, project) = Triple(what["at"].text, what["draft"].text, what["project"].text)
        if (listOfNotNull(at, draft, project).size != 1) throw HttpProblem(400)
        if (draft != null) {
            // solo una che c'è: il nome non diventa un percorso prima
            val info = app.photoDesk.drafts.all()[draft]?.first?.takeIf { it.changed && it.origin.clip == null && Reach(app, shelf).draft(it) } ?: return sounds(Reach(app, shelf)).keys.find { it.id == draft }?.let {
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

    /** Una sessione che sta nascendo: fra quando si controllano i suoi file e quando c'è passa del tempo, e intanto possono entrare in Cassaforte. */
    private class Coming { val gone: MutableSet<File> = ConcurrentHashMap.newKeySet() }
    private val coming: MutableSet<Coming> = ConcurrentHashMap.newKeySet()

    private suspend fun <T> coming(block: suspend (Coming) -> T): T {
        val c = Coming()
        coming += c
        try {
            return block(c)
        } finally {
            coming -= c
        }
    }

    /** [seat] è appena entrata: se intanto uno dei suoi file se n'è andato, o con [good] non poteva averli, si chiude subito. */
    private suspend fun sure(seat: Seat, c: Coming, w: Wanted, good: () -> Boolean = { true }): Seat {
        val vault = withContext(Dispatchers.IO) { c.gone.isNotEmpty() && seat.uses(c.gone) }
        if (vault) seat.forget() else if (withContext(Dispatchers.IO) { !good() || w.file?.isFile == false || seat.lost() }) seat.forget(keep = true)
        if (seat.gone == null) return seat
        close(seat, keep = true)
        throw FileProblem(UiText(R.string.common_file_gone))
    }

    // ricaricando mentre si apre, la pagina nuova aspetta quello che la vecchia aveva chiesto: se no lo terrebbe lei stessa
    private val turns = WeakHashMap<Guest, Mutex>()

    override suspend fun open(guest: Guest, what: JsonObject, shelf: (String) -> Shelf): Opening =
        turns.getOrPut(guest) { Mutex() }.withLock { coming { open(guest, what, shelf, it) } }

    private suspend fun open(guest: Guest, what: JsonObject, shelf: (String) -> Shelf, c: Coming): Opening {
        val reach = Reach(app, shelf)
        val w = withContext(Dispatchers.IO) { wanted(what, shelf) }
        val fresh = (what["fresh"] as? JsonBool)?.value == true
        // ricaricando la pagina si ritrova la sessione di prima
        seats.values.firstOrNull { it.guest === guest && it.holds(w.keys) }?.let { return Opening.Ready(it) }
        // da un video nasce un montaggio nuovo, ma non due se la pagina si è ricaricata prima di sapere del primo
        if (w.video) seats.values.firstOrNull { it.guest === guest && !it.met && it.from == w.file && it.gone == null }?.let {
            it.touched = SystemClock.elapsedRealtime()
            return Opening.Ready(it)
        }
        editors.holder(w.keys)?.let { return Opening.Held(it.browser) }
        if (w.file != null && !w.video) {
            val left = withContext(Dispatchers.IO) { left(reach, w) }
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
            val seat = if (w.sound) sound(guest, w, reach) else if (w.video || w.project != null) video(guest, w, reach) else photo(guest, w, reach)
            seat.origins = w.origins
            if (w.video) seat.from = w.file
            Opening.Ready(sure(enter(seat), c, w))
        }
    }

    private suspend fun sound(guest: Guest, w: Wanted, reach: Reach): Seat {
        val desk = app.soundDesk
        if (w.draft != null) desk.flush()
        val make = withContext(Dispatchers.IO) { if (w.draft != null) desk.resume(w.draft) else desk.fresh(w.file!!, w.title, w.place!!) }
        return SoundSeat(app, newId(), guest, SystemClock::elapsedRealtime, reach, make)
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
    override suspend fun claim(guest: Guest, what: JsonObject, shelf: (String) -> Shelf): Boolean = coming { coming ->
        val reach = Reach(app, shelf)
        val w = withContext(Dispatchers.IO) { wanted(what, shelf) }
        val keys = w.keys + withContext(Dispatchers.IO) { if (w.place == null || w.draft != null) emptySet() else left(reach, w).map { "draft:$it" } }
        if (seats.values.any { it.guest === guest && it.holds(keys) }) return@coming true
        when (val c = editors.claim(keys, guest.name)) {
            Editors.Claim.Free -> true
            Editors.Claim.Refused -> false
            is Editors.Claim.Given -> editors.opening(keys, guest.name) {
                val work = c.work
                val seat = when (work) {
                    is PhotoWork -> PhotoSeat(app, newId(), guest, SystemClock::elapsedRealtime, lens, reach) { work }
                    is MontageWork -> VideoSeat(app, newId(), guest, SystemClock::elapsedRealtime, reach) { work }
                    is SoundWork -> SoundSeat(app, newId(), guest, SystemClock::elapsedRealtime, reach) { work }
                    else -> return@opening false
                }
                seat.origins = w.origins
                // sul telefono poteva avere file che da qui non si vedono
                sure(enter(seat), coming, w) { (work !is PhotoWork || reach.live(work.info)) && (work !is SoundWork || reach.live(work)) }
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
                    if (s.gone == null && lost(s)) s.forget(keep = true)
                    val away = !s.channel.listening && SystemClock.elapsedRealtime() - s.touched > if (s.leaving) SOON else AWAY
                    if (s.gone != null || !s.guest.inside || away) close(s, keep = true)
                }
            }
        }
    }

    // un file che si sta riscrivendo per un attimo può non esserci
    private suspend fun lost(s: Seat) = withContext(Dispatchers.IO) { s.lost() } && withContext(Dispatchers.IO) {
        delay(AGAIN)
        s.lost()
    }

    override fun forget(files: Collection<File>) {
        for (c in coming) c.gone += files
        for (s in seats.values) if (s.uses(files)) s.forget()
    }

    // ---------------------------------------------------------------- quello che è rimasto a metà

    override suspend fun drop(draft: String, shelf: (String) -> Shelf): Boolean {
        app.soundDesk.flush()
        withContext(Dispatchers.IO) { sounds(Reach(app, shelf)).keys.find { it.id == draft } } ?: return false
        // aperta da qualcuno si finirebbe per riscriverla
        editors.holder(setOf("draft:$draft"))?.let { h -> throw FileProblem(h.browser?.let { UiText(R.string.webedit_browser_has, it) } ?: UiText(R.string.webedit_phone_has)) }
        app.soundDesk.delete(draft)
        app.soundDesk.flush()
        return true
    }

    override fun unfinished(shelf: (String) -> Shelf): JsonObject {
        val reach = Reach(app, shelf)
        val photos = drafts(reach).entries.sortedByDescending { it.value.second }
        return JsonObject(
            "photos" to JsonArray(photos.map { (id, d) -> JsonObject("draft" to JsonText(id), "title" to JsonText(d.first.title), "changed" to JsonNumber(d.second)) }),
            "sounds" to JsonArray(sounds(reach).entries.sortedByDescending { it.value }.map { (d, at) -> JsonObject("draft" to JsonText(d.id), "title" to JsonText(d.title), "changed" to JsonNumber(at)) }),
            "projects" to JsonArray(app.montageDesk.projects.list().map { p -> JsonObject("project" to JsonText(p.id), "title" to JsonText(p.name), "changed" to JsonNumber(p.changed), "document" to JsonBool(false)) }),
        )
    }

    companion object {
        /** Quante sessioni insieme, fra tutti i browser: ognuna tiene aperti i suoi file. */
        const val MOST = 4

        /** Dopo quanto silenzio si pensa che il browser se ne sia andato. */
        const val AWAY = 60_000L

        /** Lo stesso, se la pagina ha detto che se ne andava: quanto basta a ricaricarla. */
        const val SOON = 10_000L

        /** Ogni quanto si guarda se c'è ancora, lui e i file che si usano. */
        private const val EVERY = 500L
        private const val AGAIN = 200L

        /** Qualcuno sta guardando l'app: il servizio che tiene acceso il collegamento non conta. */
        fun onScreen(): Boolean = RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <= RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}
