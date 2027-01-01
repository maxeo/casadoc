package net.maxeo.casadoc

import net.maxeo.casadoc.photoedit.PhotoWork
import android.app.ActivityManager
import android.net.ConnectivityManager
import com.google.ai.edge.litert.LiteRtException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.Cut
import net.maxeo.casadoc.photoedit.CutTap
import net.maxeo.casadoc.photoedit.Cutting
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.vision.CutoutDamaged
import net.maxeo.casadoc.vision.CutoutEngine
import net.maxeo.casadoc.vision.CutoutModel

/**
 * «Scontorna»: lo scaricamento del modello, solo se lo si chiede, e i tocchi sulla foto. Alla rete si chiede quel file e basta: la foto si guarda sul
 * telefono, in memoria. Il modello resta aperto solo mentre lo si usa.
 */
class Cutouts(private val app: CasadocApp) {
    private val state = app.cutout
    private val files = state.files
    val present get() = state.present
    val running get() = state.running
    val failure get() = state.failure
    val damaged get() = state.damaged

    /** Quanto si scarica, e quanto occupa dopo. */
    val weight get() = CutoutModel.PACK.size
    val size get() = files.size

    /** Scaricare adesso può costare. Senza rete Android direbbe di sì. */
    val metered get() = app.getSystemService(ConnectivityManager::class.java)?.let { it.activeNetwork != null && it.isActiveNetworkMetered } ?: false

    fun download() = state.download()

    /** Il pannello si apre o si chiude. */
    fun watch(open: Boolean) {
        state.watching += if (open) 1 else -1
    }

    /** Toglie il modello dal telefono: se serve ancora si riscarica. */
    suspend fun remove() {
        withContext(PhotoWork.painter) {
            close()
            files.remove()
        }
        state.gone()
    }

    // ---------------------------------------------------------------- i tocchi

    // si toccano solo sul thread dei pennelli
    private var engine: CutoutEngine? = null
    private var seen: PhotoProject? = null
    private val cuts = LinkedHashMap<String, Cut>()
    private var store: PixelStore? = null
    private var resting: Job? = null

    /** Il tocco [tap] sul livello [id]: quello che c'è lì si tiene, o si toglie; con [near] va bene anche lì intorno. Bloccante, sul thread dei pennelli. */
    internal fun cut(s: PhotoWork, p: PhotoProject, id: String, tap: CutTap, near: Boolean): PhotoProject {
        if (!present) throw FileProblem(UiText(R.string.cutout_failed))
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
            state.gone(broken = true)
            throw FileProblem(UiText(R.string.cutout_damaged))
        } catch (e: LiteRtException) {
            close()
            throw FileProblem(UiText(R.string.cutout_failed))
        } catch (e: LinkageError) {
            throw FileProblem(UiText(R.string.cutout_failed))
        } finally {
            resting = app.scope.launch(PhotoWork.painter) {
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
        resting = app.scope.launch(PhotoWork.painter) { close() }
    }

    private companion object {
        /** Quanti insiemi di tocchi si ricordano, per annullare e continuare da lì. */
        const val KEPT = 10

        /** Dopo quanto il modello si chiude da solo. */
        const val REST = 20_000L

        /** Quanta memoria deve essere libera per aprirlo. */
        const val NEEDED = 600L shl 20
    }
}
