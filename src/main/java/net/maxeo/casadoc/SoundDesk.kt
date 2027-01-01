package net.maxeo.casadoc

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.convert.media.SoundReader
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.CopyName
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.media.Mp4
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.soundedit.FileSource
import net.maxeo.casadoc.soundedit.SoundChapter
import net.maxeo.casadoc.soundedit.SoundChapters
import net.maxeo.casadoc.soundedit.SoundDraft
import net.maxeo.casadoc.soundedit.SoundDrafts
import net.maxeo.casadoc.soundedit.SoundEdits
import net.maxeo.casadoc.soundedit.SoundExport
import net.maxeo.casadoc.soundedit.SoundHost
import net.maxeo.casadoc.soundedit.SoundMaps
import net.maxeo.casadoc.soundedit.SoundMedia
import net.maxeo.casadoc.soundedit.SoundMix
import net.maxeo.casadoc.soundedit.SoundProject
import net.maxeo.casadoc.soundedit.SoundTags
import net.maxeo.casadoc.soundedit.SoundWork
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.io.IOException
import java.util.UUID

/** Gli audio che si stanno tagliando, sul telefono o in un browser: come si aprono, le loro bozze, e i file che ne escono. */
class SoundDesk(private val app: CasadocApp) : SoundMedia {
    val drafts = SoundDrafts(File(app.filesDir, "sound-edit"))
    val maps = SoundMaps(app, ::locked)
    private val library = app.library
    private val places = CopyPlaces(app)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private var keeping: Job? = null

    // due ore di audio tengono occupato un decodificatore per un po': una per volta
    @OptIn(ExperimentalCoroutinesApi::class)
    private val reader = Dispatchers.IO.limitedParallelism(1)

    // ---------------------------------------------------------------- le onde

    // quando è bloccata tutta l'app l'onda resta, come il resto: la si vede solo da qui
    private fun locked(file: File) = app.lock.run { scope == LockScope.FOLDERS && engaged && isLocked(file) }

    /** Da adesso l'onda di un file se ne va quando lui viene eliminato, e quando si chiude la cartella col lucchetto in cui sta. Dal thread principale. */
    fun follow() {
        app.scope.launch {
            merge(app.revision, app.files.revision).conflate().collect {
                withContext(Dispatchers.IO) { maps.tidy() }
                // mentre si lavora su tanti file basta ogni tanto
                delay(1000)
            }
        }
    }

    // ---------------------------------------------------------------- aprire

    /** L'audio [file] com'è, pronto da tagliare. Bloccante. */
    fun fresh(file: File, title: String, origin: PhotoPlace): (SoundHost) -> SoundWork {
        val start = SoundProject(listOf(SoundEdits.whole(file, length(file))))
        val chapters = mapOf(file to chapters(file))
        val marks = mapOf(file to mark(file))
        return { SoundWork(it, UUID.randomUUID().toString(), title, origin, file, start, chapters, marks) }
    }

    /** La bozza [id], ripresa da dov'era; lancia se non si può più. Bloccante. */
    fun resume(id: String): (SoundHost) -> SoundWork {
        val d = drafts.load(id)?.let(::found) ?: throw FileProblem(UiText(R.string.common_file_gone))
        val chapters = d.project.files.associateWith(::chapters)
        return { SoundWork(it, id, d.title, d.origin, d.file, d.project, chapters, d.marks, resumed = true) }
    }

    /** Le bozze che si possono riprendere, con la data: quelle che hanno perso un file no. Bloccante. */
    fun unfinished(): Map<SoundDraft, Long> = drafts.all().entries.mapNotNull { (d, at) -> found(d)?.let { it to at } }.toMap()

    /** In Documenti un file può aver cambiato nome: lo si ritrova dal suo posto. */
    private fun found(d: SoundDraft): SoundDraft? {
        val now = fileOf(d.origin)?.takeIf { it.isFile } ?: return null
        val p = if (now == d.file) d.project else SoundProject(d.project.pieces.map { if (it.file == d.file) it.copy(file = now) else it }, d.project.bed?.let { if (it.file == d.file) it.copy(file = now) else it })
        return if (p.files.all { it.isFile }) SoundDraft(d.id, d.title, d.origin, now, p, d.marks.mapKeys { if (it.key == d.file) now else it.key }) else null
    }

