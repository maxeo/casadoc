package net.maxeo.casadoc.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.ui.vault.VaultItemsDialogs
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareOption
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.ui.developer.ReportPage
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.backup.BackupScreen
import net.maxeo.casadoc.ui.vault.VaultHost
import net.maxeo.casadoc.ui.edit.FileEditorScreen
import net.maxeo.casadoc.ui.edit.OfficeEditorScreen
import net.maxeo.casadoc.camera.CameraStep
import net.maxeo.casadoc.ui.camera.CameraScreen
import net.maxeo.casadoc.ui.camera.CaptureReview
import net.maxeo.casadoc.ui.camera.ExportedVideo
import net.maxeo.casadoc.ui.camera.SavedVideoPlayer
import net.maxeo.casadoc.ui.edit.CameraLauncher
import net.maxeo.casadoc.ui.edit.LeftPagesDialog
import net.maxeo.casadoc.ui.edit.PhotoPdfScreen
import net.maxeo.casadoc.ui.edit.TemplatesScreen
import net.maxeo.casadoc.ui.files.ConvertScreen
import net.maxeo.casadoc.ui.files.FileDialogs
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.Place
import net.maxeo.casadoc.ui.guides.Guides
import net.maxeo.casadoc.ui.guides.GuidesScreen
import net.maxeo.casadoc.ui.files.SaveAction
import net.maxeo.casadoc.ui.files.rememberSavePlace
import net.maxeo.casadoc.ui.intro.IntroMode
import net.maxeo.casadoc.ui.intro.IntroScreen
import net.maxeo.casadoc.ui.pdf.PdfToolsHost
import net.maxeo.casadoc.ui.retouch.LocalCovered
import net.maxeo.casadoc.ui.retouch.RetouchScreens
import net.maxeo.casadoc.ui.web.AskingDialog
import net.maxeo.casadoc.ui.web.ScreenWishDialog
import net.maxeo.casadoc.ui.web.HandDialogs
import net.maxeo.casadoc.ui.web.WebAccessScreen
import net.maxeo.casadoc.widget.WidgetCreation
import java.io.File

/** Apre la scelta di dove salvare una copia: documento e voce. */
val LocalSave = compositionLocalOf<(String, ShareOption) -> Unit> { { _, _ -> } }

