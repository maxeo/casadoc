package net.maxeo.casadoc.ui.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.backup.AutoSetup
import net.maxeo.casadoc.backup.Backups
import net.maxeo.casadoc.backup.auto.AutoEvery
import net.maxeo.casadoc.backup.auto.AutoState
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.Choice
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.PickRow
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SettingsDivider
import net.maxeo.casadoc.ui.Toggle
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.ui.files.SaveAction
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.rememberSavePlace

/** A che punto sono le copie, e l'interruttore di quelle automatiche con le loro scelte. */
@Composable
internal fun Reserved.AutoBackupPanel(model: AppViewModel, idle: Boolean) {
    val backups = model.backups
    val auto = model.app.autoBackups
    val state = auto.state
    // senza più la chiave la password va riscritta: il posto è già pronto
    val setup = backups.setup ?: if (state.on && state.stopped) remember { AutoSetup() } else null
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Status(model)
            SettingsDivider()
            // l'interruttore c'è solo quando le copie sono accese: prima si impostano, e finché non si tocca «Attiva» non ne parte nessuna
            if (state.on) Toggle(stringResource(R.string.backup_auto_title), stringResource(R.string.backup_auto_detail), true) {
                backups.setup = null
                auto.turnOff()
            } else {
                PickRow(stringResource(R.string.backup_auto_title), stringResource(R.string.backup_auto_detail), stringResource(if (setup == null) R.string.backup_auto_setup else R.string.common_cancel)) {
                    if (setup?.busy != true) backups.setup = if (setup == null) AutoSetup() else null
                }
                if (setup != null) Banner(Icons.Info, stringResource(R.string.backup_auto_unfinished), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            if (state.on || setup != null) {
                Options(model)
                if (setup != null) PasswordSetup(model, setup, idle) else {
                    PickRow(stringResource(R.string.files_password), if (state.open) null else stringResource(R.string.backup_auto_password_kept),
                        stringResource(if (state.open) R.string.backup_renounce else R.string.backup_auto_password_change)) { backups.setup = AutoSetup() }
                    Button(backups::autoNow, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 52.dp), enabled = idle && !auto.running) {
                        Text(stringResource(R.string.backup_auto_now), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun Reserved.Status(model: AppViewModel) {
    val status = backupStatus(model)
    val state = model.app.autoBackups.state
    val (back, sign) = status.mood.tone()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        IconTile(if (status.mood == BackupMood.CALM) Icons.Save else Icons.Warning, back, sign, 40.dp)
        Column(Modifier.weight(1f)) {
            status.lines.forEachIndexed { i, line ->
                if (i == 0) Text(line, color = if (status.mood == BackupMood.BAD) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                else Text(line, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    val problem = state.problem
    if (state.on && problem != null && status.mood == BackupMood.BAD) Banner(Icons.Info, stringResource(problem.advice), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

/** Dove, ogni quanto, quante: valgono appena si toccano. */
@Composable
private fun Reserved.Options(model: AppViewModel) {
    val backups = model.backups
    val auto = model.app.autoBackups
    val state = auto.state
    val place = backups.autoPlace
    val choose = rememberSavePlace(SaveAction.SAVE) { it?.let(backups::moveAuto) }
    PickRow(stringResource(R.string.backup_auto_where), null, place?.let { placeLabel(model.app, it) } ?: stringResource(R.string.backup_auto_where_choose), onClick = choose)
    if (place != null && place !is SavePlace.Remote) Banner(Icons.Phone, stringResource(R.string.backup_auto_here), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    if (place is SavePlace.Remote) Toggle(stringResource(R.string.backup_auto_metered), stringResource(R.string.backup_auto_metered_detail), state.metered) { on -> auto.choose { it.copy(metered = on) } }
    Choice(stringResource(R.string.backup_auto_every), AutoEvery.entries, state.every, { stringResource(it.label) }) { every -> auto.choose { it.copy(every = every) } }
    Choice(stringResource(R.string.backup_auto_keep), AutoState.KEEPS, state.keep, { it.toString() }, stringResource(R.string.backup_auto_keep_detail)) { keep -> auto.choose { it.copy(keep = keep) } }
    Toggle(stringResource(R.string.backup_with_trash), null, state.trash) { on -> auto.choose { it.copy(trash = on) } }
}

@Composable
private fun Reserved.PasswordSetup(model: AppViewModel, setup: AutoSetup, idle: Boolean) {
    val backups = model.backups
    val state = model.app.autoBackups.state
    var shown by remember { mutableStateOf(false) }
    var renouncing by remember { mutableStateOf(false) }
    Toggle(stringResource(R.string.backup_protect), stringResource(R.string.backup_protect_detail), setup.protect) { if (it) setup.protect = true else renouncing = true }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        val warning = stringResource(if (model.app.lock.on) R.string.backup_open_warning_lock else R.string.backup_open_warning)
        if (setup.protect) {
            val short = setup.password.isNotEmpty() && setup.password.length < Backups.MIN_PASSWORD
            Password(setup.password, stringResource(R.string.files_password), shown, { shown = !shown }, if (short) stringResource(R.string.backup_password_short, Backups.MIN_PASSWORD) else null) { setup.password = it }
            Password(setup.again, stringResource(R.string.backup_password_again), shown, null, if (setup.again.isNotEmpty() && setup.again != setup.password) stringResource(R.string.backup_password_differs) else null) { setup.again = it }
            Text(stringResource(R.string.backup_auto_password_kept), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Banner(Icons.Warning, stringResource(R.string.backup_password_warning))
        } else Banner(Icons.Warning, warning)
        Button({ backups.activate(setup) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = idle && setup.good && backups.autoPlace != null) {
            Text(stringResource(if (state.on) R.string.common_save else R.string.backup_auto_activate), style = MaterialTheme.typography.titleMedium)
        }
        if (state.on && !state.stopped) TextButton({ backups.setup = null }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.common_cancel)) }
        if (renouncing) ConfirmDialog(stringResource(R.string.backup_renounce_title), warning, stringResource(R.string.backup_renounce), danger = true, { renouncing = false }) { setup.protect = false }
    }
}

/** Il posto com'è chiamato altrove: «Documents/Casadoc», «NAS › Copie». */
@Composable
private fun Reserved.placeLabel(app: CasadocApp, place: SavePlace): String = when (place) {
    SavePlace.Downloads -> stringResource(R.string.files_downloads)
    is SavePlace.Phone -> remember(place) {
        val volume = PhoneStorage(app).volumes().filter { place.folder.startsWith(it.root) }.maxByOrNull { it.root.path.length }
        val inside = volume?.let { place.folder.relativeTo(it.root).invariantSeparatorsPath }
        if (volume == null) place.folder.path else if (inside!!.isEmpty()) volume.name.toString() else if (volume.removable) "${volume.name} › $inside" else inside
    }
    is SavePlace.Remote -> produceState(place.steps.last().name, place) {
        val name = withContext(Dispatchers.IO) { runCatching { app.remotes.find(place.account)?.account?.name }.getOrNull() } ?: tr(R.string.cloud_gone)
        value = (listOf(name) + place.steps.drop(1).map { it.name }).joinToString(" › ")
    }.value
}
