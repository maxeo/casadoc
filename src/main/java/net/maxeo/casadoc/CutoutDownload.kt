package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.samplefiles.SampleDownload
import net.maxeo.casadoc.samplefiles.SampleException
import net.maxeo.casadoc.samplefiles.SamplePack
import net.maxeo.casadoc.samplefiles.SampleProblem
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.vision.CutoutModel
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Il modello di «Scontorna» nella cartella [place]: se c'è, e a che punto è lo scaricamento. Vive con l'app come lo scaricamento, che va avanti
 * anche se la schermata si chiude: riaprendola si ritrova lo stato giusto. [start] fa partire un'operazione, o dice di no.
 */
class CutoutDownload(private val place: File, val files: CutoutModel = CutoutModel(File(place, "cutout")), private val pack: SamplePack = CutoutModel.PACK,
                     private val source: SampleDownload = SampleDownload(), private val start: ((Progress) -> Notice?) -> Boolean) {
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

    /** Quanti pannelli di «Scontorna» sono aperti: com'è andata lo dicono loro, senza un avviso in più. */
    @Volatile var watching = 0

    fun download() {
        if (running || present) return
        failure = null
        running = true
        if (!start(::fetch)) running = false
    }

    private fun fetch(progress: Progress): Notice? {
        val zip = File(place, "cutout.zip")
        try {
            // già arrivato tutto, ma l'app si è chiusa prima di metterlo al suo posto: non si richiede. Le impronte le guarda [files]
            val arrived = zip.length() == pack.size
            if (place.roomLeft() < (if (arrived) 0 else pack.size) + files.size + FileOperations.RESERVE) throw FileProblem(FileOperations.NO_SPACE)
            if (!arrived) source.fetch(pack, zip, progress)
            files.install(zip, progress)
            damaged = false
            present = true
            return told(Notice(UiText(R.string.cutout_ready)))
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
            return told(Notice(text, retry = ::download))
        } finally {
            zip.delete()
            running = false
        }
    }

    private fun told(notice: Notice) = notice.takeIf { watching == 0 }

    /** I file si sono tolti: a mano, o perché [broken]. */
    fun gone(broken: Boolean = false) {
        damaged = broken
        present = files.present
    }
}
