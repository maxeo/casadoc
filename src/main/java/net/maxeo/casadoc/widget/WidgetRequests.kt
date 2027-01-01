package net.maxeo.casadoc.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.ui.LocalReserved
import net.maxeo.casadoc.ui.edit.NewFileSheet
import net.maxeo.casadoc.ui.edit.baseName
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.Place

/** Quello che un widget chiede all'app. */
sealed interface WidgetRequest {
    class Open(val target: WidgetTarget) : WidgetRequest
    class Create(val kind: NewFile) : WidgetRequest
    data object Search : WidgetRequest
    data object Clean : WidgetRequest
    data object Access : WidgetRequest
}

/** Le richieste dei widget, dentro l'app. */
class WidgetRequests(private val model: AppViewModel) {
    /** La parte da mostrare, finché la schermata non ci passa. */
    var section by mutableStateOf<Section?>(null)

    /** Si deve poter scrivere subito nella ricerca dei documenti. */
    var searching by mutableStateOf(false)

    /** Quello da creare, mentre si chiede come si chiama. */
    var creating by mutableStateOf<NewFile?>(null)

    /** Fa quello che un widget ha chiesto; falso se non ha chiesto niente. */
    fun take(files: FilesViewModel): Boolean {
        val request = model.app.widgets.request ?: return false
        model.app.widgets.request = null
        model.closeIntro()
        model.viewModelScope.launch {
            model.restored()
            val lock = model.lock
            if (lock.on && needsUnlock(request) && !lock.ask()) return@launch
            if (model.busy) model.say(UiText(R.string.widget_busy)) else run(request, files)
        }
        return true
    }

    // quello che non è protetto si apre anche ad app chiusa
    private suspend fun needsUnlock(request: WidgetRequest): Boolean = when (request) {
        is WidgetRequest.Open -> withContext(Dispatchers.IO) { model.app.widgets.protects(request.target) }
        is WidgetRequest.Create, WidgetRequest.Search -> model.lock.scope != LockScope.FOLDERS
        WidgetRequest.Clean, WidgetRequest.Access -> model.lock.scope == LockScope.APP
    }

    private fun run(request: WidgetRequest, files: FilesViewModel) {
        val target = (request as? WidgetRequest.Open)?.target
        creating = null
        model.settingsOpen = false
        model.inner.clear()
        if (model.session != null && (target as? WidgetTarget.OfLibrary)?.document != model.session?.id) model.closeDocument()
        when (request) {
            is WidgetRequest.Open -> when (target!!) {
                is WidgetTarget.OfLibrary -> model.openEntry(target.document)
                is WidgetTarget.LibraryPlace -> {
                    model.search("")
                    model.enter(target.folder)
                    section = Section.DOCUMENTS
                }
                is WidgetTarget.OnPhone -> if (target.file.isDirectory) phone(files, Place.Folder(target.file)) else model.openFile(target.file)
            }
            is WidgetRequest.Create -> {
                // nasce in cima ai documenti, non nella cartella che si guardava l'ultima volta
                model.enter(null)
                section = Section.DOCUMENTS
                if (request.kind.asksName) creating = request.kind else model.create(request.kind, baseName(request.kind), NewPlace.Documents(null))
            }
            WidgetRequest.Search -> {
                model.search("")
                section = Section.DOCUMENTS
                searching = true
            }
            WidgetRequest.Clean -> phone(files, Place.Cleanup)
            WidgetRequest.Access -> phone(files, Place.Home)
        }
    }

    private fun phone(files: FilesViewModel, place: Place) {
        files.go(place)
        files.arriving = true
    }
}

/** Il nome di quello che si crea dal widget «Nuovo». */
@Composable
fun WidgetCreation(model: AppViewModel) {
    val kind = model.widgets.creating ?: return
    val reserved = LocalReserved.current
    NewFileSheet(stringResource(R.string.library_new_document), emptyList(), { model.widgets.creating = null }, start = kind) { k, name -> model.create(k, name, NewPlace.Documents(null), reserved) }
}
