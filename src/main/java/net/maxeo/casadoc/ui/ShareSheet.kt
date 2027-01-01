package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareKind
import net.maxeo.casadoc.ShareOption
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.video.ZoneEdits

/** Condividere ([save] falso) o salvare una copia di un documento. */
data class ShareRequest(val document: String, val save: Boolean)

/** Che cosa mandare o salvare: il casadoc intero per primo, poi testo, dialogo e registrazioni. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(model: AppViewModel, request: ShareRequest, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val save = LocalSave.current
    // un video dà via le riprese com'erano, senza quello che nel montaggio è nascosto
    var bare by remember(request) { mutableStateOf(false) }
    val options by produceState<List<ShareOption>?>(null, request) {
        model.session?.takeIf { it.id == request.document }?.settle()
        value = withContext(Dispatchers.IO) {
            runCatching {
                val d = model.app.library.open(request.document)
                bare = d.video?.let(ZoneEdits::any) == true
                ShareOptions.of(model.app.library, d, model.version)
            }.getOrDefault(emptyList())
        }
    }
    val list = options ?: return
    ModalBottomSheet(onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(if (request.save) stringResource(R.string.common_copy_to) else stringResource(R.string.common_share), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge)
        LazyColumn {
            if (bare) item {
                Text(stringResource(R.string.zones_document), Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                SheetRow(Icons.Film, stringResource(R.string.zones_share_export)) {
                    onDismiss()
                    model.videoEditor.saveAs(request.document)
                }
            }
            items(list, { it.id }) { o ->
                SheetRow(icon(o.kind), o.label.toString(), o.detail.toString()) {
                    scope.launch { state.hide() }.invokeOnCompletion {
                        onDismiss()
                        if (request.save) save(request.document, o) else model.share(o)
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

private fun icon(kind: ShareKind) = when (kind) {
    ShareKind.CASADOC -> Icons.Document
    ShareKind.TEXT -> Icons.Summary
    ShareKind.DIALOGUE -> Icons.Notes
    ShareKind.DATA -> Icons.File
    ShareKind.AUDIO -> Icons.Mic
    ShareKind.FILE -> Icons.Clip
}
