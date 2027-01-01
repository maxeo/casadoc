package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.createVideo
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.FramePlace
import net.maxeo.casadoc.studio.FrameShot
import net.maxeo.casadoc.studio.FreezeShot
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.SaveEstimate
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.abilities
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Freeze
import net.maxeo.casadoc.video.History
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PhotoEdits
import net.maxeo.casadoc.video.SaveChoice
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SaveGroup
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.video.heard
import java.io.File
import java.io.IOException

/** Il progetto aperto nell'editor: i passi fatti, dove si è, che cosa è scelto. Si salva da solo a ogni modifica. */
class EditorSession(
    private val owner: VideoEditor, start: VideoProject, position: Long,
    /** È un Video CasaDoc: le modifiche si salvano nel documento. */
    val document: Boolean,
) {
    var history by mutableStateOf(History(start))
        private set
    val project get() = history.now

    /** Tutti i file che servono ancora, coi passi da annullare e da ripetere. */
    internal val files get() = history.run { past + now + future + listOfNotNull(before) }.flatMapTo(HashSet()) { it.files }

    /** Dove si è nel montaggio. */
    var position by mutableLongStateOf(position.coerceIn(0, start.length))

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

    internal var names by mutableStateOf(emptyMap<File, String>())

    /** Il nome da mostrare di [file]. */
    fun nameOf(file: File) = names[file] ?: file.name

    /** Salvato su disco l'ultimo passo. */
    var saved by mutableStateOf(true)
        private set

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

    /** Un passo nuovo; con [instead] prende il posto di quello che ha aggiunto quell'audio, se è l'ultimo. */
    fun step(changed: VideoProject?, instead: String? = null) {
        val next = Tracks.compact(changed ?: return)
        if (next == project) return
        history = history.replace(instead, next)
        position = position.coerceIn(0, next.length)
        if (selected >= next.clips.size) selected = -1
        if (next.overlays.none { it.id == selectedOver }) selectedOver = null
        if (next.sounds.none { it.id == selectedSound }) selectedSound = null
        save()
    }

    /** Un cambiamento continuo (un dito che trascina): si vede subito, e diventa un passo solo con [settle]. */
    private var before: VideoProject? = null

    /** Il progetto com'era all'inizio del trascinamento: ogni movimento parte da qui, così tornando indietro col dito non si perde niente. */
    val base get() = before ?: project

    fun live(next: VideoProject) {
        if (before == null) before = project
        history = history.replace(next)
    }

    fun settle() {
        val b = before ?: return
        before = null
        val now = Tracks.compact(project)
        history = history.replace(b).add(now)
        position = position.coerceIn(0, now.length)
        save()
    }

    fun undo() {
        settle()
        history = history.undo()
        clear()
        position = position.coerceIn(0, project.length)
        save()
    }

    fun redo() {
        settle()
        history = history.redo()
        clear()
        position = position.coerceIn(0, project.length)
        save()
    }

    fun clear() {
        selected = -1
        selectedOver = null
        selectedSound = null
        markStart = null
        markEnd = null
    }

    private fun save() {
        saved = false
        owner.save(this, project)
    }

    /** I file nuovi adesso stanno nel documento: i passi fatti li usano da lì, anche se gli originali poi spariscono. */
    internal fun moved(files: Map<File, File>) {
        fun inside(p: VideoProject) = if (p.files.none { it in files }) p else p.withFiles { files[it] ?: it }
        if (files.isEmpty()) return
        history = history.map(::inside)
        before = before?.let(::inside)
    }

    internal fun savedNow(p: VideoProject) {
        if (p.id == project.id && p.copy(changed = 0) == project.copy(changed = 0)) saved = true
    }

    companion object {
        const val WHOLE = 14f
        const val NORMAL = 34f
        const val CLOSE = 80f
    }
}

