package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.createVideo
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.FramePlace
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.SaveEstimate
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.abilities
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PhotoEdits
import net.maxeo.casadoc.video.SaveChoice
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SaveGroup
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.video.heard
import java.io.File
import java.io.IOException
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.studio.Copied
import net.maxeo.casadoc.studio.MontageHost
import net.maxeo.casadoc.studio.MontageMedia
import net.maxeo.casadoc.studio.MontageWatcher
import net.maxeo.casadoc.studio.MontageWork
import net.maxeo.casadoc.studio.SourceMedia
import net.maxeo.casadoc.studio.VideoCommands
import net.maxeo.casadoc.studio.VideoOrder
import net.maxeo.casadoc.webedit.Holder
import net.maxeo.casadoc.webedit.keys

/**
 * Il progetto aperto nell'editor del telefono: quello che si vede di [work], che è la sessione vera, e quello che riguarda solo lo schermo (dove si è, che cosa è scelto). Si
 * modifica coi comandi di [VideoCommands], e si salva da solo.
 */
class EditorSession(private val owner: VideoEditor, val work: MontageWork, position: Long) : MontageWatcher {
    var history by mutableStateOf(work.history)
        private set
    val project get() = history.now

    /** È un Video CasaDoc: le modifiche si salvano nel documento. */
    val document get() = work.document

    /** Dove si è nel montaggio. */
    var position by mutableLongStateOf(position.coerceIn(0, work.project.length))

    /** Il pezzo scelto toccandolo; -1 nessuno. */
    var selected by mutableStateOf(-1)

    /** O quello di una delle altre tracce video, dal suo id. */
    var selectedOver by mutableStateOf<String?>(null)

    /** O l'audio, dal suo id. */
    var selectedSound by mutableStateOf<String?>(null)

    /** L'inizio del tratto e, quando c'è, la fine. */
    var markStart by mutableStateOf<Long?>(null)
    var markEnd by mutableStateOf<Long?>(null)

    /** Pixel per secondo della striscia, in dp. */
    var zoom by mutableStateOf(NORMAL)
    var snap by mutableStateOf(true)

    private var names by mutableStateOf(work.names)

    /** Il nome da mostrare di [file]. */
    fun nameOf(file: File) = names[file] ?: file.name

    /** Salvato su disco l'ultimo passo. */
    var saved by mutableStateOf(work.saved)
        private set

    init {
        work.watch(this)
    }

    override fun changed() {
        val before = history.now
        history = work.history
        names = work.names
        saved = work.saved
        // finché si trascina non si sposta niente: tornando indietro col dito si ritrova tutto
        if (work.moving || project === before && !stretched) return
        stretched = false
        position = position.coerceIn(0, project.length)
        if (selected >= project.clips.size) selected = -1
        if (project.overlays.none { it.id == selectedOver }) selectedOver = null
        if (project.sounds.none { it.id == selectedSound }) selectedSound = null
    }

    // durante un gesto la posizione può essere rimasta oltre la fine
    private var stretched = false

    /** Sparisce dallo schermo. */
    internal fun hide() = work.unwatch(this)

    /** Il tratto scelto, o il pezzo scelto; null se non c'è né l'uno né l'altro. */
    val span: LongRange?
        get() {
            val a = markStart
            val b = markEnd
            if (a != null && b != null) return minOf(a, b)..maxOf(a, b)
            val i = selected.takeIf { it in project.clips.indices } ?: return null
            val s = project.starts[i]
            return s..s + project.clips[i].length
        }

    /** Il tratto su cui lavorano effetti e audio: quello scelto, o il pezzo sotto la posizione. */
    val target: LongRange
        get() = span ?: Edits.clipAt(project, position).let { i ->
            if (i < 0) 0L..0L else project.starts[i].let { it..it + project.clips[i].length }
        }

    /** Fa [order]; con [live] il gesto non è finito. Falso se non si può, e lo si dice. */
    fun run(order: VideoOrder, live: Boolean = false): Boolean {
        if (live) stretched = true
        return try {
            work.run(order, live)
            true
        } catch (e: FileProblem) {
            work.cancel()
            owner.say(e.text)
            false
        }
    }

    /** Come [run], per quello che si fa in disparte: aspetta che sia finito. Vero se il montaggio è cambiato. */
    suspend fun finish(order: VideoOrder): Boolean {
        val before = project
        try {
            work.run(order)?.join()
        } catch (e: FileProblem) {
            owner.say(e.text)
        }
        return project !== before
    }

