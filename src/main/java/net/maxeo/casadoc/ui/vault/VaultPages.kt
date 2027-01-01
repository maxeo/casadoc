package net.maxeo.casadoc.ui.vault

import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.VaultFlow
import net.maxeo.casadoc.VaultFlow.Ask
import net.maxeo.casadoc.VaultFlow.NewPassword
import net.maxeo.casadoc.VaultFlow.Page
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.SecretField
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.vault.VaultLevel
import java.time.Instant
import java.time.ZoneId

/** La porta. Se le chiavi non si leggono lo dice, e non offre niente che possa peggiorare le cose. */
@Composable
internal fun Reserved.ClosedPage(model: AppViewModel, activity: Activity) {
    val flow = model.vault
    val state = model.app.vault.state ?: return
    val maximum = state.level == VaultLevel.MAXIMUM && state.problem == null
    val open = { flow.unlock(activity) }
    VaultPage(flow, stringResource(R.string.vault_title), {
        if (state.problem != null) MainButton(stringResource(R.string.common_retry), Icons.Rotate, !flow.busy, flow::enter)
        else {
            MainButton(stringResource(R.string.common_open), Icons.Finger, !flow.busy, open)
            QuietButton(stringResource(R.string.vault_cannot_open), !flow.busy, flow::cannotOpen)
        }
    }) {
        BigMark(Icons.Lock, stringResource(R.string.vault_closed_title), state.problem?.let { flow.textOf(it).toString() } ?: stringResource(if (maximum) R.string.vault_closed_maximum else R.string.vault_closed_text))
        if (maximum) SecretField(flow.password, stringResource(R.string.vault_its_password), flow.passwordProblem?.toString(), onDone = open, onChange = flow::typePassword)
    }
}