/** L'editor video: quale progetto è aperto e come si ritrova dopo che Android ha chiuso l'app. */
class VideoEditor(private val model: AppViewModel) {
    private val app = model.app
    private val studio get() = model.studio
    private val prefs = app.getSharedPreferences("video-editor", 0)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private var saving: Job? = null

    var session by mutableStateOf<EditorSession?>(null)
        private set

    /** Il pezzo copiato: resta anche cambiando progetto. */
    var clipboard by mutableStateOf<List<Clip>?>(null)

    /** O quello di un'altra traccia video. */
    var overClipboard by mutableStateOf<Overlay?>(null)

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
        if (studio.open == null && studio.camera == null) studio.open = id
    }

    /** Legge il progetto che [VideoStudio.open] dice, se non è già quello aperto. */
    suspend fun follow(id: String?) {
        if (id == null) {
            session = null
            prefs.edit().remove(OPEN).apply()
            return
        }
        if (session?.project?.id == id) return
        opening = true
        try {
            val (p, document, names) = withContext(Dispatchers.IO) { Triple(studio.projects.load(id), studio.projects.isDocument(id), studio.projects.names(id)) }
            if (p == null) {
                studio.open = null
                prefs.edit().remove(OPEN).apply()
                return
            }
            val at = if (prefs.getString(OPEN, null) == id) prefs.getLong(POSITION, 0) else 0
            prefs.edit().putString(OPEN, id).apply()
            session = EditorSession(this, p, at, document).also {
                it.names = names
                selectRecorded(it)
            }
            // una foto finita e mai arrivata qui, perché l'app si era chiusa prima
            model.photoEditor.arrive(id)
        } finally {
            opening = false
        }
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

    internal fun save(session: EditorSession, project: VideoProject) {
        val previous = saving
        saving = app.scope.launch(writer) {
            previous?.join()
            val saved = runCatching { studio.projects.save(project) }
            val names = if (session.document) studio.projects.names(project.id) else emptyMap()
            withContext(Dispatchers.Main) {
                saved.onSuccess {
                    session.names = names
                    session.moved(studio.projects.moved(project.id))
                    studio.voices.entered(studio.projects.moved(project.id).keys)
                    val inside = studio.projects.moved(project.id).keys
                    if (inside.isNotEmpty()) app.scope.launch(Dispatchers.IO) { app.made.entered(inside) }
                    session.savedNow(it)
                    if (session.saved) model.photoEditor.landed(project.id)
                }.onFailure { model.say((it as? ShownProblem)?.text ?: UiText(R.string.studio_not_saved)) }
            }
        }
    }

    /** Aspetta che l'ultimo passo sia su disco. */
    suspend fun flush() {
        session?.settle()
        saving?.join()
    }

    fun close(): Job {
        session?.let { remember(it.position) }
        return app.scope.launch(Dispatchers.Main) {
            flush()
            val id = session?.takeIf { it.document }?.project?.id
            if (id != null) {
                withContext(Dispatchers.IO) { runCatching { studio.projects.finish(id) } }
                // il pezzo copiato userebbe le riprese dentro il documento, che può sparire o essere protetto
                if (clipboard.orEmpty().any { c -> c.files.any { app.library.ownerOf(it) == id } }) clipboard = null
                if (overClipboard?.let { app.library.ownerOf(it.file) } == id) overClipboard = null
                app.changed()
            }
            closed()
            withContext(Dispatchers.IO) { app.made.tidy() }
        }
    }

    // la schermata se ne va con [VideoStudio.open], e non farebbe in tempo a dimenticare la sessione: riaprendo si rilegge dal disco
    private fun closed() {
        studio.open = null
        session = null
        prefs.edit().remove(OPEN).apply()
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

    /** Il fotogramma sotto l'indicatore diventa una foto lì (vedi [Freeze]): un passo solo da annullare. */
    fun freeze(s: EditorSession, sources: Sources) {
        model.task {
            val p = s.project
            val at = s.position
            var shown: Long? = null
            var otherShown: Long? = null
            val made = withContext(Dispatchers.IO) {
                // la durata del secondo file serve solo a una ripresa a due camere
                val second = p.clips.getOrNull(Edits.clipAt(p, at))?.takeIf { !it.still }?.second
                val length = second?.let { sources.length(it.file) } ?: 0
                val point = Freeze.point(p, at, length) ?: return@withContext null to length
                val picture = try {
                    FreezeShot.take(app, sources, app.made, point.file, point.time) { FrameShot.retouched(it, PatchEdits.find(p, point.id)!!, sources.frameAt(point.file, point.time)) }
                } catch (e: IOException) {
                    // il ritocco non si legge: senza, il fermo sarebbe un altro
                    AppLog.error("CasadocStudio", LogEvent.FILE_IO, e)
                    null
                }
                val other = point.other?.let { FreezeShot.take(app, sources, app.made, second!!.file, it) }
                if (picture == null || point.other != null && other == null) {
                    app.made.unused(listOfNotNull(picture, other))
                    return@withContext null to length
                }
                // quando comincia ognuno dei due fotogrammi: è quello che vede chi copre
                shown = sources.frameAt(point.file, point.time)
                otherShown = point.other?.let { sources.frameAt(second!!.file, it) }
                (picture to other) to length
            }
            val (pictures, length) = made
            if (pictures == null) return@task model.say(UiText(R.string.video_freeze_failed))
            val (picture, other) = pictures
            // intanto si è cambiato qualcosa: il fermo finirebbe nel posto sbagliato
            val next = if (session === s && s.project == p) Freeze.insert(p, at, picture, other, length, VideoProjects::newId, shown, otherShown) else null
            if (next == null) {
                withContext(Dispatchers.IO) { app.made.unused(listOfNotNull(picture, other)) }
                return@task
            }
            val before = p.clips.mapTo(HashSet()) { it.id }
            val index = next.clips.indexOfFirst { it.still && it.id !in before }
            s.clear()
            s.step(next)
            s.position = s.project.starts[index]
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
    fun record() {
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
            val p = writing { studio.projects.create(name, files.mapNotNull { clipOf(it, length) }) } ?: return@launch
            studio.open = p.id
        }
    }

    /** Il montaggio per cui è aperto «Salva come…»; [folder] è la cartella del documento. */
    class SavingAs(val project: VideoProject, val document: Boolean, val folder: String?, val sources: Sources, val ready: SaveEstimate)

    var savingAs by mutableStateOf<SavingAs?>(null)

    // dopo tutto quello che legge: può essere chiamato subito, da un altro thread
    private val holding = app.made.hold {
        session?.files.orEmpty() + savingAs?.project?.files.orEmpty() + clipboard.orEmpty().flatMap { it.files } + overClipboard?.files.orEmpty()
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
            val clip = withContext(Dispatchers.IO) { clipOf(file) { Sources(app).length(it) } }
            if (clip == null) return@launch model.say(UiText(R.string.studio_cannot_use, file.name))
            val p = writing { studio.projects.create(file.nameWithoutExtension, listOf(clip)) } ?: return@launch
            studio.open = p.id
        }
    }

    companion object {
        private const val OPEN = "open"
        private const val POSITION = "position"
        private const val RETOUCHED = "retouched"
        private const val SAVED_AS = "saved_as"
        private const val LIGHT = "light"
        private const val COMPACT = "compact"

        /** Un pezzo con tutto [file]: una foto resta ferma 3 secondi. Null se il video non dice quanto dura. */
        fun clipOf(file: File, length: (File) -> Long): Clip? {
            if (Sources.isPhoto(file)) return Clip(VideoProjects.newId(), file, 0, Edits.PHOTO, still = true)
            val l = length(file)
            return if (l <= 0) null else Clip(VideoProjects.newId(), file, 0, l)
        }
    }
}