    /** Un passo che viene da fuori dell'editor: la fotocamera, l'editor di foto. */
    fun step(changed: VideoProject) = work.step(changed)

    val base get() = work.base
    fun settle() = work.settle()

    fun undo() = turn(work::undo)
    fun redo() = turn(work::redo)

    private fun turn(way: () -> Unit) {
        way()
        clear()
        position = position.coerceIn(0, project.length)
    }

    fun clear() {
        selected = -1
        selectedOver = null
        selectedSound = null
        markStart = null
        markEnd = null
    }

    companion object {
        const val WHOLE = 14f
        const val NORMAL = 34f
        const val CLOSE = 80f
    }
}

/** L'editor video: quale progetto è aperto e come si ritrova dopo che Android ha chiuso l'app. */
class VideoEditor(private val model: AppViewModel) : MontageHost, Holder {
    private val app = model.app
    private val studio get() = model.studio
    /** La prima volta che si sceglie un pezzo si dice che si trascina, e poi mai più. */
    fun hintDrag() {
        if (prefs.getBoolean(DRAGGED, false)) return
        prefs.edit().putBoolean(DRAGGED, true).apply()
        say(UiText(R.string.move_drag_hint))
    }

    private val prefs = app.getSharedPreferences(if (model.viewer == null) "video-editor" else "video-editor-screen", 0)

    var session by mutableStateOf<EditorSession?>(null)
        private set

    internal val sources = Sources(app)
    override val media: MontageMedia = SourceMedia(app, sources)
    override var copied by mutableStateOf<Copied?>(null)

    override fun say(text: UiText) = model.say(text)
    override fun task(block: suspend () -> Unit) = model.task(block = block)
    override suspend fun <T> waiting(label: UiText, block: () -> T): T = model.waiting(label, block)

    /** Sul telefono un file si dice col suo percorso. */
    override fun file(name: String) = File(name)

    /** L'elenco dei progetti è aperto. */
    var listOpen by mutableStateOf(false)

    /** Si sta aprendo un progetto. */
    var opening by mutableStateOf(false)
        private set

    /** Dopo una chiusura di Android: si riapre lo stesso progetto nello stesso punto. */
    fun restore() {
        val id = prefs.getString(OPEN, null) ?: return
        // un documento può stare in una cartella protetta: con il blocco attivo si riapre solo dalla sua cartella
        if (model.lock.engaged && studio.projects.isDocument(id)) return
        // chi guarda da lontano non lo sta chiedendo: la domanda si fa quando lo apre
        if (model.viewer != null && model.elsewhere("project:$id") != null) return
        if (studio.open == null && studio.camera == null) studio.open = id
    }

    /** Legge il progetto che [VideoStudio.open] dice, se non è già quello aperto. */
    suspend fun follow(id: String?) {
        if (id == null) {
            drop()
            prefs.edit().remove(OPEN).apply()
            return
        }
        if (session?.project?.id == id) return
        val given = adopted?.takeIf { it.project.id == id }
        adopted = null
        if (given == null && model.elsewhere("project:$id") != null) {
            // lo si sta modificando da un altro posto: si riapre solo se chi è qui vuole continuare lui
            drop()
            studio.open = null
            return model.fromBrowser("project:$id") { work ->
                adopted = work as? MontageWork
                studio.open = id
            }
        }
        if (given != null) {
            given.host = this
            prefs.edit().putString(OPEN, id).apply()
            session = EditorSession(this, given, 0)
            return
        }
        opening = true
        try {
            app.montageDesk.flush()
            val (p, document, names) = withContext(Dispatchers.IO) { Triple(studio.projects.load(id), studio.projects.isDocument(id), studio.projects.names(id)) }
            if (p == null) {
                studio.open = null
                prefs.edit().remove(OPEN).apply()
                return
            }
            if (!withContext(Dispatchers.IO) { model.shows(p.files) }) {
                studio.open = null
                prefs.edit().remove(OPEN).apply()
                return model.say(UiText(R.string.screen_locked))
            }
            val at = if (prefs.getString(OPEN, null) == id) prefs.getLong(POSITION, 0) else 0
            prefs.edit().putString(OPEN, id).apply()
            session = EditorSession(this, MontageWork(this, p, document).also { it.names = names }, at).also(::selectRecorded)
            // una foto finita e mai arrivata qui, perché l'app si era chiusa prima
            model.photoEditor.arrive(id)
        } finally {
            opening = false
        }
    }

