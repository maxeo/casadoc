package net.maxeo.casadoc

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.SafeFile
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photo.decode.PhotoException
import net.maxeo.casadoc.photoedit.LayerFiles
import net.maxeo.casadoc.photoedit.ArtDraw
import net.maxeo.casadoc.photoedit.Art
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Cover
import net.maxeo.casadoc.photoedit.Cutting
import net.maxeo.casadoc.photoedit.DraftInfo
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.History
import net.maxeo.casadoc.photoedit.Job as BrushJob
import net.maxeo.casadoc.photoedit.Joining
import net.maxeo.casadoc.photoedit.Ink
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Made
import net.maxeo.casadoc.photoedit.Mask
import net.maxeo.casadoc.photoedit.Painting
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.SaveChoice
import net.maxeo.casadoc.photoedit.ProjectSource
import net.maxeo.casadoc.export.ExportChoice
import net.maxeo.casadoc.export.ExportFormat
import net.maxeo.casadoc.ui.export.ExportState
import net.maxeo.casadoc.ui.export.LayeredChoice
import net.maxeo.casadoc.ui.photoedit.detail
import net.maxeo.casadoc.ui.photoedit.label
import net.maxeo.casadoc.photoedit.STILL
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.photoedit.Selections
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.photoedit.gl.Screen
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.photoedit.Trace
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.photoedit.ClipPlace
import net.maxeo.casadoc.photoedit.FramePlace
import net.maxeo.casadoc.studio.FrameShot
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.photoedit.ReadyPhoto
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.ui.files.AppOutside
import net.maxeo.casadoc.vault.VaultShares
import net.maxeo.casadoc.video.PhotoEdits
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.Spot as ProjectSpot
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.video.poseOf
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** Gli strumenti dell'editor avanzato. */
enum class PhotoTool { LAYERS, MOVE, FILTERS, ADJUST, TEXT, DRAW, CUTOUT, SELECT, RETOUCH, MASK, CROP, SIZE }

/** L'immagine a livelli aperta: i passi fatti, il livello scelto, lo strumento in mano. Si salva da sola a ogni passo. */
class PhotoSession(private val owner: PhotoEditor, val id: String, val store: PixelStore, start: PhotoProject, info: DraftInfo) {
    var history by mutableStateOf(History(start))
        private set
    val project get() = history.now

    /** Com'era quando si è aperta: si rivede tenendo premuta l'immagine. */
    val start = start

    var info by mutableStateOf(info)
        internal set

    private var chosen by mutableStateOf(start.layers.lastOrNull()?.id)
    var selected
        get() = chosen
        set(v) {
            chosen = v
            // il livello scelto si deve trovare nell'elenco
            opened = opened + Edits.around(project, v).map { it.id }
        }

    /** I gruppi aperti nell'elenco dei livelli; un file ne può avere decine, e si parte da tutti chiusi. */
    var opened by mutableStateOf(emptySet<String>())
    val layer get() = project.find(selected)
    private var held by mutableStateOf<PhotoTool?>(null)
    var tool
        get() = held
        set(v) {
            if (v != held) hand.put()
            if (v != held && held == PhotoTool.CUTOUT) owner.rested()
            held = v
            picked = emptySet()
        }
    /** I livelli scelti insieme nell'elenco, tenendone premuto uno; vuoto: se ne sceglie uno per volta. */
    var picked by mutableStateOf(emptySet<String>())
    val hand = PhotoHand()

    /** Dov'è il dito sullo schermo mentre lavora, che cosa disegna, e come cambia intanto l'immagine. */
    var finger by mutableStateOf<Offset?>(null)
    internal var trace by mutableStateOf<Trace?>(null)
    var preview by mutableStateOf<((PhotoProject) -> PhotoProject)?>(null)

    /** Un lavoro sui punti non ancora finito: intanto si vede così. */
    internal class Waiting(val trace: Trace?, val show: ((PhotoProject) -> PhotoProject)?)

    internal val waiting = mutableStateListOf<Waiting>()

    /** Come sta cambiando il testo o la forma di un livello, finché non è ridisegnato davvero. */
    var sketch by mutableStateOf<Pair<String, Art>?>(null)
        internal set
    fun artOf(l: Layer?): Art? = l?.let { x -> sketch?.takeIf { it.first == x.id }?.second ?: (x.content as? Picture)?.made?.art }

    /** Dove si sta per scrivere un testo nuovo; [rewriting]: si cambia quello scelto. */
    var writing by mutableStateOf<Spot?>(null)
    var rewriting by mutableStateOf(false)

    /** Il livello nuovo su cui si sta disegnando, finché la prima pennellata non è pronta. */
    internal var sheet: Layer? = null

    /** L'immagine con quello che si sta facendo. */
    val shown get() = waiting.fold(project) { p, w -> w.show?.invoke(p) ?: p }.let { p -> preview?.invoke(p) ?: p }

    /** Falso finché l'immagine non si è vista una volta. */
    internal var drawn by mutableStateOf(false)
        private set
    internal var broken by mutableStateOf(false)

    // resta anche girando il telefono: a rifarlo si aspetterebbe ogni volta
    private var canvas: Screen? = null
    internal val screen get() = canvas ?: Screen(store, { drawn = true }) { broken = true }.also { canvas = it }

    internal fun hide() {
        canvas?.close()
        canvas = null
        if (held == PhotoTool.CUTOUT) owner.rested()
    }

    private var before: PhotoProject? = null

    /** Com'era all'inizio del gesto in corso: ogni movimento parte da qui. */
    val base get() = before ?: project

    /** Durante un gesto: si vede, ma il passo è uno solo, quando finisce ([settle]). */
    fun live(next: PhotoProject) {
        if (before == null) before = project
        history = history.copy(now = next)
    }

    fun settle() {
        val b = before ?: return
        before = null
        if (project == b) return
        history = history.add(project, b)
        changed(b)
    }

    fun step(next: PhotoProject) {
        settle()
        val b = project
        if (next == b) return
        history = history.add(next)
        changed(b)
    }

    fun undo() = turn(History::undo)
    fun redo() = turn(History::redo)

    private fun turn(way: (History) -> History) {
        if (waiting.isNotEmpty()) return
        settle()
        val b = project
        history = way(history)
        sketch = null
        preview = null
        hand.put()
        changed(b)
    }

    private fun changed(before: PhotoProject) {
        if (project.find(selected) == null) selected = project.layers.lastOrNull()?.id
        // scegliere una zona non cambia l'immagine
        if (project.copy(selection = null) != before.copy(selection = null)) info = info.copy(changed = true)
        owner.keep(this)
        owner.sharpen(this)
    }

