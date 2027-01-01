package net.maxeo.casadoc

import android.content.Context
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.camera.*
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.MediaScan
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.createVideo
import net.maxeo.casadoc.library.writeVideo
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.pages.Appearance
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.edit.baseName
import net.maxeo.casadoc.video.*
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** Che cosa diventa una ripresa finita. */
internal enum class VideoResult { CASADOC, SIMPLE }

/** Tiene insieme la destinazione, la conferma e la risposta anche quando Android ricrea l'attività. */
class CameraMaking(private val model: AppViewModel, private val saved: SavedStateHandle) {
    private val app = model.app
    private val pending = app.getSharedPreferences("camera", Context.MODE_PRIVATE)
    private val work = File(app.filesDir, "shots/video")
    internal var request by mutableStateOf(saved.get<ArrayList<String>>(REQUEST)?.let(CameraRequest::decode))
        private set
    internal var review by mutableStateOf<VideoProject?>(null)
        private set
    internal var photoFilter by mutableStateOf(saved.get<String>(EFFECT)?.let(CameraFilter::decode))
        private set
    /** Con un filtro si salva anche la foto senza: di suo sì, e poi come l'ultima volta. */
    internal var keepPlain by mutableStateOf(pending.getBoolean(PLAIN, true))
        private set
    /** Dove una seconda foto ha un posto: nell'immagine aperta nell'editor se ne aggiunge una sola. */
    internal val offersPlain get() = photoFilter?.visible == true && request?.owner.let { it == CameraOwner.NEW_PHOTO || it == CameraOwner.ATTACHMENT }
    /** Le foto della raffica già salvate col filtro, e non ancora senza. */
    private val halves = mutableSetOf<File>()
    internal val photoFormat get() = saved.get<String>(FORMAT)?.let(PhotoFormat::valueOf) ?: PhotoFormat.CLASSIC
    /** Le foto di una raffica fra cui scegliere, e se vanno girate come allo specchio. */
    internal var series by mutableStateOf(request?.takeIf { it.step == CameraStep.REVIEW && it.owner == CameraOwner.NEW_PHOTO }?.let { burstFiles(it.file) }.orEmpty())
        private set
    internal val seriesMirror get() = saved.get<Boolean>(MIRROR) == true
    /** Quella proposta è l'ultima usata. */
    internal var videoResult by mutableStateOf(VideoResult.entries.firstOrNull { it.name == pending.getString(RESULT, null) } ?: VideoResult.CASADOC)
    internal var progress by mutableFloatStateOf(0f)
        private set
    internal var finishing by mutableStateOf(false)
        private set
    private var operation: Progress? = null
    internal val canCancelFinish get() = operation != null
    private var preparing = false
    internal val burstCount get() = request?.pagesTaken ?: 0
    internal val lastPage get() = request?.lastPage
    /** L'ultima pagina scattata com'è nella bozza, col suo aspetto. */
    internal val lastShot get() = lastPage?.let { file -> model.photoPdf.photos.lastOrNull { it.file == file } }
    internal val pageLook get() = model.photoPdf.shotLook
    internal fun choosePageLook(look: Appearance) = model.photoPdf.chooseShotLook(look)

    // da un browser non si riprende e non si scatta: quello che c'è è del telefono
    init {
        if (model.viewer == null) recover()
    }

    private fun recover() {
        val kept = KeptCapture.find(work)
        if (kept != null && request.let { it == null || it.file == kept.request.file }) {
            saved[NAME] = kept.name
            saved[PLACE] = ArrayList(kept.place)
            review = kept.project
            remember(kept.request)
        } else if (request?.let { it.owner == CameraOwner.NEW_VIDEO && it.step == CameraStep.REVIEW && it.file.length() == 0L } == true) {
            remember(null) // già salvata, e i filmati sono al loro posto
        }
        val current = request
        pending.getString(SHOT, null)?.let(::File)?.takeIf { it != current?.file }?.let(::discard)
        if (current?.step == CameraStep.LIVE) {
            if (current.burst && current.file.isFile && model.photoPdf.name != null) {
                model.photoPdf.addShot(current.file, true)
                remember(current.withPage(model.photoPdf.shot()))
            } else discard(current.file, forget = false)
        }
    }