    // passato da un altro posto: lo prende [follow], che è chi apre
    private var adopted: MontageWork? = null

    override val browser: String? get() = model.viewer?.name

    // quello appena toccato non è ancora suo: prima [follow] guarda se lo si sta modificando altrove
    override fun holds(keys: Set<String>) = session?.work?.keys()?.any { it in keys } ?: listOfNotNull(studio.open.takeIf { opening }, adopted?.project?.id, studio.camera?.id).any { "project:$it" in keys || "item:$it" in keys }

    override val using get() = session?.work?.files.orEmpty()

    override suspend fun asked(by: String): Boolean = session?.let { model.hands(by, it.project.name) } == true

    override suspend fun release(to: String?): Any? {
        val s = session ?: return null
        val id = s.project.id
        // la fotocamera sta per aggiungerci una ripresa, o l'editor di foto una foto
        if (studio.camera != null || model.photoEditor.session?.info?.origin?.clip?.project == id) return null
        s.settle()
        remember(s.position)
        s.hide()
        session = null
        studio.open = null
        prefs.edit().remove(OPEN).apply()
        if (to == null) model.say(UiText(R.string.edit_now_phone))
        app.montageDesk.flush()
        return s.work
    }

    /** Chi guardava da un browser se n'è andato: è tutto salvato, e tornando si riapre da dov'era. */
    internal suspend fun away() {
        session?.let { remember(it.position) }
        flush()
        session?.takeIf { it.document }?.let { app.montageDesk.finish(it.project.id) }
        drop()
        studio.open = null
    }

    /** Rilegge il progetto, cambiato da fuori (la fotocamera); i passi fatti restano. */
    suspend fun reload() {
        val s = session ?: return
        val p = withContext(Dispatchers.IO) { studio.projects.load(s.project.id) } ?: return
        if (p.copy(changed = 0) != s.project.copy(changed = 0)) {
            s.step(p)
            s.position = s.project.starts.getOrNull(lastTake(s.project)) ?: 0
        }
        selectRecorded(s)
    }

    private fun selectRecorded(session: EditorSession) {
        if (studio.capturedProject != session.project.id) return
        studio.capturedProject = null
        session.selected = lastTake(session.project)
        session.position = session.project.starts.getOrNull(session.selected) ?: 0
    }

    /** Il primo pezzo dell'ultima ripresa: se la seconda fotocamera si è accesa a metà, i pezzi sono più d'uno. */
    private fun lastTake(project: VideoProject): Int {
        val file = project.clips.lastOrNull()?.file
        return project.clips.indexOfLast { it.file != file } + if (file == null) 0 else 1
    }

    fun remember(position: Long) {
        prefs.edit().putLong(POSITION, position).apply()
    }

    override fun save(w: MontageWork, p: VideoProject) = app.montageDesk.save(w, p) { model.photoEditor.landed(p.id) }

    /** Aspetta che l'ultimo passo sia su disco. */
    suspend fun flush() {
        session?.settle()
        app.montageDesk.flush()
    }

    fun close(): Job {
        session?.let { remember(it.position) }
        return app.scope.launch(Dispatchers.Main) {
            flush()
            val id = session?.takeIf { it.document }?.project?.id
            if (id != null) {
                app.montageDesk.finish(id)
                // il pezzo copiato userebbe le riprese dentro il documento, che può sparire o essere protetto
                if (copied?.files.orEmpty().any { app.library.ownerOf(it) == id }) copied = null
            }
            closed()
            withContext(Dispatchers.IO) { app.made.tidy() }
        }
    }

    // la schermata se ne va con [VideoStudio.open], e non farebbe in tempo a dimenticare la sessione: riaprendo si rilegge dal disco
    private fun closed() {
        studio.open = null
        drop()
        prefs.edit().remove(OPEN).apply()
    }

    private fun drop() {
        session?.let {
            it.hide()
            it.work.open = false
        }
        session = null
    }

    /** [project] diventa un Video CasaDoc in Documenti, con dentro una copia dei suoi file; il progetto resta. */
    fun saveAsDocument(project: VideoProject) {
        val folder = model.folder.takeIf { !model.closed(it) }
        app.files.start(UiText(R.string.videodoc_saving)) { progress ->
            val id = app.made.using { app.library.createVideo(project, project.name.ifBlank { tr(R.string.common_video) }, folder, take = false, progress, studio::cover) }
            app.changed()
            Notice(UiText(R.string.videodoc_saved), document = id)
        }
    }