    /** Lo stesso passo, scritto meglio: non se ne aggiunge un altro. */
    internal fun replace(next: PhotoProject) {
        history = history.copy(now = next)
        owner.keep(this)
    }

    fun update(id: String, live: Boolean = false, change: (Layer) -> Layer) = Edits.update(if (live) base else project, id, change).let { if (live) live(it) else step(it) }

    /** Cambia la regolazione [id]. */
    fun adjust(id: String, live: Boolean, settings: Adjustment) = update(id, live) { it.copy(content = Adjust(settings)) }
}

/** L'editor avanzato: che cosa è aperto, come si ritrova dopo che Android ha chiuso l'app, e come si salva. */
class PhotoEditor(private val model: AppViewModel) {
    private val app = model.app
    private val library = app.library
    private val drafts = Drafts(File(app.filesDir, Drafts.FOLDER))
    private val prefs = app.getSharedPreferences("photo-editor", 0)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private var keeping: Job? = null

    /** I documenti di cui c'è un'immagine a metà. */
    fun unfinishedIn(): Set<String> = drafts.documents()
    private var opening: Job? = null

    var session by mutableStateOf<PhotoSession?>(null)
        private set

    var saving by mutableStateOf(false)
        private set

    /** Una modifica mai finita, trovata mentre se ne apre un'altra: riprenderla o buttarla. La seconda è quello che si stava aprendo. */
    var unfinished by mutableStateOf<Pair<String, () -> Unit>?>(null)
        private set

    /** Quello che del file aperto non si può tenere modificabile, da dire una volta. */
    var warn by mutableStateOf(false)

    // ---------------------------------------------------------------- aprire

    /** Dopo una chiusura di Android si riapre quello che si stava facendo; se viene da Documenti ed è attivo il blocco si aspetta che lo richieda chi usa l'app. */
    fun restore() {
        if (session != null || opening?.isActive == true) return
        val id = prefs.getString(OPEN, null) ?: return
        opening = model.task {
            val found = withContext(Dispatchers.IO) { drafts.load(id) }
            if (found == null) return@task forget(id)
            if (found.second.origin.path == null && model.lock.engaged) return@task
            if (landing == null) back(id, found.first, found.second)
        }
    }

    /** Riapre una bozza; se era una foto del montaggio già finita la porta lì, e si riapre solo se il suo pezzo non c'è più. */
    private suspend fun back(id: String, project: PhotoProject, info: DraftInfo) {
        if (info.ready == null) return show(id, project, info, null)
        if (land(id, info)) return
        show(id, project, loose(info), null)
        session?.let(::keep)
        model.say(UiText(R.string.video_photo_gone))
    }

    /** Il ritocco veloce [e] continua qui: ritaglio e colori restano da cambiare. Con [cutout] si comincia scontornando. */
    fun open(e: PhotoEditing, with: List<Uri> = emptyList(), cutout: Boolean = false, then: ((PhotoSession) -> Unit)? = null) = ready {
        val retouch = e.now
        begin(UiText(R.string.retouch_opening), copy = true) { store, folder, progress ->
            val ref = PhotoFiles.bring(app, e.photo, store, e.photo.wide, progress, e.points(retouch))
            val exif = e.photo.data.exif?.bytes?.also { File(folder, "exif.bin").writeBytes(it) }
            // dietro al soggetto andrà altro: i colori valgono solo per la foto
            PhotoFiles.project(ref, retouch, e.photo.wide, tr(R.string.photoedit_layer_photo), tr(R.string.photoedit_light), retouch.look.mood?.let { tr(it.label) }.orEmpty())
                .let { p -> if (cutout) p.copy(layers = p.layers.mapIndexed { i, l -> if (i > 0) l.copy(clipped = true) else l }) else p } to DraftInfo(e.target.item.title, place(e.target), exif = exif != null, changed = true)
        }
        adding(with)
        if (then != null) opening?.invokeOnCompletion { session?.let(then) }
        if (cutout) opening?.invokeOnCompletion {
            session?.let { s ->
                s.selected = s.project.layers.first().id
                s.tool = PhotoTool.CUTOUT
            }
        }
    }

    /** Un'immagine a livelli messa insieme adesso, come il collage: [make] ne scrive i punti, [opened] quando è aperta. */
    fun open(title: String, origin: PhotoPlace, make: (PixelStore, Progress) -> PhotoProject, opened: () -> Unit) = ready {
        begin(UiText(R.string.retouch_opening), copy = false) { store, _, progress -> make(store, progress) to DraftInfo(title, origin, changed = true) }
        opening?.invokeOnCompletion { if (session != null) opened() }
    }

    /** Apre [target], foto semplice o coi livelli, e appena è aperta ci mette sopra le immagini [with]. */
    fun openAdding(target: RetouchTarget, with: List<Uri>) {
        if (SaveFormat.ofLayers(target.file) != null) open(target, with)
        else model.task { open(model.waiting(UiText(R.string.retouch_opening)) { PhotoEditing(app, target, RetouchPhoto.open(app, target.file)) }, with) }
    }

    // dopo «ready», che può aspettare la risposta su una modifica rimasta a metà; se l'apertura non riesce la sessione non c'è
    private fun adding(with: List<Uri>) {
        if (with.isNotEmpty()) opening?.invokeOnCompletion { if (session != null) add(with) }
    }

    /** Un file coi suoi livelli. */
    fun open(target: RetouchTarget, with: List<Uri> = emptyList()) = ready {
        begin(UiText(R.string.photoedit_opening_layers), copy = false) { store, _, progress ->
            if (!target.file.isFile) throw FileProblem(UiText(R.string.common_file_gone))
            val opened = LayerFiles.open(target.file, store) { progress.step((it * 1000).toLong(), 1000, "") }
            val o = Painter(store).use { opened.checked(store, it, tr(R.string.photoedit_layer_as_it_was)) }
            val named = o.project.copy(layers = o.project.layers.map { if (it.name.isEmpty()) it.copy(name = tr(R.string.photoedit_layer_photo)) else it })
            val format = SaveFormat.ofLayers(target.file)
            // un file di cui si perderebbe qualcosa non si riscrive: si salva una copia
            val own = o.lost.isEmpty() && !model.retouching.passing(target) && target.file.extension.lowercase() == format?.extension
            named to DraftInfo(target.item.title, place(target), if (own) place(target) else null, format, if (own) Drafts.stamp(target.file) else null, o.lost)
        }
        adding(with)
    }