    private fun remember(next: CameraRequest?) {
        saved[REQUEST] = next?.encode()
        request = next
    }

    private fun discard(file: File, forget: Boolean = true) {
        file.delete()
        captureAside(file).delete()
        developedFile(file).delete()
        developedFile(file, plain = true).delete()
        burstFiles(file).forEach { it.delete() }
        KeptCapture.file(videoWork(file)).delete()
        recordingFiles(videoWork(file)).forEach { it.delete() }
        if (forget && pending.getString(SHOT, null) == file.path) pending.edit().remove(SHOT).apply()
    }

    private fun videoWork(file: File) = File(work, file.name)

    internal fun recordingFile(): File? = request?.file?.let {
        work.mkdirs()
        videoWork(it)
    }

    fun start(video: Boolean, name: String, place: NewPlace) = model.task {
        if (request != null || finishing || preparing) return@task
        begin(video, name, place)
    }

    /** Da foto a video o al contrario, prima di aver ripreso qualcosa: cambia il file che si aspetta. */
    internal fun switch(video: Boolean) = model.task {
        val current = request?.takeIf { it.switchable } ?: return@task
        if (finishing || preparing || (current.owner == CameraOwner.NEW_VIDEO) == video) return@task
        val (from, to) = if (video) NewFile.PHOTO to NewFile.VIDEO else NewFile.VIDEO to NewFile.PHOTO
        val name = saved.get<String>(NAME).orEmpty().substringBeforeLast('.')
        // il nome proposto dice «Foto» o «Video»: quello scritto a mano resta
        begin(video, if (name.startsWith(baseName(from))) baseName(to) + name.removePrefix(baseName(from)) else name,
            NewPlace.decode(checkNotNull(saved.get<ArrayList<String>>(PLACE))))
        discard(current.file)
    }

    private suspend fun begin(video: Boolean, name: String, place: NewPlace) {
        preparing = true
        try {
            val extension = if (video) "mp4" else "jpg"
            val file = withContext(Dispatchers.IO) {
                val made = when (place) {
                    is NewPlace.Phone -> place.shot(extension)
                    is NewPlace.Documents -> File(File(app.filesDir, "shots").also { it.mkdirs() }, "${UUID.randomUUID()}.$extension")
                }
                pending.edit().putString(SHOT, made.path).commit()
                made
            }
            saved[NAME] = Library.fileName(name, ".$extension")
            saved[PLACE] = place.encoded()
            remember(CameraRequest(if (video) CameraOwner.NEW_VIDEO else CameraOwner.NEW_PHOTO, file))
        } finally {
            preparing = false
        }
    }

    internal fun attach(document: String) {
        if (request != null || finishing || preparing) return
        val file = model.cameraFile()
        pending.edit().putString(SHOT, file.path).apply()
        remember(CameraRequest(CameraOwner.ATTACHMENT, file, document))
    }

    internal fun pages() {
        if (request != null || finishing || preparing) return
        val making = model.photoPdf
        remember(CameraRequest(CameraOwner.PAGES, making.shot()))
    }

    /** Una foto da aggiungere all'immagine aperta nell'editor. */
    internal fun layer() {
        if (request != null || finishing || preparing) return
        val file = model.cameraFile()
        pending.edit().putString(SHOT, file.path).apply()
        remember(CameraRequest(CameraOwner.LAYER, file))
    }

    internal fun fallback() {
        request?.next(CameraStep.FALLBACK)?.let(::remember)
    }

    internal fun launchFallback(): CameraRequest? =
        request?.next(CameraStep.EXTERNAL)?.also(::remember)

    internal fun externalResult(done: Boolean) {
        val current = request ?: return
        if (current.step == CameraStep.EXTERNAL || current.step == CameraStep.FALLBACK) complete(current, current.result(done))
    }

