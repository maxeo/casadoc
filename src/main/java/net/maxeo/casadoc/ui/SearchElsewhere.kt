package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.ui.files.Line

/** In fondo a quello che si è trovato: cerca le stesse parole nell'altra parte dell'app, Documenti o Telefono. */
@Composable
fun SearchElsewhere(label: String, query: String, onSearch: () -> Unit) = Line(Icons.Search, label, "«${query.trim()}»", onSearch)

/** Non si è trovato niente; [label], se si può cercare altrove, sta in evidenza. */
@Composable
fun NothingFound(text: String, label: String?, onSearch: () -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
    Icon(Icons.Search, null, Modifier.size(40.dp), MaterialTheme.colorScheme.outline)
    Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    if (label != null) Button(onSearch, Modifier.heightIn(min = 48.dp)) { Text(label, textAlign = TextAlign.Center) }
}