    private fun place(t: RetouchTarget): PhotoPlace {
        val own = library.idOf(t.file)
        // senza un posto suo le copie vanno in Documenti
        return if (model.retouching.passing(t)) PhotoPlace(null) else if (t.document != null) PhotoPlace(null, document = t.document.id, item = t.item.id) else if (own != null) PhotoPlace(null, item = own) else PhotoPlace(t.file.path, t.volume.path)
    }

    /** La foto [clip] del progetto [project], aperto nell'editor video: con [done] torna lì. */
    fun open(project: String, clip: String) = fromVideo { bring(project, clip) }

    /**
     * Il fotogramma del pezzo [clip] di [s] sotto l'indicatore, o quello del ritocco [patch]. Si apre come si vede, con le zone nascoste già coperte: così quello che
     * coprono non può finire né nella bozza, né nel ritocco, né in una copia (vedi [FrameShot]).
     */
    fun frame(s: EditorSession, clip: String, sources: Sources, patch: String? = null) {
        val piece = PatchEdits.find(s.project, clip) ?: return
        val old = patch?.let { p -> piece.patches.find { it.id == p } ?: return }
        if (old == null && piece.patches.size >= PatchEdits.MOST) return model.say(UiText(R.string.video_frame_most, PatchEdits.MOST))
        val time = old?.at ?: piece.time(s.position) ?: return
        fromVideo {
            begin(UiText(R.string.retouch_opening), copy = false) { store, folder, progress ->
                if (!usable(piece.file)) throw FileProblem(UiText(R.string.common_file_gone))
                val shot = FrameShot.open(app, sources, piece, time, old) ?: throw FileProblem(UiText(R.string.video_freeze_failed))
                FrameShot.write(shot.before, drafts.before(folder.name))
                PhotoFiles.project(pixels(shot.shown, store, folder, progress), Retouch(), false, tr(R.string.photoedit_layer_photo), "") to
                    DraftInfo(tr(R.string.video_frame_edit), origin(piece.file, ClipPlace(s.project.id, clip, FramePlace(shot.at, old?.id, piece.pose))))
            }
        }
    }

    /** I punti di [b], per un livello. */
    private fun pixels(b: Bitmap, store: PixelStore, folder: File, progress: Progress): PixelRef {
        val temp = File(folder, "shown.png")
        try {
            FrameShot.write(b, temp)
            return PhotoFiles.bring(app, RetouchPhoto.open(app, temp), store, false, progress)
        } finally {
            temp.delete()
        }
    }

    private fun fromVideo(open: () -> Unit) {
        // quella che c'era sotto il montaggio si mette da parte, e si chiede che farne come di ogni altra non finita
        aside()
        if (session != null) return
        model.task {
            model.videoEditor.flush()
            // è già nel montaggio ma non ancora sul disco: la sua bozza serve ancora
            if (landing != null) return@task model.say(UiText(R.string.studio_not_saved))
            ready(open)
        }
    }

    private fun bring(project: String, clip: String) = begin(UiText(R.string.retouch_opening), copy = false) { store, folder, progress ->
        val piece = model.videoEditor.photo(project, clip) ?: throw FileProblem(UiText(R.string.common_file_gone))
        val name = model.videoEditor.session?.nameOf(piece.original).orEmpty().removeSuffix("." + piece.original.extension)
        val title = if (name.isEmpty() || UUID_NAME.matches(name)) tr(R.string.photoedit_layer_photo) else name
        val origin = origin(piece.original, ClipPlace(project, clip))
        val now = model.videoEditor.session?.project?.takeIf { it.id == project }
        val zones = now?.let { ZoneEdits.of(it, clip) }.orEmpty()
        if (zones.isNotEmpty()) {
            // anche i livelli di prima possono avere sotto la foto intera: si riparte da quello che si vede, già coperto
            if (!usable(piece.file)) throw FileProblem(UiText(R.string.common_file_gone))
            val span = checkNotNull(now?.clips?.find { it.id == clip } ?: now?.overlays?.find { it.id == clip })
            val covered = FrameShot.photo(Sources(app), piece.file, checkNotNull(now?.poseOf(clip)), zones, span.start, span.end) ?: throw FileProblem(UiText(R.string.video_freeze_failed))
            return@begin PhotoFiles.project(pixels(covered, store, folder, progress), Retouch(), false, tr(R.string.photoedit_layer_photo), "") to DraftInfo(title, origin)
        }
        layers(piece, store)?.let { return@begin it to DraftInfo(title, origin) }
        // mai cambiata, o coi livelli che non si leggono più: si parte da quello che si vede
        val file = piece.file
        if (!usable(file)) throw FileProblem(UiText(R.string.common_file_gone))
        val photo = RetouchPhoto.open(app, file)
        val ref = PhotoFiles.bring(app, photo, store, photo.wide, progress)
        val exif = photo.data.exif?.bytes?.also { File(folder, "exif.bin").writeBytes(it) }
        PhotoFiles.project(ref, Retouch(), photo.wide, tr(R.string.photoedit_layer_photo), "") to DraftInfo(title, origin, exif = exif != null)
    }

    private fun layers(piece: PhotoEdits.Piece, store: PixelStore): PhotoProject? = piece.made?.layers?.takeIf(::usable)?.let {
        try {
            LayerFiles.open(it, store).project
        } catch (e: IOException) {
            AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
            null
        }
    }

    /** La foto [photo] del montaggio [s] torna com'era: un passo da annullare, e quella cambiata resta finché serve ad annullare. */
    internal fun original(s: EditorSession, photo: PhotoEdits.Piece) {
        model.task {
            if (withContext(Dispatchers.IO) { photo.original.isFile }) {
                s.step(PhotoEdits.original(s.project, photo.id))
                if (ZoneEdits.of(s.project, photo.id).isNotEmpty()) model.say(UiText(R.string.zones_check))
            } else model.say(UiText(R.string.common_file_gone))
        }
    }

    /** Un progetto può venire da fuori: dell'app si apre solo quello che è dei progetti o di Documenti. La Cassaforte no, nemmeno per sbaglio. */
    private fun usable(file: File) = file.isFile && ProjectPlace.spot(file, base).let { it is ProjectSpot.Phone || it is ProjectSpot.Made || it is ProjectSpot.Document }
    private val base get() = checkNotNull(library.projects).base

    /** Dove andrebbe una copia della foto [file] del montaggio: accanto a lei, o al documento di cui fa parte. */
    private fun origin(file: File, clip: ClipPlace): PhotoPlace {
        val owner = clip.project.takeIf(library::exists) ?: library.ownerOf(file)
        return if (owner != null) PhotoPlace(null, item = owner, clip = clip)
        else if (ProjectPlace.spot(file, base) is ProjectSpot.Phone) PhotoPlace(file.path, AppOutside(app).volumeOf(file).path, clip = clip) else PhotoPlace(null, clip = clip)
    }