    internal fun photographed(file: File, format: PhotoFormat, filter: CameraFilter?) {
        val current = request?.takeIf { it.captured(file) }
        if (current == null) {
            if (model.photoPdf.photos.none { it.file == file }) file.delete()
            return
        }
        if (current.burst) {
            model.photoPdf.addShot(file, true)
            remember(current.withPage(model.photoPdf.shot()))
        } else {
            saved[FORMAT] = format.name
            changeFilter(filter)
            remember(current.next(CameraStep.REVIEW))
        }
    }

    internal fun burstTaken(file: File, shots: List<File>, format: PhotoFormat, filter: CameraFilter?, mirror: Boolean) {
        val current = request?.takeIf { it.captured(file) }
        if (current == null) {
            shots.forEach { it.delete() }
            return
        }
        saved[FORMAT] = format.name
        saved[MIRROR] = mirror
        changeFilter(filter)
        series = shots
        remember(current.next(CameraStep.REVIEW))
    }

    /** Tiene le foto [chosen] della raffica e butta le altre. Se qualcosa va male, restano da scegliere quelle non ancora al loro posto. */
    internal fun keep(chosen: List<File>) = model.task {
        val current = request?.takeIf { it.step == CameraStep.REVIEW } ?: return@task
        val format = photoFormat.takeIf { it != PhotoFormat.CLASSIC }
        val filter = photoFilter?.takeIf { it.visible }
        val both = keepPlain && offersPlain
        val mirror = seriesMirror
        val name = checkNotNull(saved.get<String>(NAME)).removeSuffix(".jpg")
        val place = NewPlace.decode(checkNotNull(saved.get<ArrayList<String>>(PLACE)))
        val phone = mutableListOf<File>()
        var count = 0
        var missed = false
        val done = try {
            working(current.file) { progress ->
                chosen.forEachIndexed { i, shot ->
                    progress.step(i.toLong(), chosen.size.toLong(), name)
                    val title = if (i == 0) name else "$name ${i + 1}"
                    val ready = developedFile(shot)
                    val plain = developedFile(shot, plain = true)
                    try {
                        val half = shot in halves
                        val made = if (half) Developed(shot, true) else develop(shot, ready, format, filter, app.freeMemory(), mirror)
                        val other = if (half || made.filtered && both) develop(shot, plain, format, null, app.freeMemory(), mirror) else null
                        if (!half) {
                            land(app, made.file, title, place)?.let(phone::add)
                            count++
                        }
                        if (other != null) {
                            halves += shot
                            land(app, other.file, plainName(title), place)?.let(phone::add)
                            count++
                        }
                        if (filter != null && !made.filtered) missed = true
                        // quello che non è stato spostato qui non serve più
                        shot.delete()
                        halves -= shot
                    } finally {
                        ready.delete()
                        plain.delete()
                    }
                }
            }
        } finally {
            series = withContext(Dispatchers.IO) { burstFiles(current.file) }
            phone.forEach(model.editing::changed)
        }
        if (done == null) return@task
        remember(null)
        clearReview()
        discard(current.file)
        if (place is NewPlace.Documents) app.changed()
        model.say(if (missed) UiText(R.string.cam_filter_failed) else UiText.plural(R.plurals.cam_burst_saved, count, count))
    }

    /** Dove va una foto scattata mentre si registra: accanto al video che si sta facendo. */
    internal val snaps get() = Snapshots(app, NewPlace.decode(checkNotNull(saved.get<ArrayList<String>>(PLACE))))

    /** La ripresa finita: un pezzo, o più pezzi di fila se la seconda fotocamera si è accesa e spenta. */
    internal fun recorded(clips: List<Clip>) {
        val current = request?.takeIf { it.step == CameraStep.LIVE && videoWork(it.file) == clips.firstOrNull()?.file } ?: return
        val name = saved.get<String>(NAME).orEmpty()
        val project = VideoProject(VideoProjects.newId(), name.removeSuffix(".mp4"), clips)
        val next = checkNotNull(current.next(CameraStep.REVIEW))
        runCatching { KeptCapture(next, name, saved.get<ArrayList<String>>(PLACE).orEmpty(), project).write(KeptCapture.file(videoWork(current.file))) }
            .onFailure { AppLog.warning("Camera2", LogEvent.FILE_IO, it) }
        review = project
        remember(next)
    }

