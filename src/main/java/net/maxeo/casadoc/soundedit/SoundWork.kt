package net.maxeo.casadoc.soundedit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.commands.Command
import net.maxeo.casadoc.commands.Order
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.PhotoPlace
import java.io.File

/** Quello che si legge dai file di un audio. Bloccante. */
interface SoundMedia {
    /** Quanto dura [file], in microsecondi; lancia se non c'è niente da sentire. */
    fun length(file: File): Long
    fun chapters(file: File): List<SoundChapter>

    /** Di che cosa è fatto [file] adesso. */
    fun mark(file: File): String

    /** Quello che si sa di [file], se lo si è già letto tutto; non aspetta. */
    fun map(file: File): SoundMap? = null

    companion object {
        /** Suonerie e spartiti: non sono suoni registrati, non c'è niente da tagliare. */
        val SCORES = setOf("mid", "midi", "imy", "ota", "xmf", "mxmf", "rtttl", "rtx")

        fun cuts(file: File) = file.extension.lowercase() !in SCORES
    }
}

/** Chi tiene aperto un audio: dove si salva la bozza, e dove finiscono avvisi ed errori. Dal thread principale. */
interface SoundHost {
    val media: SoundMedia

    /** L'audio è cambiato: si riscrive la bozza. */
    fun keep(w: SoundWork)
    fun say(text: UiText)

    /** Un lavoro che può non riuscire: gli errori li dice chi ospita. */
    fun task(block: suspend () -> Unit): Job

    /** Il file che chi ospita chiama [name]; bloccante. */
    fun file(name: String): File

    /** Nell'audio c'è un file nuovo: se ne legge l'onda. */
    fun measure(w: SoundWork)
}

/** Chi guarda una sessione, e si aggiorna. */
fun interface SoundWatcher {
    fun changed()
}

/**
 * Un audio che si sta tagliando, senza schermata: i passi fatti e il gesto in corso. Lo usano la schermata del telefono e la pagina nel browser, e si cambia solo coi
 * comandi di [SoundCommands]. Il file di partenza non si tocca mai. Tutto dal thread principale.
 */
