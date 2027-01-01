package net.maxeo.casadoc

import net.maxeo.casadoc.ui.files.WindowJobs
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.archive.RoomyOutput
import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.backup.Backups
import net.maxeo.casadoc.books.BookSession
import net.maxeo.casadoc.convert.ConvertRun
import net.maxeo.casadoc.convert.Converted
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.edit.SharedNote
import net.maxeo.casadoc.files.OpenedFile
import net.maxeo.casadoc.lock.WindowLock
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.ui.copyText
import net.maxeo.casadoc.ui.files.AppOutside
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.delivery
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.CasadocCancelled
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.DialogueVersion
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.CopyName
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.ImportResult
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.library.PendingImport
import net.maxeo.casadoc.library.Search
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.pdf.Content
import net.maxeo.casadoc.pdf.PdfEditing
import net.maxeo.casadoc.pdf.PdfForm
import net.maxeo.casadoc.pdf.tools.PdfTools
import net.maxeo.casadoc.ui.CopiedSignature
import net.maxeo.casadoc.ui.guides.GuidesState
import net.maxeo.casadoc.ui.PdfEdit
import net.maxeo.casadoc.ui.PdfFill
import net.maxeo.casadoc.photoedit.PhotoWork
import net.maxeo.casadoc.samplefiles.SampleFiles
import net.maxeo.casadoc.soundedit.SoundWork
import net.maxeo.casadoc.studio.MontageWork
import net.maxeo.casadoc.ui.intro.IntroMode
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.web.Visible
import net.maxeo.casadoc.web.namedBackup
import net.maxeo.casadoc.widget.WidgetRequests
import net.maxeo.casadoc.webedit.BrowserEditing
import net.maxeo.casadoc.webedit.Editors
import net.maxeo.casadoc.webedit.Holder
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Un'attesa mostrata a chi usa l'app; [fraction] null se non si sa a che punto è. */
data class Work(val label: UiText, val fraction: Float?, val cancellable: Boolean)

/**
 * Un file aperto da solo: tirato fuori da un archivio o da un'email (sta nella cache finché non lo si aggiunge al documento),
 * o del telefono, dov'è; [siblings] sono allora le foto e i video fra cui sfogliare, o gli audio da sentire di fila.
 */
class InnerFile(
    val option: ShareOption, val item: ManifestItem, val kind: FileKind, val siblings: List<File> = emptyList(),
    /** Come modificarlo nell'app da cui viene, se lei lo permette. */
    val shared: EditTarget? = null,
) {
    val file: File get() = option.source!!

    /** La parola che lo ha fatto trovare cercando dentro i file: il visore la cerca subito. */
    var search: String? = null

    /** Arrivato da un'altra app e da allora solo guardato: chiudendolo si torna a quella. */
    var fromOutside = false
}

/** Un file che non si è potuto aprire, e perché. */
data class Refusal(val name: String, val reason: UiText)

class AppViewModel @JvmOverloads constructor(application: Application, private val saved: SavedStateHandle, /** Chi guarda da un browser la finestra di questo modello. */ val viewer: Viewer? = null) : AndroidViewModel(application) {
    val app = application as CasadocApp
    private val library = app.library

    val lock = WindowLock(app.lock, viewer)
    internal val drafts = WindowDrafts(app, viewer)
    val sound = viewer?.sound ?: app.sound
    val jobs = WindowJobs(app.files, viewer, viewModelScope)

    // tutti, anche quelli bloccati, e quali lo sono: chi mostra qualcosa passa da [documents] e [folders]
    private var all by mutableStateOf<List<DocumentSummary>?>(null)
    private var covered by mutableStateOf(emptySet<String>())
    // le cartelle bloccate per cui [covered] è stato calcolato: finché non è rifatto dopo un cambio, è chiuso tutto
    private var coveredBy by mutableStateOf<Set<String>?>(null)
    private var tree by mutableStateOf(FolderTree())

    /** null finché non si è letta la prima volta; col blocco chiuso, senza quelli protetti. */
    val documents: List<DocumentSummary>? by derivedStateOf {
        if (!lock.engaged) all else all?.filter { lock.scope == LockScope.FOLDERS && coveredBy == lock.folders && it.id !in covered }
    }

    /** Quanti sono, anche quelli protetti. */
    val documentCount get() = all?.size ?: 0
    /** Si vede la pagina delle impostazioni. */
    var settingsOpen by mutableStateOf(false)
    /** Si vede «Dal computer». */
    var webOpen by mutableStateOf(false)

    /** La presentazione, se si vede. Android chiude spesso l'app mentre si danno i permessi: al ritorno dev'essere ancora lì. */
    var intro by mutableStateOf(saved.get<String>(INTRO)?.let(IntroMode::valueOf))
        private set

    fun showIntro(mode: IntroMode) {
        intro = mode
        saved[INTRO] = mode.name
    }

    fun closeIntro() {
        intro = null
        saved[INTRO] = null
    }

    fun finishIntro() {
        app.settings.introSeen()
        closeIntro()
    }

    /** L'app è stata aperta senza un file: se la presentazione è ancora da vedere, e non si stava facendo altro, tocca a lei. */
    fun offerIntro() {
        // il documento lasciato aperto si sta ancora ritrovando: [session] arriva fra un momento
        if (saved.get<String>(OPEN) != null || saved.get<String>(OPEN_FILE) != null) return
        if (app.settings.introPending && intro == null && !settingsOpen && session == null && inner.isEmpty() && editing.session == null && office.session == null && photoPdf.name == null && templates.place == null && converting.files == null) showIntro(IntroMode.FIRST)
    }

    /** Le cartelle; di una bloccata si vede che c'è, non che cosa contiene. */
    val folders: FolderTree by derivedStateOf {
        if (!lock.engaged) tree else if (lock.scope != LockScope.FOLDERS) FolderTree() else FolderTree(tree.all.filter { f -> tree.way(f.parent).none { it.id in lock.folders } })
    }

    /** La cartella [id] adesso non si può aprire. */
    fun closed(id: String?) = lock.engaged && (lock.scope != LockScope.FOLDERS || tree.way(id).any { it.id in lock.folders })

    /** Nella cartella [id], o sotto, c'è qualcosa che adesso è chiuso: quello che la tocca intera (comprimere, spostare, eliminare) aspetta lo sblocco. */
    fun holdsClosed(id: String) = closed(id) || lock.engaged && tree.under(id).any { it.id in lock.folders }

    /** Le voci di Documenti sullo schermo, in qualunque modo ci siano arrivate. */
    fun shown(): List<String> = listOfNotNull(session?.id, when (val t = editing.session?.target ?: office.session?.target) {
        is EditTarget.Attachment -> t.document
        is EditTarget.LibraryFile -> t.id
        else -> null
    }, if (photoPdf.name == null) null else when (val g = photoPdf.goal) {
        is PagesGoal.New -> null
        is PagesGoal.Attach -> g.document
        is PagesGoal.Append -> g.document ?: library.idOf(File(g.item))
    }) + inner.flatMap { x -> (listOf(x.file) + x.siblings).mapNotNull(library::idOf) } + converting.files.orEmpty().mapNotNull(library::idOf) +
        (pdfTools.merge?.pieces.orEmpty().map { it.file } + listOfNotNull(pdfTools.use?.file)).mapNotNull(library::idOf) +
        // il libro aperto nel lettore, se sta in Documenti
        listOfNotNull(sound.books.session?.path?.let { library.idOf(File(it)) }, videoEditor.session?.takeIf { it.document }?.project?.id, photoEditor.session?.info?.origin?.let { it.document ?: it.item }, soundEditor.document) +
        collage.session?.photos.orEmpty().mapNotNull { library.idOf(it.file) } + ready.session?.files.orEmpty().mapNotNull(library::idOf)

    /** Quello che si sta modificando da un altro posto ([browser] null è il telefono), e come continuarlo qui. Col [job] il comando è stato chiesto, e si aspetta la risposta. */
    class Taking(val browser: String?, val go: () -> Unit) {
        var job by mutableStateOf<Job?>(null)
    }

    var taking by mutableStateOf<Taking?>(null)

