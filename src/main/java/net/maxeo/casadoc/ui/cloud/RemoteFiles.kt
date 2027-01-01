package net.maxeo.casadoc.ui.cloud

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.Arrival
import net.maxeo.casadoc.cloud.MAX_LISTED
import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteFeature
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteSpace
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.RemoteTexts
import net.maxeo.casadoc.cloud.RemoteThumbnailSession
import net.maxeo.casadoc.cloud.RemoteTransfer
import net.maxeo.casadoc.cloud.Remotes
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.files.Failure
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Outcome
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.InnerFile
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.Clipboard
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.ui.files.PasteMode
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.ui.files.Place
import net.maxeo.casadoc.ui.files.RemotePick
import net.maxeo.casadoc.ui.files.Step
import java.io.File
import java.util.UUID

/** I collegamenti in «Telefono»: la cartella che si guarda, che cosa ci si fa, e il modulo per aggiungerne. */
class RemoteFiles(private val app: CasadocApp, private val scope: CoroutineScope, private val operations: FileOperations, private val scan: (Collection<File>) -> Unit, private val viewer: Viewer?) {
    private val remotes: Remotes get() = app.remotes
    private val jobs get() = app.files
    val list get() = remotes.list

    /** Quello che c'è nella cartella; la riga di ogni voce la dà [shown]. */
    private var all: List<Pair<RemoteEntry, FileEntry>> = emptyList()
    private var byPath: Map<String, RemoteEntry> = emptyMap()

    /** I posti condivisi che si raggiungono da qui: hanno un riquadro loro in cima. */
    var shared by mutableStateOf<List<String>>(emptyList())
        private set

    /** Che cosa si cerca nella cartella; null se non si sta cercando. */
    var query by mutableStateOf<String?>(null)
    var form by mutableStateOf<RemoteForm?>(null)
        private set
    var features by mutableStateOf<Set<RemoteFeature>>(emptySet())
        private set

    /** Quanto spazio c'è, se il servizio lo dice; si vede nella sua cima. */
    var space by mutableStateOf<RemoteSpace?>(null)
        private set

    /** La cartella non si apre perché non va bene il collegamento, e non la connessione: lo si può modificare. */
    var refused by mutableStateOf(false)
        private set

    fun read() {
        if (list.value == null) remotes.load()
    }

    fun moved(to: Place) {
        query = null
        refused = false
        all = emptyList()
        byPath = emptyMap()
        shared = emptyList()
        if (to is Place.Connect) form = RemoteForm(app, scope, viewer, to.id?.let(remotes::find)) else {
            form?.stop()
            form = null
        }
        if (to !is Place.Remote || to.steps.size > 1) space = null
    }

    // ---------------------------------------------------------------- la cartella

    /** Legge la cartella di [p]; a ogni pezzo chiama [arrived], vero se ne mancano altri. */
    suspend fun load(p: Place.Remote, arrived: (Boolean) -> Unit) {
        refused = false
        val hold = withContext(Dispatchers.IO) { remotes.hold(p.account) }
        try {
            val store = hold.store
            features = store.features
            val found = ArrayList<Pair<RemoteEntry, FileEntry>>()
            var next: String? = null
            do {
                val before = next
                val page = runInterruptible(Dispatchers.IO) { store.list(wayOf(p, store).last(), before) }
                next = page.next?.takeIf { it != before }
                if (before == null) shared = page.shared.map { it.name }
                page.entries.mapTo(found) { it to rowOf(p.account, it) }
                if (found.size > MAX_LISTED) throw RemoteException(RemoteProblem.BROKEN, "elenco che non finisce")
                // un elenco lungo si vede dal primo pezzo, ma non si rimette in ordine a ognuno
                if (before == null && next != null) show(found, true, arrived)
            } while (next != null)
            show(found, false, arrived)
            if (p.steps.size == 1 && RemoteFeature.SPACE in store.features && space == null) space = try {
                runInterruptible(Dispatchers.IO) { store.space() }
            } catch (e: RemoteException) {
                // non serve per lavorare
                null
            }
        } finally {
            hold.close()
        }
    }

    // la cima la sa solo il servizio, una volta collegato
    private fun wayOf(p: Place.Remote, store: RemoteStore) = p.steps.map { it.id.ifEmpty { store.root } }

    private fun show(found: List<Pair<RemoteEntry, FileEntry>>, more: Boolean, arrived: (Boolean) -> Unit) {
        all = found.toList()
        byPath = all.associate { it.second.path to it.first }
        arrived(more)
    }

