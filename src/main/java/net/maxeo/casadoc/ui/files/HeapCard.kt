package net.maxeo.casadoc.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.TrashHeap
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.sizeText

/**
 * In «Pulizia» e negli elenchi che si aprono da lì: quanto occupa ancora il cestino, da svuotare subito, e quanto si è liberato svuotandolo.
 * Senza niente da dire non c'è. Sopra un elenco ([above]) sta fermo, e all'elenco lascia più di metà dello schermo anche col testo grande.
 */
@Composable
internal fun HeapCard(files: FilesViewModel, above: Boolean = false, modifier: Modifier = Modifier) {
    val heap = files.heap
    val freed = files.freed
    if (heap == null && freed == null) return
    var asking by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        if (freed != null) Surface(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.shapes.medium, MaterialTheme.colorScheme.secondaryContainer) {
            Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(Icons.Check, null, Modifier.size(24.dp))
                Text(stringResource(R.string.files_cache_freed, sizeText(freed)), style = MaterialTheme.typography.titleMedium)
            }
        }
        if (heap != null) Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.tertiaryContainer) {
            BoxWithConstraints(Modifier.then(if (above) Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.4f).dp) else Modifier).padding(16.dp)) {
                val size = sizeText(heap.size)
                val scroll = if (above) Modifier.verticalScroll(rememberScrollState()) else Modifier
                // di traverso, sopra un elenco, deve prendere poco posto
                if (maxWidth >= 560.dp) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    HeapText(heap, size, Modifier.weight(1f).then(scroll))
                    EmptyButton(size) { asking = true }
                } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // in una pagina che scorre l'altezza non ha limite, e la parte che resta sarebbe zero
                    HeapText(heap, size, if (above) Modifier.weight(1f, fill = false).then(scroll) else Modifier)
                    EmptyButton(size, Modifier.fillMaxWidth()) { asking = true }
                }
            }
        }
    }
    if (asking && heap != null) EmptyTrashDialog(heap.items, null, { asking = false }, files::deleteForever)
}

@Composable
private fun HeapText(heap: TrashHeap, size: String, modifier: Modifier) = Column(modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
    val arrived = heap.arrived
    Text(stringResource(R.string.files_heap_title, size), style = MaterialTheme.typography.titleMedium)
    Text(if (arrived == null) stringResource(R.string.files_heap_text) else stringResource(R.string.files_heap_more, sizeText(arrived)), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun EmptyButton(size: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Button(onClick, modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.files_heap_empty, size), textAlign = TextAlign.Center) }
