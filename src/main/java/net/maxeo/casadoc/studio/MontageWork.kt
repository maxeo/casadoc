package net.maxeo.casadoc.studio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.commands.Command
import net.maxeo.casadoc.commands.Order
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.video.AutoGrade
import net.maxeo.casadoc.video.Captions
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.Freeze
import net.maxeo.casadoc.video.History
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PhotoEdits
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoDocument
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.SourceInfo
import net.maxeo.casadoc.video.ZoneEdits
import java.io.File
import kotlinx.coroutines.CancellationException
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.studio.VideoCommands

/** Quello che si è copiato: un tratto della striscia A, o un pezzo di un'altra traccia. */
sealed interface Copied {
    val files: List<File>

    class Span(val clips: List<Clip>) : Copied {
        override val files get() = clips.flatMap { it.files }
    }

    class Piece(val over: Overlay) : Copied {
        override val files get() = over.files
    }
}

/** Il fotogramma da fermare, già salvato, con quello dell'altra ripresa; [length] è la durata del suo file, e gli altri due quando cominciano. */
class Frozen(val picture: File, val other: File?, val length: Long, val shown: Long?, val otherShown: Long?)

/** Quello che si legge dai file di un montaggio. Tutto bloccante, tranne [known]. */
interface MontageMedia {
    /** Quanto dura [file], se si è già letto; null se non ancora. */
    fun known(file: File): Long?
    fun length(file: File): Long
    fun info(file: File): SourceInfo?

    /** La luce che serve a un pezzo; null se va già bene. */
    fun light(file: File, still: Boolean, start: Long, end: Long, effects: List<Effect>): Light?

    /** Il fotogramma del montaggio all'istante [at]; null se non si riesce. */
    fun freeze(p: VideoProject, at: Long): Frozen?
    fun unused(files: List<File>)
}

/** Chi tiene aperto un montaggio: dove si salva, e dove finiscono avvisi ed errori. Si chiama dal thread principale. */
interface MontageHost {
    val media: MontageMedia

    /** Resta anche cambiando montaggio. */
    var copied: Copied?

    /** Il montaggio è cambiato: si riscrive. */
    fun save(w: MontageWork, p: VideoProject)
    fun say(text: UiText)

    /** Un lavoro che può non riuscire: gli errori li dice chi ospita. */
    fun task(block: suspend () -> Unit): Job

    /** Fa [block] su un altro thread, e se dura fa vedere che si aspetta. */
    suspend fun <T> waiting(label: UiText, block: () -> T): T

    /** Il file che chi ospita chiama [name]; bloccante. */
    fun file(name: String): File

    /** Apre la fotocamera per aggiungere in fondo. */
    fun record()
}

/** Chi guarda una sessione, e si aggiorna. */
fun interface MontageWatcher {
    fun changed()
}

/**
 * Un montaggio aperto, senza schermata: i passi fatti e il gesto in corso. Lo usano l'editor del telefono e quello nel browser, e si cambia solo coi comandi di
 * [VideoCommands]. Che cosa è scelto e dove si è lo sa chi guarda. Tutto dal thread principale.
 */
