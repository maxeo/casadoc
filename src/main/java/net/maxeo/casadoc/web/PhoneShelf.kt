package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.backup.Backups
import net.maxeo.casadoc.files.Answer
import net.maxeo.casadoc.files.Choice
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.FileSearch
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Outcome
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.files.Trashing
import net.maxeo.casadoc.files.isLink
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** Una memoria del telefono, col nome da mostrare. */
class Memory(val root: File, val name: String) {
    internal val id = Integer.toHexString(root.path.hashCode())
}

/**
 * I file del telefono visti dal browser. Un percorso è `phone:<memoria>/<cartelle>/<nome>`: si divide, si guarda pezzo per pezzo, e poi si
 * guarda di nuovo quello vero, coi collegamenti risolti. Fuori restano quello che è nascosto (e quindi il cestino e i lavori in corso dell'app),
 * le cartelle private delle app, quelle di [private] e le copie di sicurezza.
 */
class PhoneShelf(
    /** Vuoto se manca l'accesso ai file. */
    private val memories: () -> List<Memory>,
    /** Le cartelle dell'app, dovunque siano. */
    private val private: List<File>,
    private val operations: FileOperations,
    private val trashing: () -> Trashing,
    /** Dei file sono cambiati: vecchi e nuovi. */
    private val changed: (Collection<File>) -> Unit,
) : Shelf {
    override val top get() = TOP

    private class Spot(val memory: Memory, val file: File, val parts: List<String>)

    private fun Memory.at(file: File) = "$TOP:$id/" + file.relativeTo(root).invariantSeparatorsPath

    private fun resolve(at: String): Spot {
        val id = at.removePrefix("$TOP:").substringBefore('/')
        val memory = memories().firstOrNull { it.id == id && at.startsWith("$TOP:") } ?: throw Missing()
        val inside = at.substringAfter('/', "")
        val parts = if (inside.isEmpty()) emptyList() else inside.split('/')
        if (parts.any { !plain(it) }) throw Missing()
        try {
            val root = memory.root.toPath().toRealPath()
            val real = parts.fold(root) { p, x -> p.resolve(x) }.toRealPath()
            if (!real.startsWith(root)) throw Missing()
            val names = if (real == root) emptyList() else root.relativize(real).map(Path::toString)
            if (names.any { !plain(it) } || reserved(names) || own(real)) throw Missing()
            if (names.lastOrNull()?.let(::backup) == true) throw Missing()
            // da qui in poi si lavora su quello vero, non su come è stato scritto
            return Spot(memory, names.fold(memory.root, ::File), names)
        } catch (e: IOException) {
            throw Missing()
        } catch (e: InvalidPathException) {
            throw Missing()
        } catch (e: SecurityException) {
            throw Missing()
        }
    }

    private fun plain(name: String) = name.isNotEmpty() && !name.startsWith('.') && name.none { it == '/' || it == '\\' || it == '\u0000' }

    // la memoria del telefono non distingue le maiuscole
    private fun reserved(names: List<String>) = names.size > 1 && names[0].equals("Android", true) && (names[1].equals("data", true) || names[1].equals("obb", true))

    private fun own(real: Path) = private.any { p -> real.startsWith(runCatching { p.toPath().toRealPath() }.getOrDefault(p.toPath().toAbsolutePath().normalize())) }

    private fun backup(name: String) = Backups.EXTENSION in name.lowercase()

    private fun shown(f: File) = plain(f.name) && !FileTree.isReserved(f) && !backup(f.name) && !f.isLink() && private.none { f.startsWith(it) }

    // con una memoria sola la cima è lei
    private fun folder(at: String) = resolve(if (at == TOP) memories().singleOrNull()?.let { "$TOP:${it.id}/" } ?: throw Missing() else at).also { if (!it.file.isDirectory) throw Missing() }

    private fun file(at: String) = resolve(at).also { if (!it.file.isFile || isBackup(it.file)) throw Missing() }.file

    // anche se le hanno cambiato nome
    private fun isBackup(f: File) = try {
        f.inputStream().use { s -> ByteArray(16).let { b -> BackupHeader.isBackup(b.copyOf(maxOf(0, s.read(b)))) } }
    } catch (e: IOException) {
        throw Missing()
    }

    /** Quello che si può spostare, copiare o eliminare: non una memoria intera, né la cartella in cui stanno quelle delle altre app, né una copia di sicurezza. */
    private fun movable(at: String): File {
        val s = resolve(at)
        if (s.parts.isEmpty() || s.parts.size == 1 && s.parts[0].equals("Android", true)) throw FileProblem(UiText(R.string.web_not_from_here, s.file.name))
        val f = s.file
        val inside = f.isDirectory && f.walkTopDown().onEnter { !it.isLink() }.any { backup(it.name) }
        if (inside || f.isFile && isBackup(f)) throw FileProblem(UiText(R.string.web_backup_inside, f.name))
        return f
    }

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
        return Opened(if (all.size > 1) way else way.drop(1), entries.filter { shown(it.file) }.map { s.memory.item(it) })
    }

    override fun search(query: String, progress: Progress): Opened {
        val found = ArrayList<Item>()
        var more = false
        for (m in memories()) if (!more) more = FileSearch.find(listOf(m.root), query, null, false, Shelf.MAX_FOUND - found.size, progress, { shown(it.file) }) { found += m.item(it) }
        return Opened(emptyList(), found, more)
    }

    override fun serve(at: String): Served = served(file(at))

    private fun served(f: File) = Served(f.name, f.length(), f.lastModified(), f)

    override fun picture(at: String) = file(at)

    override fun text(at: String): String? = null

    override fun pack(ats: List<String>): List<Packed> {
        val out = ArrayList<Packed>()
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
                if (!shown(x) || a.isRegularFile && isBackup(x)) return@walk
                out += Packed("$name/${x.relativeTo(f).invariantSeparatorsPath}", a.lastModifiedTime().toMillis(), if (a.isDirectory) null else served(x))
            }
        }
        return out
    }

    /** Un nome scritto da fuori, che dopo si deve ancora vedere. */
    private fun named(name: String) = name.also {
        FileNames.problem(it)?.let { why -> throw FileProblem(why) }
        if (!plain(it) || backup(it)) throw FileProblem(UiText(R.string.web_name_reserved, it.take(60)))
    }

    override fun folder(at: String, name: String, free: Boolean): String {
        val s = folder(at)
        named(name)
        val made = if (free) operations.create(s.file, name, isFolder = true) {} else operations.newFolder(s.file, name)
        changed(listOf(made))
        return s.memory.at(made)
    }

    override fun rename(at: String, name: String) {
        val f = movable(at)
        val made = operations.rename(f, named(name))
        changed(listOf(f, made))
    }

    override fun transfer(ats: List<String>, to: String, move: Boolean, progress: Progress): Done {
        val target = folder(to).file
        val sources = ats.map(::movable)
        return done(operations.transfer(sources, target, move, progress) { Answer(Choice.KEEP_BOTH, true) })
    }

    private fun done(o: Outcome): Done {
        changed(o.changed)
        return Done(o.done, o.failures.firstOrNull()?.let { "${it.name}: ${it.reason}" })
    }

    override fun trash(ats: List<String>, progress: Progress): Done {
        val files = FileOperations.topmost(ats.map(::movable))
        val r = trashing().put(files, progress)
        changed(files)
        return Done(r.done, r.refused?.let { (it as? ShownProblem)?.text ?: UiText(R.string.files_failed) }?.toString())
    }

    override fun room(at: String, size: Long) = operations.requireSpace(folder(at).file, size)

    override fun receive(at: String, name: String, size: Long, modified: Long?, input: InputStream): String {
        val folder = folder(at).file
        val clean = named(FileNames.clean(name))
        operations.requireSpace(folder, size)
        val made = operations.create(folder, clean, isFolder = false) { temp ->
            FileOutputStream(temp).use { out ->
                if (input.copyTo(out, 256 * 1024) != size) throw EOFException()
                out.fd.sync()
            }
            // col nome normale una copia di sicurezza poi non si vedrebbe
            if (isBackup(temp)) throw FileProblem(UiText(R.string.web_backup_inside, clean))
            modified?.let(temp::setLastModified)
        }
        changed(listOf(made))
        return made.name
    }

    companion object {
        const val TOP = "phone"
    }
}