    /** Chi sta modificando una di [keys] da un altro posto. */
    internal fun elsewhere(vararg keys: String): Holder? = if (viewer == null) app.editors.browser(*keys) else app.editors.holder(keys.toSet()) { it !== photoEditor && it !== videoEditor && it !== soundEditor }

    /**
     * Se una di [keys] è aperta altrove prima si chiede se continuare qui; [open] riceve la sessione che passa di mano, o null se non c'è. Il telefono se la prende;
     * chi lo guarda da lontano la chiede a chi ce l'ha, come i browser.
     */
    internal fun fromBrowser(vararg keys: String?, open: (Any?) -> Unit) {
        val all = keys.filterNotNull().toTypedArray()
        val h = elsewhere(*all) ?: return open(null)
        if (viewer != null) return claim(h, all.toSet(), viewer, open)
        taking = Taking(h.browser) {
            taking = null
            task {
                // intanto il browser può averlo chiuso
                val now = elsewhere(*all) ?: return@task open(null)
                open(app.editors.handed(now, all.toSet(), null) ?: return@task say(UiText(R.string.edit_busy)))
            }
        }
    }

    /** Da questa finestra [files] si possono vedere: il telefono può averne messi di una cartella chiusa a chi guarda da lontano. Bloccante. */
    internal fun shows(files: Collection<File>) = viewer == null || !lock.on || files.none(app.lock::isLocked)

    private fun claim(h: Holder, keys: Set<String>, viewer: Viewer, open: (Any?) -> Unit) {
        lateinit var t: Taking
        t = Taking(h.browser) {
            if (t.job == null) t.job = task {
                try {
                    // prima di disturbare chi ce l'ha
                    val using = h.using
                    if (!withContext(Dispatchers.IO) { shows(using) }) return@task say(UiText(R.string.screen_locked))
                    when (val c = app.editors.claim(keys, viewer.name)) {
                        Editors.Claim.Free -> open(null)
                        Editors.Claim.Refused -> say(UiText(R.string.webedit_refused))
                        is Editors.Claim.Given -> {
                            // intanto può averci messo altro
                            val seen = app.editors.opening(keys, viewer.name) { withContext(NonCancellable + Dispatchers.IO) { shows(filesOf(c.work)) } }
                            if (!seen) say(UiText(R.string.screen_locked))
                            if (seen && currentCoroutineContext().isActive) {
                                open(c.work)
                                say(UiText(R.string.webedit_yours))
                            } else drop(c.work)
                        }
                    }
                } finally {
                    if (taking === t) taking = null
                }
            }
        }
        taking = t
    }

    private fun filesOf(work: Any): Collection<File> = when (work) {
        is PhotoWork -> app.photoDesk.using(work.info)
        is MontageWork -> work.files
        is SoundWork -> work.files + work.file
        else -> emptyList()
    }

    // arrivato quando qui non lo voleva più nessuno, o non si può vedere: sul disco c'è già
    private fun drop(work: Any) {
        if (work is PhotoWork) app.photoDesk.leave(work, keep = true)
        if (work is MontageWork) work.open = false
        if (work is SoundWork) app.scope.launch(Dispatchers.Main) { app.soundDesk.leave(work, keep = true) }
    }

    /** Si lascia perdere: se il comando era stato chiesto non lo si aspetta più. */
    fun stopTaking() {
        taking?.job?.cancel()
        taking = null
    }

    /** Un browser chiede quello che si sta modificando qui: [answer] dice se passarglielo. */
    class HandAsk(val browser: String, val title: String, val answer: (Boolean) -> Unit)

    var handAsk by mutableStateOf<HandAsk?>(null)

    /** Vero se quello che si sta modificando si può passare a [by]. Se nessuno guarda l'app non c'è a chi chiedere, e passa. */
    internal suspend fun hands(by: String, title: String): Boolean {
        if (!(viewer?.here ?: BrowserEditing.onScreen())) return true
        if (handAsk != null) return false
        val answer = CompletableDeferred<Boolean>()
        val mine = HandAsk(by, title) { answer.complete(it) }
        handAsk = mine
        try {
            return answer.await()
        } finally {
            if (handAsk === mine) handAsk = null
        }
    }

    /** Le voci che non si tolgono da sotto le mani: quelle sullo schermo e il progetto che si sta montando. */
    val inHand: () -> List<String> = { shown() + listOfNotNull(studio.open) + app.browserEditing.documents() }

    /** Sullo schermo c'è altro di Documenti: foto da mettere in una sua cartella, una copia di sicurezza, la domanda su un documento che c'è già. */
    val showsMore get() = conflict != null || backups.open || webOpen || toolViewer?.first == Tool.FILL && closed(null) || photoPdf.name != null && ((photoPdf.goal as? PagesGoal.New)?.place as? NewPlace.Documents)?.let { closed(it.folder) } == true

    /** Lascia quello che è chiuso e torna al resto dell'app; falso se si perderebbe qualcosa di non salvato. */
    val canLeave get() = editing.session == null && office.session == null && pdfEdit == null && pdfFill == null && photoPdf.name == null && conflict == null &&
        // un collage con foto di Documenti non si butta: prima si sblocca
        collage.session?.photos.orEmpty().none { library.idOf(it.file) != null } && ready.session?.files.orEmpty().none { library.idOf(it) != null }

    fun leave() {
        lock.giveUp()
        toolViewer = null
        backups.open = false
        webOpen = false
        vault.leave()
        converting.close()
        pdfTools.close()
        inner.clear()
        if (videoEditor.session?.document == true) videoEditor.close()
        if (photoEditor.session?.info?.origin?.path == null) photoEditor.aside()
        if (soundEditor.document != null) soundEditor.close()
        if (session != null) closeDocument()
    }

    /** La cartella della libreria che si guarda, null in cima. */
    var folder by mutableStateOf(saved.get<String>(FOLDER))
        private set

    private val settings = application.getSharedPreferences("library", android.content.Context.MODE_PRIVATE)
    private val own = drafts.saved("library")
    /** Fino alla 0.4.1 si salvava solo se era per nome. */
    var sort by mutableStateOf(DocumentSort.entries.firstOrNull { it.name == settings.getString("sort", null) } ?: if (settings.getBoolean("byName", false)) DocumentSort.NAME else DocumentSort.CHANGED)
        private set
    var descending by mutableStateOf(settings.getBoolean("descending", sort.descending))
        private set
    var query by mutableStateOf("")
        private set

    /** I documenti trovati; null senza una ricerca. */
    var found by mutableStateOf<Set<String>?>(null)
        private set
    private var searching: Job? = null

    var session by mutableStateOf<DocumentSession?>(null)
        private set
    var work by mutableStateOf<Work?>(null)
        private set
    var refusals by mutableStateOf<List<Refusal>>(emptyList())
    var conflict by mutableStateOf<PendingImport?>(null)
        private set
    private var conflictAnswer: Channel<Boolean?> = Channel(1)

    private val _messages = Channel<Notice>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** Cose da aprire con un'altra app, appena pronte. */
    private val _launches = Channel<Intent>(Channel.BUFFERED)
    val launches = _launches.receiveAsFlow()

    internal suspend fun launch(intent: Intent) = _launches.send(intent)

    private var importing: Job? = null

    /** L'allegato da mostrare appena il suo documento è sullo schermo (un file appena aperto, un PDF appena firmato). */
    var pendingView by mutableStateOf<String?>(null)

    /** I file aperti nei visori: di Documenti, del telefono, o da dentro un archivio o un'email, uno sopra l'altro. */
    val inner = mutableStateListOf<InnerFile>()

    private val restoring = ArrayList<Job>()

    /** Si è chiuso quello che un'altra app aveva fatto aprire: l'attività si fa da parte, e la toglie di mezzo chi la mostra. */
    var stepAside by mutableStateOf(false)

    /** Il libro arrivato da un'altra app: passa dal visore al suo lettore. */
    private var outsideBook: BookSession? = null

    /** L'indietro del visore di [x]: tasto, gesto o freccia. */
    fun closeViewer(x: InnerFile) {
        if (!inner.remove(x) || !x.fromOutside) return
        // un libro si chiude subito per aprirsi nel lettore: sarà quello, chiudendosi, a far tornare indietro
        val book = sound.books.session?.takeIf { it.path == x.file.path }
        if (book != null) outsideBook = book else stepAside = true
    }

