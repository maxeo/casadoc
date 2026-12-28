package net.maxeo.casadoc.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.AppSpace
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.apps.AppSort
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.apps.SpaceBar
import net.maxeo.casadoc.ui.apps.spaceParts
import net.maxeo.casadoc.ui.sizeText

/** Una fetta della memoria; [onOpen] c'è se si può andare a vedere, [parts] se si sa di che cosa è fatta, [note] la spiega. */
private class Slice(val label: String, val size: Long, val light: Color, val dark: Color, val parts: List<Part> = emptyList(), val note: String? = null, val onOpen: (() -> Unit)? = null)

/** Un «di cui»; senza [color] il pallino non c'è. */
private class Part(val label: String, val size: Long, val color: Color?, val onOpen: (() -> Unit)? = null)

/** Quante fette hanno la loro riga finché non si chiede di vederle tutte. */
private const val FIRST = 2

/** Che cosa occupa la memoria interna: una barra e, sotto, quanto prende ogni cosa, a cominciare dalle più grandi che si possono aprire. I colori non cambiano con l'ordine. */
@Composable
fun SpacePanel(files: FilesViewModel, apps: AppsViewModel, home: CleanupHome, onApps: (AppSort) -> Unit) = Panel(Modifier.fillMaxWidth()) {
    val space = files.space
    val installed = apps.all
    Column(Modifier.padding(vertical = 14.dp)) {
        Text(stringResource(R.string.files_space_title), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.files_space_used_only, sizeText(home.used)), Modifier.padding(horizontal = 16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (space == null || installed == null || apps.measuring) {
            Text(stringResource(R.string.files_counting), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        fun kind(label: String, light: Long, dark: Long, category: Category) = Slice(label, space.kinds[category] ?: 0, Color(light), Color(dark)) { files.clean(Place.Kind(category)) }
        val archives = space.kinds[Category.ARCHIVES] ?: 0
        val installers = space.kinds[Category.APPS] ?: 0
        val split = AppSpace.of(installed) { it.stored }?.let { spaceParts(it) }.orEmpty()
        val known = listOf(
            kind(stringResource(R.string.common_photos), 0xFF257DE0, 0xFF338CED, Category.PHOTOS),
            kind(stringResource(R.string.common_videos), 0xFFF47230, 0xFFE76624, Category.VIDEOS),
            kind(stringResource(R.string.common_audio), 0xFF00B894, 0xFF00A888, Category.AUDIO),
            kind(stringResource(R.string.common_documents), 0xFFF2A600, 0xFFD28E05, Category.DOCUMENTS),
            Slice(stringResource(R.string.files_space_archives), archives + installers, Color(0xFFEE7FAC), Color(0xFFE24D8B), listOf(
                Part(stringResource(R.string.common_archives), archives, null) { files.clean(Place.Kind(Category.ARCHIVES)) },
                Part(stringResource(R.string.files_installers), installers, null) { files.clean(Place.Kind(Category.APPS)) },
            )),
            Slice(stringResource(R.string.files_space_other), space.kinds[null] ?: 0, Color(0xFF008A17), Color(0xFF0AAC23)) { files.clean(Place.Largest) },
            Slice(if (apps.seesUsage) stringResource(R.string.files_space_apps) else stringResource(R.string.files_space_apps_only), installed.sumOf { it.stored }, Color(0xFF6A4CE2), Color(0xFF9887EF),
                split.map { p -> Part(p.label, p.size, p.color) { onApps(p.sort) } }) { onApps(AppSort.SIZE) },
            Slice(stringResource(R.string.common_trash), home.bin.size, Color(0xFFEC4647), Color(0xFFEB6263)) { files.clean(Place.Bin) },
        )
        val rest = MaterialTheme.colorScheme.outline
        val unknown = (home.used - known.sumOf { it.size }).coerceAtLeast(0)
        val reserved = home.system.reserved.coerceAtMost(unknown)
        val builtIn = installed.sumOf { it.builtIn }
        val all = (known + Slice(stringResource(R.string.files_space_system), unknown, rest, rest, listOf(
            Part(stringResource(R.string.files_space_reserved), reserved, null),
            Part(stringResource(R.string.files_space_service), unknown - reserved, null),
        ), listOfNotNull(
            stringResource(R.string.files_space_service_note),
            if (home.system.outside > 0) stringResource(R.string.files_space_outside_note, sizeText(home.system.outside)) else null,
            if (builtIn > 0 && home.system.outside > 0) stringResource(R.string.files_space_built_in_note, sizeText(builtIn)) else null,
        ).joinToString(" "))).filter { it.size > 0 }
        val total = all.sumOf { it.size }
        val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
        // le quantità le dicono le righe sotto
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(18.dp).clip(RoundedCornerShape(5.dp)).clearAndSetSemantics { }, Arrangement.spacedBy(2.dp)) {
            // sotto l'uno per cento una fetta non si vedrebbe
            for (s in all) if (s.size * 100 >= total) Spacer(Modifier.weight(s.size.toFloat()).fillMaxHeight().background(if (dark) s.dark else s.light))
        }
        var opened by rememberSaveable { mutableStateOf<String?>(null) }
        var whole by rememberSaveable { mutableStateOf(false) }
        val sorted = all.sortedByDescending { it.size }
        for (s in if (whole) sorted else sorted.filter { it.onOpen != null || it.parts.any { p -> p.onOpen != null } }.take(FIRST)) {
            val open = s.label == opened
            val toggle = { opened = if (open) null else s.label }
            val action = s.onOpen ?: toggle.takeIf { s.parts.isNotEmpty() }
            Row(Modifier.fillMaxWidth().then(action?.let { Modifier.clickable(onClick = it) } ?: Modifier).heightIn(min = 48.dp).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(if (dark) s.dark else s.light, CircleShape))
                Text(s.label, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyLarge)
                Text(sizeText(s.size), style = MaterialTheme.typography.bodyLarge)
                Box(Modifier.size(48.dp), Alignment.Center) {
                    if (s.parts.isNotEmpty()) IconAction(if (open) Icons.Up else Icons.Down, stringResource(if (open) R.string.files_space_hide_parts else R.string.files_space_show_parts, s.label), onClick = toggle)
                    else if (s.onOpen != null) Icon(Icons.Right, null, Modifier.size(18.dp), MaterialTheme.colorScheme.outline)
                }
            }
            if (open) Column(Modifier.padding(start = 40.dp, bottom = 8.dp)) {
                if (s.parts.all { it.color != null }) SpaceBar(s.parts.map { it.size to it.color!! }, 8.dp, Modifier.padding(end = 48.dp, top = 2.dp, bottom = 6.dp))
                for (p in s.parts.filter { it.size > 0 }) Row(Modifier.fillMaxWidth().then(p.onOpen?.let { Modifier.clickable(onClick = it) } ?: Modifier).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (p.color != null) Box(Modifier.padding(end = 10.dp).size(10.dp).background(p.color, CircleShape))
                    Text(p.label, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    Text(sizeText(p.size), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    Box(Modifier.size(48.dp), Alignment.Center) { if (p.onOpen != null) Icon(Icons.Right, null, Modifier.size(18.dp), MaterialTheme.colorScheme.outline) }
                }
                if (s.note != null) Text(s.note, Modifier.padding(end = 16.dp, top = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (sorted.size > FIRST) TextButton({ whole = !whole }, Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp)) { Text(stringResource(if (whole) R.string.files_show_less else R.string.files_trash_show_all)) }
    }
}
