package net.maxeo.casadoc

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import net.maxeo.casadoc.camera.land
import net.maxeo.casadoc.collage.Collage
import net.maxeo.casadoc.collage.CollageHistory
import net.maxeo.casadoc.collage.CollageLook
import net.maxeo.casadoc.collage.CollagePhoto
import net.maxeo.casadoc.collage.CollagePictures
import net.maxeo.casadoc.collage.Framing
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.MediaScan
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.longDay
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.AppOutside
import net.maxeo.casadoc.vault.VaultShares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Il collage che si sta facendo: le foto, le scelte coi passi da annullare, e il riquadro scelto. */
class CollageSession(val photos: List<CollagePhoto>, val place: NewPlace, look: CollageLook, private val keep: (CollageSession) -> Unit) {
    private var history by mutableStateOf(CollageHistory(look))
    val look get() = history.now
    val canUndo get() = history.canUndo
    val canRedo get() = history.canRedo

    var selected by mutableIntStateOf(-1)

    /** Durante un gesto: si vede, ma il passo è uno solo, quando finisce ([settle]). */
    fun live(next: CollageLook) {
        history = history.live(next)
    }

    fun settle() = change(history.settle())
    fun step(next: CollageLook) = change(history.step(next))
    fun undo() = change(history.undo())
    fun redo() = change(history.redo())

    fun frame(i: Int, f: Framing) = step(look.framed(i, f))

    private fun change(next: CollageHistory) {
        history = next
        keep(this)
    }
}

/**
 * Il collage. Di quello che si sta facendo restano scritti i file e le scelte, così si ritrova se Android rifà o chiude l'app; le foto arrivate da
 * un'altra app si copiano, perché il permesso di leggerle non dura.
 */
class CollageMaking(private val model: AppViewModel, private val saved: SavedStateHandle) {
    private val app = model.app
    private val copies = model.drafts.file(WindowDrafts.COLLAGE)

    var session by mutableStateOf<CollageSession?>(null)
        private set

    /** Si sta leggendo o scrivendo. */
    var busy by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set

    init {
        val kept = saved.get<String>(KEY)
        if (kept != null) restore(kept) else copies.deleteRecursively()
        model.task { app.revision.drop(1).conflate().collect { missing() } }
    }

    /** Comincia con le foto scelte; il risultato va in [place], o accanto alla prima. */
    fun start(uris: List<Uri>, place: NewPlace? = null) {
        if (uris.isEmpty() || busy || session != null) return
        // una foto della Cassaforte non esce da lì
        if (uris.any { VaultShares.isOurs(app, it) }) return model.say(UiText(R.string.vault_items_already_inside))
        if (uris.size < Collage.LEAST) return model.say(UiText(R.string.collage_too_few))
        busy = true
        val chosen = uris.take(Collage.MOST)
        model.task {
            try {
                val (photos, lost) = model.waiting(UiText(R.string.retouch_opening)) { open(chosen) }
                if (photos.size < Collage.LEAST) {
                    copies.deleteRecursively()
                    return@task model.say(if (lost.isEmpty()) UiText(R.string.collage_too_few) else UiText(R.string.collage_lost_all, lost.joinToString()))
                }
                if (lost.isNotEmpty()) model.say(UiText(R.string.collage_lost, lost.joinToString()))
                else if (uris.size > chosen.size) model.say(UiText(R.string.collage_too_many, Collage.MOST))
                show(photos, place ?: beside(photos.first().file), CollageLook(framings = List(photos.size) { Framing() }))
            } finally {
                busy = false
            }
        }
    }

    /** Quelle che si aprono, e i nomi delle altre. */
    private fun open(uris: List<Uri>): Pair<List<CollagePhoto>, List<String>> {
        val lost = ArrayList<String>()
        val side = Collage.previewSide(uris.size)
        val photos = uris.mapNotNull { uri ->
            var name = uri.lastPathSegment.orEmpty()
            try {
                name = model.describe(uri).first
                val own = uri.takeIf { it.scheme == "file" || it.authority == "${app.packageName}.files" }?.path?.let(::File)?.takeIf { it.isFile }
                if (own != null) name = own.name
                CollagePictures.open(own ?: copy(uri, name), name, side)
            } catch (e: Exception) {
                AppLog.error("CasadocCollage", LogEvent.FILE_IO, e)
                lost += name
                null
            } catch (e: OutOfMemoryError) {
                lost += name
                null
            }
        }
        return photos to lost
    }

    private fun copy(uri: Uri, name: String): File {
        copies.mkdirs()
        val extension = name.substringAfterLast('.', "jpg").lowercase().take(5)
        val target = File(copies, WindowDrafts.copyName(WindowDrafts.origin(app, uri), extension))
        (app.contentResolver.openInputStream(uri) ?: throw FileProblem(UiText(R.string.common_file_gone))).use { input -> target.outputStream().use { input.copyTo(it, 1 shl 16) } }
        return target
    }

    // come «PDF da foto»: accanto alla prima, o in Documenti se è una copia arrivata da fuori
    private fun beside(file: File): NewPlace {
        val id = app.library.idOf(file)
        return when {
            id != null -> NewPlace.Documents(app.library.folderOf(id))
            file.startsWith(app.filesDir) || file.startsWith(app.cacheDir) -> NewPlace.Documents(null)
            else -> NewPlace.Phone(file.parentFile!!, AppOutside(app).volumeOf(file))
        }
    }

