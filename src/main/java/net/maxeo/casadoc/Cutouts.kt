package net.maxeo.casadoc

import android.app.ActivityManager
import android.net.ConnectivityManager
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.ai.edge.litert.LiteRtException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.Blur
import net.maxeo.casadoc.photoedit.Cut
import net.maxeo.casadoc.photoedit.CutTap
import net.maxeo.casadoc.photoedit.Cutting
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.samplefiles.SampleDownload
import net.maxeo.casadoc.samplefiles.SampleException
import net.maxeo.casadoc.samplefiles.SampleProblem
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.ui.photoedit.Trace
import net.maxeo.casadoc.vision.CutoutDamaged
import net.maxeo.casadoc.vision.CutoutEngine
import net.maxeo.casadoc.vision.CutoutModel
import net.maxeo.casadoc.vision.Dot
import java.io.File
import java.util.concurrent.CancellationException

/**
 * «Scontorna»: lo scaricamento del modello, solo se lo si chiede, e i tocchi sulla foto. Alla rete si chiede quel file e basta: la foto si guarda sul
 * telefono, in memoria. Il modello resta aperto solo mentre lo si usa.
 */
class Cutouts(private val model: AppViewModel) {
    private val app = model.app
    private val editor get() = model.photoEditor
    private val files = CutoutModel(File(app.noBackupFilesDir, "cutout"))

    /** Il modello è sul telefono. */
    var present by mutableStateOf(files.present)
        private set
    var running by mutableStateOf(false)
        private set

    /** Perché l'ultima volta non è andata; null se non è andata male. */
    var failure by mutableStateOf<UiText?>(null)
        private set

    /** Quello che c'era si è rovinato: la domanda di scaricarlo dice perché torna. */
    var damaged by mutableStateOf(false)
        private set

    /** Quanto si scarica, e quanto occupa dopo. */
    val weight get() = CutoutModel.PACK.size
    val size get() = files.size

    /** Scaricare adesso può costare. Senza rete Android direbbe di sì. */
    val metered get() = app.getSystemService(ConnectivityManager::class.java)?.let { it.activeNetwork != null && it.isActiveNetworkMetered } ?: false

    /** Com'è andata lo dice già il pannello, se è aperto. */
    private fun told(notice: Notice) = notice.takeIf { editor.session?.tool != PhotoTool.CUTOUT }

