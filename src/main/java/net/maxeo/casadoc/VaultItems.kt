package net.maxeo.casadoc

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentCopies
import net.maxeo.casadoc.content.CopyContent
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.Manifest
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.tools.PdfPasswordException
import net.maxeo.casadoc.pdf.tools.PdfSource
import net.maxeo.casadoc.pdf.tools.PdfTools
import net.maxeo.casadoc.vault.OpenVault
import net.maxeo.casadoc.vault.StoreReport
import net.maxeo.casadoc.vault.UnsavedText
import net.maxeo.casadoc.vault.VaultContent
import net.maxeo.casadoc.vault.VaultCover
import net.maxeo.casadoc.vault.VaultDocuments
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultPlaces
import net.maxeo.casadoc.vault.VaultProblem
import net.maxeo.casadoc.vault.VaultSummary

/** Un file della cassaforte nel suo visore; [around] quelli fra cui si sfoglia, [copy] la copia in chiaro da togliere chiudendolo. */
class VaultView(val item: String, val entry: ManifestItem, val content: Content, val kind: FileKind, val around: List<Triple<ManifestItem, Content, FileKind>>, val copy: ContentCopies.Copy? = null) {
    val id = UUID.randomUUID().toString()
}

/** Un casadoc della cassaforte aperto da leggere; [kinds] sono i tipi dei suoi allegati. */
class VaultPage(val id: String, val manifest: Manifest, val text: String?, val images: Set<String>, val kinds: Map<String, FileKind>, val content: (String) -> Content?)

/** Quello che si sta chiedendo nella cassaforte. */
sealed interface VaultAsk {
    /** [pages] e [collage]: se il PDF di foto, o il collage, a metà ci perde delle foto. */
    class MoveIn(val documents: List<String>, val folders: List<String>, val pages: Boolean = false, val collage: Boolean = false) : VaultAsk
    class TakeOut(val documents: List<String>, val folders: List<String> = emptyList()) : VaultAsk

    /** Serve una copia in chiaro: [then] la fa. */
    class Copy(val then: () -> Unit) : VaultAsk

    /** Esce verso un'altra app; [whole] se è un casadoc intero, di cui serve una copia. */
    class Share(val whole: Boolean, val warn: Boolean, val then: () -> Unit) : VaultAsk

    /** Qui non si può modificare. */
    class Outside(val document: String) : VaultAsk

    class Password(val name: String, val wrong: Boolean, val then: (String) -> Unit) : VaultAsk
}

/** Un salvataggio che aspetta che chi scrive si fermi; [now] se non c'è più tempo. */
private class Pending {
    val now = CompletableDeferred<Unit>()
    var waiting = true
}

/** Quello che si vede e si fa nella cassaforte aperta. Chiudendola qui non resta niente. */
class VaultItems(private val model: AppViewModel) {
    private val app = model.app
    private val vault = app.vault

    /** null finché non si è letta. */
    var documents by mutableStateOf<List<VaultSummary>?>(null)
        private set
    var folders by mutableStateOf(FolderTree())
        private set
    var report by mutableStateOf<StoreReport?>(null)
        private set
    var folder by mutableStateOf<String?>(null)
        private set
    var trashOpen by mutableStateOf(false)

    var query by mutableStateOf("")
        private set

    /** Quelli trovati; null senza una ricerca. */
    var found by mutableStateOf<Set<String>?>(null)
        private set
    private var searching: Job? = null

    /** L'avviso del codice, rimandato fino alla prossima apertura. */
    var codeLater by mutableStateOf(false)
        private set
    /** Lo stesso per una cassaforte a parte. */
    var apartLater by mutableStateOf(false)
    var ask by mutableStateOf<VaultAsk?>(null)
    var page by mutableStateOf<VaultPage?>(null)
        private set
    val views = mutableStateListOf<VaultView>()
    var editor by mutableStateOf<VaultEditor?>(null)
        private set
    val transfers = VaultTransfers(model, this)

    /** Quello che si sta guardando va nascosto negli screenshot. Lo dice la sua scheda, che cambia prima dell'elenco. */
    val covered: Boolean get() {
        val x = vault.open ?: return false
        documents
        return (views.map { it.item } + listOfNotNull(page?.id, editor?.item)).any { id -> runCatching { VaultCover.of(x.store.item(id)) }.getOrDefault(true) }
    }

