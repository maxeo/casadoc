package net.maxeo.casadoc.ui.web

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.window.AlertDialog

/** Quando la stessa cosa la vogliono modificare due posti: si vede sopra qualunque schermata, sul telefono e da lontano. */
@Composable
internal fun HandDialogs(model: AppViewModel) {
    if (model.viewer != null) model.taking?.let { t ->
        val asked = t.job != null
        AlertDialog({ if (!asked) model.stopTaking() },
            title = { Text(t.browser?.let { stringResource(R.string.webedit_browser_has, it) } ?: stringResource(R.string.webedit_phone_has), style = MaterialTheme.typography.headlineSmall) },
            text = { Text(stringResource(if (asked) R.string.webedit_asked_text else R.string.webedit_look_only), style = MaterialTheme.typography.bodyLarge) },
            confirmButton = { if (!asked) TextButton(t.go) { Text(stringResource(R.string.webedit_ask)) } },
            dismissButton = { TextButton(model::stopTaking) { Text(stringResource(R.string.common_cancel)) } })
    } else model.taking?.let { t ->
        AlertDialog({ model.taking = null },
            title = { Text(stringResource(R.string.edit_take_title), style = MaterialTheme.typography.headlineSmall) },
            text = { Text(stringResource(R.string.edit_take_text, t.browser.orEmpty()), style = MaterialTheme.typography.bodyLarge) },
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
