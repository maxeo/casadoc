package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.hide.CoverStyle
import net.maxeo.casadoc.hide.DataFinder
import net.maxeo.casadoc.hide.DataKind
import net.maxeo.casadoc.hide.Findings
import net.maxeo.casadoc.hide.Found
import net.maxeo.casadoc.hide.HidePhoto
import net.maxeo.casadoc.hide.Zone
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.CopyName
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.retouch.Steps
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.vault.SealedSource
import net.maxeo.casadoc.vault.VaultContent
import net.maxeo.casadoc.vault.VaultDocuments
import net.maxeo.casadoc.vault.VaultCover
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultProblem
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/** Un riquadro fatto a mano. */
data class DrawnBox(val id: Int, val box: Box)

/** Le scelte fatte, da annullare e ripristinare: come si copre, i dati trovati che si lasciano vedere, i riquadri fatti a mano. */
data class HideChoices(val style: CoverStyle = CoverStyle.SOLID, val shown: Set<Int> = emptySet(), val drawn: List<DrawnBox> = emptyList())

/** Un dato trovato; [number] lo distingue dagli altri dello stesso tipo. */
class FoundData(val id: Int, val kind: DataKind, val number: Int, val zones: List<Zone>)

/**
 * Una foto di cui si nascondono i dati: [target] se è un file, [vault] se sta nella Cassaforte. Le zone stanno solo in memoria. Quelle trovate non
 * sono fra i passi da annullare: annullando un riquadro non devono sparire.
 */
