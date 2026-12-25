package net.maxeo.casadoc

import android.content.Context
import android.content.res.AssetManager
import android.media.MediaScannerConnection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.BaseTemplates
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.EditableText
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.edit.Template
import net.maxeo.casadoc.edit.Templates
import net.maxeo.casadoc.edit.office.OfficeWork
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.l10n.Texts
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.files.PhoneStorage
import java.io.File

/** I modelli di base, da `assets/templates/<lingua>/`. */
private class AssetTemplates(private val assets: AssetManager) : BaseTemplates {
    override fun list(path: String) = assets.list(if (path.isEmpty()) ROOT else "$ROOT/$path").orEmpty().toList()
    override fun open(path: String) = assets.open("$ROOT/$path")

    private companion object {
        const val ROOT = "templates"
    }
}

/** «Da un modello»: l'elenco dei modelli e la copia di quello scelto. */
class TemplateMaking(private val model: AppViewModel, private val saved: SavedStateHandle) {
    private val app = model.app
    private val storage = PhoneStorage(app)
    private val templates = Templates(storage.primary, AssetTemplates(app.assets), File(app.filesDir, "templates-ready"))
    private val settings = app.getSharedPreferences("templates", Context.MODE_PRIVATE)

    /** Dove finirà la copia; null se non si sta scegliendo un modello. */
    var place by mutableStateOf(saved.get<ArrayList<String>>(PLACE)?.let(NewPlace::decode))
        private set

    /** La sottocartella che si guarda, null in cima. */
    var inside by mutableStateOf(saved.get<String>(INSIDE)?.let(::File))
        private set

    /** null finché non si sono letti. */
    var entries by mutableStateOf<List<Template>?>(null)
        private set
    var granted by mutableStateOf(storage.granted())
        private set

    /** La guida si vede finché ci sono solo i modelli di base, o finché la si chiude. */
    var guide by mutableStateOf(false)
        private set
    val folder: File get() = templates.folder

    /** Quanti modelli ci sono, per la cartella «Modelli» fra i documenti; null finché non si sono contati. */
    var count by mutableStateOf<Int?>(null)
        private set

    private var loading: Job? = null
    private var creating = false

    // quella dei testi dell'app, non del telefono: può non esserci fra le traduzioni
    private val language get() = Texts.current.locale.language

    fun start(place: NewPlace) {
        saved[PLACE] = place.encoded()
        saved[INSIDE] = null
        inside = null
        entries = null
        // li legge la schermata, appena si vede
        this.place = place
    }

    /** «Apri la cartella dei modelli»: quando c'è, la apre [show]. Senza l'accesso ai file c'è la schermata dei modelli, che lo spiega. */
    fun openFolder(show: (File) -> Unit) {
        if (!storage.granted()) return start(NewPlace.Documents(model.folder))
        model.task {
            withContext(Dispatchers.IO) { scan(templates.prepare(language)) }
            show(folder)
        }
    }

    fun close() {
        saved[PLACE] = null
        place = null
    }

    fun enter(folder: File?) {
        if (folder != inside) entries = null
        inside = folder
        saved[INSIDE] = folder?.path
        load()
    }

    /** Di una cartella più su, o fuori. */
    fun back() = inside?.let { enter(it.parentFile?.takeIf { p -> p != folder }) } ?: close()

    /** Rilegge: anche tornando sull'app, perché intanto possono essere arrivati l'accesso o dei file. */
    fun load() {
        loading?.cancel()
        granted = storage.granted()
        val at = inside
        loading = model.viewModelScope.launch {
            try {
                val (all, own) = withContext(Dispatchers.IO) {
                    if (!granted) return@withContext templates.builtIn(language) to true
                    scan(templates.prepare(language))
                    templates.list(at ?: folder).orEmpty() to templates.hasOwn()
                }
                entries = all
                guide = !own && !settings.getBoolean(GUIDE_CLOSED, false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                entries = emptyList()
                model.say(model.explain(e))
            }
        }
    }

    /** Riconta i modelli: tornando sui documenti possono esserne arrivati altri. */
    fun recount() {
        model.viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { templates.count(language, storage.granted()) } }.onSuccess { count = it }
        }
    }

    fun closeGuide() {
        guide = false
        settings.edit().putBoolean(GUIDE_CLOSED, true).apply()
    }

    fun restore() = model.task {
        val new = withContext(Dispatchers.IO) { templates.restore(language).also(::scan) }
        model.say(when (new.size) { 0 -> UiText(R.string.edit_templates_all_there); 1 -> UiText(R.string.edit_template_restored, new[0].name); else -> UiText.plural(R.plurals.edit_templates_restored, new.size, new.size) })
        load()
    }

    // dal computer e nelle altre app si vedono solo i file che Android conosce
    private fun scan(new: List<File>) {
        if (new.isNotEmpty()) MediaScannerConnection.scanFile(app, new.map { it.path }.toTypedArray(), null, null)
    }

    /** Crea la copia di [t] e la apre: in modifica se si può, se no nel visore. */
    fun create(t: Template, typed: String) {
        val to = place ?: return
        if (creating) return
        creating = true
        model.task {
            try {
                when (to) {
                    is NewPlace.Documents -> {
                        val id = copying(t) { t.copyTo(to, typed, app.library) }
                        close()
                        val file = withContext(Dispatchers.IO) { app.library.file(id) }
                        if (file == null) openNotes(id) else openCopy(file) { model.editing.targetOf(id, file, it) }
                    }
                    is NewPlace.Phone -> {
                        val file = copying(t) { t.copyTo(to, typed, app.library) }
                        close()
                        model.editing.changed(file)
                        openCopy(file) { model.editing.targetOf(file, it) }
                    }
                }
            } finally {
                creating = false
            }
        }
    }

    private suspend fun <T> copying(t: Template, block: () -> T): T = model.waiting(UiText(R.string.edit_template_copying, t.name.take(40))) {
        try {
            block()
        } catch (e: java.io.FileNotFoundException) {
            throw FileProblem(UiText(R.string.edit_template_gone))
        }
    }

    private suspend fun openNotes(id: String) {
        val editable = withContext(Dispatchers.IO) { app.library.open(id).canEdit }
        val s = model.show(id, editable)
        if (!editable) return
        while (s.open == null && s.problem == null) delay(20)
        s.edit()
    }

    private suspend fun openCopy(file: File, targetOf: (FileKind) -> EditTarget?) {
        // i documenti d'ufficio si guardano, e da lì si modificano
        val target = if (OfficeWork.offers(file.name)) null else withContext(Dispatchers.IO) { targetOf(app.library.kindOf(file, "")).takeIf { file.length() <= EditableText.MAX_BYTES } }
        if (target != null) model.editing.open(target, file.name) else model.openFile(file)
    }

    private companion object {
        const val PLACE = "templatePlace"
        const val INSIDE = "templateInside"
        const val GUIDE_CLOSED = "guideClosed"
    }
}