    private var seen: OpenVault? = null
    private var places: VaultPlaces? = null
    private var pending: Pending? = null

    // un testo che chiudendosi non si è riusciti a scrivere: si riprova alla prossima apertura, e intanto sta solo in memoria
    private var lost: UnsavedText? = null

    private val pictures = VaultPictures(app)

    private val closing: () -> Unit = ::closed

    init {
        vault.onClose += closing
        model.viewModelScope.launch { vault.revision.collectLatest { load() } }
        if (model.viewer == null) model.viewModelScope.launch { vault.returns.notices.collect(model::say) }
    }

    fun release() {
        closed()
        vault.onClose -= closing
    }

    private fun of(x: OpenVault) = VaultDocuments(x.store, app.library)

    private suspend fun load() {
        val x = vault.open ?: return clear()
        val fresh = x !== seen
        if (fresh) {
            clear()
            seen = x
            places = VaultPlaces(x.store)
        }
        try {
            val (list, tree) = withContext(Dispatchers.IO) {
                val d = of(x)
                if (fresh) {
                    // le date del cestino si leggono solo aprendo
                    runCatching { d.tidyTrash() }
                    lost?.takeIf { it.vault == x.keys.id }?.let { text -> runCatching { d.save(text) }.onSuccess { saved ->
                        lost = null
                        // il documento non è più quello: si tiene com'è, e si dice
                        if (!saved) withContext(Dispatchers.Main) { model.say(UiText(R.string.document_not_saved)) }
                    } }
                }
                if (x.keys.level == VaultLevel.MAXIMUM) runCatching { d.dropPictures() }
                d.list() to x.store.folders()
            }
            if (vault.open !== x) return
            documents = list
            folders = tree
            report = x.store.report
            if (folder != null && tree[folder] == null) folder = null
            if (query.isNotBlank()) search(query)
        } catch (e: VaultException) {
            if (vault.open === x) model.say(explain(e))
        } catch (e: IOException) {
            if (vault.open === x) model.say(explain(e))
        }
    }

    // breve: è il thread principale, e un altro lavoro può tenere occupata la cassaforte
    private fun closed() {
        // chi ha qualcosa da salvare tiene già le chiavi (vedi [changed]): salva adesso, e solo dopo si azzerano
        pending?.now?.complete(Unit)
        places?.let { p -> if (p.dirty) thread { p.flush() }.join(1000) }
        clear()
    }

    private fun clear() {
        searching?.cancel()
        editor?.live?.close()
        editor = null
        views.forEach { it.copy?.close() }
        views.clear()
        page = null
        documents = null
        folders = FolderTree()
        report = null
        folder = null
        trashOpen = false
        query = ""
        found = null
        codeLater = false
        apartLater = false
        // spostare dentro si chiede anche da chiusa
        if (ask !is VaultAsk.MoveIn) ask = null
        pictures.clear()
        places = null
        seen = null
    }

    fun explain(e: Exception): UiText = if (e is VaultException) UiText(when (e.problem) {
        VaultProblem.CLOSED -> R.string.vault_items_closed
        VaultProblem.CHANGING -> R.string.vault_items_changing
        VaultProblem.FULL -> R.string.common_no_space_on_phone
        VaultProblem.GONE -> R.string.common_file_gone
        VaultProblem.DAMAGED -> R.string.vault_items_unreadable
        else -> R.string.library_read_write_failed
    }) else model.explain(e)

    // ---------------------------------------------------------------- elenco

    fun enter(id: String?) {
        folder = id
    }

    fun search(text: String) {
        query = text
        searching?.cancel()
        if (text.isBlank()) {
            found = null
            return
        }
        val x = vault.open ?: return
        val ids = documents.orEmpty().filter { it.trashed == null }.map { it.id }
        searching = model.viewModelScope.launch {
            delay(200)
            found = withContext(Dispatchers.IO) {
                val d = of(x)
                ids.filterTo(HashSet()) { id ->
                    ensureActive()
                    runCatching { d.matches(id, text) }.getOrDefault(false)
                }
            }
        }
    }