class HidingPhoto(val photo: HidePhoto, val target: RetouchTarget?, val vault: VaultContent?, private val made: File? = null,
                  /** Il nome senza estensione. */
                  val title: String = target?.item?.title.orEmpty()) {
    var found by mutableStateOf<List<FoundData>>(emptyList())
        internal set

    /** Che cosa si è riuscito a guardare; null finché si cerca. */
    var findings by mutableStateOf<Findings?>(null)
        internal set
    var steps by mutableStateOf(Steps(HideChoices()))
        private set
    val now get() = steps.now

    /** Il riquadro fatto a mano che si sta correggendo. */
    var selected by mutableStateOf<Int?>(null)

    /** Si è chiesto un riquadro nuovo: il prossimo dito lo disegna. Se no, un dito sposta un riquadro o la foto. */
    var adding by mutableStateOf(false)
    internal var looking: Job? = null
    private var next = 0

    /** I dati arrivati finora. */
    private var known = emptyList<Found>()

    /** Arrivano i dati [items]. Se in testa ci sono quelli di prima si aggiungono gli altri: quelli che si vedono già, coperti o no, restano come sono. */
    internal fun arrived(items: List<Found>) {
        val more = items.take(known.size) == known
        if (!more) found = emptyList()
        // nell'ordine in cui si leggono sulla foto
        for (d in items.drop(if (more) known.size else 0).sortedBy { d -> d.zones.minOf { it.top } }) found += FoundData(next++, d.kind, found.count { it.kind == d.kind } + 1, d.zones)
        known = items
    }

    internal fun done(f: Findings) {
        arrived(f.items)
        findings = f
    }

    /** Tutte le zone da coprire adesso. */
    val zones get() = zones(null)

    /** Le stesse mentre il dito sposta il riquadro [moving]. */
    fun zones(moving: DrawnBox?) = found.filter { it.id !in now.shown }.flatMap { it.zones } + now.drawn.map { zone(if (it.id == moving?.id) moving.box else it.box) }

    fun step(next: HideChoices) {
        steps = steps.add(next)
    }

    fun toggle(id: Int) = step(now.copy(shown = if (id in now.shown) now.shown - id else now.shown + id))

    fun add(box: Box) {
        val d = DrawnBox(next++, inside(box))
        step(now.copy(drawn = now.drawn + d))
        selected = d.id
        adding = false
    }

    fun change(id: Int, box: Box) = step(now.copy(drawn = now.drawn.map { if (it.id == id) it.copy(box = inside(box)) else it }))
    fun remove(id: Int) = step(now.copy(drawn = now.drawn.filter { it.id != id }))

    fun undo() {
        steps = steps.undo()
    }

    fun redo() {
        steps = steps.redo()
    }

    /** Dentro la foto, e mai più piccolo di un punto. */
    internal fun inside(b: Box): Box {
        val (w, h) = b.width.coerceIn(1.0, photo.width.toDouble()) to b.height.coerceIn(1.0, photo.height.toDouble())
        val (l, t) = b.left.coerceIn(0.0, photo.width - w) to b.top.coerceIn(0.0, photo.height - h)
        return Box(l, t, l + w, t + h)
    }

    internal fun close() {
        looking?.cancel()
        photo.close()
        made?.delete()
    }

    companion object {
        fun zone(b: Box) = Zone.of(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
    }
}

/** «Nascondi i dati»: che cosa è aperto, la ricerca, e la copia da salvare. L'originale non si tocca mai. */
class Hiding(private val model: AppViewModel) {
    private val app = model.app
    private var opening: Job? = null

    var session by mutableStateOf<HidingPhoto?>(null)
        private set

    /** Si sta scrivendo la copia. */
    var saving by mutableStateOf(false)
        private set

    init {
        // chiusa la Cassaforte, delle sue foto qui non resta niente
        app.vault.onClose += ::vaultClosed
    }

    private fun vaultClosed() {
        if (session?.vault != null) close()
    }

    fun release() {
        close()
        app.vault.onClose -= ::vaultClosed
    }

    fun open(target: RetouchTarget) = start { HidingPhoto(HidePhoto.open(app, target.file.also { if (!it.isFile) throw FileProblem(UiText(R.string.common_file_gone)) }.content()), target, null) }

    fun open(content: VaultContent, title: String) = start { HidingPhoto(HidePhoto.open(app, content), null, content, title = title.removeSuffix("." + content.name.substringAfterLast('.'))) }

    /** Continua dal ritocco: la foto è com'è adesso, coi suoi cambiamenti. */
    fun open(e: PhotoEditing) {
        e.settle()
        val now = e.now
        if (Geometry(e.photo.width, e.photo.height, now).untouched) return open(e.target)
        start {
            val file = WorkFiles.file("hide", e.photo.extension)
            try {
                e.photo.write(app, now, file, false, Progress(), e.points(now))
                HidingPhoto(HidePhoto.open(app, file.content()), e.target, null, file)
            } catch (x: Throwable) {
                file.delete()
                throw x
            }
        }
    }

    private fun start(make: () -> HidingPhoto) {
        if (opening?.isActive == true || session != null) return
        val vault = app.vault.open
        opening = model.task {
            val s = model.waiting(UiText(R.string.retouch_opening), make)
            // intanto la Cassaforte si è chiusa
            if (s.vault != null && (vault == null || app.vault.open !== vault)) return@task s.close()
            session = s
            look(s)
        }
    }

    /** Cerca i dati, o riprova. */
    fun look(s: HidingPhoto) {
        s.looking?.cancel()
        s.findings = null
        s.looking = model.viewModelScope.launch {
            val f = withContext(Dispatchers.Default) {
                try {
                    // intanto che si guarda ancora si vedono già i primi
                    DataFinder(app).look(s.photo, { ensureActive() }) { items -> launch(Dispatchers.Main) { if (session === s) s.arrived(items) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Findings(emptyList(), text = false, faces = false)
                } catch (e: LinkageError) {
                    Findings(emptyList(), text = false, faces = false)
                }
            }
            if (session === s) s.done(f)
        }
    }

    fun close() {
        val s = session ?: return
        session = null
        s.looking?.cancel()
        // la copia si finisce di scrivere anche se intanto si esce
        if (saving) left = s else s.close()
    }

    private var left: HidingPhoto? = null

    private fun saved() {
        saving = false
        sealing = null
        left?.close()
        left = null
    }

    private var sealing: Progress? = null

    /** Ferma la copia di una foto della Cassaforte; delle altre si occupa il lavoro sui file. */
    fun stop() {
        sealing?.cancel()
    }

    fun save() {
        val s = session ?: return
        // finché si cerca non si sa che cosa manca
        if (saving || s.findings == null || s.zones.isEmpty()) return
        val covering = s.photo.covering(s.zones, s.now.style)
        if (s.vault != null) return saveSealed(s, s.vault) { out, progress -> s.photo.write(out, covering, progress) }
        val t = s.target!!
        if (app.files.state.value == null) saving = true
        app.files.start(UiText(R.string.retouch_saving_photo)) { progress ->
            try {
                val made = model.retouching.place(t.file, if (t.document != null) t.item.id else app.library.idOf(t.file), t.document?.id, t.volume, t.item.title, tr(R.string.hide_suffix), s.photo.extension, s.photo.mime, s.photo.weight,
                    model.retouching.passing(t)) { f -> f.outputStream().buffered(1 shl 16).use { s.photo.write(it, covering, progress) } }
                app.scope.launch(Dispatchers.Main) {
                    val here = session === s
                    if (here) {
                        close()
                        model.retouching.close()
                    }
                    model.retouching.show(t, made, here)
                }
                Notice(UiText(R.string.hide_saved), made as? File ?: (made as String).takeIf { t.document == null }?.let(app.library::file))
            } finally {
                app.scope.launch(Dispatchers.Main) { saved() }
            }
        }
    }

    /** La copia di una foto della Cassaforte ci resta dentro, accanto a lei, e non passa mai in chiaro dal disco. */
    private fun saveSealed(s: HidingPhoto, from: VaultContent, write: (OutputStream, Progress) -> Unit) {
        saving = true
        val progress = Progress().also { sealing = it }
        model.viewModelScope.launch {
            try {
                app.vault.using { x, _ ->
                    val bytes = try {
                        ByteArrayOutputStream().also { write(it, progress) }.toByteArray()
                    } catch (e: OutOfMemoryError) {
                        throw FileProblem(RetouchPhoto.TOO_LARGE)
                    }
                    val d = VaultDocuments(x.store, app.library)
                    val own = d.list().firstOrNull { it.id == from.item } ?: throw VaultException(VaultProblem.GONE)
                    val word = tr(R.string.hide_suffix)
                    val id = d.createFile("${CopyName.base(s.title)} ($word).${s.photo.extension}", own.folder, { SealedSource(it, bytes, System.currentTimeMillis()) })
                    // nascosta negli screenshot lei, anche la copia: i suoi dati non ci sono più, ma la foto è la stessa
                    if (own.covered) VaultCover.set(x.store, id, true)
                }
                if (session === s) close()
                model.say(UiText(R.string.hide_saved_vault))
            } catch (e: CancellationException) {
                if (sealing !== progress) throw e
            } catch (e: Exception) {
                model.say(model.vaultItems.explain(e))
            } finally {
                saved()
            }
        }
    }
}
