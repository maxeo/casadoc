package net.maxeo.casadoc.files

import net.maxeo.casadoc.developer.requireDisk
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

enum class Choice { KEEP_BOTH, REPLACE, SKIP }

/** Nella cartella d'arrivo, che in un posto remoto si chiama [place], c'è già qualcosa con lo stesso nome. */
class Conflict(val new: FileEntry, val old: FileEntry, val place: String? = null) {
    /** Letti qui, sul thread dell'operazione: la finestra non deve aspettare il disco. */
    constructor(source: File, existing: File) : this(FileEntry.of(source), FileEntry.of(existing))

    val source get() = new.file
    val existing get() = old.file
    val folders = new.folder && old.folder

    /** Un file non prende mai il posto di una cartella, né il contrario. Due cartelle si uniscono. */
    val canReplace = new.folder == old.folder
}

class Answer(val choice: Choice, val forAll: Boolean)

class Failure(val name: String, val reason: UiText)

/** Com'è andata: [changed] sono i percorsi, vecchi e nuovi, da far rileggere a Foto e Galleria. */
class Outcome {
    var done = 0
        internal set
    var skipped = 0
        internal set
    var cancelled = false
        internal set
    val failures = ArrayList<Failure>()
    val changed = LinkedHashSet<File>()

    /** Di ognuno arrivato intero, dov'era e dov'è: serve per annullare. */
    val arrived = ArrayList<Pair<File, File>>()
}

/**
 * Copia e spostamento. Quello che si copia si scrive in una cartella di lavoro della memoria d'arrivo e prende il suo nome
 * solo quando è intero; quello che si sposta su un'altra memoria si cancella solo dopo aver ricontrollato la copia. Così
 * annullando, o se l'app muore, non resta niente a metà e l'originale c'è ancora. Tutto bloccante.
 */