    /** L'indietro del lettore di libri. */
    fun closeBook() {
        val back = outsideBook != null && sound.books.session === outsideBook
        outsideBook = null
        sound.books.close()
        if (back) stepAside = true
    }

    /** L'utente fa altro, o è arrivato altro: «indietro» torna a muoversi dentro CasaDoc. */
    fun forgetCaller() {
        inner.forEach { it.fromOutside = false }
        outsideBook = null
    }

    /** Aspetta che si sia ritrovato quello che era aperto quando Android ha chiuso l'app: se no comparirebbe sopra quello che si apre adesso. */
    suspend fun restored() = restoring.toList().joinAll()

    /** Si sta rileggendo la libreria perché lo si è chiesto trascinando. */
    var refreshing by mutableStateOf(false)
        private set

    fun reload() {
        if (refreshing) return
        refreshing = true
        app.changed()
        viewModelScope.launch {
            delay(600)
            refreshing = false
        }
    }

    fun say(message: UiText) = say(Notice(message))

    /** Copia [text] per chi usa questa finestra. */
    fun copy(text: String) = viewer?.copied(text) ?: copyText(app, text)

    /** Un avviso con un pulsante. */
    fun say(notice: Notice) {
        _messages.trySend(notice)
    }

    // ---------------------------------------------------------------- navigazione

    fun show(id: String, editing: Boolean = false): DocumentSession {
        session?.let { if (it.id == id) return it else it.close() }
        saved[OPEN] = id
        saved[EDITING] = editing
        remember { recents.opened(id) }
        return DocumentSession(id, app, sound, ::say, newborn?.takeIf { it.id == id }) { saved[EDITING] = it }.also { session = it }
    }

    fun closeDocument() {
        copiedSignature.value = null
        session?.close()
        session = null
        newborn = null
        saved[OPEN] = null
        saved[EDITING] = false
        app.changed()
    }

    // il documento sullo schermo con una versione della libreria più nuova sotto (sostituito da un file)
    private fun reopen(id: String) {
        if (session?.id == id) closeDocument()
        show(id)
    }

    override fun onCleared() {
        app.inHand -= inHand
        app.shows(this, emptySet())
        if (viewer == null) {
            app.editors.leave(photoEditor)
            app.editors.leave(videoEditor)
            app.editors.leave(soundEditor)
            soundEditor.close()
        } else {
            // qui non c'è più nessuno a cui chiedere, e quello che si è fatto resta. Il montaggio si lascia quando è sul disco
            handAsk?.answer?.invoke(true)
            photoEditor.away()
            app.editors.leave(photoEditor)
            soundEditor.away()
            app.editors.leave(soundEditor)
            app.scope.launch(Dispatchers.Main) {
                videoEditor.away()
                app.editors.leave(videoEditor)
            }
        }
        session?.close()
        vaultItems.release()
        hiding.release()
        locks.closeAll()
        vault.dispose()
        ready.close()
        videoEditor.release()
    }

    fun search(text: String) {
        query = text
        searching?.cancel()
        if (text.isBlank()) {
            found = null
            return
        }
        searching = viewModelScope.launch {
            delay(150)
            found = withContext(Dispatchers.IO) {
                documents.orEmpty().filter { d ->
                    ensureActive()
                    runCatching { Search.matches(library.searchable(d.id), text) }.getOrDefault(false)
                }.map { it.id }.toSet()
            }
        }
    }

    // ---------------------------------------------------------------- libreria

