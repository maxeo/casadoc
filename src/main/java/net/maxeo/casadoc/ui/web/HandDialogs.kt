package net.maxeo.casadoc.ui.web

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R

/** Quando la stessa cosa la vogliono modificare il telefono e un browser: si vede sopra qualunque schermata. */
@Composable
internal fun HandDialogs(model: AppViewModel) {
    model.taking?.let { t ->
        AlertDialog({ model.taking = null },
            title = { Text(stringResource(R.string.edit_take_title), style = MaterialTheme.typography.headlineSmall) },
            text = { Text(stringResource(R.string.edit_take_text, t.browser), style = MaterialTheme.typography.bodyLarge) },
            confirmButton = { TextButton(t.go) { Text(stringResource(R.string.edit_take_here)) } },
            dismissButton = { TextButton({ model.taking = null }) { Text(stringResource(R.string.common_cancel)) } })
    }
    model.handAsk?.let { a ->
        // toccare fuori non è una risposta
        AlertDialog({},
            title = { Text(stringResource(R.string.edit_asks_title, a.browser), style = MaterialTheme.typography.headlineSmall) },
            text = { Text(stringResource(R.string.edit_asks_text, a.title), style = MaterialTheme.typography.bodyLarge) },
            confirmButton = { TextButton({ a.answer(true) }) { Text(stringResource(R.string.edit_give)) } },
            dismissButton = { TextButton({ a.answer(false) }) { Text(stringResource(R.string.edit_keep)) } })
    }
}