    /** Il fotogramma sotto l'indicatore diventa una foto lì: un passo solo da annullare. */
    fun freeze(s: EditorSession) {
        model.task {
            val before = s.project.clips.mapTo(HashSet()) { it.id }
            if (!s.finish(VideoCommands.freeze(VideoCommands.AT of s.position))) return@task
            val index = s.project.clips.indexOfFirst { it.still && it.id !in before }
            s.clear()
            s.project.starts.getOrNull(index)?.let { s.position = it }
        }
    }

    /** La foto [clip] del progetto [project], se è quello aperto. */
    internal fun photo(project: String, clip: String) = session?.takeIf { it.project.id == project }?.let { PhotoEdits.find(it.project, clip) }

    /**
     * Mette [photo], che si riapre da [layers], al posto della foto [clip] del progetto [project]: un passo solo da annullare. Se il progetto non è aperto lo si
     * apre. Falso se la foto o il progetto non ci sono più. Che sia anche sul disco lo si saprà con [PhotoEditor.landed].
     */
    internal suspend fun put(project: String, clip: String, photo: File, layers: File): Boolean {
        val s = reopened(project) ?: return false
        val next = PhotoEdits.edited(s.project, clip, photo, layers) ?: return false
        s.step(next)
        // ritagliata o spostata, sotto la zona può esserci altro
        if (ZoneEdits.of(next, clip).isNotEmpty()) model.say(UiText(R.string.zones_check))
        return true
    }

    /** Un fotogramma appena ritoccato, da far rivedere: [patch] del pezzo [clip]. [whole]: è cambiata quasi tutta l'immagine. */
    class Retouched(val clip: String, val patch: String, val whole: Boolean)

    var retouched by mutableStateOf<Retouched?>(null)

    /** Vero solo la prima volta: che il ritocco resta fermo si dice una volta sola. */
    internal fun firstRetouch() = !prefs.getBoolean(RETOUCHED, false).also { prefs.edit().putBoolean(RETOUCHED, true).apply() }

    /** Come [put], per il ritocco di un fotogramma: con [image] null se ne va quello che si era riaperto. */
    internal suspend fun put(project: String, clip: String, frame: FramePlace, image: File?, whole: Boolean): Boolean {
        val s = reopened(project) ?: return false
        val before = PatchEdits.find(s.project, clip)?.patches.orEmpty().mapTo(HashSet()) { it.id }
        val next = PatchEdits.put(s.project, clip, frame.patch, image, frame.at, VideoProjects::newId) ?: return false
        s.step(next)
        val patch = frame.patch ?: PatchEdits.find(next, clip)!!.patches.first { it.id !in before }.id
        if (image != null) retouched = Retouched(clip, patch, whole)
        return true
    }

    /** Il progetto [project] aperto, coi gesti finiti; null se non c'è più. */
    private suspend fun reopened(project: String): EditorSession? {
        if (session?.project?.id != project) {
            // quello aperto finisce di salvare e si chiude; a leggere l'altro ci pensa la schermata
            if (session != null) close().join()
            studio.open = project
            snapshotFlow { session?.project?.id to studio.open }.first { (now, open) -> now == project || open != project }
        }
        return session?.takeIf { it.project.id == project }?.also { it.settle() }
    }

    /** Smette di modificare il documento [id], se è quello aperto: sta per essere sostituito. */
    suspend fun leave(id: String) = withContext(Dispatchers.Main) {
        if (studio.open != id) return@withContext
        flush()
        closed()
    }

    /** Apre la fotocamera per aggiungere in fondo; prima salva. */
    override fun record() {
        val s = session ?: return
        app.scope.launch(Dispatchers.Main) {
            flush()
            studio.camera = CameraTarget.Project(s.project.id)
        }
    }