    fun download() {
        if (running || present) return
        if (app.files.state.value != null) return model.say(UiText(R.string.files_busy))
        failure = null
        damaged = false
        running = true
        app.files.start(UiText(R.string.cutout_downloading)) { progress ->
            val zip = File(app.noBackupFilesDir, "cutout.zip")
            try {
                if (app.noBackupFilesDir.roomLeft() < weight + size + FileOperations.RESERVE) throw FileProblem(FileOperations.NO_SPACE)
                SampleDownload().fetch(CutoutModel.PACK, zip, progress)
                files.install(zip, progress)
                present = true
                told(Notice(UiText(R.string.cutout_ready)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val text = when ((e as? SampleException)?.problem) {
                    SampleProblem.OFFLINE -> UiText(R.string.cutout_offline)
                    SampleProblem.MISMATCH -> UiText(R.string.cutout_mismatch)
                    SampleProblem.BROKEN -> UiText(R.string.cutout_failed_download)
                    null -> FileJobs.explain(e)
                }
                failure = text
                told(Notice(text, retry = ::download))
            } finally {
                zip.delete()
                running = false
            }
        }
    }

    /** Toglie il modello dal telefono: se serve ancora si riscarica. */
    fun remove() {
        model.task(UiText(R.string.cutout_removed)) {
            withContext(editor.painter) {
                close()
                files.remove()
            }
            present = files.present
        }
    }

    // ---------------------------------------------------------------- i tocchi

    // si toccano solo sul thread dei pennelli
    private var engine: CutoutEngine? = null
    private var seen: PhotoProject? = null
    private val cuts = LinkedHashMap<String, Cut>()
    private var store: PixelStore? = null
    private var resting: Job? = null

    /** Il soggetto al centro, per chi non può toccare la foto. */
    fun middle() {
        val p = editor.session?.project ?: return
        tap(Spot(p.width / 2.0, p.height / 2.0), true, 1.0, true)
    }

    /** Un tocco nel punto [at] dell'immagine: quello che c'è lì si tiene, o si toglie; con [near] va bene anche lì intorno. */
    fun tap(at: Spot, keep: Boolean, radius: Double, near: Boolean = false) {
        val s = editor.session ?: return
        val p = s.project
        if (!present || at.x !in 0.0..p.width.toDouble() || at.y !in 0.0..p.height.toDouble()) return
        val l = Cutting.target(p, s.selected) ?: return model.say(UiText(R.string.photoedit_choose_picture))
        if (l.locked) return model.say(UiText(R.string.photoedit_locked_detail))
        if (!keep && l.mask == null) return model.say(UiText(R.string.cutout_tap))
        val tap = CutTap(Dot((at.x / p.width).toFloat(), (at.y / p.height).toFloat()), keep)
        editor.turn(PhotoSession.Waiting(Trace.Line(listOf(at), radius), null), { it.selected = l.id }) { now, project -> cut(now, project, l.id, tap, near) }
    }

    private fun cut(s: PhotoSession, p: PhotoProject, id: String, tap: CutTap, near: Boolean): PhotoProject {
        val l = p.find(id) ?: return p
        if (store !== s.store) {
            cuts.clear()
            store = s.store
        }
        val source = Cutting.source(p, l)
        val (w, h) = Cutting.grid(p)
        val now = l.mask?.takeIf { it.on }?.let { Cutting.rows(s.store, p, it, w, h) }
        // i tocchi da cui viene la maschera, anche se poi si è passato il pennello
        val before = if (now == null) null else (sequenceOf(p) + s.history.before).map { it.find(id)?.mask?.pixels?.name }.takeWhile { it != null }.firstNotNullOfOrNull { cuts[it] }?.takeIf { it.source == source }
        val (values, made) = seeing(s.store, source) { e ->
            (if (near) Cutting.middle(e::thing)?.let { tap.copy(at = it) } else tap)?.let { Cutting.tapped(source, w, h, now, before, it, e::thing) }
        } ?: throw FileProblem(UiText(R.string.cutout_nothing))
        val ref = s.store.create(w, h, values, 1)
        cuts[ref.name] = made
        while (cuts.size > KEPT) cuts.remove(cuts.keys.first())
        return Edits.update(p, id) { it.copy(mask = Cutting.mask(p, ref)) }
    }

    /** Fa [work] col modello che ha già guardato [source]. Se qualcosa non va il modello si chiude, e quello che si stava facendo resta com'è. */
    private fun <T> seeing(store: PixelStore, source: PhotoProject, work: (CutoutEngine) -> T): T {
        resting?.cancel()
        try {
            if (engine == null && !roomy()) throw OutOfMemoryError()
            val e = engine ?: CutoutEngine(files).also { engine = it }
            if (seen != source) {
                seen = null
                e.look(Painter(store).use { Cutting.drawn(source, CutoutEngine.SIDE, CutoutEngine.SIDE, it) })
                seen = source
            }
            return work(e)
        } catch (e: OutOfMemoryError) {
            close()
            throw FileProblem(UiText(R.string.cutout_no_memory))
        } catch (e: CutoutDamaged) {
            damaged = true
            present = false
            throw FileProblem(UiText(R.string.cutout_damaged))
        } catch (e: LiteRtException) {
            close()
            throw FileProblem(UiText(R.string.cutout_failed))
        } catch (e: LinkageError) {
            throw FileProblem(UiText(R.string.cutout_failed))
        } finally {
            resting = app.scope.launch(editor.painter) {
                delay(REST)
                close()
            }
        }
    }

    // la memoria del modello non è quella dell'app: se manca, Android chiuderebbe l'app senza dire niente
    private fun roomy() = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.let { !it.lowMemory && it.availMem - it.threshold > NEEDED }

    private fun close() {
        engine?.close()
        engine = null
        seen = null
    }

    /** Si è posato lo strumento: il modello si chiude. */
    internal fun rest() {
        resting?.cancel()
        resting = app.scope.launch(editor.painter) { close() }
    }

    // ---------------------------------------------------------------- lo sfondo

    private fun behind(make: (PhotoSession, PhotoProject, Layer) -> Layer?) {
        val s = editor.session ?: return
        val l = Cutting.target(s.project, s.selected) ?: return model.say(UiText(R.string.photoedit_choose_picture))
        editor.turn(PhotoSession.Waiting(null, null), { it.selected = l.id }) { now, p -> p.find(l.id)?.let { Cutting.put(p, l.id, make(now, p, it)) } ?: p }
    }

    fun clear() = behind { _, _, _ -> null }

    fun color(color: Int) = behind { s, p, l -> Cutting.color(s.store, p, l.id, tr(R.string.cutout_backdrop), color) }

    fun blur() = behind { s, p, l -> Painter(s.store).use { Cutting.blurred(s.store, p, l.id, tr(R.string.cutout_backdrop), Cutting.BLUR, it) } }

    /** Un'altra foto dietro al soggetto. */
    fun photo(uri: Uri) = editor.bring(uri) { s, found ->
        val ref = (found.content as Picture).pixels
        val l = Cutting.target(s.project, s.selected) ?: return@bring
        s.step(Cutting.put(s.project, l.id, Cutting.photo(s.project, l.id, tr(R.string.cutout_backdrop), ref)))
        s.selected = l.id
    }

    /** Quanto è sfocato lo sfondo. */
    fun soften(session: PhotoSession, layer: String, radius: Float) = session.adjust(layer, true, Blur(radius))

    private companion object {
        /** Quanti insiemi di tocchi si ricordano, per annullare e continuare da lì. */
        const val KEPT = 10

        /** Dopo quanto il modello si chiude da solo. */
        const val REST = 20_000L

        /** Quanta memoria deve essere libera per aprirlo. */
        const val NEEDED = 600L shl 20
    }
}
