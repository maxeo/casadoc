package net.maxeo.casadoc

import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.OpenedFile
import net.maxeo.casadoc.files.OpenedFiles
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.ui.files.PhoneStorage
import java.io.File

/** Un file aperto di recente, da mostrare: [entry] se è del telefono, [document] se sta in Documenti, nessuno dei due se è di un'altra app. */
class RecentFile(val opened: OpenedFile, val name: String, val entry: FileEntry? = null, val document: DocumentSummary? = null)

/**
 * «Aperti di recente». Ci stanno solo collegamenti, e mai a quello che è protetto: né i documenti bloccati, anche mentre l'app è sbloccata,
 * né quello che entra in Cassaforte o sta nel cestino. Quello che viene protetto dopo si toglie anche dal disco. Non entra nelle copie di
 * sicurezza: vale per questo telefono, e direbbe che cosa si è guardato.
 *
 * Nasce senza chiedere niente al resto dell'app: [forget] può arrivare da `Vault.start`. Le funzioni sono bloccanti.
 */
class RecentFiles(private val app: CasadocApp) {
    private val store = OpenedFiles(File(app.filesDir, "opened.json"))

    /** Dal più recente. Le voci di Documenti sono ancora senza [RecentFile.document]: le completa [shown]. */
    private var all by mutableStateOf<List<RecentFile>>(emptyList())

    // due riletture insieme potrebbero finire nell'ordine sbagliato
    private val turn = Any()

    /** Quelli da mostrare fra [documents], che sono solo quelli visibili adesso; [free] dice quali non sono fra i protetti. */
    fun shown(documents: List<DocumentSummary>, free: (String) -> Boolean): List<RecentFile> {
        if (!app.settings.recentFiles || app.lock.scope == LockScope.APP) return emptyList()
        val known = documents.associateBy { it.id }
        return all.mapNotNull { r ->
            val id = (r.opened as? OpenedFile.InLibrary)?.id ?: return@mapNotNull r
            known[id]?.takeIf { free(id) }?.let { RecentFile(r.opened, it.title, document = it) }
        }
    }

    /** Si è aperto [file]: conta se è di Documenti o del telefono. Una copia di passaggio, tirata fuori da un archivio o mandata da un'altra app, no. */
    fun opened(file: File) {
        val id = app.library.idOf(file)
        if (id != null) return opened(id)
        val own = listOfNotNull(app.dataDir, app.cacheDir, app.externalCacheDir, app.getExternalFilesDir(null)).any(file::startsWith)
        if (!own && !Trash.owns(file) && !Trash.isSystem(file)) add(OpenedFile.OnPhone(file.path))
    }

    /** Si è aperta la voce [id] di Documenti. */
    fun opened(id: String) = add(OpenedFile.InLibrary(id))

    /** Si è aperto [uri], di un'altra app: conta solo se si potrà rileggere, e di solito chi manda un file non lo permette. */
    fun opened(uri: Uri, name: String) {
        if (!app.settings.recentFiles || app.lock.scope == LockScope.APP || !keep(uri)) return
        add(OpenedFile.Shared(uri.toString(), name))
    }

    private fun add(x: OpenedFile) {
        if (!app.settings.recentFiles || !allowed(x)) return
        release(store.add(x))
        refresh()
    }

    /** Rilegge che cosa c'è ancora, e dimentica quello che non ci deve stare. */
    fun refresh() = synchronized(turn) {
        if (!app.settings.recentFiles) return@synchronized clear()
        // non si tiene fermo l'elenco mentre si chiede alla libreria: [forget] arriva da chi la tiene ferma
        val before = store.all()
        val wrong = before.filterNot(::allowed).toSet()
        val phone = PhoneStorage(app).granted()
        val found = (before - wrong).associateWith { x ->
            when (x) {
                is OpenedFile.InLibrary -> RecentFile(x, "")
                is OpenedFile.Shared -> RecentFile(x, x.name)
                is OpenedFile.OnPhone -> File(x.path).takeIf { phone && it.isFile }?.let { RecentFile(x, it.name, FileEntry.quick(it)) }
            }
        }
        // senza l'accesso ai file, o con la scheda tolta, un file non è perso: per ora non si mostra
        val lost = found.filter { (x, r) -> r == null && x is OpenedFile.OnPhone && phone && Environment.getExternalStorageState(File(x.path)) == Environment.MEDIA_MOUNTED }.keys
        release(store.remove { it in wrong || it in lost })
        show { found[it] }
    }

    private fun show(of: (OpenedFile) -> RecentFile?) = synchronized(this) { all = store.all().mapNotNull(of) }

    // nel dubbio no
    private fun allowed(x: OpenedFile): Boolean = when (x) {
        is OpenedFile.InLibrary -> app.library.has(x.id) && !app.lock.isLocked(x.id)
        is OpenedFile.OnPhone -> !app.lock.isLocked(File(x.path))
        is OpenedFile.Shared -> app.lock.scope != LockScope.APP && app.contentResolver.persistedUriPermissions.any { it.isReadPermission && it.uri.toString() == x.uri }
    }

    fun remove(x: OpenedFile) = drop { it.key == x.key }

    fun clear() = drop { true }

    /** Quei [files] entrano in Cassaforte; [documents] sono le voci di Documenti da cui vengono. */
    fun forget(files: List<File>, documents: Set<String>) {
        val paths = files.mapTo(HashSet()) { it.path }
        // aperto da un'altra app è un indirizzo, e non dice che file è: basta che abbia lo stesso nome
        val names = files.mapTo(HashSet()) { Library.fileName(it.name, "") }
        drop { x -> x is OpenedFile.OnPhone && x.path in paths || x is OpenedFile.InLibrary && x.id in documents || x is OpenedFile.Shared && x.name in names }
    }

    /** Di [uri] si è messa una copia in Cassaforte: anche se l'originale resta, qui non se ne parla più, nemmeno di un file del telefono con quel [name]. */
    fun forget(uri: Uri, name: String) {
        val clean = Library.fileName(name, "")
        drop { x -> x is OpenedFile.Shared && (x.uri == uri.toString() || x.name == clean) || x is OpenedFile.OnPhone && Library.fileName(File(x.path).name, "") == clean }
    }

    private fun drop(which: (OpenedFile) -> Boolean) {
        val gone = store.remove(which)
        release(gone)
        val now = all.associateBy { it.opened }
        show { now[it] }
    }

    private fun keep(uri: Uri): Boolean = listOf(READ or WRITE, READ).any { flags ->
        try {
            app.contentResolver.takePersistableUriPermission(uri, flags)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    private fun release(gone: List<OpenedFile>) {
        for (x in gone) if (x is OpenedFile.Shared) for (flags in listOf(READ, WRITE)) try {
            app.contentResolver.releasePersistableUriPermission(Uri.parse(x.uri), flags)
        } catch (e: SecurityException) {
            // non c'era già più
        }
    }

    private companion object {
        const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
        const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