class SoundWork(
    host: SoundHost, val id: String, val title: String,
    /** Da dove si è partiti: il file nuovo ci va accanto. */
    val origin: PhotoPlace,
    /** Il file di partenza: copertina e titolo sono i suoi. */
    val file: File,
    start: SoundProject, chapters: Map<File, List<SoundChapter>>,
    /** Vedi [SoundDraft.marks]. */
    marks: Map<File, String>,
    /** Ripresa da una bozza: ci sono già delle modifiche. */
    private val resumed: Boolean = false,
) {
    /** Cambia quando la sessione passa dal telefono al browser, o al contrario. */
    var host = host
        internal set
    private val watchers = LinkedHashSet<SoundWatcher>()
    fun watch(w: SoundWatcher) { watchers += w }
    fun unwatch(w: SoundWatcher) { watchers -= w }
    private fun told() = watchers.toList().forEach { it.changed() }

    /** Falso appena lo si chiude: i lavori ancora in corso si buttano. */
    var open = true
        internal set

    var history = SoundHistory(start)
        private set(v) {
            field = v
            told()
        }
    val project get() = history.now

    /** Com'era appena aperto, e com'era quando se n'è salvato un file. */
    private var first = start
    private var saved: SoundProject? = null

    /** C'è qualcosa che in un file non c'è ancora. */
    val changed get() = project != saved && (resumed || project != first)

    /** Quello che si è copiato. */
    var copied: List<SoundPiece> = emptyList()
        private set(v) {
            field = v
            told()
        }

    /** I capitoli dei file di partenza. */
    var chapters = chapters
        private set

    var marks = marks
        private set

    /** Tutti i file che servono ancora, coi passi da annullare e da ripetere. */
    val files get() = history.run { past + now + future + listOfNotNull(before) }.flatMapTo(LinkedHashSet()) { it.files } + copied.filterNot { it.quiet }.map { it.file }

    /** A che punto è la lettura delle onde, da 0 a 1; null se non si legge niente. */
    var reading: Float? = null
        internal set(v) {
            field = v
            told()
        }

    // ---------------------------------------------------------------- i passi

    private var before: SoundProject? = null

    /** L'audio com'era all'inizio del gesto: ogni movimento parte da qui. */
    val base get() = before ?: project

    /** C'è un gesto non finito. */
    val moving get() = before != null

    fun settle() {
        val b = before ?: return
        before = null
        val now = project
        history = history.copy(now = b).add(now)
        host.keep(this)
    }

    /** Il gesto in corso si lascia perdere: torna com'era. */
    fun cancel() {
        val b = before ?: return
        before = null
        history = history.copy(now = b)
    }

    fun undo() = turn(SoundHistory::undo)
    fun redo() = turn(SoundHistory::redo)

    private fun turn(way: (SoundHistory) -> SoundHistory) {
        settle()
        history = way(history)
        host.keep(this)
    }

    /** Fa [order], uno dei [SoundCommands]; con [live] il gesto non è finito. Se non si può lancia un errore da mostrare. Dà il lavoro da aspettare, se ce n'è uno. */
    fun run(order: Order<SoundWork>, live: Boolean = false): Job? {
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

    private var gesture: Command<SoundWork>? = null
    private var ending = false
    private var started: Job? = null

    /** Un cambiamento: durante un gesto, e quando finisce, parte da com'era all'inizio. */
    internal fun change(live: Boolean = false, make: (SoundProject) -> SoundProject) {
        if (live || ending) {
            if (before == null) before = project
            history = history.copy(now = make(base))
            if (!live) settle()
            return
        }
        settle()
        val next = make(project)
        if (next == project) return
        history = history.add(next)
        host.keep(this)
    }

    internal fun copy(pieces: List<SoundPiece>) {
        copied = pieces
    }

    /** Mette a [at], o in fondo, i file che chi ospita chiama [names]. */
    internal fun add(names: List<String>, at: Long?) {
        started = host.task {
            val (found, made) = withContext(Dispatchers.IO) { names.map { n -> host.file(n).let { Triple(it, host.media.length(it), host.media.chapters(it)) } }.let { all -> all to all.associate { it.first to host.media.mark(it.first) } } }
            if (!open) return@task
            chapters = chapters + found.associate { it.first to it.third }
            marks = marks + made
            val before = project.pieces.size
            change { p -> SoundEdits.insert(p, at ?: p.length, found.map { (f, length, _) -> SoundEdits.whole(f, length) }) }
            if (project.pieces.size == before) throw FileProblem(UiText(R.string.sound_too_many))
            host.measure(this)
        }
    }

    /** Mette sotto a tutto il file che chi ospita chiama [name], al posto di quello che c'era. */
    internal fun lay(name: String) {
        started = host.task {
            val (bed, mark) = withContext(Dispatchers.IO) { host.file(name).let { SoundBed(it, host.media.length(it)) to host.media.mark(it) } }
            if (!open) return@task
            marks = marks + (bed.file to mark)
            change { p -> p.copy(bed = p.bed?.copy(file = bed.file, total = bed.total, skip = 0) ?: bed) }
            host.measure(this)
        }
    }

    /** [file] è stato letto tutto, e dura [total]: vale per tutti i passi, e non è una modifica. */
    internal fun measured(file: File, total: Long) {
        fun right(p: SoundProject) = SoundEdits.measured(p, file, total)
        first = right(first)
        saved = saved?.let(::right)
        before = before?.let(::right)
        copied = if (copied.isEmpty()) copied else right(SoundProject(copied)).pieces
        history = history.map(::right)
    }

    /** [p] adesso è anche in un file. */
    internal fun savedNow(p: SoundProject) {
        saved = p
        told()
        host.keep(this)
    }
}
