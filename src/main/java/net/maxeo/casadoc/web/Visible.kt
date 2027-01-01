package net.maxeo.casadoc.web

import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.TrashItem
import net.maxeo.casadoc.files.isLink
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.TrashedEntry
import java.io.File
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Che cosa dei file del telefono si può vedere e toccare da un altro dispositivo. È un posto solo per il sito ([PhoneShelf]) e per l'app mandata a
 * un browser. Fuori restano quello che è nascosto (e quindi il cestino e i lavori in corso dell'app), le cartelle private delle app, quelle di
 * [private] e le copie di sicurezza.
 */
class Visible(
    /** Le cime delle memorie; vuoto se manca l'accesso ai file. */
    val roots: () -> List<File>,
    /** Le cartelle dell'app, dovunque siano. */
    private val private: List<File>,
) {
    fun plain(name: String) = folded(name).let { it.isNotEmpty() && !it.startsWith('.') } && name.none { it == '/' || it == '\\' || it == '\u0000' }

    fun reserved(names: List<String>) = names.size > 1 && folded(names[0]) == "android" && folded(names[1]).let { it == "data" || it == "obb" }

    private fun own(real: Path): Boolean {
        val names = real.map { folded("$it") }
        return own.any { names.size >= it.size && names.subList(0, it.size) == it }
    }

    // come sono scritte e come sono davvero: `/sdcard` è un collegamento
    private val own by lazy { private.flatMap { p -> listOfNotNull(p.toPath().toAbsolutePath().normalize(), runCatching { p.toPath().toRealPath() }.getOrNull()) }.map { p -> p.map { folded("$it") } }.distinct() }

    /** Il file vero in [parts] sotto [top], e i nomi per arrivarci, coi collegamenti risolti. Da qui in poi si lavora su quello, non su come è stato scritto. */
    fun resolve(top: File, parts: List<String>): Pair<File, List<String>> {
        if (parts.any { !plain(it) }) throw Missing()
        try {
            val root = top.toPath().toRealPath()
            val real = parts.fold(root) { p, x -> p.resolve(x) }.toRealPath()
            if (!real.startsWith(root)) throw Missing()
            val names = if (real == root) emptyList() else root.relativize(real).map(Path::toString)
            if (names.any { !plain(it) } || reserved(names) || own(real)) throw Missing()
            if (names.lastOrNull()?.let(::namedBackup) == true) throw Missing()
            val file = names.fold(top, ::File)
            // su una scheda `ANDROI~1` può aprire Android, e nell'elenco non c'è
            if (generateSequence(file) { it.parentFile }.take(names.size).any { '~' in it.name && it.parentFile?.list()?.contains(it.name) != true }) throw Missing()
            return file to names
        } catch (e: IOException) {
            throw Missing()
        } catch (e: InvalidPathException) {
            throw Missing()
        } catch (e: SecurityException) {
            throw Missing()
        }
    }

    // di una ricerca o di uno ZIP arriva il file, non le cartelle da cui si è passati
    fun shown(root: File, f: File): Boolean {
        val names = f.relativeTo(root).invariantSeparatorsPath.split('/')
        return names.all(::plain) && names.zipWithNext().none { (a, b) -> reserved(listOf(a, b)) } && !namedBackup(f.name) && !f.isLink() && !own(f.toPath())
    }

    /** Lo stesso di [shown], se non si sa in che memoria è. Una memoria intera si vede. */
    fun shown(f: File, roots: List<File> = roots()) = rootOf(f, roots)?.let { it == f || shown(it, f) } == true

    private fun rootOf(f: File, roots: List<File> = roots()) = roots.filter { f.startsWith(it) }.maxByOrNull { it.path.length }

    /** Le voci del cestino che stavano in un posto che da fuori si vede. */
    fun binned(t: TrashItem, roots: List<File> = roots()) = rootOf(t.origin, roots)?.let { it != t.origin && shown(it, t.origin) } == true && !(t.file.isFile && startsLikeBackup(t.file))

    /** Questo è una copia di sicurezza, o ne contiene una? Il nome non basta: di ogni file si leggono i primi byte. */
    fun holdsBackup(f: File, progress: Progress = Progress()) = f.walkTopDown().onEnter { !it.isLink() }.any { x ->
        progress.step(0, 0, x.name)
        namedBackup(x.name) || x.isFile && !x.isLink() && startsLikeBackup(x)
    }

    /** Un nome scritto da fuori, che dopo si deve ancora vedere. */
    fun named(name: String) = name.also {
        FileNames.problem(it)?.let { why -> throw FileProblem(why) }
        if (!plain(it) || namedBackup(it)) throw FileProblem(UiText(R.string.web_name_reserved, it.take(60)))
    }

    // ---------------------------------------------------------------- per l'app mandata a un browser, dove i file arrivano già scelti

    /** [f] si vede davvero, anche seguendo i collegamenti? Se no dice che si fa solo dal telefono. */
    fun reach(f: File): File {
        val root = rootOf(f)
        try {
            if (root == null) throw Missing()
            val inside = f.relativeTo(root).invariantSeparatorsPath
            return resolve(root, if (inside.isEmpty()) emptyList() else inside.split('/')).first
        } catch (e: Missing) {
            throw FileProblem(UiText(R.string.screen_only_phone))
        }
    }

    fun reaches(f: File) = runCatching { reach(f) }.isSuccess

    /** [f] si può aprire, leggere o estrarre. */
    fun open(f: File) {
        reach(f)
        if (isBackup(f)) throw FileProblem(UiText(R.string.web_backup_inside, f.name))
    }

    /** Quello che si può spostare, copiare, comprimere o eliminare: non una memoria intera, né la cartella in cui stanno quelle delle altre app, né una copia di sicurezza. */
    fun free(files: Collection<File>, progress: Progress = Progress()) {
        for (f in files) {
            val real = reach(f)
            movable(real, real.relativeTo(rootOf(real)!!).invariantSeparatorsPath.split('/').filter { it.isNotEmpty() }, progress)
        }
    }

    /** Lo stesso, di un file già risolto coi suoi nomi: se no dice perché. */
    fun movable(f: File, parts: List<String>, progress: Progress): File {
        if (parts.isEmpty() || parts.size == 1 && folded(parts[0]) == "android") throw FileProblem(UiText(R.string.web_not_from_here, f.name))
        if (holdsBackup(f, progress)) throw FileProblem(UiText(R.string.web_backup_inside, f.name))
        return f
    }

    companion object {
        /** Anche se le hanno cambiato nome. Un file che non si legge vale come una copia: non si sa che cos'è. */
        fun isBackup(f: File) = try {
            header(f)
        } catch (e: IOException) {
            true
        }

        // un file che non si legge non ferma la cartella in cui sta: chi la sposta o la copia lo troverà da sé
        internal fun startsLikeBackup(f: File) = try {
            header(f)
        } catch (e: IOException) {
            false
        }

        private fun header(f: File) = f.inputStream().use { s -> ByteArray(16).let { b -> BackupHeader.isBackup(b.copyOf(maxOf(0, s.read(b)))) } }

        /** Una voce di Documenti: una copia di sicurezza che ci è finita resta una copia di sicurezza. */
        fun document(d: DocumentSummary) = d.file == null || !namedBackup(d.file.name) && !isBackup(d.file)

        /** Lo stesso, nel Cestino. */
        fun binned(library: Library, e: TrashedEntry) = !e.file || !namedBackup(e.title) && library.plain(File(library.trash, e.id))?.let(::isBackup) != true

        /** Le cartelle dell'app, dovunque siano. */
        fun ownFolders(app: CasadocApp) = listOfNotNull(app.dataDir, app.filesDir, app.cacheDir, app.noBackupFilesDir) + app.getExternalFilesDirs(null).filterNotNull().mapNotNull { it.parentFile } +
            app.externalCacheDirs.filterNotNull() + app.externalMediaDirs.orEmpty().filterNotNull()
    }
}
