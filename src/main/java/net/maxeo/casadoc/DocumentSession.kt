package net.maxeo.casadoc

import net.maxeo.casadoc.audio.WindowSound
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.LineEndings
import net.maxeo.casadoc.edit.LiveText
import net.maxeo.casadoc.edit.TextMode
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.Library

/** Un documento aperto con quello che serve per mostrarlo. */
class OpenDocument(val document: Document, val attachments: Map<String, FileKind>, val files: List<Pair<String, Long>>)

/** Una nota appena creata: [title] è quello che ha se chi scrive non ne dà uno. */
class NewNote(val id: String, val title: String)

/** Il documento sullo schermo: i dati riletti a ogni modifica e il testo che si sta scrivendo, salvato da solo. */
class DocumentSession(val id: String, private val app: CasadocApp, private val sound: WindowSound, private val say: (UiText) -> Unit, private val newborn: NewNote? = null, private val editingChanged: (Boolean) -> Unit) {
    private val scope = CoroutineScope(app.scope.coroutineContext + Job(app.scope.coroutineContext[Job]))

    var open by mutableStateOf<OpenDocument?>(null)
        private set
    var problem by mutableStateOf<UiText?>(null)
        private set

    /** Il testo mentre si modifica, altrimenti null. */
    var editor by mutableStateOf<LiveText?>(null)
        private set

    /** Il titolo mentre si scrive una nota nuova: vuoto finché vale quello della data; null se il titolo non si scrive dal foglio. */
    var title by mutableStateOf<String?>(null)
        private set

    /** Una nota nuova in cui non si è scritto né messo niente: uscendo se ne va. */
    val blank get() = newborn != null && title.isNullOrBlank() && editor?.text.isNullOrBlank() && open?.document?.run { text.isNullOrBlank() && manifest.audio.isEmpty() && manifest.attachments.isEmpty() } != false

    enum class Saving { SAVED, PENDING, FAILED }
    var saving by mutableStateOf(Saving.SAVED)
        private set

    /** L'ultimo testo salvato, con gli a capo del documento, e lo stesso come sta nell'editor. */
    private var base = ""
    private var saved = ""
    private var savedTitle = ""
    private val saveLock = Mutex()
    private var pending: Job? = null

    init {
        scope.launch { app.revision.collectLatest { reload() } }
    }

    private suspend fun reload() {
        try {
            open = withContext(Dispatchers.IO) {
                val d = app.library.open(id)
                val kinds = d.manifest.attachments.associate { a ->
                    a.id to runCatching {
                        app.library.kindOf(d.file(a.file), a.type)
                    }.getOrDefault(FileKind.OTHER)
                }
                // solo per una tipologia che non si sa mostrare: l'elenco dei suoi file
                val files = if (d.text != null || d.visit != null || d.video != null) emptyList()
                else d.folder.walkTopDown().filter { it.isFile }.map { it.relativeTo(d.folder).path to it.length() }.sortedBy { it.first }.toList()
                OpenDocument(d, kinds, files)
            }
        } catch (e: Exception) {
            if (open == null) problem = (e as? ShownProblem)?.text ?: UiText(R.string.library_cannot_open)
        }
    }