class FileOperations(
    /** La cima della memoria in cui sta un file. */
    private val volumeOf: (File) -> File,
    private val rename: (File, File) -> Boolean = Renames::rename,
    private val freeSpace: (File) -> Long = File::roomLeft,
) {
    /** [ask] decide sui nomi già presenti; null annulla tutto. */
    fun transfer(sources: List<File>, folder: File, move: Boolean, progress: Progress, ask: (Conflict) -> Answer?): Outcome {
        if (!folder.isDirectory) throw FileProblem(UiText(R.string.files_target_gone))
        val roots = topmost(sources)
        for (s in roots) if (s.isDirectory && !s.isLink() && folder.canonicalFile.startsWith(s.canonicalFile)) throw FileProblem(UiText(if (move) R.string.files_cannot_move_inside_itself else R.string.files_cannot_copy_inside_itself, s.name))
        val wanted = if (move) roots.filter { it.parentFile?.canonicalFile != folder.canonicalFile } else roots
        if (wanted.isEmpty()) throw FileProblem(UiText(R.string.files_already_here))
        val run = Run(move, progress, ask)
        try {
            run.start(wanted, folder)
        } catch (e: CancellationException) {
            run.outcome.cancelled = true
        } catch (e: DiskFull) {
            // finito lo spazio non ha senso provare con gli altri
        }
        return run.outcome
    }

    private class DiskFull : Exception()

    private inner class Run(private val move: Boolean, private val progress: Progress, private val ask: (Conflict) -> Answer?) {
        val outcome = Outcome()
        private var rule: Choice? = null
        private var total = 0L
        private var done = 0L

        fun start(sources: List<File>, folder: File) {
            val volume = volumeOf(folder)
            // sulla stessa memoria spostare è cambiare nome: non serve spazio
            val copied = if (move) sources.filter { volumeOf(it) != volume } else sources
            total = copied.sumOf { sizeOf(it) }
            requireSpace(folder, total)
            for (s in sources) {
                progress.step(done, total, s.name)
                if (item(s, folder)) outcome.done++
            }
        }

        private fun sizeOf(f: File) = runCatching { FileTree.measure(f) { progress.step(0, 0, f.name) }.bytes }.getOrElse { if (it is CancellationException) throw it else 0 }

        /** Vero se [source] è arrivato tutto. */
        private fun item(source: File, folder: File): Boolean {
            if (!source.present()) return failed(source, UiText(R.string.files_gone))
            var target = File(folder, source.name)
            var replacing = false
            if (target.present()) {
                val conflict = Conflict(source, target)
                val itself = Files.isSameFile(source.toPath(), target.toPath())
                when (if (itself) Choice.KEEP_BOTH else decide(conflict)) {
                    Choice.SKIP -> {
                        outcome.skipped++
                        done += if (total > 0) sizeOf(source) else 0
                        return false
                    }
                    Choice.REPLACE -> if (conflict.folders && !source.isLink() && !target.isLink()) return merge(source, target) else replacing = true
                    Choice.KEEP_BOTH -> target = FileNames.free(folder, source.name, source.isDirectory)
                }
            }
            if (replacing && target.isDirectory) return failed(source, UiText(R.string.files_folder_with_same_name))
            if (move) land(source, target, source, replacing)?.let { return arrived(source, it) }
            var copied = emptyList<Pair<Path, BasicFileAttributes>>()
            return try {
                stage(folder) { temp ->
                    copied = copy(source, temp)
                    // l'ultimo momento per fermarsi: dopo ha il suo nome
                    progress.step(done, total, source.name)
                    target = land(temp, target, source, replacing) ?: throw IOException("rename")
                }
                if (move && !remove(copied)) {
                    outcome.changed += target
                    return failed(source, UiText(R.string.files_copied_original_left))
                }
                arrived(source, target)
            } catch (e: FileAlreadyExistsException) {
                failed(source, UiText(R.string.files_names_differ_by_case))
            } catch (e: FileProblem) {
                failed(source, e.text)
            } catch (e: IOException) {
                if (freeSpace(folder) < RESERVE / 2) {
                    failed(source, NO_SPACE)
                    throw DiskFull()
                }
                failed(source, UiText(R.string.files_read_write_failed))
            }
        }

        /** Dà a [from] il nome [target], o uno libero se intanto l'ha preso qualcun altro; null se non si può. */
        private fun land(from: File, target: File, source: File, replacing: Boolean): File? = synchronized(Renames) {
            val to = if (!replacing && target.present()) FileNames.free(target.parentFile!!, source.name, source.isDirectory) else target
            to.takeIf { rename(from, it) }
        }

        /** Toglie dall'originale solo quello che si è copiato e che da allora non è cambiato; vero se non resta niente. */
        private fun remove(copied: List<Pair<Path, BasicFileAttributes>>): Boolean {
            var whole = true
            for ((path, before) in copied) try {
                val now = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                // una cartella si cancella solo se è vuota
                if (before.isDirectory || now.size() == before.size() && now.lastModifiedTime() == before.lastModifiedTime()) Files.delete(path) else whole = false
            } catch (e: NoSuchFileException) {
                // l'ha già tolto qualcun altro
            } catch (e: IOException) {
                whole = false
            }
            return whole
        }

        // due cartelle con lo stesso nome: dentro quella che c'è, file per file
        private fun merge(source: File, target: File): Boolean {
            val children = source.listFiles() ?: return failed(source, UiText(R.string.files_read_failed))
            var whole = true
            for (c in children.sortedBy { it.name }) {
                progress.step(done, total, c.name)
                if (!item(c, target)) whole = false
            }
            if (move && whole) {
                // solo se è rimasta vuota davvero
                runCatching { Files.delete(source.toPath()) }
                outcome.changed += source
            }
            return whole
        }

        private fun decide(c: Conflict): Choice {
            rule?.let { if (it != Choice.REPLACE || c.canReplace) return it }
            val answer = ask(c) ?: throw CancellationException()
            val choice = if (answer.choice == Choice.REPLACE && !c.canReplace) Choice.KEEP_BOTH else answer.choice
            if (answer.forAll) rule = choice
            return choice
        }

        private fun arrived(source: File, target: File): Boolean {
            if (move) outcome.changed += source
            outcome.changed += target
            outcome.arrived += source to target
            return true
        }

        private fun failed(source: File, reason: UiText): Boolean {
            outcome.failures += Failure(source.name, reason)
            return false
        }

        /** Copia [source] in [target], che non c'è ancora, e ricontrolla; dà quello che ha copiato, ogni cartella dopo il suo contenuto. */
        private fun copy(source: File, target: File): List<Pair<Path, BasicFileAttributes>> {
            val copied = ArrayList<Pair<Path, BasicFileAttributes>>()
            val from = source.toPath()
            val to = target.toPath()
            val buffer = ByteArray(256 * 1024)
            Files.walkFileTree(from, object : SimpleFileVisitor<Path>() {
                private fun place(p: Path) = if (p == from) to else to.resolve(from.relativize(p).toString())

                override fun preVisitDirectory(dir: Path, a: BasicFileAttributes): FileVisitResult {
                    progress.step(done, total, dir.fileName.toString())
                    Files.createDirectory(place(dir))
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, a: BasicFileAttributes): FileVisitResult {
                    val out = place(file)
                    copied += file to a
                    if (!a.isRegularFile) {
                        // il collegamento, non quello a cui porta
                        if (!a.isSymbolicLink) throw FileProblem(UiText(R.string.files_not_copyable, "${file.fileName}"))
                        Files.copy(file, out, LinkOption.NOFOLLOW_LINKS)
                        return FileVisitResult.CONTINUE
                    }
                    var written = 0L
                    // dà errore se il nome c'è già: una scheda SD non distingue «Foto» da «foto»
                    Files.createFile(out)
                    Files.newInputStream(file).use { input ->
                        FileOutputStream(out.toFile()).use { output ->
                            while (true) {
                                progress.step(done, total, file.fileName.toString())
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                written += n
                                done += n
                            }
                            // l'originale sta per sparire: la copia deve essere sul disco, non in memoria
                            if (move) output.fd.sync()
                        }
                    }
                    if (Files.size(out) != written || Files.size(file) != written) throw FileProblem(UiText(R.string.files_named_changed_while_copying, "${file.fileName}"))
                    out.toFile().setLastModified(a.lastModifiedTime().toMillis())
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, e: IOException?): FileVisitResult {
                    if (e != null) throw e
                    place(dir).toFile().setLastModified(dir.toFile().lastModified())
                    copied += dir to Files.readAttributes(dir, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    return FileVisitResult.CONTINUE
                }
            })
            // un file arrivato intanto nella cartella si perderebbe cancellandola
            if (move && !source.isLink() && FileTree.measure(source, strict = true) != FileTree.measure(target, strict = true)) throw FileProblem(UiText(R.string.files_changed_while_copying))
            return copied
        }
    }

    /** Scrive con [write] un file, o una cartella, nuovo in [folder]: prende il nome [name] (o uno libero, se non è [replacing]) solo quando è finito. */
    fun create(folder: File, name: String, isFolder: Boolean, replacing: Boolean = false, write: (File) -> Unit): File = try {
        lateinit var target: File
        stage(folder) { temp ->
            requireDisk()
            if (isFolder && !temp.mkdir()) throw IOException("mkdir")
            write(temp)
            target = synchronized(Renames) { (if (replacing) File(folder, name) else FileNames.free(folder, name, isFolder)).takeIf { rename(temp, it) } } ?: throw IOException("rename")
        }
        target
    } catch (e: IOException) {
        if (freeSpace(folder) < RESERVE / 2) throw FileProblem(NO_SPACE) else throw e
    }

    /** Come [create], per chi fa più file: [write] li scrive in una cartella provvisoria. Uno solo esce da solo, di più restano insieme in una cartella [name]. */
    fun createAll(folder: File, name: String, write: (File) -> Unit): List<File> {
        lateinit var made: List<File>
        stage(folder) { temp ->
            try {
                requireDisk()
                if (!temp.mkdir()) throw IOException("mkdir")
                write(temp)
                val files = temp.listFiles().orEmpty().sortedBy { it.name }
                if (files.isEmpty()) throw IOException("empty")
                val from = files.singleOrNull() ?: temp
                val target = synchronized(Renames) { FileNames.free(folder, if (from == temp) name else from.name, from == temp).takeIf { rename(from, it) } } ?: throw IOException("rename")
                made = if (from == temp) files.map { File(target, it.name) } else listOf(target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // si guarda adesso, che quello scritto a metà c'è ancora
                if (freeSpace(folder) < RESERVE / 2) throw FileProblem(NO_SPACE) else throw e
            }
        }
        return made
    }

    fun requireSpace(folder: File, bytes: Long) {
        if (bytes > 0 && freeSpace(folder) < bytes + RESERVE) throw FileProblem(NO_SPACE)
    }

    /** Un file vuoto da riempire con calma, nella memoria di [folder]: poi [land] gli dà un nome, o [drop] lo toglie. Anche fermo per ore, [clean] lo lascia stare. */
    fun part(folder: File): File = File(work(folder), "${UUID.randomUUID()}$PART").also {
        parts += it
        try {
            Files.createFile(it.toPath())
        } catch (e: IOException) {
            parts -= it
            throw if (freeSpace(folder) < RESERVE / 2) FileProblem(NO_SPACE) else e
        }
    }

    /** Mette in [folder] il file [part], ormai intero, col nome [name] o uno libero. */
    fun land(part: File, folder: File, name: String): File {
        val made = synchronized(Renames) { FileNames.free(folder, name, false).takeIf { rename(part, it) } } ?: throw IOException("rename")
        parts -= part
        return made
    }

    fun drop(part: File) {
        part.delete()
        parts -= part
    }

    private fun work(folder: File) = workFolder(volumeOf(folder)).also {
        // due insieme: chi arriva secondo la trova già fatta
        if (!it.mkdirs() && !it.isDirectory) throw FileProblem(UiText(R.string.files_cannot_write_here))
    }

    private fun stage(folder: File, block: (File) -> Unit) {
        val temp = File(work(folder), UUID.randomUUID().toString())
        try {
            block(temp)
        } finally {
            runCatching { FileTree.delete(temp) }
        }
    }

    fun newFolder(folder: File, name: String): File {
        FileNames.problem(name)?.let { throw FileProblem(it) }
        val f = File(folder, name)
        if (f.present()) throw FileProblem(UiText(R.string.files_name_taken, name))
        if (!f.mkdir()) throw FileProblem(UiText(R.string.files_cannot_create_folder_here))
        return f
    }

    fun rename(file: File, name: String): File = synchronized(Renames) {
        if (name == file.name) return file
        FileNames.problem(name)?.let { throw FileProblem(it) }
        if (!file.present()) throw FileProblem(UiText(R.string.common_named_file_gone, file.name))
        val target = File(file.parentFile, name)
        // «foto» in «Foto»: per la memoria del telefono è lo stesso file
        if (target.present() && !(name.equals(file.name, ignoreCase = true) && Files.isSameFile(file.toPath(), target.toPath()))) throw FileProblem(UiText(R.string.files_name_taken, name))
        if (!rename(file, target)) throw FileProblem(UiText(R.string.files_cannot_rename, file.name))
        return target
    }

    companion object {
        /** Lo spazio che si lascia sempre libero. */
        const val RESERVE = 16L * 1024 * 1024
        val NO_SPACE = UiText(R.string.files_no_space)

        private fun workFolder(volume: File) = File(volume, "${Trash.FOLDER}/temp")

        private const val PART = ".part"
        private val OWN_NAME = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}(\\$PART)?")

        // i file di [part] ancora da finire
        private val parts: MutableSet<File> = ConcurrentHashMap.newKeySet()

        /** Butta gli avanzi di un'operazione interrotta dalla chiusura dell'app: solo quando non ce n'è una in corso. Quello che non ha un nome dato da [stage] non è dell'app. */
        fun clean(volume: File) {
            for (f in workFolder(volume).listFiles().orEmpty()) if (OWN_NAME.matches(f.name) && f !in parts) runCatching { FileTree.delete(f) }
        }

        /** [files] senza quelli che stanno già dentro un'altra cartella dell'elenco. */
        fun topmost(files: List<File>): List<File> {
            val all = files.map { it.path }.toSet()
            return files.distinctBy { it.path }.filter { f -> generateSequence(f.parentFile) { it.parentFile }.none { it.path in all } }
        }
    }
}
