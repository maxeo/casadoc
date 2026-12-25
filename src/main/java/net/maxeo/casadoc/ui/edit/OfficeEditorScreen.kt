package net.maxeo.casadoc.ui.edit

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.OfficeEditSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.office.Choice
import net.maxeo.casadoc.edit.office.RunText
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.ReadingPlaces
import net.maxeo.casadoc.ui.SaveCopy
import net.maxeo.casadoc.ui.SheetTabs
import net.maxeo.casadoc.ui.ViewerPage
import net.maxeo.casadoc.ui.files.FileJobs
import java.io.File

/** Un documento di Word o un foglio di Excel che si corregge: la pagina è quella del visore, si tocca un paragrafo o una cella e lo si scrive in basso. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfficeEditorScreen(model: AppViewModel, session: OfficeEditSession) {
    val office = model.office
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var leaving by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var place by rememberSaveable { mutableStateOf(session.shown?.let { ReadingPlaces[it] }.orEmpty()) }
    val page = remember(session, attempt) { ViewerPage(context, File(session.name), "", model, place, session::open) }
    DisposableEffect(page) { onDispose { page.close() } }
    page.onPlace = { place = it }
    page.onEdit = { session.choose(it) }
    val opened = page.opened
    val problem = page.problem ?: opened?.error
    LaunchedEffect(page.lost) { if (page.lost) attempt++ }
    LaunchedEffect(opened) {
        if (opened == null || problem != null) return@LaunchedEffect
        page.edit()
        page.choose(session.choice?.id.orEmpty())
    }
    var drawn by remember(page) { mutableIntStateOf(session.version) }
    // finché si ridisegna, dei cambi arrivati nel frattempo conta solo l'ultimo
    LaunchedEffect(page, opened, session.version) {
        if (opened == null || drawn == session.version) return@LaunchedEffect
        drawn = session.version
        try {
            withContext(Dispatchers.IO) { page.refresh() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            model.say(FileJobs.explain(e))
        }
    }
    LaunchedEffect(session.choice?.id) { if (opened != null) page.choose(session.choice?.id.orEmpty()) }

    val copy = rememberLauncherForActivityResult(SaveCopy()) { target -> if (target != null) office.saveCopy(target) }
    // di traverso, con la tastiera aperta, resta posto solo per quello che si scrive
    val low = LocalConfiguration.current.screenHeightDp < 480
    val tight = WindowInsets.isImeVisible && low
    // con un campo aperto, di traverso, le altre barre lasciano il posto alla pagina
    val bars = !tight && !(low && session.choice != null)
    fun leave() {
        scope.launch {
            session.collect()
            if (session.dirty) leaving = true else office.close()
        }
    }
    LightSystemIcons(false)
    TopBackHandler(model) { if (session.choice != null) session.choose(null) else if (!session.saving) leave() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).imePadding()) {
            if (!tight) Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                val tint = MaterialTheme.colorScheme.onSurface
                IconAction(Icons.Back, stringResource(R.string.common_close), enabled = !session.saving, onClick = ::leave)
                Column(Modifier.weight(1f)) {
                    Text(session.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(stringResource(if (session.saving) R.string.document_saving else if (session.dirty) R.string.document_not_saved else R.string.document_saved), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (opened?.layout == "paper") IconAction(if (page.fluid) Icons.Document else Icons.Letter, stringResource(if (page.fluid) R.string.viewer_as_pages else R.string.viewer_fluid), tint = tint) { page.fluid(!page.fluid) }
                OverflowMenu(stringResource(R.string.common_more), listOf(MenuAction(Icons.Save, stringResource(R.string.officeedit_save_copy)) {
                    try {
                        copy.launch(session.name to FileTypes.mimeOf(session.name)!!)
                    } catch (e: ActivityNotFoundException) {
                        model.say(UiText(R.string.common_no_file_picker))
                    }
                }))
                Button({ office.save() }, Modifier.heightIn(min = 48.dp), enabled = session.dirty && !session.saving) { Text(stringResource(R.string.common_save)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                if (problem != null) Column(Modifier.padding(32.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
                    Text(problem, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    Button({ attempt++ }) { Text(stringResource(R.string.common_retry)) }
                } else key(page) { AndroidView({ page.view }, Modifier.fillMaxSize()) }
            }
            if (opened?.layout == "sheet" && opened.parts.size > 1 && bars && !WindowInsets.isImeVisible) SheetTabs(opened.parts, page.part, null, MaterialTheme.colorScheme.onSurface) { page.run("viewer.sheet($it)") }
            session.choice?.let { ChoiceBar(model, session, it, tight, if (bars) Modifier else Modifier.navigationBarsPadding()) }
            if (bars) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val tint = MaterialTheme.colorScheme.onSurface
                    IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = session.canUndo && !session.saving, tint = tint) { session.move(back = true) }
                    IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = session.canRedo && !session.saving, tint = tint) { session.move(back = false) }
                    if (session.choice == null) Text(stringResource(if (session.isWord) R.string.officeedit_tap_paragraph else R.string.officeedit_tap_cell), Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (leaving) LeaveDialog(session.name, { leaving = false }, { office.save(close = true) }, office::close)
    session.clash?.let { clash -> ClashDialog(session.name, { session.clash = null }) { office.save(force = true, close = clash.close) } }
}

/** Il campo del paragrafo o della cella che si corregge, o perché non si può. */
@Composable
private fun ChoiceBar(model: AppViewModel, session: OfficeEditSession, choice: Choice, tight: Boolean, modifier: Modifier) = Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    val tint = MaterialTheme.colorScheme.onSurface
    Column(modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, bottom = 6.dp)) {
        val problem = choice.problem
        if (problem != null) Column(Modifier.padding(end = 12.dp, top = 4.dp)) {
            if (choice.name.isNotEmpty()) Text(choice.name + if (choice.text.isEmpty()) "" else "  " + choice.text, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(problem.toString(), style = MaterialTheme.typography.bodyMedium)
        } else {
            val focus = remember { FocusRequester() }
            var value by remember(choice.id, session.redrawn) { mutableStateOf(session.typed.let { TextFieldValue(it, TextRange(it.length)) }) }
            val refused = session.refused
            LaunchedEffect(choice.id) { focus.requestFocus() }
            OutlinedTextField(value, {
                // i pezzi fissi non si possono togliere, spostare o aggiungere
                if (it.text.count { c -> c == RunText.FIXED } != value.text.count { c -> c == RunText.FIXED }) model.say(UiText(R.string.officeedit_fixed_piece))
                else {
                    value = it
                    session.type(it.text)
                }
            }, Modifier.fillMaxWidth().padding(end = 12.dp).focusRequester(focus),
                label = { Text(if (session.isWord) stringResource(R.string.officeedit_paragraph) else "${choice.name} · ${choice.meaning?.invoke(value.text) ?: ""}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingText = if (refused != null) ({ Text(refused.toString()) }) else if (choice.hasFixed && !tight) ({ Text(stringResource(R.string.officeedit_fixed_note)) }) else null,
                isError = refused != null, maxLines = if (tight) 2 else 5, shape = MaterialTheme.shapes.small, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
            if (session.isWord) {
                if (choice.canAdd) IconAction(Icons.Add, stringResource(R.string.officeedit_add_after), tint = tint, onClick = { session.addAfter() })
                if (choice.canDelete) IconAction(Icons.Trash, stringResource(R.string.officeedit_delete), tint = tint, onClick = { session.delete() })
            } else {
                IconAction(Icons.Right, stringResource(R.string.edit_cell_right), tint = tint) { session.beside(down = false) }
                IconAction(Icons.Down, stringResource(R.string.edit_cell_below), tint = tint) { session.beside(down = true) }
            }
            if (session.refused != null) IconAction(Icons.Undo, stringResource(R.string.officeedit_restore), tint = tint, onClick = { session.restore() })
            IconAction(Icons.Close, stringResource(if (session.isWord) R.string.officeedit_close else R.string.edit_cell_close), tint = tint, onClick = { session.choose(null) })
        }
    }
}
