package net.maxeo.casadoc.ui

import net.maxeo.casadoc.audio.sound
import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.SpokenFile
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.sheet.CellName

private val BACKDROP = Color(0xFF202124)

private enum class PagePanel { NONE, SEARCH, INDEX, TEXT_SIZE, CELL, PDF }

/** Un file da leggere come pagina: lo legge il suo lettore (view/Readers.kt) e lo mostra una WebView senza rete ([ViewerPage]). Con [search] si apre già cercandolo; con
 *  [listen] si è qui per ascoltarlo: chiusa la lettura si va via. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageViewer(model: AppViewModel, item: ManifestItem, file: Content, actions: List<MenuAction>, onShare: () -> Unit, onClose: () -> Unit, search: String? = null, listen: Boolean = false, howTo: MenuAction? = null) {
    val context = LocalContext.current
    var place by rememberSaveable { mutableStateOf(ReadingPlaces[file]) }
    var attempt by remember { mutableIntStateOf(0) }
    // salvato dopo una modifica: si rilegge
    val version = model.editing.version
    val page = remember(file, attempt, version) { ViewerPage(context, file, item.type, model, place) }
    page.openInner = LocalOpenInner.current
    DisposableEffect(page) {
        // uscendo dall'app la schermata non si ridisegna: la pagina di un file della cassaforte va tolta quando si chiude
        val vault = (context.applicationContext as CasadocApp).vault
        val close = page::close
        if (!file.leavesTraces) vault.onClose += close
        onDispose {
            vault.onClose -= close
            page.close()
        }
    }
    var bars by rememberSaveable { mutableStateOf(true) }
    var panel by rememberSaveable { mutableStateOf(if (search == null) PagePanel.NONE else PagePanel.SEARCH) }
    var query by rememberSaveable { mutableStateOf(search.orEmpty()) }
    var mode by rememberSaveable { mutableStateOf(ViewerMode.SCROLL) }
    val problem = page.problem ?: page.opened?.error
    val opened = page.opened?.takeIf { problem == null }
    val tooOld = remember { WebEngine.tooOld(context) }
    val layout = opened?.layout
    val index = remember(opened) { opened?.takeUnless { it.ownReading }?.let { indexEntries(it.layout, it.parts) }.orEmpty() }
    val searching = panel == PagePanel.SEARCH
    // si legge ad alta voce: sulla pagina o, se si è scelto così o lì il testo non si ritrova, come solo testo
    val app = context.applicationContext as CasadocApp
    val speech = context.sound().speech
    var aloud by rememberSaveable { mutableStateOf(listen) }
    var unplaced by rememberSaveable { mutableStateOf(false) }
    var there by rememberSaveable { mutableStateOf(false) }
    val spoken = if (aloud && opened != null) file.file?.let { rememberSpokenFile(it, item.type) } else null
    val document = spoken?.document
    val textOnly = aloud && (app.settings.readAsText || unplaced || spoken?.problem != null)
    val inPlace = aloud && !textOnly
    if (document != null) SpeechSession(document, item.title, page.part, partAt(place, page.part))
    val menu = remember(document) { SpeechMenu(item.title, document, speech, model::say) }
    // mentre si scrive il posto serve alla tastiera
    val docked = inPlace && opened != null && !WindowInsets.isImeVisible
    fun silence() {
        if (listen) onClose()
        aloud = false
        unplaced = false
    }
    page.onTap = { if (!searching) bars = !bars }
    page.onPlace = {
        place = it
        ReadingPlaces[file] = it
    }
    fun show(next: ViewerMode, at: Int = page.part) {
        mode = next
        page.mode(next, at)
    }
    page.onPick = { show(ViewerMode.SCROLL, it) }
    val close = { panel = PagePanel.NONE }

    LightSystemIcons(!textOnly, !textOnly && !docked)
    BackHandler {
        when {
            searching -> close()
            aloud -> silence()
            page.panel -> page.closePanel()
            mode != ViewerMode.SCROLL -> show(ViewerMode.SCROLL)
            else -> onClose()
        }
    }
    LaunchedEffect(page.lost) { if (page.lost) attempt++ }
    // la pagina ricaricata (cambio di tema, processo caduto) riparte sempre scorrendo
    LaunchedEffect(opened) { if (opened != null && mode != ViewerMode.SCROLL) page.mode(mode, page.part) }
    LaunchedEffect(opened, searching, query, if (layout == "sheet") page.part else 0) {
        if (opened == null) return@LaunchedEffect
        delay(250)
        page.find(if (searching) query.trim() else "")
    }
    val presenting = mode == ViewerMode.PRESENTING && opened != null
    if (presenting) FullScreen(page)

    Column(Modifier.fillMaxSize().background(if (presenting) Color.Black else BACKDROP).clickable(remember { MutableInteractionSource() }, null) { }
        .then(if (presenting) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)))) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            when {
                presenting -> Unit
                searching -> Row(Modifier.fillMaxWidth().padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { if (query.isEmpty() || query != search) focus.requestFocus() }
                    IconAction(Icons.Back, stringResource(R.string.common_close_search), onClick = close)
                    SearchField(query, { query = it }, if (layout == "sheet") stringResource(R.string.viewer_search_sheet) else stringResource(R.string.viewer_search_file), Modifier.weight(1f).padding(end = 8.dp).focusRequester(focus))
                }
                mode == ViewerMode.OVERVIEW -> Row(Modifier.fillMaxWidth().padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.viewer_back_to_slides)) { show(ViewerMode.SCROLL) }
                    Text(pluralStringResource(R.plurals.page_slides, index.size, index.size), style = MaterialTheme.typography.titleMedium)
                }
                inPlace && opened != null -> if (bars) Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.pdf_back_to_page), onClick = ::silence)
                    Text(item.title, Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconAction(Icons.Search, stringResource(R.string.common_search)) { panel = PagePanel.SEARCH }
                    menu.Buttons()
                    OverflowMenu(stringResource(R.string.common_more), buildList {
                        add(MenuAction(Icons.Letter, stringResource(R.string.pdf_text_only)) { app.settings.readAsText(true) })
                        addAll(menu.actions())
                        if (index.isNotEmpty()) add(MenuAction(Icons.List, stringResource(R.string.audio_index)) { panel = PagePanel.INDEX })
                        if (layout == "flow") add(MenuAction(Icons.Letter, stringResource(R.string.viewer_text_size)) { panel = PagePanel.TEXT_SIZE })
                        if (layout == "paper") add(MenuAction(if (page.fluid) Icons.Document else Icons.Letter, if (page.fluid) stringResource(R.string.viewer_as_pages) else stringResource(R.string.viewer_fluid)) { page.fluid(!page.fluid) })
                        howTo?.let(::add)
                    })
                }
                bars || opened == null -> Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.common_back), onClick = onClose)
                    Text(item.title, Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (index.isNotEmpty() && layout != "slides") IconAction(Icons.List, stringResource(R.string.audio_index)) { panel = PagePanel.INDEX }
                    if (layout == "paper") IconAction(if (page.fluid) Icons.Document else Icons.Letter, if (page.fluid) stringResource(R.string.viewer_as_pages) else stringResource(R.string.viewer_fluid)) { page.fluid(!page.fluid) }
                    if (opened?.locate == true) IconAction(Icons.Grid, stringResource(R.string.viewer_go_to_cell)) { panel = PagePanel.CELL }
                    if (layout != null && layout != "canvas") IconAction(Icons.Search, stringResource(R.string.common_search)) { panel = PagePanel.SEARCH }
                    IconAction(Icons.Share, stringResource(R.string.common_share), onClick = onShare)
                    OverflowMenu(stringResource(R.string.common_more), buildList {
                        if (opened != null && file.leavesTraces && SpokenFile.supports(file.name, item.type)) add(MenuAction(Icons.Wave, stringResource(R.string.viewer_read_aloud)) {
                            there = false
                            aloud = true
                        })
                        if (layout == "flow" && !opened.ownReading) add(MenuAction(Icons.Letter, stringResource(R.string.viewer_text_size)) { panel = PagePanel.TEXT_SIZE })
                        if (opened != null && (opened.printable || opened.drawing) && file.leavesTraces) {
                            add(MenuAction(Icons.Print, stringResource(R.string.common_print)) { page.print(item.title) })
                            if (opened.printable) add(MenuAction(Icons.Document, stringResource(R.string.viewer_save_pdf)) { panel = PagePanel.PDF })
                        }
                        addAll(actions)
                    })
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                if (tooOld) OldWebView(Color.White)
                else if (problem != null) Column(Modifier.padding(32.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
                    Text(problem, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    if (page.problem != null) Button({ attempt++ }) { Text(stringResource(R.string.common_retry)) }
                } else {
                    key(page) { AndroidView({ page.view }, Modifier.fillMaxSize()) }
                    if (opened == null) Opening(item.title, onClose)
                    else if (layout != "sheet" && !opened.ownReading && opened.parts.size > 1 && mode == ViewerMode.SCROLL) Position(page, opened.parts.size, Modifier.align(Alignment.TopCenter))
                    if (inPlace) BackToPlace(page.away, Modifier.align(Alignment.BottomCenter), page::backToReading)
                }
            }
            if (opened != null && !presenting) Tools(page, opened, index, searching, query, bars && mode == ViewerMode.SCROLL && !aloud, !docked, { panel = PagePanel.INDEX }, ::show)
        }
        if (docked) when {
            document == null || speech.paragraphs == null -> WaitingDock(null)
            speech.paragraph < 0 -> WaitingDock(stringResource(R.string.audio_no_words))
            else -> SpeechDock(document, speech, flat = true, menu::openPages)
        }
    }
    if (inPlace && document != null) ReadOnPage(page, document, speech, there) { unplaced = true }
    if (inPlace) menu.Sheets()
    if (textOnly) ReadingPanel(item.title, document, page.part, model::say, ::silence, howTo = howTo, instead = spoken?.problem?.let { { Note(it) } },
        onPage = if (unplaced || spoken?.problem != null) null else ({
            there = true
            app.settings.readAsText(false)
        }))
    if (opened != null) when (panel) {
        PagePanel.INDEX -> IndexSheet(if (layout == "sheet") stringResource(R.string.viewer_sheets) else stringResource(R.string.audio_index), index.ifEmpty { opened.parts }, page.part, close) {
            page.run(if (layout == "sheet") "viewer.sheet($it)" else "viewer.part($it)")
        }
        PagePanel.TEXT_SIZE -> ChoiceDialog(stringResource(R.string.viewer_text_size), TEXT_SIZES.map { (percent, name) -> "$percent" to stringResource(name) }, "${page.textSize}", close) {
            page.resizeText(it.toInt())
            close()
        }
        PagePanel.CELL -> NameDialog(stringResource(R.string.viewer_go_to_cell), stringResource(R.string.viewer_cell_hint), "", stringResource(R.string.viewer_go), close) { text ->
            if (CellName.typed(text) == null) model.say(UiText(R.string.viewer_cell_invalid, text.take(20))) else page.locate(text)
        }
        PagePanel.PDF -> SaveAsPdf(model, page, item, close)
        else -> Unit
    }
}

/** Quello che sta sotto la pagina: i comandi delle slide, i fogli, i risultati della ricerca. Con [bottom] arriva in fondo allo schermo. */
@Composable
private fun ColumnScope.Tools(page: ViewerPage, opened: OpenedPage, index: List<String>, searching: Boolean, query: String, bars: Boolean, bottom: Boolean, onIndex: () -> Unit, show: (ViewerMode, Int) -> Unit) {
    if (opened.layout == "slides" && bars && !searching) Row(Modifier.fillMaxWidth()) {
        if (index.isNotEmpty()) {
            BarButton(Icons.List, stringResource(R.string.audio_index), color = Color.White, onClick = onIndex)
            BarButton(Icons.Grid, stringResource(R.string.viewer_thumbnails), color = Color.White) { show(ViewerMode.OVERVIEW, page.part) }
        }
        BarButton(Icons.Play, stringResource(R.string.viewer_present), color = Color.White) { show(ViewerMode.PRESENTING, page.part) }
    }
    if (opened.layout == "sheet" && opened.parts.size > 1) SheetTabs(opened.parts, page.part, onIndex) { page.run("viewer.sheet($it)") }
    if (searching) Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val (at, count) = page.hits ?: (0 to -1)
        Text(when {
            query.isBlank() -> stringResource(R.string.common_search_type)
            count < 0 -> stringResource(R.string.common_searching)
            page.more -> pluralStringResource(R.plurals.large_text_searching, count, count)
            count == 0 -> stringResource(R.string.common_not_found)
            else -> stringResource(R.string.common_position, at + 1, count)
        }, Modifier.weight(1f).padding(12.dp), style = MaterialTheme.typography.bodyLarge)
        if (count > 1) {
            IconAction(Icons.Up, stringResource(R.string.common_result_previous)) { page.step(-1) }
            IconAction(Icons.Down, stringResource(R.string.common_result_next)) { page.step(1) }
        }
    }
    if (bottom) Box(Modifier.navigationBarsPadding().imePadding())
}

/** «3 di 12», solo mentre si scorre. */
@Composable
private fun Position(page: ViewerPage, count: Int, modifier: Modifier) {
    var visible by remember(page) { mutableStateOf(false) }
    LaunchedEffect(page.moves) {
        // la prima volta è l'apertura
        if (page.moves < 2) return@LaunchedEffect
        visible = true
        delay(1200)
        visible = false
    }
    AnimatedVisibility(visible, modifier.padding(top = 12.dp), fadeIn(), fadeOut()) {
        Text(stringResource(R.string.common_position, page.part + 1, count), Modifier.background(Color.Black.copy(alpha = 0.7f), CircleShape).padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
    }
}

/** Finché si presenta: schermo intero, di traverso e sempre acceso. */
@Composable
private fun FullScreen(page: ViewerPage) {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(page) {
        val control = WindowCompat.getInsetsController(activity.window, page.view)
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        control.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        control.hide(WindowInsetsCompat.Type.systemBars())
        page.view.keepScreenOn = true
        onDispose {
            activity.requestedOrientation = before
            control.show(WindowInsetsCompat.Type.systemBars())
            page.view.keepScreenOn = false
        }
    }
}