    // il percorso serve solo a distinguere le righe: due voci possono avere lo stesso nome
    private fun rowOf(account: String, e: RemoteEntry) =
        FileEntry(File("/remote/$account/${Uri.encode(e.id)}/${e.name.replace('/', '∕')}"), e.folder, e.size ?: FileEntry.UNKNOWN, e.modified ?: 0)

    fun shown(order: SortOrder): List<FileEntry> {
        val words = query.orEmpty().trim()
        return FileList.sort(all.map { it.second }.filter { words.isEmpty() || it.name.contains(words, ignoreCase = true) }, order)
    }

    /** La voce di una riga, se è ancora nella cartella. */
    fun entryOf(row: FileEntry): RemoteEntry? = byPath[row.path]

    /** Le anteprime per le righe di [p]: una serie nuova per ogni cartella. */
    fun previews(p: Place.Remote) = RemotePreviews(this, p.account, RemoteThumbnailSession(remotes.thumbnails, p.account, RemotePreviews.SIDE) { block -> remotes.use(p.account) { block(it) } })

    fun entriesOf(paths: Set<String>) = all.filter { it.second.path in paths }.map { it.first }

    fun explain(e: Exception): UiText {
        refused = e is RemoteException && e.problem in setOf(RemoteProblem.AUTH, RemoteProblem.CERTIFICATE) || e is FileProblem
        return if (e is RemoteException && e.problem == RemoteProblem.CERTIFICATE && e.fingerprint != null) UiText(R.string.cloud_server_changed) else FileJobs.explain(e)
    }

    // ---------------------------------------------------------------- aprire

    private var opening: Job? = null

    /** Un file: un video o un audio lungo si legge mentre va, il resto si scarica e si apre col suo visore. */
    fun open(model: AppViewModel, place: Place.Remote, row: FileEntry) {
        val e = all.firstOrNull { it.second.path == row.path }?.first ?: return
        if (opening?.isActive == true) return
        val kind = FileTypes.of(e.name)?.kind
        if ((kind == FileKind.VIDEO || kind == FileKind.AUDIO) && RemoteFeature.RANGE in features && (e.size ?: 0) > STREAMED) {
            val file = remotes.stream(place.account, e)
            model.inner += InnerFile(ShareOptions.inner(file), model.itemOf(file), kind)
            return
        }
        opening = model.runWork(UiText(R.string.library_opening_named, e.name.take(60)), patient = true) { progress ->
            val (folder, got) = progress.interruptible { remotes.use(place.account) { wayOf(place, it).last() to remotes.cache.fetch(place.account, it, e, progress) } }
            withContext(Dispatchers.Main) {
                model.openFile(got.file) { k -> if (model.editing.canEdit(got.file.name, "", k)) EditTarget.Remote(place.account, folder, got.entry, got.file.path) else null }.join()
            }
            null
        }
    }

    // ---------------------------------------------------------------- copiare, spostare, caricare

    fun transfer(c: Clipboard, to: Place) {
        val move = c.mode == PasteMode.MOVE
        val count = c.files.size
        val label = if (count == 1) UiText(if (move) R.string.files_job_moving_named else R.string.files_job_copying_named, c.files[0].name.take(40))
        else UiText.plural(if (move) R.plurals.files_job_moving_many else R.plurals.files_job_copying_many, count, count)
        jobs.start(label) { progress ->
            carry(to, progress, count > 1) { transfer, arrival ->
                if (c.from == null) transfer.upload(c.files, arrival as Arrival.Remote, move)
                else remotes.use(c.from.account) { transfer.fetch(it, c.from.entries, arrival, move) }
            }.let { o -> Notice(FileJobs.summary(o, if (move) R.plurals.files_items_moved else R.plurals.files_items_copied), (to as? Place.Folder)?.let { p -> o.changed.firstOrNull { it.parentFile == p.file } }) }
        }
    }

    private fun carry(to: Place, progress: Progress, many: Boolean, block: (RemoteTransfer, Arrival) -> Outcome): Outcome {
        val transfer = RemoteTransfer(operations, app.remoteWork(), progress) { jobs.ask(it, many || it.folders) }
        try {
            if (to is Place.Folder) return block(transfer, Arrival.Phone(to.file))
            to as Place.Remote
            return remotes.use(to.account) { store -> block(transfer, Arrival.Remote(store, wayOf(to, store), to.steps.last().name)) }
        } finally {
            scan(transfer.outcome.changed)
        }
    }

