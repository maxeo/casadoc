package net.maxeo.casadoc

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.sync.Mutex
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.CopyName
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.retouch.LookPreview
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.retouch.Steps
import net.maxeo.casadoc.retouch.TrimRange
import net.maxeo.casadoc.retouch.VideoCut
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.retouch.turned
import net.maxeo.casadoc.ui.Notice
import java.io.File
import java.util.UUID

/** Una foto o un video da ritoccare: di [document] se è un allegato, se no di Documenti o del telefono, nella memoria [volume]. */
class RetouchTarget(val file: File, val item: ManifestItem, val document: Document?, val volume: File)

/** La foto aperta nel ritocco, e i passi fatti. */
class PhotoEditing(val target: RetouchTarget, val photo: RetouchPhoto) {
    val colors = LookPreview(photo.preview)
    var steps by mutableStateOf(Steps(Retouch()))
        private set
    val now get() = steps.now
    private var before: Retouch? = null

    /** Durante un gesto: si vede, ma il passo è uno solo, quando finisce ([settle]). */
    fun live(next: Retouch) {
        if (before == null) before = steps.now
        steps = steps.copy(now = next)
    }

    fun settle() {
        before?.let { steps = steps.add(steps.now, it) }
        before = null
    }

    fun step(next: Retouch) {
        settle()
        steps = steps.add(next)
    }

    fun turn(quarters: Int) {
        if (quarters % 4 != 0) step((1..quarters % 4).fold(now) { x, _ -> x.turned(photo.width, photo.height) })
    }

    fun undo() {
        settle()
        steps = steps.undo()
    }

    fun redo() {
        settle()
        steps = steps.redo()
    }
}

/** Il video aperto nel taglio. */
class VideoEditing(val target: RetouchTarget, val source: VideoSource) {
    val thumbnails = mutableStateMapOf<Int, ImageBitmap>()
    val thumbnailLock = Mutex()
    var range by mutableStateOf(TrimRange(0, source.length, source.length))
    var mute by mutableStateOf(false)
    val untouched get() = range.whole && !(mute && source.audio.isNotEmpty())
}

/** Il ritocco delle foto e il taglio dei video: che cosa è aperto, e dove si salva la copia. L'originale non si tocca mai. */
class Retouching(private val model: AppViewModel) {
    private val app = model.app
    private val library = app.library
    private var opening: Job? = null

    var photo by mutableStateOf<PhotoEditing?>(null)
        private set
    var video by mutableStateOf<VideoEditing?>(null)
        private set

    /** Si sta scrivendo la copia. */
    var saving by mutableStateOf(false)
        private set

    /** [quarters]: di quanti quarti in senso orario una foto è già girata. */
    fun open(target: RetouchTarget, kind: FileKind, quarters: Int = 0) {
        if (opening?.isActive == true || photo != null || video != null) return
        // coi livelli c'è solo l'editor avanzato
        if (kind == FileKind.PHOTO && SaveFormat.ofLayers(target.file) != null) return model.photoEditor.open(target)
        opening = model.task {
            model.waiting(UiText(R.string.retouch_opening)) {
                if (!target.file.isFile) throw FileProblem(UiText(R.string.common_file_gone))
                if (kind == FileKind.VIDEO) VideoEditing(target, VideoSource.open(app, target.file)) else PhotoEditing(target, RetouchPhoto.open(app, target.file)).apply { turn(quarters) }
            }.let { if (it is VideoEditing) video = it else photo = it as PhotoEditing }
        }
    }

    fun close() {
        photo = null
        video = null
    }

    fun savePhoto(keepPlace: Boolean) {
        val e = photo ?: return
        e.settle()
        val now = e.now
        save(e.target, UiText(R.string.retouch_saving_photo)) { progress ->
            put(e.target, tr(R.string.retouch_suffix), e.photo.extension, e.photo.mime, e.photo.weight(now)) { e.photo.write(app, now, it, keepPlace, progress) } to UiText(if (passing(e.target)) R.string.photoedit_saved_documents else R.string.library_copy_saved_original_kept)
        }
    }

    fun saveVideo() {
        val e = video ?: return
        val cut = VideoCut(app, e.source, e.range, e.mute)
        save(e.target, UiText(R.string.retouch_saving_video)) { progress ->
            lateinit var result: VideoCut.Result
            val made = put(e.target, tr(R.string.library_suffix_edited), "mp4", "video/mp4", cut.weight) { result = cut.run(it, progress) }
            made to UiText(if (result.recompressed) R.string.retouch_video_recompressed else if (result.audioChanged) R.string.retouch_video_audio_changed else R.string.library_copy_saved_original_kept)
        }
    }