    /** Un lavoro sulla libreria, con gli errori detti in un avviso. */
    internal fun task(done: UiText? = null, block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
            done?.let(::say)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say(explain(e))
        }
        app.changed()
    }

    /** Fa [block] su un altro thread; di solito dura un attimo, e l'attesa si mostra solo se no. */
    internal suspend fun <T> waiting(label: UiText, block: () -> T): T {
        val wait = viewModelScope.launch {
            delay(350)
            work = Work(label, null, false)
        }
        try {
            return withContext(Dispatchers.IO) { block() }
        } finally {
            wait.cancel()
            work = null
        }
    }

    internal fun explain(e: Exception): UiText = when (e) {
        is ShownProblem -> e.text
        is SecurityException -> UiText(R.string.library_access_lost)
        else -> UiText(R.string.library_read_write_failed)
    }

    /** Dove si era arrivati a scorrere in ogni cartella della libreria: tornando su ci si ritrova lì. */
    private val grids = HashMap<String?, LazyGridState>()
    val grid: LazyGridState get() = grids.getOrPut(folder) { LazyGridState() }

    /** Il documento in cima all'elenco l'ultima volta che lo si è mostrato. */
    var newest: String? = null

    /** Apre una cartella della libreria, null per la cima. */
    fun enter(id: String?) {
        if (tree.way(folder).none { it.id == id } && id != null) grids.remove(id)
        folder = id
        revealing = null
        recentsOpen = false
        saved[FOLDER] = id
    }

    /** Esce dalla cartella bloccata più in alto fra quelle in cui si è. */
    fun leaveFolder() = enter(tree.way(folder).firstOrNull { it.id in lock.folders }?.parent)

    /** Un altro tocco sullo stesso ordine lo inverte. */
    fun sort(x: DocumentSort) = arrange(x, if (x == sort) !descending else x.descending)

    fun arrange(x: DocumentSort, down: Boolean) {
        sort = x
        descending = down
        settings.edit().putString("sort", x.name).putBoolean("descending", down).apply()
    }

    fun createFolder(name: String, parent: String? = folder) = task(UiText(R.string.library_folder_created)) { withContext(Dispatchers.IO) { library.createFolder(name, parent) } }

    fun renameFolder(id: String, name: String) = task { withContext(Dispatchers.IO) { library.renameFolder(id, name) } }

    /** I documenti che stanno in quelle cartelle e nelle loro sottocartelle. */
    fun documentsIn(chosen: Set<String>): Set<String> = documents.orEmpty().filter { d -> folders.way(d.folder).any { it.id in chosen } }.map { it.id }.toSet()

    /** Da un browser il casadoc in cui il telefono sta registrando non si sposta e non se ne fanno copie: lo dice, e dà vero. */
    internal fun taping(documents: Collection<String>, chosen: Collection<String> = emptyList()): Boolean {
        val id = app.recordings.state.value?.document.takeIf { viewer != null } ?: return false
        return (id in documents || id in documentsIn(chosen.toSet())).also { if (it) say(UiText(R.string.library_stop_recording_first)) }
    }

    fun moveTo(target: String?, documents: List<String>, moved: List<String> = emptyList()) =
        if (taping(documents, moved)) null else task(UiText(R.string.library_moved_to, (folders[target]?.name ?: tr(R.string.common_documents)).take(55))) { withContext(Dispatchers.IO) { library.moveTo(target, documents, moved) } }

    /** Lo stesso, in una cartella che nasce ora in [parent]. */
    fun moveToNew(name: String, parent: String?, documents: List<String>, moved: List<String>) =
        if (taping(documents, moved)) null else task(UiText(R.string.library_moved_to, name.take(55))) { withContext(Dispatchers.IO) { library.moveTo(library.createFolder(name, parent), documents, moved) } }

    /** Una nota nuova: si scrive subito, e il titolo, se si vuole, dal foglio. Chi esce senza scrivere niente non la trova. */
    private fun createNote(title: String) = task {
        val id = withContext(Dispatchers.IO) { library.create(title, folder) }
        newborn = NewNote(id, title)
        val s = show(id, editing = true)
        while (s.open == null && s.problem == null) delay(20)
        s.edit()
    }

    /** L'ultima nota creata. Si scrive sul disco: se l'app muore col foglio ancora bianco, lo si toglie alla prossima apertura. */
    private var newborn: NewNote?
        get() = own.getString(NEWBORN, null)?.split('\n', limit = 2)?.takeIf { it.size == 2 }?.let { (id, title) -> NewNote(id, title) }
        set(x) = own.edit().putString(NEWBORN, x?.let { "${it.id}\n${it.title}" }).apply()

    /** Un testo arrivato da un'altra app: diventa una nota nuova, che si apre. */
    fun addNote(note: SharedNote) = task {
        if (!lock.ask()) return@task
        val id = withContext(Dispatchers.IO) {
            library.create(note.title ?: tr(R.string.library_new_document_title, Formats.numericDate(java.time.LocalDate.now()))).also {
                try {
                    library.saveText(it, note.text)
                } catch (e: Exception) {
                    // troppo lungo, o senza spazio: una nota vuota non serve
                    library.delete(it)
                    throw e
                }
            }
        }
        settingsOpen = false
        inner.clear()
        reopen(id)
    }

    /** I file di testo e le tabelle che si modificano. */
    val editing = FileEditing(app, saved, drafts, viewModelScope, ::say)
    val office = OfficeEditing(app, saved, drafts, viewModelScope, ::say, editing)
    val photoPdf = PhotoPdfMaking(app, saved, drafts, viewModelScope, ::say)
    val converting = ConvertMaking(app, jobs, saved)
    val camera = CameraMaking(this, saved)
    val templates = TemplateMaking(this, saved)
    val bundles = Bundling(this)
    val tools = ToolHistory(app)
    val codes = net.maxeo.casadoc.ui.code.Codes()
    var toolViewer by mutableStateOf<Pair<Tool, File>?>(null)
    val pdfTools = PdfTooling(this, viewModelScope)
    val locks = PdfLocks(app, viewModelScope)
    val pages = PagesSaving(this)
    val retouching = Retouching(this)
    val hiding = Hiding(this)
    val collage = CollageMaking(this, saved)
    val ready = ReadyMaking(this)
    val photoEditor = PhotoEditor(this)
    val improving = Improving(this)
    val cutouts get() = app.cutouts
    val studio = VideoStudio(app)
    val videoEditor = VideoEditor(this)
    val soundEditor = SoundEditor(this)
    val projectImporting = ProjectImporting(this)
    val widgets = WidgetRequests(this)
    val backups = Backups(this)
    val vault = VaultFlow(this)
    val vaultItems = VaultItems(this)
    val guides = GuidesState()
    val samples = SampleFiles(this)

    /** Si sta modificando o preparando qualcosa che andando altrove si perderebbe. */
    val busy get() = pdfEdit != null || pdfFill != null || editing.session != null || office.session != null || photoPdf.name != null || templates.place != null || converting.files != null || photoEditor.session != null || collage.session != null || ready.session != null || soundEditor.session != null

    /** Come [busy], ma una foto a livelli già salvata si può lasciare. */
    val engaged get() = busy && !(photoEditor.session != null && !photoEditor.unsaved && pdfEdit == null && pdfFill == null && editing.session == null && office.session == null && photoPdf.name == null && templates.place == null && converting.files == null && soundEditor.session == null)

    /** Una cosa nuova di tipo [kind], da scrivere, fotografare o preparare, nella cartella di Documenti che si guarda o in una del telefono. */
    fun create(kind: NewFile, name: String, place: NewPlace = NewPlace.Documents(folder), reserved: Reserved? = null) {
        when (kind) {
            NewFile.NOTES -> createNote(name)
            NewFile.PHOTO, NewFile.VIDEO -> camera.start(kind == NewFile.VIDEO, name, place)
            NewFile.TEMPLATE -> templates.start(place)
            NewFile.PDF -> photoPdf.start(PagesGoal.New(place))
            NewFile.RECORDING -> if (app.recordings.state.value != null) say(UiText(R.string.library_stop_recording_first)) else if (reserved != null) app.recordings.start(reserved, null, Library.cleanTitle(name), folder) else viewer?.refused()
            else -> if (place is NewPlace.Phone) editing.create(place.folder, kind, name) else task {
                val (id, file) = withContext(Dispatchers.IO) { library.createFile(ByteArray(0).inputStream(), kind.fileName(name), folder).let { it to library.file(it)!! } }
                editing.open(EditTarget.LibraryFile(id), file.name)
            }
        }
    }

    /** Copia in [target] un file di un'altra app, che può essere grande quanto vuole: ci si ferma prima di riempire il telefono, o annullando. */
    private fun copy(uri: Uri, target: File) {
        if (uri.scheme != "content") throw CasadocException(UiText(R.string.library_not_a_file))
        try {
            (app.contentResolver.openInputStream(uri) ?: throw CasadocException(UiText(R.string.common_file_gone))).use { input ->
                RoomyOutput(target).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled) throw CancellationException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    /** «Converti» coi file scelti: quelli del telefono dove stanno, quelli di altre app in una copia. */
    fun convert(uris: List<Uri>) {
        if (uris.isEmpty()) return
        fun own(uri: Uri) = uri.takeIf { it.authority == "${app.packageName}.files" }?.path?.takeIf { it.startsWith("/storage/") }?.let(::File)
        if (uris.all { own(it) != null }) return converting.start(uris.map { own(it)!! })
        runWork(UiText.plural(R.plurals.library_opening_files, uris.size, uris.size)) { progress ->
            val files = uris.mapIndexed { i, uri ->
                progress.step(i.toLong(), uris.size.toLong(), "")
                own(uri) ?: File(File(app.shareFolder(), UUID.randomUUID().toString()).also { it.mkdirs() }, Library.fileName(describe(uri).first, "")).also { copy(uri, it) }
            }
            withContext(Dispatchers.Main) { converting.start(files) }
            null
        }
    }

    /** Finito di guardare com'è andata: quello che viene da un file solo aperto sta in Documenti, e lì si va. */
    fun convertDone(results: List<Converted>) {
        val elsewhere = results.any { it.files.isNotEmpty() && ConvertRun.passing(app.cacheDir, it.source) }
        converting.close()
        // un modulo compilato a metà resta dov'è
        if (elsewhere && !busy) showInDocuments(null)
    }

    /** Chiude quello che sta sopra le parti dell'app. */
    fun clearScreens() {
        settingsOpen = false
        webOpen = false
        vault.leave()
        inner.clear()
        toolViewer = null
        codes.close()
        if (session != null) closeDocument()
        videoEditor.listOpen = false
        if (studio.open != null) videoEditor.close()
        soundEditor.listOpen = false
        soundEditor.close()
    }

    /** Il documento a cui si sta andando: l'elenco lo porta in vista e lo sceglie, come fa «Telefono» coi suoi file. */
    var revealing by mutableStateOf<String?>(null)

    /** Va in Documenti, nella cartella di [id] e con quello in evidenza, o in cima se è null; una cartella bloccata chiede lo sblocco come sempre. */
    fun showInDocuments(id: String?) {
        clearScreens()
        search("")
        enter(id?.let(library::folderOf))
        revealing = id
        widgets.section = Section.DOCUMENTS
    }

    /** «PDF da foto» con [files]: il PDF nasce accanto alla prima, o in Documenti se è una copia arrivata da fuori. */
    fun photosToPdf(files: List<File>) {
        val first = files.first()
        val id = library.idOf(first)
        val place = when {
            id != null -> NewPlace.Documents(library.folderOf(id))
            first.startsWith(app.cacheDir) -> NewPlace.Documents(null)
            else -> NewPlace.Phone(first.parentFile!!, AppOutside(app).volumeOf(first))
        }
        viewModelScope.launch {
            if (place is NewPlace.Documents && closed(place.folder) && !lock.ask()) return@launch
            converting.close()
            photoPdf.start(PagesGoal.New(place), PagesStart.ANYWHERE, if (files.size == 1) Library.cleanTitle(first.nameWithoutExtension) else null)
            photoPdf.add(files.map(Uri::fromFile))
        }
    }

    fun rename(id: String, title: String) = task {
        val before = withContext(Dispatchers.IO) { library.file(id).also { library.rename(id, title) } } ?: return@task
        // se è aperto, adesso si chiama in un altro modo
        val at = inner.indexOfFirst { it.file == before || before in it.siblings }
        if (at < 0) return@task
        val now = withContext(Dispatchers.IO) { library.file(id)!! }
        val around = inner[at].siblings.map { if (it == before) now else it }
        locks.moved(before, now)
        inner[at] = withContext(Dispatchers.IO) { innerOf(now, around) }
    }

    /** Apre un documento: un casadoc nella sua pagina, un file nel suo visore; [around] sono i documenti dell'elenco, per sfogliare le foto e gli audio. */
    fun openEntry(id: String, around: List<DocumentSummary> = emptyList()) = task {
        val file = withContext(Dispatchers.IO) { library.file(id) }
        if (file == null) {
            show(id)
            return@task
        }
        if (session != null) closeDocument()
        // le impostazioni stanno sopra i visori
        settingsOpen = false
        val group = listOf(setOf(Category.PHOTOS, Category.VIDEOS), setOf(Category.AUDIO)).firstOrNull { Category.of(file.name) in it }.orEmpty()
        openFile(file, around.mapNotNull { it.file }.filter { Category.of(it.name) in group })
    }

    fun delete(id: String, title: String) {
        if (app.recordings.state.value?.document == id) {
            say(UiText(R.string.library_stop_recording_first))
            return
        }
        if (session?.id == id) closeDocument()
        task(UiText(R.string.library_named_in_trash, title.take(40))) { withContext(Dispatchers.IO) { library.trash(id) } }
    }

    /** Manda nel cestino dei documenti e delle cartelle intere, ognuno come una voce. */
    fun deleteAll(ids: Set<String>, chosen: List<LibraryFolder> = emptyList()) {
        val gone = chosen.map { it.id }.toSet()
        val all = ids + documentsIn(gone)
        if (app.recordings.state.value?.document in all) {
            say(UiText(R.string.library_stop_recording_first))
            return
        }
        if (session?.id in all) closeDocument()
        folders.way(folder).firstOrNull { it.id in gone }?.let { enter(it.parent) }
        val count = ids.size + chosen.size
        task(when {
            chosen.isEmpty() -> UiText.plural(R.plurals.library_documents_in_trash, count, count)
            ids.isNotEmpty() -> UiText.plural(R.plurals.files_trashed_many, count, count)
            count == 1 -> UiText(R.string.library_named_in_trash, chosen[0].name.take(40))
            else -> UiText.plural(R.plurals.library_folders_in_trash, count, count)
        }) {
            withContext(Dispatchers.IO) {
                ids.forEach(library::trash)
                gone.forEach(library::deleteFolder)
            }
        }
    }

    // ---------------------------------------------------------------- importazione

    /** I file arrivati da «Apri con», Condividi o dal selettore, uno alla volta; quelli nuovi vanno in [target]. */
    fun import(uris: List<Uri>, target: String? = null) {
        if (uris.isEmpty()) return
        projectImporting.dismiss()
        val previous = importing
        importing = viewModelScope.launch {
            previous?.join()
            // la risposta potrebbe essere un documento che c'è già
            if (!lock.ask()) return@launch
            val opened = ArrayList<String>()
            val refused = ArrayList<Refusal>()
            for ((i, uri) in uris.withIndex()) {
                val (name, size) = withContext(Dispatchers.IO) { describe(uri) }
                val label = if (uris.size > 1) UiText(R.string.library_opening_one_of, UiText(R.string.library_quoted, name), i + 1, uris.size) else UiText(R.string.library_opening_named, name)
                try {
                    val id = importOne(uri, name, label, size, uris.size == 1, target)
                    if (id != null) opened += id
                } catch (e: CasadocCancelled) {
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    refused += Refusal(tr(R.string.library_quoted, name), explain(e))
                } finally {
                    work = null
                }
            }
            app.changed()
            refusals = refusals + refused
            if (uris.size == 1) opened.firstOrNull()?.let { id ->
                if (withContext(Dispatchers.IO) { library.file(id) } != null) openEntry(id) else {
                    pendingView = arrived?.takeIf { it.first == id }?.second
                    reopen(id)
                }
            }
            else if (opened.isNotEmpty()) {
                if (session != null) closeDocument()
                say(UiText.plural(R.plurals.library_documents_added, opened.size, opened.size))
            }
        }
    }

    @Volatile private var cancelled = false
    private var working: Progress? = null

    fun cancelWork() {
        cancelled = true
        working?.cancel()
    }

    /** Un lavoro lungo su dei file, che si può annullare; quello che dà [block], se dà qualcosa, si dice alla fine. Con [patient] si mostra solo se dura. */
    fun runWork(label: UiText, patient: Boolean = false, block: suspend (Progress) -> UiText?) = task {
        cancelled = false
        var visible = !patient
        if (visible) work = Work(label, null, true)
        val wait = viewModelScope.launch {
            if (visible) return@launch
            delay(350)
            visible = true
            work = Work(label, null, true)
        }
        lateinit var progress: Progress
        var shown = 0f
        progress = Progress { done, total, _ ->
            if (cancelled) progress.cancel()
            val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
            if (visible && kotlin.math.abs(fraction - shown) >= 0.01f) {
                shown = fraction
                work = Work(label, fraction, true)
            }
        }
        working = progress
        val done = try {
            withContext(Dispatchers.IO) { block(progress) }
        } finally {
            wait.cancel()
            working = null
            work = null
        }
        done?.let(::say)
    }

    // il casadoc in cui una volta si metteva il file appena aperto, con l'allegato da mostrare
    private var arrived: Pair<String, String>? = null

    private suspend fun importOne(uri: Uri, name: String, label: UiText, size: Long, single: Boolean, target: String?): String? {
        cancelled = false
        arrived = null
        // un file piccolo si apre in un attimo: l'attesa si mostra solo se dura
        val wait = viewModelScope.launch {
            delay(350)
            work = Work(label, null, true)
        }
        // il documento aperto potrebbe essere proprio quello del file: prima si salva quello che si sta scrivendo
        session?.settle()
        val result = try {
            withContext(Dispatchers.IO) {
                if (uri.scheme != "content") throw CasadocException(UiText(R.string.library_not_a_file))
                val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw CasadocException(UiText(R.string.common_file_gone))
                input.use { source ->
                    val counted = Counted(source)
                    var shown = 0L
                    val head = ByteArray(FileTypes.HEAD)
                    var got = 0
                    while (got < head.size) {
                        val n = counted.read(head, got, head.size - got)
                        if (n < 0) break
                        got += n
                    }
                    if (BackupHeader.isBackup(head)) throw CasadocException(UiText(R.string.backup_from_settings))
                    val whole = SequenceInputStream(head.inputStream(0, got), counted)
                    val plain = name
                    val type = getApplication<Application>().contentResolver.getType(uri)
                    if (!CasadocFormat.isCasadoc(head) && FileTypes.extensionOf(plain) != "casadoc") {
                        return@use library.importFile(whole, plain, type, target).also { r ->
                            if (r is ImportResult.Existing && library.exists(r.id)) library.firstShown(r.id)?.let { arrived = r.id to it }
                        }
                    }
                    library.import(whole) {
                        if (size > 0 && counted.total - shown > size / 100) {
                            shown = counted.total
                            if (work != null) work = Work(label, (shown.toFloat() / size).coerceAtMost(1f), true)
                        }
                        !cancelled && isActive
                    }
                }
            }
        } finally {
            wait.cancel()
            work = null
        }
        return when (result) {
            is ImportResult.Added -> {
                // un file è già nella sua cartella
                val file = withContext(Dispatchers.IO) { (library.file(result.id) != null).also { if (!it && target != null) library.moveTo(target, listOf(result.id)) } }
                if (file && single) say(Notice(UiText(R.string.library_added_to_documents), document = result.id))
                result.id
            }
            is ImportResult.Existing -> {
                if (single) say(if (result.edited) UiText(R.string.library_already_there_edited) else UiText(R.string.library_already_there))
                result.id
            }
            is ImportResult.Conflict -> {
                conflictAnswer = Channel(1)
                conflict = result.pending
                val replace = conflictAnswer.receive()
                conflict = null
                withContext(Dispatchers.IO) {
                    when (replace) {
                        null -> {
                            library.discard(result.pending)
                            null
                        }
                        true -> {
                            // niente deve scrivere nel documento che sta per essere sostituito
                            withContext(Dispatchers.Main) { if (session?.id == result.pending.existing.id) closeDocument() }
                            videoEditor.leave(result.pending.existing.id)
                            library.replace(result.pending)
                        }
                        false -> library.keepBoth(result.pending)
                    }
                }
            }
        }
    }

    /** La scelta fra tenere entrambi (false), sostituire (true) o lasciar perdere (null). */
    fun answerConflict(replace: Boolean?) {
        if (replace == true && app.recordings.state.value?.document == conflict?.existing?.id) {
            say(UiText(R.string.library_stop_recording_first))
            return
        }
        conflictAnswer.trySend(replace)
    }

    internal fun describe(uri: Uri): Pair<String, Long> {
        var name: String? = null
        var size = 0L
        runCatching {
            getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        return (name ?: tr(R.string.common_the_file)).filterNot { it.isISOControl() }.take(80) to size
    }

    private class Counted(input: InputStream) : FilterInputStream(input) {
        @Volatile var total = 0L
        override fun read(): Int = super.read().also { if (it >= 0) total++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) total += it }
    }

    // ---------------------------------------------------------------- allegati

    fun cameraFile(): File = File(app.cacheDir, "camera").also { it.mkdirs() }.let { File(it, "${java.util.UUID.randomUUID()}.jpg") }

    /** Aggiunge i file scelti; [photos] se vengono dalla galleria: quelle in un formato che il casadoc non mostra diventano JPEG. */
    fun attach(document: String, uris: List<Uri>, photos: Boolean) {
        if (uris.isEmpty()) return
        task {
            val resolver = getApplication<Application>().contentResolver
            var added = 0
            try {
                for ((i, uri) in uris.withIndex()) {
                    work = Work(if (uris.size == 1) UiText(R.string.library_adding_file) else UiText(R.string.library_adding_one_of, i + 1, uris.size), null, false)
                    withContext(Dispatchers.IO) {
                        val name = describe(uri).first
                        val type = resolver.getType(uri)
                        val converted = if (photos) jpegOf(uri, type) else null
                        if (converted != null) {
                            try {
                                converted.inputStream().use { library.addAttachment(document, it, name.substringBeforeLast('.') + ".jpg", "image/jpeg") }
                            } finally {
                                converted.delete()
                            }
                        } else (resolver.openInputStream(uri) ?: throw CasadocException(UiText(R.string.common_file_gone))).use { library.addAttachment(document, it, name, type) }
                    }
                    added++
                }
            } finally {
                work = null
            }
            say(UiText.plural(R.plurals.library_files_attached, added, added))
        }
    }

    /**
     * La foto appena scattata con la fotocamera del telefono. [plain] è la stessa foto senza filtro, se si tiene. I file restano:
     * li butta chi chiama, quando sono al loro posto. [added] quando la prima c'è già.
     */
    internal suspend fun attachCamera(document: String, file: File, plain: File? = null, added: () -> Unit = {}) = withContext(Dispatchers.IO) {
        if (file.length() == 0L) throw CasadocException(UiText(R.string.library_no_photo))
        val name = tr(R.string.library_photo_file_name, LocalDateTime.now().format(DateTimeFormatter.ofPattern(tr(R.string.library_photo_moment_pattern), Formats.locale)))
        file.inputStream().use { library.addAttachment(document, it, name, "image/jpeg") }
        added()
        plain?.inputStream()?.use { library.addAttachment(document, it, tr(R.string.cam_plain_name, name.removeSuffix(".jpg")) + ".jpg", "image/jpeg") }
        Unit
    }

    /** Tira fuori un file ([write] ne scrive il contenuto) e lo mostra, o lo dà a un'altra app se qui non si vede. [from] è il file in cui stava. Con [cancellable] [write] guarda se si è annullato, con [offer] di un progetto di un altro editor video si chiede se farne un montaggio. */
    fun openInner(name: String, origin: Uri? = null, cancellable: Boolean = false, offer: Boolean = true, from: File? = null, outside: Boolean = false, write: (File) -> Unit) = task {
        if (cancellable) cancelled = false
        val wait = viewModelScope.launch {
            delay(350)
            work = Work(UiText(R.string.library_opening_named, name.take(60)), null, cancellable)
        }
        val found = try {
            withContext(Dispatchers.IO) {
                val clean = Library.fileName(name.substringAfterLast('/').substringAfterLast('\\').ifBlank { tr(R.string.common_file) }, "")
                val file = File(app.sharing(from?.let(app::documentOf)), clean)
                write(file)
                if (viewer != null) runCatching { reachable(file) }.onFailure {
                    file.delete()
                    throw it
                }
                val inner = innerOf(file)
                val shared = origin?.let { editing.sharedTarget(it, file, inner.kind) }
                (if (shared == null) inner else InnerFile(inner.option, inner.item, inner.kind, shared = shared)).also { it.fromOutside = outside }
            }
        } finally {
            wait.cancel()
            work = null
        }
        when {
            offer && projectImporting.offer(found.file) { inner += found } -> {}
            found.kind != FileKind.OTHER -> inner += found
            withContext(Dispatchers.IO) { found.file.inputStream().use { s -> CasadocFormat.isCasadoc(ByteArray(8).also { s.read(it) }) } } -> return@task import(listOf(ShareOptions.uri(app, found.file, found.option.name)))
            else -> inner += found
        }
        if (origin != null) remember { recents.opened(origin, found.file.name) }
    }

    internal fun innerOf(file: File, siblings: List<File> = emptyList()): InnerFile {
        val option = ShareOptions.inner(file)
        return InnerFile(option, itemOf(file), library.kindOf(file, ""), siblings)
    }

    /** La voce con cui i visori mostrano un file che non sta in un documento. */
    fun itemOf(file: File) = ManifestItem(ShareOptions.inner(file).id, file.name, file.name.substringBeforeLast('.').ifEmpty { file.name }, JsonObject())

    /** «Apri un file»: quello scelto si guarda soltanto, dov'è se è del telefono; nei documenti si mette con «Aggiungi a Documenti». */
    fun openPicked(uris: List<Uri>) {
        val uri = uris.firstOrNull() ?: return
        val file = ShareOptions.phoneFile(app, uri)
        if (file != null) openFile(file) else view(listOf(uri))
    }

    // ---------------------------------------------------------------- aperti di recente

    /** Gli ultimi file aperti che adesso si possono far vedere, dal più recente. */
    val recents: List<RecentFile> by derivedStateOf {
        app.recents.shown(documents.orEmpty()) { id -> lock.scope == LockScope.OFF || lock.scope == LockScope.FOLDERS && coveredBy == lock.folders && id !in covered }
            .filter { viewer == null || (it.opened as? OpenedFile.OnPhone)?.let { o -> app.visible.shown(File(o.path)) } != false }
    }

    /** Si vede l'elenco intero, al posto dei documenti. */
    var recentsOpen by mutableStateOf(false)

    // sul disco, e senza farlo aspettare a chi apre
    private fun remember(block: CasadocApp.() -> Unit) {
        app.scope.launch(Dispatchers.IO) { app.block() }
    }

    /** Riapre [x] dov'è; se intanto non c'è più lo si dice, e se ne va dall'elenco. */
    fun openRecent(x: RecentFile) {
        when (val o = x.opened) {
            is OpenedFile.InLibrary -> openEntry(o.id)
            is OpenedFile.OnPhone -> openFile(File(o.path))
            is OpenedFile.Shared -> viewModelScope.launch {
                val uri = Uri.parse(o.uri)
                // qualunque cosa vada storta nell'altra app, qui il file non si apre più
                val there = withContext(Dispatchers.IO) { runCatching { app.contentResolver.openInputStream(uri)?.use { true } }.getOrNull() == true }
                if (there) return@launch view(listOf(uri))
                say(UiText(R.string.common_named_file_gone, x.name))
                forgetRecent(x)
            }
        }
    }

    fun forgetRecent(x: RecentFile) = remember { recents.remove(x.opened) }

    /** Accende o spegne l'elenco; spento si svuota. */
    fun keepRecents(on: Boolean) {
        app.settings.recentFiles(on)
        remember { recents.refresh() }
    }

    fun refreshRecents() = remember { recents.refresh() }

    // ---------------------------------------------------------------- file di altre app

    /** Mostra i file arrivati con «Apri» senza metterli nella libreria; di più foto e video insieme si passa dall'uno all'altro. [outside]: li ha mandati un'altra app. */
    fun view(uris: List<Uri>, outside: Boolean = false) {
        // un indirizzo dell'app porta a un documento di qui, magari dato a qualcuno prima del blocco
        if (lock.engaged && uris.any { it.authority == "${app.packageName}.files" }) {
            viewModelScope.launch { if (lock.ask()) view(uris, outside) }
            return
        }
        inner.clear()
        // la domanda sul progetto di prima coprirebbe il file nuovo
        projectImporting.dismiss()
        // le impostazioni stanno sopra i visori: resterebbe nascosto
        settingsOpen = false
        if (uris.size == 1) task {
            val name = withContext(Dispatchers.IO) { describe(uris[0]).first }
            if (name.endsWith(Backups.EXTENSION)) return@task backups.receive(uris[0])
            openInner(name, uris[0], true, outside = outside) { copy(uris[0], it) }
        } else runWork(UiText.plural(R.plurals.library_opening_files, uris.size, uris.size)) { progress ->
            val files = uris.mapIndexed { i, uri ->
                progress.step(i.toLong(), uris.size.toLong(), "")
                val name = describe(uri).first
                // ognuno nella sua cartella: due app possono dare lo stesso nome
                File(File(app.shareFolder(), UUID.randomUUID().toString()).also { it.mkdirs() }, Library.fileName(name.ifBlank { tr(R.string.common_file) }, "")).also { copy(uri, it) }
            }
            withContext(Dispatchers.Main) { openFile(files[0], files, outside = outside) }
            null
        }
    }

    // ---------------------------------------------------------------- file del telefono

    /** Mostra un file del telefono dov'è, senza copiarlo; un casadoc invece entra nella libreria. [search] è la parola da cui partire, [shared] è come modificarlo dove sta davvero, se qui è una copia. Senza [offer] un progetto di un altro editor video si mostra e basta. */
    fun openFile(file: File, siblings: List<File> = emptyList(), search: String? = null, offer: Boolean = true, outside: Boolean = false, shared: (FileKind) -> EditTarget? = { null }) = task {
        if (viewer == null && file.name.endsWith(Backups.EXTENSION) && library.idOf(file) == null) return@task backups.receive(ShareOptions.uri(app, file, file.name))
        val found = withContext(Dispatchers.IO) {
            if (!file.isFile) throw CasadocException(UiText(R.string.common_named_file_gone, file.name))
            if (viewer != null) reachable(file)
            val casadoc = FileTypes.extensionOf(file.name) == "casadoc" || file.inputStream().use { s -> CasadocFormat.isCasadoc(ByteArray(8).also { s.read(it) }) }
            if (casadoc) null else innerOf(file, siblings).let { InnerFile(it.option, it.item, it.kind, siblings, shared(it.kind)) }
        }
        if (found == null) addFiles(listOf(file)) else {
            remember { recents.opened(file) }
            fun show() {
                inner.removeAll { it.file == file }
                found.search = search
                found.fromOutside = outside
                inner += found
            }
            if (!offer || siblings.isNotEmpty() || search != null || !projectImporting.offer(file, ::show)) show()
        }
    }

    /** Un file del telefono che da questa finestra si vede. */
    internal fun sees(file: File) = viewer == null || app.visible.shown(file)

    /** Chi guarda da un browser apre solo quello che si vede anche dalla pagina, e mai una copia di sicurezza, neanche tirata fuori da un archivio. */
    private fun reachable(file: File) {
        if (namedBackup(file.name) || Visible.isBackup(file)) throw FileProblem(UiText(R.string.web_backup_inside, file.name))
        if (library.idOf(file) == null && !file.startsWith(app.cacheDir)) app.visible.reach(file)
    }

    /** [old], aperto in [x], adesso si chiama [new]: si riapre lì; con un'altra estensione il visore può non essere più quello, e si chiude. */
    fun reopen(x: InnerFile, old: File, new: File) = viewModelScope.launch {
        if (x !in inner) return@launch
        if (FileTypes.extensionOf(old.name) == FileTypes.extensionOf(new.name)) openFile(new, x.siblings.map { if (it == old) new else it }, x.search, offer = false).join()
        inner.remove(x)
    }

    /** Copia nella libreria i file del telefono. */
    fun addFiles(files: List<File>) {
        inner.clear()
        import(files.map { ShareOptions.uri(app, it, it.name) })
    }

    fun shareFiles(files: List<File>) = task { send(files.map(ShareOptions::inner)) }

    private suspend fun send(options: List<ShareOption>) {
        if (options.size == 1) return share(options[0]).join()
        val mimes = options.map { it.mime }.toSet()
        val kinds = mimes.map { it.substringBefore('/') }.toSet()
        _launches.send(ShareOptions.sendAll(options.map { ShareOptions.uri(app, prepared(it), it.name) }, mimes.singleOrNull() ?: kinds.singleOrNull()?.let { "$it/*" } ?: "*/*"))
    }

    fun attachInner(document: String, x: InnerFile) = task(UiText(R.string.library_attached)) {
        // va in Documenti: non lo si sta più solo guardando
        x.fromOutside = false
        withContext(Dispatchers.IO) { x.file.inputStream().use { library.addAttachment(document, it, x.option.name, x.option.mime) } }
    }

    /** Le modifiche in corso a un PDF; stanno qui perché non si perdano se la schermata si ricrea. */
    var pdfEdit by mutableStateOf<PdfEdit?>(null)

    /** La firma copiata, da rimettere in altri spazi per la firma: resta in memoria finché il documento è aperto. */
    val copiedSignature = mutableStateOf<CopiedSignature?>(null)

    /** Il modulo che si sta compilando, per lo stesso motivo. */
    var pdfFill by mutableStateOf<PdfFill?>(null)

    /** Una copia del PDF [file] con le modifiche, accanto all'originale; [document] è il casadoc di cui è un allegato, null per un file di Documenti. */
    fun saveEdit(document: Document?, item: ManifestItem, file: File, edit: PdfEdit) {
        val marks = edit.finished()
        val leaves = edit.leaves.toList()
        saveCopy(document, item, file, if (marks.any { it.content is Content.Ink }) tr(R.string.library_suffix_signed) else tr(R.string.library_suffix_edited)) { target, folder -> PdfEditing.edit(file, target, leaves, marks, folder, locks.of(file)?.open?.password.orEmpty(), edit.flat, edit.kept) }
    }

    /** Una copia compilata del modulo [file]. */
    fun saveFill(document: Document?, item: ManifestItem, file: File, fill: PdfFill) {
        val values = fill.finished()
        val signatures = fill.signatures.toMap()
        saveCopy(document, item, file, if (signatures.isEmpty()) tr(R.string.library_suffix_filled) else tr(R.string.library_suffix_signed)) { target, folder -> PdfForm.fill(file, target, values, signatures, folder, locks.of(file)?.open?.password.orEmpty(), fill.flat) }
    }

    internal fun saveCopy(d: Document?, item: ManifestItem, file: File, done: String, onSaved: () -> Unit = {}, write: (File, File) -> Unit) =
        task {
        val message = UiText(if (d == null && library.idOf(file) == null) R.string.pdf_copy_in_documents else R.string.library_copy_saved_original_kept)
        work = Work(UiText(R.string.library_saving_pdf), null, false)
        val lock = locks.of(file)
        val folder = File(lock?.folder ?: WorkFiles.folder("pdf"), "edit/${UUID.randomUUID()}")
        try {
            val word = CopyName.word(item.title, done)
            val base = CopyName.base(item.title).take(CasadocFormat.MAX_TITLE - 25)
            val original = if (d == null) library.idOf(file) else null
            val made = withContext(Dispatchers.IO) {
                folder.mkdirs()
                val target = File(folder, "copy.pdf")
                PDFBoxResourceLoader.init(app)
                write(target, folder)
                // la copia di un PDF protetto non deve mai restare senza protezione
                lock?.open?.let { PdfTools.check(target, it.password, folder) }
                val here = original?.let { library.folderOf(it) }
                val taken = d?.manifest?.attachments?.map { it.title }?.toSet() ?: run {
                    library.list().filter { it.folder == here }.mapNotNull { it.file?.nameWithoutExtension }.toSet()
                }
                val title = generateSequence(1) { it + 1 }.map { if (it == 1) "$base ($word)" else "$base ($word $it)" }.first { it !in taken }
                if (d == null) library.createFile(target, "$title.pdf", here)
                else target.inputStream().use { library.addAttachment(d.id, it, "$title.pdf", "application/pdf", item.folder) }
            }
            withContext(Dispatchers.IO) { if (d == null) library.file(made) else library.open(d.id).run { manifest.attachments.firstOrNull { it.id == made }?.let { file(it.file) } } }?.let { locks.follow(file, it) }
            onSaved()
            pdfEdit = null
            pdfFill = null
            if (d != null) pendingView = made else {
                if (toolViewer?.second == file) toolViewer = null
                val at = inner.indexOfFirst { it.file == file }
                val copy = withContext(Dispatchers.IO) { innerOf(library.file(made)!!) }
                if (at >= 0) inner[at] = copy else inner += copy
            }
            say(Notice(message, document = made.takeIf { d == null }))
        } finally {
            work = null
            withContext(Dispatchers.IO + NonCancellable) { folder.deleteRecursively() }
        }
    }

    // HEIC e simili: una copia JPEG al più di 4096 punti di lato; null se la foto va già bene o non si legge
    private fun jpegOf(uri: Uri, type: String?): File? {
        if (type?.startsWith("image/") != true) return null
        val resolver = getApplication<Application>().contentResolver
        val head = resolver.openInputStream(uri)?.use { s -> ByteArray(16).let { it.copyOf(maxOf(0, s.read(it))) } } ?: return null
        if (CasadocFormat.sniffImage(head) != null) return null
        return runCatching {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = maxOf(info.size.width, info.size.height)
                if (side > 4096) d.setTargetSize(maxOf(1, info.size.width * 4096 / side), maxOf(1, info.size.height * 4096 / side))
            }
            WorkFiles.file("photo", "jpg").also { f -> f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        }.getOrNull()
    }

    // ---------------------------------------------------------------- condivisione e copie

    var version by mutableStateOf(DialogueVersion.CLEAN)

    // scrive il file di una voce in una cartella della cache tutta sua, col nome giusto
    private suspend fun prepared(o: ShareOption): File {
        o.source?.let { return it }
        val wait = viewModelScope.launch {
            delay(350)
            work = Work(UiText(R.string.library_preparing_named, o.name), null, false)
        }
        try {
            return withContext(Dispatchers.IO) {
                // le copie già condivise da un'ora non servono più a nessuno
                app.shareFolder().listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.deleteRecursively() }
                val folder = app.sharing(o.document)
                File(folder, o.name).also { o.make!!(it) }
            }
        } finally {
            wait.cancel()
            work = null
        }
    }

    fun share(o: ShareOption) = task {
        session?.settle()
        _launches.send(ShareOptions.send(ShareOptions.uri(app, prepared(o), o.name), o.mime, o.name.substringBeforeLast('.')))
    }

    /** Più documenti insieme, ognuno intero: i file come sono, gli altri come casadoc. */
    fun shareAll(ids: Set<String>, sure: Boolean = false) = task {
        // un video dà via le riprese com'erano, anche dove nel montaggio qualcosa è nascosto: prima si dice
        if (!sure && withContext(Dispatchers.IO) { ids.any { library.open(it).video?.let(ZoneEdits::any) == true } }) sharingHidden = ids
        else send(withContext(Dispatchers.IO) { ids.map { ShareOptions.whole(library, it, version) } })
    }

    /** I documenti da condividere fra cui c'è un video con zone nascoste, finché non si conferma. */
    var sharingHidden by mutableStateOf<Set<String>?>(null)

    /** Il documento e la voce da salvare, mentre si sceglie dove. */
    fun rememberSave(document: String, o: ShareOption) {
        saved[SAVE] = arrayListOf(document, o.id, version.name)
    }

    fun saveTo(target: SavePlace?) {
        val (document, option, v) = saved.get<ArrayList<String>>(SAVE) ?: return
        saved[SAVE] = null
        if (target == null || taping(listOf(document))) return
        task {
            val o = withContext(Dispatchers.IO) { ShareOptions.find(library, document, DialogueVersion.valueOf(v), option) }
                ?: throw CasadocException(UiText(R.string.library_file_to_save_gone))
            val file = prepared(o)
            copyTo(file, target, o.name) { if (o.source == null) file.parentFile?.deleteRecursively() }
        }
    }

    /** Copia [file] nel posto scelto col selettore, col nome [name]; [after] alla fine, anche se va male. */
    fun copyTo(file: File, target: SavePlace, name: String = file.name, done: UiText = UiText(R.string.common_copy_saved), after: () -> Unit = {}) =
        runWork(UiText(R.string.library_saving_named, name)) { progress ->
            try {
                app.delivery().deliverFile(file, target, progress, name)
                done
            } finally {
                after()
            }
        }

    fun openWithOtherApp(o: ShareOption) = task {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(ShareOptions.uri(app, o.source!!, o.name), o.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        _launches.send(Intent.createChooser(view, null))
    }

    // ---------------------------------------------------------------- registrazione

    fun record(reserved: Reserved, document: String) {
        val names = session?.open?.document?.manifest?.audio?.map { it.title }.orEmpty().toSet()
        val title = generateSequence(names.size + 1) { it + 1 }.map { tr(R.string.library_recording_number, it) }.first { it !in names }
        app.recordings.start(reserved, document, title)
    }

    fun fileName(title: String) = Library.fileName(title, "")

    // in fondo alla classe: queste partono subito, e possono arrivare a usare qualunque proprietà prima che sia pronta
    init {
        app.inHand += inHand
        app.editors.enter(photoEditor)
        app.editors.enter(videoEditor)
        app.editors.enter(soundEditor)
        val left = saved.get<String>(OPEN_FILE)
        restoring += viewModelScope.launch {
            // un file di Documenti lasciato aperto si ritrova, se Android intanto chiude l'app
            if (left != null && saved.get<String>(OPEN) == null) withContext(Dispatchers.IO) { library.file(left) }?.let { openFile(it, offer = false).join() }
        }
        viewModelScope.launch {
            restored()
            snapshotFlow { inner.firstOrNull()?.let { library.idOf(it.file) } }.collect { saved[OPEN_FILE] = it }
        }
        viewModelScope.launch {
            app.revision.collectLatest {
                val (list, now) = withContext(Dispatchers.IO) { library.list().filter { viewer == null || Visible.document(it) } to library.folders() }
                refreshRecents()
                // prima quali sono protetti, poi l'elenco: mai il contrario
                val chosen = lock.folders
                val some = if (lock.scope == LockScope.FOLDERS) withContext(Dispatchers.IO) { list.map { it.id }.filterTo(HashSet(), lock::isLocked) } else emptySet()
                covered = covered + some
                tree = now
                if (now[folder] == null) enter(null)
                all = list
                backups.noticed(list)
                covered = some
                coveredBy = chosen
                if (query.isNotBlank()) search(query)
            }
        }
        // ogni avviso lo legge una finestra sola: quelli di tutta l'app li dice il telefono
        if (viewer == null) viewModelScope.launch { app.recordings.messages.collect { say(it) } }
        viewModelScope.launch { snapshotFlow { inner.map { it.file }.toSet() }.collect { app.shows(this@AppViewModel, it) } }
        // un foglio rimasto bianco quando l'app è morta, se non è quello a cui si torna adesso
        newborn?.takeIf { it.id != saved.get<String>(OPEN) }?.let { n ->
            newborn = null
            viewModelScope.launch { if (withContext(Dispatchers.IO) { library.deleteIfBlank(n.id, n.title) }) app.changed() }
        }
        // l'app è stata chiusa da Android con un documento aperto: si torna lì
        saved.get<String>(OPEN)?.let { id ->
            restoring += viewModelScope.launch {
                if (!withContext(Dispatchers.IO) { library.exists(id) }) return@launch
                val s = show(id, saved[EDITING] ?: false)
                if (saved.get<Boolean>(EDITING) == true) {
                    while (s.open == null && s.problem == null) delay(20)
                    s.edit()
                }
            }
        }
    }

    private companion object {
        const val OPEN = "open"
        const val OPEN_FILE = "openFile"
        const val FOLDER = "folder"
        const val EDITING = "editing"
        const val SAVE = "save"
        const val INTRO = "intro"
        const val NEWBORN = "newborn"
    }
}
