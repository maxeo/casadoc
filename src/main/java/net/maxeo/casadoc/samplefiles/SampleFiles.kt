package net.maxeo.casadoc.samplefiles

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.l10n.Texts
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.ui.intro.IntroMode
import java.util.concurrent.CancellationException

/**
 * I file di esempio, da scaricare solo se lo si chiede: dalla presentazione o dalle impostazioni. Lo scaricamento è un'operazione come le
 * altre sui file: va avanti da solo, si vede e si annulla, e alla fine un avviso propone di aprire la cartella.
 */
class SampleFiles(private val model: AppViewModel) {
    private val app = model.app
    private val saved = app.getSharedPreferences("samples", Context.MODE_PRIVATE)
    private var folderId by mutableStateOf(saved.getString(FOLDER, null))

    /** Si sta scaricando. */
    var running by mutableStateOf(false)
        private set

    /** Perché l'ultima volta non è andata; null se non è andata male. */
    var failure by mutableStateOf<UiText?>(null)
        private set

    /** Il pacchetto nella lingua dell'app. */
    val pack: SamplePack get() = SamplePacks.forLanguage(Texts.current.locale)

    /** La cartella degli esempi, se c'è ancora in Documenti: eliminandola si possono riscaricare. */
    val folder: LibraryFolder? get() = model.folders[folderId]

    /** Dalle impostazioni: apre la cartella se c'è, se no scarica. */
    fun offer() = when (sampleAction(folder != null, running)) {
        SampleAction.OPEN -> open()
        SampleAction.WAIT -> Unit
        SampleAction.DOWNLOAD -> download()
    }

    fun download() {
        if (running) return
        if (app.files.state.value != null) return model.say(UiText(R.string.files_busy))
        val pack = pack
        val name = tr(R.string.samples_folder)
        failure = null
        running = true
        app.files.start(UiText(R.string.samples_downloading)) { progress ->
            val library = app.library
            val zip = library.temporary()
            try {
                SampleDownload().fetch(pack, zip, progress)
                val id = SampleInstall.install(library, zip, library.temporary(), name, progress)
                saved.edit().putString(FOLDER, id).apply()
                folderId = id
                app.changed()
                // la libreria si rilegge per conto suo: finché la cartella non c'è, la presentazione mostrerebbe di nuovo le due scelte
                repeat(100) { if (folder == null) Thread.sleep(30) }
                Notice(UiText(R.string.samples_ready, name), folder = id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val text = when ((e as? SampleException)?.problem) {
                    SampleProblem.OFFLINE -> UiText(R.string.samples_offline)
                    SampleProblem.MISMATCH -> UiText(R.string.samples_mismatch)
                    SampleProblem.BROKEN -> UiText(R.string.samples_failed)
                    null -> FileJobs.explain(e)
                }
                failure = text
                Notice(text, retry = ::download)
            } finally {
                zip.delete()
                running = false
            }
        }
    }

    /** Lascia quello che si stava guardando e apre in Documenti la cartella [id], quella degli esempi se non si dice. */
    fun open(id: String? = folder?.id) {
        if (model.folders[id] == null) return
        model.settingsOpen = false
        when (model.intro) {
            IntroMode.FIRST -> model.finishIntro()
            IntroMode.AGAIN -> model.closeIntro()
            null -> Unit
        }
        model.inner.clear()
        if (model.session != null) model.closeDocument()
        model.widgets.section = Section.DOCUMENTS
        model.enter(id)
    }

    private companion object {
        const val FOLDER = "folder"
    }
}