    /** Il file che sta in [p]; di un documento vale anche una registrazione. Bloccante. */
    fun fileOf(p: PhotoPlace): File? = if (p.nowhere) null else recording(p)?.second ?: app.photoDesk.fileOf(p)

    private fun recording(p: PhotoPlace): Pair<ManifestItem, File>? {
        val d = p.document?.takeIf(library::exists)?.let(library::open) ?: return null
        return d.manifest.audio.find { it.id == p.item }?.let { it to d.file(it.file) }
    }

    override fun length(file: File): Long {
        if (!file.isFile) throw FileProblem(UiText(R.string.common_file_gone))
        maps.known(file)?.let { return it.length }
        val said = try {
            SoundReader(app, file).use { it.duration }
        } catch (e: UnreadableException) {
            throw FileProblem(UiText(R.string.studio_no_audio, file.name))
        }
        // se non lo dice, lo si scopre solo leggendolo tutto
        val length = if (said > 0) said else maps.of(file) {}.length
        if (length < SoundEdits.SHORTEST) throw FileProblem(UiText(R.string.sound_too_short))
        return length
    }

    override fun mark(file: File) = Drafts.mark(file)
    override fun map(file: File) = maps.known(file)

    override fun chapters(file: File): List<SoundChapter> =
        if (FileTypes.extensionOf(file.name) in setOf("m4b", "m4a", "mp4")) Mp4.chapters(file).map { SoundChapter((it.start * 1_000_000).toLong(), it.title) } else emptyList()

    /** Legge tutti i file di [w] che ancora non si conoscono; intanto ci si può già lavorare. Dal thread principale. */
    fun measure(w: SoundWork) {
        if (w.reading != null || w.project.files.all { f -> maps.known(f)?.let { m -> w.project.run { pieces.none { it.file == f && it.total != m.length } && bed?.takeIf { it.file == f && it.total != m.length } == null } } == true }) return
        w.reading = 0f
        app.scope.launch(Dispatchers.Main) {
            try {
                // intanto se ne può aggiungere un altro
                val seen = HashSet<File>()
                while (true) {
                    val f = w.project.files.firstOrNull { it !in seen } ?: break
                    seen += f
                    var shown = 0f
                    val map = withContext(reader) {
                        try {
                            maps.of(f) { done ->
                                if (!w.open) throw CancellationException()
                                if (done - shown >= .01f) {
                                    shown = done
                                    app.scope.launch(Dispatchers.Main) { if (w.reading != null) w.reading = done }
                                }
                            }
                        } catch (e: IOException) {
                            AppLog.warning("CasadocSound", LogEvent.AUDIO_READ, e)
                            null
                        } catch (e: UnreadableException) {
                            null
                        }
                    }
                    if (!w.open) break
                    if (map == null) w.host.say(UiText(R.string.sound_no_wave, f.name)) else w.measured(f, map.length)
                }
            } finally {
                w.reading = null
            }
        }
    }

    // ---------------------------------------------------------------- la bozza

    /** Riscrive la bozza di [w], o la toglie se non c'è niente da riprendere. Dal thread principale. */
    fun keep(w: SoundWork) {
        val previous = keeping
        val d = if (w.changed) SoundDraft(w.id, w.title, w.origin, w.file, w.project, w.marks) else null
        keeping = app.scope.launch(writer) {
            previous?.join()
            if (d != null && w.project !== d.project && w.open) return@launch
            try {
                // entrato in cassaforte nel frattempo: non se ne scrive più niente
                if (d == null || !d.file.isFile) drafts.delete(w.id) else drafts.save(d)
            } catch (e: IOException) {
                AppLog.error("CasadocSound", LogEvent.FILE_IO, e)
                withContext(Dispatchers.Main) { w.host.say(UiText(R.string.studio_not_saved)) }
            }
        }
    }

    suspend fun flush() {
        keeping?.join()
    }

    /** [w] non si usa più; la bozza resta se c'è qualcosa da riprendere, e con [keep]. */
    suspend fun leave(w: SoundWork, keep: Boolean) {
        w.settle()
        w.open = false
        flush()
        if (!keep) withContext(writer) { drafts.delete(w.id) }
    }

    fun delete(id: String) {
        val previous = keeping
        keeping = app.scope.launch(writer) {
            previous?.join()
            drafts.delete(id)
        }
    }

