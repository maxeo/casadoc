package net.maxeo.casadoc.ui

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.files.TrashPart
import net.maxeo.casadoc.ui.apps.AppsScreen
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.files.FilesScreen
import net.maxeo.casadoc.ui.files.FileJob
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.JobCard
import net.maxeo.casadoc.ui.files.PhoneViewers
import net.maxeo.casadoc.ui.lock.LockView
import net.maxeo.casadoc.ui.files.Place

internal val Section.icon: ImageVector get() = when (this) {
    Section.DOCUMENTS -> Icons.Document
    Section.PHONE -> Icons.Phone
    Section.APPS -> Icons.App
}

/** Le parti dell'app, la libreria, i file del telefono e le applicazioni, con la barra per passare dall'una all'altra; [barSpace] è quanto occupa in basso. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(model: AppViewModel, files: FilesViewModel, apps: AppsViewModel, barSpace: MutableState<Dp>) {
    var tab by rememberSaveable { mutableStateOf(model.app.settings.start) }
    // dove si torna uscendo dalla parte mostrata
    var before by rememberSaveable { mutableStateOf(Section.DOCUMENTS) }
    val holder = rememberSaveableStateHolder()
    val screen = LocalConfiguration.current
    val density = LocalDensity.current
    // di traverso e sul tablet la barra sta di lato: in basso toglierebbe righe
    val side = screen.screenWidthDp >= 600 || screen.screenWidthDp > screen.screenHeightDp
    val typing = WindowInsets.isImeVisible
    val job by files.jobs.state.collectAsState()
    // toccando la parte in cui si è già si torna al suo inizio
    fun choose(t: Section) {
        before = Section.DOCUMENTS
        if (t != tab) tab = t
        else when (t) {
            Section.DOCUMENTS -> {
                model.search("")
                model.enter(null)
            }
            Section.PHONE -> files.go(Place.Home)
            Section.APPS -> apps.home()
        }
    }
    val bar = !side && !typing && when (tab) {
        Section.DOCUMENTS -> true
        Section.PHONE -> files.selected.isEmpty()
        Section.APPS -> apps.selected.isEmpty()
    }
    val card = job != null && !typing
    // una registrazione che diventerà un file: quella di un casadoc sta nella sua pagina
    val recording by model.app.recordings.state.collectAsState()
    val tape = recording?.takeIf { it.document == null && !typing }
    val under = bar || card || tape != null
    LaunchedEffect(files.arriving) {
        if (files.arriving) {
            tab = Section.PHONE
            before = Section.DOCUMENTS
            files.arriving = false
        }
    }
    LaunchedEffect(model.widgets.section) {
        model.widgets.section?.let { tab = it }
        model.widgets.section = null
    }
    LaunchedEffect(under) { if (!under) barSpace.value = 0.dp }
    DisposableEffect(Unit) { onDispose { barSpace.value = 0.dp } }

    Row(Modifier.fillMaxSize()) {
        if (side) NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer, windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
            Spacer(Modifier.weight(1f))
            for (t in Section.entries) NavigationRailItem(tab == t, { choose(t) }, { Icon(t.icon, null, Modifier.size(24.dp)) }, label = { Text(stringResource(t.label)) })
            Spacer(Modifier.weight(1f))
        }
        Column(Modifier.weight(1f).then(if (side) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)) else Modifier)) {
            Box(Modifier.weight(1f).then(if (under) Modifier.consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)) else Modifier)) {
                if (tab != Section.DOCUMENTS) BackHandler {
                    tab = before
                    before = Section.DOCUMENTS
                }
                // il nome e non la parte: di quella Compose usa un numero che cambia a ogni avvio, e lo stato salvato non si ritroverebbe
                val shut = tab == Section.DOCUMENTS && model.closed(model.folder)
                holder.SaveableStateProvider(if (shut) "lock" else tab.name) {
                    if (shut) LockView(model, if (model.closed(null)) null else ({ model.leaveFolder() }))
                    else when (tab) {
                        Section.DOCUMENTS -> LibraryScreen(model, {
                            files.openTrash(null)
                            tab = Section.PHONE
                        }) {
                            model.templates.openFolder {
                                files.go(Place.Folder(it))
                                files.arriving = true
                            }
                        }
                        Section.PHONE -> {
                            fun leave() {
                                tab = Section.APPS
                                before = Section.PHONE
                            }
                            FilesScreen(model, files, apps, {
                                apps.showUnused()
                                leave()
                            }) { by ->
                                apps.showLargest(by)
                                leave()
                            }
                        }
                        Section.APPS -> AppsScreen(model, apps) {
                            files.openTrash(TrashPart.DOCUMENTS)
                            tab = Section.PHONE
                            before = Section.APPS
                        }
                    }
                }
            }
            if (under) {
                val inset = WindowInsets.navigationBars.getBottom(density)
                Column(Modifier.onSizeChanged { barSpace.value = with(density) { (it.height - inset).coerceAtLeast(0).toDp() } }) {
                    val last = if (bar) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                    tape?.let { RecorderBar(model.app.recordings, if (model.app.lock.engaged) it.copy(title = "") else it, (if (card) Modifier else last).padding(10.dp)) }
                    job?.takeIf { card }?.let { JobCard(if (it.secret && model.app.lock.engaged) FileJob(UiText(R.string.lock_working), "", it.done, it.total) else it, files.jobs::cancel, last) }
                    if (bar) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        for (t in Section.entries) NavigationBarItem(tab == t, { choose(t) }, { Icon(t.icon, null, Modifier.size(24.dp)) }, label = { Text(stringResource(t.label)) })
                    }
                }
            }
        }
    }
    PhoneViewers(model, files)
}
