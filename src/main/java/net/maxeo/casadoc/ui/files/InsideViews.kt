package net.maxeo.casadoc.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.index.IndexPause
import net.maxeo.casadoc.files.index.IndexState
import net.maxeo.casadoc.files.index.Indexer
import net.maxeo.casadoc.files.index.Snippet
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SettingMark
import net.maxeo.casadoc.ui.SettingsDivider
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.Toggle
import net.maxeo.casadoc.ui.settings.Setting
import net.maxeo.casadoc.ui.sizeText

/** «Anche dentro i file», sotto la ricerca; la prima volta spiega che cosa fa e accende la funzione. */
@Composable
fun InsideSwitch(indexer: Indexer, onChange: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().toggleable(indexer.searching, role = Role.Switch) {
        if (it && !indexer.on) asking = true else {
            indexer.look(it)
            onChange()
        }
    }.heightIn(min = 48.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(stringResource(R.string.search_inside), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(indexer.searching, null)
    }
    if (indexer.searching) IndexProgress(indexer.state.collectAsState().value)
    if (asking) TurnOn(indexer, { asking = false }, onChange)
}

@Composable
private fun TurnOn(indexer: Indexer, onDismiss: () -> Unit, onDone: () -> Unit = {}) =
    ConfirmDialog(stringResource(R.string.search_inside), stringResource(R.string.search_explain), stringResource(R.string.search_turn_on), false, onDismiss) {
        indexer.turn(true)
        onDone()
    }

/** A che punto è l'indice; niente se è in pari. */
@Composable
private fun IndexProgress(state: IndexState) {
    val text = stateText(state) ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
        if (state.busy && state.pause == null) {
            if (state.total == 0) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ state.done.toFloat() / state.total }, Modifier.fillMaxWidth())
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun stateText(state: IndexState): String? {
    val done = stringResource(R.string.search_progress, Formats.number(state.done.toLong()), Formats.number(state.total.toLong()))
    return when {
        state.pause != null -> done + " " + stringResource(when (state.pause) {
            IndexPause.BATTERY -> R.string.search_paused_battery
            IndexPause.HEAT -> R.string.search_paused_heat
            IndexPause.SPACE -> R.string.search_paused_space
        })
        state.busy -> if (state.total == 0) stringResource(R.string.search_preparing) else done
        state.photos > 0 -> pluralStringResource(R.plurals.search_photos_left, Formats.quantity(state.photos.toLong()), state.photos)
        else -> null
    }
}

/** La riga di testo intorno a quello che si è trovato. */
@Composable
fun SnippetText(snippet: Snippet) {
    val mark = SpanStyle(MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold, background = MaterialTheme.colorScheme.primaryContainer)
    Text(remember(snippet, mark) {
        buildAnnotatedString {
            append(snippet.text)
            for (m in snippet.marks) addStyle(mark, m.first, m.last + 1)
        }
    }, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** Le voci delle Impostazioni. */
@Composable
fun InsideSettings(indexer: Indexer, mark: SettingMark = { Modifier }) {
    var asking by rememberSaveable { mutableStateOf(false) }
    var erasing by rememberSaveable { mutableStateOf(false) }
    val state by indexer.state.collectAsState()
    val revision by indexer.revision.collectAsState()
    var size by remember { mutableLongStateOf(0) }
    LaunchedEffect(revision, indexer.on) { size = withContext(Dispatchers.IO) { indexer.size() } }
    // appena cancellato l'indice non c'è niente di letto: si torna a dire che cosa fa
    val detail = (if (indexer.on) stateText(state) else null) ?: stringResource(if (indexer.on && state.total > 0) R.string.search_ready else R.string.search_inside_detail)
    Toggle(stringResource(R.string.search_inside_setting), detail, indexer.on, mark(Setting.SEARCH_INSIDE)) { if (it) asking = true else indexer.turn(false) }
    if (indexer.on) {
        SettingsDivider()
        Toggle(stringResource(R.string.search_photos), stringResource(R.string.search_photos_detail), indexer.photos, mark(Setting.SEARCH_PHOTOS), indexer::readPhotos)
        SettingsDivider()
        Box(mark(Setting.SEARCH_ERASE)) { SheetRow(Icons.Trash, stringResource(R.string.search_erase), stringResource(R.string.search_size, sizeText(size))) { erasing = true } }
    }
    if (asking) TurnOn(indexer, { asking = false })
    if (erasing) ConfirmDialog(stringResource(R.string.search_erase), stringResource(R.string.search_erase_text), stringResource(R.string.common_delete), true, { erasing = false }) { indexer.erase() }
}
