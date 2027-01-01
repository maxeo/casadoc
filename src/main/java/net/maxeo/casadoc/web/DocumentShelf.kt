package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.backup.fill
import net.maxeo.casadoc.edit.EditableText
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.ImportResult
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.Search
import net.maxeo.casadoc.library.TrashedEntry
import net.maxeo.casadoc.library.requireSpace
import net.maxeo.casadoc.library.select
import net.maxeo.casadoc.library.writeCasadoc
import java.io.File
import java.io.IOException

/**
 * Documenti visti dal browser: una cartella è `docs:f/<id>`, un documento `docs:i/<id>`, una sua registrazione o un suo allegato
 * `docs:a/<id>/<voce>`, che si può solo aprire e modificare, e una voce del Cestino `docs:b/<id>`. Un id vale solo se è scritto come un id e la libreria
 * dice che c'è adesso: non diventa mai un pezzo di percorso prima. La Cassaforte non sta fra questi, e qui non se ne sa niente.
 */
class DocumentShelf(
    private val library: Library,
    /** Perché adesso [ids] non si possono cambiare o togliere: sono aperti sul telefono. */
    private val held: (Set<String>) -> UiText?,
    private val changed: () -> Unit,
    /** Se una voce del Cestino è protetta dal blocco: si vede solo dal telefono, che prima chiede di sbloccare. */
    private val locked: (String) -> Boolean = { false },
    /** Se sul telefono si sta registrando in quel casadoc: finché non si ferma non se ne fanno copie. */
    private val recording: (String) -> Boolean = { false },
) : Shelf {
    override val top get() = TOP

    private fun folderId(at: String, tree: FolderTree = library.folders()): String? = if (at == TOP) null else idOf(at, "f").also { tree[it] ?: throw Missing() }

    private fun idOf(at: String, kind: String) = at.removePrefix("$TOP:$kind/").takeIf { at.startsWith("$TOP:$kind/") && ID.matches(it) } ?: throw Missing()

    private fun document(at: String): DocumentSummary = library.summaryOf(idOf(at, "i"))?.takeIf(::reachable) ?: throw Missing()

    // una copia di sicurezza importata fra i documenti resta una copia di sicurezza
    private fun reachable(d: DocumentSummary) = d.file == null || !namedBackup(d.file.name) && !isBackup(d.file)

    private fun all() = library.list().filter(::reachable)

    private fun isBackup(f: File) = try {
        f.inputStream().use { s -> ByteArray(16).let { b -> BackupHeader.isBackup(b.copyOf(maxOf(0, s.read(b)))) } }
    } catch (e: IOException) {
        true
    }

    private fun item(d: DocumentSummary) = Item("$TOP:i/${d.id}", d.title, false, d.size, d.changed, d.file ?: d.cover, document = d.file == null, montage = d.montage)

    private fun compare(a: String, b: String) = String.CASE_INSENSITIVE_ORDER.compare(a, b)

    override fun open(at: String): Opened {
        val tree = library.folders()
        val id = folderId(at, tree)
        return Opened(tree.way(id).map { "$TOP:f/${it.id}" to it.name },
            tree.inside(id).map { Item("$TOP:f/${it.id}", it.name, true, 0, 0) } + all().filter { it.folder == id }.sortedWith { a, b -> compare(a.title, b.title) }.map(::item))
    }

    override fun search(query: String, progress: Progress): Opened {
        val folders = library.folders().all.filter { Search.matches(it.name, query) }.map { Item("$TOP:f/${it.id}", it.name, true, 0, 0) }
        val found = folders + all().filter { Search.matches(it.title, query) }.map(::item)
        return Opened(emptyList(), found.take(Shelf.MAX_FOUND), found.size > Shelf.MAX_FOUND)
    }

    private fun served(d: DocumentSummary): Served = served(d.id, d.file?.name ?: Library.realName(d.title + CasadocFormat.EXTENSION), d.size, d.changed, d.file, d.kind)

    private fun served(id: String, name: String, size: Long, modified: Long, file: File?, kind: String): Served = when {
        file == null && recording(id) -> throw CasadocException(UiText(R.string.library_stop_recording_first))
        file != null -> Served(name, file.length(), modified, file, homes(id))
        kind.isEmpty() -> throw CasadocException(UiText(R.string.library_bundle_damaged))
        else -> Served(name, size, modified, library.fileIn(id, CasadocFormat.MANIFEST).parentFile!!, homes(id)) { library.writeCasadoc(id, it, null, name) }
    }

    // la sua cartella, qui o nel Cestino: la Cassaforte può prenderlo anche da lì. Il file dentro può cambiare nome, lei no
    private fun homes(id: String) = listOf(library.home(id), File(library.trash, id))

    /** Una registrazione o un allegato: di chi è, e che cos'è. */
    private class Inner(val owner: DocumentSummary, val item: ManifestItem, val file: File)

    private fun inner(at: String): Inner? {
        if (!at.startsWith("$TOP:a/")) return null
        val rest = at.removePrefix("$TOP:a/")
        val owner = document("$TOP:i/${rest.substringBefore('/')}").takeIf { it.file == null } ?: throw Missing()
        val d = library.open(owner.id)
        val item = (d.manifest.audio + d.manifest.attachments).firstOrNull { it.id == rest.substringAfter('/', "") } ?: throw Missing()
        val file = d.file(item.file)
        if (!file.isFile || namedBackup(Library.nameOf(item)) || isBackup(file)) throw Missing()
        return Inner(owner, item, file)
    }

    override fun origins(at: String) = homes((inner(at)?.owner ?: document(at)).id)

    override fun serve(at: String): Served = inner(at)?.let { served(it.owner.id, Library.nameOf(it.item), it.file.length(), it.file.lastModified(), it.file, "") } ?: served(document(at))

    override fun picture(at: String): File = inner(at)?.file ?: document(at).let { it.file ?: it.cover } ?: throw Missing()

    override fun note(at: String): Note? {
        if (inner(at) != null) return null
        val s = document(at)
        if (s.file != null) return null
        val d = library.open(s.id)
        return Note(d.manifest.title, d.text.orEmpty(), d.canEdit, (d.manifest.audio + d.manifest.attachments).mapNotNull { x ->
            val f = d.file(x.file)
            if (!f.isFile || namedBackup(Library.nameOf(x)) || isBackup(f)) null else Item("$TOP:a/${s.id}/${x.id}", Library.nameOf(x), false, f.length(), f.lastModified(), f)
        })
    }

    override fun pack(ats: List<String>): Pack {
        val (folders, documents) = split(ats)
        val chosen = library.select(documents, folders, portable = true)
        val known = all().associateBy { it.id }
        val (files, backups) = chosen.files.partition { it.id in known }
        return Pack(chosen.folders.map { Packed(it, System.currentTimeMillis(), null) } +
            files.map { p -> Packed(p.path, p.modified, served(p.id, p.name, p.size, p.modified, p.file, known.getValue(p.id).kind)) }, backups.size)
    }

    /** Le cartelle e i documenti di un elenco: se uno solo non c'è, non si fa niente. */
    private fun split(ats: List<String>): Pair<List<String>, List<String>> {
        val tree = library.folders()
        val known = all().mapTo(HashSet()) { it.id }
        val folders = ats.filter { it.startsWith("$TOP:f/") }.map { folderId(it, tree)!! }
        val documents = ats.filter { !it.startsWith("$TOP:f/") }.map { at -> idOf(at, "i").also { if (it !in known) throw Missing() } }
        return folders to documents
    }

    /** Tutto quello che c'è in [folders] e sotto, e [documents]: se sul telefono qualcosa è aperto, o c'è una copia di sicurezza, ci si ferma. */
    private fun free(folders: List<String>, documents: List<String>) {
        val tree = library.folders()
        val under = folders.flatMapTo(HashSet()) { f -> tree.under(f).map { it.id } }
        val whole = library.list()
        val inside = whole.filter { it.folder in under }.map { it.id }.toSet()
        val known = all().mapTo(HashSet()) { it.id }
        whole.firstOrNull { it.id in inside && it.id !in known }?.let { throw CasadocException(UiText(R.string.web_backup_inside, it.title)) }
        held(inside + documents)?.let { throw CasadocException(it) }
    }

    private fun named(name: String) = name.also { if (namedBackup(it) || folded(it).isEmpty()) throw CasadocException(UiText(R.string.web_name_reserved, it.take(60))) }

    override fun folder(at: String, name: String, free: Boolean): String = library.createFolder(name, folderId(at), numbered = free).let {
        changed()
        "$TOP:f/$it"
    }

    override fun rename(at: String, name: String): Done {
        val old = if (at.startsWith("$TOP:f/")) library.folders().let { tree -> folderId(at, tree)!!.also { library.renameFolder(it, name) }.let { tree[it]!!.name } } else document(at).let {
            free(emptyList(), listOf(it.id))
            library.rename(it.id, named(name))
            it.title
        }
        changed()
        return Done(1) { _, _ -> rename(at, old) }
    }

    override fun transfer(ats: List<String>, to: String, move: Boolean, progress: Progress, passage: Passage): Done {
        val tree = library.folders()
        val target = folderId(to, tree)
        val (folders, documents) = split(ats)
        if (folders.any { !tree.canMove(it, target) }) throw CasadocException(UiText(R.string.library_folder_inside_itself))
        free(folders, if (move) documents else emptyList())
        if (move) {
            val was = folders.map { it to tree[it]!!.parent } to documents.mapNotNull(library::summaryOf)
            library.moveTo(target, documents, folders)
            changed()
            return Done(ats.size) { _, _ -> back(was.first, was.second) }
        }
        // una cartella dentro un'altra scelta va con lei
        val roots = folders.filter { f -> tree.way(tree[f]?.parent).none { it.id in folders } }
        val within = library.list().groupBy { it.folder }
        val under = roots.flatMapTo(HashSet()) { f -> tree.under(f).map { it.id } }
        val alone = within.values.flatten().filter { it.id in documents && it.folder !in under }
        val total = alone.size + within.filterKeys { it in under }.values.sumOf { it.size }
        library.requireSpace(alone.sumOf { it.size } + within.filterKeys { it in under }.values.sumOf { all -> all.sumOf { it.size } })
        var done = 0
        val made = ArrayList<String>()
        fun copy(d: DocumentSummary, into: String?): String {
            progress.step(done.toLong(), total.toLong(), d.title)
            val s = served(d)
            passage.from(s.origins)
            // chiamato a libreria ferma: se l'originale c'è ancora, non è entrato in cassaforte
            fun sure() {
                passage.check()
                if (!s.origins.first().exists()) throw Missing()
            }
            done++
            return if (s.make == null) s.source.inputStream().use { library.createFile(passage.watched(it), s.name, into, ::sure) } else passage.through(WorkFiles.file("web", "casadoc")) { piece ->
                s.make.invoke(piece)
                passage.check()
                piece.inputStream().use { library.createFrom(passage.watched(it).buffered(), d.title, into, ::sure) }
            }
        }
        fun copy(folder: String, into: String?) {
            val new = library.createFolder(tree[folder]!!.name, into, numbered = true)
            if (into == target) made += "$TOP:f/$new"
            for (d in within[folder].orEmpty()) copy(d, new)
            for (f in tree.inside(folder)) copy(f.id, new)
        }
        var problem: String? = null
        try {
            alone.forEach { made += "$TOP:i/${copy(it, target)}" }
            roots.forEach { copy(it, target) }
        } catch (e: Exception) {
            // quelli già copiati restano, e si possono annullare
            if (made.isEmpty() || e !is ShownProblem) throw e
            problem = e.text.toString()
        } finally {
            changed()
        }
        return Done(if (problem == null) ats.size else made.size, problem) { p, _ -> trash(made, p) }
    }

    /** Riporta dei documenti e delle cartelle dov'erano, col nome che avevano. */
    private fun back(folders: List<Pair<String, String?>>, documents: List<DocumentSummary>): Done {
        val tree = library.folders()
        if (folders.any { tree[it.first] == null } || (folders.map { it.second } + documents.map { it.folder }).any { it != null && tree[it] == null } || documents.any { !library.has(it.id) }) throw Missing()
        free(folders.map { it.first }, documents.map { it.id })
        for ((parent, all) in folders.groupBy({ it.second }, { it.first })) library.moveTo(parent, emptyList(), all)
        for ((folder, all) in documents.groupBy { it.folder }) library.moveTo(folder, all.map { it.id })
        for (d in documents) if (d.file != null && library.file(d.id)?.name != d.file.name) library.rename(d.id, d.file.name)
        changed()
        return Done(folders.size + documents.size)
    }

    override fun trash(ats: List<String>, progress: Progress): Done {
        val (folders, documents) = split(ats)
        free(folders, documents)
        return each(documents.map { d -> { library.trash(d) } } + folders.map { f -> { library.deleteFolder(f) } }, progress) { p, _ ->
            val homes = library.trashed().filter { it.documents != null && library.trashedFolders(File(library.trash, it.id)).first.let { gone -> folders.any { f -> gone[f] != null } } }.map { it.id }
            revive(library.trashed().filter { it.id in documents || it.id in homes }.ifEmpty { throw Missing() }, p)
        }
    }

    private fun each(all: List<() -> Unit>, progress: Progress, undo: Undo): Done {
        var done = 0
        var problem: String? = null
        try {
            for (block in all) {
                progress.step(done.toLong(), all.size.toLong(), "")
                try {
                    block()
                    done++
                } catch (e: Exception) {
                    if (problem == null) problem = ((e as? ShownProblem)?.text ?: UiText(R.string.files_failed)).toString()
                }
            }
        } finally {
            changed()
        }
        return Done(done, problem, undo.takeIf { done > 0 })
    }

    private fun binned() = library.trashed().filter { e -> !e.file || !namedBackup(e.title) && library.plain(File(library.trash, e.id))?.let(::isBackup) != true }

    override fun bin(): Bin {
        val (shut, all) = binned().partition { locked(it.id) }
        return Bin(all.map { Binned("$TOP:b/${it.id}", it.title, it.documents != null, it.size, it.deleted, it.from) }, shut.isNotEmpty())
    }

    override fun restore(ats: List<String>, progress: Progress): Done {
        val known = binned().filter { !locked(it.id) }.associateBy { it.id }
        return revive(ats.map { known[idOf(it, "b")] ?: throw Missing() }, progress)
    }

    private fun revive(chosen: List<TrashedEntry>, progress: Progress): Done {
        // una cartella torna con le sue, e per rimetterla nel Cestino serve la prima
        val again = chosen.filter { it.document == null }.mapNotNull { e -> if (e.documents == null) "$TOP:i/${e.id}" else library.trashedFolders(File(library.trash, e.id)).first.inside(null).firstOrNull()?.let { "$TOP:f/${it.id}" } }
        return each(chosen.map { e -> { library.restore(e.id) } }, progress) { p, _ -> trash(again.ifEmpty { throw Missing() }, p) }
    }

    override fun room(at: String, size: Long) {
        folderId(at)
        library.requireSpace(size)
    }

    // di un casadoc conta il titolo, e due uguali ci possono stare
    override fun child(at: String, name: String, folder: Boolean): Item? {
        val id = folderId(at)
        if (folder) return library.folders().inside(id).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.let { Item("$TOP:f/${it.id}", it.name, true, 0, 0) }
        return all().firstOrNull { it.folder == id && it.file?.name.equals(Library.realName(named(name)), ignoreCase = true) }?.let(::item)
    }

    override fun part(at: String, name: String, size: Long): File {
        folderId(at)
        named(name)
        library.requireSpace(size)
        return library.atomically { library.temporary().also { if (!it.createNewFile()) throw IOException("temp") } }
    }

    override fun drop(part: File) {
        part.delete()
    }

    override fun land(at: String, name: String, part: File, modified: Long?, replace: Boolean): Landed {
        val folder = folderId(at)
        named(name)
        val head = part.inputStream().use { s -> ByteArray(16).let { b -> b.copyOf(s.fill(b)) } }
        if (BackupHeader.isBackup(head)) throw CasadocException(UiText(R.string.web_backup_inside, name.take(60)))
        if (CasadocFormat.isCasadoc(head)) return part.inputStream().buffered(64 * 1024).use { arrived(library.import(it), folder) }
        val old = if (replace) child(at, name, false) else null
        val aside = old?.let { trash(listOf(it.at), Progress()) }?.also { if (it.done == 0) throw CasadocException(UiText(R.string.files_delete_failed, name.take(60))) }
        val id = try {
            library.createFile(part, name, folder)
        } catch (e: Exception) {
            aside?.undo?.invoke(Progress(), Passage { true })
            throw e
        }
        changed()
        return Landed("$TOP:i/$id", library.file(id)?.name ?: name) { p, pass -> trash(listOf("$TOP:i/$id"), p).also { aside?.undo?.invoke(p, pass) } }
    }

    private fun arrived(r: ImportResult, folder: String?): Landed {
        val id = when (r) {
            is ImportResult.Added -> r.id
            // c'è già, tale e quale: non si sposta quello che c'è
            is ImportResult.Existing -> return Landed("$TOP:i/${r.id}", library.open(r.id).manifest.title, null)
            is ImportResult.Conflict -> library.keepBoth(r.pending)
        }
        library.moveTo(folder, listOf(id))
        changed()
        return Landed("$TOP:i/$id", library.open(id).manifest.title) { p, _ -> trash(listOf("$TOP:i/$id"), p) }
    }

    override fun read(at: String, limit: Int): ByteArray {
        val bytes = note(at)?.let { if (it.canEdit) it.text.toByteArray() else throw CasadocException(UiText(R.string.library_read_only)) }
        if ((bytes?.size?.toLong() ?: serve(at).size) > limit) throw CasadocException(EditableText.TOO_LONG)
        return bytes ?: serve(at).source.readBytes()
    }

    override fun write(at: String, bytes: ByteArray, expected: String): Boolean {
        val same = { f: File -> digest(f.readBytes()) == expected }
        val inner = inner(at)
        val d = inner?.owner ?: document(at)
        free(emptyList(), listOf(d.id))
        val done = when {
            inner != null -> library.replaceAttachment(d.id, inner.item.id, bytes, same)
            d.file != null -> library.replaceFile(d.id, bytes, same)
            else -> library.atomically {
                (digest(library.open(d.id).text.orEmpty().toByteArray()) == expected).also { if (it) library.saveText(d.id, bytes.decodeToString()) }
            }
        }
        if (done) changed()
        return done
    }

    // nella sua cartella: se è protetta dal blocco lo resta anche nel Cestino
    override fun keep(at: String, bytes: ByteArray) {
        val inner = inner(at)
        val d = inner?.owner ?: document(at)
        val name = inner?.let { Library.nameOf(it.item) } ?: d.file?.name
        library.trash(if (name != null) library.createFile(bytes.inputStream(), name, d.folder) else library.create(d.title, d.folder).also { library.saveText(it, bytes.decodeToString()) })
    }

    override fun beside(at: String, bytes: ByteArray): Landed {
        val inner = inner(at)
        if (inner != null) {
            free(emptyList(), listOf(inner.owner.id))
            val name = Library.nameOf(inner.item)
            val item = library.addAttachment(inner.owner.id, bytes.inputStream(), name, null)
            changed()
            return Landed("$TOP:a/${inner.owner.id}/$item", name, null)
        }
        val d = document(at)
        val id = if (d.file != null) library.createFile(bytes.inputStream(), d.file.name, d.folder) else library.create(d.title, d.folder).also { library.saveText(it, bytes.decodeToString()) }
        changed()
        return Landed("$TOP:i/$id", library.file(id)?.name ?: d.title) { p, _ -> trash(listOf("$TOP:i/$id"), p) }
    }

    companion object {
        const val TOP = "docs"
        private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
