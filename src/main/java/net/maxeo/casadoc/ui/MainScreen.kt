package net.maxeo.casadoc.ui

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.format.clock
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
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.Tool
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
    Section.TOOLS -> Icons.Tool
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
            Section.TOOLS -> Unit
        }
    }
    val bar = !side && !typing && when (tab) {
        Section.DOCUMENTS, Section.TOOLS -> true
        Section.PHONE -> files.selected.isEmpty()
        Section.APPS -> apps.selected.isEmpty()
    }
    val card = job != null && !typing
    // una registrazione che diventerà un file: quella di un casadoc sta nella sua pagina
    val recording by model.app.recordings.state.collectAsState()
    val tape = recording?.takeIf { it.document == null && !typing }
    val unnamed by model.app.recordings.unnamed.collectAsState()
    val reserved = LocalReserved.current
    if (reserved != null) unnamed?.takeIf { !model.lock.engaged }?.let { r ->
        NameDialog(stringResource(R.string.audio_recording_saved, clock(r.seconds)), stringResource(R.string.common_name), r.name, stringResource(R.string.common_rename), { model.app.recordings.named(reserved) }, FileNames.split(r.name, false).first.length) {
            if (it != r.name) model.rename(r.id, it)
        }
    }
    val under = bar || card || tape != null
    LaunchedEffect(tab, files.place, before, files.granted) {
        if (tab == Section.PHONE && before == Section.TOOLS) {
            when (files.place) {
                Place.Cleanup -> if (files.granted) model.tools.used(Tool.CLEAN)
                Place.Similar -> if (files.granted) model.tools.used(Tool.SIMILAR)
                Place.Bin -> model.tools.used(Tool.TRASH)
                else -> Unit
            }
        }
        if (tab == Section.PHONE && before == Section.TOOLS && files.place == Place.Home) choose(Section.TOOLS)
    }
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
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                for (t in Section.entries) NavigationRailItem(tab == t, { choose(t) }, { Icon(t.icon, null, Modifier.size(24.dp)) },
                    label = { Text(stringResource(t.label), textAlign = TextAlign.Center) })
            }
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
                        }, { text ->
                            files.go(Place.Search(null))
                            files.search(text, null)
                            tab = Section.PHONE
                        })
                        Section.TOOLS -> ToolsScreen(model, files) { destination ->
                            files.go(Place.Home)
                            if (destination == Place.Bin) files.openTrash(null) else files.go(destination)
                            before = Section.TOOLS
                            tab = Section.PHONE
                        }
                        Section.PHONE -> {
                            fun leave() {
                                tab = Section.APPS
                                before = Section.PHONE
                            }
                            FilesScreen(model, files, apps, {
                                apps.showUnused()
                                leave()
                            }, { text ->
                                model.enter(null)
                                model.search(text)
                                tab = Section.DOCUMENTS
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
                    tape?.let { RecorderBar(model.app.recordings, if (reserved == null || model.lock.engaged) it.copy(title = "") else it, (if (card) Modifier else last).padding(10.dp), ask = !model.lock.engaged) }
                    job?.takeIf { card }?.let { JobCard(if (it.secret && model.lock.engaged) FileJob(UiText(R.string.lock_working), "", it.done, it.total) else it, files.jobs::cancel, last) }
                    if (bar) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        val compact = screen.screenWidthDp / density.fontScale < 360
                        val labels = Section.entries.associateWith { stringResource(if (compact && it == Section.APPS) R.string.common_app else it.label) }
                        val base = LocalTextStyle.current.merge(MaterialTheme.typography.labelMedium).copy(letterSpacing = 0.sp, fontSize = if (compact) 10.sp else 12.sp)
                        val measurer = rememberTextMeasurer()
                        // coi caratteri grandi su uno schermo stretto una parola non starebbe nella sua voce, e si spezzerebbe: rimpiccioliscono tutte insieme
                        val room = with(density) { ((screen.screenWidthDp.dp - 8.dp * (labels.size - 1)) / labels.size - 2.dp).toPx() }
                        val widest = remember(labels, base, measurer) { labels.values.flatMap { it.split(' ') }.maxOf { measurer.measure(it, base.copy(fontWeight = FontWeight.Bold), softWrap = false).size.width } }
                        for (t in Section.entries) NavigationBarItem(tab == t, { choose(t) }, { Icon(t.icon, null, Modifier.size(24.dp)) }, label = {
                            Text(labels.getValue(t), textAlign = TextAlign.Center, letterSpacing = 0.sp, fontSize = base.fontSize * minOf(1f, room / widest))
                        })
                    }
                }
            }
        }
    }
    ToolViewer(model)
    PhoneViewers(model, files)
}