    /** Un lavoro sulla libreria fuori dal thread principale; poi si rilegge. Finisce anche se si esce dal documento. */
    fun change(done: UiText? = null, block: () -> Unit) {
        app.scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                done?.let(say)
            } catch (e: CasadocException) {
                say(e.text)
            } catch (e: StorageException) {
                say(e.text)
            }
            app.changed()
        }
    }

    fun setCheckbox(index: Int, text: String, done: Boolean) = change {
        if (!app.library.setCheckbox(id, index, text, done)) throw CasadocException(UiText(R.string.library_text_changed))
    }

    /**
     * Fa [change], che cambia il documento da fuori della sua schermata (un widget). Se si sta scrivendo prima si salva, e poi l'editor
     * riparte dal testo nuovo: con quello vecchio, la prossima lettera cancellerebbe la modifica.
     */
    suspend fun outside(change: () -> Boolean): Boolean = saveLock.withLock {
        val live = editor
        if (live != null) {
            store(live.latest())
            if (saving == Saving.FAILED) throw StorageException(UiText(R.string.library_text_not_saved))
        }
        val (done, text) = withContext(Dispatchers.IO) { change() to app.library.open(id).text.orEmpty() }
        if (live != null && editor === live && text != base) {
            pending?.cancel()
            live.close()
            base = text
            saved = LineEndings.plain(text)
            editor = LiveText(saved, live.name, live.markdown, live.mode, live.selection.second.coerceAtMost(saved.length), live.images, ::typed)
        }
        done
    }

    fun setTodo(todo: String, done: Boolean) = change { app.library.setTodo(id, todo, done) }

    // ---------------------------------------------------------------- scrittura

    fun edit() {
        val d = open?.document ?: return
        if (!d.canEdit || editor != null) return
        val text = d.text.orEmpty()
        if (text.length > MAX_EDITABLE) {
            say(UiText(R.string.library_text_too_long_to_edit))
            return
        }
        base = text
        saved = LineEndings.plain(text)
        editor = LiveText(saved, "$id.md", true, if (saved.length > LiveText.MAX_LIVE) TextMode.CODE else TextMode.LIVE, saved.length,
            d.images.filterTo(HashSet(), CasadocFormat::validImageName), ::typed)
        saving = Saving.SAVED
        savedTitle = d.manifest.title
        if (newborn != null) title = d.manifest.title.takeIf { it != Library.cleanTitle(newborn.title) }.orEmpty()
        app.writing = this
        editingChanged(true)
    }

    fun title(typed: String) {
        title = typed
        saving = Saving.PENDING
        later()
    }

    private fun typed() {
        if (editor?.text != saved) saving = Saving.PENDING
        later()
    }

    private fun later() {
        pending?.cancel()
        pending = scope.launch {
            delay(400)
            flush()
        }
    }

    private suspend fun save(text: String) = saveLock.withLock { store(text) }

    private suspend fun store(text: String) {
        if (!storeTitle()) return
        if (text == saved) {
            saving = Saving.SAVED
            return
        }
        try {
            val raw = LineEndings.restore(base, text)
            withContext(Dispatchers.IO) { app.library.saveText(id, raw) }
            base = raw
            saved = text
            saving = if (editor?.text ?: text == text) Saving.SAVED else Saving.PENDING
        } catch (e: Exception) {
            if (saving != Saving.FAILED) say((e as? ShownProblem)?.text ?: UiText(R.string.library_text_not_saved))
            saving = Saving.FAILED
        }
    }

    /** Salva il titolo scritto dal foglio; falso se non ci si riesce. */
    private suspend fun storeTitle(): Boolean {
        val name = (title ?: return true).ifBlank { newborn!!.title }
        if (name == savedTitle) return true
        try {
            withContext(Dispatchers.IO) { app.library.rename(id, name) }
            savedTitle = name
            return true
        } catch (e: Exception) {
            if (saving != Saving.FAILED) say((e as? ShownProblem)?.text ?: UiText(R.string.library_text_not_saved))
            saving = Saving.FAILED
            return false
        }
    }

    /** Salva subito quello che c'è, comprese le ultime lettere. */
    suspend fun settle() {
        editor?.let { save(it.latest()) }
    }

    /** Lo stesso quando l'app va in secondo piano: finisce anche se la schermata si chiude. */
    fun flush() {
        if (editor != null) app.scope.launch { settle() }
    }

    /** Finisce la modifica; resta aperta se il testo non si riesce a salvare. */
    fun finishEditing() {
        val live = editor ?: return
        app.scope.launch {
            do {
                settle()
                if (saving == Saving.FAILED || editor !== live) return@launch
                // scritto dell'altro mentre si salvava
            } while (live.latest() != saved)
            pending?.cancel()
            live.close()
            editor = null
            title = null
            if (app.writing === this@DocumentSession) app.writing = null
            editingChanged(false)
            app.changed()
        }
    }

    fun close() {
        val live = editor
        app.scope.launch {
            settle()
            live?.close()
            if (app.writing === this@DocumentSession) app.writing = null
            // si sta registrando qui dentro: arriverà la registrazione
            if (newborn == null || app.recordings.state.value?.document == id) return@launch
            if (withContext(Dispatchers.IO) { runCatching { app.library.deleteIfBlank(id, newborn.title) }.getOrDefault(false) }) app.changed()
        }
        sound.player.stop()
        scope.cancel()
    }

    private companion object {
        const val MAX_EDITABLE = 200_000
    }
}
