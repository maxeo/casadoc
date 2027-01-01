package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.delivery
import net.maxeo.casadoc.edit.SafeFile
import net.maxeo.casadoc.edit.office.OfficeDraft
import net.maxeo.casadoc.edit.office.OfficeWork
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.files.FileJobs
import java.io.File

/** La correzione di Word ed Excel: apre, tiene la bozza e salva, come [FileEditing] fa coi testi. Ce n'è uno aperto per volta, [session]. */
class OfficeEditing(
    private val app: CasadocApp, private val saved: SavedStateHandle, private val drafts: WindowDrafts, private val scope: CoroutineScope, private val say: (UiText) -> Unit,
    private val files: FileEditing,
) {
    var session by mutableStateOf<OfficeEditSession?>(null)
        private set

    // la bozza: il file com'era aprendolo e i cambi fatti
    private val home = drafts.file(WindowDrafts.OFFICE)
    private val draft = File(home, OfficeDraft.FILE)
    private val copies = WorkFiles.folder(drafts.work("office-edit"))
    private val draftLock = Mutex()
    private var opening = true

    init {
        scope.launch {
            try {
                val left = withContext(Dispatchers.IO) { OfficeDraft.read(draft) }
                if (left != null && (left.position != left.saved && drafts.kept || saved.get<Boolean>(OPEN) == true)) resume(left) else forget()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(FileJobs.explain(e))
                forget()
            } finally {
                opening = false
            }
        }
    }

    private fun base(name: String) = File(home, "base.${name.substringAfterLast('.')}")

    fun open(target: EditTarget, name: String) {
        if (opening || session != null) return
        opening = true
        scope.launch {
            try {
                val (digest, work) = withContext(Dispatchers.IO) {
                    val bytes = files.store.read(target, OfficeWork.MAX_FILE.toInt(), UiText(R.string.officeedit_too_large))
                    draftLock.withLock {
                        home.deleteRecursively()
                        home.mkdirs()
                        base(name).writeBytes(bytes)
                    }
                    SafeFile.digest(bytes) to OfficeWork.open(base(name), name)
                }
                show(target, name, digest, work)
                keep()
                work.note?.let(say)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(FileJobs.explain(e))
                forget()
            } finally {
                opening = false
            }
        }
    }

    private suspend fun show(target: EditTarget, name: String, digest: String, work: OfficeWork): OfficeEditSession {
        val file = withContext(Dispatchers.IO) {
            copies.deleteRecursively()
            copies.mkdirs()
            runCatching { files.store.fileOf(target) }.getOrNull()
        }
        saved[OPEN] = true
        return OfficeEditSession(target, name, digest, work, copies, file, scope, say, ::keep).also { session = it }
    }

    private suspend fun resume(d: OfficeDraft) {
        if (!withContext(Dispatchers.IO) { drafts.back(d.target, d.digest, OfficeWork.MAX_FILE.toInt()) }) return forget()
        val work = withContext(Dispatchers.IO) { OfficeWork.open(base(d.name), d.name) }
        show(d.target, d.name, d.digest, work).resume(d)
        if (d.position != d.saved) say(UiText(R.string.edit_draft_resumed, d.name.take(40)))
    }

    // ---------------------------------------------------------------- bozza

    private fun keep() {
        val s = session ?: return
        app.scope.launch {
            draftLock.withLock {
                // chiuso mentre si aspettava: la bozza non serve più
                if (session !== s) return@withLock
                val now = s.draft()
                withContext(Dispatchers.IO) { runCatching { now.write(draft) } }
            }
        }
    }

    fun flush() {
        val s = session ?: return
        app.scope.launch {
            s.collect()
            keep()
        }
    }

    private fun forget() {
        saved[OPEN] = false
        app.scope.launch {
            draftLock.withLock {
                if (session == null) withContext(Dispatchers.IO) {
                    home.deleteRecursively()
                    copies.deleteRecursively()
                }
            }
        }
    }

    // ---------------------------------------------------------------- salvare e chiudere

    /** Salva; [force] anche sopra un file cambiato nel frattempo, [close] poi chiude. */
    fun save(force: Boolean = false, close: Boolean = false) = writing { s ->
        s.clash = null
        val (file, top) = s.build()
        val bytes = withContext(Dispatchers.IO) { file.readBytes().also { file.delete() } }
        val written = withContext(Dispatchers.IO) { files.store.write(s.target, bytes, s.digest.takeUnless { force }) }
        if (written == null) {
            s.clash = FileEditSession.Clash(close)
            return@writing
        }
        s.saved(top, SafeFile.digest(bytes), written)
        say(UiText(R.string.document_saved))
        files.rewritten(s.target)
        // scritto dell'altro mentre si salvava: resta aperto
        if (close && s.collect() && !s.dirty) close() else keep()
    }

    /** Scrive quello che c'è adesso in [target], e resta sul file di prima. */
    /** Una copia col nome del file nel posto scelto col selettore. */
    fun saveCopy(target: SavePlace) = writing { s ->
        val (file, _) = s.build()
        withContext(Dispatchers.IO) {
            try {
                val made = app.delivery().deliverFile(file, target, Progress(), s.name).file
                // sul telefono si rilegge quello che è arrivato; di là ci pensa il collegamento
                if (made != null && made.inputStream().use(SafeFile::digest) != file.inputStream().use(SafeFile::digest)) {
                    made.delete()
                    throw CasadocException(UiText(R.string.officeedit_copy_failed))
                }
            } finally {
                file.delete()
            }
        }
        say(UiText(R.string.common_copy_saved))
    }

    private fun writing(block: suspend (OfficeEditSession) -> Unit) {
        val s = session ?: return
        if (s.saving) return
        s.saving = true
        app.scope.launch {
            try {
                if (s.collect()) block(s)
            } catch (e: Exception) {
                say(FileJobs.explain(e))
            } catch (e: OutOfMemoryError) {
                say(UiText(R.string.officeedit_too_large))
            } finally {
                s.saving = false
            }
        }
    }

    /** Chiude senza salvare. */
    fun close() {
        val s = session ?: return
        s.end()
        session = null
        app.scope.launch(Dispatchers.IO) { s.close() }
        forget()
        // cambiato da un'altra app mentre era aperto qui: chi lo mostra ha ancora quello di prima
        scope.launch { if (withContext(Dispatchers.IO) { runCatching { files.store.changedOutside(s.target, s.digest) }.getOrDefault(false) }) files.rewritten(s.target) }
    }

    private companion object {
        const val OPEN = "officeEditing"
    }
}