    /** Se c'è una modifica rimasta a metà prima si chiede che farne. */
    private fun ready(block: () -> Unit) {
        if (session != null || opening?.isActive == true) return
        val id = prefs.getString(OPEN, null)
        if (id != null && File(drafts.folder(id), "project.json").isFile) unfinished = id to block else block()
    }

    fun resume() {
        val id = unfinished?.first ?: return
        unfinished = null
        opening = model.task {
            val found = withContext(Dispatchers.IO) { drafts.load(id) } ?: return@task forget(id).also { model.say(UiText(R.string.photo_damaged)) }
            if (found.second.origin.path == null && model.lock.engaged && !model.lock.ask()) return@task
            back(id, found.first, found.second)
        }
    }

    fun discard() {
        val (id, next) = unfinished ?: return
        unfinished = null
        forget(id)
        next()
    }

    fun later() {
        unfinished = null
    }

    private fun begin(label: UiText, copy: Boolean, read: (PixelStore, File, Progress) -> Pair<PhotoProject, DraftInfo>) {
        val id = UUID.randomUUID().toString()
        opening = model.task {
            var kept = false
            try {
                val (store, found) = model.waiting(label) {
                    drafts.tidy(null)
                    val folder = drafts.folder(id)
                    val store = PixelStore(folder)
                    try {
                        val r = read(store, folder, Progress())
                        drafts.save(id, r.first, r.second)
                        store to r
                    } catch (e: OutOfMemoryError) {
                        throw FileProblem(RetouchPhoto.TOO_LARGE)
                    } catch (e: PhotoException) {
                        throw e
                    } catch (e: IOException) {
                        AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
                        throw if (e is net.maxeo.casadoc.l10n.ShownProblem) e else FileProblem(UiText(R.string.photo_damaged))
                    }
                }
                kept = true
                if (copy) model.retouching.close()
                show(id, found.first, found.second, store)
            } finally {
                if (!kept) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { drafts.delete(id) }
            }
        }
    }

    private fun show(id: String, project: PhotoProject, info: DraftInfo, store: PixelStore?) {
        prefs.edit().putString(OPEN, id).apply()
        session = PhotoSession(this, id, store ?: PixelStore(drafts.folder(id)), project, info)
        warn = info.lost.isNotEmpty() && store != null
    }

    private fun forget(id: String) {
        if (landing?.first == id) landing = null
        if (prefs.getString(OPEN, null) == id) prefs.edit().remove(OPEN).apply()
        app.scope.launch(writer) { drafts.delete(id) }
    }

    // ---------------------------------------------------------------- la bozza

    internal fun keep(s: PhotoSession) {
        val (project, info) = s.project to s.info
        val previous = keeping
        keeping = app.scope.launch(writer) {
            previous?.join()
            // l'ultimo stato può essere già più avanti: si scrive solo quello
            if (s.project !== project && session === s) return@launch
            try {
                drafts.save(s.id, project, info)
            } catch (e: Exception) {
                AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
                model.say(UiText(R.string.studio_not_saved))
            }
        }
    }

    /** Aspetta che l'ultimo passo sia su disco. */
    suspend fun flush() {
        session?.settle()
        keeping?.join()
    }

    // ---------------------------------------------------------------- salvare

    /** Uscendo si perderebbe qualcosa. */
    val unsaved get() = session?.info?.changed == true

    /** Un file coi livelli si salva nel suo formato, senza chiedere niente. */
    val direct get() = session?.info?.format != null

    /** Riscrive il file coi livelli, o ne fa una copia uguale se riscriverlo non si può; con [leave] poi si esce. */
    fun save(leave: Boolean = false) {
        val s = session ?: return
        val format = s.info.format ?: return
        val target = s.info.target ?: return copy(s, SaveChoice(format), leave)
        write(s, SaveChoice(format), leave) { temp, choice, _ ->
            val still = { f: File -> Drafts.stamp(f) == s.info.stamp }
            val done = when {
                target.path != null -> SafeFile.replace(File(target.path), temp.length(), { out -> temp.inputStream().use { it.copyTo(out, 1 shl 16) } }, still)
                target.document != null -> library.replaceAttachment(target.document, target.item!!, temp, still)
                else -> {
                    // il testo riconosciuto si ritrova dal contenuto: quello di adesso, dopo, non lo cercherebbe più nessuno
                    library.file(target.item!!)?.let(app.ocr::forget)
                    library.replaceFile(target.item, temp, still)
                }
            }
            // intanto l'ha cambiato qualcun altro: il suo resta, e il nostro va accanto
            if (done) target to UiText(R.string.photoedit_saved) else fresh(s, temp, choice) to UiText(R.string.photoedit_saved_copy_changed)
        }
    }

    /** Quanto manca a [done], da 0 a 1. */
    var finishing by mutableStateOf<Float?>(null)
        private set
    private var finish: Job? = null

    /** La bozza appena arrivata nel montaggio, e il suo progetto: si butta quando il montaggio è sul disco. */
    private var landing: Pair<String, String>? = null

    /**
     * «Fine»: l'immagine e i suoi livelli diventano due file nuovi, e il pezzo del montaggio fa vedere quella. Finché tutto non è sul disco resta la bozza: se
     * lo spazio finisce o l'app si chiude non si perde niente.
     */
    fun done() {
        val s = session ?: return
        if (s.info.origin.clip == null || saving || s.waiting.isNotEmpty()) return
        s.settle()
        if (!unsaved) return close()
        saving = true
        finishing = 0f
        finish = model.task {
            try {
                keeping?.join()
                val info = withContext(Dispatchers.IO) { finished(s, coroutineContext) }
                // da qui non si annulla più: la bozza dice già dove sono i file
                withContext(NonCancellable) {
                    if (!land(s.id, info)) {
                        s.info = loose(info)
                        keep(s)
                        flush()
                        info.ready?.let { r -> withContext(Dispatchers.IO) { app.made.unused(r.files) } }
                        model.say(UiText(R.string.video_photo_gone))
                    }
                }
            } finally {
                saving = false
                finishing = null
            }
        }
    }

    fun stop() {
        finish?.cancel()
    }

