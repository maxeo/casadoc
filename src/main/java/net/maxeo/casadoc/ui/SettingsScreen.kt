package net.maxeo.casadoc.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.developer.DeveloperItem
import net.maxeo.casadoc.ui.developer.DeveloperScreen
import net.maxeo.casadoc.ui.developer.ProblemsScreen
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.intro.IntroMode
import net.maxeo.casadoc.ui.settings.HomeItem
import net.maxeo.casadoc.ui.settings.PrivacyPage
import net.maxeo.casadoc.ui.settings.Setting
import net.maxeo.casadoc.ui.settings.SettingsHome
import net.maxeo.casadoc.ui.settings.SettingsPage
import net.maxeo.casadoc.ui.settings.SettingsPageView
import net.maxeo.casadoc.ui.settings.ThanksPage
import net.maxeo.casadoc.widget.WidgetSheet

/** L'ingranaggio delle schermate principali. */
@Composable
fun SettingsButton(model: AppViewModel) = IconAction(Icons.Settings, stringResource(R.string.common_settings)) { model.settingsOpen = true }

/** La voce dei tre puntini che apre le impostazioni: c'è anche accanto all'ingranaggio, sempre per ultima. */
fun settingsAction(model: AppViewModel) = MenuAction(Icons.Settings, tr(R.string.common_settings)) { model.settingsOpen = true }

// le pagine aperte oltre a quelle di SettingsPage
private const val PRIVACY = "privacy"
private const val DEVELOPER = "developer"
private const val THANKS = "thanks"
private const val PROBLEMS = "problems"

/**
 * Le impostazioni: la prima pagina con la ricerca e i gruppi, poi una pagina per argomento. Pagina, ricerca e scorrimento restano anche girando
 * il telefono o cambiando lingua e tema, che rifanno la schermata.
 */
@Composable
fun Reserved.SettingsScreen(model: AppViewModel, files: FilesViewModel, apps: AppsViewModel) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    // l'impostazione raggiunta dalla ricerca, da accendere per un momento
    var flash by rememberSaveable { mutableStateOf<String?>(null) }
    var widgets by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val home = rememberScrollState()
    val context = LocalContext.current
    val back = {
        open = null
        flash = null
    }
    BackHandler { if (open != null) back() else model.settingsOpen = false }
    if (widgets) WidgetSheet { widgets = false }
    if (removing) AlertDialog({ removing = false }, title = { Text(stringResource(R.string.cutout_remove_title), style = MaterialTheme.typography.headlineSmall) },
        text = { Text(stringResource(R.string.cutout_remove_text, sizeText(model.cutouts.size)), style = MaterialTheme.typography.bodyLarge) },
        confirmButton = {
            TextButton({
                removing = false
                model.task(UiText(R.string.cutout_removed)) { model.cutouts.remove() }
            }) { Text(stringResource(R.string.common_delete)) }
        }, dismissButton = { TextButton({ removing = false }) { Text(stringResource(R.string.common_cancel)) } })
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            val page = SettingsPage.entries.firstOrNull { it.name == open }
            when {
                open == PRIVACY -> PrivacyPage(back)
                open == THANKS -> ThanksPage(back)
                open == DEVELOPER -> DeveloperScreen(model, DeveloperItem.entries.firstOrNull { it.name == flash }, { flash = null }, back)
                open == PROBLEMS -> ProblemsScreen(back)
                page != null -> SettingsPageView(page, model, files, apps, Setting.entries.firstOrNull { it.name == flash }, back) { flash = null }
                else -> SettingsHome(model, files, apps, query, { query = it }, home, { model.settingsOpen = false }, onSetting = { s ->
                    open = s.page.name
                    flash = s.name
                }, onDeveloper = {
                    open = DEVELOPER
                    flash = it.name
                }) { item ->
                    when (item) {
                        HomeItem.WIDGET -> widgets = true
                        HomeItem.BACKUP -> model.backups.show()
                        HomeItem.CUTOUT -> removing = true
                        HomeItem.INTRO -> model.showIntro(IntroMode.AGAIN)
                        HomeItem.GUIDES -> model.guides.showList()
                        HomeItem.SAMPLES -> model.samples.offer()
                        HomeItem.PRIVACY -> open = PRIVACY
                        HomeItem.THANKS -> open = THANKS
                        HomeItem.DEVELOPER -> open = DEVELOPER
                        HomeItem.PROBLEMS -> open = PROBLEMS
                        // il caffè si offre nel browser, che la rete la usa lui
                        HomeItem.COFFEE -> try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ko-fi.com/maxeo")))
                        } catch (e: ActivityNotFoundException) {
                            model.say(UiText(R.string.common_no_app_for_link_short))
                        }
                        else -> open = item.page?.name
                    }
                }
            }
        }
    }
}

/** Segna una riga delle impostazioni, per farla entrare in vista e accenderla quando ci si arriva dalla ricerca. */
typealias SettingMark = @Composable (Setting) -> Modifier

/** La riga sottile fra due voci dello stesso riquadro. */
@Composable
fun SettingsDivider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

/** In fondo a tutto: nome e versione. [onClick] per chi vuole farci qualcosa toccandola. */
@Composable
internal fun Version(onClick: (() -> Unit)? = null) = Column(
    Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick))
        .padding(vertical = 16.dp).semantics(mergeDescendants = true) { }, horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Toggle(title: String, detail: String?, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) =
    Row(modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null)
    }

/** Una scelta fra poche voci brevi sta in un controllo a segmenti; con [sheet], o se i testi non ci stanno, la riga apre un elenco dal basso. */
@Composable
internal fun <T> Choice(title: String, all: List<T>, chosen: T, label: @Composable (T) -> String, detail: String? = null, sheet: Boolean = all.size > 4,
    modifier: Modifier = Modifier, onChoose: (T) -> Unit) {
    if (sheet) return LongChoice(title, all, chosen, label, detail, modifier, onChoose)
    val labels = all.map { label(it) }
    val style = MaterialTheme.typography.bodyMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // ogni segmento: il riquadro meno i margini, diviso per quanti sono; il testo ha 6 dp per parte
        val room = with(density) { ((maxWidth - 32.dp - 8.dp) / all.size - 12.dp).roundToPx() }.coerceAtLeast(1)
        // ci sta se va al più su due righe senza spezzare le parole
        val fits = labels.all { l ->
            val words = l.split(' ').all { measurer.measure(it, style.copy(fontWeight = FontWeight.SemiBold), softWrap = false, maxLines = 1).size.width <= room }
            words && measurer.measure(l, style.copy(fontWeight = FontWeight.SemiBold), constraints = Constraints(maxWidth = room)).lineCount <= 2
        }
        if (!fits) LongChoice(title, all, chosen, label, detail, Modifier, onChoose)
        else Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().height(IntrinsicSize.Min).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp))
                .padding(4.dp).selectableGroup()) {
                all.forEachIndexed { i, x ->
                    val on = x == chosen
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(9.dp)).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .selectable(on, role = Role.RadioButton) { if (!on) onChoose(x) }.heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 8.dp),
                        Alignment.Center,
                    ) {
                        Text(labels[i], color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, style = style,
                            fontWeight = if (on) FontWeight.SemiBold else null, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