@Composable
fun AppRoot(model: AppViewModel, files: FilesViewModel, apps: AppsViewModel, reserved: Reserved?) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    // spazio in basso già occupato dalla schermata (lettore, barra): gli avvisi stanno sopra
    val raised = remember { mutableStateOf(0.dp) }
    // e quello della barra «Documenti / Telefono / Applicazioni»
    val barSpace = remember { mutableStateOf(0.dp) }

    fun reveal(id: String) {
        if (!model.photoEditor.unsaved) model.photoEditor.close()
        model.showInDocuments(id)
    }

    fun reveal(file: File) {
        model.app.library.idOf(file)?.let { return reveal(it) }
        if (!model.photoEditor.unsaved) model.photoEditor.close()
        model.clearScreens()
        files.visit(file)
    }

    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        // solo quando si vede: mentre si sceglie un posto gli avvisi li mostra il selettore
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            merge(model.messages, if (reserved != null) files.jobs.messages else files.jobs.away, model.vaultItems.transfers.notices).collectLatest { n ->
                // coprirebbe il pulsante per andare avanti; com'è andata con gli esempi lo dice già la pagina
                if (model.intro != null) return@collectLatest
                if (n.videoExport && n.file != null) {
                    model.studio.exported = n.file
                    return@collectLatest
                }
                // andandoci si perderebbero le modifiche non ancora salvate
                val document = (n.document ?: n.file?.let(model.app.library::idOf))?.takeIf { !model.engaged }
                val file = n.file?.takeIf { document == null && files.canVisit(it) && !model.engaged }
                val folder = n.folder?.takeIf { !model.busy }
                val text = n.text.toString()
                val action = when {
                    document != null -> tr(R.string.common_show)
                    file != null -> tr(R.string.files_go_to_folder)
                    folder != null -> tr(R.string.common_open)
                    n.retry != null -> tr(R.string.common_retry)
                    n.undo != null -> tr(R.string.document_undo)
                    else -> null
                }
                val answer = snackbar.showSnackbar(text, action, duration = if (action != null || text.length > 50) SnackbarDuration.Long else SnackbarDuration.Short)
                if (answer == SnackbarResult.ActionPerformed) when {
                    document != null -> reveal(document)
                    file != null -> reveal(file)
                    folder != null -> model.samples.open(folder)
                    else -> (n.retry ?: n.undo)?.invoke()
                }
            }
        }
    }
    // dopo una chiusura improvvisa, alla riapertura: un avviso discreto, una volta sola
    var reporting by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (reserved != null && withContext(Dispatchers.IO) { AppLog.takeCrash() } &&
            snackbar.showSnackbar(tr(R.string.problems_crashed), tr(R.string.problems_see), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed
        ) reporting = true
    }
    // con le notifiche spente la versione nuova si dice qui, una volta sola
    val update = model.app.updates.untold.takeIf { reserved != null }
    LaunchedEffect(update) {
        if (update == null) return@LaunchedEffect
        val page = model.app.updates.page()
        val answer = snackbar.showSnackbar(tr(R.string.update_available), tr(R.string.update_action), duration = SnackbarDuration.Long)
        if (answer == SnackbarResult.ActionPerformed) model.launch(page)
        model.app.updates.told()
    }
    LaunchedEffect(Unit) {
        model.launches.collect {
            try {
                context.startActivity(it)
            } catch (e: ActivityNotFoundException) {
                model.say(UiText(R.string.common_no_app_for_file))
            }
        }
    }
    val save = rememberSavePlace(SaveAction.COPY) { model.saveTo(it) }
    CameraLauncher(model)
    // chiuso un file arrivato da un'altra app, si rivede quella: qui resta tutto com'è, audio compreso. Dopo che il visore se n'è andato
    LaunchedEffect(model.stepAside) {
        if (!model.stepAside) return@LaunchedEffect
        model.stepAside = false
        (context as? android.app.Activity)?.moveTaskToBack(true)
    }
    // aprendo un file da un'altra app si vede quello: la modifica rimasta a metà aspetta
    LaunchedEffect(Unit) { if (reserved != null && (context as? android.app.Activity)?.intent?.action in listOf(null, Intent.ACTION_MAIN)) model.photoEditor.restore() }
    // senza lasciapassare la fotocamera non c'è: la chiude OnlyOnPhone
    val camera = model.camera.request?.takeIf { reserved != null }?.takeIf { it.step == CameraStep.LIVE || it.step == CameraStep.REVIEW }
    val projectCamera = model.studio.camera?.takeIf { reserved != null }
    val playback = model.studio.playback
    val covered = camera != null || projectCamera != null || playback != null
    val guide = { Guides.of("camera")?.let { model.guides.show(it) } ?: Unit }
    LaunchedEffect(Unit) {
        delay(5000)
        model.locks.tidy()
    }

    androidx.compose.runtime.CompositionLocalProvider(
        LocalSave provides { document, option ->
            model.rememberSave(document, option)
            save()
        },
        LocalRaised provides raised,
        LocalCovered provides (covered || model.retouching.video != null || model.studio.open != null || model.photoEditor.session != null || model.collage.session != null || model.ready.session != null || model.soundEditor.session != null),
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Box(Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)) {
                // al primo avvio sotto non c'è niente: indietro deve uscire dall'app
                if (model.intro == IntroMode.FIRST) IntroScreen(model, apps, IntroMode.FIRST)
                else AnimatedContent(
                    model.session,
                    transitionSpec = {
                        if (targetState != null) slideInHorizontally { it / 6 } + fadeIn() togetherWith fadeOut()
                        else fadeIn() togetherWith slideOutHorizontally { it / 6 } + fadeOut()
                    },
                    contentKey = { it?.id },
                    label = "schermata",
                ) { session ->
                    if (session == null) MainScreen(model, files, apps, barSpace)
                    else {
                        BackHandler { model.closeDocument() }
                        DocumentScreen(model, session)
                    }
                }
                if (reserved == null) OnlyOnPhone(model)
                if (reserved != null && model.settingsOpen && model.session == null) reserved.SettingsScreen(model, files, apps)
                if (model.intro == IntroMode.AGAIN) IntroScreen(model, apps, IntroMode.AGAIN)
                if (model.photoPdf.name != null) PhotoPdfScreen(model)
                if (model.converting.files != null) ConvertScreen(model, files) { file ->
                    model.converting.close()
                    // sotto può esserci un modulo compilato e non salvato
                    if (model.busy) model.say(UiText(R.string.pdf_save_first)) else reveal(file)
                }
                LeftPagesDialog(model)
                if (model.templates.place != null) TemplatesScreen(model) {
                    // la cartella dei modelli, in «Telefono»
                    model.templates.close()
                    model.settingsOpen = false
                    files.go(Place.Folder(model.templates.folder))
                    files.arriving = true
                }
                model.editing.session?.let { FileEditorScreen(model, it) }
                PdfToolsHost(model)
                model.collage.session?.let { net.maxeo.casadoc.ui.collage.CollageScreen(model, it) }
                model.ready.session?.let { net.maxeo.casadoc.ui.ready.ReadyScreen(model, it) }
                RetouchScreens(model)
                net.maxeo.casadoc.ui.code.CodeScreens(reserved, model, files)
                net.maxeo.casadoc.ui.studio.StudioScreens(model)
                model.office.session?.let { OfficeEditorScreen(model, it) }
                if (reserved != null && model.backups.open) reserved.BackupScreen(model)
                if (reserved != null && model.webOpen) reserved.WebAccessScreen(model)
                if (reserved != null) reserved.VaultHost(model)
                net.maxeo.casadoc.ui.books.BooksHost(model)
                if (camera == null && projectCamera == null) GuidesScreen(model)
                if (reserved != null && reporting) reserved.ReportPage { reporting = false }
            }
            if (camera != null || projectCamera != null) Surface(
                Modifier.fillMaxSize().then(if (playback != null || model.guides.open) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier),
            ) {
                when {
                    camera?.step == CameraStep.REVIEW -> CaptureReview(model.camera, camera)
                    camera != null -> CameraScreen(reserved!!, model.studio, camera.target, model.camera, model.guides.open, guide, ::reveal)
                    projectCamera != null -> CameraScreen(reserved!!, model.studio, projectCamera, null, model.guides.open, guide, ::reveal)
                }
            }
            // dalla fotocamera la guida si apre sopra, e tornando indietro si è di nuovo lì
            if (camera != null || projectCamera != null) GuidesScreen(model)
            if (playback != null) SavedVideoPlayer(playback) { model.studio.playback = null }
            else model.studio.exported?.let { file ->
                ExportedVideo(file, { model.studio.exported = null }, { model.studio.playback = file }, {
                    model.studio.exported = null
                    reveal(file)
                })
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = raised.value + if (model.session == null) barSpace.value else 0.dp)) {
                Snackbar(it, shape = MaterialTheme.shapes.medium)
            }
        }
        Dialogs(model)
        if (reserved != null) reserved.VaultItemsDialogs(model)
        FileDialogs(files)
        if (reserved != null) {
            reserved.AskingDialog(model)
            reserved.ScreenWishDialog(model)
        }
        HandDialogs(model)
        WidgetCreation(model)
    }
}

