package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.backup.fill
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.ImportResult
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.Search
import net.maxeo.casadoc.library.requireSpace
import net.maxeo.casadoc.library.select
import net.maxeo.casadoc.library.writeCasadoc
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Documenti visti dal browser: una cartella è `docs:f/<id>`, un documento `docs:i/<id>`. Un id vale solo se è scritto come un id e la libreria
 * dice che c'è adesso: non diventa mai un pezzo di percorso prima. La Cassaforte e il cestino non stanno fra questi, e qui non se ne sa niente.
 */
class DocumentShelf(
    private val library: Library,
    /** Perché adesso [ids] non si possono cambiare o togliere: sono aperti sul telefono. */
    private val held: (Set<String>) -> UiText?,
    private val changed: () -> Unit,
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

    private fun item(d: DocumentSummary) = Item("$TOP:i/${d.id}", d.title, false, d.size, d.changed, d.file ?: d.cover, document = d.file == null)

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
        file != null -> Served(name, file.length(), modified, file, homes(id))
        kind.isEmpty() -> throw CasadocException(UiText(R.string.library_bundle_damaged))
        else -> Served(name, size, modified, library.fileIn(id, CasadocFormat.MANIFEST).parentFile!!, homes(id)) { library.writeCasadoc(id, it, null, name) }
    }

    // la sua cartella, qui o nel Cestino: la Cassaforte può prenderlo anche da lì. Il file dentro può cambiare nome, lei no
    private fun homes(id: String) = listOf(library.home(id), File(library.trash, id))

    override fun origins(at: String) = homes(document(at).id)

    override fun serve(at: String): Served = served(document(at))

    override fun picture(at: String): File = document(at).let { it.file ?: it.cover } ?: throw Missing()

    override fun text(at: String): String? = document(at).let { if (it.file == null) library.open(it.id).text.orEmpty() else null }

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

    override fun rename(at: String, name: String) {
        if (at.startsWith("$TOP:f/")) library.renameFolder(folderId(at)!!, name) else document(at).let {
            free(emptyList(), listOf(it.id))
            library.rename(it.id, named(name))
        }
        changed()
    }

    override fun transfer(ats: List<String>, to: String, move: Boolean, progress: Progress, passage: Passage): Done {
        val tree = library.folders()
        val target = folderId(to, tree)
        val (folders, documents) = split(ats)
        if (folders.any { !tree.canMove(it, target) }) throw CasadocException(UiText(R.string.library_folder_inside_itself))
        free(folders, if (move) documents else emptyList())
        if (move) {
            library.moveTo(target, documents, folders)
            changed()
            return Done(ats.size)
        }
        // una cartella dentro un'altra scelta va con lei
        val roots = folders.filter { f -> tree.way(tree[f]?.parent).none { it.id in folders } }
        val within = library.list().groupBy { it.folder }
        val under = roots.flatMapTo(HashSet()) { f -> tree.under(f).map { it.id } }
        val alone = within.values.flatten().filter { it.id in documents && it.folder !in under }
        val total = alone.size + within.filterKeys { it in under }.values.sumOf { it.size }
        library.requireSpace(alone.sumOf { it.size } + within.filterKeys { it in under }.values.sumOf { all -> all.sumOf { it.size } })
        var done = 0
        fun copy(d: DocumentSummary, into: String?) {
            progress.step(done.toLong(), total.toLong(), d.title)
            val s = served(d)
            passage.from(s.origins)
            // chiamato a libreria ferma: se l'originale c'è ancora, non è entrato in cassaforte
            fun sure() {
                passage.check()
                if (!s.origins.first().exists()) throw Missing()
            }
            if (s.make == null) s.source.inputStream().use { library.createFile(passage.watched(it), s.name, into, ::sure) } else passage.through(WorkFiles.file("web", "casadoc")) { piece ->
                s.make.invoke(piece)
                passage.check()
                piece.inputStream().use { library.createFrom(passage.watched(it).buffered(), d.title, into, ::sure) }
            }
            done++
        }
        fun copy(folder: String, into: String?) {
            val made = library.createFolder(tree[folder]!!.name, into, numbered = true)
            for (d in within[folder].orEmpty()) copy(d, made)
            for (f in tree.inside(folder)) copy(f.id, made)
        }
        try {
            alone.forEach { copy(it, target) }
            roots.forEach { copy(it, target) }
        } finally {
            changed()
        }
        return Done(ats.size)
    }

    override fun trash(ats: List<String>, progress: Progress): Done {
        val (folders, documents) = split(ats)
        free(folders, documents)
        var done = 0
        var problem: String? = null
        fun each(block: () -> Unit) {
            progress.step(done.toLong(), ats.size.toLong(), "")
            try {
                block()
                done++
            } catch (e: Exception) {
                if (problem == null) problem = ((e as? ShownProblem)?.text ?: UiText(R.string.files_failed)).toString()
            }
        }
        try {
            for (d in documents) each { library.trash(d) }
            for (f in folders) each { library.deleteFolder(f) }
        } finally {
            changed()
        }
        return Done(done, problem)
    }

    override fun room(at: String, size: Long) {
        folderId(at)
        library.requireSpace(size)
    }

    override fun receive(at: String, name: String, size: Long, modified: Long?, input: InputStream): String {
        val folder = folderId(at)
        named(name)
        library.requireSpace(size)
        val stream = BufferedInputStream(input, 64 * 1024)
        stream.mark(64)
        // dalla rete i primi byte possono arrivare uno alla volta
        val head = ByteArray(16).let { b -> b.copyOf(stream.fill(b)) }
        stream.reset()
        if (BackupHeader.isBackup(head)) throw CasadocException(UiText(R.string.web_backup_inside, name.take(60)))
        val id = if (!CasadocFormat.isCasadoc(head)) library.createFile(stream, name, folder) else when (val r = library.import(stream)) {
            is ImportResult.Added -> r.id.also { library.moveTo(folder, listOf(it)) }
            // c'è già, tale e quale: non si sposta quello che c'è
            is ImportResult.Existing -> r.id
            is ImportResult.Conflict -> library.keepBoth(r.pending).also { library.moveTo(folder, listOf(it)) }
        }
        changed()
        return library.file(id)?.name ?: library.open(id).manifest.title
    }

    companion object {
        const val TOP = "docs"
        private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
