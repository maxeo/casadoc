package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.PairLookOptions
import net.maxeo.casadoc.ui.PairShapes
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands.FROM
import net.maxeo.casadoc.studio.VideoCommands.TO
import net.maxeo.casadoc.studio.VideoCommands.WAS
import net.maxeo.casadoc.studio.VideoCommands.LAYOUT
import net.maxeo.casadoc.studio.VideoCommands.FRAME
import net.maxeo.casadoc.studio.VideoCommands.BORDER
import net.maxeo.casadoc.studio.VideoOrder
import net.maxeo.casadoc.studio.VideoCommands

/** In cima allo spazio delle due camere, al posto della barra dell'editor. */
@Composable
internal fun PairBar(s: EditorSession, editing: PairEditing) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = s.history.canUndo || editing.draft != null) { editing.undo() }
        IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = s.history.canRedo) { editing.redo() }
        Text(stringResource(R.string.studio_two_views), Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() }, textAlign = TextAlign.Center,
            // fra i pulsanti c'è poco posto: coi caratteri molto grandi il titolo cresce meno
            fontSize = 16.sp * minOf(1f, 1.3f / LocalDensity.current.fontScale), lineHeight = 1.3.em, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Button({ editing.leave() }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 16.dp)) { Text(stringResource(R.string.pair_done)) }
    }

