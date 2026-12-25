package net.maxeo.casadoc.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppSettings
import net.maxeo.casadoc.AppTheme
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.DocumentSort
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.apps.AppSort
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.intro.IntroMode

/** L'ingranaggio delle schermate principali. */
@Composable
fun SettingsButton(model: AppViewModel) = IconAction(Icons.Settings, stringResource(R.string.common_settings)) { model.settingsOpen = true }

/** La voce dei tre puntini che apre le impostazioni: c'è anche accanto all'ingranaggio, sempre per ultima. */
fun settingsAction(model: AppViewModel) = MenuAction(Icons.Settings, tr(R.string.common_settings)) { model.settingsOpen = true }

@Composable
fun SettingsScreen(model: AppViewModel, files: FilesViewModel, apps: AppsViewModel) {
    val settings = model.app.settings
    val close = { model.settingsOpen = false }
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            FilesTop(stringResource(R.string.common_settings), close)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(10.dp)) {
                Group(stringResource(R.string.settings_appearance)) {
                    LanguageChoice()
                    if (settings.canChooseTheme) Choice(stringResource(R.string.settings_theme), AppTheme.entries, settings.theme, { stringResource(it.label) }, onChoose = settings::choose)
                    Choice(stringResource(R.string.settings_start), Section.entries, settings.start, { stringResource(it.label) }, onChoose = settings::choose)
                }
                Group(stringResource(R.string.common_documents)) {
                    Choice(stringResource(R.string.settings_order), DocumentSort.entries, model.sort, { stringResource(it.label) }) { if (it != model.sort) model.sort(it) }
                    Toggle(stringResource(R.string.settings_reverse), stringResource(model.sort.run { if (model.descending) down else up }), model.descending) { model.arrange(model.sort, it) }
                    Toggle(stringResource(R.string.settings_keep_opened), stringResource(R.string.settings_keep_opened_detail), settings.keepOpened, settings::keepOpened)
                }
                Group(stringResource(R.string.common_files)) {
                    Choice(stringResource(R.string.settings_order), SortBy.entries, files.order.by, { stringResource(it.label) }) { if (it != files.order.by) files.sort(it) }
                    Toggle(stringResource(R.string.settings_reverse), stringResource(files.order.run { if (descending) by.down else by.up }), files.order.descending) { files.arrange(files.order.copy(descending = it)) }
                    Toggle(stringResource(R.string.settings_folders_first), null, files.order.foldersFirst) { files.arrange(files.order.copy(foldersFirst = it)) }
                    Toggle(stringResource(R.string.settings_confirm_delete), stringResource(R.string.settings_confirm_delete_detail), settings.confirmTrash, settings::confirmTrash)
                    Toggle(stringResource(R.string.settings_show_hidden), stringResource(R.string.settings_show_hidden_detail), files.hidden) { files.toggleHidden() }
                    Toggle(stringResource(R.string.settings_grid), null, files.grid) { files.toggleGrid() }
                    Choice(stringResource(R.string.settings_trash_days), AppSettings.TRASH_DAYS, settings.keepTrash, { "$it" }, pluralStringResource(R.plurals.settings_trash_days_detail, Trash.KEEP_DAYS, Trash.KEEP_DAYS), settings::keepTrash)
                    Choice(stringResource(R.string.settings_quick_archive), ArchiveFormat.entries, settings.quickFormat, { it.extension }, onChoose = settings::choose)
                }
                Group(stringResource(R.string.common_apps)) {
                    Choice(stringResource(R.string.settings_order), AppSort.entries, apps.sort, { stringResource(it.label) }) { if (it != apps.sort) apps.sort(it) }
                    Toggle(stringResource(R.string.settings_reverse), stringResource(apps.sort.run { if (apps.descending) down else up }), apps.descending) { apps.arrange(apps.sort, it) }
                    Choice(stringResource(R.string.settings_unused_days), AppSettings.UNUSED_DAYS, settings.unusedDays, { "$it" }, onChoose = settings::unusedDays)
                }
                Group("PDF") {
                    Choice(stringResource(R.string.settings_pdf_scroll), listOf(true, false), settings.pdfDown, { if (it) stringResource(R.string.settings_pdf_down) else stringResource(R.string.settings_pdf_side) }, onChoose = settings::pdfDown)
                    Toggle(stringResource(R.string.settings_read_scans), stringResource(R.string.settings_read_scans_detail), settings.readScans, settings::readScans)
                }
                Group(stringResource(R.string.common_videos)) {
                    Toggle(stringResource(R.string.settings_resume_video), null, settings.resumeVideo, settings::resumeVideo)
                    Choice(stringResource(R.string.settings_video_jump), AppSettings.JUMPS, settings.videoJump, { "$it" }, onChoose = settings::videoJump)
                    Choice(stringResource(R.string.settings_hold_speed), AppSettings.HOLD_SPEEDS, settings.holdSpeed, { speedLabel(it) }, onChoose = settings::holdSpeed)
                }
                Panel(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    SheetRow(Icons.Info, stringResource(R.string.intro_show), stringResource(R.string.intro_show_detail)) { model.showIntro(IntroMode.AGAIN) }
                }
                Coffee(model::say)
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    SectionTitle(title, Modifier.padding(start = 4.dp, top = 12.dp))
    Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(vertical = 6.dp)) { content() } }
}

/** Scelta la lingua la schermata si rifà: basta rileggerla ogni volta. */
@Composable
private fun LanguageChoice() {
    val activity = LocalActivity.current ?: return
    Choice(stringResource(R.string.settings_language), listOf(null) + AppLanguage.all, AppLanguage.chosen(activity),
        { if (it == null) stringResource(R.string.settings_language_system) else AppLanguage.name(it) }) { AppLanguage.choose(activity, it) }
}

/** Un ringraziamento a chi ha fatto l'app: si apre nel browser, che la rete la usa lui. */
@Composable
private fun Coffee(say: (UiText) -> Unit) {
    val context = LocalContext.current
    Panel(Modifier.fillMaxWidth()) {
        SheetRow(Icons.Coffee, stringResource(R.string.settings_coffee), stringResource(R.string.settings_coffee_detail)) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ko-fi.com/maxeo")))
            } catch (e: ActivityNotFoundException) {
                say(UiText(R.string.common_no_app_for_link_short))
            }
        }
    }
}

@Composable
private fun Toggle(title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null)
    }

@Composable
private fun <T> Choice(title: String, all: List<T>, chosen: T, label: @Composable (T) -> String, detail: String? = null, onChoose: (T) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (x in all) FilterChip(x == chosen, { onChoose(x) }, { Text(label(x)) }) }
}
