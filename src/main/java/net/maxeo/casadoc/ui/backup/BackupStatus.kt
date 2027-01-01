package net.maxeo.casadoc.ui.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.backup.Backups
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.relativeDay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Se la copia di sicurezza va bene, manca o non riesce. */
enum class BackupMood {
    CALM, WARN, BAD;

    /** Sfondo e segno del quadrato con l'icona. */
    @Composable
    fun tone(): Pair<Color, Color> = MaterialTheme.colorScheme.run {
        when (this@BackupMood) {
            CALM -> secondaryContainer to onSecondaryContainer
            WARN -> tertiaryContainer to onTertiaryContainer
            BAD -> errorContainer to onErrorContainer
        }
    }
}

class BackupStatus(val mood: BackupMood, val lines: List<String>) {
    val summary get() = lines.take(2).joinToString(" · ")
}

/** A che punto sono le copie, a mano e automatiche: la prima riga è quella che conta di più. */
@Composable
fun Reserved.backupStatus(model: AppViewModel): BackupStatus {
    val auto = model.app.autoBackups
    val state = auto.state
    val last = model.backups.last
    val lastly = if (last == 0L) stringResource(if (model.backups.onlyPartial) R.string.backup_never_whole else R.string.backup_never) else stringResource(R.string.backup_last, relativeDay(last))
    if (auto.running) return BackupStatus(BackupMood.CALM, listOf(stringResource(R.string.backup_making), lastly))
    val next = state.next(System.currentTimeMillis())?.let {
        when {
            it > System.currentTimeMillis() -> stringResource(R.string.backup_status_next, upcoming(it))
            state.place is SavePlace.Remote && !state.metered -> stringResource(R.string.backup_status_next_wifi)
            else -> stringResource(R.string.backup_status_next_charge)
        }
    }
    val problem = state.problem
    if (state.on && problem != null) return BackupStatus(BackupMood.BAD, listOfNotNull(stringResource(R.string.backup_status_failed, stringResource(problem.reason)), lastly, next))
    // rivista dopo che era stata fatta, e andava ancora bene
    val seen = if (state.on && state.checked > last && last > 0) stringResource(R.string.backup_status_checked, relativeDay(state.checked)) else null
    val missing = model.documentCount > 0 && (last == 0L || model.backups.card != null)
    return BackupStatus(if (missing) BackupMood.WARN else BackupMood.CALM, listOfNotNull(lastly, next, seen))
}

/** Un giorno che deve venire, o l'ora se è oggi. */
private fun upcoming(millis: Long): String {
    val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    return if (at.toLocalDate() == today) Formats.time(at.toLocalTime()) else if (at.year == today.year) Formats.dayAndMonth(at.toLocalDate()) else Formats.shortDate(at.toLocalDate())
}

/** In cima a Documenti: la copia automatica non è riuscita, o è ora di farne una. */
@Composable
fun Reserved.BackupCard(model: AppViewModel) {
    val backups = model.backups
    val state = model.app.autoBackups.state
    val problem = state.problem
    if (backups.card == Backups.Card.FAILED && problem != null) Notice(Icons.Warning, MaterialTheme.colorScheme.error, stringResource(R.string.backup_status_failed, stringResource(problem.reason)), stringResource(problem.advice)) {
        TextButton({ backups.show() }) { Text(stringResource(R.string.backup_auto_options)) }
        if (!state.stopped) TextButton({ backups.show { backups.autoNow() } }) { Text(stringResource(R.string.backup_auto_now)) }
    } else Notice(Icons.Save, MaterialTheme.colorScheme.primary, if (backups.last == 0L) stringResource(R.string.backup_due_never) else stringResource(R.string.backup_due, relativeDay(backups.last)), stringResource(R.string.backup_risk)) {
        TextButton({ backups.remind(false) }) { Text(stringResource(R.string.backup_never_remind)) }
        TextButton(backups::later) { Text(stringResource(R.string.backup_later)) }
        if (!state.on) TextButton(backups::showAuto) { Text(stringResource(R.string.backup_auto_title)) }
        TextButton({ if (state.on) backups.show { backups.autoNow() } else backups.show() }) { Text(stringResource(R.string.backup_make)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reserved.Notice(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, title: String, text: String, actions: @Composable () -> Unit) = Panel(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp)) {
        Row(Modifier.padding(end = 8.dp), Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, Modifier.size(24.dp), tint)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), Arrangement.End) { actions() }
    }
}