    /** Carica i file scelti, che possono venire anche da un'altra app. */
    fun upload(uris: List<Uri>, to: Place.Remote) {
        if (uris.isEmpty()) return
        jobs.start(UiText.plural(R.plurals.cloud_job_uploading, uris.size, uris.size)) { progress ->
            val work = File(app.remoteWork(), UUID.randomUUID().toString())
            try {
                val files = uris.mapIndexed { i, uri -> fileOf(uri) ?: copyOf(uri, File(work, "$i"), progress) }
                Notice(FileJobs.summary(carry(to, progress, files.size > 1) { transfer, arrival -> transfer.upload(files, arrival as Arrival.Remote, false) }, R.plurals.cloud_items_uploaded))
            } finally {
                work.deleteRecursively()
            }
        }
    }

    /** Il nostro selettore dà file del telefono: si leggono dove sono. */
    private fun fileOf(uri: Uri): File? = uri.takeIf { it.authority == "${app.packageName}.files" }?.pathSegments?.takeIf { it.firstOrNull() == "storage" }?.let { File("/" + it.joinToString("/")) }?.takeIf { it.isFile }

    private fun copyOf(uri: Uri, folder: File, progress: Progress): File {
        val name = runCatching { app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: tr(R.string.common_file)
        folder.mkdirs()
        val file = File(folder, FileNames.clean(name))
        val input = try {
            app.contentResolver.openInputStream(uri)
        } catch (e: SecurityException) {
            null
        } ?: throw FileProblem(UiText(R.string.common_file_gone))
        input.use { source ->
            file.outputStream().use { out ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    progress.step(0, 0, name)
                    val n = source.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
        }
        return file
    }

    // ---------------------------------------------------------------- cambiare di là

    private fun change(p: Place.Remote, label: UiText, block: (RemoteStore, Progress) -> Notice?) =
        jobs.start(label) { progress -> progress.interruptible { remotes.use(p.account) { block(it, progress) } } }

    fun newFolder(p: Place.Remote, name: String) {
        FileNames.problem(name)?.let { return jobs.say(it) }
        change(p, UiText(R.string.common_new_folder)) { store, _ ->
            taken(name) { store.createFolder(wayOf(p, store).last(), name) }
            null
        }
    }

    fun rename(p: Place.Remote, e: RemoteEntry, name: String) {
        if (name == e.name) return
        FileNames.problem(name)?.let { return jobs.say(it) }
        change(p, UiText(R.string.cloud_job_renaming, e.name.take(40))) { store, _ ->
            taken(name) { store.rename(e, name) }
            null
        }
    }

    private fun taken(name: String, block: () -> Unit) = try {
        block()
    } catch (e: RemoteException) {
        throw if (e.problem == RemoteProblem.EXISTS) FileProblem(UiText(R.string.files_name_taken, name)) else e
    }

    /** Elimina di là: nel cestino del servizio se ne ha uno, se no per sempre. L'ha già confermato chi usa l'app. */
    fun delete(p: Place.Remote, entries: List<RemoteEntry>) = change(p, if (entries.size == 1) UiText(R.string.files_job_deleting_named, entries[0].name.take(40)) else UiText.plural(R.plurals.files_job_deleting_many, entries.size, entries.size)) { store, progress ->
        val o = Outcome()
        for ((i, e) in entries.withIndex()) {
            try {
                progress.step(i.toLong(), if (entries.size > 1) entries.size.toLong() else 0, e.name)
                store.delete(e)
                o.done++
            } catch (x: java.util.concurrent.CancellationException) {
                o.cancelled = true
                break
            } catch (x: RemoteException) {
                if (x.problem == RemoteProblem.NOT_FOUND) o.done++ else o.failures += Failure(e.name, RemoteTexts.of(x))
                if (x.problem in setOf(RemoteProblem.OFFLINE, RemoteProblem.AUTH)) break
            }
        }
        Notice(FileJobs.summary(o, if (RemoteFeature.TRASH in store.features) R.plurals.cloud_items_trashed else R.plurals.cloud_items_deleted))
    }

    // ---------------------------------------------------------------- i collegamenti

    fun renameAccount(id: String, name: String) = quietly { remotes.rename(id, name) }

    fun removeAccount(id: String) = quietly { remotes.remove(id) }

    private fun quietly(block: () -> Unit) {
        app.scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Exception) {
                ensureActive()
                jobs.say(FileJobs.explain(e))
            }
        }
    }

    fun pickOf(p: Place.Remote, paths: Set<String>) = RemotePick(p.account, entriesOf(paths))

    /** La cima di un collegamento. */
    fun top(id: String, name: String) = Place.Remote(id, listOf(Step("", name)))

    companion object {
        /** Sotto questa misura un video si scarica in un attimo, e così si può anche condividere. */
        const val STREAMED = 20L * 1024 * 1024
    }
}