    /** Fa [block], che scrive un progetto; se non riesce, per esempio a disco pieno, dice perché e dà null. */
    internal suspend fun <T> writing(block: () -> T): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: IOException) {
        AppLog.error("CasadocStudio", LogEvent.FILE_IO, e)
        model.say(FileJobs.explain(e))
        null
    }

    /** Crea un progetto con i [files] e lo apre. */
    fun create(name: String, files: List<File>, length: (File) -> Long) {
        app.scope.launch(Dispatchers.Main) {
            val p = writing { studio.projects.create(name, files.mapNotNull { MontageWork.clipOf(it, length) }) } ?: return@launch
            studio.open = p.id
        }
    }

    /** Il montaggio per cui è aperto «Salva come…»; [folder] è la cartella del documento. */
    class SavingAs(val project: VideoProject, val document: Boolean, val folder: String?, val sources: Sources, val ready: SaveEstimate)

    var savingAs by mutableStateOf<SavingAs?>(null)

    // dopo tutto quello che legge: può essere chiamato subito, da un altro thread
    private val holding = app.made.hold {
        session?.work?.files.orEmpty() + savingAs?.project?.files.orEmpty() + copied?.files.orEmpty()
    }

    /** La schermata non c'è più: finito l'ultimo salvataggio, a dire che cosa serve ci sono i progetti. */
    internal fun release() {
        app.scope.launch(Dispatchers.Main) {
            flush()
            holding.close()
        }
    }

    /** Apre «Salva come…» sul progetto o sul documento [id], con l'ultima scelta fatta. */
    fun saveAs(id: String) {
        app.scope.launch(Dispatchers.Main) {
            flush()
            val asked = withContext(Dispatchers.IO) {
                val p = studio.projects.load(id)?.takeIf { it.clips.isNotEmpty() } ?: return@withContext null
                if (p.media.any { !it.isFile }) return@withContext UiText(R.string.studio_missing_export)
                val sources = Sources(app)
                val document = studio.projects.isDocument(id)
                SavingAs(p, document, if (document) app.library.folderOf(id) else null, sources, SaveEstimate.of(app, p, abilities.possible(lastChoice, p, p.heard(sources::audio), document), sources))
            }
            if (asked is SavingAs) savingAs = asked else model.say(asked as? UiText ?: UiText(R.string.common_damaged_or_unreadable))
        }
    }

    private var lastChoice: SaveChoice
        get() = SaveChoice(SaveFormat.entries.firstOrNull { it.name == prefs.getString(SAVED_AS, null) } ?: SaveFormat.MP4, prefs.getBoolean(LIGHT, false), prefs.getBoolean(COMPACT, false))
        set(value) = prefs.edit().putString(SAVED_AS, value.format.name).putBoolean(LIGHT, value.light).putBoolean(COMPACT, value.compact).apply()

    /** Fa [choice] di [project] come le altre operazioni sui file: va avanti anche uscendo dall'app, e si annulla. */
    fun save(project: VideoProject, choice: SaveChoice) {
        lastChoice = choice
        val format = choice.format
        if (format == SaveFormat.CASADOC) return saveAsDocument(project)
        if (app.files.state.value != null) return model.say(UiText(R.string.files_busy))
        app.files.start(UiText(if (format.group == SaveGroup.VIDEO) R.string.studio_exporting else R.string.saveas_saving), secret = studio.projects.isDocument(project.id)) { progress ->
            val made = app.made.using {
                if (format.group == SaveGroup.PROJECT) SaveEstimate.writeProject(app, project, format, progress)
                else MontageExport(app, Sources(app), project, choice.light, format = format, codec = abilities.codec(choice)).run(progress)
            }
            val folder = made.parentFile?.let { "${it.parentFile?.name}/${it.name}" }.orEmpty()
            Notice(UiText(if (format.played) R.string.cam_exported_to else R.string.saveas_saved, folder), made, videoExport = format.played)
        }
        model.say(UiText(if (format.group == SaveGroup.VIDEO) R.string.studio_export_started else R.string.saveas_started))
    }

    /** Un progetto nuovo col video [file], aperto nell'editor; il nome è quello del file. */
    fun openFile(file: File) {
        app.scope.launch(Dispatchers.Main) {
            val clip = withContext(Dispatchers.IO) { MontageWork.clipOf(file) { Sources(app).length(it) } }
            if (clip == null) return@launch model.say(UiText(R.string.studio_cannot_use, file.name))
            val p = writing { studio.projects.create(file.nameWithoutExtension, listOf(clip)) } ?: return@launch
            studio.open = p.id
        }
    }

    companion object {
        private const val OPEN = "open"
        private const val DRAGGED = "dragged"
        private const val POSITION = "position"
        private const val RETOUCHED = "retouched"
        private const val SAVED_AS = "saved_as"
        private const val LIGHT = "light"
        private const val COMPACT = "compact"
    }
}
