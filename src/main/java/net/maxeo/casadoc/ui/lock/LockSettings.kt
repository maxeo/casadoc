package net.maxeo.casadoc.ui.lock

import android.content.ActivityNotFoundException
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.lock.AppLock
import net.maxeo.casadoc.lock.DeviceAuth
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.ui.Choice
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.SettingMark
import net.maxeo.casadoc.ui.SettingsDivider
import net.maxeo.casadoc.ui.settings.Setting

/** La pagina «Blocco» delle impostazioni. Ogni cambiamento vuole che ci si faccia riconoscere: se no lo toglierebbe chi trova l'app aperta. */
@Composable
fun Reserved.LockSettings(model: AppViewModel, mark: SettingMark = { Modifier }) {
    val lock = model.app.lock
    val activity = LocalActivity.current ?: return
    var missing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    fun sure(change: () -> Unit) {
        if (!DeviceAuth.available(activity)) missing = true
        else DeviceAuth.ask(activity, DeviceAuth.title()) { if (it) change() }
    }

    Choice(stringResource(R.string.lock_what), LockScope.entries, lock.scope, {
        stringResource(when (it) {
            LockScope.OFF -> R.string.lock_scope_off
            LockScope.APP -> R.string.lock_scope_app
            LockScope.DOCUMENTS -> R.string.common_documents
            LockScope.FOLDERS -> R.string.lock_scope_folders
        })
    }, stringResource(R.string.lock_about), sheet = true, modifier = mark(Setting.LOCK_SCOPE)) { x ->
        when {
            x == LockScope.FOLDERS && lock.engaged -> sure {
                lock.unlock()
                choosing = true
            }
            x == LockScope.FOLDERS -> if (model.folders.all.isEmpty()) model.say(UiText(R.string.lock_no_folders)) else choosing = true
            x != lock.scope -> sure { lock.choose(x) }
        }
    }
    if (lock.scope == LockScope.FOLDERS) Text(pluralStringResource(R.plurals.lock_folders_count, lock.folders.size, lock.folders.size), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    if (lock.on) {
        SettingsDivider()
        Choice(stringResource(R.string.lock_wait), AppLock.WAITS, lock.minutes, { if (it == 0) stringResource(R.string.lock_wait_now) else pluralStringResource(R.plurals.lock_wait_minutes, it, it) },
            stringResource(R.string.lock_wait_detail), modifier = mark(Setting.LOCK_WAIT)) { x ->
            if (x != lock.minutes) sure { lock.wait(x) }
        }
    }

    if (choosing) FolderChoice(model, { choosing = false }) { chosen -> sure { lock.choose(LockScope.FOLDERS, chosen) } }
    if (missing) ConfirmDialog(stringResource(R.string.lock_missing_title), stringResource(if (lock.on) R.string.lock_gone_text else R.string.lock_missing_text), stringResource(R.string.common_open_settings), danger = false, { missing = false }) {
        try {
            activity.startActivity(DeviceAuth.setup())
        } catch (e: ActivityNotFoundException) {
            model.say(UiText(R.string.document_no_app))
        }
    }
}

@Composable
private fun Reserved.FolderChoice(model: AppViewModel, onDismiss: () -> Unit, onChosen: (Set<String>) -> Unit) {
    val tree = model.folders
    var chosen by remember { mutableStateOf(model.app.lock.folders.filter { tree[it] != null }.toSet()) }
    AlertDialog(onDismiss,
        title = { Text(stringResource(R.string.lock_choose_folders), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (f in tree.all.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { tree.path(it.id) })) {
                    // con lei lo è già tutto quello che contiene
                    val above = tree.way(f.parent).any { it.id in chosen }
                    Row(Modifier.fillMaxWidth().toggleable(above || f.id in chosen, enabled = !above, role = Role.Checkbox) { chosen = if (it) chosen + f.id else chosen - f.id }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(above || f.id in chosen, null, Modifier.padding(end = 12.dp), enabled = !above)
                        Text(tree.path(f.id).removePrefix("CasaDoc/").replace("/", " › "), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                onDismiss()
                onChosen(chosen)
            }, enabled = chosen.isNotEmpty()) { Text(stringResource(R.string.lock_choose)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}
