package net.maxeo.casadoc.ui.settings

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppSettings
import net.maxeo.casadoc.AppTheme
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.DocumentSort
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.inSentence
import net.maxeo.casadoc.lock.AppLock
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.ocr.OcrScript
import net.maxeo.casadoc.ui.photoedit.CutoutIcon
import net.maxeo.casadoc.ui.Choice
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LanguageRow
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SettingMark
import net.maxeo.casadoc.ui.SettingsDivider
import net.maxeo.casadoc.ui.Toggle
import net.maxeo.casadoc.ui.sizeText
import net.maxeo.casadoc.ui.Version
import net.maxeo.casadoc.ui.apps.AppSort
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.developer.DeveloperItem
import net.maxeo.casadoc.ui.developer.developerTaps
import net.maxeo.casadoc.ui.displayBlocks
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.InsideSettings
import net.maxeo.casadoc.ui.backup.BackupMood
import net.maxeo.casadoc.ui.backup.backupStatus
import net.maxeo.casadoc.ui.lock.LockSettings
import net.maxeo.casadoc.ui.markdown
import net.maxeo.casadoc.ui.speedLabel

// le voci disegnate insieme a un'altra, dentro il blocco della sua pagina (LockSettings, InsideSettings)
private val PARTS = setOf(Setting.LOCK_WAIT, Setting.SEARCH_PHOTOS, Setting.SEARCH_ERASE)

/** La colonna delle impostazioni: su uno schermo largo resta in mezzo, senza allungarsi. */
@Composable
private fun Reserved.SettingsColumn(scroll: ScrollState, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 24.dp), content = content)
    }

/** La prima pagina: la ricerca, e sotto i gruppi o i risultati. */
@Composable
fun Reserved.SettingsHome(model: AppViewModel, files: FilesViewModel, apps: AppsViewModel, query: String, onQuery: (String) -> Unit, scroll: ScrollState, onClose: () -> Unit,
    onSetting: (Setting) -> Unit, onDeveloper: (DeveloperItem) -> Unit, onItem: (HomeItem) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    FilesTop(stringResource(R.string.common_settings), onClose)
    SettingsColumn(scroll) {
        val container = MaterialTheme.colorScheme.surfaceContainerLow
        TextField(query, onQuery, Modifier.fillMaxWidth().heightIn(min = 52.dp), singleLine = true, shape = RoundedCornerShape(28.dp),
            placeholder = { Text(stringResource(R.string.settings_search)) },
            leadingIcon = { Icon(Icons.Search, null, Modifier.size(22.dp)) },
            trailingIcon = if (query.isEmpty()) null else { { IconAction(Icons.Close, stringResource(R.string.settings_search_clear)) { onQuery("") } } },
            colors = TextFieldDefaults.colors(focusedContainerColor = container, unfocusedContainerColor = container, focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }))
        if (query.isBlank()) {
            for (group in homeGroups(model.app.settings.developer, model.cutouts.present)) {
                GroupTitle(stringResource(group.title))
                Panel(Modifier.fillMaxWidth()) {
                    Column {
                        group.items.forEachIndexed { i, item ->
                            if (i > 0) SettingsDivider()
                            val backup = if (item == HomeItem.BACKUP) backupStatus(model) else null
                            val alert = backup?.mood?.takeIf { it != BackupMood.CALM }
                            ItemRow(if (alert == null) item.icon() else Icons.Warning, alert?.tone() ?: item.tone(), null, plain(stringResource(item.title)),
                                plain(backup?.summary ?: summary(item, model, files, apps)), if (alert == BackupMood.BAD) MaterialTheme.colorScheme.error else null) { onItem(item) }
                        }
                    }
                }
            }
            Version(developerTaps(model.app.settings))
        } else Results(model, query) { target ->
            keyboard?.hide()
            when (target) {
                is SettingsTarget.Home -> onItem(target.item)
                is SettingsTarget.Of -> onSetting(target.setting)
                is SettingsTarget.Developer -> onDeveloper(target.item)
            }
        }
    }
}

@Composable
private fun Reserved.GroupTitle(text: String) = SectionTitle(text, Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp))