    private fun save(target: RetouchTarget, label: UiText, make: (Progress) -> Pair<Any, UiText>) {
        if (saving) return
        // ce n'è un'altra in corso: lo dice lui
        if (app.files.state.value == null) saving = true
        app.files.start(label) { progress ->
            try {
                val (made, message) = make(progress)
                app.scope.launch(Dispatchers.Main) { show(target, made) }
                Notice(message)
            } finally {
                app.scope.launch(Dispatchers.Main) { saving = false }
            }
        }
    }

    private fun put(t: RetouchTarget, word: String, extension: String, mime: String, size: Long, write: (File) -> Unit) =
        place(t.file, if (t.document != null) t.item.id else library.idOf(t.file), t.document?.id, t.volume, t.item.title, word, extension, mime, size, passing(t), write)

    /** Un file arrivato da un'altra app, da un archivio o da un'email: qui ce n'è solo una copia di passaggio. */
    internal fun passing(t: RetouchTarget) = t.document == null && net.maxeo.casadoc.convert.ConvertRun.passing(app.cacheDir, t.file)

    /**
     * Mette una copia accanto all'originale, che è [file] del telefono, la voce [item] di Documenti o l'allegato [item] di [document]; con [documents]
     * quella di un file del telefono va in Documenti. Dà il file del telefono, o l'id nella libreria o fra gli allegati.
     */
    internal fun place(file: File?, item: String?, document: String?, volume: File?, title: String, word: String, extension: String, mime: String, size: Long, documents: Boolean = false, write: (File) -> Unit): Any {
        val name = CopyName.base(title).take(CasadocFormat.MAX_TITLE - 25)
        fun free(taken: (String) -> Boolean) = generateSequence(1) { it + 1 }.map { if (it == 1) "$name ($word)" else "$name ($word $it)" }.first { !taken(it) }
        if (document == null && item == null && !documents) {
            val folder = file!!.parentFile!!
            return NewPlace.Phone(folder, volume!!).create(Library.fileName(free { File(folder, "$it.$extension").exists() }, ".$extension"), size, write)
        }
        val work = folder(app)
        // un allegato si copia dentro il suo documento: per un momento ce ne sono due
        if (app.cacheDir.roomLeft() < size * (if (document != null) 2 else 1) + FileOperations.RESERVE) throw FileProblem(FileOperations.NO_SPACE)
        val temp = File(work, UUID.randomUUID().toString())
        try {
            if (!work.isDirectory && !work.mkdirs()) throw FileProblem(FileOperations.NO_SPACE)
            write(temp)
            if (document != null) {
                val all = library.open(document).manifest.attachments
                val inside = all.firstOrNull { it.id == item }?.folder
                return temp.inputStream().use { library.addAttachment(document, it, free(all.map { x -> x.title }.toSet()::contains) + ".$extension", mime, inside) }
            }
            val place = if (item != null) library.folderOf(item) else model.folder.takeIf { !model.closed(it) }
            val taken = library.list().filter { it.folder == place }.mapNotNull { it.file?.name }.toSet()
            return library.createFile(temp, free { "$it.$extension" in taken } + ".$extension", place)
        } finally {
            temp.delete()
        }
    }

    // la copia prende il posto dell'originale nel visore, se è ancora lì
    private suspend fun show(t: RetouchTarget, made: Any) {
        val open = photo?.target === t || video?.target === t
        if (open) close()
        if (made is File) model.editing.changed(made) else app.changed()
        if (!open) return
        if (t.document != null) {
            model.pendingView = made as String
            return
        }
        val at = model.inner.indexOfFirst { t.file == it.file || t.file in it.siblings }
        if (at < 0) return
        val around = model.inner[at].siblings
        val shown = try {
            withContext(Dispatchers.IO) {
                val file = made as? File ?: library.file(made as String)!!
                model.innerOf(file, if (around.isEmpty()) around else around.flatMap { if (it == t.file) listOf(it, file) else listOf(it) })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        if (at < model.inner.size) model.inner[at] = shown
    }

    companion object {
        /** Dove nasce una copia prima di entrare nella libreria; si svuota anche quando l'app si riapre. */
        fun folder(context: Context) = File(context.cacheDir, "retouch")
    }
}
