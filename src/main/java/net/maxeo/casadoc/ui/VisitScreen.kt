package net.maxeo.casadoc.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.DocumentSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Dialogue
import net.maxeo.casadoc.format.DialogueVersion
import net.maxeo.casadoc.format.Visit
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.format.longDay
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.Search

// colori per le persone che non ne hanno uno nel documento
private val PALETTE = listOf(0xFF138275, 0xFFA44C79, 0xFF525CB1, 0xFFA65D14, 0xFF4F7D1F, 0xFF8A5A00).map { Color(it) }

/** Una visita: dialogo che segue l'audio, riepilogo, lettore in basso. Si cambia solo la spunta delle cose da fare. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VisitScreen(model: AppViewModel, session: DocumentSession, d: Document) {
    val visit = d.visit!!
    val audio = d.manifest.audio
    val player = model.app.player
    val state by player.state.collectAsState()
    var stream by rememberSaveable { mutableIntStateOf(0) }
    val recording = audio.getOrNull(stream)
    val turns = remember(visit, stream) { visit.turnsOf(recording?.id, audio.size > 1) }
    val versions = remember(visit) { Dialogue(d.manifest, visit).versions() }
    val version = model.version.takeIf { it in versions } ?: versions.firstOrNull() ?: DialogueVersion.CLEAN
    val hasSummary = remember(visit) { hasSummary(visit) }
    var tab by rememberSaveable { mutableIntStateOf(if (audio.isEmpty() && hasSummary) 1 else 0) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var result by rememberSaveable { mutableIntStateOf(0) }

    // il lettore è sempre pronto sull'audio scelto: la copia per l'ascolto se c'è, altrimenti l'originale
    LaunchedEffect(recording?.id) {
        val a = recording ?: return@LaunchedEffect
        val file = visit.listening[a.id] ?: a.file
        val length = if (a.duration > 0) a.duration else visit.turnsOf(a.id, audio.size > 1).maxOfOrNull { it.end } ?: 0.0
        player.load("${d.id}/$file", d.file(file), if (audio.size > 1) "${d.manifest.title} · ${a.title}" else d.manifest.title, a.title, length)
    }

    val position by rememberPosition(player, state.key)
    val current by remember(turns) { derivedStateOf { if (audio.isEmpty()) -1 else currentTurn(turns, position) } }
    val dark = MaterialTheme.colorScheme.surface
    val people = remember(visit, dark) {
        visit.people.mapIndexed { i, p -> p.id to PersonView(p.name, (p.color?.let { Color(android.graphics.Color.parseColor(it)) } ?: PALETTE[i % PALETTE.size]).readableOn(dark)) }.toMap()
    }
    val matches = remember(query, turns, version, searching) {
        if (!searching || query.isBlank()) emptyList()
        else turns.flatMapIndexed { i, t -> Search.find(version.of(t), query).map { Match(i, it) } }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun goTo(n: Int) {
        if (matches.isEmpty()) return
        result = (n + matches.size) % matches.size
        scope.launch { list.scrollToItem(matches[result].turn) }
    }
    LaunchedEffect(matches) { if (matches.isNotEmpty()) goTo(0) }
    if (searching) BackHandler {
        searching = false
        query = ""
    }
    val raised = LocalRaised.current
    val typing = WindowInsets.isImeVisible   // con la tastiera aperta lo spazio serve ai risultati
    DisposableEffect(Unit) { onDispose { raised.value = 0.dp } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp && hasSummary && (turns.isNotEmpty() || audio.isNotEmpty())
        val low = maxHeight < 480.dp
        val roomy = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()) {
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.document_back), onClick = model::closeDocument)
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(d.manifest.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = if (low) 1 else 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(d.manifest.date?.let(::shortDate), visit.meetingType).joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (low) 1 else 2, overflow = TextOverflow.Ellipsis)
                }
                if (versions.isNotEmpty()) IconAction(Icons.Search, stringResource(R.string.visit_search)) {
                    searching = !searching
                    if (searching) tab = 0 else query = ""
                }
                DocumentActions(model, d)
            }

            val dialogue: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier) {
                    if (searching) SearchBar(query, { query = it }, matches.size, result, ::goTo) {
                        searching = false
                        query = ""
                    }
                    if (!typing) DialogueTools(audio.map { it.title }, stream, { stream = it }, versions, version) { model.version = it }
                    TurnList(turns, people, version, current, state.playing, list, if (searching && query.isNotBlank()) query else "", matches.getOrNull(result), audio.isNotEmpty()) { t ->
                        player.seek(t.start)
                        player.play()
                    }
                }
            }
            val summary: @Composable (Modifier) -> Unit = { modifier -> SummaryList(visit, d, modifier) { id, done -> session.setTodo(id, done) } }

            if (wide) Row(Modifier.weight(1f).padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp)) {
                summary(Modifier.weight(0.42f))
                dialogue(Modifier.weight(0.58f))
            } else {
                val tabs = hasSummary && turns.isNotEmpty() || hasSummary && audio.isNotEmpty()
                if (tabs) PrimaryTabRow(tab, containerColor = Color.Transparent) {
                    for ((i, name) in listOf(stringResource(R.string.visit_dialogue), stringResource(R.string.visit_overview)).withIndex())
                        Tab(tab == i, { tab = i }, Modifier.heightIn(min = 48.dp), text = { Text(name, style = MaterialTheme.typography.titleMedium) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box(Modifier.weight(1f)) {
                    if (if (tabs) tab == 1 else hasSummary) summary(Modifier.fillMaxSize()) else dialogue(Modifier.fillMaxSize())
                }
            }

            if (audio.isNotEmpty() && !typing) {
                val density = LocalDensity.current
                PlayerPanel(low, Modifier.onSizeChanged { raised.value = with(density) { it.height.toDp() } }, { Spacer(Modifier.navigationBarsPadding()) }) {
                    // in un dialogo lungo i colori si impasterebbero: la barra resta semplice
                    val segments = remember(turns, people) { if (turns.size > 150) emptyList() else turns.map { t -> Segment(t.start, maxOf(t.end, t.start), people[t.person]!!.color) } }
                    PlayerControls(player, state, position, segments, compact = low || roomy)
                }
            }
        }
    }
}

private class PersonView(val name: String, val color: Color)
private class Match(val turn: Int, val range: IntRange)

// l'ultimo intervento già cominciato
private fun currentTurn(turns: List<Visit.Turn>, position: Double): Int {
    var low = 0
    var high = turns.size - 1
    var found = if (turns.isEmpty()) -1 else 0
    while (low <= high) {
        val mid = (low + high) / 2
        if (turns[mid].start <= position + 0.05) {
            found = mid
            low = mid + 1
        } else high = mid - 1
    }
    return found
}

// ---------------------------------------------------------------- dialogo

@Composable
private fun SearchBar(query: String, onChange: (String) -> Unit, count: Int, at: Int, goTo: (Int) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SearchField(query, onChange, stringResource(R.string.visit_search), Modifier.weight(1f).focusRequester(focus))
        if (query.isNotBlank()) {
            Text(if (count == 0) "0" else "${at + 1}/$count", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconAction(Icons.Up, stringResource(R.string.common_result_previous), enabled = count > 0) { goTo(at - 1) }
            IconAction(Icons.Down, stringResource(R.string.common_result_next), enabled = count > 0) { goTo(at + 1) }
        } else IconAction(Icons.Close, stringResource(R.string.common_close_search), onClick = onClose)
    }
}

/** Il flusso audio (solo se sono più d'uno) e la versione del testo (solo se ci sono entrambe). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DialogueTools(streams: List<String>, stream: Int, onStream: (Int) -> Unit, versions: List<DialogueVersion>, version: DialogueVersion, onVersion: (DialogueVersion) -> Unit) {
    if (streams.size < 2 && versions.size < 2) return
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(8.dp)) {
        if (streams.size > 1) {
            var open by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(open, { open = it }, Modifier.weight(1f).widthIn(min = 200.dp)) {
                OutlinedTextField(streams[stream], {}, Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(), readOnly = true, singleLine = true, label = { Text(stringResource(R.string.visit_audio_stream)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) }, shape = MaterialTheme.shapes.small)
                ExposedDropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    streams.forEachIndexed { i, title ->
                        DropdownMenuItem({ Text(title, style = MaterialTheme.typography.bodyLarge) }, {
                            open = false
                            onStream(i)
                        })
                    }
                }
            }
        }
        if (versions.size > 1) SingleChoiceSegmentedButtonRow(Modifier.weight(1f).widthIn(min = 220.dp).align(Alignment.CenterVertically)) {
            versions.forEachIndexed { i, v ->
                SegmentedButton(v == version, { onVersion(v) }, SegmentedButtonDefaults.itemShape(i, versions.size), Modifier.heightIn(min = 48.dp), icon = {}) {
                    Text(if (v == DialogueVersion.CLEAN) stringResource(R.string.visit_clean) else stringResource(R.string.visit_verbatim), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun TurnList(
    turns: List<Visit.Turn>, people: Map<String, PersonView>, version: DialogueVersion, current: Int, playing: Boolean, list: LazyListState,
    query: String, match: Match?, listenable: Boolean, onListen: (Visit.Turn) -> Unit,
) {
    if (turns.isEmpty()) {
        Text(stringResource(R.string.visit_no_transcript), Modifier.padding(24.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        return
    }
    FollowingList(list, current, playing, listenable, match) { follow ->
        itemsIndexed(turns, { _, t -> t.id }) { i, t ->
            TurnView(t, people[t.person]!!, version.of(t), i == current, query, match?.takeIf { it.turn == i }?.range, listenable) {
                follow()
                onListen(t)
            }
        }
    }
}

@Composable
private fun TurnView(t: Visit.Turn, person: PersonView, text: String, current: Boolean, query: String, match: IntRange?, listenable: Boolean, onListen: () -> Unit) {
    ListeningRow(person.color, current, listenable, onListen) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(person.name, Modifier.weight(1f, fill = false), person.color, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(clock(t.start), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(if (query.isEmpty()) AnnotatedString(text) else marked(text, query, match), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun marked(text: String, query: String, match: IntRange?): AnnotatedString {
    val any = SpanStyle(background = MaterialTheme.colorScheme.tertiaryContainer, color = MaterialTheme.colorScheme.onTertiaryContainer)
    val here = SpanStyle(background = MaterialTheme.colorScheme.tertiary, color = MaterialTheme.colorScheme.onTertiary)
    return remember(text, query, match, any) {
        buildAnnotatedString {
            append(text)
            for (r in Search.find(text, query)) addStyle(if (r == match) here else any, r.first, r.last + 1)
        }
    }
}

// ---------------------------------------------------------------- riepilogo

private fun hasSummary(v: Visit) = !v.summary.isNullOrBlank() || v.notes.isNotEmpty() || v.todos.isNotEmpty() || v.medicines.isNotEmpty() || v.vaccinations.isNotEmpty() || v.works.isNotEmpty()

@Composable
private fun SummaryList(v: Visit, d: Document, modifier: Modifier, onTodo: (String, Boolean) -> Unit) {
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp, 14.dp, 16.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        fun section(icon: ImageVector, title: String, count: String? = null, content: @Composable () -> Unit) = item(title) {
            Panel(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Icon(icon, null, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (count != null) Text(count, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    content()
                }
            }
        }
        if (!v.summary.isNullOrBlank()) section(Icons.Summary, tr(R.string.visit_summary)) { Text(v.summary.trim(), style = MaterialTheme.typography.bodyLarge) }
        if (v.notes.isNotEmpty()) section(Icons.Notes, tr(R.string.visit_notes), "${v.notes.size}") {
            for (n in v.notes) Row {
                Text("•", Modifier.widthIn(min = 18.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                Text(n.trim(), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (v.todos.isNotEmpty()) section(Icons.Todo, tr(R.string.visit_todos), "${v.todos.count { it.done }}/${v.todos.size}") {
            Column { for (t in v.todos) TodoRow(t, onTodo) }
        }
        if (v.medicines.isNotEmpty()) section(Icons.Pill, tr(R.string.visit_medicines), "${v.medicines.size}") {
            for (m in v.medicines) Pair2(m.name, m.decision)
        }
        if (v.vaccinations.isNotEmpty()) section(Icons.Syringe, tr(R.string.visit_vaccinations), "${v.vaccinations.size}") {
            for (x in v.vaccinations) Pair2(x.vaccine, listOfNotNull(shortDate(x.date), x.dose, x.booster?.let { stringResource(R.string.visit_booster, shortDate(it)) }, x.batch?.let { stringResource(R.string.visit_batch, it) }).joinToString(" · "))
        }
        if (v.works.isNotEmpty()) section(Icons.Tool, tr(R.string.visit_works), "${v.works.size}") {
            for (x in v.works) Pair2(x.description, listOfNotNull(workName(x.kind), shortDate(x.date), x.place, x.km?.let { stringResource(R.string.visit_km, Formats.number(it)) },
                x.cost?.let { Formats.euro(it) }, x.next?.let { stringResource(R.string.visit_next, shortDate(it)) }).joinToString(" · "))
        }
        if (v.people.isNotEmpty()) section(Icons.Person, tr(R.string.visit_people)) {
            for (p in v.people) Pair2(p.name, p.role)
        }
        d.manifest.date?.let { date -> item("data") { Text(stringResource(R.string.visit_date, longDay(date)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
}

/** Il tipo di un intervento, che nel formato è una parola fissa. */
private fun workName(kind: String) = when (kind) {
    "tagliando" -> tr(R.string.visit_work_service)
    "revisione" -> tr(R.string.visit_work_inspection)
    "riparazione" -> tr(R.string.visit_work_repair)
    "gomme" -> tr(R.string.visit_work_tires)
    "visita" -> tr(R.string.visit_work_visit)
    "vaccino" -> tr(R.string.visit_work_vaccine)
    "trattamento" -> tr(R.string.visit_work_treatment)
    else -> tr(R.string.visit_work_other)
}

@Composable
private fun Pair2(title: String, detail: String?) = Column {
    Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
    if (!detail.isNullOrBlank()) Text(detail.trim(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun TodoRow(t: Visit.Todo, onTodo: (String, Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).toggleable(t.done, role = Role.Checkbox) { onTodo(t.id, it) }.heightIn(min = 48.dp).padding(vertical = 8.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        CheckMark(t.done)
        Column {
            Text(t.text.trim(), style = MaterialTheme.typography.bodyLarge, textDecoration = if (t.done) TextDecoration.LineThrough else null,
                color = if (t.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            if (t.date != null) Text(shortDate(t.date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
