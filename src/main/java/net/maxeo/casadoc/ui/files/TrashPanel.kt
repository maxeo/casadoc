package net.maxeo.casadoc.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.TrashItem
import net.maxeo.casadoc.files.TrashPart
import net.maxeo.casadoc.files.TrashTotals
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.apps.SpaceBar
import net.maxeo.casadoc.ui.sizeText

/** Quanto occupa il cestino e in quali parti; toccandone una, [onShow] la fa vedere da sola, e ritoccandola si torna a tutto. */
@Composable
internal fun TrashPanel(items: List<TrashItem>, shown: TrashPart?, onShow: (TrashPart?) -> Unit) = Panel(Modifier.fillMaxWidth()) {
    val totals = remember(items) { TrashTotals(items) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // tre toni di quello del cestino in «Pulizia»
    fun color(p: TrashPart) = when (p) {
        TrashPart.ANDROID -> Color(if (dark) 0xFFF7B3B1 else 0xFFA81F22)
        TrashPart.DOCUMENTS -> Color(if (dark) 0xFFEB6263 else 0xFFEC4647)
        TrashPart.FILES -> Color(if (dark) 0xFF9E3A3B else 0xFFF6A5A3)
        TrashPart.CASADOC -> Color.Unspecified
    }
    Column(Modifier.padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sizeText(totals.whole.size), style = MaterialTheme.typography.titleLarge)
                Text(pluralStringResource(R.plurals.files_trash_whole_count, totals.whole.count, totals.whole.count), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            if (shown != null) TextButton({ onShow(null) }) { Text(stringResource(R.string.files_trash_show_all)) }
        }
        SpaceBar(listOf(TrashPart.ANDROID, TrashPart.DOCUMENTS, TrashPart.FILES).map { totals[it].size to color(it) }, 12.dp, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        for (p in TrashPart.entries) {
            val inner = p == TrashPart.DOCUMENTS || p == TrashPart.FILES
            if (totals[p].count == 0 || inner && !totals.split) continue
            // quello di Casadoc diviso in due ha i colori delle sue parti
            val dot = when {
                p != TrashPart.CASADOC -> color(p)
                totals.split -> null
                else -> color(if (totals[TrashPart.DOCUMENTS].count > 0) TrashPart.DOCUMENTS else TrashPart.FILES)
            }
            // se la parte che si guarda qui non ha una riga sua, è tutto il cestino di Casadoc
            val on = p == shown || p == TrashPart.CASADOC && !totals.split && shown != null && shown != TrashPart.ANDROID
            Row(Modifier.fillMaxWidth().background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).toggleable(on, role = Role.Button) { onShow(if (on) null else p) }
                .heightIn(min = 48.dp).padding(start = if (inner) 40.dp else 16.dp, end = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).then(if (dot != null) Modifier.background(dot, CircleShape) else Modifier))
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    Text(stringResource(p.label), style = MaterialTheme.typography.bodyLarge)
                    if (!inner) Text(elements(totals[p].count), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                Text(sizeText(totals[p].size), style = MaterialTheme.typography.bodyLarge)
                Icon(if (on) Icons.Check else Icons.Right, null, Modifier.size(18.dp), if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.outline)
            }
        }
    }
}

/** Che cosa svuotare di [items]: tutto o uno solo dei due cestini, se c'è qualcosa in entrambi; [shown] è la parte che si sta guardando. */
@Composable
internal fun EmptyTrashDialog(items: List<TrashItem>, shown: TrashPart?, onDismiss: () -> Unit, onEmpty: (List<TrashItem>) -> Unit) {
    val totals = remember(items) { TrashTotals(items) }
    val both = totals[TrashPart.ANDROID].count > 0 && totals[TrashPart.CASADOC].count > 0
    // si parte dal cestino che si sta guardando
    var chosen by remember { mutableStateOf(shown?.let { if (it == TrashPart.ANDROID) it else TrashPart.CASADOC }.takeIf { both }) }
    AlertDialog(onDismiss,
        title = { Text(stringResource(R.string.files_trash_empty_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                if (both) for (p in listOf(null, TrashPart.ANDROID, TrashPart.CASADOC)) {
                    val part = p?.let(totals::get) ?: totals.whole
                    Row(Modifier.fillMaxWidth().selectable(chosen == p, role = Role.RadioButton) { chosen = p }.heightIn(min = 56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        RadioButton(chosen == p, null)
                        Column {
                            Text(stringResource(p?.label ?: R.string.files_trash_everything), style = MaterialTheme.typography.bodyLarge)
                            Text("${sizeText(part.size)}, ${elements(part.count)}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else Text("${sizeText(totals.whole.size)}, ${elements(totals.whole.count)}.", style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.files_trash_empty_warning), style = MaterialTheme.typography.bodyLarge)
            }
        },
        confirmButton = {
            TextButton({
                onDismiss()
                onEmpty(items.filter { chosen?.holds(it) != false })
            }, enabled = items.isNotEmpty(), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.files_delete_forever)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}
