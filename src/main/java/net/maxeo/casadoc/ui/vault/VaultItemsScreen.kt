package net.maxeo.casadoc.ui.vault

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.files.FilesTop

/** Segnaposto: la pagina di quello che contiene è dell'altra metà della PR. */
@Composable
fun VaultItemsScreen(model: AppViewModel, onSettings: () -> Unit, onCode: () -> Unit) = Column {
    FilesTop(stringResource(R.string.vault_title), model.vault::leave) {
        IconAction(Icons.Lock, stringResource(R.string.lock_choose), onClick = model.app.vault::close)
        IconAction(Icons.Settings, stringResource(R.string.common_settings), onClick = onSettings)
    }
    if (model.app.vault.state?.hasCode == false) Button(onCode) { Text(stringResource(R.string.vault_code_create)) }
}
