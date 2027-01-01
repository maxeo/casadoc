package net.maxeo.casadoc

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.maxeo.casadoc.edit.SafeFile
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photo.decode.PhotoException
import net.maxeo.casadoc.photoedit.Added
import net.maxeo.casadoc.photoedit.DraftInfo
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.LayerFiles
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.PhotoWork
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.SaveChoice
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.Spot
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Le immagini a livelli aperte, sul telefono o in un browser: come nascono, le loro bozze, e i file che ne escono. */
class PhotoDesk(private val app: CasadocApp) {
    private val library = app.library
    val drafts = Drafts(File(app.filesDir, Drafts.FOLDER))
    private val places = CopyPlaces(app)

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val writer = Dispatchers.IO.limitedParallelism(1)
    private var keeping: Job? = null

    // quelle che si stanno aprendo: la loro bozza non c'è ancora, ma la cartella sì
    private val coming = ConcurrentHashMap.newKeySet<String>()

    /** Appena nata: i suoi punti, com'è, e quello che serve sapere del suo file. */
    class Born(val id: String, val store: PixelStore, val project: PhotoProject, val info: DraftInfo) {
        operator fun component1() = store
        operator fun component2() = project to info
    }

    /** Una bozza nuova con quello che legge [read]; se non riesce non ne resta niente. Bloccante. */
    fun begin(id: String, read: (PixelStore, File, Progress) -> Pair<PhotoProject, DraftInfo>): Born {
        coming += id
        try {
            drafts.tidy(coming)
            val folder = drafts.folder(id)
            val store = PixelStore(folder)
            try {
                val r = read(store, folder, Progress()).let { (p, i) -> p to i.copy(mark = markOf(i.origin)) }
                drafts.save(id, r.first, r.second)
                return Born(id, store, r.first, r.second)
            } catch (e: OutOfMemoryError) {
                throw FileProblem(RetouchPhoto.TOO_LARGE)
            } catch (e: PhotoException) {
                throw e
            } catch (e: IOException) {
                AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
                throw if (e is ShownProblem) e else FileProblem(UiText(R.string.photo_damaged))
            }
        } catch (e: Throwable) {
            drafts.delete(id)
            throw e
        } finally {
            coming -= id
        }
    }

    /** I file di cui [i] ha dentro i punti, e quello che riscrive. */
    fun using(i: DraftInfo): List<File> = listOfNotNull(i.origin.takeIf { !it.nowhere }, i.target).mapNotNull(::fileOf) + i.added.map { it.file }

    /** Il contenuto di adesso del file in [p]; null se non ne ha uno suo. */
    private fun markOf(p: PhotoPlace) = if (p.nowhere || p.clip != null) null else try {
        fileOf(p)?.let(Drafts::mark)
    } catch (e: IOException) {
        null
    }

    /** In [w] sta entrando [file]: la bozza se lo ricorda, se è un file del telefono o di Documenti; se no ricorda che non si sa. Da un altro thread. */
    fun taking(w: PhotoWork, file: File) {
        if (library.projects?.base?.let { ProjectPlace.spot(file, it) }.let { it !is Spot.Phone && it !is Spot.Document }) return takingUnknown(w)
        val one = Added(file, Drafts.mark(file))
        app.scope.launch { if (one !in w.info.added) w.info = w.info.copy(added = w.info.added + one) }
    }

    /** In [w] sta entrando una foto che non si sa da quale file viene, come quelle scelte col selettore di Android. */
    fun takingUnknown(w: PhotoWork) {
        app.scope.launch { if (!w.info.unknown) w.info = w.info.copy(unknown = true) }
    }

    /** Il file coi livelli [file]; con [own] salvando si può riscrivere lui, se non se ne perde niente. Bloccante. */
    fun layered(file: File, title: String, place: PhotoPlace, own: Boolean, store: PixelStore, progress: Progress): Pair<PhotoProject, DraftInfo> {
        if (!file.isFile) throw FileProblem(UiText(R.string.common_file_gone))
        val opened = LayerFiles.open(file, store) { progress.step((it * 1000).toLong(), 1000, "") }
        val o = Painter(store).use { opened.checked(store, it, tr(R.string.photoedit_layer_as_it_was)) }
        val named = o.project.copy(layers = o.project.layers.map { if (it.name.isEmpty()) it.copy(name = tr(R.string.photoedit_layer_photo)) else it })
        val format = SaveFormat.ofLayers(file)
        // un file di cui si perderebbe qualcosa non si riscrive: si salva una copia
        val rewritten = own && o.lost.isEmpty() && file.extension.lowercase() == format?.extension
        return named to DraftInfo(title, place, if (rewritten) place else null, format, if (rewritten) Drafts.stamp(file) else null, o.lost)
    }

    /** La foto [file] com'è, in un livello. Bloccante. */
    fun plain(file: File, title: String, place: PhotoPlace, store: PixelStore, folder: File, progress: Progress): Pair<PhotoProject, DraftInfo> {
        val photo = RetouchPhoto.open(app, file)
        val ref = PhotoFiles.bring(app, photo, store, photo.wide, progress)
        val exif = photo.data.exif?.bytes?.also { File(folder, "exif.bin").writeBytes(it) }
        return PhotoFiles.project(ref, Retouch(), photo.wide, tr(R.string.photoedit_layer_photo), "") to DraftInfo(title, place, exif = exif != null)
    }