    internal fun changeFilter(filter: CameraFilter?) {
        saved[EFFECT] = filter?.encode()
        photoFilter = filter
    }

    internal fun keepPlain(on: Boolean) {
        keepPlain = on
        pending.edit().putBoolean(PLAIN, on).apply()
    }

    internal fun retake() {
        if (finishing) return
        val current = request ?: return
        val next = current.next(CameraStep.LIVE) ?: return
        discard(current.file, forget = false)
        clearReview()
        remember(next)
    }

    internal fun cancel() {
        if (finishing) {
            operation?.cancel()
            return
        }
        request?.let { complete(it, false) }
    }

    internal fun use() {
        val current = request?.takeIf { it.result(true) } ?: return
        val project = review
        val format = photoFormat
        val filter = photoFilter?.takeIf { it.visible }
        when {
            project != null -> finishVideo(current, project, videoResult)
            format == PhotoFormat.CLASSIC && filter == null -> complete(current, true)
            else -> prepare(current, format, filter)
        }
    }

    /**
     * Le riprese si buttano solo quando il risultato è al suo posto e controllato: fino ad allora, se va male, si torna alla conferma.
     * Con [montage] il documento si apre nell'editor.
     */
    private fun finishVideo(current: CameraRequest, project: VideoProject, result: VideoResult, montage: Boolean = false) = model.task {
        val name = checkNotNull(saved.get<String>(NAME)).removeSuffix(".mp4")
        val place = NewPlace.decode(checkNotNull(saved.get<ArrayList<String>>(PLACE)))
        val made = working(current.file) { progress ->
            if (project.files.any { it.length() == 0L }) throw FileProblem(UiText(R.string.library_camera_empty))
            when (result) {
                VideoResult.CASADOC -> casadoc(project, name, place, progress)
                VideoResult.SIMPLE -> simple(project, name, place, progress, captureAside(current.file))
            }
        } ?: return@task
        if (!montage) pending.edit().putString(RESULT, result.name).apply()
        remember(null)
        clearReview()
        discard(current.file)
        project.files.forEach { it.delete() }
        when (made) {
            is Made.Entry -> if (montage) {
                app.changed()
                model.studio.open = made.id
            } else model.openEntry(made.id)
            is Made.Phone -> {
                model.editing.changed(made.file)
                model.say(UiText(R.string.library_saved_as, made.file.name))
            }
        }
    }

    private sealed interface Made {
        class Entry(val id: String) : Made
        class Phone(val file: File) : Made
    }

    private fun casadoc(project: VideoProject, name: String, place: NewPlace, progress: Progress): Made = when (place) {
        is NewPlace.Documents -> Made.Entry(app.library.createVideo(project, name, place.folder, take = true, progress, model.studio::cover))
        is NewPlace.Phone -> Made.Phone(place.create(Library.fileName(name, CasadocFormat.EXTENSION), project.files.sumOf { it.length() } + MARGIN) { target ->
            app.library.writeVideo(project, name, target, progress, model.studio::cover)
        })
    }

    private fun simple(project: VideoProject, name: String, place: NewPlace, progress: Progress, aside: File): Made {
        val file = Library.fileName(name, ".mp4")
        project.asRecorded?.let { track ->
            return when (place) {
                is NewPlace.Documents -> Made.Entry(app.library.createFile(track, file, place.folder))
                is NewPlace.Phone -> Made.Phone(place.create(file, track.length()) { target -> copy(track, target, progress, name) })
            }
        }
        val export = MontageExport(app, Sources(app), project, false)
        val size = export.plan.bytes * 13 / 10 + MARGIN
        return when (place) {
            is NewPlace.Documents -> {
                if (app.filesDir.usableSpace < size) throw StorageException(UiText(CasadocReader.NO_SPACE))
                export.writeTo(aside, progress)
                Made.Entry(app.library.createFile(aside, file, place.folder))
            }
            is NewPlace.Phone -> Made.Phone(place.create(file, size) { export.writeTo(it, progress) })
        }
    }

