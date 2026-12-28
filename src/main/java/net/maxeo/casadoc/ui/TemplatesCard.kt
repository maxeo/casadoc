package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R

/**
 * La cartella «Modelli» si vede nella pagina principale dei documenti; a libreria vuota al suo posto c'è l'icona in alto. Non si vede nelle
 * sottocartelle, cercando, né a documenti chiusi.
 */
internal fun templatesShown(folder: String?, searching: Boolean, closed: Boolean) = folder == null && !searching && !closed

/**
 * La cartella «Modelli»: non è una cartella vera, apre la schermata dei modelli. Non si sceglie e non ha menu; mentre si scelgono
 * documenti non si tocca.
 */
@Composable
fun TemplatesCard(count: Int?, modifier: Modifier, enabled: Boolean, onOpen: () -> Unit) = SpecialFolderCard(Icons.Templates, stringResource(R.string.library_templates),
    if (count == null) stringResource(R.string.common_counting) else pluralStringResource(R.plurals.library_templates_count, count, count), modifier, enabled, onOpen = onOpen)

/** Una cartella che non è vera, in cima a quelle vere e col suo colore. */
@Composable
fun SpecialFolderCard(icon: ImageVector, title: String, detail: String, modifier: Modifier, enabled: Boolean, lines: Int = 2, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val content: @Composable () -> Unit = {
        Row(Modifier.heightIn(min = 68.dp).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, colors.primary, colors.onPrimary)
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp), Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer, maxLines = lines, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Right, null, Modifier.size(22.dp), colors.onPrimaryContainer)
        }
    }
    val shape = MaterialTheme.shapes.medium
    if (enabled) Surface(onOpen, modifier.fillMaxWidth(), shape = shape, color = colors.primaryContainer, content = content)
    else Surface(modifier.fillMaxWidth(), shape, colors.primaryContainer.copy(alpha = 0.5f), content = content)
}