@Composable
private fun Reserved.Results(model: AppViewModel, query: String, onOpen: (SettingsTarget) -> Unit) {
    val shown = shown(model)
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val extra = extras()
    val groups = homeGroups(model.app.settings.developer, model.cutouts.present)
    val entries = remember(configuration, shown, extra, groups) { SettingsSearch.entries(context.resources::getString, extra::getValue, shown, groups) }
    val hits = remember(entries, query) { SettingsSearch.find(entries, query) }
    GroupTitle(stringResource(R.string.settings_results))
    Panel(Modifier.fillMaxWidth()) {
        Column {
            if (hits.isEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(stringResource(R.string.settings_no_results), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.settings_no_results_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            hits.forEachIndexed { i, hit ->
                if (i > 0) SettingsDivider()
                val e = hit.entry
                val item = when (val t = e.target) {
                    is SettingsTarget.Home -> t.item
                    is SettingsTarget.Of -> HomeItem.entries.first { it.page == t.setting.page }
                    is SettingsTarget.Developer -> HomeItem.DEVELOPER
                }
                val mark = SpanStyle(background = MaterialTheme.colorScheme.tertiaryContainer, color = MaterialTheme.colorScheme.onTertiaryContainer)
                ItemRow(item.icon(), item.tone(), lit("${e.path} ›", hit.path, mark), lit(e.title, hit.title, mark),
                    e.detail?.takeIf { hit.detail.isNotEmpty() }?.let { lit(it, hit.detail, mark) }) { onOpen(e.target) }
            }
        }
    }
}

private fun plain(text: String) = AnnotatedString(text)

/** Il testo coi pezzi trovati accesi. */
private fun lit(text: String, marks: List<IntRange>, style: SpanStyle) = buildAnnotatedString {
    var at = 0
    for (r in marks) {
        append(text, at, r.first)
        withStyle(style) { append(text, r.first, r.last + 1) }
        at = r.last + 1
    }
    append(text, at, text.length)
}

/** Una riga della prima pagina o dei risultati: il quadrato con l'icona, sopra il percorso se c'è, il titolo e sotto il valore. */
@Composable
private fun Reserved.ItemRow(icon: ImageVector, tone: Pair<Color, Color>, path: AnnotatedString?, title: AnnotatedString, detail: AnnotatedString?, tint: Color? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        IconTile(icon, tone.first, tone.second, 40.dp)
        Column(Modifier.weight(1f)) {
            if (path != null) Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = tint ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Right, null, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)
    }

private fun HomeItem.icon() = when (this) {
    HomeItem.LOOK -> Icons.Eye
    HomeItem.LOCK -> Icons.Lock
    HomeItem.WIDGET -> Icons.Grid
    HomeItem.DOCUMENTS -> Icons.Document
    HomeItem.PHONE -> Icons.Phone
    HomeItem.SEARCH -> Icons.Search
    HomeItem.APPS -> Icons.App
    HomeItem.PDF -> Icons.File
    HomeItem.VIDEO -> Icons.Film
    HomeItem.BACKUP -> Icons.Save
    HomeItem.CUTOUT -> CutoutIcon
    HomeItem.UPDATES -> Icons.Restore
    HomeItem.INTRO -> Icons.Info
    HomeItem.GUIDES -> Icons.Play
    HomeItem.SAMPLES -> Icons.Folder
    HomeItem.PRIVACY -> Icons.Notes
    HomeItem.PROBLEMS -> Icons.Warning
    HomeItem.THANKS -> Icons.Star
    HomeItem.COFFEE -> Icons.Coffee
    HomeItem.DEVELOPER -> Icons.Code
}

/** I colori del quadrato: azzurro per l'app e le informazioni, verde per i contenuti, giallo per i visori, rosso per il blocco. */
@Composable
private fun HomeItem.tone(): Pair<Color, Color> = MaterialTheme.colorScheme.run {
    when (this@tone) {
        HomeItem.LOCK -> errorContainer to onErrorContainer
        HomeItem.PHONE, HomeItem.SEARCH, HomeItem.APPS, HomeItem.BACKUP, HomeItem.CUTOUT -> secondaryContainer to onSecondaryContainer
        HomeItem.PDF, HomeItem.VIDEO, HomeItem.COFFEE -> tertiaryContainer to onTertiaryContainer
        else -> primaryContainer to onPrimaryContainer
    }
}

/** Sotto ogni voce, come è adesso. */
@Composable
private fun Reserved.summary(item: HomeItem, model: AppViewModel, files: FilesViewModel, apps: AppsViewModel): String {
    val settings = model.app.settings
    @Composable
    fun order(label: Int, direction: Int) = stringResource(R.string.settings_summary_order, stringResource(label), stringResource(direction).inSentence())
    return when (item) {
        HomeItem.LOOK -> {
            val start = stringResource(settings.start.label)
            if (settings.canChooseTheme) stringResource(R.string.settings_summary_look, stringResource(settings.theme.label).inSentence(), start)
            else stringResource(R.string.settings_summary_start, start)
        }
        HomeItem.LOCK -> model.app.lock.scope.let {
            if (it == LockScope.OFF) stringResource(R.string.settings_summary_lock_off) else stringResource(R.string.settings_summary_lock, stringResource(scopeLabel(it)).inSentence())
        }
        HomeItem.DOCUMENTS -> order(model.sort.label, model.sort.run { if (model.descending) down else up })
        HomeItem.PHONE -> order(files.order.by.label, files.order.run { if (descending) by.down else by.up }) + " · " +
            pluralStringResource(R.plurals.settings_summary_trash, settings.keepTrash, settings.keepTrash)
        HomeItem.SEARCH -> stringResource(if (model.app.indexer.on) R.string.settings_summary_inside_on else R.string.settings_summary_inside_off)
        HomeItem.APPS -> stringResource(apps.sort.label) + " · " + pluralStringResource(R.plurals.settings_summary_unused, settings.unusedDays, settings.unusedDays)
        HomeItem.PDF -> stringResource(if (settings.pdfDown) R.string.settings_pdf_down else R.string.settings_pdf_side)
        HomeItem.VIDEO -> pluralStringResource(R.plurals.settings_summary_jump, settings.videoJump, settings.videoJump)
        HomeItem.UPDATES -> stringResource(if (model.app.updates.found != null) R.string.update_available else if (settings.updates) R.string.update_row_on else R.string.update_row_off)
        HomeItem.PROBLEMS -> stringResource(if (AppLog.kept()) R.string.problems_summary_on else R.string.problems_summary_off)
        HomeItem.CUTOUT -> stringResource(R.string.cutout_row_size, sizeText(model.cutouts.size))
        HomeItem.SAMPLES -> model.samples.let { s ->
            val folder = s.folder
            when {
                folder != null -> stringResource(R.string.samples_row_present, folder.name)
                s.running -> stringResource(R.string.samples_downloading) + (model.app.files.state.collectAsState().value?.fraction?.let { " · ${(it * 100).toInt()}%" } ?: "")
                else -> s.failure?.toString() ?: stringResource(R.string.samples_row_offer, sizeText(s.pack.size))
            }
        }
        else -> stringResource(item.detail!!)
    }
}

internal fun scopeLabel(scope: LockScope) = when (scope) {
    LockScope.OFF -> R.string.lock_scope_off
    LockScope.APP -> R.string.lock_scope_app
    LockScope.DOCUMENTS -> R.string.common_documents
    LockScope.FOLDERS -> R.string.lock_scope_folders
}

/** Le impostazioni che si vedono adesso: alcune ci sono solo se un'altra è accesa. */
@Composable
private fun Reserved.shown(model: AppViewModel): (Setting) -> Boolean {
    val theme = model.app.settings.canChooseTheme
    val lock = model.app.lock.on
    val inside = model.app.indexer.on
    val update = model.app.updates.found != null
    val beta = model.app.settings.updates && model.app.updates.betas
    return remember(theme, lock, inside, update, beta) {
        { s ->
            when (s) {
                Setting.THEME -> theme
                Setting.LOCK_WAIT -> lock
                Setting.SEARCH_PHOTOS, Setting.SEARCH_ERASE -> inside
                Setting.UPDATE_GET -> update
                Setting.UPDATE_BETA -> beta
                else -> true
            }
        }
    }
}

/** Le scelte senza un testo delle risorse, perché anche loro si trovino: numeri, estensioni, nomi delle lingue. */
@Composable
private fun Reserved.extras(): Map<Setting, List<String>> {
    val minutes = AppLock.WAITS.filter { it > 0 }.map { pluralStringResource(R.plurals.lock_wait_minutes, it, it) }
    val configuration = LocalConfiguration.current
    return remember(configuration, minutes) {
        Setting.entries.associateWith { s ->
            when (s) {
                Setting.LANGUAGE -> AppLanguage.all.map(AppLanguage::name)
                Setting.LOCK_WAIT -> minutes
                Setting.TRASH_DAYS -> AppSettings.TRASH_DAYS.map { "$it" }
                Setting.UNUSED_DAYS -> AppSettings.UNUSED_DAYS.map { "$it" }
                Setting.QUICK_ARCHIVE -> ArchiveFormat.entries.map { it.extension }
                Setting.SCRIPTS -> OcrScript.entries.filter { it != OcrScript.LATIN }.map(::scriptName)
                Setting.VIDEO_JUMP -> AppSettings.JUMPS.map { "$it" }
                Setting.HOLD_SPEED -> AppSettings.HOLD_SPEEDS.map(::speedLabel)
                else -> emptyList()
            }
        }
    }
}

// ognuna col nome che le dà chi la usa
private fun scriptName(s: OcrScript) = when (s) {
    OcrScript.LATIN -> ""
    OcrScript.CHINESE -> "中文"
    OcrScript.JAPANESE -> "日本語"
    OcrScript.KOREAN -> "한국어"
}

/** Una pagina: le sue voci in un riquadro, nell'ordine della descrizione; [flash] è quella raggiunta dalla ricerca. */
@Composable
fun Reserved.SettingsPageView(page: SettingsPage, model: AppViewModel, files: FilesViewModel, apps: AppsViewModel, flash: Setting?, onBack: () -> Unit, onFlashed: () -> Unit) {
    FilesTop(stringResource(page.title), onBack)
    val scroll = rememberSaveable(page, saver = ScrollState.Saver) { ScrollState(0) }
    val shown = shown(model)
    val mark: SettingMark = { s -> if (s == flash) flashing(onFlashed) else Modifier }
    SettingsColumn(scroll) {
        Panel(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column {
                page.settings.filter { shown(it) && it !in PARTS }.forEachIndexed { i, s ->
                    if (i > 0) SettingsDivider()
                    SettingRow(s, model, files, apps, mark)
                }
            }
        }
    }
}

@Composable
private fun Reserved.SettingRow(s: Setting, model: AppViewModel, files: FilesViewModel, apps: AppsViewModel, mark: SettingMark) {
    val settings = model.app.settings
    val m = mark(s)
    when (s) {
        Setting.LANGUAGE -> LanguageRow(m)
        Setting.THEME -> Choice(stringResource(s.title), AppTheme.entries, settings.theme, { stringResource(it.label) }, modifier = m, onChoose = settings::choose)
        Setting.START -> Choice(stringResource(s.title), Section.entries, settings.start, { stringResource(it.label) }, modifier = m, onChoose = settings::choose)
        Setting.LOCK_SCOPE -> LockSettings(model, mark)
        Setting.DOCUMENT_ORDER -> Choice(stringResource(s.title), DocumentSort.entries, model.sort, { stringResource(it.label) }, sheet = true, modifier = m) {
            if (it != model.sort) model.sort(it)
        }
        Setting.DOCUMENT_REVERSE -> Toggle(stringResource(s.title), stringResource(model.sort.run { if (model.descending) down else up }), model.descending, m) { model.arrange(model.sort, it) }
        Setting.KEEP_OPENED -> Toggle(stringResource(s.title), stringResource(R.string.settings_keep_opened_detail), settings.keepOpened, m, settings::keepOpened)
        Setting.RECENT_FILES -> Toggle(stringResource(s.title), stringResource(R.string.settings_recent_files_detail), settings.recentFiles, m, model::keepRecents)
        Setting.FILE_ORDER -> Choice(stringResource(s.title), SortBy.entries, files.order.by, { stringResource(it.label) }, sheet = true, modifier = m) {
            if (it != files.order.by) files.sort(it)
        }
        Setting.FILE_REVERSE -> Toggle(stringResource(s.title), stringResource(files.order.run { if (descending) by.down else by.up }), files.order.descending, m) {
            files.arrange(files.order.copy(descending = it))
        }
        Setting.FOLDERS_FIRST -> Toggle(stringResource(s.title), null, files.order.foldersFirst, m) { files.arrange(files.order.copy(foldersFirst = it)) }
        Setting.GRID -> Toggle(stringResource(s.title), null, files.grid, m) { files.toggleGrid() }
        Setting.HIDDEN -> Toggle(stringResource(s.title), stringResource(R.string.settings_show_hidden_detail), files.hidden, m) { files.toggleHidden() }
        Setting.CONFIRM_DELETE -> Toggle(stringResource(s.title), stringResource(R.string.settings_confirm_delete_detail), settings.confirmTrash, m, settings::confirmTrash)
        Setting.TRASH_DAYS -> Choice(stringResource(s.title), AppSettings.TRASH_DAYS, settings.keepTrash, { "$it" },
            pluralStringResource(R.plurals.settings_trash_days_detail, Trash.KEEP_DAYS, Trash.KEEP_DAYS), modifier = m, onChoose = settings::keepTrash)
        Setting.QUICK_ARCHIVE -> Choice(stringResource(s.title), ArchiveFormat.entries, settings.quickFormat, { it.extension }, sheet = true, modifier = m, onChoose = settings::choose)
        Setting.SEARCH_INSIDE -> InsideSettings(model.app.indexer, mark)
        Setting.APP_ORDER -> Choice(stringResource(s.title), AppSort.entries, apps.sort, { stringResource(it.label) }, sheet = true, modifier = m) {
            if (it != apps.sort) apps.sort(it)
        }
        Setting.APP_REVERSE -> Toggle(stringResource(s.title), stringResource(apps.sort.run { if (apps.descending) down else up }), apps.descending, m) { apps.arrange(apps.sort, it) }
        Setting.UNUSED_DAYS -> Choice(stringResource(s.title), AppSettings.UNUSED_DAYS, settings.unusedDays, { "$it" }, modifier = m, onChoose = settings::unusedDays)
        Setting.PDF_SCROLL -> Choice(stringResource(s.title), listOf(true, false), settings.pdfDown, { stringResource(if (it) R.string.settings_pdf_down else R.string.settings_pdf_side) },
            modifier = m, onChoose = settings::pdfDown)
        Setting.READ_SCANS -> Toggle(stringResource(s.title), stringResource(R.string.settings_read_scans_detail), settings.readScans, m, settings::readScans)
        Setting.SCRIPTS -> Scripts(settings, m)
        Setting.RESUME_VIDEO -> Toggle(stringResource(s.title), null, settings.resumeVideo, m, settings::resumeVideo)
        Setting.VIDEO_JUMP -> Choice(stringResource(s.title), AppSettings.JUMPS, settings.videoJump, { "$it" }, modifier = m, onChoose = settings::videoJump)
        Setting.HOLD_SPEED -> Choice(stringResource(s.title), AppSettings.HOLD_SPEEDS, settings.holdSpeed, { speedLabel(it) }, modifier = m, onChoose = settings::holdSpeed)
        Setting.UPDATE_CHECK -> Toggle(stringResource(s.title), stringResource(R.string.update_check_detail), settings.updates, m, model.app.updates::turn)
        Setting.UPDATE_BETA -> Toggle(stringResource(s.title), stringResource(R.string.update_beta_detail), settings.updateBeta, m, model.app.updates::beta)
        Setting.UPDATE_GET -> Column(m.fillMaxWidth().clickable { model.app.scope.launch { model.launch(model.app.updates.page()) } }.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(stringResource(s.title), style = MaterialTheme.typography.bodyLarge)
            Text(model.app.updates.found?.version?.let { stringResource(R.string.settings_version, it) } ?: stringResource(R.string.update_available),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // disegnate col blocco della loro pagina
        Setting.LOCK_WAIT, Setting.SEARCH_PHOTOS, Setting.SEARCH_ERASE -> Unit
    }
}

/** Le scritture delle lingue in uso sono sempre accese; le altre si aggiungono qui. */
@Composable
private fun Reserved.Scripts(settings: AppSettings, modifier: Modifier) = Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
    val own = settings.ocrOwn
    Text(stringResource(R.string.settings_scripts), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.settings_scripts_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (s in OcrScript.entries) FilterChip(s in own || s in settings.ocrExtra, { settings.ocrExtra(s) }, {
            Text(if (s == OcrScript.LATIN) stringResource(R.string.settings_script_latin) else scriptName(s))
        }, enabled = s !in own, colors = FilterChipDefaults.filterChipColors(
            // non si spengono, ma sono accese: il grigio direbbe il contrario
            disabledSelectedContainerColor = MaterialTheme.colorScheme.secondaryContainer, disabledLabelColor = MaterialTheme.colorScheme.onSecondaryContainer))
    }
}

/** La riga raggiunta dalla ricerca entra in vista e si illumina per un momento; con le animazioni tolte resta accesa e poi si spegne di colpo. */
@Composable
internal fun Reserved.flashing(onDone: () -> Unit): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val glow = remember { Animatable(1f) }
    val context = LocalContext.current
    val color = MaterialTheme.colorScheme.primaryContainer
    LaunchedEffect(Unit) {
        // dopo il primo disegno, quando la riga ha un posto
        delay(80)
        requester.bringIntoView()
        val still = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        delay(if (still) 1600 else 900)
        if (still) glow.snapTo(0f) else glow.animateTo(0f, tween(700))
        onDone()
    }
    return Modifier.bringIntoViewRequester(requester).drawBehind { drawRect(color, alpha = glow.value) }
}

/** L'informativa sulla privacy, letta dalle risorse: senza rete, e i collegamenti si aprono solo toccandoli. */
@Composable
fun Reserved.PrivacyPage(onBack: () -> Unit) {
    FilesTop(stringResource(R.string.settings_privacy), onBack)
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val blocks = remember(configuration) {
        displayBlocks(PrivacyText.prepare(context.resources.openRawResource(R.raw.privacy).bufferedReader().use { it.readText() }))
    }
    val bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), rememberLazyListState(),
        PaddingValues(top = 8.dp, bottom = bottom + 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        markdown(null, blocks, Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp), null)
    }
}