    // ---------------------------------------------------------------- la bozza

    /** Riscrive la bozza di [w]; se non si riesce lo dice a chi ospita. Dal thread principale. */
    fun keep(w: PhotoWork) {
        val (project, info) = w.project to w.info
        val previous = keeping
        keeping = app.scope.launch(writer) {
            previous?.join()
            // l'ultimo stato può essere già più avanti: si scrive solo quello
            if (w.project !== project && w.open) return@launch
            try {
                drafts.save(w.id, project, info)
            } catch (e: Exception) {
                AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
                w.host.say(UiText(R.string.studio_not_saved))
            }
        }
    }

    /** Aspetta che l'ultimo passo sia su disco. */
    suspend fun flush() {
        keeping?.join()
    }

    /** [w] non si usa più: i lavori in corso si buttano, e la bozza resta solo con [keep]. */
    fun leave(w: PhotoWork, keep: Boolean) {
        w.open = false
        app.scope.launch(writer) {
            keeping?.join()
            w.store.close()
            if (!keep) drafts.delete(w.id)
        }
    }

    fun delete(id: String) {
        app.scope.launch(writer) { drafts.delete(id) }
    }

    // ---------------------------------------------------------------- i file che ne escono

    fun fileOf(p: PhotoPlace): File? = if (p.path != null) File(p.path) else if (p.document != null) library.attachment(p.document, p.item!!) else library.file(p.item!!)

    /** Scrive [project] in un file di passaggio e lo dà a [put]. Bloccante. */
    fun <T> write(w: PhotoWork, project: PhotoProject, choice: SaveChoice, progress: Progress, put: (File) -> T): T {
        val work = Retouching.folder()
        val temp = File(work, UUID.randomUUID().toString())
        try {
            if (!work.isDirectory && !work.mkdirs()) throw FileProblem(FileOperations.NO_SPACE)
            PhotoFiles.write(project, w.store, choice, temp, work, drafts.exif(w.id).takeIf { w.info.exif && it.isFile }?.readBytes(), progress)
            w.written = Drafts.mark(temp)
            return put(temp)
        } finally {
            temp.delete()
        }
    }

    /** Mette [temp] al posto del file da riscrivere; falso se intanto l'ha cambiato qualcun altro. */
    fun rewrite(info: DraftInfo, temp: File): Boolean {
        val target = checkNotNull(info.target)
        val still = { f: File -> Drafts.stamp(f) == info.stamp }
        return when {
            target.path != null -> SafeFile.replace(File(target.path), temp.length(), { out -> temp.inputStream().use { it.copyTo(out, 1 shl 16) } }, still)
            target.document != null -> library.replaceAttachment(target.document, target.item!!, temp, still)
            else -> {
                // il testo riconosciuto si ritrova dal contenuto: quello di adesso, dopo, non lo cercherebbe più nessuno
                library.file(target.item!!)?.let(app.ocr::forget)
                library.replaceFile(target.item, temp, still)
            }
        }
    }

    /** Un file nuovo accanto a quello di partenza; uno coi livelli, fatto da una foto del telefono, va in Documenti, nella cartella [home]. */
    fun fresh(info: DraftInfo, temp: File, choice: SaveChoice, home: () -> String? = { null }): PhotoPlace {
        val o = info.origin
        val made = places.place(
            // un nome scelto resta com'è; quello proposto prende la parola che lo distingue
            file = o.path?.let(::File), item = o.item, document = o.document, volume = o.volume?.let(::File), title = choice.name ?: info.title, word = if (choice.name == null) tr(R.string.retouch_suffix) else "",
            extension = choice.extension, mime = choice.mime,
            size = temp.length(), documents = toDocuments(o, choice.layers), home = home,
        ) { target -> if (!temp.renameTo(target)) temp.copyTo(target, overwrite = true) }
        return if (made is File) PhotoPlace(made.path, o.volume) else if (o.document != null) PhotoPlace(null, document = o.document, item = made as String) else PhotoPlace(null, item = made as String)
    }

    private fun toDocuments(o: PhotoPlace, layers: Boolean) = o.nowhere || layers && File(o.path.orEmpty()).extension.lowercase() !in PhotoEditor.LAYERED

    /** Il nome che avrà il file nuovo, chiesto alla stessa regola che lo crea. */
    fun named(info: DraftInfo, typed: String?, extension: String, layers: Boolean, home: () -> String? = { null }): String = info.origin.let { o ->
        places.placeName(o.path?.let(::File), o.item, o.document, typed ?: info.title, if (typed == null) tr(R.string.retouch_suffix) else "", extension, toDocuments(o, layers), home)
    }

    /**
     * [project] di [w] è nel file [place]: da adesso si continua lì. Un'immagine finita invece non ha i livelli, e quello che si è fatto resta da salvare.
     * Vero se intanto non è cambiato altro. Dal thread principale.
     */
    fun saved(w: PhotoWork, project: PhotoProject, place: PhotoPlace, choice: SaveChoice): Boolean {
        val same = w.project === project
        w.info = if (choice.layers) w.info.copy(target = place, format = choice.format, stamp = fileOf(place)?.let(Drafts::stamp), changed = !same, lost = emptySet(), mark = if (place == w.info.origin) w.written else w.info.mark) else w.info.copy(changed = w.info.changed && !same)
        keep(w)
        return same
    }
}