    // ---------------------------------------------------------------- ascoltare e salvare

    /** Il suono di [p], campione per campione; senza [exact] si parte prima, e in qualche MP3 può mancare un niente. Bloccante. */
    fun mix(p: SoundProject, exact: Boolean) = SoundMix(p) { FileSource(app, it, maps.known(it), exact) }

    /** Il nome che avrà il file nuovo, senza estensione. Bloccante. */
    fun named(w: SoundWork, format: SaveFormat): String = spoken(w.origin, format)?.let { (d, _) -> recordingName(d, w.title, tr(R.string.sound_suffix)) } ?:
        places.placeName(w.origin.path?.let(::File), w.origin.item, w.origin.document, w.title, tr(R.string.sound_suffix), format.extension, w.origin.nowhere)

    /** Un file nuovo accanto all'originale, che non si tocca: [project] è quello di [w] com'era quando si è chiesto. Bloccante, e lungo. */
    fun save(w: SoundWork, project: SoundProject, format: SaveFormat, name: String?, progress: Progress): PhotoPlace {
        if (project.files.any { !it.isFile }) throw FileProblem(UiText(R.string.studio_missing_export))
        // quanto durano davvero, e i segni per trovare i pezzi al campione
        val measured = project.files.fold(project) { p, f -> SoundEdits.measured(p, f, maps.of(f) { progress.step((it * 300).toLong(), 1000, w.title) }.length) }
        val mix = mix(measured, exact = true)
        val title = name ?: w.title
        val word = if (name == null) tr(R.string.sound_suffix) else ""
        val own = SoundTags.of(w.file)
        val tags = SoundTags(own.title, own.artist, own.album, own.cover, SoundChapters.of(measured, w.chapters))
        val o = w.origin
        val size = SoundExport.bytes(format, measured.length, mix.rate, mix.channels) + (own.cover?.size ?: 0) * 2L
        fun write(target: File) = try {
            SoundExport.write(app, target, measured, format, tags, { FileSource(app, it, maps.known(it), exact = true) }, title, Progress { done, total, n -> progress.step(300 + done * 700 / total, 1000, n) })
        } catch (e: IOException) {
            if (e !is ShownProblem) AppLog.error("CasadocSound", LogEvent.AUDIO_SAVE, e)
            throw e
        }
        spoken(o, format)?.let { (d, a) -> return record(d, a, title, word, measured.length, size, ::write) }
        val made = places.place(o.path?.let(::File), o.item, o.document, o.volume?.let(::File), title, word, format.extension, FileTypes.mimeOf("x.${format.extension}") ?: "application/octet-stream", size, o.nowhere, write = ::write)
        return if (made is File) PhotoPlace(made.path, o.volume) else if (o.document != null) PhotoPlace(null, document = o.document, item = made as String) else PhotoPlace(null, item = made as String)
    }

    /** La registrazione da cui si è partiti, se quello che se ne fa può starle accanto: un documento fra le registrazioni non accetta tutti i formati. */
    private fun spoken(o: PhotoPlace, format: SaveFormat): Pair<String, ManifestItem>? = if (format == SaveFormat.FLAC) null else recording(o)?.let { o.document!! to it.first }

    private fun recordingName(document: String, title: String, word: String) =
        CopyName.free(if (word.isEmpty()) title else CopyName.base(title), word, library.open(document).manifest.audio.mapTo(HashSet()) { it.title }::contains)

    private fun record(document: String, from: ManifestItem, title: String, word: String, length: Long, size: Long, write: (File) -> Unit): PhotoPlace {
        val work = Retouching.folder()
        if (app.cacheDir.roomLeft() < size * 2 + FileOperations.RESERVE || !work.isDirectory && !work.mkdirs()) throw FileProblem(FileOperations.NO_SPACE)
        val item = UUID.randomUUID().toString()
        val temp = File(work, item)
        try {
            write(temp)
            library.addAudio(document, temp, item, recordingName(document, title, word), from.start, length / 1e6)
        } finally {
            temp.delete()
        }
        return PhotoPlace(null, document = document, item = item)
    }

    /** [files] entrano in cassaforte. Bloccante. */
    fun forget(files: Collection<File>) {
        files.forEach(maps::forget)
        drafts.forget(files)
    }
}