    /** Scrive il risultato e i livelli di [s], e lo segna nella bozza. */
    private fun finished(s: PhotoSession, context: CoroutineContext): DraftInfo {
        val p = s.project
        val frame = s.info.origin.clip?.frame
        val work = Retouching.folder()
        val written = ArrayList<File>()
        // in tutto pesano al più come i punti della bozza
        val room = drafts.folder(s.id).listFiles().orEmpty().sumOf { it.length() } + FileOperations.RESERVE
        if (app.filesDir.roomLeft() < room || !work.isDirectory && !work.mkdirs()) throw FileProblem(FileOperations.NO_SPACE)
        fun write(format: SaveFormat, side: Int?, from: Float, to: Float) = app.made.make(format.extension) { file ->
            PhotoFiles.write(p, s.store, SaveChoice(format, quality = 95, side = side), file, work, null, Progress { done, total, _ ->
                context.ensureActive()
                finishing = from + (to - from) * done / total.coerceAtLeast(1)
            })
        }.also { written += it }
        try {
            if (frame != null) {
                val info = s.info.copy(ready = retouched(s, frame, work) { context.ensureActive(); finishing = it }.also { written += it.files })
                context.ensureActive()
                drafts.save(s.id, p, info)
                return info
            }
            // il risultato non passa il 4K, come il video; i livelli restano interi
            val photo = write(if (PhotoFiles.holed(p)) SaveFormat.PNG else SaveFormat.JPG, PhotoEdits.side(p.width, p.height), 0f, 0.3f)
            val layers = write(LAYERS, null, 0.3f, 1f)
            context.ensureActive()
            val info = s.info.copy(ready = ReadyPhoto(photo.path, layers.path))
            drafts.save(s.id, p, info)
            return info
        } catch (e: Exception) {
            app.made.unused(written)
            if (e is IOException && e !is ShownProblem) {
                AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
                throw FileProblem(if (app.filesDir.roomLeft() < room) FileOperations.NO_SPACE else UiText(R.string.files_failed_io))
            }
            throw e
        }
    }

    /**
     * Quello che in [s] è cambiato dal fotogramma di partenza. Si tiene solo questo: coi livelli resterebbe nel progetto anche tutto il fotogramma. Il risultato si
     * scrive senza perdite, se no cambierebbe un po' dappertutto.
     */
    private fun retouched(s: PhotoSession, frame: FramePlace, work: File, step: (Float) -> Unit): ReadyPhoto {
        val after = File(work, UUID.randomUUID().toString())
        try {
            PhotoFiles.write(s.project, s.store, SaveChoice(SaveFormat.PNG), after, work, null, Progress { done, total, _ -> step(.6f * done / total.coerceAtLeast(1)) })
            val changed = FrameShot.changed(drafts.before(s.id), after, frame.pose) { step(.6f + .4f * it) } ?: return ReadyPhoto(null, null)
            return ReadyPhoto(app.made.make("png") { FrameShot.write(changed.picture, it) }.path, null, changed.whole)
        } finally {
            after.delete()
        }
    }

    /** Porta nel montaggio la foto finita della bozza [id]; falso se lì il suo pezzo non c'è più. */
    private suspend fun land(id: String, info: DraftInfo): Boolean {
        val clip = info.origin.clip ?: return false
        val ready = info.ready ?: return false
        landing = id to clip.project
        // il montaggio torna sullo schermo solo adesso, e legge già la foto nuova
        val there = if (clip.frame != null) model.videoEditor.put(clip.project, clip.clip, clip.frame, ready.photo?.let(::File), ready.whole)
        else model.videoEditor.put(clip.project, clip.clip, File(ready.photo!!), File(ready.layers!!))
        if (!there) {
            landing = null
            return false
        }
        session?.takeIf { it.id == id }?.let { s ->
            session = null
            s.hide()
            app.scope.launch(writer) { s.store.close() }
        }
        if (model.videoEditor.session?.saved == true) landed(clip.project)
        return true
    }

    /** Il montaggio [project] com'è adesso è sul disco: la bozza della foto che ci è arrivata non serve più. */
    internal fun landed(project: String) {
        landing?.takeIf { it.second == project }?.let { forget(it.first) }
    }

    /** Aprendo il progetto [project]: se una sua foto era finita e non ci era mai arrivata, ci arriva adesso. */
    internal fun arrive(project: String) {
        val id = prefs.getString(OPEN, null) ?: return
        if (landing != null || session != null) return
        model.task {
            val info = withContext(Dispatchers.IO) { drafts.load(id) }?.second ?: return@task
            // se il pezzo non c'è più lo si dirà riprendendo la bozza, non qui
            if (info.ready != null && info.origin.clip?.project == project && landing == null && session == null) land(id, info)
        }
    }

    /** [info] senza il montaggio, dove il suo posto non c'è più: è un'immagine come le altre, da salvare come copia. */
    private fun loose(info: DraftInfo) = info.copy(origin = info.origin.copy(clip = null).let { o -> if (o.item != null && !library.has(o.item)) PhotoPlace(null) else o }, ready = null, changed = true)

    /** La schermata «Salva con nome» di quello che è aperto adesso. */
    fun export(): ExportState? {
        val s = session ?: return null
        exported?.takeIf { it.first === s }?.let { return it.second }
        s.settle()
        val exif = drafts.exif(s.id).takeIf { s.info.exif && it.isFile }?.readBytes()
        val layered = SaveFormat.entries.filter { it.layers }.map { LayeredChoice(it.name, it.label, it.detail, it == SaveFormat.PSD) }
        // un file che ha già i livelli parte dal suo formato; una foto dove se ne sono aggiunti da PSD, perché unirli non si può disfare
        // Una foto solo scontornata parte invece da PNG: è un'immagine finita, con lo sfondo trasparente
        val keep = s.info.format ?: SaveFormat.PSD.takeIf { PhotoFiles.layered(s.project) && !PhotoFiles.cutOut(s.project) }
        val first = if (PhotoFiles.holed(s.project)) ExportFormat.PNG else ExportFormat.JPG
        return ExportState(app, ProjectSource(s.project, s.store), exif, Retouching.folder(), layered, keep?.name, first) { typed, layer, extension ->
            named(s, typed, layer?.let { SaveFormat.valueOf(it).extension } ?: extension, layer != null)
        }.also { exported = s to it }
    }

    // le scelte restano anche se Android rifà la schermata, per il tema o i caratteri
    private var exported: Pair<Any, ExportState>? = null

    fun endExport() {
        exported = null
    }

    fun saveAs(choice: ExportChoice, leave: Boolean = false) = saveAs(when (choice) {
        is ExportChoice.Layered -> SaveChoice(SaveFormat.valueOf(choice.id), name = choice.name, dpi = choice.dpi)
        is ExportChoice.Flat -> SaveChoice(SaveFormat.PNG, picture = choice, name = choice.name)
    }, leave)