    private fun show(photos: List<CollagePhoto>, place: NewPlace, look: CollageLook) {
        session = CollageSession(photos, place, look, ::keep).also(::keep)
    }

    private fun keep(s: CollageSession) {
        saved[KEY] = Json.compact(JsonArray(listOf(
            JsonText(s.look.encoded()), JsonArray(s.place.encoded().map(::JsonText)), JsonArray(s.photos.map { JsonArray(listOf(JsonText(it.file.path), JsonText(it.name))) }),
        )))
    }

    private fun restore(kept: String) {
        busy = true
        model.task {
            try {
                val (look, place, files) = (Json.parse(kept) as JsonArray).items
                val names = (files as JsonArray).items.map { p -> (p as JsonArray).items.let { File(it[0].text!!) to it[1].text!! } }
                val (photos, lost) = model.waiting(UiText(R.string.retouch_opening)) {
                    val side = Collage.previewSide(names.size)
                    val found = names.map { (file, name) -> name to runCatching { CollagePictures.open(file, name, side) }.getOrNull() }
                    found.mapNotNull { it.second } to found.filter { it.second == null }.map { it.first }
                }
                if (lost.isNotEmpty()) model.say(UiText(if (photos.size < Collage.LEAST) R.string.collage_lost_all else R.string.collage_lost, lost.joinToString()))
                if (photos.size < Collage.LEAST) return@task close()
                val before = look.text?.let { CollageLook.decode(it, names.size) }
                show(photos, NewPlace.decode((place as JsonArray).items.map { it.text!! }), before?.takeIf { lost.isEmpty() } ?: CollageLook(framings = List(photos.size) { Framing() }))
            } finally {
                busy = false
            }
        }
    }

    /** Una foto entrata nella Cassaforte, o eliminata, mentre se ne fa un collage: si toglie, e lo si dice. */
    private suspend fun missing() {
        val s = session ?: return
        val lost = withContext(Dispatchers.IO) { s.photos.filterNot { it.file.isFile } }
        if (lost.isEmpty() || busy || session !== s) return
        val photos = s.photos - lost.toSet()
        model.say(UiText(if (photos.size < Collage.LEAST) R.string.collage_lost_all else R.string.collage_lost, lost.joinToString { it.name }))
        if (photos.size < Collage.LEAST) close() else show(photos, s.place, CollageLook(framings = List(photos.size) { Framing() }))
    }

    fun close() {
        session = null
        saved.remove<String>(KEY)
        copies.deleteRecursively()
    }

    private val title get() = tr(R.string.collage_name, longDay(LocalDate.now().toString()))

    private fun names(s: CollageSession) = listOf(tr(R.string.collage_background)) + List(s.photos.size) { tr(R.string.collage_photo, it + 1) }

    /** Salva il collage come foto nuova: un JPEG, senza la posizione né gli altri dati delle foto di partenza. */
    fun save() {
        val s = session ?: return
        if (busy || model.jobs.busy) return model.say(UiText(R.string.files_busy))
        s.settle()
        val (look, names, title) = Triple(s.look, names(s), title)
        busy = true
        saving = true
        model.jobs.start(UiText(R.string.retouch_saving_photo)) { progress ->
            val work = WorkFiles.fresh("collage")
            try {
                if (!work.isDirectory && !work.mkdirs()) throw FileProblem(FileOperations.NO_SPACE)
                val temp = File(work, "collage.jpg")
                PixelStore(File(work, "points")).use { store ->
                    store.folder.mkdirs()
                    val project = CollagePictures.build(s.photos, look, store, names, progress)
                    CollagePictures.write(project, store, temp, progress)
                }
                val landed = when (val place = s.place) {
                    is NewPlace.Documents -> land(app, temp, title, place)
                    // la foto si scrive sulla stessa memoria della cartella, e ci va senza copiarla
                    is NewPlace.Phone -> place.shot("jpg").let { shot ->
                        try {
                            temp.copyTo(shot, overwrite = true)
                            land(app, shot, title, place)
                        } finally {
                            shot.delete()
                        }
                    }
                }
                app.scope.launch(Dispatchers.Main) {
                    if (landed == null) app.changed() else {
                        model.editing.changed(landed)
                        MediaScan.scan(app, arrayOf(landed.path))
                    }
                    if (session === s) close()
                }
                Notice(UiText(if (s.place is NewPlace.Documents) R.string.photoedit_saved_documents else R.string.collage_saved), landed)
            } finally {
                work.deleteRecursively()
                app.scope.launch(Dispatchers.Main) {
                    busy = false
                    saving = false
                }
            }
        }
    }

    /** Il collage diventa un'immagine a livelli nell'editor avanzato, dove si continua. */
    fun edit() {
        val s = session ?: return
        if (busy) return
        s.settle()
        val (look, names, title) = Triple(s.look, names(s), title)
        val origin = when (val place = s.place) {
            // una copia va nella stessa cartella delle foto; in Documenti basta non avere un posto
            is NewPlace.Phone -> PhotoPlace(s.photos.first().file.path, place.volume.path)
            is NewPlace.Documents -> PhotoPlace(null)
        }
        model.photoEditor.open(title, origin, { store, progress -> CollagePictures.build(s.photos, look, store, names, progress) }) { if (session === s) close() }
    }

    private companion object {
        const val KEY = "collage"
    }
}
