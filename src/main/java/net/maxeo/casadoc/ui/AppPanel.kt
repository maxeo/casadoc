package net.maxeo.casadoc.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.Archive
import net.maxeo.casadoc.format.ManifestItem
import java.io.File

private class Read(val app: AppPackage?)

/** In cima al contenuto di un apk: che app è, se c'è già, e il pulsante per installarla. */
@Composable
fun AppPanel(model: AppViewModel, item: ManifestItem, file: File, archive: Archive) {
    val context = LocalContext.current
    // si rilegge anche a ogni ritorno sull'app: nel frattempo può essere stata installata
    val resumed = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow
    val state by produceState(androidx.lifecycle.Lifecycle.State.RESUMED, resumed) { resumed.collect { value = it } }
    val read by produceState<Read?>(null, file, state) { if (state == androidx.lifecycle.Lifecycle.State.RESUMED) value = withContext(Dispatchers.IO) { Read(AppPackage.read(context, item, file, archive)) } }
    var open by rememberSaveable { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val app = (read ?: return).app ?: return Banner(Icons.Warning, stringResource(R.string.apps_unrecognized), Modifier.padding(16.dp))
    Panel(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                app.icon?.let { Image(it, null, Modifier.size(56.dp)) } ?: IconTile(Icons.File, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, 56.dp)
                Column(Modifier.weight(1f)) {
                    Text(app.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.apps_version, app.version), style = MaterialTheme.typography.bodyMedium, color = quiet)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(app.id, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.apps_from_android, app.android), style = MaterialTheme.typography.bodyMedium)
                Text(app.installedText, style = MaterialTheme.typography.bodyMedium)
            }
            Button({ app.install(model) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.apps_install)) }
            if (app.permissions.isEmpty()) Text(stringResource(R.string.apps_no_permissions), style = MaterialTheme.typography.bodyMedium, color = quiet)
            else {
                Row(Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.apps_permissions_count, app.permissions.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Icon(if (open) Icons.Up else Icons.Down, if (open) stringResource(R.string.common_close) else stringResource(R.string.common_show), Modifier.size(24.dp))
                }
                if (open) PermissionList(app.permissions)
            }
        }
    }
}
