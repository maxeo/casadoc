package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.soundedit.SoundCommands
import net.maxeo.casadoc.soundedit.SoundDraft
import net.maxeo.casadoc.soundedit.SoundHost
import net.maxeo.casadoc.soundedit.SoundOrder
import net.maxeo.casadoc.soundedit.SoundWatcher
import net.maxeo.casadoc.soundedit.SoundWork
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.AppOutside
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.soundedit.SoundTake
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.webedit.Holder
import net.maxeo.casadoc.webedit.key
import net.maxeo.casadoc.webedit.keys
import java.io.File

/** L'audio aperto sul telefono: quello che si vede di [work], che è la sessione vera, e quello che riguarda solo lo schermo. */
class SoundSession(private val owner: SoundEditor, val work: SoundWork) : SoundWatcher {
    var history by mutableStateOf(work.history)
        private set
    val project get() = history.now
    var copied by mutableStateOf(work.copied)
        private set
    var reading by mutableStateOf(work.reading)
        private set

    private var cursor by mutableLongStateOf(0)

    /** Dove si è; l'audio intanto può essersi accorciato. */
    var position
        get() = cursor.coerceIn(0, project.length)
        set(v) { cursor = v.coerceIn(0, project.length) }

    /** Quanto è largo un secondo nella striscia, in dp; 0: ancora da decidere. */
    var zoom by mutableFloatStateOf(0f)

    /** Il pezzo scelto. */
    var selected by mutableStateOf<String?>(null)

    /** Dove comincia il tratto che si sta segnando, e dove finisce se si è detto. */
    var markStart by mutableStateOf<Long?>(null)
    var markEnd by mutableStateOf<Long?>(null)
    val span get() = markStart?.let { a -> markEnd?.let { b -> minOf(a, b)..maxOf(a, b) } }

    init {
        work.watch(this)
    }

    override fun changed() {
        history = work.history
        copied = work.copied
        reading = work.reading
        if (project.find(selected.orEmpty()) == null) selected = null
    }

    fun clear() {
        selected = null
        markStart = null
        markEnd = null
    }

    /** Fa [order]; se non si può lo dice, e dà falso. */
    fun run(order: SoundOrder, live: Boolean = false): Boolean = try {
        work.run(order, live)
        true
    } catch (e: FileProblem) {
        work.cancel()
        owner.say(e.text)
        false
    }

    fun undo() {
        clear()
        work.undo()
    }

    fun redo() {
        clear()
        work.redo()
    }
}

/** L'editor audio: che cosa è aperto, come si riprende, e come se ne salva un file nuovo. */
class SoundEditor(private val model: AppViewModel) : SoundHost, Holder {
    private val app = model.app
    private val desk = app.soundDesk
    private var opening: Job? = null
    private var coming = emptySet<String>()

    var session by mutableStateOf<SoundSession?>(null)
        private set
    var saving by mutableStateOf(false)
        private set

    /** Si vede l'elenco dei lavori a metà. */
    var listOpen by mutableStateOf(false)

    /** Quello che si sta registrando dal microfono. */
    var take by mutableStateOf<SoundTake?>(null)
        private set

    /** Gli altri audio scelti insieme a quello che si apre: gli vanno dietro. */
    private var others = emptyList<String>()

    /** Dello stesso audio c'è una bozza: riprenderla, o ricominciare. */
    class Unfinished(internal val id: String, internal val file: File, internal val title: String, internal val origin: PhotoPlace)

    var unfinished by mutableStateOf<Unfinished?>(null)
        private set

    // ---------------------------------------------------------------- aprire

    fun open(target: RetouchTarget, more: List<File> = emptyList()) {
        if (session != null || opening?.isActive == true) return
        others = more.map { it.path }
        val own = app.library.idOf(target.file)
        val origin = if (target.document != null) PhotoPlace(null, document = target.document.id, item = target.item.id) else if (own != null) PhotoPlace(null, item = own) else PhotoPlace(target.file.path, target.volume.path)
        hush()
        model.fromBrowser(origin.key()) { work ->
            if (work is SoundWork) return@fromBrowser adopt(work)
            coming = setOfNotNull(origin.key())
            opening = model.task {
                desk.flush()
                val left = withContext(Dispatchers.IO) { desk.unfinished() }.entries.filter { it.key.origin.key() == origin.key() }.maxByOrNull { it.value }?.key
                val asked = left?.let { Unfinished(it.id, target.file, target.item.title, origin) }
                if (asked == null || model.elsewhere("draft:${asked.id}") != null) start(target.file, target.item.title, origin) else unfinished = asked
            }
        }
    }

    /** Un lavoro nuovo coi [files] scelti, uno dietro l'altro. */
    fun create(files: List<File>) {
        val first = files.firstOrNull() ?: return
        open(RetouchTarget(first, model.itemOf(first), null, AppOutside(app).volumeOf(first)), files.drop(1))
    }

    /** Riprende [d], scelto dall'elenco. */
    fun resume(d: SoundDraft) {
        if (session != null || opening?.isActive == true) return
        others = emptyList()
        hush()
        model.fromBrowser("draft:${d.id}", d.origin.key()) { work -> if (work is SoundWork) adopt(work) else resume(d.id, d.origin) }
    }

    // non si sentono insieme l'audio di prima e quello che si modifica
    private fun hush() {
        model.sound.fileAudio.pause()
        model.sound.player.pause()
    }

    private suspend fun start(file: File, title: String, origin: PhotoPlace) = show(model.waiting(UiText(R.string.retouch_opening)) { desk.fresh(file, title, origin) }(this))