    fun postponeCode() {
        codeLater = true
        model.say(UiText(R.string.vault_items_later_done))
    }

    /** Una modifica breve, che finisce anche se intanto la cassaforte si chiude. */
    fun change(done: UiText? = null, block: (VaultDocuments) -> Unit): Job = model.viewModelScope.launch {
        try {
            vault.using { x, _ -> block(of(x)) }
            done?.let(model::say)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            model.say(explain(e))
        }
    }

    /** Un documento da nascondere negli screenshot quando è aperto, o non più. */
    fun cover(d: VaultSummary, on: Boolean) = change(if (on) UiText(R.string.vault_shots_file_done) else null) { it.cover(d.id, on) }

    suspend fun picture(d: VaultSummary): Bitmap? {
        val x = vault.open ?: return null
        val path = d.path?.takeIf { !d.covered } ?: return null
        return pictures.of(x, d) { content(x, d.id, path) }.takeIf { vault.open === x }
    }

    // ---------------------------------------------------------------- aprire

    private fun content(x: OpenVault, item: String, path: String): VaultContent? =
        runCatching { x.store.item(item)[path] }.getOrNull()?.let { VaultContent(x.store, item, it, x.keys.level, places) }

    private fun entry(id: String, file: String, title: String) = ManifestItem(id, file, title, JsonObject())

    /** Un documento dell'elenco; [around] quelli che si vedono con lui. */
    fun open(d: VaultSummary, around: List<VaultSummary>) = read { x ->
        if (d.path == null) {
            if (d.kind.isEmpty()) model.say(UiText(R.string.vault_items_unreadable)) else page = withContext(Dispatchers.IO) { pageOf(x, d.id) }
            return@read
        }
        val own = content(x, d.id, d.path) ?: throw VaultException(VaultProblem.GONE)
        val kind = withContext(Dispatchers.IO) { of(x).kind(d.id, d.path) }
        // sfogliando da uno che si può fotografare non si arriva a uno nascosto: passando dall'uno all'altro si vedrebbe
        val others = around.filter { (vault.covered || it.covered == d.covered) && it.folder == d.folder && it.path != null && it.trashed == null }.mapNotNull { o ->
            val k = if (o.id == d.id) kind else FileTypes.of(o.title)?.kind ?: return@mapNotNull null
            if (k.media && kind.media || k == FileKind.AUDIO && kind == FileKind.AUDIO) content(x, o.id, o.path!!)?.let { Triple(entry(o.id, o.path, o.title), it, k) } else null
        }
        show(x, d.id, entry(d.id, d.path, d.title), own, kind, others)
    }

    /** Dà [d] a un'altra app, o con [open] glielo fa aprire. */
    fun give(d: VaultSummary, open: Boolean) {
        val x = vault.open ?: return
        if (d.path == null) transfers.shareWhole(d.id) else content(x, d.id, d.path)?.let { transfers.share(it, d.title, "", open) }
    }

    /** Un allegato di [p]. */
    fun open(p: VaultPage, a: ManifestItem) = read { x ->
        val own = p.content(a.file) ?: throw VaultException(VaultProblem.GONE)
        val kind = p.kinds[a.id] ?: FileKind.OTHER
        val others = p.manifest.attachments.filter { it.folder == a.folder }.mapNotNull { o ->
            val k = p.kinds[o.id] ?: return@mapNotNull null
            if (k.media && kind.media || k == FileKind.AUDIO && kind == FileKind.AUDIO) p.content(o.file)?.let { Triple(o, it, k) } else null
        }
        show(x, p.id, a, own, kind, others)
    }

    private fun pageOf(x: OpenVault, id: String): VaultPage {
        val d = of(x)
        val m = d.manifest(id)
        val item = x.store.item(id)
        val images = item.entries.map { it.path }.filter { it.startsWith("${Library.CONTENT}/images/") }.mapTo(HashSet()) { it.substringAfterLast('/') }
        val text = "${Library.CONTENT}/${CasadocFormat.TEXT}".takeIf { item[it] != null }?.let { String(d.read(id, it, CasadocFormat.MAX_STORED_BYTES)) }
        val kinds = m.attachments.associate { a -> a.id to runCatching { d.kind(id, "${Library.CONTENT}/${a.file}", a.type) }.getOrDefault(FileKind.OTHER) }
        return VaultPage(id, m, text, images, kinds) { path -> content(x, id, "${Library.CONTENT}/$path") }
    }

