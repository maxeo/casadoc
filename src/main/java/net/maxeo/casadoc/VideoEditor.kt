package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.History
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import java.io.File

/** Il progetto aperto nell'editor: i passi fatti, dove si è, che cosa è scelto. Si salva da solo a ogni modifica. */
class EditorSession(private val owner: VideoEditor, start: VideoProject, position: Long) {
    var history by mutableStateOf(History(start))
        private set
    val project get() = history.now

    /** Dove si è nel montaggio. */
    var position by mutableLongStateOf(position.coerceIn(0, start.length))

    /** Il pezzo scelto toccandolo; -1 nessuno. */
    var selected by mutableStateOf(-1)

    /** L'inizio del tratto e, quando c'è, la fine. */
    var markStart by mutableStateOf<Long?>(null)
    var markEnd by mutableStateOf<Long?>(null)

    /** Pixel per secondo della striscia, in dp. */
    var zoom by mutableStateOf(NORMAL)
    var snap by mutableStateOf(true)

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

    fun step(next: VideoProject?) {
        if (next == null || next == project) return
        history = history.add(next)
        position = position.coerceIn(0, next.length)
        if (selected >= next.clips.size) selected = -1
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
        val now = project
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
        markStart = null
        markEnd = null
    }

    private fun save() {
        saved = false
        owner.save(this, project)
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

    /** L'elenco dei progetti è aperto. */
    var listOpen by mutableStateOf(false)

    /** Si sta aprendo un progetto. */
    var opening by mutableStateOf(false)
        private set

    /** Dopo una chiusura di Android: si riapre lo stesso progetto nello stesso punto. */
    fun restore() {
        val id = prefs.getString(OPEN, null) ?: return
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
            val p = withContext(Dispatchers.IO) { studio.projects.load(id) }
            if (p == null) {
                studio.open = null
                prefs.edit().remove(OPEN).apply()
                return
            }
            val at = if (prefs.getString(OPEN, null) == id) prefs.getLong(POSITION, 0) else 0
            prefs.edit().putString(OPEN, id).apply()
            session = EditorSession(this, p, at).also(::selectRecorded)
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
            val saved = runCatching { studio.projects.save(project) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (saved != null) session.savedNow(saved) else model.say(UiText(R.string.studio_not_saved))
            }
        }
    }

    /** Aspetta che l'ultimo passo sia su disco. */
    suspend fun flush() {
        session?.settle()
        saving?.join()
    }

    fun close() {
        session?.let { remember(it.position) }
        app.scope.launch(Dispatchers.Main) {
            flush()
            studio.open = null
        }
    }

    /** Apre la fotocamera per aggiungere in fondo; prima salva. */
    fun record() {
        val s = session ?: return
        app.scope.launch(Dispatchers.Main) {
            flush()
            studio.camera = CameraTarget.Project(s.project.id)
        }
    }

    /** Crea un progetto con i [files] e lo apre. */
    fun create(name: String, files: List<File>, length: (File) -> Long) {
        app.scope.launch(Dispatchers.Main) {
            val p = withContext(Dispatchers.IO) {
                val clips = files.mapNotNull { clipOf(it, length) }
                studio.projects.create(name, clips)
            }
            studio.open = p.id
        }
    }

    /** Esporta il progetto aperto come le altre operazioni sui file: va avanti anche uscendo dall'app, e si annulla. */
    fun export(context: android.content.Context, light: Boolean) {
        val project = session?.project ?: return
        if (app.files.state.value != null) return model.say(UiText(R.string.files_busy))
        app.files.start(UiText(R.string.studio_exporting)) { progress ->
            val made = net.maxeo.casadoc.studio.MontageExport(app, net.maxeo.casadoc.studio.Sources(app), project, light).run(progress)
            val folder = made.parentFile?.let { "${it.parentFile?.name}/${it.name}" }.orEmpty()
            net.maxeo.casadoc.ui.Notice(UiText(R.string.cam_exported_to, folder), made, videoExport = true)
        }
        model.say(UiText(R.string.studio_export_started))
    }

    /** Un progetto nuovo col video [file], aperto nell'editor; il nome è quello del file. */
    fun openFile(file: File) {
        app.scope.launch(Dispatchers.Main) {
            val clip = withContext(Dispatchers.IO) { clipOf(file) { net.maxeo.casadoc.studio.Sources(app).length(it) } }
            if (clip == null) return@launch model.say(UiText(R.string.studio_cannot_use, file.name))
            val p = withContext(Dispatchers.IO) { studio.projects.create(file.nameWithoutExtension, listOf(clip)) }
            studio.open = p.id
        }
    }

    companion object {
        private const val OPEN = "open"
        private const val POSITION = "position"

        /** Un pezzo con tutto [file]: una foto resta ferma 3 secondi. Null se il video non dice quanto dura. */
        fun clipOf(file: File, length: (File) -> Long): Clip? {
            if (net.maxeo.casadoc.studio.Sources.isPhoto(file)) return Clip(VideoProjects.newId(), file, 0, Edits.PHOTO, still = true)
            val l = length(file)
            return if (l <= 0) null else Clip(VideoProjects.newId(), file, 0, l)
        }
    }
}