/** Il codice intero: per aprirla quando il telefono non può più, o solo per controllare che quello conservato sia giusto. */
@Composable
internal fun Reserved.WholeCodePage(flow: VaultFlow, activity: Activity) {
    val opening = flow.page == Page.CODE
    val done = { if (opening) flow.recover(activity) else flow.verifyCode() }
    VaultPage(flow, stringResource(if (opening) R.string.vault_recover_title else R.string.vault_verify), {
        MainButton(stringResource(if (opening) R.string.common_open else R.string.vault_check), Icons.Key, !flow.busy, done)
        if (opening) {
            LineButton(stringResource(R.string.vault_recover_retry), Icons.Finger, enabled = !flow.busy, onClick = flow::back)
            QuietButton(stringResource(R.string.vault_recover_none), !flow.busy) { flow.ask = Ask.NO_CODE }
        }
    }) {
        Lead(stringResource(if (opening) R.string.vault_recover_lead else R.string.vault_verify_lead))
        if (opening) Panel(Modifier.fillMaxWidth()) { Text(stringResource(R.string.vault_recover_safe), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
        CodeField(flow.code, stringResource(R.string.vault_code), mistakeText(flow.mistake), HINT, singleLine = false, done) { if (it.length <= 80) flow.typeCode(it.replace("\n", "")) }
    }
}

private const val HINT = "XXXX XXXX XXXX…"

@Composable
internal fun Reserved.NewPasswordPage(flow: VaultFlow, activity: Activity) {
    val done = { flow.setPassword(activity) }
    VaultPage(flow, stringResource(R.string.vault_password_title), { MainButton(stringResource(R.string.vault_next), enabled = !flow.busy, onClick = done) }) {
        Lead(stringResource(if (flow.draftFor == NewPassword.LINK) R.string.vault_password_after_code else R.string.vault_password_lead))
        // la chiave del telefono cambia: chi non ha il codice lo deve sapere prima
        if (flow.draftFor != NewPassword.LINK && !flow.hasCode) Banner(Icons.Warning, stringResource(R.string.vault_old_copies))
        NewPasswordFields(flow.draft, done)
    }
}

/** La password di adesso, prima di un codice nuovo. */
@Composable
internal fun Reserved.PasswordPage(flow: VaultFlow) = VaultPage(flow, stringResource(R.string.vault_its_password), { MainButton(stringResource(R.string.vault_next), enabled = !flow.busy, onClick = flow::confirmPassword) }) {
    Lead(stringResource(R.string.vault_password_for_code))
    SecretField(flow.password, stringResource(R.string.vault_password), flow.passwordProblem?.toString(), onDone = flow::confirmPassword, onChange = flow::typePassword)
}

/** Una cassaforte tornata da una copia: si apre come si apriva allora, e i suoi documenti passano in questa. */
@Composable
internal fun Reserved.ApartPage(flow: VaultFlow, activity: Activity) {
    val x = flow.apart.chosen ?: return
    val byCode = flow.apart::byCode
    val byPhone = { flow.apart.byPhone(activity) }
    val password = x.hasPhone && x.level == VaultLevel.MAXIMUM
    VaultPage(flow, stringResource(R.string.vault_apart_title), {
        if (x.hasCode) MainButton(stringResource(R.string.vault_recover_title), Icons.Key, !flow.busy, byCode)
        if (x.hasPhone) {
            if (x.hasCode) LineButton(stringResource(R.string.vault_apart_phone), Icons.Finger, enabled = !flow.busy, onClick = byPhone)
            else MainButton(stringResource(R.string.vault_apart_phone), Icons.Finger, !flow.busy, byPhone)
        }
    }) {
        Lead(stringResource(R.string.vault_apart_lead))
        Panel(Modifier.fillMaxWidth()) { Text(stringResource(R.string.vault_apart_safe), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
        if (x.hasCode) CodeField(flow.code, stringResource(R.string.vault_code), mistakeText(flow.mistake), HINT, singleLine = false, byCode) { if (it.length <= 80) flow.typeCode(it.replace("\n", "")) }
        if (password) SecretField(flow.password, stringResource(R.string.vault_apart_password), flow.passwordProblem?.toString(), onDone = byPhone, onChange = flow::typePassword)
        if (!x.hasCode && !x.hasPhone && x.problem == null) Banner(Icons.Warning, stringResource(R.string.vault_apart_no_way))
    }
}

@Composable
internal fun Reserved.VaultSettingsPage(model: AppViewModel, activity: Activity) {
    val flow = model.vault
    val vault = model.app.vault
    val state = vault.state ?: return
    val free = !flow.busy
    VaultPage(flow, stringResource(R.string.vault_title)) {
        if (vault.loose) Rows { Line(Icons.Finger, stringResource(R.string.vault_link), stringResource(R.string.vault_link_detail), enabled = free) { flow.link(activity) } }
        if (vault.returns.apart.isNotEmpty()) Rows {
            for (x in vault.returns.apart) Line(Icons.Safe, stringResource(R.string.vault_apart_notice), x.problem?.let { flow.textOf(it).toString() }
                ?: if (x.hasCode) stringResource(R.string.vault_apart_code_detail) else if (x.hasPhone) stringResource(R.string.vault_apart_phone_detail) else null, enabled = free) { flow.apart.open(x) }
        }
        SectionTitle(stringResource(R.string.vault_section_level), Modifier.padding(start = 4.dp, top = 6.dp))
        LevelChoice(state.level, free) { flow.changeLevel(activity, it) }
        Rows { SwitchLine(Icons.EyeOff, stringResource(R.string.vault_shots), stringResource(R.string.vault_shots_detail), vault.covered, free, flow::cover) }
        SectionTitle(stringResource(R.string.vault_code), Modifier.padding(start = 4.dp, top = 6.dp))
        if (!state.hasCode) Banner(Icons.Warning, stringResource(R.string.vault_risk_text))
        Rows {
            if (state.hasCode) {
                Line(Icons.Check, stringResource(R.string.vault_verify), datesText(flow.dates), enabled = free, onClick = flow::openVerify)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Line(Icons.Restore, stringResource(R.string.vault_new_code), stringResource(R.string.vault_new_code_detail), enabled = free) { flow.ask = Ask.NEW_CODE }
            } else Line(Icons.Key, stringResource(R.string.vault_code_create), stringResource(R.string.vault_code_missing), enabled = free, onClick = flow::addCode)
        }
        SectionTitle(stringResource(R.string.common_more), Modifier.padding(start = 4.dp, top = 6.dp))
        Rows {
            if (state.level == VaultLevel.MAXIMUM) {
                Line(Icons.Lock, stringResource(R.string.vault_change_password), null, enabled = free) { flow.askPassword(NewPassword.CHANGE) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            Line(Icons.Save, stringResource(R.string.vault_copies), stringResource(if (state.hasCode) R.string.vault_copies_detail_coded else R.string.vault_copies_detail_uncoded)) { flow.ask = Ask.COPIES }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Line(Icons.Trash, stringResource(R.string.vault_remove), stringResource(R.string.vault_remove_detail), danger = true, enabled = free) { flow.ask = Ask.REMOVE }
        }
        val chip by produceState<Boolean?>(null, vault.open, state) { value = vault.inChip() }
        HowItWorks(HOW_LEVELS + listOfNotNull(chip?.let { R.string.vault_how_chip to if (it) R.string.vault_how_chip_text else R.string.vault_how_no_chip_text }) + HOW_FILES.filter { it.first != R.string.vault_how_files } + HOW_CODE.last())
    }
}

private fun day(at: Long) = Formats.writtenDate(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate())

@Composable
private fun Reserved.datesText(d: VaultFlow.CodeDates): String? = when {
    d.checked == 0L -> null
    d.made == 0L -> stringResource(R.string.vault_code_checked, day(d.checked))
    day(d.made) == day(d.checked) -> stringResource(R.string.vault_code_made_checked, day(d.made))
    else -> stringResource(R.string.vault_code_made_then_checked, day(d.made), day(d.checked))
}

@Composable
private fun Reserved.Rows(content: @Composable () -> Unit) = Panel(Modifier.fillMaxWidth()) { Column { content() } }

@Composable
private fun Reserved.SwitchLine(icon: ImageVector, title: String, detail: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onChange).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
    Switch(on, null)
}

@Composable
private fun Reserved.Line(icon: ImageVector, title: String, detail: String?, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), if (danger) colors.error else colors.primary)
        Column(Modifier.weight(1f)) {
            Text(title, color = if (danger) colors.error else colors.onSurface, style = MaterialTheme.typography.titleMedium)
            if (detail != null) Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