    private fun copy(from: File, to: File, progress: Progress, name: String) {
        val size = from.length()
        var done = 0L
        from.inputStream().use { input ->
            FileOutputStream(to).use { out ->
                val buffer = ByteArray(1 shl 18)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    progress.step(done, size, name)
                }
                out.fd.sync()
            }
        }
        if (to.length() != size) throw FileProblem(UiText(R.string.files_cannot_write_here))
    }

    internal fun edit() {
        val current = request?.takeIf { it.step == CameraStep.REVIEW } ?: return
        val project = review ?: return
        // in Documenti la ripresa resta un documento della sua cartella, che può essere protetta: non passa dalla galleria
        if (saved.get<ArrayList<String>>(PLACE)?.let(NewPlace::decode) is NewPlace.Documents) {
            finishVideo(current, project, VideoResult.CASADOC, montage = true)
            return
        }
        model.task {
            if (finishing) return@task
            finishing = true
            try {
                val editorProject = withContext(Dispatchers.IO) { publishProject(project) }
                complete(current, false)
                model.studio.capturedProject = editorProject.id
                model.studio.open = editorProject.id
            } finally {
                finishing = false
            }
        }
    }

    private fun publishProject(project: VideoProject): VideoProject {
        val place = NewPlace.Phone(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "CasaDoc"),
            Environment.getExternalStorageDirectory())
        val made = mutableListOf<File>()
        fun store(file: File, title: String): File =
            place.create(Library.fileName(title, ".mp4"), file.length()) { target ->
                file.inputStream().use { input -> target.outputStream().use { input.copyTo(it) } }
            }.also(made::add)
        return try {
            // da una ripresa possono venire più pezzi: ogni traccia si mette via una volta sola
            val stored = project.files.withIndex().associate { (i, file) -> file to store(file, if (i == 0) project.name else "${project.name} ${i + 1}") }
            model.studio.projects.save(project.withFiles(stored::getValue))
                .also { MediaScan.scan(app, made.map { file -> file.path }.toTypedArray()) }
        } catch (e: Exception) {
            made.forEach { it.delete() }
            throw e
        }
    }

    /** Lo scatto non si tocca: la foto col taglio e col filtro, e quella senza, si fanno accanto e poi vanno al loro posto. */
    private fun prepare(current: CameraRequest, format: PhotoFormat, filter: CameraFilter?) = model.task {
        val both = keepPlain && offersPlain
        val (made, plain) = working(current.file) { progress ->
            val made = develop(current.file, developedFile(current.file), format, filter, app.freeMemory())
            val plain = if (made.filtered && both) develop(current.file, developedFile(current.file, plain = true), format, null, app.freeMemory()) else null
            progress.step(1, 1, "")
            made to plain
        } ?: return@task
        complete(current, true, made.file, plain?.file, UiText(R.string.cam_filter_failed).takeIf { filter != null && !made.filtered })
    }

    /** Fa [block] con l'avanzamento e «Annulla»; null se si è annullato, e si torna alla conferma con gli originali. */
    private suspend fun <T : Any> working(file: File, block: (Progress) -> T): T? {
        if (finishing) return null
        finishing = true
        progress = 0f
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        return try {
            model.jobs.alongside(UiText(R.string.cam_saving), { done, total -> handler.post { progress = done.toFloat() / total.coerceAtLeast(1) } }) {
                operation = it
                withContext(Dispatchers.IO) { block(it) }
            }
        } catch (_: CancellationException) {
            null
        } finally {
            captureAside(file).delete()
            finishing = false
            operation = null
        }
    }

    private fun clearReview() {
        review = null
        series = emptyList()
        saved[MIRROR] = null
        saved[FORMAT] = null
        changeFilter(null)
    }

    /** [ready] è la foto da mettere al suo posto e [plain] quella senza filtro, se si tiene; [note] è quello che si dice alla fine invece di «Salvata». */
    private fun complete(current: CameraRequest, done: Boolean, ready: File = current.file, plain: File? = null, note: UiText? = null) {
        if (request != current) return
        val filter = photoFilter
        val format = photoFormat
        remember(null)
        clearReview()
        val file = current.file
        if (current.burst) {
            model.photoPdf.addShot(file, done)
            captureAside(file).delete()
        } else if (!done) {
            discard(file)
        } else if (current.owner == CameraOwner.LAYER) {
            finishing = true
            model.photoEditor.shot(ready) {
                discard(file)
                finishing = false
                note?.let(model::say)
            }
        } else if (current.owner == CameraOwner.ATTACHMENT) {
            finishing = true
            model.task {
                var landed = false
                try {
                    model.attachCamera(checkNotNull(current.document), ready, plain) { landed = true }
                    discard(file)
                    model.say(note ?: UiText(R.string.library_photo_attached))
                } catch (e: Exception) {
                    // le copie preparate si rifanno: lo scatto resta, e si torna alla conferma
                    listOfNotNull(ready, plain).forEach { if (it != file) it.delete() }
                    backToReview(current, format, filter, landed)
                    throw e
                } finally {
                    finishing = false
                }
            }
        } else {
            val name = checkNotNull(saved.get<String>(NAME))
            val place = NewPlace.decode(checkNotNull(saved.get<ArrayList<String>>(PLACE)))
            finishing = true
            model.task {
                var landed = false
                try {
                    if (withContext(Dispatchers.IO) { ready.length() } == 0L) throw FileProblem(UiText(R.string.library_camera_empty))
                    when (place) {
                        is NewPlace.Documents -> {
                            val id = withContext(Dispatchers.IO) { app.library.createFile(ready, name, place.folder) }
                            landed = true
                            if (plain != null) withContext(Dispatchers.IO) { land(app, plain, plainName(name.removeSuffix(".jpg")), place) }
                            model.openEntry(id)
                            note?.let(model::say)
                        }
                        is NewPlace.Phone -> {
                            val made = withContext(Dispatchers.IO) { place.land(ready, name) }
                            landed = true
                            model.editing.changed(made)
                            if (plain != null) model.editing.changed(withContext(Dispatchers.IO) { place.land(plain, Library.fileName(plainName(name.removeSuffix(".jpg")), ".jpg")) })
                            model.say(note ?: if (plain != null) UiText.plural(R.plurals.cam_burst_saved, 2, 2) else UiText(R.string.library_saved_as, made.name))
                        }
                    }
                    discard(file)
                } catch (e: Exception) {
                    backToReview(current, format, filter, landed)
                    throw e
                } finally {
                    finishing = false
                }
            }
        }
    }

    /** Lo scatto si butta solo quando è al suo posto: se va male si torna alla conferma. [landed]: la foto col filtro c'è già. */
    private fun backToReview(current: CameraRequest, format: PhotoFormat, filter: CameraFilter?, landed: Boolean) {
        if (current.file.length() > 0) {
            saved[FORMAT] = format.name
            // quella col filtro c'è già: resta da salvare solo quella senza
            changeFilter(filter.takeIf { !landed })
            remember(current.copy(step = CameraStep.REVIEW))
        } else discard(current.file)
    }

    companion object {
        /** Le foto scattate per un documento o per l'editor e rimaste indietro: serve solo quella che si sta facendo. Bloccante. */
        fun tidy(app: CasadocApp) {
            val left = File(app.cacheDir, "camera").listFiles().orEmpty()
            // letta dopo l'elenco: di una scattata adesso si sa già il nome
            val now = app.getSharedPreferences("camera", Context.MODE_PRIVATE).getString(SHOT, null)?.let { File(it).nameWithoutExtension }
            for (f in left) if (now == null || !f.name.startsWith(now)) f.delete()
        }

        private const val SHOT = "cameraShot"
        private const val RESULT = "videoResult"
        private const val PLAIN = "keepPlainPhoto"
        private const val MARGIN = 8L shl 20
        private const val REQUEST = "cameraRequest"
        private const val EFFECT = "cameraPhotoEffect"
        private const val MIRROR = "cameraPhotoMirror"
        private const val FORMAT = "cameraPhotoFormat"
        private const val NAME = "cameraName"
        private const val PLACE = "cameraPlace"
    }
}
