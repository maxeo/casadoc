package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.EditableText
import net.maxeo.casadoc.files.Answer
import net.maxeo.casadoc.files.Choice
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.FileSearch
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.files.TrashItem
import net.maxeo.casadoc.files.Trashing
import net.maxeo.casadoc.files.present
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.CancellationException

/** Una memoria del telefono, col nome da mostrare. */
class Memory(val root: File, val name: String) {
    internal val id = Integer.toHexString(root.path.hashCode())
}

/** Una cartella a cui l'app porta con un tocco. */
class Usual(val folder: File, val name: String, val star: Boolean)

/**
 * I file del telefono visti dal browser. Un percorso è `phone:<memoria>/<cartelle>/<nome>`: si divide, si guarda pezzo per pezzo, e poi si
 * guarda di nuovo quello vero, coi collegamenti risolti: lo fa [Visible], che dice anche che cosa resta fuori.
 */
class PhoneShelf(
    /** Vuoto se manca l'accesso ai file. */
    private val memories: () -> List<Memory>,
    /** Le cartelle dell'app, dovunque siano. */
    own: List<File>,
    private val operations: FileOperations,
    private val trashing: () -> Trashing,
    /** Dei file sono cambiati: vecchi e nuovi. */
    private val changed: (Collection<File>) -> Unit,
    /** Quello che c'è nel cestino di Android, e come lo si riprende. */
    private val system: () -> List<TrashItem> = { emptyList() },
    private val untrash: (TrashItem) -> File = { throw Missing() },
    /** Le cartelle solite e quelle preferite, che possono non esserci più. */
    private val usual: () -> List<Usual> = { emptyList() },
) : Shelf {
    override val top get() = TOP
    private val visible = Visible({ memories().map { it.root } }, own)

    private class Found(val memory: Memory, val file: File, val parts: List<String>)

    private fun Memory.at(file: File) = "$TOP:$id/" + file.relativeTo(root).invariantSeparatorsPath

    private fun resolve(at: String): Found {
        val id = at.removePrefix("$TOP:").substringBefore('/')
        val memory = memories().firstOrNull { it.id == id && at.startsWith("$TOP:") } ?: throw Missing()
        val inside = at.substringAfter('/', "")
        val parts = if (inside.isEmpty()) emptyList() else inside.split('/')
        val (file, names) = visible.resolve(memory.root, parts)
        return Found(memory, file, names)
    }

    private fun Memory.shown(f: File) = visible.shown(root, f)

    // con una memoria sola la cima è lei
    private fun folder(at: String) = resolve(if (at == TOP) memories().singleOrNull()?.let { "$TOP:${it.id}/" } ?: throw Missing() else at).also { if (!it.file.isDirectory) throw Missing() }

    private fun file(at: String) = resolve(at).also { if (!it.file.isFile || Visible.isBackup(it.file)) throw Missing() }.file

    private fun movable(at: String, progress: Progress = Progress()): File = resolve(at).let { visible.movable(it.file, it.parts, progress) }

    private fun Memory.item(e: FileEntry) = Item(at(e.file), e.name, e.folder, e.size, e.modified, e.file.takeIf { !e.folder })

    override fun open(at: String): Opened {
        val all = memories()
        if (at == TOP) {
            if (all.isEmpty()) throw FileProblem(UiText(R.string.web_no_files_access))
            if (all.size > 1) return Opened(emptyList(), all.map { Item("$TOP:${it.id}/", it.name, true, 0, 0) })
        }
        val s = folder(at)
        val entries = FileList.list(s.file, SortOrder(), hidden = false) ?: throw FileProblem(UiText(R.string.files_read_failed))
        val way = generateSequence(s.file) { if (it == s.memory.root) null else it.parentFile }.toList().reversed()
            .map { s.memory.at(it) to if (it == s.memory.root) s.memory.name else it.name }
        return Opened(if (all.size > 1) way else way.drop(1), entries.filter { s.memory.shown(it.file) }.map { s.memory.item(it) })
    }

    override fun spots(): List<Spot> {
        return memories().map { Spot(it.at(it.root), it.name, total = it.root.totalSpace, free = it.root.usableSpace) } +
            usual().mapNotNull { u -> memoryOf(u.folder)?.takeIf { u.folder.isDirectory && (it.root == u.folder || it.shown(u.folder)) }?.let { Spot(it.at(u.folder), u.name, u.star) } }
    }

    override fun search(query: String, progress: Progress): Opened {
        val found = ArrayList<Item>()
        var more = false
        for (m in memories()) if (!more) more = FileSearch.find(listOf(m.root), query, null, false, Shelf.MAX_FOUND - found.size, progress, { m.shown(it.file) }) { found += m.item(it) }
        return Opened(emptyList(), found, more)
    }

    override fun serve(at: String): Served = served(file(at))

    private fun served(f: File) = Served(f.name, f.length(), f.lastModified(), f, listOf(f))

    override fun picture(at: String) = file(at)

    override fun origins(at: String) = listOf(file(at))

    override fun note(at: String): Note? = null

    override fun pack(ats: List<String>): Pack {
        val out = ArrayList<Packed>()
        var skipped = 0
        val taken = HashSet<String>()
        for (at in ats) {
            val s = resolve(at)
            val f = s.file
            if (s.parts.isEmpty()) throw FileProblem(UiText(R.string.web_not_from_here, s.memory.name))
            if (f.isFile) {
                file(at)
                out += Packed(Library.free(f.name, false, taken), f.lastModified(), served(f))
                continue
            }
            val name = Library.free(f.name, true, taken)
            out += Packed(name, f.lastModified(), null)
            FileTree.walk(f, hidden = false, folders = true) { x, a ->
                if (a.isRegularFile && (namedBackup(x.name) || Visible.startsLikeBackup(x))) skipped++ else if (s.memory.shown(x)) {
                    out += Packed("$name/${x.relativeTo(f).invariantSeparatorsPath}", a.lastModifiedTime().toMillis(), if (a.isDirectory) null else served(x))
                }
            }
        }
        return Pack(out, skipped)
    }

    private fun named(name: String) = visible.named(name)

    override fun folder(at: String, name: String, free: Boolean): String {
        val s = folder(at)
        named(name)
        if (visible.reserved(s.parts + name)) throw FileProblem(UiText(R.string.web_name_reserved, name))
        val made = if (free) operations.create(s.file, name, isFolder = true) {} else operations.newFolder(s.file, name)
        changed(listOf(made))
        return s.memory.at(made)
    }

    override fun rename(at: String, name: String): Done {
        named(name)
        val s = resolve(at)
        val f = movable(at)
        if (visible.reserved(s.parts.dropLast(1) + name)) throw FileProblem(UiText(R.string.web_name_reserved, name))
        val made = operations.rename(f, name)
        changed(listOf(f, made))
        return Done(1) { _, _ -> rename(s.memory.at(made), f.name) }
    }

    override fun transfer(ats: List<String>, to: String, move: Boolean, progress: Progress, passage: Passage): Done {
        val target = folder(to)
        val sources = ats.map { movable(it, progress) }
        sources.firstOrNull { visible.reserved(target.parts + it.name) }?.let { throw FileProblem(UiText(R.string.web_name_reserved, it.name)) }
        passage.from(sources)
        val o = operations.transfer(sources, target.file, move, progress) { Answer(Choice.KEEP_BOTH, true) }
        changed(o.changed)
        val made = o.arrived.map { (from, now) -> from to target.memory.at(now) }
        return Done(o.done, o.failures.firstOrNull()?.let { "${it.name}: ${it.reason}" }, if (made.isEmpty()) null else { p, pass -> if (move) back(made, p, pass) else trash(made.map { it.second }, p) })
    }

    /** Riporta delle cose spostate dov'erano, col nome che avevano. */
    private fun back(moved: List<Pair<File, String>>, progress: Progress, passage: Passage): Done {
        var done = 0
        for ((was, at) in moved) {
            val now = movable(at, progress)
            val folder = was.parentFile!!
            // la cartella di prima deve potersi ancora vedere da qui
            folder(memoryOf(folder)?.at(folder) ?: throw Missing())
            passage.from(listOf(now))
            val o = operations.transfer(listOf(now), folder, true, progress) { Answer(Choice.KEEP_BOTH, true) }
            changed(o.changed)
            val made = o.arrived.singleOrNull()?.second ?: return Done(done, o.failures.firstOrNull()?.let { "${it.name}: ${it.reason}" })
            done++
            if (made.name != was.name && !was.present()) changed(listOf(made, operations.rename(made, was.name)))
        }
        return Done(done)
    }

    private fun memoryOf(f: File) = memories().filter { f.startsWith(it.root) }.maxByOrNull { it.root.path.length }

    override fun trash(ats: List<String>, progress: Progress): Done {
        val files = FileOperations.topmost(ats.map { movable(it, progress) })
        val before = binned().mapTo(HashSet()) { it.id }
        val r = trashing().put(files, progress)
        changed(files)
        // si guarda adesso: dopo, nel Cestino potrebbe esserci qualcos'altro che stava nello stesso posto
        val mine = if (r.done == 0) emptyList() else binned().filter { it.id !in before && it.origin in files }.map(::at)
        return Done(r.done, r.refused?.let { (it as? ShownProblem)?.text ?: UiText(R.string.files_failed) }?.toString(), if (r.done == 0) null else { p, _ ->
            restore(mine.ifEmpty { throw Missing() }, p)
        })
    }

    /** Le voci dei due cestini che stavano in un posto che da qui si vede. */
    private fun binned(): List<TrashItem> = (memories().flatMap { Trash(it.root).list() } + if (memories().isEmpty()) emptyList() else system())
        .let { all -> visible.roots().let { roots -> all.filter { visible.binned(it, roots) } } }

    private fun at(t: TrashItem) = "$TOP:$BIN/${UUID.nameUUIDFromBytes(t.id.toByteArray())}"

    override fun bin() = Bin(binned().map { t ->
        val m = memoryOf(t.origin)!!
        val inside = t.origin.parentFile!!.relativeTo(m.root).invariantSeparatorsPath
        Binned(at(t), t.origin.name, t.entry.folder, t.entry.size, t.deleted, if (inside.isEmpty()) m.name else "${m.name}/$inside")
    })

    override fun restore(ats: List<String>, progress: Progress): Done {
        val all = binned().associateBy(::at)
        val chosen = ats.map { all[it] ?: throw Missing() }
        val made = ArrayList<File>()
        var problem: String? = null
        for (t in chosen) {
            progress.step(made.size.toLong(), chosen.size.toLong(), t.origin.name)
            try {
                made += if (t.uri != null) untrash(t) else Trash(memoryOf(t.origin)!!.root).restore(t)
            } catch (e: FileProblem) {
                problem = problem ?: e.text.toString()
            }
        }
        changed(made)
        return Done(made.size, problem, if (made.isEmpty()) null else { p, _ -> trash(made.map { f -> (memoryOf(f) ?: throw Missing()).at(f) }, p) })
    }

    override fun room(at: String, size: Long) = operations.requireSpace(folder(at).file, size)

    override fun child(at: String, name: String, folder: Boolean): Item? {
        val s = folder(at)
        return File(s.file, named(FileNames.clean(name))).takeIf { it.present() }?.let { s.memory.item(FileEntry.of(it)) }
    }

    override fun part(at: String, name: String, size: Long): File {
        val s = folder(at)
        named(FileNames.clean(name))
        operations.requireSpace(s.file, size)
        return operations.part(s.file)
    }

    override fun drop(part: File) = operations.drop(part)

    override fun land(at: String, name: String, part: File, modified: Long?, replace: Boolean): Landed {
        val s = folder(at)
        val clean = named(FileNames.clean(name))
        if (visible.reserved(s.parts + clean)) throw FileProblem(UiText(R.string.web_name_reserved, clean))
        // col nome normale una copia di sicurezza poi non si vedrebbe
        if (Visible.isBackup(part)) throw FileProblem(UiText(R.string.web_backup_inside, clean))
        modified?.let(part::setLastModified)
        val old = File(s.file, clean)
        val aside = if (!replace || !old.isFile) null else trash(listOf(s.memory.at(old)), Progress()).also { if (it.done == 0) throw FileProblem(UiText(R.string.files_delete_failed, clean)) }
        val made = try {
            operations.land(part, s.file, clean)
        } catch (e: Exception) {
            aside?.undo?.invoke(Progress(), Passage { true })
            throw e
        }
        changed(listOf(made))
        val now = s.memory.at(made)
        return Landed(now, made.name) { p, pass -> trash(listOf(now), p).also { aside?.undo?.invoke(p, pass) } }
    }

    override fun read(at: String, limit: Int): ByteArray = file(at).let { if (it.length() > limit) throw FileProblem(EditableText.TOO_LONG) else it.readBytes() }

    override fun write(at: String, bytes: ByteArray, expected: String): Boolean {
        val f = file(at)
        operations.requireSpace(f.parentFile!!, bytes.size.toLong())
        var same = true
        try {
            operations.create(f.parentFile!!, f.name, isFolder = false, replacing = true) { temp ->
                FileOutputStream(temp).use {
                    it.write(bytes)
                    it.fd.sync()
                }
                // l'ultimo sguardo è subito prima di prenderne il posto
                same = f.isFile && digest(f.readBytes()) == expected
                if (!same) throw CancellationException()
            }
        } catch (e: CancellationException) {
            if (same) throw e
            return false
        }
        changed(listOf(f))
        return true
    }

    override fun keep(at: String, bytes: ByteArray) {
        val f = file(at)
        operations.requireSpace(f.parentFile!!, bytes.size.toLong())
        trashing().keep(f, bytes)
    }

    override fun beside(at: String, bytes: ByteArray): Landed {
        val s = resolve(at)
        val f = file(at)
        return receive(s.memory.at(f.parentFile!!), f.name, bytes.size.toLong(), null, bytes.inputStream())
    }

    companion object {
        const val TOP = "phone"

        // non è il codice di una memoria: quelli hanno solo cifre esadecimali
        private const val BIN = "bin"
    }
}