    /** Salva in un file nuovo, com'è scritto in [choice]. */
    fun saveAs(choice: SaveChoice, leave: Boolean = false) {
        val s = session ?: return
        copy(s, choice, leave)
    }

    private fun copy(s: PhotoSession, choice: SaveChoice, leave: Boolean) {
        write(s, choice, leave) { temp, c, _ -> fresh(s, temp, c).let { it to UiText(if (it.path == null && it.document == null) R.string.photoedit_saved_documents else R.string.library_copy_saved_original_kept) } }
    }

    private fun write(s: PhotoSession, choice: SaveChoice, leave: Boolean, put: (File, SaveChoice, Progress) -> Pair<PhotoPlace, UiText>) {
        if (saving) return
        s.settle()
        val project = s.project
        if (app.files.state.value == null) saving = true
        app.files.start(UiText(R.string.retouch_saving_photo)) { progress ->
            val work = Retouching.folder()
            val temp = File(work, UUID.randomUUID().toString())
            try {
                if (!work.isDirectory && !work.mkdirs()) throw FileProblem(net.maxeo.casadoc.files.FileOperations.NO_SPACE)
                PhotoFiles.write(project, s.store, choice, temp, work, drafts.exif(s.id).takeIf { s.info.exif && it.isFile }?.readBytes(), progress)
                val (place, message) = put(temp, choice, progress)
                val file = fileOf(place)
                app.scope.launch(Dispatchers.Main) { saved(s, project, place, file, choice, leave) }
                Notice(message, file.takeIf { place.path != null || place.document == null })
            } finally {
                temp.delete()
                app.scope.launch(Dispatchers.Main) { saving = false }
            }
        }
    }

    private fun fileOf(p: PhotoPlace): File? = if (p.path != null) File(p.path) else if (p.document != null) library.attachment(p.document, p.item!!) else library.file(p.item!!)

    /** Un file nuovo accanto a quello di partenza; uno coi livelli, fatto da una foto del telefono, va in Documenti. */
    private fun fresh(s: PhotoSession, temp: File, choice: SaveChoice): PhotoPlace {
        val o = s.info.origin
        val made = model.retouching.place(
            // un nome scelto resta com'è; quello proposto prende la parola che lo distingue
            file = o.path?.let(::File), item = o.item, document = o.document, volume = o.volume?.let(::File), title = choice.name ?: s.info.title, word = if (choice.name == null) tr(R.string.retouch_suffix) else "",
            extension = choice.extension, mime = choice.mime,
            size = temp.length(), documents = toDocuments(o, choice.layers),
        ) { target -> if (!temp.renameTo(target)) temp.copyTo(target, overwrite = true) }
        return if (made is File) PhotoPlace(made.path, o.volume) else if (o.document != null) PhotoPlace(null, document = o.document, item = made as String) else PhotoPlace(null, item = made as String)
    }

    private fun toDocuments(o: PhotoPlace, layers: Boolean) = o.nowhere || layers && File(o.path.orEmpty()).extension.lowercase() !in LAYERED

    // il nome che avrà il file nuovo, chiesto alla stessa regola che lo crea
    private fun named(s: PhotoSession, typed: String?, extension: String, layers: Boolean): String {
        val o = s.info.origin
        return model.retouching.placeName(
            o.path?.let(::File), o.item, o.document, typed ?: s.info.title, if (typed == null) tr(R.string.retouch_suffix) else "", extension, toDocuments(o, layers),
        )
    }

    private fun saved(s: PhotoSession, project: PhotoProject, place: PhotoPlace, file: File?, choice: SaveChoice, leave: Boolean) {
        if (place.path != null) model.editing.changed(File(place.path)) else app.changed()
        // di una foto del montaggio se n'è fatta una copia: il montaggio l'aspetta ancora
        if (session !== s || s.info.origin.clip != null) return
        val same = s.project === project
        // da adesso si continua nel file nuovo; un'immagine finita invece non ha i livelli, e quello che si è fatto resta da salvare
        s.info = if (choice.layers) s.info.copy(target = place, format = choice.format, stamp = file?.let(Drafts::stamp), changed = !same, lost = emptySet()) else s.info.copy(changed = s.info.changed && !same)
        keep(s)
        if (leave && same) close()
    }

    /** Chiude senza salvare altro: la bozza si butta. */
    fun close() {
        val s = session ?: return
        session = null
        s.hide()
        warn = false
        prefs.edit().remove(OPEN).apply()
        app.scope.launch(writer) {
            keeping?.join()
            s.store.close()
            drafts.delete(s.id)
        }
    }

    // ---------------------------------------------------------------- lavori lunghi sui livelli