/** I comandi delle due camere, sotto le strisce: che cosa si vede, da qui a quando, e la pagina «Aspetto». */
@Composable
internal fun PairPanel(s: EditorSession, editing: PairEditing, sources: Sources, playing: Boolean, missing: Boolean, say: (UiText) -> Unit, toFirst: (String) -> Unit) {
    val place = editing.place
    val look = editing.look
    LaunchedEffect(s.project.files) {
        for (file in s.project.clips.mapNotNull { it.second?.file }) if (file !in editing.lengths) editing.lengths[file] = withContext(Dispatchers.IO) { sources.length(file) }
    }
    if (missing || place == null || look == null) {
        // col file che manca c'è già la scheda sul video
        val pair = s.project.clips.getOrNull(Edits.clipAt(s.project, s.position))?.second != null || s.project.overlays.isNotEmpty()
        if (!missing) Text(stringResource(if (pair) R.string.pair_only_first else R.string.pair_single),
            Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        return
    }
    if (editing.styling) return Style(s, editing, place, look, sources, say, toFirst)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        Views(look, place) { layout -> editing.apply { p -> VideoCommands.layout(PIECE of p.id, FROM of p.span.start, TO of p.span.end, WAS of p.look, LAYOUT of layout) } }
        if (playing) Text(stringResource(R.string.pair_pause), Modifier.heightIn(min = 48.dp).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            // la forma si sceglie subito, senza aprire «Aspetto»
            if (look.layout == PairLayout.INSET) PairShapes(look) { change -> editing.apply { it.chosen(change) } }
            Actions(editing, place, look)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(editing: PairEditing, place: PairPlace, look: PairLook) =
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp)) {
        Action(FlipIcon, stringResource(R.string.studio_swap), look.layout.both) { editing.apply { p -> VideoCommands.swap(PIECE of p.id, FROM of p.span.start, TO of p.span.end) } }
        Action(StyleIcon, stringResource(R.string.pair_style)) { editing.styling = true }
        Extent(editing, place)
    }

@Composable
private fun Action(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.heightIn(min = 48.dp), enabled, contentPadding = PaddingValues(horizontal = 12.dp)) {
        Icon(icon, null, Modifier.size(18.dp))
        Text(label, Modifier.padding(start = 6.dp))
    }

/** Quanto dura una modifica: due scelte, coi tempi scritti. */
@Composable
private fun Extent(editing: PairEditing, place: PairPlace) {
    var choosing by remember { mutableStateOf(false) }
    val shown = place.shown(place.span)
    val label = if (place.whole) stringResource(R.string.pair_whole) else stringResource(R.string.pair_until, clock(shown.last))
    val applies = stringResource(R.string.pair_applies, clock(shown.first), clock(shown.last))
    Box {
        OutlinedButton({ choosing = true }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = applies }, enabled = !place.single,
            contentPadding = PaddingValues(horizontal = 12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
            Text(label, color = MaterialTheme.colorScheme.onSurface)
            if (!place.single) Icon(Icons.Down, null, Modifier.padding(start = 4.dp).size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(choosing, { choosing = false }) {
            // finché il cursore sta fermo il tratto resta quello, anche se la modifica l'ha unito al seguente
            val part = if (place.whole) place.here else place.span
            val next = if (part.end < place.covered.end) R.string.pair_to_change else R.string.pair_to_end
            for ((whole, name, span) in listOf(Triple(false, next, part), Triple(true, R.string.pair_whole, place.covered))) {
                val times = place.shown(span)
                DropdownMenuItem({
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
                        Text("${clock(times.first)} – ${clock(times.last)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }, {
                    if (whole != place.whole) editing.spread(whole)
                    choosing = false
                }, Modifier.semantics {
                    role = Role.RadioButton
                    selected = place.whole == whole
                }, { RadioButton(place.whole == whole, null) })
            }
        }
    }
}

/** Le quattro viste, disegnate come stanno adesso; con parole lunghe o caratteri grandi vanno su due colonne, o una. */
@Composable
private fun Views(look: PairLook, place: PairPlace, choose: (PairLayout) -> Unit) {
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val names = listOf(PairLayout.INSET to R.string.studio_pair_inset, PairLayout.HALVES to R.string.studio_pair_halves, PairLayout.FIRST to R.string.studio_pair_only, PairLayout.SECOND to R.string.studio_pair_only)
        .map { (layout, name) -> layout to stringResource(name, shotLetter(place.shot(if (layout == PairLayout.FIRST) 0 else 1))) }
    val widest = with(LocalDensity.current) { names.maxOf { measurer.measure(it.second, style).size.width }.toDp() } + 14.dp
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val columns = listOf(4, 2, 1).first { it == 1 || (maxWidth - 6.dp * (it - 1)) / it >= widest }
        val cell = (maxWidth - 6.dp * (columns - 1)) / columns
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (row in names.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((layout, name) in row) {
                    val on = look.layout == layout
                    val shape = RoundedCornerShape(12.dp)
                    Surface(Modifier.width(cell).clip(shape).selectable(on, role = Role.RadioButton) { choose(layout) }, shape,
                        if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = if (on) BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface) else null) {
                        Column(Modifier.heightIn(min = 60.dp).padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                            ViewPicture(look.copy(layout = layout), place)
                            Text(name, style = style, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

/** Quello che si sceglie fra poche forme: il riquadro o la sua linea. */
private fun PairPlace.chosen(change: (PairLook) -> PairLook): VideoOrder {
    val to = change(look)
    return if (to.shape != look.shape) VideoCommands.frame(PIECE of id, FROM of span.start, TO of span.end, FRAME of to.shape) else VideoCommands.border(PIECE of id, FROM of span.start, TO of span.end, BORDER of to.border)
}

/** La vista in piccolo, coi colori delle due riprese al posto che hanno adesso. */
@Composable
private fun ViewPicture(look: PairLook, place: PairPlace) {
    val colors = listOf(shotColor(place.lower), shotColor(place.upper))
    Canvas(Modifier.size(40.dp, 24.dp).clip(RoundedCornerShape(4.dp))) {
        val geometry = PairGeometry(size.width / size.height)
        fun fill(index: Int) = drawPath(Path().apply {
            geometry.region(look, index).forEachIndexed { i, p -> if (i == 0) moveTo(p.x * size.width, p.y * size.height) else lineTo(p.x * size.width, p.y * size.height) }
            close()
        }, colors[index])
        when (look.layout) {
            PairLayout.FIRST -> drawRect(colors[0])
            PairLayout.SECOND -> drawRect(colors[1])
            PairLayout.HALVES -> {
                fill(0)
                fill(1)
            }
            PairLayout.INSET -> {
                val inset = if (look.swapped) 0 else 1
                drawRect(colors[1 - inset])
                // sempre la stessa: quella vera può essere grande come il video, e non si capirebbe più
                val part = Size(size.width * .36f, size.height * .5f)
                val at = Offset(size.width * .58f, size.height * .12f)
                drawRect(Color.Black, Offset(at.x - 1.dp.toPx(), at.y - 1.dp.toPx()), Size(part.width + 2.dp.toPx(), part.height + 2.dp.toPx()))
                drawRect(colors[inset], at, part)
            }
        }
    }
}

@Composable
private fun Style(s: EditorSession, editing: PairEditing, place: PairPlace, look: PairLook, sources: Sources, say: (UiText) -> Unit, toFirst: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        IconAction(Icons.Back, stringResource(R.string.common_back)) { editing.styling = false }
        Text(stringResource(R.string.pair_style), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Box(Modifier.padding(end = 8.dp)) { Extent(editing, place) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
        PairLookOptions(look, choose = { change -> editing.apply { it.chosen(change) } }, adjust = editing::attempt,
            finish = { editing.settle(commit = true) }, fine = true,
            reset = { editing.apply { p -> VideoCommands.resetLook(PIECE of p.id, FROM of p.span.start, TO of p.span.end, LAYOUT of p.look.layout) } })
    }
    if (place.free) SheetRow(ToFirstIcon, stringResource(R.string.over_to_first), stringResource(R.string.over_to_first_detail)) {
        editing.settle(commit = true)
        toFirst(place.id)
    } else SheetRow(SplitIcon, stringResource(R.string.studio_separate), stringResource(R.string.studio_separate_detail)) {
        editing.settle(commit = true)
        scope.launch {
            withContext(Dispatchers.IO) { sources.length(place.other) }
            // intanto il progetto può essere cambiato
            if (s.project.clips.none { it.id == place.id && it.second != null } || !s.run(VideoCommands.separate(PIECE of place.id))) return@launch
            editing.leave()
            say(UiText(R.string.studio_separated))
        }
    }
}

internal val StyleIcon = Icons.stroke("Style", "M4 7h10M18 7h2M4 17h2M10 17h10M16 5v4M8 15v4")
