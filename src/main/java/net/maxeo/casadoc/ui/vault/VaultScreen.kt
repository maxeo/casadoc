package net.maxeo.casadoc.ui.vault

import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VaultFlow
import net.maxeo.casadoc.VaultFlow.Ask
import net.maxeo.casadoc.VaultFlow.Page
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.lock.DeviceAuth
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.ui.files.SaveAction
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.files.rememberSavePlace

/** La Cassaforte sopra il resto dell'app. Da chiusa quello che contiene non si compone nemmeno: ci sono solo la porta e il codice. */
@Composable
fun Reserved.VaultHost(model: AppViewModel) {
    val flow = model.vault
    val activity = LocalActivity.current ?: return
    // sta qui, e non nella pagina: scegliendo dove salvare quella può cambiare
    val save = rememberSavePlace(SaveAction.SAVE, flow::saveCode)
    // scegliendo si può uscire dall'app, e intanto la cassaforte si chiude: si riapre, e si aggiungono
    val add = rememberFilePicker(PickKind.FILES) { uris -> if (uris.isNotEmpty()) flow.ensureOpen { model.vaultItems.transfers.add(uris) } }
    if (flow.shown) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BackHandler(onBack = flow::back)
        val open = model.app.vault.open
        val setup = flow.setup
        // il riconoscimento di Android, chiudendosi, ridarebbe la tastiera alla pagina dopo, che non ha niente da scrivere
        val keyboard = LocalSoftwareKeyboardController.current
        if (flow.busy) LaunchedEffect(Unit) { keyboard?.hide() }
        // ogni pagina comincia dall'alto
        when (val page = flow.page) {
            Page.HOME -> if (open != null) key(open) { VaultItemsScreen(model, flow::openSettings, flow::addCode, add) } else ClosedPage(model, activity)
            Page.SETUP -> if (setup != null) key(setup.step) { SetupPage(flow, setup, activity) }
            Page.CODE, Page.VERIFY -> key(page) { WholeCodePage(flow, activity) }
            Page.SETTINGS -> VaultSettingsPage(model, activity)
            Page.NEW_PASSWORD -> NewPasswordPage(flow, activity)
            Page.PASSWORD -> PasswordPage(flow)
            Page.APART -> ApartPage(flow, activity)
        }
        // un istante, finché Android non sa del divieto: se no di una registrazione resterebbe un fotogramma
        if (flow.secret && !flow.safe) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { }
    }
    Asks(model, activity, save)
}

@Composable
private fun Reserved.Asks(model: AppViewModel, activity: Activity, save: () -> Unit) {
    val flow = model.vault
    val dismiss = { flow.ask = null }
    val coded = model.app.vault.state?.hasCode == true
    when (flow.ask) {
        null -> Unit
        Ask.SCREEN_LOCK -> ConfirmDialog(stringResource(R.string.lock_missing_title), stringResource(R.string.lock_missing_text), stringResource(R.string.common_open_settings), danger = false, dismiss) {
            try {
                activity.startActivity(DeviceAuth.setup())
            } catch (e: ActivityNotFoundException) {
                model.say(UiText(R.string.document_no_app))
            }
        }
        Ask.NO_CODE -> Notice(stringResource(R.string.vault_no_code_title), stringResource(R.string.vault_no_code_text), stringResource(R.string.common_understood), dismiss)
        Ask.NEW_CODE -> ConfirmDialog(stringResource(R.string.vault_new_code_title), stringResource(R.string.vault_new_code_text), stringResource(R.string.vault_new_code_make), danger = false, dismiss, flow::newCode)
        Ask.COPIES -> Notice(stringResource(R.string.vault_copies), stringResource(if (coded) R.string.vault_copies_coded else R.string.vault_copies_uncoded), stringResource(R.string.vault_fine), dismiss)
        Ask.REMOVE -> ConfirmDialog(stringResource(R.string.vault_remove_title), listOfNotNull(stringResource(R.string.vault_remove_text), stringResource(R.string.vault_old_copies_remove).takeIf { !coded }).joinToString("\n\n"), stringResource(R.string.vault_remove), danger = true, dismiss) { flow.remove(activity) }
        Ask.WATCHED -> ConfirmDialog(stringResource(R.string.screen_vault_title), stringResource(R.string.screen_vault_text, flow.watcher), stringResource(R.string.screen_vault_close), danger = false, dismiss, flow::enterAlone)
        Ask.SAVE_CODE -> ConfirmDialog(stringResource(R.string.vault_save_title), stringResource(R.string.vault_save_text), stringResource(R.string.vault_save_where), danger = false, dismiss, save)
    }
    if (flow.setup?.warning == true) RiskDialog(flow, activity)
    flow.removing?.let { done ->
        AlertDialog({}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text(stringResource(R.string.vault_removing), style = MaterialTheme.typography.titleMedium)
                    if (done < 0) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ done }, Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(flow::stopRemoving) { Text(stringResource(R.string.common_cancel)) } })
    }
}

/** Che cosa si rischia senza il codice: di qui si passa sempre, e la scelta proposta è farlo. */
@Composable
private fun Reserved.RiskDialog(flow: VaultFlow, activity: Activity) {
    val setup = flow.setup ?: return
    AlertDialog(setup::reconsider,
        title = { Text(stringResource(R.string.vault_risk_title), style = MaterialTheme.typography.headlineSmall) },
        text = { Text(stringResource(R.string.vault_risk_text), Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge) },
        // in colonna: a caratteri grandi la riga dei pulsanti di Material ne taglierebbe uno
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(setup::makeCode) { Text(stringResource(R.string.vault_code_create)) }
                TextButton({ flow.refuseCode(activity) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.vault_risk_accept), textAlign = TextAlign.End) }
            }
        })
}

@Composable
private fun Reserved.Notice(title: String, text: String, action: String, onDismiss: () -> Unit) = AlertDialog(onDismiss,
    title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
    text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge) },
    confirmButton = { TextButton(onDismiss) { Text(action) } })