class MontageWork(
    host: MontageHost, start: VideoProject,
    /** È un Video CasaDoc: le modifiche si salvano nel documento. */
    val document: Boolean,
) {
    /** Cambia quando la sessione passa dal telefono al browser, o al contrario. */
    var host = host
        internal set
    private val watchers = LinkedHashSet<MontageWatcher>()
    fun watch(w: MontageWatcher) { watchers += w }
    fun unwatch(w: MontageWatcher) { watchers -= w }
    private fun told() = watchers.toList().forEach { it.changed() }

    /** Falso appena lo si chiude: i lavori ancora in corso si buttano. Una voce appena registrata si salva lo stesso. */
    var open = true
        internal set

    var history = History(start)
        private set(v) {
            field = v
            told()
        }
    val project get() = history.now

    /** Tutti i file che servono ancora, coi passi da annullare e da ripetere. */
    val files get() = history.run { past + now + future + listOfNotNull(before) }.flatMapTo(HashSet()) { it.files }

    /** Salvato su disco l'ultimo passo. */
    var saved = true
        private set(v) {
            field = v
            told()
        }

    /** I nomi da mostrare dei file di un documento. */
    var names = emptyMap<File, String>()
        internal set(v) {
            field = v
            told()
        }
    fun nameOf(file: File) = names[file] ?: file.name

    // ---------------------------------------------------------------- i passi

    /** Un passo nuovo; con [instead] prende il posto di quello che ha aggiunto quell'audio, se è l'ultimo. */
    internal fun step(changed: VideoProject, instead: String? = null) {
        settle()
        val next = Tracks.compact(changed)
        if (next == project) return
        history = history.replace(instead, next)
        save()
    }

    private var before: VideoProject? = null

    /** C'è un gesto non finito. */
    val moving get() = before != null

    /** Il montaggio com'era all'inizio del gesto: ogni movimento parte da qui, così tornando indietro col dito non si perde niente. */
    val base get() = before ?: project

    /** Durante un gesto: si vede subito, e diventa un passo solo con [settle]. */
    internal fun live(next: VideoProject) {
        if (before == null) before = project
        history = history.replace(next)
    }

    fun settle() {
        val b = before ?: return
        before = null
        val now = Tracks.compact(project)
        history = history.replace(b).add(now)
        save()
    }

    /** Il gesto in corso si lascia perdere: torna com'era. */
    fun cancel() {
        val b = before ?: return
        before = null
        history = history.replace(b)
    }

    fun undo() = turn(History::undo)
    fun redo() = turn(History::redo)

    private fun turn(way: (History) -> History) {
        settle()
        history = way(history)
        save()
    }

    private fun save() {
        saved = false
        host.save(this, project)
    }

    /** I file nuovi adesso stanno nel documento: i passi fatti li usano da lì, anche se gli originali poi spariscono. */
    internal fun moved(files: Map<File, File>) {
        fun inside(p: VideoProject) = if (p.files.none { it in files }) p else p.withFiles { files[it] ?: it }
        if (files.isEmpty()) return
        before = before?.let(::inside)
        history = history.map(::inside)
    }

    internal fun savedNow(p: VideoProject) {
        if (p.id == project.id && p.copy(changed = 0) == project.copy(changed = 0)) saved = true
    }

    /** Fa [order], uno dei [VideoCommands]; con [live] il gesto non è finito. Se non si può lancia un errore da mostrare, e non cambia niente. Dà il lavoro da aspettare, se non è già finito. */
    fun run(order: Order<MontageWork>, live: Boolean = false): Job? {
        started = null
        val going = live && order.command.live
        // lo stesso comando, senza [live], chiude il gesto
        ending = !going && moving && gesture === order.command
        if (going) gesture = order.command
        try {
            order.command.act(this, order.values, going)
            return started
        } finally {
            ending = false
        }
    }

    // il comando del gesto in corso, e se quello che si sta facendo è la sua fine
    private var gesture: Command<MontageWork>? = null
    private var ending = false

    // l'ultimo lavoro cominciato
    private var started: Job? = null
    private fun work(block: suspend () -> Unit) = host.task { if (open) block() }.also { started = it }
    private suspend fun <T> read(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    /** Un cambiamento che si calcola subito: durante un gesto, e quando finisce, parte da com'era all'inizio. */
    internal fun change(live: Boolean = false, make: (VideoProject) -> VideoProject) {
        if (live) live(make(base)) else if (ending) {
            live(make(base))
            settle()
        } else {
            settle()
            step(make(project))
        }
    }

    // ---------------------------------------------------------------- lavori sui file

    /** Quanto dura [file]; finché non si sa, [other]. */
    internal fun length(file: File, other: Long = 0) = host.media.known(file)?.takeIf { it > 0 } ?: other

    /** Aggiunge in fondo i file che chi ospita chiama [names]. */
    internal fun append(names: List<String>) = work {
        for (name in names) {
            val file = read { host.file(name) }
            val clip = read { clipOf(file, host.media::length)?.takeIf { host.media.info(file) != null } } ?: throw FileProblem(UiText(R.string.studio_cannot_use, file.name))
            if (!open) return@work
            step(Edits.append(project, clip))
        }
    }

    /** L'audio di un file sotto il video, da [at]. */
    internal fun addSound(name: String, at: Long) = work {
        val file = read { host.file(name) }
        val length = read { host.media.length(file).takeIf { host.media.info(file)?.audio == true } ?: 0 }
        if (length <= 0) throw FileProblem(UiText(R.string.studio_no_audio, file.name))
        if (!open) return@work
        val from = at.coerceIn(0, maxOf(0, project.length - Edits.SHORTEST))
        step(SoundEdits.add(project, Sound(VideoProjects.newId(), file, from, 0, minOf(length, project.length - from).coerceAtLeast(Edits.SHORTEST))))
    }

    internal fun addCaptions(name: String) = work {
        val cues = read { Captions.read(host.file(name)) }
        val made = Captions.from(project, cues) { VideoProjects.newId() }
        if (made.isEmpty()) throw FileProblem(UiText(R.string.studio_captions_none))
        val next = project.copy(titles = project.titles + made)
        // si chiede prima: se non ci stanno non ne entra nessuno
        if (!withContext(Dispatchers.Default) { Captions.fits(next) }) throw FileProblem(UiText(R.string.studio_captions_too_many))
        if (!open) return@work
        step(next)
        host.say(UiText.plural(R.plurals.studio_captions_added, made.size, made.size))
    }

    /** Il file che manca, [old], diventa quello che chi ospita chiama [name]. */
    internal fun relink(old: File, name: String) = work {
        val file = read { host.file(name) }
        val p = project
        val (length, good) = read { host.media.length(file).let { it to Edits.replaces(p, old, host.media.info(file), it, Sources.isPhoto(file)) } }
        if (!good) throw FileProblem(UiText(R.string.studio_cannot_replace, file.name))
        if (!open) return@work
        step(Edits.relink(project, old, file, length))
        // nel file nuovo il volto può stare altrove
        if (ZoneEdits.on(project, file)) host.say(UiText(R.string.zones_check))
    }

    /** Il fotogramma all'istante [at] diventa una foto lì (vedi [Freeze]). */
    internal fun freeze(at: Long) = work {
        val p = project
        val frozen = read { host.media.freeze(p, at) } ?: throw FileProblem(UiText(R.string.video_freeze_failed))
        // intanto si è cambiato qualcosa: il fermo finirebbe nel posto sbagliato
        val next = if (open && project == p) Freeze.insert(p, at, frozen.picture, frozen.other, frozen.length, VideoProjects::newId, frozen.shown, frozen.otherShown) else null
        if (next == null) read { host.media.unused(listOfNotNull(frozen.picture, frozen.other)) } else step(next)
    }

    /** Le due riprese del pezzo [id] diventano due pezzi. */
    internal fun separate(id: String) {
        fun done(length: Long) {
            val index = project.clips.indexOfFirst { it.id == id && it.second != null }
            val next = Edits.separate(project, index, length) { VideoProjects.newId() }
            if (next == project) throw FileProblem(UiText(R.string.studio_cannot_separate))
            step(next)
        }
        val file = project.clips.find { it.id == id }?.second?.file ?: throw FileProblem(UiText(R.string.studio_cannot_separate))
        val length = host.media.known(file)
        if (length != null) done(length) else work { read { host.media.length(file) }.let { if (open) done(it) } }
    }

    /** La foto [id] torna com'era: quella cambiata resta finché serve ad annullare. */
    internal fun original(id: String) = work {
        val photo = PhotoEdits.find(project, id) ?: return@work
        if (!read { photo.original.isFile }) throw FileProblem(UiText(R.string.common_file_gone))
        if (!open) return@work
        step(PhotoEdits.original(project, id) ?: return@work)
        if (ZoneEdits.of(project, id).isNotEmpty()) host.say(UiText(R.string.zones_check))
    }

    /** «Migliora» sul pezzo [id]: la luce che gli serve, dentro il colore che ha già. */
    internal fun improve(id: String) {
        val piece = toned(id) ?: return
        if (AutoGrade.toned(piece.effects)) throw FileProblem(UiText(R.string.improve_already))
        work {
            val light = try {
                host.waiting(UiText(R.string.improve_looking)) { host.media.light(piece.file, piece.still, piece.start, piece.end, piece.effects) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.error("CasadocStudio", LogEvent.FILE_IO, e)
                throw FileProblem(UiText(R.string.improve_failed))
            }
            if (!open || toned(id) != piece) return@work
            if (light == null) return@work host.say(UiText(R.string.improve_good))
            val effects = AutoGrade.improved(piece.effects, piece.start, piece.end, light)
            step(project.copy(
                clips = project.clips.map { if (it.id == id) it.copy(effects = effects) else it },
                overlays = project.overlays.map { if (it.id == id) it.copy(effects = effects) else it },
            ))
        }
    }

    private data class Toned(val file: File, val still: Boolean, val start: Long, val end: Long, val effects: List<Effect>)

    private fun toned(id: String) = project.clips.find { it.id == id }?.let { Toned(it.file, it.still, it.start, it.end, it.effects) }
        ?: OverlayEdits.find(project, id)?.let { Toned(it.file, it.still, it.start, it.end, it.effects) }

    /** [next], se si può ancora salvare: con troppe correzioni un montaggio non starebbe più in un documento. */
    internal fun light(next: VideoProject): VideoProject {
        val weight = VideoDocument.weight(next)
        if (weight > CasadocFormat.MAX_JSON_BYTES && weight > VideoDocument.weight(base)) throw FileProblem(UiText(R.string.zones_heavy))
        return next
    }

    companion object {
        /** Un pezzo con tutto [file]: una foto resta ferma 3 secondi. Null se il video non dice quanto dura. */
        fun clipOf(file: File, length: (File) -> Long): Clip? {
            if (Sources.isPhoto(file)) return Clip(VideoProjects.newId(), file, 0, Edits.PHOTO, still = true)
            val l = length(file)
            return if (l <= 0) null else Clip(VideoProjects.newId(), file, 0, l)
        }
    }
}