    private suspend fun show(x: OpenVault, item: String, entry: ManifestItem, content: Content, kind: FileKind, around: List<Triple<ManifestItem, Content, FileKind>>) {
        if (kind == FileKind.PDF && withContext(Dispatchers.IO) { locked(content) }) return copying(x) { unlock(x, item, entry, content, null) }
        if (vault.open === x) views += VaultView(item, entry, content, kind, around)
    }

    // Android dice così che vuole la password
    private fun locked(content: Content) = try {
        PdfPages(content, app).close()
        false
    } catch (e: SecurityException) {
        true
    } catch (e: IOException) {
        // rovinato: lo dice il visore
        false
    }

    /** In Massima una copia in chiaro si chiede sempre. */
    private fun copying(x: OpenVault, then: () -> Unit) {
        if (x.keys.level == VaultLevel.MAXIMUM) ask = VaultAsk.Copy(then) else then()
    }

    /** Un PDF con la password: Android non lo apre, se ne guarda una copia decifrata che sta insieme alle altre. */
    private fun unlock(x: OpenVault, item: String, entry: ManifestItem, content: Content, password: String?) {
        if (password == null) {
            ask = VaultAsk.Password(entry.title, false) { unlock(x, item, entry, content, it) }
            return
        }
        read {
            val copy = try {
                withContext(Dispatchers.IO) {
                    vault.copies.of(content, agreed = true).use { sealed ->
                        vault.copies.make(content.name) { target -> PdfTools.read(PdfSource(sealed.file, password), target, sealed.file.parentFile!!, Progress()) }
                    }
                }
            } catch (e: PdfPasswordException) {
                ask = VaultAsk.Password(entry.title, true) { unlock(x, item, entry, content, it) }
                return@read
            }
            if (vault.open === x) views += VaultView(item, entry, CopyContent(content.name, copy.file), FileKind.PDF, emptyList(), copy) else copy.close()
        }
    }

    /** Un file dentro il file che si guarda (di un archivio, di un'email): [write] lo tira fuori, in una copia che si toglie chiudendolo. */
    fun openInner(from: VaultView, name: String, write: (File) -> Unit) {
        val x = vault.open ?: return
        val clean = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { net.maxeo.casadoc.l10n.tr(R.string.common_file) }
        copying(x) {
            read {
                val copy = withContext(Dispatchers.IO) { vault.copies.make(clean, write) }
                val content = CopyContent(clean, copy.file)
                val kind = withContext(Dispatchers.IO) { FileTypes.kindOf(content.stream().use { s -> ByteArray(FileTypes.HEAD).let { b -> b.copyOf(maxOf(0, s.read(b))) } }, clean) }
                if (vault.open === x) views += VaultView(from.item, entry(copy.file.path, clean, clean), content, kind, emptyList(), copy) else copy.close()
            }
        }
    }

    // una lettura che, se la cassaforte si chiude, finisce nel niente
    private fun read(block: suspend (OpenVault) -> Unit): Job = model.viewModelScope.launch {
        val x = vault.open ?: return@launch
        try {
            block(x)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (vault.open === x) model.say(explain(e))
        }
    }

    fun close(v: VaultView) {
        views.remove(v)
        v.copy?.close()
        // il punto a cui si era si scrive con calma; chiudendo la cassaforte ci pensa [closed]
        places?.let { p -> model.viewModelScope.launch(Dispatchers.IO) { p.flush() } }
    }

    fun closePage() {
        // chi ascolta una registrazione la sente finché resta lì
        if (app.player.state.value.key?.startsWith("vault/") == true) app.player.stop()
        page = null
    }

    // ---------------------------------------------------------------- scrivere

    fun createNote(title: String) = create { d -> d.createNote(title, folder) }
    fun createText(name: String) = create { d -> d.createFile(name, folder) }