/** Nella finestra mandata a un browser chi prova ad aprire una di quelle schermate resta dov'è, e lo si dice. */
@Composable
private fun OnlyOnPhone(model: AppViewModel) {
    val asked = model.settingsOpen || model.backups.open || model.webOpen || model.vault.shown || model.vault.ask != null ||
        model.camera.request != null || model.studio.camera != null || model.codes.open == Tool.READ_CODE
    LaunchedEffect(asked) {
        if (!asked) return@LaunchedEffect
        model.settingsOpen = false
        model.backups.close()
        model.webOpen = false
        model.vault.leave()
        model.camera.cancel()
        model.studio.camera = null
        if (model.codes.open == Tool.READ_CODE) model.codes.close()
        model.viewer?.refused()
    }
}

/** Quanto è alta la barra in basso della schermata mostrata. */
val LocalRaised = compositionLocalOf { mutableStateOf(0.dp) }

@Composable
private fun Dialogs(model: AppViewModel) {
    model.work?.let { w ->
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    // richiuso il blocco non si dice su che documento
                    Text(if (model.lock.engaged) stringResource(R.string.lock_working) else w.label.toString(), style = MaterialTheme.typography.titleMedium)
                    if (w.fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ w.fraction }, Modifier.fillMaxWidth())
                }
            },
            confirmButton = { if (w.cancellable) TextButton(model::cancelWork) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    model.conflict?.let { c ->
        AlertDialog(
            onDismissRequest = { model.answerConflict(null) },
            title = { Text(stringResource(R.string.library_conflict_title), style = MaterialTheme.typography.headlineSmall) },
            text = {
                Text(stringResource(R.string.library_conflict, c.existing.title) +
                    if (c.existingEdited) "\n\n" + stringResource(R.string.library_conflict_edited) else "", style = MaterialTheme.typography.bodyLarge)
            },
            confirmButton = { TextButton({ model.answerConflict(false) }) { Text(stringResource(R.string.common_keep_both)) } },
            dismissButton = {
                TextButton({ model.answerConflict(null) }) { Text(stringResource(R.string.common_cancel)) }
                TextButton({ model.answerConflict(true) }) { Text(stringResource(R.string.common_replace)) }
            },
        )
    }
    if (model.refusals.isNotEmpty()) {
        val list = model.refusals
        AlertDialog(
            onDismissRequest = { model.refusals = emptyList() },
            title = { Text(pluralStringResource(R.plurals.library_cannot_open_files, list.size, list.size), style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                    for (r in list.take(20)) Column {
                        Text(r.name, style = MaterialTheme.typography.titleMedium)
                        Text(r.reason.toString(), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            },
            confirmButton = { TextButton({ model.refusals = emptyList() }) { Text(stringResource(R.string.common_understood)) } },
        )
    }
}
