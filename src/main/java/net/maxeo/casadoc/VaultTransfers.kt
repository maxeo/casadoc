package net.maxeo.casadoc

import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.CopyContent
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.CasadocWriter
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.vault.OpenVault
import net.maxeo.casadoc.vault.SealedSource
import net.maxeo.casadoc.vault.VaultContent
import net.maxeo.casadoc.vault.VaultDocuments
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultMoves
import net.maxeo.casadoc.vault.VaultProblem
import net.maxeo.casadoc.vault.VaultShares

/** Quello che entra ed esce dalla cassaforte. I lavori cominciati da aperta finiscono anche se si chiude, e com'è andata si dice al ritorno, senza nomi. */
class VaultTransfers(private val model: AppViewModel, private val items: VaultItems) {
    private val app = model.app
    private val vault = app.vault
    private val library = app.library

    private val _notices = Channel<Notice>(Channel.BUFFERED)

    /** Com'è andata uno spostamento, con «Annulla». */
    val notices = _notices.receiveAsFlow()

    // ---------------------------------------------------------------- dentro

    /** Che cosa di [ids] non si può spostare adesso: lo si sta registrando, modificando o montando. */
    private fun busy(ids: Set<String>): Boolean {
        val working = model.inHand() + listOfNotNull(app.recordings.state.value?.document) + model.photoEditor.unfinishedIn() + model.soundEditor.unfinishedIn()
        return working.any { it in ids }
    }

    /** Chiede di spostare in cassaforte; se è chiusa la si apre dopo aver detto di sì. */
    fun askMoveIn(documents: Set<String>, folders: List<String>) {
        val all = documents + model.documentsIn(folders.toSet())
        if (busy(all)) model.say(UiText(R.string.vault_items_busy)) else items.ask = VaultAsk.MoveIn(all.toList(), folders, WindowDrafts.unknownIn(app, WindowDrafts.PAGES), WindowDrafts.unknownIn(app, WindowDrafts.COLLAGE))
    }

    fun moveIn(ask: VaultAsk.MoveIn) = model.vault.ensureOpen {
        model.viewModelScope.launch {
            // intanto si è passati dall'apertura
            if (busy(ask.documents.toSet())) return@launch model.say(UiText(R.string.vault_items_busy))
            // chi lo sta suonando smette: il file sta per sparire
            app.player.state.value.key?.let { k -> if (ask.documents.any(k::startsWith)) app.player.stop() }
            app.fileAudio.state.value.content?.file?.let { f -> if (library.ownerOf(f) in ask.documents) app.fileAudio.close() }
            val before = withContext(Dispatchers.IO) { ask.documents.associateWith { runCatching { library.folderOf(it) }.getOrNull() } }
            val tree = withContext(Dispatchers.IO) { library.folders() }
            val moved = ArrayList<Pair<String, String?>>()
            run(ask.documents) { x, moves, places, id, progress ->
                val into = places.getOrPut(before[id]) { inside(VaultDocuments(x.store, library), tree, ask.folders, before[id]) }
                moved += moves.moveIn(x.store, id, into, progress) to before[id]
            }?.let { problem -> model.say(problem) }
            // le cartelle vuote se ne vanno, e se si annulla tornano
            val gone = if (moved.size < ask.documents.size) emptyList() else withContext(Dispatchers.IO) { removeFolders(ask.folders) }
            app.changed()
            app.widgets.refresh()
            if (moved.isEmpty() && gone.isEmpty()) return@launch
            val text = if (moved.size < ask.documents.size) UiText(R.string.vault_items_moved_some, moved.size, ask.documents.size) else UiText.plural(R.plurals.vault_items_moved_in, maxOf(1, moved.size), maxOf(1, moved.size))
            _notices.send(Notice(text, undo = { undo(moved, gone) }))
        }
    }

    // la cartella della cassaforte che corrisponde a [folder] della libreria, se è una di quelle spostate: si rifà la strada da lì in giù
    private fun inside(d: VaultDocuments, tree: FolderTree, chosen: List<String>, folder: String?): String? {
        val way = tree.way(folder).dropWhile { it.id !in chosen }
        return way.fold(null as String?) { parent, f -> d.store.folders().inside(parent).firstOrNull { it.name.equals(f.name, ignoreCase = true) }?.id ?: d.createFolder(f.name, parent) }
    }