    private fun create(block: (VaultDocuments) -> String) = model.viewModelScope.launch {
        try {
            val id = vault.using { x, _ -> block(of(x)) }
            edit(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            model.say(explain(e))
        }
    }

    /** Modifica un appunto o un testo; per il resto dice come si fa. */
    fun edit(id: String) = read { x ->
        val d = of(x)
        if (!withContext(Dispatchers.IO) { d.canEdit(id) }) {
            ask = VaultAsk.Outside(id)
            return@read
        }
        val title = documents?.firstOrNull { it.id == id }?.title ?: withContext(Dispatchers.IO) { d.list().firstOrNull { it.id == id }?.title }.orEmpty()
        val e = withContext(Dispatchers.IO) { 
            val images = x.store.item(id).entries.map { it.path }.filter { it.startsWith("${Library.CONTENT}/images/") }.map { it.substringAfterLast('/') }.filterTo(HashSet(), CasadocFormat::validImageName)
            VaultEditor(id, title, d, app.settings.markdownCode, images, { name -> content(x, id, "${Library.CONTENT}/images/$name") }, ::changed)
        }
        if (vault.open === x) editor = e
    }

    // dalla prima lettera non salvata le chiavi restano: se la cassaforte si chiude, si azzerano solo quando il testo è scritto
    private fun changed(e: VaultEditor) {
        if (pending?.waiting == true) return
        val p = Pending()
        pending = p
        // di tutta l'app: se la schermata sparisce si salva lo stesso
        app.scope.launch { write(e, p) }
    }

    private suspend fun write(e: VaultEditor, p: Pending? = null): Boolean {
        var text = e.live.text
        return try {
            vault.using { _, _ ->
                withContext(Dispatchers.Main) {
                    while (p != null) {
                        text = e.live.text
                        if (withTimeoutOrNull(PAUSE) { p.now.await() } != null || e.live.text == text) break
                    }
                    p?.waiting = false
                    text = e.live.text
                }
                e.save()
            }
            if (e.live.text == text) e.saving = VaultEditor.Saving.SAVED
            true
        } catch (x: CancellationException) {
            throw x
        } catch (x: Exception) {
            p?.waiting = false
            e.saving = VaultEditor.Saving.FAILED
            // chiusa: il testo non si vede più, e si riprova quando si riapre
            if (editor !== e) lost = runCatching { e.unsaved() }.getOrNull()
            model.say(if (editor === e) explain(x) else UiText(R.string.document_not_saved))
            false
        }
    }

    /** Uscendo dall'app si chiedono anche le ultime lettere, prima che la cassaforte si chiuda. */
    fun flush() {
        val e = editor ?: return
        model.viewModelScope.launch {
            e.live.latest()
            if (editor === e) write(e)
        }
    }

    fun finishEditing() {
        val e = editor ?: return
        model.viewModelScope.launch {
            e.live.latest()
            // non salvato: si resta qui, col testo sotto gli occhi
            if (editor !== e || !write(e)) return@launch
            e.live.close()
            editor = null
            val x = vault.open ?: return@launch
            if (page?.id == e.item) read { page = withContext(Dispatchers.IO) { pageOf(x, e.item) } }
            // il file che si guardava è quello di prima
            views.filter { it.item == e.item && it.copy == null }.forEach { v ->
                val path = (v.content as? VaultContent)?.path ?: return@forEach
                val fresh = content(x, e.item, path) ?: return@forEach
                views[views.indexOf(v)] = VaultView(v.item, v.entry, fresh, v.kind, emptyList())
            }
        }
    }

    /** Dentro ci sono documenti di cui dire qualcosa: rovinati, spariti, riportati indietro. */
    val warns get() = vault.returns.unread > 0 || report?.let { it.damaged.isNotEmpty() || it.missing.isNotEmpty() || it.older.isNotEmpty() || it.foldersLost } == true

    /** I documenti da togliere o dare fuori, anche quelli dentro le cartelle scelte. */
    fun under(ids: Collection<String>, chosen: Collection<String>): List<String> {
        val inside = chosen.flatMap { f -> folders.under(f).map { it.id } }.toSet()
        return documents.orEmpty().filter { it.trashed == null && (it.id in ids || it.folder in inside) }.map { it.id }
    }

    private companion object {
        const val PAUSE = 800L
    }
}