    /** Aggiunge delle foto come livelli sopra quello scelto. */
    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        // una della Cassaforte resterebbe in chiaro nella bozza
        if (uris.any { VaultShares.isOurs(app, it) }) return model.say(UiText(R.string.vault_items_already_inside))
        layers { s -> uris.map { bring(s, it) } }
    }

    /** La foto [uri] pronta da usare, ma ancora non nell'immagine: [use] decide dove va. */
    internal fun bring(uri: Uri, use: (PhotoSession, Layer) -> Unit) {
        if (VaultShares.isOurs(app, uri)) return model.say(UiText(R.string.vault_items_already_inside))
        layers({ s, made -> use(s, made.single()) }) { s -> listOf(bring(s, uri)) }
    }

    private fun bring(s: PhotoSession, uri: Uri): Layer {
        val title = model.describe(uri).first.substringBeforeLast('.')
        val own = uri.takeIf { it.scheme == "file" || it.authority == "${app.packageName}.files" }?.path?.let(::File)?.takeIf { it.isFile }
        if (own != null) return bring(s, own, title)
        val copy = File(Retouching.folder().also { it.mkdirs() }, UUID.randomUUID().toString())
        try {
            (app.contentResolver.openInputStream(uri) ?: throw FileProblem(UiText(R.string.common_file_gone))).use { input -> copy.outputStream().use { input.copyTo(it, 1 shl 16) } }
            return bring(s, copy, title)
        } finally {
            copy.delete()
        }
    }

    /** La foto appena scattata, in [file]; [done] quando non serve più. */
    fun shot(file: File, done: () -> Unit) {
        layers { s -> listOf(bring(s, file, tr(R.string.photoedit_layer_photo))) }?.invokeOnCompletion { done() } ?: done()
    }

    private fun bring(s: PhotoSession, file: File, title: String): Layer {
        val ref = PhotoFiles.bring(app, RetouchPhoto.open(app, file), s.store, s.project.wide, Progress())
        return Layer(Edits.newId(), title, Picture(ref, Edits.centered(s.project, ref.width, ref.height)))
    }

    /** Prepara delle immagini fuori dallo schermo, poi [use] le mette al loro posto: se non si dice, sopra al livello scelto. */
    private fun layers(use: (PhotoSession, List<Layer>) -> Unit = ::stack, read: (PhotoSession) -> List<Layer>): Job? {
        val s = session ?: return null
        return model.task {
            val made = model.waiting(UiText(R.string.retouch_opening)) {
                try {
                    read(s)
                } catch (e: OutOfMemoryError) {
                    throw FileProblem(RetouchPhoto.TOO_LARGE)
                }
            }
            if (session !== s) return@task
            use(s, made)
        }
    }

    /** Un livello trasparente sopra a quello scelto, grande come l'immagine: ci si disegna. */
    fun addEmpty() {
        val s = session ?: return
        val made = try {
            blank(s, tr(R.string.photoedit_add_empty))
        } catch (e: IOException) {
            AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
            return model.say(UiText(R.string.files_failed_io))
        }
        s.step(Edits.add(s.project, made, s.selected))
        s.selected = made.id
    }

    private fun stack(s: PhotoSession, made: List<Layer>) {
        var over = s.selected
        s.step(made.fold(s.project) { p, l -> Edits.add(p, l, over).also { over = l.id } })
        s.selected = over
        s.tool = PhotoTool.MOVE
    }

    // ---------------------------------------------------------------- selezioni e pennelli

    private val brushing = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val painter = Dispatchers.Default.limitedParallelism(1)

    /** Fa [work] sui punti senza fermare niente, un lavoro dopo l'altro; finché non è pronto si vede [w]. */
    internal fun turn(w: PhotoSession.Waiting, then: (PhotoSession) -> Unit = {}, quiet: Boolean = false, work: (PhotoSession, PhotoProject) -> PhotoProject) {
        val s = session ?: return
        s.waiting += w
        if (!quiet) {
            s.trace = null
            s.preview = null
        }
        model.task {
            try {
                brushing.withLock {
                    while (session === s) {
                        val from = s.project
                        val next = withContext(painter) {
                            try {
                                follow(s, from, work(s, from))
                            } catch (e: OutOfMemoryError) {
                                throw FileProblem(RetouchPhoto.TOO_LARGE)
                            }
                        }
                        // intanto si è mosso un cursore: si rifà su com'è adesso
                        if (session === s && s.project !== from) continue
                        if (session === s) {
                            if (quiet) { if (next != from) s.replace(next) } else s.step(next)
                            then(s)
                        }
                        break
                    }
                }
            } finally {
                s.waiting -= w
            }
        }
    }

    /** Se è cambiata la maschera di un soggetto con lo sfondo sfocato, si rifà anche quello che gli sta dietro. */
    private fun follow(s: PhotoSession, from: PhotoProject, to: PhotoProject): PhotoProject {
        if (to == from) return to
        var painter: Painter? = null
        return try {
            Cutting.follow(s.store, from, to) { painter ?: Painter(s.store).also { painter = it } }
        } finally {
            painter?.close()
        }
    }

    internal fun rested() = model.cutouts.rest()

    /** Una pennellata finita: [show] è come si vedeva mentre la si faceva. */
    internal fun paint(job: BrushJob, cover: Cover, show: (PhotoProject) -> PhotoProject) = turn(PhotoSession.Waiting(session?.trace, show)) { s, p -> Painting.done(s.store, p, job, cover) }

    /** Una pennellata di colore: sul livello [sheet], che se non c'è ancora si mette sopra a quello scelto. */
    internal fun draw(job: BrushJob, cover: Cover, sheet: Layer, over: String?, show: (PhotoProject) -> PhotoProject) = turn(PhotoSession.Waiting(null, show), { if (it.selected == over) it.selected = sheet.id }) { s, p -> Painting.done(s.store, sheet(p, sheet, over), job, cover) }

    internal fun sheet(p: PhotoProject, sheet: Layer, over: String?) = if (p.find(sheet.id) == null) Edits.add(p, sheet, over) else p

    // ---------------------------------------------------------------- testi e forme

    /** Fa vedere [art] al posto di quello del livello [id], mentre lo si cambia. */
    fun sketch(id: String, art: Art, zoom: Float) {
        val s = session ?: return
        val c = s.project.find(id)?.content as? Picture ?: return
        if (c.made == null) return
        val quick = ArtDraw.quick(s.store, art, ArtDraw.way(c), s.project.wide, zoom.toDouble())
        s.sketch = id to art
        s.preview = { p -> Edits.update(p, id) { it.copy(content = quick) } }
    }

    /** Ridisegna il livello [id] com'è adesso in [sketch]. */
    fun redraw() {
        val s = session ?: return
        val now = s.sketch ?: return
        val (id, art) = now
        turn(PhotoSession.Waiting(null, s.preview), { if (it.sketch === now) it.sketch = null }) { _, p ->
            val c = p.find(id)?.content as? Picture
            if (c?.made == null || c.made.art == art) p else Edits.update(p, id) { it.copy(content = ArtDraw.picture(s.store, art, ArtDraw.way(c), p.wide)) }
        }
    }

    fun redraw(id: String, art: Art, zoom: Float) {
        sketch(id, art, zoom)
        redraw()
    }

    /** Un testo o una forma in un livello nuovo, che diventa quello scelto. */
    fun place(art: Art, way: net.maxeo.casadoc.retouch.Affine, name: String, zoom: Float) {
        val s = session ?: return
        val id = Edits.newId()
        val over = s.selected
        val quick = Layer(id, name, ArtDraw.quick(s.store, art, way, s.project.wide, zoom.toDouble()))
        turn(PhotoSession.Waiting(null) { p -> Edits.add(p, quick, over) }, { it.selected = id }) { _, p -> Edits.add(p, Layer(id, name, ArtDraw.picture(s.store, art, way, p.wide)), over) }
    }

    /** Testi e forme ingranditi si ridisegnano alla grandezza nuova. */
    internal fun sharpen(s: PhotoSession) {
        if (session !== s || s.project.all.none(ArtDraw::stale)) return
        turn(PhotoSession.Waiting(null, null), quiet = true) { _, p ->
            p.all.filter(ArtDraw::stale).fold(p) { now, l -> (l.content as Picture).let { c -> Edits.update(now, l.id) { it.copy(content = ArtDraw.picture(s.store, c.made!!.art, ArtDraw.way(c), p.wide)) } } }
        }
    }

    /** Il colore dell'immagine nel punto [at]. */
    fun colorAt(at: Spot, done: (Int) -> Unit) {
        val s = session ?: return
        val p = s.project
        if (at.x !in 0.0..p.width.toDouble() || at.y !in 0.0..p.height.toDouble()) return
        model.task {
            val c = withContext(painter) { Painter(s.store).use { it.small(Edits.canvas(p, 1, 1, net.maxeo.casadoc.retouch.Affine.move(-kotlin.math.floor(at.x), -kotlin.math.floor(at.y))), 1) }.getPixel(0, 0) }
            if (c ushr 24 > 0) done(c and 0xffffff)
        }
    }

    /** Cambia la selezione. */
    fun pick(make: Selections.(PhotoProject) -> Mask?) = turn(PhotoSession.Waiting(session?.trace, null)) { s, p -> p.copy(selection = Selections(s.store).make(p)) }

    fun unpick() = session?.let { it.trace = null; it.step(it.project.copy(selection = null)) }

    // l'ultimo tocco della bacchetta, con la selezione che c'era prima: cambiando la tolleranza si rifà
    private class Touched(val at: Spot, val before: Mask?, val joining: Joining, var made: Mask?)

    private var touched: Touched? = null

    fun wand(at: Spot) {
        val s = session ?: return
        val t = Touched(at, s.project.selection, s.hand.joining, null)
        touched = t
        wand(s, t)
    }

    /** La bacchetta di nuovo nello stesso punto, com'è regolata adesso. */
    fun again() {
        val s = session ?: return
        val t = touched ?: return
        if (s.project.selection == t.made && t.made != null) wand(s, t)
    }

    private fun wand(s: PhotoSession, t: Touched) {
        val (tolerance, everywhere) = s.hand.tolerance to s.hand.everywhere
        turn(PhotoSession.Waiting(null, null), { t.made = it.project.selection }) { _, p ->
            p.copy(selection = Painter(s.store).use { Selections(s.store).wand(p.copy(selection = t.before), p, it, listOf(t.at), tolerance, everywhere, t.joining) })
        }
    }

    /** Nasconde del livello scelto quello che sta nella selezione, o ([outside]) tutto il resto. */
    fun erase(outside: Boolean) {
        val id = session?.selected ?: return
        turn(PhotoSession.Waiting(null, null)) { s, p -> Edits.update(p, id) { it.copy(mask = Selections(s.store).masked(p, it.mask, outside)) }.copy(selection = null) }
    }

    /** Il pezzo scelto in un livello nuovo; con [move] dal suo sparisce. */
    fun separate(move: Boolean) {
        val id = session?.selected ?: return
        val made = Edits.newId()
        turn(PhotoSession.Waiting(null, null), { it.selected = made }) { s, p ->
            val l = p.find(id) ?: return@turn p
            val all = Selections(s.store)
            val piece = Edits.duplicate(PhotoProject(1, 1, listOf(l)), l.id, tr(R.string.photoedit_cut_name, l.name)).layers[1].copy(id = made, mask = all.masked(p, l.mask, true), locked = false)
            val rest = if (move) Edits.update(p, id) { it.copy(mask = all.masked(p, it.mask, false)) } else p
            Edits.add(rest, piece, id)
        }
    }

    fun maskWithSelection() {
        val id = session?.selected ?: return
        turn(PhotoSession.Waiting(null, null)) { s, p -> Edits.update(p, id) { it.copy(mask = Selections(s.store).masked(p, it.mask, true)) } }
    }

    fun invertMask() {
        val id = session?.selected ?: return
        turn(PhotoSession.Waiting(null, null)) { s, p ->
            Edits.update(p, id) { l -> l.copy(mask = l.mask?.let { m -> Selections(s.store).inverted(p.copy(selection = m))?.copy(outside = 255 - m.outside, on = m.on) ?: Mask(s.store.create(1, 1, intArrayOf(0), 1), STILL, 255 - m.outside) }) }
        }
    }

    /** Il pallino degli strumenti: null finché non si è scelto se averlo; [dotPlace] è dove sta, in proporzione allo schermo. */
    var dot by mutableStateOf(if (prefs.contains("dot")) prefs.getBoolean("dot", false) else null)
        private set
    var dotPlace by mutableStateOf(Offset(prefs.getFloat("dot-x", 0.88f), prefs.getFloat("dot-y", 0.55f)))
        private set

    fun dot(on: Boolean) {
        dot = on
        prefs.edit().putBoolean("dot", on).apply()
    }

    fun moveDot(to: Offset) {
        dotPlace = to
        prefs.edit().putFloat("dot-x", to.x).putFloat("dot-y", to.y).apply()
    }

    /** Toglie l'editor dallo schermo senza perdere niente: la bozza resta, e si ritrova. */
    fun aside() {
        val s = session?.takeIf { !saving } ?: return
        s.settle()
        session = null
        s.hide()
        warn = false
        app.scope.launch(writer) {
            keeping?.join()
            s.store.close()
        }
    }

    /** Fonde [layers] in un livello solo, al posto di [place], e toglie gli altri. */
    fun merge(layers: List<Layer>, place: Layer) {
        val s = session ?: return
        val from = s.project
        model.task {
            val ref = model.waiting(UiText(R.string.photoedit_merging)) { Painter(s.store).use { it.flat(from.copy(layers = layers)) } }
            if (session !== s || s.project !== from) return@task
            val whole = layers.size == from.layers.size && layers.zip(from.layers).all { (a, b) -> a.id == b.id }
            val one = place.copy(content = Picture(ref), opacity = 1f, mask = null, clipped = false, visible = true, blend = if (whole) Blend.NORMAL else place.blend)
            s.step(layers.filter { it.id != place.id }.fold(Edits.replace(from, place.id) { listOf(one) }) { p, l -> Edits.replace(p, l.id) { emptyList() } })
            s.selected = one.id
        }
    }

    companion object {
        private const val OPEN = "open"

        /** Dove stanno i livelli delle foto di un montaggio. Nessun formato ne perde, e questo con una foto vera pesa meno degli altri: li prova `LayersOfClipsTest`. */
        internal val LAYERS = SaveFormat.ORA

        /** Un livello trasparente grande come l'immagine, su cui si può disegnare. */
        internal fun blank(s: PhotoSession, name: String) = Layer(Edits.newId(), name, Picture(s.store.blank(s.project.width, s.project.height), STILL, Made(Ink, STILL)))

        /** Il nome di un file fatto dall'app: non dice niente a nessuno. */
        private val UUID_NAME = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

        /** Un file coi livelli resta dov'era; una foto no. */
        val LAYERED = setOf("psd", "psb", "ora", "pcraft", "xcf", "kra")
    }
}