    private fun show(work: SoundWork) {
        val s = SoundSession(this, work)
        session = s
        desk.measure(work)
        if (others.isNotEmpty()) s.run(SoundCommands.add(SoundCommands.FILES of others))
        others = emptyList()
    }

    fun resume() {
        val u = unfinished ?: return
        unfinished = null
        resume(u.id, u.origin)
    }

    private fun resume(id: String, origin: PhotoPlace) {
        coming = setOfNotNull("draft:$id", origin.key())
        opening = model.task {
            desk.flush()
            val work = model.waiting(UiText(R.string.retouch_opening)) { desk.resume(id) }(this)
            if (!withContext(Dispatchers.IO) { model.shows(work.files + work.file) }) return@task model.say(UiText(R.string.screen_locked))
            show(work)
        }
    }

    fun restart() {
        val u = unfinished ?: return
        unfinished = null
        if (model.elsewhere("draft:${u.id}") == null) desk.delete(u.id)
        coming = setOfNotNull(u.origin.key())
        opening = model.task { start(u.file, u.title, u.origin) }
    }

    fun later() {
        unfinished = null
    }

    // ---------------------------------------------------------------- registrare

    /** Registra dal microfono del telefono, col permesso già dato e col telefono in mano: quello che si dice va dov'è l'indicatore, o se non c'è niente di aperto comincia un lavoro nuovo. */
    fun record(reserved: Reserved) {
        if (take != null || saving) return
        hush()
        val s = session
        take = SoundTake(reserved, app, model::say) { made ->
            take = null
            // se intanto si è andati altrove la registrazione resta fra quelle del telefono
            if (made == null || session !== s || s == null && !listOpen) return@SoundTake
            if (s != null) { if (s.run(SoundCommands.add(SoundCommands.FILES of listOf(made.path), SoundCommands.PLACE of s.position))) s.clear() }
            else if (made.startsWith(app.filesDir)) model.say(UiText(R.string.files_failed_io)) else create(listOf(made))
        }
    }

    // ---------------------------------------------------------------- fra un posto e un altro

    override val browser: String? get() = model.viewer?.name
    override fun holds(keys: Set<String>) = session?.work?.keys()?.any { it in keys } ?: (opening?.isActive == true && coming.any { it in keys })
    override val using get() = session?.work?.run { files + file }.orEmpty()

    override suspend fun asked(by: String): Boolean = session?.let { model.hands(by, it.work.title) } == true

    override suspend fun release(to: String?): Any? {
        val s = session?.takeIf { !saving } ?: return null
        s.work.settle()
        session = null
        s.work.unwatch(s)
        // il telefono se lo prende senza chiedere: a chi guardava lo si dice
        if (to == null) model.say(UiText(R.string.edit_now_phone))
        desk.flush()
        return s.work
    }

    /** Chi guardava da un browser se n'è andato: la bozza resta, anche col gesto lasciato a metà. */
    internal fun away() {
        session?.work?.settle()
        close()
    }

    private fun adopt(work: SoundWork) {
        if (session != null) {
            app.scope.launch(Dispatchers.Main) { desk.leave(work, keep = true) }
            return
        }
        work.host = this
        show(work)
    }

    /** Le voci di Documenti che si stanno tagliando, o rimaste a metà, e quelle che ci si sono messe accanto. */
    fun unfinishedIn(): Set<String> = desk.drafts.documents() + (desk.drafts.all().keys.flatMap { it.project.files } + session?.work?.files.orEmpty()).mapNotNull(app.library::ownerOf)

    /** L'audio aperto sta in Documenti: in quale voce. */
    val document get() = session?.work?.origin?.let { it.document ?: it.item }

    // ---------------------------------------------------------------- la sessione

    override val media get() = desk
    override fun keep(w: SoundWork) = desk.keep(w)
    override fun say(text: UiText) = model.say(text)
    override fun task(block: suspend () -> Unit) = model.task(block = block)
    override fun file(name: String) = File(name)
    override fun measure(w: SoundWork) = desk.measure(w)

    /** Esce; se c'era qualcosa da riprendere resta la bozza, e lo dice. */
    fun close() {
        take?.stop()
        val s = session?.takeIf { !saving } ?: return
        session = null
        s.work.unwatch(s)
        if (s.work.changed) model.say(UiText(R.string.sound_draft_kept))
        app.scope.launch(Dispatchers.Main) { desk.leave(s.work, keep = true) }
    }

    // ---------------------------------------------------------------- salvare

    /** Scrive un file nuovo accanto all'originale; [name] null: quello che gli si dà di solito. */
    fun save(format: SaveFormat, name: String?) {
        val s = session ?: return
        if (saving) return
        s.work.settle()
        val project = s.project
        // se c'è già un lavoro in corso lo dice lui, e qui non si aspetta niente
        if (!model.jobs.busy) saving = true
        model.jobs.start(UiText(R.string.saveas_saving)) { progress ->
            try {
                val place = desk.save(s.work, project, format, name?.let(Library::cleanTitle), progress)
                app.scope.launch(Dispatchers.Main) {
                    s.work.savedNow(project)
                    if (place.path != null) model.editing.changed(File(place.path)) else app.changed()
                }
                Notice(UiText(R.string.library_copy_saved_original_kept), desk.fileOf(place).takeIf { place.document == null })
            } finally {
                app.scope.launch(Dispatchers.Main) { saving = false }
            }
        }
    }
}
