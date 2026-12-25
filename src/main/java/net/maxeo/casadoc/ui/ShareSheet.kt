package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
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

/** Condividere ([save] falso) o salvare una copia di un documento. */
data class ShareRequest(val document: String, val save: Boolean)

/** Che cosa mandare o salvare: il casadoc intero per primo, poi testo, dialogo e registrazioni. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(model: AppViewModel, request: ShareRequest, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val save = LocalSave.current
    val options by produceState<List<ShareOption>?>(null, request) {
        model.session?.takeIf { it.id == request.document }?.settle()
        value = withContext(Dispatchers.IO) {
            runCatching { ShareOptions.of(model.app.library, model.app.library.open(request.document), model.version) }.getOrDefault(emptyList())
        }
    }
    val list = options ?: return
    ModalBottomSheet(onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(if (request.save) stringResource(R.string.common_copy_to_phone) else stringResource(R.string.common_share), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge)
        LazyColumn {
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