    private fun removeFolders(chosen: List<String>): List<LibraryFolder> = library.atomically {
        val tree = library.readFolders()
        val gone = chosen.flatMap(tree::under).distinctBy { it.id }
        val ids = gone.map { it.id }.toSet()
        // intanto ci è finito qualcos'altro: la cartella resta
        if (gone.isEmpty() || library.list().any { it.folder in ids }) emptyList() else gone.also { library.writeFolders(tree.all.filter { it.id !in ids }) }
    }

    private fun undo(moved: List<Pair<String, String?>>, folders: List<LibraryFolder>) = model.vault.ensureOpen {
        model.viewModelScope.launch {
            withContext(Dispatchers.IO) {
                library.atomically {
                    val tree = library.readFolders()
                    if (folders.any { tree[it.id] == null }) library.writeFolders(tree.all + folders.filter { tree[it.id] == null })
                }
            }
            val home = moved.toMap()
            var out = 0
            val problem = run(moved.map { it.first }) { x, moves, _, id, progress ->
                moves.moveOut(x.store, id, home[id], progress)
                out++
            }
            app.changed()
            app.widgets.refresh()
            tell(problem, out, moved.size)
        }
    }

    private fun tell(problem: UiText?, done: Int, all: Int) = model.say(problem ?: if (done < all) UiText(R.string.vault_items_moved_some, done, all) else UiText.plural(R.plurals.vault_items_taken_out, done, done))

    /**
     * Uno alla volta: quelli finiti restano finiti, e «Annulla» ferma gli altri. Dà perché ci si è fermati. Tutti insieme in un solo `using`: se
     * la cassaforte si chiude a metà si finisce lo stesso.
     */
    private suspend fun run(ids: List<String>, one: (OpenVault, VaultMoves, HashMap<String?, String?>, String, Progress) -> Unit): UiText? {
        var problem: UiText? = null
        try {
            vault.using { x, moves ->
                val places = HashMap<String?, String?>()
                for ((i, id) in ids.withIndex()) {
                    val job = withContext(Dispatchers.Main) {
                        model.runWork(UiText(R.string.vault_items_moving, i + 1, ids.size)) { progress ->
                            try {
                                one(x, moves, places, id, progress)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                problem = items.explain(e)
                            }
                            null
                        }
                    }
                    job.join()
                    if (job.isCancelled || problem != null) break
                }
            }
        } catch (e: VaultException) {
            problem = items.explain(e)
        }
        return problem
    }

    // ---------------------------------------------------------------- fuori

    fun takeOut(ask: VaultAsk.TakeOut) = model.viewModelScope.launch {
        val ids = items.under(ask.documents, ask.folders)
        for (v in items.views.filter { it.item in ids }) items.close(v)
        if (items.page?.id in ids) items.closePage()
        val folderOf = items.documents.orEmpty().associate { it.id to it.folder }
        val tree = items.folders
        var out = 0
        val problem = run(ids) { x, moves, places, id, progress ->
            val into = places.getOrPut(folderOf[id]) {
                tree.way(folderOf[id]).dropWhile { it.id !in ask.folders }.fold(null as String?) { parent, f ->
                    library.folders().inside(parent).firstOrNull { it.name.equals(f.name, ignoreCase = true) }?.id ?: library.createFolder(f.name, parent)
                }
            }
            moves.moveOut(x.store, id, into, progress)
            out++
        }
        if (problem == null && out == ids.size && ask.folders.isNotEmpty()) items.change { d -> ask.folders.forEach { if (d.under(it).isEmpty()) d.deleteFolder(it) } }
        app.changed()
        if (ids.isNotEmpty()) tell(problem, out, ids.size)
    }

    // ---------------------------------------------------------------- dal telefono

