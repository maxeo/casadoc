package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.ManifestItem

/** Una cartella fra gli allegati di un casadoc, con quanti file ha in tutto e quanto pesano. */
class AttachmentFolder(val path: String, val count: Int, val size: Long) {
    val name get() = path.substringAfterLast('/')
}

/** Le cartelle dentro [inside], «» per la cima. */
fun foldersIn(all: List<ManifestItem>, inside: String): List<AttachmentFolder> {
    val start = if (inside.isEmpty()) "" else "$inside/"
    return all.filter { it.folder?.startsWith(start) == true }.groupBy { it.folder!!.removePrefix(start).substringBefore('/') }
        .map { (name, items) -> AttachmentFolder(start + name, items.size, items.sumOf { it.size }) }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

@Composable
fun InnerFolderRow(name: String, detail: String, modifier: Modifier, onOpen: () -> Unit) = Panel(modifier, onOpen) {
    Row(Modifier.padding(14.dp, 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        IconTile(Icons.Folder, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, 42.dp)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Right, null, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)
    }
}

/** La cartella che si guarda; toccandola si torna in quella di sopra. */
@Composable
fun InnerFolderTop(inside: String, modifier: Modifier, onUp: () -> Unit) = Panel(modifier, onUp) {
    Row(Modifier.padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(Icons.Back, stringResource(R.string.library_folder_above), Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
        Text(inside.replace("/", " › "), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.StartEllipsis)
    }
}
