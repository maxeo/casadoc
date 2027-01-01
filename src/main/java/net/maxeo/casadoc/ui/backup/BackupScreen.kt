package net.maxeo.casadoc.ui.backup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.backup.Backups
import net.maxeo.casadoc.backup.Backups.Companion.text
import net.maxeo.casadoc.backup.VaultBack
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.files.SaveAction
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.rememberSavePlace
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.Toggle
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.JobCard
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.shortDate
import net.maxeo.casadoc.ui.studio.EditorIcon
import net.maxeo.casadoc.ui.sizeText
import net.maxeo.casadoc.ui.guides.HowToButton

/** Fare una copia di Documenti in un file solo, e rimetterla. */
@Composable
fun Reserved.BackupScreen(model: AppViewModel) {
    val backups = model.backups
    val close = backups::close
    BackHandler(onBack = close)
    val job by model.app.files.state.collectAsState()
    val pick = rememberFilePicker(PickKind.FILES, multiple = false) { uris -> uris.firstOrNull()?.let { backups.check(it, null) } }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().imePadding()) {
            FilesTop(stringResource(R.string.backup_title), close) { HowToButton(model, "backup") }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.backup_about), Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                // senza documenti si è qui per ripristinare; l'ordine poi non cambia sotto le dita
                val restoreFirst = rememberSaveable { model.documents.isNullOrEmpty() }
                VaultNotes(backups)
                ProjectNotes(backups)
                if (restoreFirst) Restoring(pick, idle = job == null)
                AutoBackupPanel(model, idle = job == null)
                NewBackup(model, idle = job == null)
                if (!restoreFirst) Restoring(pick, idle = job == null)
            }
            job?.let { JobCard(it, model.app.files::cancel, Modifier.navigationBarsPadding()) }
        }
    }
    backups.closed?.let { PasswordDialog(it, { backups.closed = null }) { p -> backups.check(it.uri, p) } }
    backups.ready?.let { ReadyDialog(backups, it) }
    backups.stuck?.let { s ->
        ConfirmDialog(stringResource(R.string.backup_without_vault_title), stringResource(R.string.backup_without_vault_text), stringResource(R.string.backup_without_vault), danger = true, { backups.stuck = null }) {
            backups.create(s.place, s.password, s.trash, withVault = false)
        }
    }
    if (backups.costing) ConfirmDialog(stringResource(R.string.backup_auto_cost_title), stringResource(R.string.backup_auto_cost_text), stringResource(R.string.backup_auto_now), danger = false, { backups.costing = false }) { model.app.autoBackups.now() }
}

/** Che cosa succede alla cassaforte: vale per tutte le copie, a mano e automatiche. */
@Composable
private fun Reserved.VaultNotes(backups: Backups) {
    backups.vaultBack?.text?.let { Banner(Icons.Info, stringResource(it)) }
    val size = backups.size?.takeIf { it.vaults > 0 } ?: return
    // in una copia che non la contiene il codice non cambia niente
    if (backups.vaultUnsaved) return Banner(Icons.Warning, stringResource(R.string.backup_vault_unsaved))
    if (size.codeless) Banner(Icons.Warning, stringResource(R.string.backup_vault_no_code) + " " + stringResource(R.string.backup_vault_no_code_detail))
    Banner(Icons.Lock, stringResource(R.string.backup_vault_included))
}

/** I progetti dell'editor video: quanti entrano, e che cosa di loro resta nel telefono. Vale per tutte le copie. */
@Composable
private fun Reserved.ProjectNotes(backups: Backups) {
    val p = backups.size?.projects?.takeIf { it.count > 0 } ?: return
    Banner(EditorIcon, pluralStringResource(R.plurals.backup_projects, p.count, p.count, sizeText(p.bytes)))
    if (p.outside > 0) Banner(Icons.Warning, pluralStringResource(R.plurals.backup_projects_outside, p.outside, p.outside, sizeText(p.outsideBytes)) + " " +
        stringResource(R.string.backup_projects_how, stringResource(R.string.photoedit_save_as).trimEnd('…'), stringResource(R.string.videodoc_name)))
}