    /** Una copia cifrata di quello che si sceglie: l'originale non è nostro, e resta dov'era. */
    fun add(uris: List<Uri>) = model.viewModelScope.launch {
        val folder = items.folder
        var added = 0
        var problem: UiText? = null
        try {
            vault.using { x, _ ->
                val d = VaultDocuments(x.store, library)
                val job = withContext(Dispatchers.Main) {
                    model.runWork(UiText(R.string.vault_items_adding)) { progress ->
                        try {
                            for (uri in uris) {
                                if (VaultShares.isOurs(app, uri)) throw VaultException(VaultProblem.GONE)
                                val (name, size) = model.describe(uri)
                                d.createFile(name, folder, { path -> SealedSource(path, size, System.currentTimeMillis()) { app.contentResolver.openInputStream(uri) ?: throw VaultException(VaultProblem.GONE) } }, progress)
                                added++
                                app.recents.forget(uri, name)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            problem = items.explain(e)
                        }
                        null
                    }
                }
                job.join()
            }
        } catch (e: VaultException) {
            problem = items.explain(e)
        }
        problem?.let(model::say)
        if (added > 0) model.say(UiText.plural(R.plurals.vault_items_added, added, added))
    }

    // ---------------------------------------------------------------- altre app

    /** Dà un file a un'altra app, che lo legge decifrato mentre lo apre; con [open] lo mostra soltanto. */
    fun share(content: Content, name: String, type: String, open: Boolean = false) = warned(whole = false) {
        model.viewModelScope.launch {
            val mime = type.ifEmpty { FileTypes.mimeOf(name) ?: "application/octet-stream" }
            send(content, name, mime, open)
        }
    }

    /** Un casadoc intero è un archivio: se ne fa uno, in chiaro, che vive finché la cassaforte è aperta. */
    fun shareWhole(id: String) = warned(whole = true) {
        model.viewModelScope.launch {
            try {
                val x = vault.open ?: return@launch
                val title = items.documents?.firstOrNull { it.id == id }?.title.orEmpty()
                val copy = vault.using { open, _ ->
                    vault.copies.make("a" + CasadocFormat.EXTENSION) { target ->
                        val folder = File(target.parentFile, Library.CONTENT)
                        for (e in open.store.item(id).entries) if (!e.derived && e.path.startsWith("${Library.CONTENT}/")) {
                            val f = File(target.parentFile, e.path)
                            f.parentFile!!.mkdirs()
                            open.store.stream(id, e.path).use { from -> f.outputStream().use { from.copyTo(it, 1 shl 16) } }
                        }
                        CasadocWriter.write(folder, target)
                        folder.deleteRecursively()
                    }
                }
                copy.use {
                    val name = Library.fileName(title, CasadocFormat.EXTENSION)
                    if (vault.open === x) send(CopyContent(name, it.file), name, CasadocFormat.MIME, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                model.say(items.explain(e))
            }
        }
    }

    private fun warned(whole: Boolean, then: () -> Unit) {
        val maximum = vault.state?.level == VaultLevel.MAXIMUM
        if (maximum || whole) items.ask = VaultAsk.Share(whole, maximum, then) else then()
    }

    // uscendo da qui la cassaforte si chiude: all'altra app resta quel file solo, con la sua chiave, finché ha finito di leggerlo
    private suspend fun send(content: Content, name: String, mime: String, open: Boolean) {
        val x = vault.open ?: return
        val lent = try {
            withContext(Dispatchers.IO) { if (content is VaultContent) content.lend(name) else vault.copies.lend(content as CopyContent, name) }
        } catch (e: VaultException) {
            return model.say(items.explain(e))
        }
        val uri = VaultShares.add(app, lent, mime)
        try {
            model.launch(intent(uri, mime, open))
            VaultShares.served(uri) { vault.open === x }
        } finally {
            VaultShares.end(app, uri)
        }
    }

    // senza il nome del documento: finirebbe nel registro e nella finestra di scelta di Android
    private fun intent(uri: Uri, mime: String, open: Boolean): Intent {
        val own = if (open) Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime) else Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        own.clipData = ClipData.newRawUri(null, uri)
        return Intent.createChooser(own.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(app, MainActivity::class.java), ComponentName(app.packageName, ShareOptions.OPENER)))
    }

    /** Il nome con cui [content], un allegato o un file, esce. */
    fun nameOf(v: VaultView): String = if ((v.content as? VaultContent)?.path?.startsWith("${Library.CONTENT}/") == true) Library.nameOf(v.entry) else v.content.name
}