@Composable
private fun Reserved.Restoring(pick: () -> Unit, idle: Boolean) {
    SectionTitle(stringResource(R.string.backup_restore_section), Modifier.padding(start = 4.dp, top = 12.dp))
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.backup_restore_about), style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(pick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = idle) { Text(stringResource(R.string.backup_choose), style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@Composable
private fun Reserved.NewBackup(model: AppViewModel, idle: Boolean) {
    val backups = model.backups
    val context = LocalContext.current
    var trash by rememberSaveable { mutableStateOf(false) }
    var protect by rememberSaveable { mutableStateOf(true) }
    // la password non si salva da nessuna parte, nemmeno se Android chiude l'app mentre si sceglie dove mettere la copia
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var renouncing by remember { mutableStateOf(false) }
    val revision by model.app.revision.collectAsState()
    LaunchedEffect(trash, revision) { backups.measure(trash) }
    val short = password.length < Backups.MIN_PASSWORD
    val good = !protect || !short && password == again
    fun create(place: SavePlace, what: Backups.Wanted) {
        backups.create(place, what.password, what.trash)
        password = ""
        again = ""
    }
    val save = rememberSavePlace(SaveAction.SAVE) { place ->
        val what = backups.wanted
        backups.wanted = null
        // manca solo se intanto Android ha chiuso l'app
        if (place != null) if (what == null) model.say(UiText(R.string.backup_type_again)) else create(place, what)
    }
    fun wanted() = Backups.Wanted(password.takeIf { protect }, trash)

    SectionTitle(stringResource(R.string.backup_new_section), Modifier.padding(start = 4.dp, top = 12.dp))
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Toggle(stringResource(R.string.backup_with_trash), null, trash) { trash = it }
            Toggle(stringResource(R.string.backup_protect), stringResource(R.string.backup_protect_detail), protect) { if (it) protect = true else renouncing = true }
            if (protect) Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Password(password, stringResource(R.string.files_password), shown, { shown = !shown }, if (password.isNotEmpty() && short) stringResource(R.string.backup_password_short, Backups.MIN_PASSWORD) else null) { password = it }
                Password(again, stringResource(R.string.backup_password_again), shown, null, if (again.isNotEmpty() && again != password) stringResource(R.string.backup_password_differs) else null) { again = it }
                Banner(Icons.Warning, stringResource(R.string.backup_password_warning))
            } else Banner(Icons.Warning, stringResource(if (model.app.lock.on) R.string.backup_open_warning_lock else R.string.backup_open_warning), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
                backups.size?.let { Text(stringResource(R.string.backup_size, sizeText(it.bytes)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                val ready = idle && good && backups.size?.nothing != true
                Button({
                    backups.wanted = wanted()
                    save()
                }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = ready) { Text(stringResource(R.string.backup_create), style = MaterialTheme.typography.titleMedium) }
                if (remember { PhoneStorage(context).granted() }) OutlinedButton({ create(SavePlace.Phone(backups.folder), wanted()) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = ready) {
                    Text(stringResource(R.string.backup_create_here, "${backups.folder.parentFile?.name}/${backups.folder.name}"), style = MaterialTheme.typography.titleMedium)
                }
                Text(stringResource(R.string.backup_elsewhere), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            Toggle(stringResource(R.string.backup_remind), stringResource(R.string.backup_remind_detail), backups.reminding, onChange = backups::remind)
        }
    }
    if (renouncing) ConfirmDialog(stringResource(R.string.backup_renounce_title), stringResource(R.string.backup_open_warning), stringResource(R.string.backup_renounce), danger = true, { renouncing = false }) { protect = false }
}

@Composable
internal fun Reserved.Password(value: String, label: String, shown: Boolean, onShow: (() -> Unit)?, problem: String?, onChange: (String) -> Unit) = OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    shape = MaterialTheme.shapes.small, isError = problem != null, supportingText = problem?.let { { Text(it) } },
    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
    trailingIcon = onShow?.let { { IconAction(Icons.Eye, stringResource(R.string.backup_password_show), onClick = it) } })

@Composable
private fun Reserved.PasswordDialog(c: Backups.Closed, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember(c) { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    AlertDialog(onDismiss,
        title = { Text(stringResource(if (c.wrong) R.string.backup_problem_wrong_password else R.string.backup_password_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.backup_password_text), style = MaterialTheme.typography.bodyLarge)
                Password(password, stringResource(R.string.files_password), shown, { shown = !shown }, null) { password = it }
            }
        },
        confirmButton = { TextButton({ onConfirm(password) }, enabled = password.isNotEmpty()) { Text(stringResource(R.string.lock_open)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable
private fun Reserved.ReadyDialog(backups: Backups, r: Backups.Ready) {
    val plan = r.plan
    // in un'app appena installata si vuole ritrovare tutto com'era; in una già usata si decide
    var settings by remember(r) { mutableStateOf(r.fresh && plan.extras != null) }
    val dismiss = { backups.ready = null }
    AlertDialog(dismiss,
        title = { Text(stringResource(R.string.backup_ready_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                plan.created?.let { Text(stringResource(R.string.backup_ready_made, shortDate(it.take(10))), style = MaterialTheme.typography.bodyLarge) }
                val lines = listOfNotNull(
                    if (plan.added > 0) pluralStringResource(R.plurals.backup_ready_new, plan.added, plan.added, sizeText(plan.bytes)) else null,
                    if (plan.trashed > 0) pluralStringResource(R.plurals.backup_ready_trash, plan.trashed, plan.trashed) else null,
                    if (plan.present > 0) pluralStringResource(R.plurals.backup_ready_same, plan.present, plan.present) else null,
                    plan.vaults.filter { it.back != VaultBack.SAME }.takeIf { it.isNotEmpty() }?.let { all -> stringResource(R.string.backup_ready_vault, sizeText(all.sumOf { it.bytes })) },
                    if (plan.vaults.isNotEmpty() && plan.vaults.all { it.back == VaultBack.SAME }) stringResource(R.string.backup_ready_vault_same) else null,
                    plan.projects.added.let { if (it > 0) pluralStringResource(R.plurals.backup_ready_projects, it, it) else null },
                    plan.projects.missing.let { if (it > 0) pluralStringResource(R.plurals.backup_ready_projects_missing, it, it) else null },
                    plan.projects.present.let { if (it > 0) pluralStringResource(R.plurals.backup_ready_projects_same, it, it) else null },
                    if (plan.nothing) stringResource(R.string.backup_nothing_new) else null,
                )
                for (l in lines) Text(l, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.backup_ready_safe), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                if (plan.extras != null) Row(Modifier.fillMaxWidth().toggleable(settings, role = Role.Checkbox) { settings = it }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(settings, null, Modifier.padding(end = 12.dp))
                    Text(stringResource(R.string.backup_ready_settings), style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = { TextButton({ backups.restore(r, settings) }, enabled = !plan.nothing || settings) { Text(stringResource(R.string.files_restore)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.common_cancel)) } })
}
